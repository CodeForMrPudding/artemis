---
id: TST-009
type: test-spec
title: Cluster records — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-001, REQ-009, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  designs: [DES-009]
  ux: [UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The `metadata` module of DES-009: the records group and every node's copy, commands and their rules, changes that every node must know, the serving lease, voters, forming and joining, removing nodes without a majority, credential records, allowances and audit events. The records, the shard map and the removal protocol are protected areas (AGENTS.md).

`tools/records-model/records_model.py` checks the removal protocol as a model; the simulator of ADR-006 runs the real code. How `security` compares secrets is in TST-012; which node to remove is in TST-008.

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
| REQ-001 AC10 | U-1 |
| REQ-009 AC4 | U-8 |
| REQ-012 AC2 | U-8 |
| REQ-012 AC9 | U-7, I-1 |
| REQ-012 AC10 | U-7, I-1 |
| REQ-012 AC11 | U-7, I-1 |
| REQ-012 AC12 | U-5, F-3 |
| REQ-012 AC14 | U-7, I-1 |
| REQ-012 AC15 | U-7 |
| REQ-014 AC1 | U-6 |
| REQ-014 AC2 | U-6 |
| REQ-014 AC3 | U-6 |
| REQ-014 AC4 | U-2 |
| REQ-014 AC8 | U-2 |
| REQ-014 AC9 | U-2 |
| REQ-015 AC4 | U-5 |
| REQ-015 AC6 | U-5 |
| REQ-016 AC1 | U-9 |
| REQ-016 AC2 | U-5, U-9 |
| REQ-016 AC3 | S-1 |
| REQ-016 AC4 | U-9 |
| REQ-016 AC5 | U-1, U-9 |
| REQ-016 AC6 | U-9 |
| REQ-016 AC7 | U-1, U-9 |
| REQ-016 AC8 | U-5 |
| REQ-016 AC9 | U-9, F-3 |
| REQ-017 AC1 | U-9 |
| REQ-017 AC2 | U-5 |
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
| REQ-018 AC5 | U-6 |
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
| REQ-020 AC7 | U-12, P-4 |
| REQ-020 AC8 | I-2 |
| REQ-020 AC9 | U-12 |
| REQ-020 AC10 | U-11 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Rules of each command | Each command against copies in memory, and pairs of commands in both orders: create a collection twice, with another dimension, with bad names and dimensions; drop and drop again; the first and the recovery credential; revoking the last cluster admin, also twice at once | One applied and the other refused, with the codes of UX-001 and UX-002; the last cluster admin is never revoked |
| U-2 | What the records hold | Members, collections, shards and their state after changes; status with more than 1,000 shards counted | Each record as DES-009 lists; status names up to 1,000 shards and says when there are more |
| U-3 | Same result everywhere | Random commands from a seed on three copies, one of them started again from a manifest | The copies are equal at each version |
| U-4 | Changes every node must know | Create, drop and create again, with one node cut off at each moment | No node serves the old state after success; old permissions never apply to the new collection |
| U-5 | Serving lease | Simulated clocks that stand still, jump and drift; a leader change at each step | A node without a lease serves nothing but status and removal; revocations and permission changes hold within 10 s; readiness reports `not serving` |
| U-6 | Forming and joining | 1 to 5 nodes started in every order, with crashes while forming, different seeds and lost messages | Never more than one cluster; a single node forms a one-node cluster; a node joins without restarts; a stranger may only ask what DES-009 allows |
| U-7 | Removal without a majority | The simulator of ADR-006: 2 to 5 nodes, two removals at once, a crash after each step, nodes that return one by one and together | Removal is refused or confirmed as REQ-012 AC9 and AC10 say; removed nodes never serve once they reach a member; every listed shard accepts writes again |
| U-8 | Lost data directory | A voter starts with an empty directory | No acknowledged change is lost; it is filled again from the leader |
| U-9 | Credential records and permissions | Each permission against each operation, and each kind of credential; revocation; the first credential and recovery; development mode | The permission rules of REQ-017 and the classes of DES-001; only salt and hash stored |
| U-10 | Allowances | Many nodes against one rate limit and one daily quota, with leader changes; storage quotas in records and bytes; reading the limits back | The sum never passes the limit as DES-009 states; quotas reset at 00:00 UTC; cluster admins are never limited |
| U-11 | Audit events | Each change gives its event in the same entry; floods of failed logins and denials; the local file unwritable for a caller without access | Every event of REQ-020 AC1; the first 100 one by one, then combined; with the file unwritable, `COLLECTION_NOT_FOUND` exactly as for a missing name, and the refusal counted |
| U-12 | Audit storage | The audit shard unavailable; 256 MiB of events kept; 10,000 waiting administration events; removal by age | Kept, then counted; changes refused as `UNAVAILABLE` past 10,000, except revoking, recovery and removal; events older than the retention removed, others never |
| U-13 | Failures of the records group | The leader fails during lookups and during a change; two changes based on the same version; a damaged copy on one node; every copy damaged | Lookups go on and a new leader within 5 s; the change waits or ends `OutcomeUnknown`; one applied and the other gets `Conflict`; the copy filled again from the leader; the cluster stays offline with `UNAVAILABLE` |
| U-14 | Wrong clocks of the day | One voter, one of two, and one of three with a clock a day off | With three or more voters nothing changes; otherwise the day moves by at most one day for each command |
| U-15 | Interrupted removal | The asking node fails before and after step 4 of a removal; the request repeated on another node | Before: nothing changed. After: the new records epoch counts once every member took it; the repeat finishes, and drops a group that can no longer start |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-001 AC1, AC5, AC6 | Create, list and drop collections on a three-node cluster | Each node lists the same collections; a dropped one is gone everywhere |
| F-2 | REQ-016 AC2; REQ-017 AC2 | Revoke a credential and change a permission | Every node follows within 10 s |
| F-3 | REQ-012 AC12; REQ-016 AC9 | Stop two of three nodes, then use a cluster admin from the last copy, and then the recovery secret | Status and node removal work; everything else is refused |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | The records checker | `tools/records-model/records_model.py` with its cases `two-members`, `three-members`, `three-members-two-voters` and `four-members-three-voters`, and its six broken cases | No failure in the cases; a failure in every broken case. It runs after every change to the removal steps |
| I-2 | Crash simulator of TST-005, `metadata` and the audit shard | Crashes between copying events to the audit shard and dropping them; between a change and its event | No event of a change is lost; a node that never returns loses at most what REQ-020 AC8 allows |
| I-3 | `metadata` and `replication` | The records group as shard 0, with leader changes and snapshots | The same rules as TST-007 hold |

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

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O15 Recover a lost cluster admin | Start a node with the recovery secret | A new cluster-admin credential, the recovery in the audit log; the same secret never works twice |
| UC-2 | UX-002 O11 Review the audit log | Read events by time, identity and operation, page by page | The events in time order, with counts for combined ones |

## Test data and environments

- Copies of the records in memory; the simulator of ADR-006; the records checker within 3 GB and 6 cores, one case at a time.
- Three nodes in one test process for the functional cases.
- Test secrets made for the run, never real ones.
