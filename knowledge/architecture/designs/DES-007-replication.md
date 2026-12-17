---
id: DES-007
type: design
title: Replication
status: draft
owner: smari
created: 2026-12-16
links:
  ux: [UX-001]
  requirements: [REQ-002, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-018, REQ-021]
  decisions: [ADR-003, ADR-005, ADR-006, ADR-007, ADR-011, ADR-016, ADR-017, ADR-018, ADR-019]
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
| REQ-011 AC2 to AC5; REQ-002 AC8, AC9 | Writing, elections, recovery steps |
| REQ-009 AC2, AC4, AC7; ADR-016 statements 1 to 6 | Recovery steps |
| REQ-013 AC1 to AC3 | Reading |
| REQ-011 AC9; REQ-012 AC3, AC7 | Changing replicas, handing over leadership |
| REQ-010 AC3, AC4 | Split, merge |
| REQ-012 AC9, AC10, AC14, AC15 | Removing a dead node |
| REQ-021 AC3 | Writing, performance |

The cluster records group (ADR-007) uses the same module. DES-009 adds what is special to it.

**Words used here:**

| Word | Meaning |
|---|---|
| Current replicas | The voting replicas in the newest membership entry of the log. During a joint change, those of the old and of the new set |
| Majority | More than half of the current replicas. During a joint change, more than half of each set |
| Incomplete | Marked `unproven` or `damaged`: the replica may have lost part of its log (ADR-016) |
| Whole | Not incomplete |

**Only whole replicas count**, for every majority in this design: elections, writes, reads and staying leader. The full election below is the only exception.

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

`RaftCore.step(Input)` returns an `Output`. The inputs are `Tick`, `Message`, `Propose`, `Persisted`, `ChangeReplicas` and `ReadRequest`. An output lists what to persist, what to send, what to apply, which reads are ready, and a change of role. Each item to send says whether it must wait until the replica has persisted.

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `write` | Shard, epoch, command, deadline | Position of the committed entry | `NotLeader` with the known leader, `StaleEpoch`, `NotServing`, `NoMajority`, `QuotaExceeded`, `Overloaded`, `OutcomeUnknown` |
| `read` | Shard, epoch, key, deadline | Record or not-found | `NotLeader`, `StaleEpoch`, `NotServing`, `NoMajority`, `Damaged`, `DeadlinePassed` |
| `search` | Shard, epoch, query, consistency, deadline | The shard's best k | `StaleEpoch`, `NotServing`, `NoMajority`, `TooFarBehind`, `Damaged`, `DeadlinePassed` |
| `changeReplicas` | Shard, epoch, new set | New epoch | `NotLeader`, `StaleEpoch`, `NoMajority`, `ChangeInProgress` |
| `handOver` | Shard, epoch, target | — | `NotLeader`, `StaleEpoch`, `TargetNotReady` |
| `split`, `freeze`, `absorb`, `cancelAbsorb` | Shard, epoch, hash position or other shard | New epochs | as `changeReplicas` |
| `continueFrom` | Shard, new epoch, chosen replica | — | `StaleEpoch` |

All errors are checked exceptions (STD-003 rule 4). `query` turns them into the codes of UX-001:

| Error | When | Retried inside Artemis | What the client sees at the end |
|---|---|---|---|
| `NotLeader`, `StaleEpoch` | The request went to the wrong replica | Yes, with a fresh shard map | `UNAVAILABLE` |
| `NotServing` | No serving lease, or the cluster records do not list this replica | Yes, on another replica | `UNAVAILABLE` |
| `NoMajority` | The leader cannot confirm itself or the write within one election timeout | Yes, until the deadline | `UNAVAILABLE` naming the shard (REQ-011 AC5) |
| `TooFarBehind` | A follower cannot reach the position of the read within 1 s (proposed) | Yes, on another replica | `UNAVAILABLE` |
| `Damaged` | The data for this request is damaged here | Yes, on another replica | `UNAVAILABLE` (REQ-009 AC8) |
| `Overloaded` | Over 64 MiB of writes wait on this shard (proposed), or too many records lack a graph (ADR-017) | No | `OVERLOADED` |
| `QuotaExceeded` | No storage allowance is left (ADR-019) | No | `STORAGE_QUOTA_EXCEEDED` |
| `OutcomeUnknown` | A write was sent on, and the deadline passed or leadership was lost | No | `TIMEOUT` at the deadline, otherwise `UNAVAILABLE`, both with `outcome_unknown` |
| `DeadlinePassed` | A read or search did not finish in time | No | `TIMEOUT` |
| `ChangeInProgress`, `TargetNotReady` | Another change runs, or the target lacks entries | Yes, by `cluster` | Nothing |

### Interfaces that other modules implement

ARCH-001 lists two interfaces that `replication` declares and `metadata` implements (DES-009).

| Interface | Operation | Result |
|---|---|---|
| `RightToServe` | `check(shard, epoch)` | Allowed with the time that is left, or refused: no lease, newer epoch, or replica not listed |
| `StorageAllowance` | `request(shard, bytes, records)` | A granted amount with an id, or none, with the time to wait before asking again |
| | `returned(shard, id, bytes, records)` | Confirmed. The replica repeats it until then |

Both answer from the node's own memory or within the deadline of the request. A failure counts as refused.

### What is in the log

| Entry | Effect when applied |
|---|---|
| `Put`, `Delete` | Changes a record and the shard's count of records and bytes |
| `Empty` | None; a new leader writes it first |
| `Replicas` | Sets the replicas: a joint pair of sets, or a final set |
| `Split`, `Freeze`, `Absorb`, `AbsorbCancelled` | See below |
| `AllowanceGranted`, `AllowanceReturned` | Changes the shard's storage allowance (ADR-019) |
| Cluster records commands, audit events | DES-009; only in those groups |

Applying is deterministic: an effect depends only on the entries before it, never on the clock, the node or local files. Bytes are counted by the encoded size of a record (DES-013), so every replica has the same count.

### What a replica keeps on disk

The log belongs to `storage` (DES-005). Beside it, a small state file holds the rest. It is written to a temporary file, synced and renamed over the old one, and it carries a checksum.

| Field | Meaning |
|---|---|
| `term`, `votedFor` | Raft's term, and the candidate this replica voted for in it |
| `epoch` | The shard's epoch at the last applied entry |
| `mark` | `whole`, `unproven` or `damaged` |
| `lossNumber` | Goes up by one at every loss, also when the replica is already marked |
| `run` | Sync policy of the current or last run, identity of the operating system start, and whether it ended cleanly |

The set of replicas is not in this file. It follows from the newest `Replicas` entry in the log or snapshot, committed or not. When a leader replaces that entry, the one before it applies again.

### Writing

1. The leader checks `RightToServe` and the storage allowance, counting writes that are still under way, and appends the command to its log.
2. It sends the entries and syncs its own log at the same time. Writes that wait together share both, up to 1 MiB or 1 ms (proposed).
3. A follower checks that the entry before the new ones matches, and appends. It confirms only after the entries are durable under its sync policy.
4. An entry of the leader's own term is committed once a majority holds it durably. The leader counts itself only after its own sync.
5. The leader applies the entry and answers the client.

### Elections

A follower that hears no leader for 1 to 2 s (ADR-006) first asks the others whether they would vote for it. A replica says no when it has heard a leader within the last 1 s. Only with a majority of yes does the follower raise its term, so a cut-off replica does not disturb a working leader.

For a full election, defined below, the yes of every current replica is needed instead, and incomplete replicas answer too.

A replica votes once per term, and only for a candidate whose log is at least as complete as its own. The log with the higher last term is more complete; with equal terms, the longer one is. A vote carries the voter's `mark` and `lossNumber`.

A candidate wins in one of two ways:

- **Normal election:** it is whole, and the whole replicas that voted for it form a majority.
- **Full election:** every current replica voted for it, and fewer than a majority of them are `damaged`. Here incomplete replicas count, and the candidate may be one.

A new leader first appends an `Empty` entry of its own term. It serves reads only after that entry is committed.

### Handing over leadership

The leader hands over when its node loses the serving lease (ADR-005), when a change removes it, or when `cluster` asks. It stops taking writes, waits until the target holds its whole log, and tells the target to start an election at once. If no new leader appears within one election timeout, the old one stops leading. Waiting writes go to the new leader through `NotLeader`.

### Recovery steps

These steps fulfil the statements of ADR-016. The next section says which of them the checking program covers.

1. **Start.** The replica reads its state file and log.
   - It marks itself `damaged` when the log has damage, the directory is missing, or the state file is unreadable. The same applies when the answers to the node's start question (ADR-007) say that it reported damage before.
   - It marks itself `unproven` when interval sync was used before the restart and nothing proves the log whole. It also does so when it cuts an interrupted group off the end of the log.
2. **Order on disk.**
   - At every loss, the mark and the higher `lossNumber` are synced before anything is cut, dropped or overwritten.
   - At a start, the mark comes first. The new `run` field is synced next, before the replica confirms any entry.
   - At a clean stop, the log is synced before `run` says that it ended cleanly.
3. **Failed sync.** This counts as damage. The replica marks itself, stops, and reports it to the cluster records, so that the other nodes can remind it later.
4. **Loss numbers.** Every message carries `lossNumber` and `mark`. When a leader sees a higher number, it forgets what that replica confirmed. It ignores confirmations with a lower one.
   - When the state file is gone, so is the number. The replica then asks each replica for the highest number it has heard from it, and takes one above.
   - This is safe because a restarted node opens new connections, and a receiver drops everything that still arrives on earlier ones (DES-010).
5. **Rebuild.** An incomplete replica takes entries and snapshots only from the shard's leader.
6. **Ask for terms.** A `damaged` replica may have forgotten a promise it made by voting. Before it counts again, it asks every other current replica for its term and takes over the highest. It repeats the question each second until all have answered.
7. **Count again.** For each replica with a new loss number, the leader names a barrier: the next entry of its own term that it appends after it learned of the loss. The replica may count again when the barrier is committed without it, and it holds the barrier and all entries before it.
8. **After a full election,** the new leader removes its own mark at once. For the losses named in the votes, the barrier is the leader's first entry, and it need not be committed first.
9. **Remove the mark.** The leader tells the replica its barrier and loss number. The replica removes the mark only if the number is still its own and it holds exactly that entry. It syncs its log first. The message may therefore arrive late or twice.
10. **Step down.** A leader without a majority for one election timeout stops leading. This lets a full election start when another replica came back incomplete.

**Why no acknowledged write is lost.** Such a write was on a majority. In a normal election, one of the voters holds it, and the winner's log is at least as complete. In a full election every replica compares logs, so the winner has the most complete log that exists.

With fewer than a majority damaged, at least one replica that held the write is undamaged. It can lack the write only through a power loss under interval sync, which REQ-009 AC7 allows. The other way is a disk that loses what it confirmed, which ADR-016 accepts.

**Why recovery ends.** Let all current replicas reach each other, with fewer than a majority damaged. The one with the most complete log then wins a full election. Every other replica copies that log and counts again.

### The checking program

`tools/recovery-model/RecoveryModel.java` contains the recovery steps as a small model, except step 3. In every state it reaches, it checks that:

- no term has two leaders;
- no two replicas commit different entries at the same position;
- every new leader holds all committed entries;
- a leader that could serve a read holds all committed entries;
- once faults stop, the group accepts a write again and no mark remains. It tries one fair order of events from each state.

A missing entry is excused only when no replica holds it any more, a majority lost it, and fewer than a majority lost it through damage. At least one loss was then a power loss under interval sync, or a disk that lost what it confirmed.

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

Each of the twelve cases named `broken-...` contains one deliberate mistake, and the program finds a failure in every one. Most repeat faults that reviews found in earlier versions of these steps.

The program also found two faults that no review had found. The rule that every replica compares logs in a full election corrects the first, and step 6 the second:

- A damaged replica that was partly rebuilt could hold a committed entry, and a full election ignored its log.
- A damaged replica forgot that it had voted in a higher term, and then helped an older leader to commit.

**Not covered by the program:**

- A failed sync, and a crash between two writes to disk. A mark and its loss happen at once in the model.
- A lost `lossNumber`. The model lets the number survive, and step 4 gives the rule that replaces it.
- A confirmation that arrives after a newer one from the same replica. Connections keep the order, and step 4 drops old ones.
- Copies of entries that arrive late. It delivers them at once. Only votes, confirmations and the message of step 9 may be late, the last one only in random walks.
- The question before an election, replica changes, handing over, splits, merges, snapshots, and the choice of a replica after a removal.
- Damage to the log alone, and a longer lost end, except in random walks.
- Groups of five, and wider limits for three, in every order. It walks through them at random. Three replicas with interval sync and two faults, or with a change of the sync policy, are covered only that way.

The simulator of ADR-006 and the crash simulator cover these during development, with the real code.

### Reading

| Read | Steps |
|---|---|
| Key read | The leader notes its commit position. It confirms with a heartbeat that a majority still follows it in its term. It applies up to that position, and reads |
| Strong search on a follower | The follower asks the leader for such a confirmed position, waits until it has applied it, and searches |
| Bounded search | As a strong search, but the follower may use a position that it asked for less than 1 s ago |

Reads that arrive while a heartbeat is under way share the next one. An incomplete replica serves no reads, and its answer to a heartbeat does not count.

### Changing replicas

1. The new replica joins as a learner, which has no vote. It starts marked `damaged`, receives a snapshot (DES-005) and then the log, and becomes whole through steps 6 to 9.
2. When it is whole and less than 1 s of writes behind (proposed), the leader appends the joint `Replicas` entry. From then on, every majority is needed in the old and in the new set.
3. Once that entry is committed, the leader appends the final set. A leader that is not in it hands over first. Replicas that are no longer in it stop, and delete their data once the cluster records confirm the change.

Only one change runs at a time. A new leader that finds a joint entry in its log finishes the change with step 3. Learners never count, also not as "current replicas" in the recovery steps.

### Split

The leader appends `Split` with the hash position and the two new epochs. Applying it gives each replica a second group:

- The second group starts from the replica's own segments at that position, with the same term, vote, set of replicas, `mark` and `lossNumber`. An incomplete replica therefore stays incomplete in both.
- The old leader leads both groups, so requests do not wait for an election.
- The new group's directory is written under a temporary name, synced and renamed. Only then does the replica record that it applied `Split`. After a crash in between, it applies the entry again and keeps a directory that is already there.
- A replica that applies `Split` late finds that the second group has a leader with a higher term, and follows it like any other replica that was behind.

### Merge

Shard A takes over its neighbour B. All decisions are entries in the logs, so every replica reaches the same outcome.

1. `cluster` places the replicas of A and B on the same nodes, and gives this attempt a number.
2. B's leader appends `Freeze` with that number. Once it is committed, B changes no more. Requests for B wait, for at most 1 s.
3. Each node reports when its replica of B is whole and holds the log up to `Freeze`. Only when all nodes have reported does A's leader append `Absorb`. Applying it therefore never depends on what a node happens to hold.
4. A owns both ranges from `Absorb` on. The waiting requests go to A, and B's group ends.

| What fails | Outcome |
|---|---|
| B's leader changes, or B has none | Its next leader goes on from what its log says: frozen if `Freeze` is in it |
| A node does not report within 1 s, or A cannot commit | A's leader appends `AbsorbCancelled` with the number |
| A's leader changes | The new one looks at its log. With neither entry there, it appends `AbsorbCancelled` |
| Both entries reach A's log | The first one counts. Applying the second has no effect |
| B waits for the outcome | B continues only when A has applied `AbsorbCancelled` as the first of the two. Until then its requests wait, and then fail as `UNAVAILABLE`, which may be retried |

In the normal case steps 2 to 4 take less than 1 s (REQ-010 AC4), because each node holds almost all of B before the freeze.

### Removing a dead node

`cluster` (DES-008) asks this module whether a removal can lose a write. For each shard of the dead node:

- The shard still has a majority: the node is replaced by a normal change. Nothing can be lost.
- Otherwise let n be the number of current replicas and m the size of a majority. If at least n − m + 1 whole replicas answer, every acknowledged write is on one of them, because any majority contains at least one. Nothing can be lost. In a cluster of two, one whole replica is enough (REQ-012 AC9). During a joint change this must hold in each set.
- In every other case a write may be lost, and the removal needs confirmation (REQ-012 AC10).

After a removal without a majority, the cluster records name the new epoch and the replica to continue from. It is the one with the most complete log among those that are up: a whole one if there is any, otherwise an `unproven` one. A `damaged` one is never chosen. With none left, the shard starts empty (REQ-012 AC14).

After one lease period, `continueFrom` makes that replica the only one of the group in the new epoch. It removes its mark, and everything in its log counts as committed. All other replicas drop their old state, including their term, and rejoin as learners.

## Constraints

- ADR-005, ADR-006, ADR-016 and ADR-019 decide the structure.
- STD-003 for code.
- The log, how it tells an interrupted write from damage, and snapshots are specified in DES-005. Messages between nodes are specified in DES-010.

## Security

- **Data:** the log and messages carry keys, vectors, metadata and payloads. Messages travel only over connections of current members (ADR-011).
- **Sender:** the replica named in a message must belong to the node whose certificate opened the connection, and must be in the group at that epoch. In a heartbeat for many groups, this is checked for each group.
- **Limits:** a heartbeat message covers at most 10,000 groups (proposed). Terms, positions and loss numbers above 2^62 are refused. DES-010 sets the largest size of each message. Every count is compared with the bytes that are left before memory is allocated.
- **Trust:** Raft assumes that members follow the rules. A member that lies about its mark or term can stop or corrupt the shards it holds. Artemis does not defend against that; the defence is the certificate and node removal.
- **Protected area:** this module decides durability and consistency. Every change to it needs the review lenses of AGENTS.md.
- **Audit:** this module writes no audit events itself. Removals are audited with the cluster records (ADR-018).

A message that fails a check is dropped and counted in a metric.

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Leader stops | Others elect a new one | `NotLeader` or no answer; `query` retries until the deadline |
| A follower is slow or down | The leader goes on with a majority, and sends a snapshot if the log is gone | Nothing |
| No majority | The leader steps down. A full election follows once every replica answers | `NoMajority` |
| Leadership is lost while a write waits | The entry may or may not be committed later | `OutcomeUnknown` |
| Damage in log or segments | Mark, stop serving, rebuild | `Damaged` |
| The mark itself cannot be written | The replica stops and reports it to the cluster records. The node logs that the disk must be replaced | `NotServing` |
| Message from an unknown replica or old epoch | Refused, with the current epoch | `StaleEpoch` |

Every message may be repeated, lost or reordered without harm. Writes are safe to repeat, because putting the same record twice gives the same state (REQ-002 AC9).

**Known limits.** smari accepted the last two on 2026-12-16 (ADR-016):

- After a power loss on all nodes, a shard whose replicas all need the full election waits for every one of them. If one never returns, the operator removes that node (REQ-012 AC10).
- A disk may confirm a sync and then lose the data without a trace. If that hits a majority of replicas, the last writes are gone unnoticed. On a one-node cluster, once is enough.
- A disk may fail so badly that the mark cannot be written, while no other node can be told. If the same disk works again later, without a restart of the operating system, the replica is trusted.

## Performance

| What | Budget (all proposed) |
|---|---|
| Puts on one shard leader | 5,000 per second of 768 dimensions (REQ-021 AC3), in batches of up to 1 MiB |
| New leader after a failure | Within 5 s at p99, of the 10 s in REQ-011 AC4 |
| Confirming a read index | 1 ms at p95 on the reference cluster, inside the 3 ms that ARCH-001 gives the network |
| Idle cost | One heartbeat message per pair of nodes each 200 ms, whatever the number of shards |
| `RaftCore` memory | Under 64 KiB for each idle replica |

## Testing

| What | Criteria | How |
|---|---|---|
| Recovery steps | ADR-016 statements 1 to 6 | The checking program, again after every change to the steps |
| `RaftCore` with replica changes, handing over, splits, merges, snapshots and late messages | REQ-011 AC2, AC9; REQ-010 AC3, AC4; REQ-012 AC3, AC7, AC9, AC10, AC14, AC15 | The simulator of ADR-006, with the same checks and thousands of seeds in each build |
| The schedules of the `broken-...` cases | REQ-011 AC2; REQ-013 AC1 | Simulator tests on the real code, one for each case |
| Every write to disk in recovery step 2, splits, and a failed sync | REQ-009 AC2, AC7 | The crash simulator: stop before and after every sync and rename |
| Node failure, damaged files, no majority | REQ-011 AC3, AC4, AC5; REQ-009 AC4 | Three nodes in one test, while clients write |
| Delay during split and merge | REQ-010 AC3, AC4 | The same, measuring that no request fails or waits over 1 s longer |
| Reads and searches | REQ-013 AC1 to AC3 | Recorded client histories, checked for reads that miss an acknowledged write |
| Checks on messages | REQ-018 AC6, AC7 | One refused message for each check under Security |
| Write rate | REQ-021 AC3 | A load of 30 minutes on the reference cluster (ADR-017) |

## Open questions

- (smari) Confirm these values (all proposed): batches of 1 MiB or 1 ms, 64 MiB of waiting writes, and 1 s for a follower to catch up for a read.
- (smari) Confirm also (proposed): the 1 s lag before a learner may vote, 10,000 groups in a heartbeat, and the performance budgets.
