---
id: DES-007
type: design
title: Replication
status: draft
owner: smari
created: 2026-12-16
links:
  requirements: [REQ-002, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-021]
  decisions: [ADR-003, ADR-005, ADR-006, ADR-007, ADR-011, ADR-016, ADR-018, ADR-019]
  designs: [ARCH-001]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: [tools/recovery-model/RecoveryModel.java]
  tests: []
---

## Purpose

The `replication` module keeps every shard on several nodes and lets the rest of Artemis treat it as one. It elects a leader, copies the log, applies committed entries, serves consistent reads and changes the set of replicas.

| Criteria | Part of this design |
|---|---|
| REQ-011 AC2 to AC5 | Elections, writing, recovery steps |
| REQ-009 AC2, AC4, AC7; ADR-016 statements 1 to 6 | Recovery steps |
| REQ-013 AC1 to AC3 | Reading |
| REQ-011 AC9; REQ-012 AC3, AC7 | Changing replicas |
| REQ-010 AC3, AC4 | Split and merge |
| REQ-012 AC9, AC10, AC14, AC15 | Removing dead nodes |

The cluster records group (ADR-007) uses the same module. DES-009 adds what is special to it.

## Design

### Parts

```mermaid
flowchart LR
    Q[query, cluster, metadata] --> R[Replica]
    R --> C[RaftCore]
    R --> ST[storage: log and segments]
    R --> IX[index: search]
    H[GroupHost] --> R
    H <--> T[transport]
```

| Part | Job |
|---|---|
| `RaftCore` | The rules of Raft and recovery. It has no threads, clock, disk or network (ADR-006) |
| `Replica` | Runs one `RaftCore`: persists, then sends, then applies, in that order. It answers reads and searches |
| `GroupHost` | All replicas of a node: ticks, batching, one heartbeat message for each pair of nodes |

`RaftCore.step(Input)` returns an `Output`. The inputs are `Tick`, `Message`, `Propose`, `Persisted`, `ChangeReplicas` and `ReadRequest`. An output lists what to persist, what to send once that is persisted, what to apply, which reads are ready, and a change of role.

### Interface to other modules

| Operation | Input | Result | Errors |
|---|---|---|---|
| `write` | Shard, epoch, command, deadline | Position of the committed entry | `NotLeader` with the known leader, `StaleEpoch`, `NoMajority`, `NotServing`, `QuotaExceeded`, `Overloaded`, `OutcomeUnknown` |
| `read` | Shard, epoch, key, deadline | Record or not-found | `NotLeader`, `StaleEpoch`, `NotServing`, `Damaged` |
| `search` | Shard, epoch, query, consistency, deadline | The shard's best k | `StaleEpoch`, `NotServing`, `TooFarBehind`, `Damaged` |
| `changeReplicas` | Shard, epoch, new set | New epoch | `NotLeader`, `StaleEpoch`, `ChangeInProgress` |
| `split`, `freeze`, `absorb` | Shard, epoch, hash position or other shard | New epochs | as `changeReplicas` |
| `continueFrom` | Shard, new epoch, chosen replica | — | `StaleEpoch` |

`NotServing` means that the node has no serving lease, or that the cluster records do not list this replica (ADR-005). All errors are checked exceptions (STD-003 rule 4).

### What a replica keeps on disk

The log belongs to `storage` (DES-005). Beside it, a small state file holds the rest. It is written to a temporary file, synced and renamed over the old one, and it carries a checksum.

| Field | Meaning |
|---|---|
| `term`, `votedFor` | Raft's term, and the candidate this replica voted for in it |
| `epoch`, `replicas`, `oldReplicas` | The shard's epoch and its replicas; `oldReplicas` is set during a joint change |
| `mark` | `whole`, `unproven` or `damaged` |
| `lossNumber` | How many times this replica may have lost data; it only grows |
| `run` | Sync policy of the current or last run, identity of the operating system start, and whether it ended cleanly |

### Writing

1. The leader checks its right to serve (ADR-005) and the storage allowance (ADR-019), and appends the command to its log.
2. It syncs and sends entries at the same time. Writes that wait together share both, up to 1 MiB or 1 ms (proposed).
3. A follower checks that the entry before the new ones matches, appends, makes them durable under its sync policy, and confirms.
4. An entry of the leader's own term is committed once a majority of the current replicas hold it durably. Only whole replicas count. During a joint change, this needs a majority of both sets.
5. The leader applies the entry and answers the client.

### Elections

A follower that hears no leader for 1 to 2 s (ADR-006) first asks the others whether they would vote for it. Only then does it raise its term, so that a cut-off replica does not disturb a working leader.

A replica votes once per term, and only for a candidate whose log is at least as complete as its own. The log with the higher last term is more complete; with equal terms, the longer one is. A vote carries the voter's `mark` and `lossNumber`.

A candidate wins in one of two ways:

- **Normal election:** it is whole, and whole replicas that voted for it form a majority.
- **Full election:** every current replica voted for it, and fewer than a majority of them are marked `damaged`. In this case the candidate and the voters may be incomplete.

A new leader first appends an empty entry of its own term. It serves reads only after that entry is committed.

### Recovery steps

These steps fulfil the statements of ADR-016. The program described below has checked them.

1. **Start.** The replica reads its state file and log. It marks itself `damaged` when the log has damage, the directory is missing, or the state file is unreadable. It marks itself `unproven` when interval sync was used before the restart and nothing proves the log whole. It also does so when it cuts a bad group of entries off the end.
2. **Mark first.** A new mark raises `lossNumber`. Both are written and synced before anything is cut, dropped or overwritten, and before the `run` field is replaced.
3. **Failed sync.** A sync that fails counts as damage. The replica marks itself and stops until it has been rebuilt.
4. **Every message carries `lossNumber` and `mark`.** When a leader sees a higher loss number, it forgets what that replica confirmed. It ignores confirmations with a lower one.
   - When the state file is gone, so is the number. The replica then asks each replica for the highest number it has heard from it, and takes one above.
   - This is safe because a restarted node opens new connections, and a receiver drops everything that still arrives on earlier ones (DES-010).
5. **Rebuild.** An incomplete replica takes entries and snapshots only from the shard's leader.
6. **Ask for terms.** A `damaged` replica may have forgotten a promise it made by voting. Before it counts again, it asks every other current replica for its term and takes over the highest.
7. **Count again.** For each replica with a new loss number, the leader names a barrier: the next entry of its own term that it appends after it learned of the loss. The replica counts again when the barrier is committed without it, and it holds the barrier and all entries before it.
8. **After a full election,** the new leader removes its own mark at once. For the losses named in the votes, the barrier is the leader's first entry, and it need not be committed first.
9. **Remove the mark.** The leader tells the replica its barrier and loss number. The replica checks both, syncs its log, and only then removes the mark.
10. **Step down.** A leader that has no majority of whole replicas for one election timeout stops leading. This lets a full election start when another replica came back incomplete.

**Why no acknowledged write is lost.** Such a write was on a majority of replicas. A normal election needs a majority that lost nothing, so one of its voters holds the write, and the winner's log is at least as complete. In a full election every replica compares logs, so the winner has the most complete log that exists.

With fewer than a majority damaged, at least one replica that held the write is undamaged. It can lack the write only through a power loss under interval sync, which REQ-009 AC7 allows, or through the last limit listed below.

**Why recovery ends.** With all current replicas reachable, the one with the most complete log wins a full election. Every other replica then copies that log and counts again.

### The checking program

`tools/recovery-model/RecoveryModel.java` contains steps 1 to 10 as a small model. In every state it reaches, it checks that:

- no term has two leaders;
- no two replicas commit different entries at the same position;
- every new leader holds all committed entries, apart from the loss allowed above;
- once faults stop, the group accepts a write again and no mark remains.

Run one case at a time, for example `java -Xmx3g -XX:ActiveProcessorCount=6 tools/recovery-model/RecoveryModel.java two-per-write`. It refuses to start without the limit of 6 cores. `list` names the cases.

Results of 2026-12-16, all with the same version of the program:

| Case | Limits: terms, entries, faults | Explored | Result |
|---|---|---|---|
| `one-per-write` | 4, 5, 4 | 659,337 states, all | No failure |
| `one-interval`, sync policy may change at a restart | 3, 4, 3 | 223,069 states, all | No failure |
| `two-per-write` | 3, 4, 2 | 10,617,400 states, all | No failure |
| `two-interval`, sync policy may change | 2, 3, 2 | 10,462,900 states, all | No failure |
| `three-per-write` | 2, 3, 1 | 21,058,324 states, all | No failure |
| `three-per-write-faults` | 2, 2, 2 | 45,851,730 states, all | No failure |
| `three-interval` | 2, 2, 1 | 34,407,216 states, all | No failure |
| `walk-three-per-write`, `walk-three-interval` | 6, 8, 5 | 300,000 random walks each | No failure |
| `walk-five-per-write`, `walk-five-interval` | 6, 8, 5 | 300,000 random walks each | No failure |

"All" means every order of steps within the limits. States are told apart by a 64-bit number, so two of them could be mistaken for one; for the largest case the chance is about 1 in 10,000.

Each of the ten cases named `broken-...` contains one deliberate mistake, and the program finds a failure in every one. They include each recovery fault that the reviews of ADR-016 found.

The program also found two faults that no review had found. The rule that every replica compares logs in a full election corrects the first, and step 6 the second:

- A damaged replica that was partly rebuilt could hold a committed entry, and a full election ignored its log.
- A damaged replica forgot that it had voted in a higher term, and then helped an older leader to commit.

**Not covered by the program:**

- Replica changes, splits, merges, snapshots and the choice of a replica after a forced removal.
- A lost `lossNumber`. The program lets the number survive, and step 4 gives the rule that replaces it.
- Copies of entries that arrive late. It delivers them at once, and only votes and confirmations may be late.
- Groups of five, and wider limits for three, in every order. It walks through them at random. Three replicas with interval sync and two faults, or with a change of the sync policy, are covered only that way.

The simulator of ADR-006 covers these during development, with the real code.

### Reading

| Read | Steps |
|---|---|
| Key read | The leader notes its commit position, confirms with a heartbeat that a majority still follows it, applies up to that position, and reads |
| Strong search on a follower | The follower asks the leader for such a position, waits until it has applied it, and searches |
| Bounded search | As a strong search, but the follower may use a position that it asked for less than 1 s ago |

Reads that arrive while a heartbeat is under way share the next one.

### Changing replicas

1. The new replica joins as a learner. It receives a snapshot (DES-005), then the log.
2. When it is less than 1 s of writes behind (proposed), the leader appends the joint change. From then on, decisions need a majority of the old and of the new set.
3. Once that entry is committed, the leader appends the final set. Replicas that are no longer in it stop, and delete their data once the cluster records confirm the change.

Only one change runs at a time. For the recovery steps, "every current replica" means all of both sets, and "fewer than a majority damaged" must hold in each set.

### Split and merge

**Split.** The leader appends an entry with the hash position and the two new epochs. When a replica applies it, it creates the second group from its own segments and the same log position. The second group copies the replica's `mark` and `lossNumber`, so an incomplete replica stays incomplete in both. The old leader leads both groups.

**Merge** of shard B into its neighbour A:

1. `cluster` places the replicas of A and B on the same nodes.
2. B's leader appends `Freeze`, and B takes no further writes or reads that start after it.
3. A's leader appends `Absorb` with B's frozen position. Each replica of A applies it only when its node holds B up to that position.
4. A now owns both ranges, and B's group ends.

If step 3 fails, A's leader appends `AbsorbCancelled`, and only that entry lets B continue. A's log alone decides, so both outcomes can never happen. Steps 2 to 4 take less than 1 s (REQ-010 AC4), because the nodes hold B's data before the freeze.

### Removing a dead node

`cluster` (DES-008) asks this module whether a removal can lose a write. For each shard of the dead node:

- The shard still has a majority of whole replicas: the node is replaced by a normal change. Nothing can be lost.
- Otherwise let n be the number of current replicas and m the majority. If at least n − m + 1 whole replicas answer, every acknowledged write is on one of them, because any majority contains at least one. Nothing can be lost. In a cluster of two, one whole replica is enough (REQ-012 AC9).
- In every other case a write may be lost, and the removal needs confirmation (REQ-012 AC10).

After a removal without a majority, the cluster records name the new epoch and the replica to continue from: the healthy one with the most complete log. After one lease period, `continueFrom` makes it the only replica of the group in the new epoch. It removes its mark, and everything in its log counts as committed. The other replicas rejoin as learners and take their data from it. With no healthy replica, the shard starts empty (REQ-012 AC14).

## Constraints

- STD-003 for code. ADR-005, ADR-006 and ADR-016 decide the structure. ADR-016 statement 2 allows incomplete replicas to take part in a full election only.
- The log, its closing records and snapshots are specified in DES-005, and messages between nodes in DES-010.

## Security

- **Data:** the log and messages carry keys, vectors, metadata and payloads. Messages travel only over connections of current members (ADR-011).
- **Checks on each message:** the sender is a replica of this group in this epoch, and all positions and counts are within limits. A message that fails is dropped and counted in a metric.
- **Protected area:** this module decides durability and consistency. Every change to it needs the review lenses of AGENTS.md.
- **Audit:** this module writes no audit events itself. Forced removals are audited with the cluster records (ADR-018).

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Leader stops | Others elect a new one | `NotLeader` or no answer; `query` retries until the deadline |
| A follower is slow or down | The leader goes on with a majority, and sends a snapshot if the log is gone | Nothing |
| No majority of whole replicas | The leader steps down; a full election follows once every replica answers | `NoMajority`, reported as `UNAVAILABLE` |
| Leadership is lost while a write waits | The entry may or may not be committed later | `OutcomeUnknown`, reported with `outcome_unknown` |
| Damage in log or segments | Mark, stop serving, rebuild | `Damaged`; `query` tries another replica |
| The mark itself cannot be written | The replica stops, and the node reports the disk as failed | `NotServing` |
| Message from an unknown replica or old epoch | Refused, with the current epoch | `StaleEpoch` |

Every message may be repeated, lost or reordered without harm. Writes are safe to repeat, because putting the same record twice gives the same state (REQ-002 AC9).

**Known limits:**

- After a power loss on all nodes, a shard whose replicas all need the full election waits for every one of them. If one never returns, the operator removes that node (REQ-012 AC10).
- If the disk fails so that even the mark cannot be written, and the same disk later works again without a restart of the operating system, the replica would be trusted. GUIDE-002 tells operators to replace a disk after that message.
- Damage to the very last group of entries on a majority of replicas looks like interrupted writes. The group then continues without those entries.

## Performance

| What | Budget (all proposed) |
|---|---|
| Puts on one shard leader | 5,000 per second of 768 dimensions (REQ-021 AC3), in batches of up to 1 MiB |
| New leader after a failure | Within 5 s at p99, of the 10 s in REQ-011 AC4 |
| Confirming a read index | 1 ms at p95 on the reference cluster, inside the 3 ms that ARCH-001 gives the network |
| Idle cost | One heartbeat message per pair of nodes each 200 ms, whatever the number of shards |
| `RaftCore` memory | Under 64 KiB for each idle replica |

## Testing

| What | How |
|---|---|
| Recovery steps | The checking program, again after every change to the steps |
| `RaftCore` with replica changes, splits, merges, snapshots and late messages | The simulator of ADR-006, with the same four checks and thousands of seeds in each build |
| The same schedules as the `broken-...` cases | Simulator tests on the real code, one for each case |
| Durability of the state file and the mark | The crash simulator: kill before and after every sync and rename |
| REQ-011 AC3, AC4; REQ-009 AC4 | A cluster of three nodes in one test; a node is stopped, or its files are damaged, while clients write |
| REQ-013 AC1 to AC3 | Recorded client histories, checked for reads that miss an acknowledged write |

## Open questions

- (smari) Confirm the batch limits of 1 MiB and 1 ms, the 1 s lag before a learner may vote, and the performance budgets (all proposed).
