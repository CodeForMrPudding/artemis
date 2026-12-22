---
id: TST-008
type: test-spec
title: Membership, placement and node removal — test specification
status: proposed
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-009, REQ-011, REQ-012, REQ-014, REQ-015, REQ-020, REQ-021]
  designs: [DES-008]
  ux: [UX-002]
  changes: [CR-002, CR-004]
  tests: []
---

## Scope

The membership and placement part of the `cluster` module of DES-008: states of a member, the number of replicas, placement in failure domains, nodes that fail, rebalancing, decommissioning, removing a dead node, status, and the coordinator's plans. Cluster topology and rebalancing moves are a protected area (AGENTS.md).

Splits are in TST-006. Whether a removal can lose a write is decided in `replication` (TST-007) and recorded in `metadata` (TST-009); this specification tests how `cluster` uses those answers.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-009 AC4 | U-8, for an offline damaged shard in status; recovery in TST-007 U-9 |
| REQ-011 AC1 | U-2 |
| REQ-011 AC8 | U-2 |
| REQ-011 AC9 | U-2 |
| REQ-011 AC10 | U-3, F-2 |
| REQ-012 AC1 | U-5a, F-2 |
| REQ-012 AC2 | U-4, F-1, U-12 |
| REQ-012 AC3 | U-6, F-3 |
| REQ-012 AC4 | F-2, P-3 |
| REQ-012 AC5 | F-2 |
| REQ-012 AC6 | U-5 |
| REQ-012 AC7 | F-2, F-3 |
| REQ-012 AC8 | U-6 |
| REQ-012 AC9 | U-7, I-1 |
| REQ-012 AC10 | U-7, I-1 |
| REQ-012 AC12 | U-9, I-1 |
| REQ-012 AC13 | U-6 |
| REQ-012 AC14 | U-7, U-7a, U-7d, I-1 |
| REQ-012 AC15 | U-7, U-7a, U-7c, I-1 |
| REQ-014 AC3 | UC-4; joining itself is in TST-009 U-6 and TST-010 F-2 |
| REQ-014 AC4 | U-1, U-8 |
| REQ-014 AC5 | U-6 |
| REQ-014 AC6 | S-1 |
| REQ-014 AC8 | U-8 |
| REQ-014 AC9 | U-8 |
| REQ-015 AC4 | U-1 |
| REQ-020 AC1 | U-10 |
| REQ-020 AC5 | U-10 |
| REQ-021 AC5 | U-16 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | States of a member | Every transition of the state diagram of DES-008: joining, up, down, leaving; a node marked down that still serves; a node that returns during a plan | Each state as UX-002 shows it; `joining` becomes `up` once every replica is ready or reported offline |
| U-2 | Number of replicas | Clusters of 1 to 5 nodes with 3 configured, nodes joining and failing | The smaller of configured and members, counting down members; replicas added as nodes join, with no request waiting for a copy |
| U-3 | Placement in domains | Domains with equal and unequal numbers of nodes; fewer domains than replicas | Spread as evenly as possible over domains; `shards_sharing_domain` reports the shards that share one |
| U-4 | Nodes that fail | Stop a node; with and without a free node; with fewer than a majority of voters hearing nothing; nodes silent for 29.9 s and 30 s | Marked down after 30 s only when a majority of voters heard nothing; plans written within 10 s of that; under-replicated and "No re-replication target" logged every 10 minutes when no node is free; marked down only at 30 s |
| U-5 | Settling | Imbalances that last 4:59 and 5:01 minutes with `settle-minutes` 5 | The first moves nothing; the second starts moves |
| U-5a | Rebalancing rules | Nodes with 9 and 10 replicas; data 10% and 11% above the mean; failure domains with equal and unequal numbers of nodes; a node at 6% and at 5% of the mean; many plans at once; leaders spread unevenly | No moves under 10 replicas; a move only above 10%, until within 5%; groups by domain only when domains differ in size; at most 2 moves and 4 snapshots for each node; the replica whose size brings both closest to the mean; at most one handover per second |
| U-5b | More rules of placement | A move whose target domain would hold more replicas of the shard than the source's did; a node that has a replica of the shard; a shard with more replicas than wanted, one on a down node; a group that cannot reach its goal | Another target is tried; never a second replica of a shard on a node; a `remove` plan takes out the one on the down node; the coordinator logs that the group cannot reach its goal |
| U-6 | Decommissioning | Too few other nodes up; progress; cancel at each step; the node goes down while leaving; an unknown node; a node that is not `up` | `DECOMMISSION_WOULD_UNDER_REPLICATE` with both numbers; `replicas_remaining` falls; cancel makes it `up` again; no shard ever has fewer replicas than before; `NODE_NOT_FOUND`; `NODE_NOT_UP` |
| U-6a | Cancel and status | Cancel on a node that is `up`, and on one that has left; status fields | The first succeeds and changes nothing; `NODE_NOT_FOUND`; `effective_replicas`, `rebalance` and `cluster_records` as UX-002 shows them |
| U-7 | Removing a dead node | The simulator of ADR-006 with every rule of DES-007: clusters of 2 and 3, replicas behind, interval sync, several dead nodes, removals one after another; a node that is not `down`; an unknown node; a repeat after success | Safe removals go ahead; others are refused with `REMOVAL_WOULD_LOSE_DATA` and the shards at risk; a forced removal settles every listed shard, which accepts writes again; `NODE_NOT_DOWN`; `NODE_NOT_FOUND`; `NODE_NOT_FOUND` |
| U-7a | Removal step 4, the wait | `continueFrom` at 9.9 s and 10 s on the steady clock since the command was seen committed, and since the coordinator's election; a coordinator elected at each point; a new coordinator after a crash | A call at 9.9 s fails the test; at 10 s after both it goes ahead; a new coordinator waits again |
| U-7b | Removal step 2, versions | The versions named in the command move; plans of shards that kept a majority change | The call starts again from step 1 in the first case only |
| U-7c | A shard that starts empty | No healthy replica is left | It starts empty and gets a new replica at once |
| U-7d | The chosen replica | Replicas `whole`, `unproven`, `damaged` and `new` with logs of different length | The most complete among `whole` and `unproven`; never `damaged` or `new` |
| U-8 | Status | Each count against a known cluster; more than 1,000 problem shards | Every member with state, replica count and data size; the counts of under-replicated, unavailable and damaged shards; up to 1,000 named and a note when there are more |
| U-9 | Status without a majority | On a voter and on another node | `no_majority` and the last known numbers |
| U-10 | Audit | Decommission, cancel, removal and forced removal | Each writes its event in the same command, with the confirmation and without the list of shards |
| U-10a | Removal log | Each removal, and a forced one | "Node removed" of UX-002, with the number of shards at risk for a forced one |
| U-11 | Confirmation | Each part of the hash changed in turn between two removal calls: the node, the records epoch, the other down nodes, a shard's epoch, whether it starts empty, the replica it continues from; then a change elsewhere in the records | Each part gives `REMOVAL_WOULD_LOSE_DATA` with the new list, and the old confirmation does not work; the change elsewhere does not change it |
| U-12 | Failures that last | More than half the nodes fail in one fault and stay down; the hold at 4:59 and 5:00 minutes | No one is marked down during the first 30 s of a new coordinator, nor for 5 minutes during the hold; after that they are marked down and can be removed; marked down only at 5 minutes |
| U-13 | Plans | A target fails; a source fails before the joint change; a target's disk becomes `LOW` | The plan picks another target, becomes a replacement, or stops new moves to that node |
| U-13a | Coordinator details | Voters before and after their own copy is confirmed; 3,000 plans at once; a step answered `StaleEpoch` | Notes about other nodes start only once the voter's copy is confirmed; plans written in batches of 1,000; the coordinator reads the shard's record again |
| U-14 | Plans that cannot go on | A shard without a majority with a plan; a replica that does not answer during removal; the node of a chosen replica fails after the removal command; a replica silent for 4.9 s and 5 s during removal | The plan waits and status shows the shard unavailable; the replica counts as down, which may give `WouldLoseData`; the shard waits, and removing that node too chooses again; only the second counts as down |
| U-15 | Placement and memory for the index | A node whose memory for the index is full; one that has room | No new replica goes to the full node, and the coordinator moves replicas away from it; the other is chosen |
| U-16 | Leaders spread | 3 nodes with 6 shards, all led on one node; then a node added | Leadership is handed over until each node leads about the same number, at most one handover per second |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-012 AC2 | Stop one node of five under load | Marked down after 30 s; each of its shards starts getting a new replica within 1 minute |
| F-2 | REQ-012 AC1, AC4, AC5, AC7; REQ-011 AC10 | Add a node under load, with failure domains, where every node starts with at least 10 replicas | Data within 10% of the mean in the time of REQ-012 AC1; the rate held; p99 within twice its steady value; no failed request; never two replicas of a shard in one domain |
| F-3 | REQ-012 AC3, AC7 | Decommission a node under load until it is safe to remove | No request fails; no shard has fewer replicas during the move |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `cluster`, `replication` and `metadata` in the simulator | Removal with a crash of the coordinator after each step, and without a majority of the records | The next coordinator continues; each removal has its audit event; the confirmation stays the same while other records change |
| I-2 | Coordinator changes | Kill the leader of the records group after each step of each plan, also after a cancelled decommission | Plans continue or are undone as DES-008 says; nothing is done twice |
| I-3 | Rebalancing while nodes fail | Moves under way when a target or source fails, and half the nodes cut off at once | The rules of U-12 and U-13 hold; no acknowledged write is lost |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Who may call | Each operation without cluster admin; without a majority, with the recovery secret | `PERMISSION_DENIED`; with the secret, status and removal only |
| S-2 | Wrong reports | A member reports wrong sizes in its heartbeats | Data may move badly, but every move adds before it removes; nothing is lost |
| S-3 | Forced removal | A forced removal without confirmation, and with one that no longer matches | Refused; nothing changes |

## Performance

Budgets of DES-008 (proposed).

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Plans for a failed node's shards within 10 s of marking it down | 100,000 shards | Within the budget |
| P-2 | `GetClusterStatus` 200 ms at p95 | 100,000 shards | Within the budget |
| P-3 | Moving data at the rate of `artemis.rebalance.max-rate-mib-per-s` on each node | Several moves at once | Within 10% over a minute |
| P-4 | Removal that needs no new epoch in 1 s; without a majority in one lease period and one call | Clusters of 3 and 5 | Within the budgets |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O4 Check cluster health | Status with nodes down, shards under-replicated and damaged | The numbers and names that UX-002 shows |
| UC-2 | UX-002 O6 A node goes down | Stop a node and wait | Its replicas are rebuilt; `under_replicated_shards` falls to 0 |
| UC-3 | UX-002 O14 Remove a dead node | Remove a dead node that can lose nothing; then one that can, without and with confirmation | The first goes; the second is refused with the shards at risk, then goes with confirmation and is audited |
| UC-4 | UX-002 O3 Add a node | Start a node with the address of one member under load | It joins without other nodes restarting; data moves to it |
| UC-5 | UX-002 O5 Decommission a node | Decommission, follow `replicas_remaining`, cancel, decommission again until safe to remove | The states and codes of O5 |

## Test data and environments

- The simulator of ADR-006 with seeds; clusters of 1 to 5 nodes in one test process; failure domains as labels.
- The reference cluster for F-2, F-3 and the budgets.
- No real data and no secrets.
