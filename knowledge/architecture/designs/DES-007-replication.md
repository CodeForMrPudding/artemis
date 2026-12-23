---
id: DES-007
type: design
title: Replication
status: approved
owner: smari
created: 2026-12-16
links:
  ux: [UX-001]
  requirements: [REQ-002, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-018, REQ-019, REQ-021, REQ-028]
  decisions: [ADR-003, ADR-005, ADR-006, ADR-007, ADR-011, ADR-016, ADR-017, ADR-018, ADR-019, ADR-021, ADR-022, ADR-023]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-005, DES-006, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-007]
  changes: [CR-002, CR-004, CR-005, CR-006]
  code: [tools/recovery-model/RecoveryModel.java]
  tests: []
---

## Purpose

The `replication` module keeps every shard on several nodes and lets the rest of Artemis treat it as one. It elects a leader, copies the log, applies committed entries, serves consistent reads and changes the set of replicas.

| Criteria | Part of this design |
|---|---|
| REQ-011 AC2 to AC5; REQ-002 AC8, AC9 | Writing, elections, recovery steps |
| REQ-009 AC2, AC4, AC7; ADR-016 statements 1 to 6 | Recovery steps |
| REQ-009 AC8 | Operations: the error `Damaged` |
| REQ-013 AC1 to AC3 | Reading |
| REQ-011 AC9; REQ-012 AC3, AC7 | Changing replicas, handing over leadership |
| REQ-010 AC3 | Split |
| REQ-012 AC9, AC10, AC14, AC15 | Removing a dead node |
| REQ-018 AC6, AC7 | Security |
| REQ-019 AC2 | Storage allowance, split |
| REQ-021 AC3 | Writing, performance |

The cluster records group (ADR-007) uses the same module. DES-009 adds what is special to it.

**Words used here:**

| Word | Meaning |
|---|---|
| Current replicas | The voting replicas in the newest membership entry of the log. During a joint change, those of the old and of the new set |
| Majority | More than half of the current replicas. During a joint change, more than half of each set |
| Incomplete | Marked `unproven`, `damaged` or `new`: the replica may lack part of the log (ADR-016) |
| Whole | Not incomplete |
| New | A replica that joins. It has no data yet, and it has never voted |
| Replica number | Names one replica of a shard. The cluster records give it out and never reuse it in that shard. A node that gets a shard back gets a new number |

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
| `Replica` | Runs one `RaftCore`. It sends votes and confirmations only after persisting what they promise, and applies only committed entries. It answers reads and searches |
| `GroupHost` | All replicas of a node: ticks, batching, one heartbeat message for each pair of nodes |

`RaftCore.step(Input)` returns an `Output`. The inputs are `Tick`, `Message`, `Propose`, `Persisted`, `ChangeReplicas` and `ReadRequest`. An output lists what to persist, what to send, what to apply, which reads are ready, and a change of role. Each item to send says whether it must wait until the replica has persisted.

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `write` | Shard, epoch, command (for a put: hash, key, vector, metadata, payload, which this module encodes with DES-013), deadline | Position of the committed entry | `NotLeader` with the known leader, `StaleEpoch`, `NotServing`, `NoMajority`, `DiskFull`, `QuotaExceeded`, `Overloaded`, `OutcomeUnknown` |
| `read` | Shard, epoch, key, deadline | Record or not-found | `NotLeader`, `StaleEpoch`, `NotServing`, `NoMajority`, `Damaged`, `DeadlinePassed` |
| `search` | Shard, epoch, query, consistency, deadline | The shard's best k | `StaleEpoch`, `NotServing`, `NoMajority`, `TooFarBehind`, `Damaged`, `Overloaded`, `DeadlinePassed` |
| `changeReplicas` | Shard, epoch, new set | New epoch | `NotLeader`, `StaleEpoch`, `NoMajority`, `ChangeInProgress` |
| `handOver` | Shard, epoch, target | — | `NotLeader`, `StaleEpoch`, `TargetNotReady` |
| `split` | Shard, epoch, hash position, new shard's id, two new epochs (DES-006) | — | as `changeReplicas` |
| `returnAllowance` | Shard, epoch, bytes and records wanted | What was given back, with an id | `NotLeader`, `StaleEpoch`, `NoMajority` |
| `continueFrom` | Shard, new epoch, chosen replica | — | `StaleEpoch` |
| `rowNames` | Shard, epoch, first row, count | The leader's applied position, and for each of its rows its name: key, start position and gone position (DES-004) | `NotLeader`, `StaleEpoch`, `InvalidRange` |
| `batchesFrom` | Shard, epoch, term, first sequence number | The kept link batches from there | `NotLeader`, `StaleEpoch`, `NotKept` |
| `graphFile` | Shard, epoch | The leader's graph as a file, with the position it covers, read in pieces like a snapshot | `NotLeader`, `StaleEpoch`, `NoGraph` |

These errors are expected outcomes, so they are checked exceptions. Failures of disk and network stay `IOException` (STD-003 rule 4). `query` turns them into the codes of UX-001. Every `UNAVAILABLE` in this table names the shard in `missing_shards`:

| Error | When | Retried inside Artemis | What the client sees at the end |
|---|---|---|---|
| `NotLeader`, `StaleEpoch` | The request went to the wrong replica | Yes, with a fresh shard map | `UNAVAILABLE` |
| `NotServing` | No serving lease, the cluster records do not list this replica, or a follower knows no leader to ask for a read position | Yes, on another replica | `UNAVAILABLE` |
| `NoMajority` | The leader cannot confirm itself within one election timeout, or there is none. A write gets this error only before it is in the log | Yes, until the deadline | `UNAVAILABLE` (REQ-011 AC5) |
| `TooFarBehind` | A follower cannot reach the position of the read within 1 s (proposed) | Yes, on another replica | `UNAVAILABLE` |
| `Damaged` | The data for this request is damaged here | Yes, on another replica | `UNAVAILABLE` (REQ-009 AC8) |
| `Overloaded` | Over 64 MiB of writes wait on this shard (proposed). Writes wait longer while the graph's tail is at its limit (ADR-022) | No | `OVERLOADED` |
| `DiskFull` | The leader's disk is `LOW`, and no other whole replica has space: for puts only. Or it is `FULL`: for every write (DES-005) | No | `UNAVAILABLE` |
| `QuotaExceeded` | No storage allowance is left for a put (ADR-019). A delete never gets this error | No | `STORAGE_QUOTA_EXCEEDED` |
| `OutcomeUnknown` | A write was in the leader's log, and the deadline passed or leadership was lost | No | `TIMEOUT` with `outcome_unknown` |
| `DeadlinePassed` | A read or search did not finish in time | No | `TIMEOUT` |
| `ChangeInProgress`, `TargetNotReady` | Another change runs; the target is not whole, or did not catch up in time | Yes, by `cluster` | Nothing |

A write that is already in the log when the majority is lost may still be committed later. It therefore ends as `OutcomeUnknown`, as REQ-011 AC5 says.

### Interfaces that other modules implement

ARCH-001 lists two interfaces that `replication` declares and `metadata` implements (DES-009).

| Interface | Operation | Result |
|---|---|---|
| `RightToServe` | `check(shard, epoch)` | Allowed with the time that is left, or refused: no lease, newer epoch, or replica not listed |
| `StorageAllowance` | `request(shard, bytes, records)` | A granted amount with an id, or none, with the time to wait before asking again |
| | `returned(shard, id, bytes, records)` | Confirmed. The replica repeats it until then |

In the other direction, `metadata` calls `returnAllowance` when it needs unused allowance back (ADR-019). The leader first writes `AllowanceReturned`, then answers.

Both interfaces answer from the node's own memory or within the deadline of the request. A failure counts as refused.

### What is in the log

| Entry | Effect when applied |
|---|---|
| `Put`, `Delete` | Changes a record and the shard's count of records and bytes |
| `Empty` | None; a new leader writes it first |
| `Replicas` | Sets the replicas by number and node: a joint pair of sets, or a final set. It raises the second part of the epoch; only a forced removal raises the first (DES-009) |
| `Split` | Hash position, the new shard's id, new epochs, and the storage allowance of each half. See Split |
| `AllowanceGranted`, `AllowanceReturned` | An id, bytes and records. Changes the shard's storage allowance (ADR-019). An id that was already applied has no effect |
| Cluster records commands, audit events | DES-009; only in those groups |

Applying is deterministic: an effect depends only on the entries before it, never on the clock, the node or local files. Bytes are counted by the encoded size of a record (DES-013), so every replica has the same count.

**Some entries are synced at once,** under every sync policy, and with them everything before. A replica confirms them only after that sync:

- `Replicas`, so that a power loss never makes a replica forget who the others are.
- `Split`, because the second group takes writes of its own as soon as the entry is applied. If the entry were lost, two groups would own the same keys.
- `AllowanceReturned`, because another shard may use that part of the quota next.

### What a replica keeps on disk

The log belongs to `storage` (DES-005). Beside it, a small state file holds the rest. It is written to a temporary file, synced and renamed over the old one, and it carries a checksum.

| Field | Meaning |
|---|---|
| `term`, `votedFor` | Raft's term, and the candidate this replica voted for in it |
| `epoch` | The shard's epoch at the last applied entry |
| `mark` | `whole`, `unproven`, `damaged` or `new` |
| `lossNumber` | Starts at 1. Goes up by one at every loss, also when the replica is already marked |
| `run` | Sync policy of the current or last run, identity of the operating system start, and whether it ended cleanly |

The set of replicas is not in this file. It follows from the newest `Replicas` entry in the log or snapshot, committed or not. When a leader replaces that entry, the one before it applies again.

A replica that lost its whole log knows no set until the leader sends it entries or a snapshot. Until then it may vote, but it never starts an election. It learns from the cluster records only that it should exist.

### Writing

1. The leader checks `RightToServe` and the storage allowance, counting writes that are still under way. While the shard's tail of rows not yet in the graph is at its limit, it holds the write here, within its deadline (ADR-022). Then it appends the command to its log. Before that, `ShardStore.check` accepts the entry (DES-005), and its `order` lies in the range of the shard: the hash of the key, or for an audit event its time (DES-013).
2. It sends the entries and syncs its own log at the same time. Writes that wait together share both, up to 1 MiB or 1 ms (proposed).
3. A follower checks the new entries with `ShardStore.check` and that the entry before them matches, and appends. It confirms only after the entries are durable under its sync policy. When the leader contradicts an entry the follower already applied, recovery step 11 applies.
4. An entry of the leader's own term is committed once a majority holds it durably. The leader counts itself only after its own sync.
5. The leader applies the entry and answers the client.

### Elections

A follower that hears no leader for 1 to 2 s (ADR-006) first asks the others whether they would vote for it. A replica says no when it has heard a leader within the shortest election timeout, 1 s (ADR-006). It also refuses the vote itself in that time, except to the target of a handover, because the leader's lease relies on it (ADR-023). Only with a majority of yes does the follower raise its term, so a cut-off replica does not disturb a working leader.

For a full election, defined below, the yes of every current replica is needed instead, and incomplete replicas answer too.

A replica votes once per term, and only for a candidate whose log is at least as complete as its own. The log with the higher last term is more complete; with equal terms, the longer one is. A vote carries the voter's `mark` and `lossNumber`.

A candidate wins in one of two ways:

- **Normal election:** it is whole, and the whole replicas that voted for it form a majority.
- **Full election:** every current replica voted for it, and fewer than a majority of them are `damaged`. Here incomplete replicas count, and the candidate may be one.

A new leader first appends an `Empty` entry of its own term. It serves reads only after that entry is committed and applied; from then on it may answer under its lease.

### Handing over leadership

The leader hands over when its node loses the serving lease (ADR-005), when a change removes it, or when `cluster` asks. It also does so when its disk is low (DES-005) and another whole replica has space, which replicas report with their heartbeats. Likewise when its graph's tail passes 100,000 rows (proposed) and another whole replica has a short one (ADR-022). It stops taking writes and waits until the target holds every entry of its log. The target must be whole. From this moment the whole handover has one election timeout (ADR-005).

The leader then stops answering under its lease (ADR-023), and tells the target to start an election at once. The target skips the question before an election, and the others vote although they just heard a leader. When the time runs out, the old leader stops leading if it has no serving lease. Otherwise it takes writes again and reports `TargetNotReady`. Waiting writes go to the new leader through `NotLeader`.

### Recovery steps

These steps fulfil the statements of ADR-016. The next section says which of them the checking program covers.

1. **Start.** The replica reads its state file and log.
   - It marks itself `damaged` when the log has damage, the directory is missing, or the state file is unreadable. The same applies when the answers to the node's start question (ADR-007) say that it reported damage before.
   - A replica gets the mark `new` only once, when its node first creates its directory. The node reports this to the cluster records, and the replica takes part only after they have noted it. From then on, a missing directory means `damaged`.
   - The replicas of a new collection's first shards follow the same order, but start whole (DES-006).
   - It marks itself `unproven` when interval sync was used before the restart and nothing proves the log whole. It also does so when it cuts an interrupted group off the end of the log.
2. **Order on disk.**
   - At every loss, the mark and the higher `lossNumber` are synced before anything is cut, dropped or overwritten.
   - At a start, the mark comes first. Then the whole log is synced, because the run before may have left a part unsynced. Only then is the new `run` field written and synced, before the replica confirms any entry.
   - At a clean stop, the log is synced before `run` says that it ended cleanly.
3. **Failed sync.** This counts as damage. The replica marks itself, stops, and reports it to the cluster records, so that the other nodes can remind it later.
4. **Loss numbers.** Every message carries `lossNumber` and `mark`. When a leader sees a higher number, it forgets what that replica confirmed. It ignores confirmations with a lower one. It stops counting any replica whose message carries another mark than `whole`.
   - A leader keeps these notes by replica number, and has none for a replica it has not heard from. The first message of a marked replica therefore always sets a barrier (step 7).
   - When the state file is gone, so is the number. The replica then asks each replica for the highest number it has heard from it, and takes one above.
   - This is safe because a restarted node opens new connections, and a receiver drops everything that still arrives on earlier ones (DES-010).
5. **Rebuild.** An incomplete replica takes entries and snapshots only from the shard's leader. It deletes damaged data only once that leader offers to fill it again. Until then the files stay, because they may be the last copy (REQ-009 AC4).
6. **Ask for terms.** A `damaged` replica may have forgotten a promise it made by voting. Before it counts again, it asks every other current replica for its term and takes over the highest. It must have asked everyone in the newest `Replicas` entry that it holds when it removes its mark.
   - It repeats the question until all have answered, after 1 s at first and up to 30 s later (proposed). All questions between two nodes travel in one message.
   - A `new` replica skips this step. It has never voted, so it can replace a replica that never answers again.
7. **Count again.** For each replica with a new loss number, and for each `new` one, the leader names a barrier: the next entry of its own term that it appends after it learned of the loss. The replica may count again when the barrier is committed without it, and it holds the barrier and all entries before it.
8. **After a full election,** the new leader removes its own mark at once. For the losses named in the votes, the barrier is the leader's first entry, and it need not be committed first.
9. **Remove the mark.** The leader tells the replica its barrier and loss number. The replica removes the mark only if the number is still its own, it holds exactly that entry, and step 6 is done. It syncs its log first. The message may therefore arrive late or twice.
10. **Step down.** A leader without a majority for one election timeout stops leading. This lets a full election start when another replica came back incomplete.
11. **Contradicted.** A follower never replaces an entry that it applied. When the leader's log contradicts one, disks lost it on a majority. The follower marks itself `damaged`, or stays `new`, and rebuilds as in step 5.

**Why no acknowledged write is lost.** Such a write was on a majority. In a normal election, one of the voters holds it, and the winner's log is at least as complete. In a full election every replica compares logs, so the winner has the most complete log that exists.

With fewer than a majority damaged, at least one replica that held the write is undamaged. It can lack the write only through a power loss under interval sync, which REQ-009 AC7 allows. The other way is a disk that loses what it confirmed, which ADR-016 accepts.

**Why recovery ends.** Let all current replicas reach each other, with fewer than a majority damaged. The one with the most complete log then wins a full election. Every other replica copies that log and counts again.

When one replica never returns, a majority of whole ones is enough. They elect a leader in a normal election, and it replaces the missing replica.

### The checking program

`tools/recovery-model/RecoveryModel.java` contains the recovery steps, except step 3, as a small model. It also contains changes of replicas, and `continueFrom` after a removal that loses nothing. It checks that:

- no term has two leaders;
- no two replicas commit different entries at the same position;
- every new leader holds all committed entries;
- a leader that could serve a read holds all committed entries;
- a removal that is called safe loses no committed entry;
- once faults stop, the group accepts a write again, no mark remains, and a change under way is finished;
- with one replica dead and a majority of whole ones left, the group goes on and replaces the dead one.

The last two are tried with one fair order of events. The exhaustive cases check everything in every state. The random walks check these two after every eighth step, and the rest after every step.

**A missing entry is excused** only under these conditions, in one set of replicas:

- no replica of the set holds it any more, and a majority lost it;
- fewer than a majority lost it through damage. So at least one loss was a power loss under interval sync, or a disk that lost what it confirmed.

If disks lose a change of replicas in this way, the program stops following that order of events. This is part of the second known limit, under Failure handling.

Run one case at a time, for example `java -Xmx3g -XX:ActiveProcessorCount=6 tools/recovery-model/RecoveryModel.java two-per-write`. It refuses to start without the limit of 6 cores. `list` names the cases.

Results of 2026-12-16, all with the same version of the program:

| Case | Limits: terms, entries, faults | Explored | Result |
|---|---|---|---|
| `one-per-write` | 4, 5, 4 | 267,969 states, all | No failure |
| `one-interval`, sync policy may change at a restart | 3, 4, 3 | 162,013 states, all | No failure |
| `two-per-write` | 3, 4, 2 | 4,031,238 states, all | No failure |
| `two-interval`, sync policy may change | 2, 3, 2 | 4,051,471 states, all | No failure |
| `three-per-write` | 2, 3, 1 | 10,033,276 states, all | No failure |
| `three-per-write-faults` | 2, 2, 2 | 13,476,372 states, all | No failure |
| `three-interval` | 2, 2, 1 | 17,144,086 states, all | No failure |
| `change-one-to-two`, one replica becomes another one, or two | 3, 5, 2 | 16,618,017 states, all | No failure |
| `change-one-to-two-interval`, the same with interval sync | 2, 5, 1 | 9,331,886 states, all | No failure |
| `change-two-of-three`, two replicas on three nodes | 2, 4, 1 | 18,159,863 states, all | No failure |
| `walk-three-per-write` | 6, 8, 5 | 300,000 random walks, 8,341,323 steps | No failure |
| `walk-three-interval`, sync policy may change | 6, 8, 5 | 300,000 random walks, 8,762,367 steps | No failure |
| `walk-five-per-write` | 6, 8, 5 | 300,000 random walks, 12,930,287 steps | No failure |
| `walk-five-interval`, sync policy may change | 6, 8, 5 | 300,000 random walks, 13,334,954 steps | No failure |
| `walk-change-per-write` | 12, 24, 6 | 300,000 random walks, 39,661,143 steps, 58,696 changes finished, 30,416 removals | No failure |
| `walk-change-interval`, sync policy may change | 12, 24, 6 | 300,000 random walks, 36,940,446 steps, 37,666 changes finished, 23,797 removals | No failure |

"All" means every order of steps within the limits. States are told apart by a 64-bit number, so two of them could be mistaken for one; for the largest case the chance is about 1 in 100,000.

Each of the 19 cases named `broken-...` contains one deliberate mistake, and the program finds a failure in every one. They show that the checks work, not that a search from the start would find each mistake. Most therefore begin with the first steps of a schedule that leads to it.

**The program found four faults that no review had found.** The rule in the second column corrects each:

| Fault | Corrected by |
|---|---|
| A damaged replica that was partly rebuilt held a committed entry, and a full election ignored its log | Every replica compares logs in a full election |
| A damaged replica forgot that it had voted in a higher term, and helped an older leader to commit | Step 6 |
| A learner applied entries that the only voting replica then lost. Nothing said what it does when the next leader contradicts them | Step 11 |
| A learner held a longer log than all voting replicas that were left, so no leader could be elected | A learner gets only committed entries |

**Not covered by the program:**

- A failed sync, and a crash between two writes to disk. A mark and its loss happen at once in the model, and so do the syncs of step 2 at a start.
- A lost `lossNumber`. The model lets the number survive, and step 4 gives the rule that replaces it.
- A confirmation that arrives after a newer one from the same replica. Connections keep the order, and step 4 drops old ones.
- Copies of entries that arrive late. It delivers them at once. Only votes, confirmations and the message of step 9 may be late, the last one only in random walks.
- Searches and key reads on a follower. The model checks only whether a leader could serve a read.
- The question before an election, the message that hands over leadership, splits under either sync policy, storage allowances and snapshots. An election may start at any time in the model, which includes every handover.
- A removal that loses writes, and a removed node that has not yet heard of it. The epochs refuse such a node (ADR-005, ADR-007).
- The cluster records in a change of replicas. The model lets the leader finish a change without them, which allows more orders than the design.
- Damage to the log alone, and a longer lost end, except in random walks.
- Groups of five, changes in groups of three, and wider limits for three, in every order. It walks through them at random. Three replicas with interval sync and two faults, or with a change of the sync policy, are covered only that way.

The simulator of ADR-006 and the crash simulator cover these during development, with the real code.

### Reading

| Read | Steps |
|---|---|
| Key read or strong search on the leader, with a lease | The leader takes its view, then checks that its lease is still valid (Leader lease below). If it is, it reads or searches that view; otherwise it uses a read index |
| Key read or strong search on the leader, with a read index | The leader notes its commit position C, waits until it has applied C, takes its view and reads or searches it. Meanwhile it confirms with a round of heartbeats sent after C was noted that a majority still follows it in its term. It answers when both are done (Leader lease) |
| Strong search on a follower | The follower asks the leader for such a confirmed position, waits until it has applied it, and searches |
| Bounded search | As a strong search, but the follower may use a position that it asked for less than 1 s ago. Without leases on the node (Leader lease), its clock cannot judge that age, so it asks each time, alongside its search |

**The epoch is checked again at the position that is read.** A read or search may wait while a split or a change of replicas is applied. When the shard's epoch at that position differs from the one in the request, it fails with `StaleEpoch`, naming its own, and `query` repeats it. A newer epoch means the request is behind; an older one means this replica is. Without this, a search would return only half of a shard that was just split, or a key twice.

**A view too old for the index.** `index` answers `ViewTooOld` when no live graph of the shard is old enough for the view (DES-004). That happens only when a rebuild ended while the view was being taken. Replication then takes a new view and searches it, with every check above. The new view is past every graph's start, so it repeats only when another rebuild ends while that view is taken, which is far rarer still.

Reads that need a confirmation share rounds as Leader lease says. An incomplete replica serves no reads, and its answer to a heartbeat does not count.

### Leader lease

**When a leader uses its lease** (ADR-023, CR-006). The setting `artemis.replication.lease-reads` decides it on each node:

| Value | Leases are used |
|---|---|
| `auto` (default) | On a physical machine only. A node is virtual when Linux lists the `hypervisor` flag in `/proc/cpuinfo`, or `/sys/hypervisor/type` names one, or `/sys/class/dmi/id/sys_vendor` names a provider of the node's list of cloud and hypervisor vendors, which the node logs at start. A node that cannot read these, runs in a container, or runs on another system than Linux counts as virtual |
| `on` | Always: for machines whose clocks keep counting across a pause (GUIDE-002) |
| `off` | Never |

The node logs its choice at start, and `GetClusterStatus` shows it for each node. Without a lease, every key read and strong search on the leader uses the read index below, and a bounded search on a follower asks the leader each time (Reads).

**The read index alongside the search.** A leader serves no read until the `Empty` entry of its term is committed and applied (Elections). Then, for each read without a lease:

1. It notes its commit position C, waits until it has applied C, and takes its view.
2. It searches that view, and meanwhile confirms that a majority still follows it in its term. The confirmation is a round of heartbeats started at once, not the next one of the 200 ms timer. Reads that arrive before a round is sent join it; a round already sent cannot confirm them, so they start the next round at once. Rounds may overlap, at most 2 for each shard (proposed); a read beyond that joins the next unsent round, which starts when one ends. Each answer to a heartbeat echoes the round's number, so rounds are told apart. A round ends at an answer from a majority, at a higher term, or after 100 ms (proposed). A read waits for one round trip, two at most when 2 rounds are already in flight.
3. It answers only when both are done. A failed confirmation, or a higher term seen meanwhile, discards the result and answers `NotLeader`. A confirmation not done by the request's deadline ends as `DeadlinePassed`. A follower that asks the leader for a position does the same: it searches its view meanwhile, and searches again when its view is older than the position the leader gives. Its second search checks the epoch again, as every read does.


The read lease of ADR-023, with these rules. It is not the serving lease of ADR-007.

- **Start.** For each heartbeat, the leader notes when it sent it, by a clock that is never set (`System.nanoTime`). When a majority, counting itself, has answered that heartbeat in its term, the lease runs until that time plus 900 ms: 90% of the shortest election timeout (proposed).
- **The clock of the day.** The leader also notes the clock of the day at the start. If the two clocks have moved apart by more than 100 ms since then (proposed), the lease has ended. This catches a machine that was suspended, as in ADR-007.
- **Check.** A read or search takes its view first, then compares both clocks with the lease. The check costs well under 1 µs.
- **End.** The lease ends at once when the leader starts a handover, steps down, sees a higher term, or loses its serving lease (ADR-005). A heartbeat every 200 ms renews it.
- **Followers** count the shortest election timeout from when the heartbeat arrived, with the same clock. They refuse votes inside it, as Elections says.
- **After a start.** A replica that starts, or becomes a voter after a change of replicas, neither votes nor starts an election for the shortest election timeout. It may have answered a heartbeat it no longer remembers.
- **The shortest election timeout** is one cluster setting (ADR-006); a node whose value differs refuses to start.

### Graph batches and files

`index` on the leader makes link batches (DES-004). This module sends them to each follower as their own message over the node connection (DES-010), never through the log. Each batch names the leader's term and the shard's epoch; a follower drops one from an older term or another epoch.

- At most 4 batches are in flight to each follower (proposed). When a follower does not keep up, the leader stops sending to it. The follower sees the gap by the sequence numbers and asks for `batchesFrom` (DES-004).
- `batchesFrom` answers from the batches the leader keeps, up to 256 MiB for each shard. Older ones are answered with `NotKept`, and the follower then asks for `graphFile`.
- `graphFile` sends the leader's graph, with the position it covers, after a rebuild or to a replica that has none. It goes in pieces of 1 MiB, at the rate DES-008 gives to snapshots.
- `rowNames` answers from the leader's memory, in parts of at most 100,000 rows (DES-004).

### Changing replicas

1. The cluster records create the new replica with a number of its own. (The replicas of a new collection's first shards start whole instead, DES-006.) It joins as a learner, which has no vote, and starts with the mark `new`. It receives a snapshot (DES-005) and then the log, and becomes whole through steps 7 and 9.
   - A leader sends a learner only committed entries. Otherwise a learner could hold a longer log than every replica that may lead, and refuse them all.
2. When it is whole and less than 1 s of writes behind (proposed), the leader appends the joint `Replicas` entry. The change before must be finished, and the leader must have committed an entry of its own term. From then on, every majority is needed in the old and in the new set.
3. Once that entry is committed, `cluster` writes the joint set and its epoch to the cluster records. A replica that does not know the change is refused from then on (`RightToServe`).
4. When the cluster records confirm step 3, the leader appends the final set. A leader that is not in it hands over first.
5. Once the final entry is committed, `cluster` writes the final set to the cluster records.
6. Replicas that are no longer in the set stop. They delete their data once the cluster records confirm step 5.

Only one change runs at a time, and a split waits for it. A change is finished when the cluster records have confirmed step 5.

**The cluster records catch up with the log.** Each leader compares them with its newest committed `Replicas` or `Split` entry. It does so after its election and then every second (proposed). If they are behind, `cluster` writes that entry again: step 3 for a joint set, step 5 for a final one, and the two shards after a split. A leader that fails between an entry and its step therefore leaves nothing unfinished. Learners never count, also not as "current replicas" in the recovery steps.

| What fails | Outcome |
|---|---|
| A replica never comes back | The change replaces it like any other. The joint entry needs a majority of the old set without it |
| The new replica is lost before step 2 | `cluster` drops it and creates another one with a new number |
| The new replica is lost after step 2 | It is a current replica now. The change goes on if both sets still have a majority |
| The leader changes, or fails before `cluster` has written an entry | The new one goes on from what its log says, as described above |

### Split

The leader appends `Split` with the hash position, the two new epochs and the storage allowance of each half. Each half gets at least what it uses (ADR-019).

**From the moment it appends `Split`, the leader refuses writes to the half that moves,** with `StaleEpoch`. A later leader that has the entry in its log does the same. `query` repeats them until the second group runs, within the 1 s of REQ-010 AC3. Otherwise such a write would follow the split in the wrong log. It would be confirmed and then never found.

Applying the entry gives each replica a second group:

- The second group starts from the replica's own segments at that position, with the same set of replicas, `mark` and `lossNumber`. An incomplete replica therefore stays incomplete in both.
- It also takes over the term and vote that the replica has when it applies the entry. They are never lower than at the split, so no promise is forgotten.
- The old leader leads both groups, so requests do not wait for an election.
- The new group's directory is written under a temporary name, synced and renamed, and then the directory above it is synced. Only then does the replica record that it applied `Split`. After a crash in between, it applies the entry again and keeps a directory that is already there.
- A replica whose first group is damaged later rebuilds that group alone. When it applies `Split` again, it keeps the second group as it is.
- A replica that applies `Split` late may find that the second group has had an election since. It follows that leader like any other replica that was behind.
- A replica that gets a snapshot taken after the split never applies the entry. The snapshot names the splits it contains, with the set of replicas at each. If this replica was in that set and has no directory for the second group, it starts one with the mark `damaged`. That group's leader rebuilds it.

Shards are never merged in v1 (REQ-028).

### Removing a dead node

`cluster` (DES-008) asks this module whether a removal can lose a write. For each shard of the dead node:

- The shard still has a majority: the node is replaced by a normal change. Nothing can be lost.
- Otherwise let n be the number of current replicas and m the size of a majority. If at least n − m + 1 whole replicas answer, every acknowledged write is on one of them, because any majority contains at least one. Nothing can be lost. In a cluster of two, one whole replica is enough (REQ-012 AC9). During a joint change this must hold in each set.
- In every other case a write may be lost, and the removal needs confirmation (REQ-012 AC10).

After a removal without a majority, the cluster records name the new epoch and the replica to continue from. It is the one with the most complete log among the whole and `unproven` ones that are up. These are the "healthy" replicas of REQ-012 AC14. An `unproven` one may hold writes that a whole one lacks. A `damaged` or `new` one is never chosen. With none left, the shard starts empty.

After one lease period, `continueFrom` runs on that replica:

1. It raises its term by one and syncs it in the state file. Every later entry therefore differs from those of the old group.
2. It appends a final `Replicas` entry with the new epoch that names only itself, and syncs it.
3. It removes its mark. Everything in its log counts as committed.

The cluster records repeat the call until the replica confirms it. A replica that already holds an entry with the new epoch goes on after the last step it finished.

All other replicas of the old group drop their state. Their nodes join again as new replicas with new numbers.

## Constraints

- ADR-005, ADR-006, ADR-016, ADR-019 and ADR-023 decide the structure. ADR-021 and ADR-022 decide what this module carries for `index`.
- STD-003 for code.
- The log, how it tells an interrupted write from damage, and snapshots are specified in DES-005. Messages between nodes are specified in DES-010.

## Security

- **Data:** the log and messages carry keys, vectors, metadata and payloads. Messages travel only over connections of current members (ADR-011).
- **Sender:** the replica named in a message must belong to the node whose certificate opened the connection, and must be in the group at that epoch. In a heartbeat for many groups, this is checked for each group. A request to start an election must come from the leader of the replica's current term and name that replica as the target.
- **Graph messages:** a link batch, `rowNames` answer or graph file is accepted only from the leader of the follower's current term, at the current epoch. `index` checks its content before use (DES-004).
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
| The leader's lease ends, or its clocks disagree | Reads and searches use a read index until a heartbeat renews the lease | Nothing; one round trip longer, two at most (Leader lease) |
| Writes outrun the building of the graph | The leader holds new writes at the tail limit (ADR-022) | Writes wait, within their deadline |
| A follower misses link batches | It asks for `rowNames` and catches up; its tail is longer meanwhile | Nothing |

Every message may be repeated, lost or reordered without harm. Writes are safe to repeat, because putting the same record twice gives the same state (REQ-002 AC9).

**Known limits.** smari accepted the second and third on 2026-12-16 (ADR-016), and the two points below the second on 2026-12-17:

- After a power loss on all nodes, a shard whose replicas all need the full election waits for every one of them. If one never returns, the operator removes that node (REQ-012 AC10).
- A disk may confirm a sync and then lose the data without a trace. If that hits a majority of replicas, the last writes are gone unnoticed. On a one-node cluster, once is enough.
  - Damage elsewhere adds up with it. One replica that is damaged and one that loses data this way can together be every holder of a write.
  - The lost data may also be the last change of replicas, or a split. Members of the old set may then elect a leader of their own. It is refused once its node has seen the new epoch in the cluster records, at most 10 s later (ADR-007). After a lost split, the epoch refuses the old group in the same way.
- A disk may fail so badly that the mark cannot be written, while no other node can be told. If the same disk works again later, without a restart of the operating system, the replica is trusted.

## Performance

| What | Budget (all proposed) |
|---|---|
| Puts on one shard leader | 5,000 per second of 768 dimensions (REQ-021 AC3), in batches of up to 1 MiB |
| New leader after a failure | Within 5 s at p99, of the 10 s in REQ-011 AC4 |
| A read or search under a lease | No message; the check takes under 1 µs |
| Confirming a read index, without a lease | 0.5 ms at p99 on the reference cluster. On the cloud reference cluster: hidden behind the search in one zone, 1.5 ms at p99 across zones (ARCH-001, proposed) |
| Link batches to one follower | About 2 KiB for each inserted row (estimate) |
| Idle cost | One heartbeat message per pair of nodes each 200 ms, whatever the number of shards |
| `RaftCore` memory | Under 64 KiB for each idle replica |

## Testing

| What | Criteria | How |
|---|---|---|
| Recovery steps and changes of replicas | ADR-016 statements 1 to 6 | The checking program, again after every change to the steps |
| `RaftCore` with replica changes, handing over, splits, snapshots and late messages | REQ-011 AC2, AC9; REQ-010 AC3; REQ-012 AC3, AC7, AC9, AC10, AC14, AC15 | The simulator of ADR-006, with the same checks and thousands of seeds in each build |
| The schedules of the `broken-...` cases | REQ-011 AC2; REQ-013 AC1 | Simulator tests on the real code, one for each case |
| Every write to disk in recovery step 2, splits, returned allowances, `continueFrom`, and a failed sync | REQ-009 AC2, AC7 | The crash simulator: stop before and after every sync and rename, under both sync policies |
| Node failure, damaged files, no majority | REQ-011 AC3, AC4, AC5; REQ-009 AC4 | Three nodes in one test, while clients write |
| Delay during a split | REQ-010 AC3 | The same, measuring that no request fails or waits over 1 s longer |
| A leader fails after each entry of a change or split, before the cluster records know it | REQ-012 AC3, AC7; REQ-010 AC3 | The next leader brings the cluster records up to date, requests succeed again, and removed replicas delete their data |
| Requests that meet a split | REQ-010 AC3; REQ-002 AC3, AC8; REQ-004 AC10 | Writes, reads and searches on both halves at every step of a split. Each confirmed write is found, and no search misses a record |
| Reads and searches | REQ-013 AC1 to AC3 | Recorded client histories, checked for reads that miss an acknowledged write |
| Damaged data under a read or search | REQ-009 AC8 | Damage one replica, then all of them: first a normal answer, then `UNAVAILABLE` |
| Success only after a majority; repeated writes | REQ-002 AC8, AC9 | Delay the followers and watch the answer; send the same put and delete twice and compare the replicas |
| Storage allowance | REQ-019 AC2 | Grant, use up, call back and split an allowance, with a leader change after each step |
| Checks on messages | REQ-018 AC6, AC7 | One refused message for each check under Security |
| Write rate | REQ-021 AC3 | A load of 30 minutes on the reference cluster |
| Leader lease | REQ-013 AC1, AC2; ADR-023 | The simulator of ADR-006 with clocks that drift by up to 10%, stand still, and jump: no read misses an acknowledged write. A suspended leader, a handover during a read, a vote asked inside a lease, and a follower that restarts inside one |
| Graph batches and files | REQ-011 AC9 | Lost, repeated, reordered and old-term batches; a follower that falls behind; a leader change while a graph file travels |

## Open questions

- (smari) Confirm these values (all proposed): batches of 1 MiB or 1 ms, 64 MiB of waiting writes, and 1 s for a follower to catch up for a read.
- (smari) Confirm also (proposed): the 1 s lag before a learner may vote, and 1 s to 30 s between questions for terms.
- (smari) Confirm also (proposed): 10,000 groups in a heartbeat, a comparison with the cluster records every second, and the performance budgets.
- (smari) Confirm the lease (proposed): 900 ms from the heartbeat's sending, 100 ms of disagreement between the clocks, and 4 link batches in flight. Also a handover when the tail passes 100,000 rows.
