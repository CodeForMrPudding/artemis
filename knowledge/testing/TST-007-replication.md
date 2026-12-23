---
id: TST-007
type: test-spec
title: Replication — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-002, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-018, REQ-019, REQ-021]
  designs: [DES-007]
  ux: [UX-001, UX-002]
  changes: [CR-002, CR-004, CR-006]
  tests: []
---

## Scope

The `replication` module of DES-007: `RaftCore`, writing, elections, handing over, the recovery steps 1 to 11, reading, changing replicas, split, storage allowances and `continueFrom` after removing a dead node. Replication and consensus are a protected area (AGENTS.md), so each statement of ADR-016 and each recovery step has a case.

Three tools test it, each at its own level:

| Tool | What it runs | Where |
|---|---|---|
| The checking program `tools/recovery-model/RecoveryModel.java` | A model of the recovery steps and changes of replicas | I-1 |
| The simulator of ADR-006 | The real `RaftCore` with simulated time, clocks, disks and network, from seeds | U-1 to U-23 |
| The crash simulator of TST-005 | The real code with a model disk | I-2 |

Choosing which node to remove, and deciding a removal, is in TST-008 and TST-009.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-002 AC3 | I-4 |
| REQ-002 AC8 | U-2, F-4 |
| REQ-002 AC9 | U-3, F-4 |
| REQ-004 AC10 | I-4 |
| REQ-009 AC2 | I-1, I-2, U-7 |
| REQ-009 AC4 | U-9, F-1 |
| REQ-009 AC7 | I-2, U-8 |
| REQ-009 AC8 | F-3 |
| REQ-010 AC3 | U-12, I-4, P-3 |
| REQ-011 AC2 | U-1, U-2, U-6 |
| REQ-011 AC3 | F-1 |
| REQ-011 AC4 | F-1, P-2 |
| REQ-011 AC5 | U-4, F-2 |
| REQ-011 AC9 | U-11, U-26, U-30 |
| REQ-012 AC3 | U-11, I-3 |
| REQ-012 AC7 | U-11, I-3 |
| REQ-012 AC9 | U-14 |
| REQ-012 AC10 | U-14 |
| REQ-012 AC14 | U-15 |
| REQ-012 AC15 | U-15 |
| REQ-013 AC1 | U-10, I-5, U-20, U-24, U-25 |
| REQ-013 AC2 | U-10, I-5, U-20, U-21, U-24, U-25, U-28, U-29 |
| REQ-013 AC3 | U-10, I-5, U-29 |
| REQ-018 AC6 | S-1 |
| REQ-018 AC7 | S-1 |
| REQ-019 AC2 | U-13 |
| REQ-021 AC3 | P-1 |
| REQ-021 AC2 | U-20, P-5 |
| REQ-021 AC7 | U-23 |
| REQ-021 AC8 | U-29, P-6 |
| REQ-021 AC12 | U-30 |
| REQ-009 AC10 | U-30 |

ADR-016 statements, which this design fulfils:

| Statement | Cases |
|---|---|
| 1 No loss | I-1, I-2, F-1, F-4, C-1 to C-13 |
| 2 No false count | U-1, U-1b, U-6e, U-11, U-11c |
| 3 It is remembered | U-6, U-6a, C-1, C-2 |
| 4 Trust needs proof | U-6, U-7, U-7a |
| 5 Recovery ends | U-1b, U-6g, I-1 |
| 6 Everywhere the same | U-11 to U-11d, U-12 to U-12d; the records group in TST-009 I-3 |

## Unit

Unit cases run the real `RaftCore` in the simulator of ADR-006: thousands of seeds in each build, with messages lost, repeated, delayed and reordered. Every case also checks the invariants of I-1: one leader for each term, no two committed entries at one position, every new leader holds every committed entry.

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Elections | Leaders fail at random; replicas `whole`, `unproven`, `damaged` and `new` | Only whole replicas count for a majority, except in the full election; the invariants hold |
| U-1a | The question before an election | A replica cut off and returning while the leader works; replicas that heard the leader 0.9 s and 1 s ago | It does not disturb the leader; the first says no, the second yes |
| U-1b | Full election | Every current replica answers; a majority is damaged; one never returns | It needs the yes of every current replica; it is refused with a majority damaged; it waits for the missing one |
| U-1c | A replica that lost its whole log | It knows no set yet | It may vote, but never starts an election |
| U-2 | `write` | Followers delayed | Success only after a majority of whole replicas holds the entry durably |
| U-2a | Writing | Entries whose `order` lies outside the shard's range, on the leader and on a follower; entries arriving together; `RightToServe` and `StorageAllowance` that fail or time out | Refused by `ShardStore.check` on both; batches of up to 1 MiB; a failed or late answer counts as a refusal |
| U-3 | Repeats | The same put and the same delete sent twice | The replicas end in the same state as after one |
| U-4 | Errors of `write`, `read`, `search` | Each error of the table of DES-007 caused once | The error, and whether `query` retries, as the table says |
| U-5 | `OutcomeUnknown` | The deadline passes, or leadership is lost, after the entry is in the log; the majority is lost before and after that | `OutcomeUnknown` once in the log; `NoMajority` only before |
| U-6 | Step 1, start | A damaged log; a missing directory; an unreadable state file; earlier damage named in the answers to the start question; a first creation; interval sync before the restart; an interrupted group cut off; a replica of a new collection's first shard | `damaged`, `damaged`, `damaged`, `damaged`, `new` once and only after the records noted it, `unproven`, `unproven`; which starts whole (DES-006) |
| U-6a | Step 3, failed sync | A sync of the log fails | The replica marks itself, stops, and reports to the cluster records |
| U-6b | Step 4, loss numbers | A message with a higher number, one with a lower number, one with another mark; a lost state file | The leader forgets the confirmations, ignores the old one, stops counting the marked one; the replica takes one above the highest any replica heard |
| U-6c | Step 5, rebuild | An incomplete replica offered entries by a follower, and by the leader | Only the leader's are taken; damaged files are deleted only when the leader offers to fill them |
| U-6d | Step 6, ask for terms | A `damaged` replica with one replica that never answers; a `new` replica; the repeat schedule | The first keeps asking, from 1 s up to 30 s, and counts only after all answered; the second skips the step; the first repeat after 1 s, repeats never more than 30 s apart |
| U-6e | Steps 7 and 9, barrier and mark | Barrier committed without the replica; the removal message late, twice, and with an old loss number | The mark is removed only with that number, that entry held and step 6 done, after a sync of the log |
| U-6f | Step 8, after a full election | A full election with losses named in the votes | The leader removes its own mark at once; the barrier is its first entry |
| U-6g | Step 10, step down | A leader without a majority for one election timeout | It stops leading; a full election can start |
| U-6h | Step 11, contradicted | The leader's log contradicts an entry a follower applied | The follower marks itself `damaged`, or stays `new`, and rebuilds |
| U-6i | The broken schedules | Each of the 19 `broken-...` schedules of the checking program, on the real code | No committed entry is lost |
| U-7 | ADR-016 statement 4 | Per-write sync, then a restart with nothing else lost | The replica is not marked `unproven` |
| U-7a | ADR-016 statement 4, interval sync | Interval sync, then: a clean shutdown and restart; a restart of the process without a restart of the operating system; a restart of the operating system without a clean shutdown | Whole; whole; `unproven` |
| U-8 | Interval sync | Power loss on one and on several replicas under interval sync | A missing entry is excused only as DES-007 says |
| U-9 | Damage | A damaged log or segment on one replica | It marks itself, stops serving, and is rebuilt only from the leader (step 5) |
| U-10 | `read`, `search` | Strong reads and searches with a read index; bounded searches with a position under 1 s old; a follower too far behind; a follower that reaches the read position in 0.9 s, and one that does not within 1 s | The read reflects every write acknowledged before it began; bounded misses at most the last second; `TooFarBehind` past 1 s; the first serves; the second gives `TooFarBehind` |
| U-10a | A new leader | Reads right after an election | Served only after the leader's first entry of its term is committed |
| U-10b | Reads that share a heartbeat | A read that arrives just after a heartbeat was sent; the leader deposed before the next heartbeat | The read waits for the next heartbeat; the deposed leader does not serve it |
| U-11 | `changeReplicas`, `handOver` | Add, move and remove replicas; hand over to a target that is behind | A new replica never counts until whole, and no request waits for it; `TargetNotReady` for the target |
| U-11a | When a change may start | A change while another runs; before the leader's entry of its term is committed; with a learner more than 1 s behind; learners 0.9 s and 1 s behind | `ChangeInProgress`, wait, `TargetNotReady`, as DES-007 says; the joint entry starts with the first, not the second |
| U-11b | Handing over | The leader loses its lease; a change removes it; its disk is `LOW` with another whole replica that has space; a target that does not take over within one election timeout | It hands over in the first three cases, and the other voters vote although they just heard a leader. A target that does not take over within one election timeout gives `TargetNotReady`, and a leader without a lease stops leading |
| U-11c | Learners and the set | A learner during a change; the newest `Replicas` entry, committed or not, then replaced by a new leader; the records behind the log | A learner gets only committed entries and never counts, also not in the recovery steps; the set follows the newest entry, and the one before applies again when it is replaced; the leader compares the records with its log after its election and every second, and writes the missing step |
| U-11d | What fails during a change | A replica that never returns; the new replica lost before step 2; lost after step 2; the leader changes before `cluster` writes an entry | Replaced like any other, the joint entry needing a majority of the old set without it; dropped and created again with a new number; a current replica, and the change goes on while both sets have a majority; the new leader goes on from its log |
| U-12 | `split`: writes to the moving half | Writes to the moving half started just before and after `Split` is appended, with a leader change after each step | From the append, the leader and every later leader refuse them with `StaleEpoch`; every write confirmed on either half is found later |
| U-12a | `split`: reads that wait | A read and a search that wait while `Split` is applied | The epoch is checked again at the position read, giving `StaleEpoch`; no search returns half a shard or a key twice |
| U-12b | `split`: the second group | Replicas `whole`, `unproven` and `damaged` apply `Split` | The second group keeps the mark, `lossNumber`, term and vote of the replica; the old leader leads both |
| U-12c | `split`: late and rebuilt replicas | A replica applies `Split` after the second group had an election; a replica rebuilds its first group and applies `Split` again | It follows the second group's leader; it keeps the second group as it is |
| U-12d | `split`: snapshots | A replica gets a snapshot taken after the split, with and without a directory for the second group | Without one, it starts the second group `damaged`, and that group's leader rebuilds it |
| U-13 | Storage allowance | Grant, use up, call back and split an allowance, with a leader change after each step; a put exactly at the allowance | The put at the allowance succeeds; one past it gets `QuotaExceeded`; a delete never does; the sum never passes the quota |
| U-14 | Can a removal lose a write? | Shards with and without a majority; n − m + 1 whole replicas, and one fewer; a cluster of two; a joint change | Safe exactly as DES-007 says; otherwise confirmation is needed |
| U-15 | `continueFrom` | Repeated calls, and a crash after each of its three steps; no healthy replica left | The chosen replica goes on and accepts writes; others drop their state; the shard starts empty without one |
| U-16 | Late messages | Messages of old terms, old epochs and removed replicas | `StaleEpoch`, or dropped and counted in a metric |
| U-17 | A follower slow or down | A follower that falls behind the kept log | The leader goes on with a majority and sends a snapshot |
| U-18 | The mark cannot be written | The state file cannot be written when a loss is found | The replica stops and reports to the cluster records; `NotServing`; the node logs that the disk must be replaced |
| U-19 | Determinism of the apply path | The same log applied on three replicas, one of them from a snapshot | The same records, counts, epochs and allowances on all three |
| U-20 | Leader lease | Clocks that drift by up to 10%, stand still, and jump; a leader suspended between its view and its check; heartbeats answered late; a new leader before its `Empty` entry is applied | No read or search misses a write acknowledged before it began; the lease runs 900 ms from the heartbeat's sending; when the two clocks disagree by over 100 ms, or before the `Empty` entry is applied, the leader uses a read index |
| U-21 | Votes inside a lease | A candidate asks for a vote less than the shortest election timeout after a heartbeat; the target of a handover asks | The first is refused; the handover target gets it, after the old leader stopped answering under its lease |
| U-22 | Graph messages | Link batches from a non-leader, an older term and another epoch; more than 4 in flight; a follower that falls behind; a graph file during a change of leader | Only the current leader's batches are accepted; batches not sent are dropped and the follower asks for `rowNames`; a graph file from an old leader is refused |
| U-23 | Holding writes at the tail limit | Writes while `index` reports the tail at its limit; deadlines that pass while held | Writes wait before the log and enter it when the tail is below; a write whose deadline passes is answered with `DeadlinePassed` and never enters the log |
| U-24 | The end of a lease | A leader that steps down, sees a higher term, loses its serving lease, or starts a handover while reads are under way | From that moment no read or search is answered under the lease; reads whose check passed before it answer from their view; later ones use a read index or are refused |
| U-25 | A start inside a lease | A follower that answered a heartbeat restarts at once; a learner that becomes a voter; a new collection's first replicas | None of them votes or starts an election for the shortest election timeout; no read misses an acknowledged write; a node with another election timeout refuses to start |
| U-26 | Kept batches | `batchesFrom` for kept batches, for batches past the 64 MiB kept, and across a change of term | The kept ones in order; `NotKept` otherwise, after which the follower asks for `graphFile` |
| U-27 | Handover for a long tail | A leader whose tail passes 100,000 rows, with and without a whole replica whose tail is short | It hands over to that replica; without one it keeps leading, and its searches stay correct |
| U-28 | When leases are used | `artemis.replication.lease-reads` at `auto` with the `hypervisor` flag, with a provider in `sys_vendor`, with neither, and with the files unreadable; at `on` and `off` | `auto` uses leases only with neither sign, and an unreadable file counts as virtual; `on` and `off` as set; the choice is logged and shown in `GetClusterStatus` |
| U-29 | The read index alongside the search | In the simulator of ADR-006: a confirmation that succeeds after the search, before it, and fails during it; a higher term seen during the search; a new leader before its `Empty` entry is applied; a leader whose applied position is below C; a read that arrives while a round is in flight, and one before a round is sent; more reads than 2 rounds in flight; a confirmation still open at the deadline; a follower's bounded search without leases, with its view older and newer than the leader's position; a leader paused with both clocks standing still, without leases | An answer only after the confirmation; a failed one or a higher term discards the result and answers `NotLeader`; no read before the `Empty` entry; the leader waits to apply C; the in-flight round does not confirm the late read, which starts the next round at once and waits one round trip at most; no more than 2 rounds in flight per shard, answers matched by round number; `DeadlinePassed` at the deadline; the follower searches again when its view is older, with the epoch checked; no read misses an acknowledged write |
| U-30 | A lost disk and a lost zone | In the simulator, 3 replicas in 3 failure domains: one node returns with an empty data directory while the others take writes; the node of one domain lost for good; two nodes lost at once | The empty node rejoins, its replicas count as damaged and are copied again, with no acknowledged write lost; a lost domain loses no acknowledged write, and every shard serves again after failover; with two lost at once, no replica reports data it does not have, and a replica missing its directory marks itself damaged (DES-007 Start), and a shard without a whole majority is unavailable instead of serving (REQ-011 AC5) |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-011 AC3, AC4; REQ-009 AC4 | Three nodes in one test while clients write: stop the leader of a shard; damage the files of one replica | No acknowledged write is lost; writes succeed again within 10 s; the damaged replica is rebuilt |
| F-2 | REQ-011 AC5 | Stop two of three replicas | Writes and key reads get `UNAVAILABLE` naming the shard; a write already in the log gets `TIMEOUT` with `outcome_unknown` |
| F-3 | REQ-009 AC8 | Damage one replica, then all of them, under reads and searches | First a normal answer, then `UNAVAILABLE` |
| F-4 | REQ-002 AC8, AC9 | Delay the followers and watch when a put succeeds; send the same put and delete twice | Success only after a majority; the replicas are equal |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | The checking program | `java -Xmx3g -XX:ActiveProcessorCount=6 tools/recovery-model/RecoveryModel.java <case>` for every case that `list` names, one at a time, and its 19 `broken-...` cases | No failure in the cases; a failure in every broken case. It runs after every change to the recovery steps or to changes of replicas |
| I-2 | Crash simulator of TST-005 and `replication` | The crash points below, under both sync policies | Each as its row says; no committed entry lost, except as REQ-009 AC7 allows |

### Crash points

The crash simulator of TST-005 stops the real code before and after each sync and rename of these steps.

| Case | Crash point | What the next start must find |
|---|---|---|
| C-1 | A loss found: before and after the mark and the higher `lossNumber` are synced | Before: nothing was cut, dropped or overwritten. After: the mark holds, and the cut may follow |
| C-2 | A start: after the mark, before the whole log is synced | The mark holds; the next start syncs again |
| C-3 | A start: after the log sync, before the new `run` is synced | No entry was confirmed in this run |
| C-4 | A clean stop: before and after the log sync, and after `run` says it ended cleanly | The run counts as clean only when the log was synced first |
| C-5 | `writeState` of term and vote: before and after the rename | The old or the new term and vote; never a vote forgotten after it was sent |
| C-6 | `Split` applied: at each step of DES-005; a power loss under interval sync after `Split` was confirmed | As TST-005 C-12 to C-14, and the epochs of the two shards agree with the log; the confirmed `Split` survives the power loss |
| C-7 | Allowance returned: before and after the entry is synced | The allowance counted once, on one side |
| C-8 | `continueFrom`: after each of its three steps | The call repeated goes on after the last finished step |
| C-9 | `Replicas` entry under interval sync: before and after its sync | Once confirmed, a power loss never makes the replica forget its set |
| C-10 | Step 9: before and after the log sync, and before and after the mark is removed | The mark is gone only when the log was synced first; a repeated message after the restart removes it |
| C-11 | Step 6: after the highest term is adopted, before the mark is removed | The adopted term is still there |
| C-12 | Step 5: during a rebuild from the leader | Damaged files were deleted only after the leader offered to fill them; the rebuild starts again; the replica stays incomplete |
| C-13 | A failed sync, under each sync policy | The replica marks itself `damaged`, stops, and reports (step 3) |
| I-3 | `replication` and the cluster records | A leader fails after each entry of a change or split, before the cluster records know it | The next leader brings the records up to date; removed replicas delete their data; requests succeed again |
| I-4 | `replication`, `query` and storage | Writes, reads and searches on both halves at every step of a split | Each confirmed write is found; no search misses a record; exact searches equal those over one shard |
| I-5 | Recorded histories | Client histories of reads, searches and writes with faults | No read misses a write acknowledged before it began; bounded searches miss at most the last second |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Sender and membership | One refused message for each check under Security of DES-007: a replica of another node; a replica not in the group's set; a group at another epoch; an election request from a replica that is not the leader, or naming another target; one bad group among many in a heartbeat; an election request from the leader of an older term | Refused and counted; the valid groups of the heartbeat are handled; nothing else changes; the request from the older term's leader is refused and counted |
| S-2 | Bounds | Terms, positions and loss numbers at 2⁶² and above 2⁶²; heartbeats for 10,000 and 10,001 groups; counts larger than the bytes left; allocated bytes counted as in TST-013 S-3 | The largest valid values are accepted; the others refused before memory is allocated |
| S-3 | Data in logs, errors and metrics | Logs, errors and metric labels of the cases above with marker bytes in records | No key, vector, metadata or payload |

## Performance

Budgets of DES-007 (proposed), on the reference cluster.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | 5,000 puts per second on one shard leader, 768 dimensions | 30 minutes at the default sync policy | Sustained (REQ-021 AC3) |
| P-2 | A new leader within 5 s at p99 | Leaders stopped at random under load | Within the budget, inside the 10 s of REQ-011 AC4 |
| P-3 | No request fails or waits over 1 s longer during a split | Load during a split | Within the budget (REQ-010 AC3) |
| P-4 | ~~A read index in 1 ms at p95; one heartbeat per pair of nodes each 200 ms; under 64 KiB for each idle replica~~ | Retired by CR-004. See P-5 | — |
| P-5 | A read or search under a lease: no message, a check under 1 µs; a read index without a lease in 0.5 ms at p99; one heartbeat per pair of nodes each 200 ms; under 64 KiB for each idle replica | 10,000 idle shards, then reads on 100 shards | Within the budgets |
| P-6 | A strong search on a virtual node, one zone: within ARCH-001's cloud budget, the read index hidden behind the search (proposed) | The cloud reference cluster of TST-014 P-12 | Within the budget |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O6 A node goes down, for the shards it led | Stop a node under load | Its shards elect new leaders and accept writes within 10 s |
| UC-2 | UX-002 O7 Restart after a crash, recovery from other replicas | Damage one replica and restart its node | The node logs "Damage found, repairing", the replica is rebuilt, and the node becomes ready |

## Test data and environments

- The simulator of ADR-006, with seeds that every failure prints.
- The checking program, run one case at a time within 3 GB and 6 cores (smari, 2026-12-16).
- Three nodes in one test process for F-1 to F-4, and the reference cluster for P-1 to P-3 and P-5.
- Random records; no real data and no secrets.
