---
id: TST-009
type: test-spec
title: Cluster records — test specification
status: proposed
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-009, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  designs: [DES-009]
  ux: [UX-001, UX-002]
  changes: [CR-002, CR-006]
  tests: []
---

## Scope

The `metadata` module of DES-009: the records group and every node's copy, commands and their rules, changes that every node must know, the serving lease, voters, forming and joining, removing nodes without a majority, credential records, allowances and audit events. The records, the shard map and the removal protocol are protected areas (AGENTS.md).

`tools/records-model/records_model.py` checks the removal protocol as a model; the simulator of ADR-006 runs the real code. How `security` compares secrets is in TST-012; which node to remove is in TST-008.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC1 | U-1, F-1 |
| REQ-001 AC2 | U-1 |
| REQ-001 AC3 | U-1 |
| REQ-001 AC4 | U-1 |
| REQ-001 AC5 | U-1, F-1 |
| REQ-001 AC6 | U-1, F-1 |
| REQ-001 AC7 | U-1 |
| REQ-001 AC8 | U-4 |
| REQ-001 AC9 | U-9 |
| REQ-001 AC10 | U-2 |
| REQ-009 AC4 | U-8 |
| REQ-012 AC2 | U-8 |
| REQ-012 AC9 | U-7, U-16, I-1 |
| REQ-012 AC10 | U-7, I-1 |
| REQ-012 AC11 | U-7, I-1 |
| REQ-012 AC12 | U-5, F-3 |
| REQ-012 AC14 | U-7, U-16, I-1 |
| REQ-012 AC15 | U-7 |
| REQ-014 AC1 | U-6 |
| REQ-014 AC2 | U-6 |
| REQ-014 AC3 | U-6 |
| REQ-014 AC4 | U-2 |
| REQ-014 AC8 | U-2 |
| REQ-014 AC9 | U-2 |
| REQ-015 AC4 | U-5 |
| REQ-015 AC6 | U-5, U-18 |
| REQ-016 AC1 | U-9 |
| REQ-016 AC2 | U-5, U-9, F-2 |
| REQ-016 AC3 | S-1 |
| REQ-016 AC4 | U-9 |
| REQ-016 AC5 | U-1, U-9 |
| REQ-016 AC6 | U-9 |
| REQ-016 AC7 | U-1, U-9 |
| REQ-016 AC8 | U-5, U-18, U-22 |
| REQ-016 AC9 | U-9, F-3 |
| REQ-017 AC1 | U-9 |
| REQ-017 AC2 | U-5, F-2 |
| REQ-017 AC3 | U-9 |
| REQ-017 AC4 | U-11 |
| REQ-017 AC5 | U-9, U-11 |
| REQ-017 AC6 | U-9 |
| REQ-017 AC7 | U-1, U-4 |
| REQ-017 AC8 | U-1 |
| REQ-017 AC9 | U-9 |
| REQ-017 AC10 | U-9 |
| REQ-017 AC11 | U-9 |
| REQ-017 AC12 | U-9 |
| REQ-018 AC5 | Not tested here: TST-001 U-16 and TST-012 U-11 |
| REQ-018 AC7 | U-6, S-2 |
| REQ-019 AC1 | U-10 |
| REQ-019 AC2 | U-10 |
| REQ-019 AC3 | U-10 |
| REQ-019 AC4 | U-10 |
| REQ-020 AC1 | U-11 |
| REQ-020 AC2 | S-1 |
| REQ-020 AC3 | U-12 |
| REQ-020 AC4 | U-11 |
| REQ-020 AC5 | U-11, I-2 |
| REQ-020 AC6 | U-12 |
| REQ-020 AC7 | P-5 |
| REQ-020 AC8 | I-2 |
| REQ-020 AC9 | U-12 |
| REQ-020 AC10 | U-11 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Rules of each command | Each command against copies in memory, and pairs of commands in both orders: create a collection twice, with another dimension, with bad names and dimensions; drop and drop again; the first and the recovery credential; revoking the last cluster admin, also twice at once | One applied and the other refused, with the codes of UX-001 and UX-002; the last cluster admin is never revoked |
| U-2 | What the records hold | Members, collections, shards and their state after changes; describing a collection; status with more than 1,000 shards counted | Each record as DES-009 lists; a description with name, dimension, metric, index settings, the caller's permissions and record count; status names up to 1,000 shards and says when there are more |
| U-3 | Same result everywhere | Random commands from a seed on three copies, one of them started again from a manifest | The copies are equal at each version |
| U-4 | Changes every node must know | Create, drop and create again, with one node cut off at each moment | No node serves the old state after success; old permissions never apply to the new collection |
| U-5 | Serving lease | Simulated clocks that stand still, jump and drift; a leader change at each step | A node without a lease serves nothing but status and removal; revocations and permission changes hold within 10 s; readiness reports `not serving` |
| U-6 | Forming and joining | 1 to 5 nodes started in every order, with crashes while forming, different seeds and lost messages; the question of a starting node, with members that answer, that are silent for 4.9 s and for 5 s, and an answer that it is no longer a member; a forming node that fails before others join | Never more than one cluster; a single node forms a one-node cluster; a node joins without restarts; a stranger may only ask what DES-009 allows; it goes on once a majority counting itself answered and each other one answered or was silent for 5 s; it stops when no longer a member; the others report not ready with `seeds unreachable` until it returns; every join is the event `node.join` |
| U-7 | Removal without a majority | The simulator of ADR-006: 2 to 5 nodes, two removals at once, a crash after each step, nodes that return one by one and together | Removal is refused or confirmed as REQ-012 AC9 and AC10 say; removed nodes never serve once they reach a member; every listed shard accepts writes again |
| U-8 | Lost data directory | A voter starts with an empty directory; the node's member number and its replicas | No acknowledged change is lost; it is filled again from the leader; it gets its old member number back, treats every listed replica and its copy of the records as `damaged`, and does not vote before it counts again |
| U-9 | Credential records and permissions | Each permission against each operation, and each kind of credential; revocation; the first credential and recovery; development mode; listing collections, own permissions, and the credentials holding a permission on a collection | The permission rules of REQ-017 and the classes of DES-001; only salt and hash stored; exactly the visible collections; the caller's own permissions with cluster admin; the list for a collection admin. The order of checks and its codes are in TST-001 U-3 and TST-012 U-7 |
| U-10 | Allowances | Many nodes against one rate limit and one daily quota, with leader changes; storage quotas in records and bytes; reading the limits back | The sum never passes the limit as DES-009 states; quotas reset at 00:00 UTC; cluster admins are never limited |
| U-11 | Audit events | Each change gives its event in the same entry, `node.join` included; floods of failed logins and denials; the local file unwritable for a caller without access | Every event of REQ-020 AC1; the first 100 one by one, then combined; with the file unwritable, `COLLECTION_NOT_FOUND` exactly as for a missing name, and the refusal counted |
| U-12 | Audit storage | The audit shard unavailable; 256 MiB of events kept; 10,000 waiting administration events; removal by age; an event sent twice to the audit shard | Kept, then counted; changes refused as `UNAVAILABLE` past 10,000, except revoking, recovery and removal; events older than the retention removed, others never; stored once |
| U-13 | Failures of the records group | The leader fails during lookups and during a change; two changes based on the same version; a damaged copy on one node; every copy damaged | Lookups go on and a new leader within 5 s; the change waits or ends `OutcomeUnknown`; one applied and the other gets `Conflict`; the copy filled again from the leader; the cluster stays offline with `UNAVAILABLE` |
| U-14 | Wrong clocks of the day | One voter, one of two, and one of three with a clock a day off | With three or more voters nothing changes; otherwise the day moves by at most one day for each command |
| U-15 | Interrupted removal | The asking node fails before and after step 4 of a removal; the request repeated on another node | Before: nothing changed. After: the new records epoch counts once every member took it; the repeat finishes, and drops a group that can no longer start |
| U-16 | Removal: rules of the real code | The simulator of ADR-006, one check for each: (a) a member whose last lease was 9.9 s ago, and one whose last lease was 10 s ago, is asked to promise; (b) a promise 59.9 s and 60 s old; (c) a withdrawal by a member that is not the second part of the epoch, and by the one that is; (d) a lower promise after a higher one; (e) the chosen member of a group that never started is asked, also after a restart; (f) a member asked to take over records that lack an entry of its own log, or after a higher promise; (g) a node not asked meets the new epoch, listed and not listed; (h) no copy `whole` or `unproven`; (i) answers from a member the newest records do not list; (j) members silent for 4.9 s and for 5 s; (k) a removal step from a node that is not a current member; (l) the choice in step 4, with copies `damaged`, `new` and learners; (m) a member that refuses to promise; (n) the chosen member of a group that never started, when it promises | (a) the first refuses, the second promises; (b) open at 59.9 s, run out at 60 s and refused for good; (c) refused, then only that promise dropped; (d) refused; (e) answers with its records before, and the fact survives the restart; (f) refuses; (g) takes over, or writes `removed`, syncs it and refuses to start; (h) the removal refused; (i) ignored and told it was removed; (j) the first is waited for, the second counted as not up; (k) no promise is made. Cases (b), (c), (d), (e) and (i) match the broken cases `promise-runs-out`, `all-promises-forgotten`, `lower-promise-accepted`, `unstarted-group-counts` and `old-answers-used`; step 6 matches `group-starts-at-once`; (l) `damaged` and `new` copies never chosen, learners asked; (m) the operator gets `NotAllAnswered`; (n) it drops those records and goes back to its records before |
| U-17 | `RightToServe.check` | One row for each row of the table of DES-009: no lease; an unknown shard; a records epoch higher than the request's; the same epoch, listed and not; a lower epoch with the same and with fewer forced removals | Refused, refused, refused, allowed and refused, allowed, refused; the two parts of the epoch compared in order |
| U-18 | Serving lease, exact times | Both clocks at 8.9 s and at 9 s after the question was sent | Served at 8.9 s; ended at 9 s |
| U-18a | Lease, the second clock | The steady clock stands still while the day clock passes 9 s; the day clock set forward by a minute | Ended by the day clock; ended early |
| U-18b | Lease, a late answer | The answer arrives 2 s after the question | The lease ends 9 s after the question was sent, not after the answer |
| U-18c | Lease, a request across the end | A request begins at 8.5 s and would answer at 9.1 s | The second check refuses the answer (DES-001) |
| U-18d | Lease, a new leader | Questions right after an election | No answer before the leader's first entry is committed; it counts 10 s for every member from its election |
| U-18e | `changeEverywhere` | A member that does not confirm for 9.9 s and for 10 s since its last lease | Still waited for at 9.9 s; at 10 s the leader stops waiting, and that member serves nobody until it catches up |
| U-19 | Audit range and cluster time | The leader's day clock jumps forward by years, and back; a lower end moved by exactly 1 day and by 1 day and 1 ms; the first lower end; answers older than 5 s; an even number of answers; answers 4.9 s and 5 s old; fewer answers than a majority | No event younger than the retention is removed; 1 day accepted and more refused; the first lower end is the formation time; cluster time never goes back and takes the lower middle of answers under 5 s; the first counts, the second does not; with too few, cluster time goes on by the leader's steady clock |
| U-20 | More rules of the records | 48 MiB of records; a voter marked down; an 11th operator secret; a new storage quota on a collection with data; a node that lost its directory while its id still answers; a removed id that joins; a node without seeds called by a member of another cluster; damage reports; errors of `AuditLog.read` and `Allowances.take`; records just under 48 MiB; a 10th operator secret; a voter set while too few members are up | New collections and credentials refused as `UNAVAILABLE` and logged; the voter replaced from the domain with fewest voters; "Recovery refused"; each shard first gets what it uses; `node id in use`; a new member number; the node stops with the message of UX-002; reports kept in `node/reports`; `NoMajority` and `DeadlinePassed`; the change accepted under 48 MiB; the 10th accepted; a down voter stays in the set while no learner that is up can replace it |
| U-21 | Deleting the data | A node with a replica directory and a confirmed copy, for: a dropped collection; a shard listed at a higher epoch without this replica; a copy not yet confirmed after it noticed; the second half of a split whose id the records already hold | Deleted in the first two cases only; kept while unconfirmed; the split half never taken for a dropped shard |
| U-22 | Serving without read leases | A node with `lease-reads` off: requests that share a question; a request that arrives after the periodic question was sent; a key read and a search that run meanwhile; a write that waits; a credential and a permission revoked, and a collection dropped and made again under its name, while the node was paused with both clocks standing still; the leader unreachable until the deadline; `GetClusterStatus` and `RemoveNode` without a majority; a records leader with `lease-reads` off; a flood of requests with unknown credentials; more than 2 questions in flight | Each answer waits for a question sent after its request; the write is sent only after it; after applying the named position the node checks again and gives the usual denial with its audit event, or `COLLECTION_NOT_FOUND`; nothing is served from the old copy; `UNAVAILABLE` at the deadline; status and removal still answer; the records leader proves with a round sent after the question; unknown credentials are refused with no question; at most 2 questions in flight; one audit event for each answer |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-001 AC1, AC5, AC6 | Create, list and drop collections on a three-node cluster | Each node lists the same collections; a dropped one is gone everywhere |
| F-2 | REQ-016 AC2; REQ-017 AC2 | Revoke a credential and change a permission | Every node follows within 10 s |
| F-3 | REQ-012 AC12; REQ-016 AC9 | Stop two of three nodes, then use a cluster admin from the last copy, and then the recovery secret | Status and node removal work; everything else is refused |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | The records checker | `python tools/records-model/records_model.py <case>`, one case at a time within 3 GB, with its cases `two-members`, `three-members`, `three-members-two-voters` and `four-members-three-voters`, and its six broken cases | No failure in the cases; a failure in every broken case. It runs after every change to the removal steps |
| I-2 | Crash simulator of TST-005, `metadata` and the audit shard | Crashes between copying events to the audit shard and dropping them; between a change and its event | No event of a change is lost; a node that never returns loses at most what REQ-020 AC8 allows |
| I-3 | `metadata` and `replication` | The records group as shard 0, with leader changes and snapshots | The same rules as TST-007 hold |
| I-4 | Crash points | The crash simulator of TST-005 stops before and after each write of DES-009: (a) the identity at forming; (b) a promise before the answer; (c) "group not started" before the answer, and the last step: committed seen, identity synced without the records, old records deleted; (d) a raised start number before the member record; (e) `removed` before stopping; (f) `node/reports` before the answer; (g) a denial event in `audit/` before the client's answer; (h) a withdrawal note before telling the others; (i) a member's takeover of new records in step 6, before and after each of its writes | (a) a node that can start: without identity it forms or asks again, with identity it has its group; (b) a promise given is never forgotten; (c) the fact survives until the first entry is committed, and the records are never lost in between; (d) start numbers never repeat; (e) the node refuses to start; (f) the report survives; (g) the event is found after the restart and sent once; (h) the number is never used after the restart; (i) the member holds the old or the new records, never none, and a repeated request finishes |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Secrets in output | Search logs, events, errors and files of a test run for every secret and every key hash secret used | None found; only salt and hash stored |
| S-2 | Strangers | A node that is not a member asks for collections, credentials or shards | Answered only for a cluster, seeds and joining; nothing about data |
| S-3 | Commands from other nodes | Commands of 1 MiB and just over; fields at and past the limits of UX-001 and UX-002; a damaged snapshot of the records; allocated bytes counted as in TST-013 S-3 | The largest valid ones applied; the others refused before they are applied, and before memory is taken from their sizes |
| S-4 | Text a client chose in events | An unknown operation of 1,000 bytes | Cut to 256 bytes |

## Performance

Budgets of DES-009 (proposed), with 100,000 shards and 10,000 credentials.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Credential and permission lookup 5 µs at p95; `RightToServe.check` 1 µs at p95 | Lookups from all request threads | Within the budgets |
| P-2 | A change committed and applied in 20 ms at p95; creating a collection in 200 ms at p95, 10 s just after a node failed | Changes on a three-node cluster | Within the budgets |
| P-3 | 100 questions per second on the leader for 100 nodes | Simulated nodes | Within the budget, with one proof for those that arrive together |
| P-4 | A denial in the local file in 5 ms at p95 | A flood of denials | Within the budget; events that arrive together share one sync |
| P-5 | Audit events stored within 1 s; a combined event within 1 s after its minute ends | Changes and floods with the audit shard available | Within the budgets (REQ-020 AC7) |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O15 Recover a lost cluster admin | Start a node with the recovery secret | A new cluster-admin credential, the recovery in the audit log; the same secret never works twice |
| UC-2 | UX-002 O11 Review the audit log | Read events by time, identity and operation, page by page | The events in time order, with counts for combined ones |

## Test data and environments

- Copies of the records in memory; the simulator of ADR-006; the records checker within 3 GB and 6 cores, one case at a time.
- Three nodes in one test process for the functional cases.
- Test secrets made for the run, never real ones.
