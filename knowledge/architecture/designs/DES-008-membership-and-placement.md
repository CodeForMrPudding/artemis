---
id: DES-008
type: design
title: Membership, placement and node removal
status: approved
owner: smari
created: 2026-12-17
links:
  ux: [UX-002]
  requirements: [REQ-009, REQ-011, REQ-012, REQ-014, REQ-015, REQ-020]
  decisions: [ADR-005, ADR-006, ADR-007, ADR-011, ADR-012, ADR-016, ADR-021, ADR-023]
  designs: [ARCH-001, DES-001, DES-005, DES-006, DES-007, DES-009, DES-010, DES-011]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-008]
  changes: [CR-002, CR-004, CR-006]
  code: []
  tests: []
---

## Purpose

The `cluster` module decides where replicas live. It notices nodes that fail, replaces their replicas, balances data, empties nodes that leave, and removes dead nodes. It writes each decision to the cluster records before acting on it, so any node can finish what another began. Splits are in DES-006.

| Criteria | Part of this design |
|---|---|
| REQ-011 AC1, AC8, AC9, AC10 | Number of replicas, Placement |
| REQ-012 AC1, AC4 to AC7 | Rebalancing |
| REQ-012 AC2 | Nodes that fail |
| REQ-012 AC3, AC8, AC13; REQ-014 AC5 | Decommissioning |
| REQ-012 AC9, AC10, AC12, AC14, AC15 | Removing a dead node |
| REQ-014 AC3, AC4, AC8, AC9; REQ-015 AC4 | States of a member, Status |

**Words used here:**

| Word | Meaning |
|---|---|
| Coordinator | The part of `cluster` that runs on the leader of the records group. Only it decides |
| Move | Adding a replica on one node and then removing one from another, for the same shard |
| Wanted replicas | The smaller of the configured number and the number of members (REQ-011 AC8). Members that are down count |
| Data of a node | The bytes on disk of all its replicas, as its heartbeats report them (DES-005 `usage`) |

## Design

### Parts

```mermaid
flowchart LR
    H[Heartbeats, ADR-012] --> C[Coordinator]
    C -- plans --> M[metadata: records]
    C -- changeReplicas, handOver, continueFrom --> R[replication on shard leaders]
    C -- rate at start --> T[transport: bulk data]
    A[api: administration] --> C
    C --> S[Status]
```

| Part | Job |
|---|---|
| `Coordinator` | Runs while this node leads the records group (`RecordsGroup.leading`, DES-009). It starts from the records, so a new leader goes on where the old one stopped |
| `Status` | Builds `GetClusterStatus` from the records and the latest heartbeats |
| `NodeReport` | On every node: collects what its heartbeat reports |

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `status` | — | The answer of `GetClusterStatus` (UX-002) | `NoMajority` (then the node's own view, see Status) |
| `decommission` | Node id | Replicas left, whether it is safe to remove, why it waits | `NodeNotFound`, `NodeNotUp`, `TooFewNodes` |
| `cancelDecommission` | Node id | — | `NodeNotFound`, `NodeNotUp` |
| `remove` | Node id, confirmation | What was removed, or the shards at risk | `NodeNotFound`, `NodeNotDown`, `WouldLoseData`, `NoMajority`, `NotAllAnswered` |

`api` turns these into the codes of UX-002. They are expected outcomes, so they are checked exceptions, as in DES-007. A node forwards each call to the coordinator, except as Status and Removing a dead node say. All messages travel through `transport` (DES-010).

### What the records hold for this module

| Record | Fields |
|---|---|
| Member | State: `joining`, `up`, `down`, `leaving` (UX-002); time of the last change |
| Plan | Shard, kind (replace, move, add, remove, continue, split), node to add, replica to remove, new replica number, step, time of start. For `continue`: the chosen replica, the new epoch, and the position of the command. For `split`: the new shard's id and the two epochs (DES-006) |

Each plan is written before it starts, and each step is written when it is done (ARCH-001). A coordinator that takes over reads the plans and continues them. Every step can be repeated: the operations of DES-007 that it uses check the epoch and are safe to repeat.

- A shard has at most one plan. A plan for a failed node replaces a move of the same shard.
- When a step answers `StaleEpoch`, the coordinator reads the shard's record again. The step may have succeeded before a crash, and the record says so.
- A plan that is stopped after its learner was added also removes that learner.

### States of a member

```mermaid
stateDiagram-v2
    [*] --> joining: joined (DES-009)
    joining --> up: every replica ready or reported offline
    up --> down: a majority of voters heard nothing for 30 s
    joining --> down: the same
    leaving --> down: the same
    down --> joining: heartbeat again
    up --> leaving: decommission
    leaving --> up: cancelled
    leaving --> [*]: no replica left, removed from the records
    down --> [*]: removed
```

- **Ready:** a node reports each replica as recovered, still catching up, or offline because it is damaged without a healthy copy (REQ-015 AC4, REQ-009 AC4). It is `up` once none is still catching up.
- **Down:** ADR-012 decides it. The coordinator writes it to the records. A node marked down keeps its replicas in their sets until they are replaced.
- **Back:** a heartbeat from a node that is down makes it `joining`, and then `up` as above. A node that went down while `leaving` comes back the same way, and its decommission is cancelled (UX-002).
- **Many at once:** each voter starts its notes about other nodes when its own copy is confirmed, not before (ADR-012). A new coordinator marks nobody down during its first 30 s (proposed). When more than half of the nodes would be marked down at once, the coordinator logs it and waits. That many failures at once more likely mean a network fault, or a cluster that is still starting. If the same nodes are still silent after 5 minutes (proposed), it marks them down anyway. Their replicas are then replaced, and the operator can remove them (REQ-012 AC2, AC9).

### Number of replicas

The wanted number of replicas is the smaller of `artemis.cluster.replication-factor` and the number of members (REQ-011 AC8). It changes only when members join or are removed, never when one goes down.

- When it rises, each shard gets replicas added until it has the wanted number (REQ-011 AC9). The records group does the same with its voters (DES-009).
- A shard with fewer replicas than wanted is short, also while a new replica copies. Requests do not wait for that copy (DES-007). Status reports a shard as under-replicated when it has fewer than the configured number (UX-002). A cluster with fewer members than that therefore shows all its shards.
- When members are removed, a shard may have more replicas than wanted. A `remove` plan then takes its replica on a node that is down out of the set.

### Placement

A new replica goes to a node chosen by these rules, in this order:

1. The node is `up`, its disk is `OK` (DES-005), and it holds no replica of the shard.
2. Among the failure domains, the one that holds the fewest replicas of this shard (REQ-011 AC10). Nodes without a domain form one domain together.
3. Within it, a node whose memory for the index has room for the shard's graph. Room means the free index memory in its heartbeat is at least the shard's rows times 4 KiB (DES-004, DES-010). When no node has room, this rule is skipped: the replica is still placed, and its searches are slower.
4. Then the node with the least data. Data on the way, by moves already planned, counts too.
5. With equal data, the node with fewer replicas, then the lower member number.

When no node passes rule 1, the shard stays under-replicated, and the coordinator logs the message "No re-replication target" of UX-002 once every 10 minutes (proposed).

### Nodes that fail

When a node is marked down, each shard that had a replica on it gets a plan within 1 minute (REQ-012 AC2):

1. **Add:** a new replica is placed as above and joins as a learner (DES-007 "Changing replicas" step 1).
2. **Replace:** once it has caught up, one joint change puts it in the place of the replica on the down node.
3. **Done:** the plan is removed. The down node's replica is no longer in the set. If the node comes back, it deletes that replica (DES-009).

A shard whose remaining replicas have no majority cannot change its set. Its plan waits until the node returns, or until the operator removes the node.

### Rebalancing

Every minute (proposed) the coordinator compares the data of the nodes that are `up` (REQ-012 AC1):

- **Groups:** nodes of the same failure domain form a group. When all domains have the same number of nodes, or there are none, the whole cluster is one group (REQ-012 AC1, REQ-011 AC10).
- **Start:** a node whose data differs by more than 10% from the mean of its group, for longer than `artemis.rebalance.settle-minutes` (REQ-012 AC6). Only from 10 replicas per node on (REQ-012 AC1).
- **Goal:** until the node is within 5% of the mean (proposed). Two limits that differ prevent moves back and forth.
- **What moves:** a replica goes from the node with the most data to the node with the least, in the same group. A node never gets a second replica of one shard. After a move, the target's failure domain holds at most as many replicas of the shard as the source's domain held before (Placement rule 2). Otherwise the next node with little data is tried. The coordinator picks the replica whose size brings both closest to the mean.
- **How:** a move is a plan like a replacement: add on the target, catch up, then one joint change removes the replica from the source. The number of replicas of the shard never falls (REQ-012 AC3, AC7). If the source leads the shard, it hands over first.
- **At most** 2 moves for rebalancing at a time in which a node sends or receives (proposed). All plans together send at most 4 snapshots from a node, and a node receives at most 4 (proposed). Further plans wait.

**Rate.** Each node sends snapshots no faster than `artemis.rebalance.max-rate-mib-per-s` together (REQ-012 AC4). `transport` holds all bulk streams of the node to it, with no coordination (DES-010). Moves for nodes that failed use the same rate.

**Effect on requests.** Moves read finished segments only, through their own reads past the cache (DES-005), and the rate limits them. The added replica never counts for a write until it is whole, so requests do not wait for it (REQ-012 AC5, AC7).

**Time.** All data that must move, divided by the rate, plus one start of 10 minutes (REQ-012 AC1). The coordinator plans the moves in this time, and logs it when a group cannot reach its goal, for example because a node is full.

**Leaders.** The coordinator also hands leadership over so that each node leads about the same number of shards, at most one handover per second (proposed). Leaders do the most work for writes, build the graphs and answer strong searches (ADR-021, ADR-023). An even spread is therefore part of meeting REQ-021.

### Decommissioning

1. `decommission` is refused with `TooFewNodes` when fewer other members are up than the configured number of replicas (REQ-012 AC8). The answer names both numbers.
2. Otherwise the member becomes `leaving`. Every replica on it gets a move to another node, placed as above. A voter of the records group is replaced in the same way (DES-009).
3. The node stays a member and keeps serving until its last replica has moved. Then the coordinator removes it from the records, and `safe_to_remove` is true (REQ-012 AC3).
4. `waiting_reason` names why moves stop, for example that no node can take a replica (UX-002).
5. `cancelDecommission` turns each plan that has not reached its joint change into a `remove` plan for its learner, in the same command. The node becomes `up`, and rebalancing may give it replicas again (REQ-012 AC13).

`replicas_remaining` counts its replicas that have not moved (REQ-014 AC5).

### Removing a dead node

`remove` is allowed for a member that is `down` (UX-002 flow O14).

**When the records group has a majority:**

1. **Judge each shard of the node.** A shard that still has a majority loses nothing: its replica is replaced by the plan of "Nodes that fail". For any other shard the coordinator asks every replica that is up for its state, and applies the rule of DES-007 "Removing a dead node" (n − m + 1 whole replicas). Replicas that do not answer within 5 s count as down (proposed), and the list names them.
2. **At risk?** If any shard could lose a write, and the request has no matching `confirmation`, the call fails with `WouldLoseData`. The answer lists each such shard, its collection, whether it would start empty, and the other down nodes that hold copies of it (REQ-012 AC10). Nothing has changed.
   - The `confirmation` is a hash of the node, the records epoch and the other down nodes. For each shard of the list it also holds the epoch, whether the shard starts empty, and the replica it continues from. Other changes of the records do not change it, so a busy cluster does not refuse the repeat. If anything in it changes, the operator gets a new list.
   - The command of step 3 names the versions of the records it was based on (DES-009). These are the member record, and the records and damage reports of the listed shards. If they moved, the call starts again from step 1. Plans of shards that kept a majority do not count, so a busy cluster does not refuse the command.
3. **One command** writes the removal, its audit event, and for each shard without a majority a plan `continue` with:
   - a new epoch, with the first part raised (DES-009 "The epoch of a shard");
   - the replica to continue from, chosen by the rule of DES-007, or none: then the shard starts empty;
   - the copies given up: those on this node and on every other down node (REQ-012 AC14).
4. **Continue.** The coordinator waits 10 s on its steady clock, counted from when it saw the command committed. It also waits until 10 s have passed since its own election. By then no node still serves with a lease from before the command (ADR-005, DES-009). It then calls `continueFrom` on each chosen replica until it confirms (DES-007), and writes the step. A shard that starts empty gets a new replica at once, placed as above.
5. **Fill up.** Each shard is then under-replicated, and plans add replicas as for a failed node.

Every shard of the node is accepting writes again after step 4, or at once for shards with a majority (REQ-012 AC15). The removed node's member number is never used again.

**When the records group has no majority,** `cluster` calls `RecordsRemoval.remove` of DES-009 on the node that got the request (REQ-012 AC12). Its first command carries the same content as step 3. Steps 4 and 5 follow once the new records group works.

**Log.** Every removal logs the message "Node removed" of UX-002, and a forced one adds the number of shards at risk.

**Repeating.** A call repeated after success gets `NodeNotFound`, and status shows the outcome.

### Status

`GetClusterStatus` comes from the coordinator, which has the latest heartbeats of all nodes (REQ-014 AC4, AC8, AC9):

| Field | Source |
|---|---|
| `nodes[]` | Records: id, address, state, domain. Heartbeats: `replica_count`, `data_bytes` |
| `effective_replicas` | Wanted replicas |
| `shard_count`, `configured_replicas` | Records |
| `under_replicated_shards` | Shards with fewer replicas than configured (UX-002) |
| `unavailable_shards` | Shards without a majority of replicas that are up and whole |
| `damaged_shards` | Shards with a replica offline because of damage (damage reports, DES-009) |
| `shards_sharing_domain` | Shards with two replicas in one domain |
| `problem_shards[]`, `problem_shards_truncated` | The shards counted in `under_replicated_shards`, `unavailable_shards` or `damaged_shards`, at most 1,000, sorted by id. Each with its collection, its nodes and its problems. And whether there are more |
| `rebalance` | `moves_in_progress`: plans that copy data; `bytes_remaining`: their bytes left |
| `cluster_records` | `ok` while the answering node has a lease, otherwise `no_majority` |

Without a majority of the records group, the node that is asked answers from its own copy and the latest readiness table it received (DES-010). `cluster_records` is then `no_majority`, and the numbers may be old (ADR-012).

### Load on the coordinator

With 100 nodes and 100,000 shards, one evaluation reads every shard once, in about 100 ms (estimate). It runs on one thread of its own, every minute for rebalancing and at once after a node is marked down. Plans are written in batches of up to 1,000 per command (proposed).

## Constraints

- ADR-005, ADR-006, ADR-007, ADR-011, ADR-012 and ADR-016 decide the structure.
- DES-007 for changes of replicas, handing over and continuing; DES-009 for the records and for removal without a majority; DES-010 for messages and rates.
- STD-003 for code. Settings under `artemis.cluster` and `artemis.rebalance` (UX-002) belong to this module.

## Security

- **Who may call:** `api` checks cluster admin for every operation here (REQ-014 AC6). Without a majority, the recovery secret also allows status and removal (REQ-012 AC12).
- **Audit:** decommission, its cancellation, removal and forced removal each write an event in the same command (REQ-020 AC1, AC5). The confirmation is part of the event, the list of shards is not.
- **Wrong reports:** heartbeats come only from members (DES-010). A member that reports wrong sizes can make the coordinator move data badly, but cannot lose any, because every move adds before it removes.
- **Forced removal** gives up copies on purpose. It happens only with a confirmation that names exactly what is lost.

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| Coordinator's node fails | A new leader of the records group starts a coordinator, which continues the plans | Plans pause for up to 5 s |
| Target of a move fails | The plan drops that replica, and picks another target | Nothing |
| Source of a move fails before the joint change | The plan becomes a replacement for a failed node | Nothing |
| A shard cannot change its set: no majority | Its plan waits | Status shows it unavailable |
| No node can take a replica | The shard stays under-replicated; logged every 10 minutes | Status; `waiting_reason` for a decommission |
| A replica does not answer during removal | It counts as down | Possibly `WouldLoseData` |
| The list changes between two removal calls | The confirmation no longer matches | `WouldLoseData` with the new list |
| Disk of a target becomes `LOW` | No new moves to it; running ones finish if they fit | Nothing |
| A node's memory for the index is full | New replicas go elsewhere when another node has room (Placement rule 3). In v1, rebalancing moves data by size only, not by memory | Slower searches for the shards whose vectors stay on disk |
| The node of a chosen replica fails after the removal command | The shard waits. Status shows it unavailable. Removing that node too judges the shard again and chooses anew | Nothing for this call |
| The coordinator fails between the steps of a removal | The next one reads the plans `continue`, waits as in step 4, and goes on | The repeat of the call finds the node removed |

## Performance

| What | Budget (all proposed) |
|---|---|
| Plan for a failed node's shards | Written within 10 s of marking it down, inside the 1 minute of REQ-012 AC2 |
| `GetClusterStatus` | 200 ms at p95 with 100,000 shards |
| Moving data | The rate of `artemis.rebalance.max-rate-mib-per-s` on each node |
| Removal that needs no new epoch | 1 s |
| Removal of a shard without a majority | One lease period, 10 s, and one call |

## Testing

| What | Criteria | How |
|---|---|---|
| Number of replicas | REQ-011 AC1, AC8, AC9 | Clusters of 1 to 5 nodes with 3 configured, nodes joining and failing |
| Placement in domains | REQ-011 AC10 | Domains with equal and unequal numbers of nodes; `shards_sharing_domain` with fewer domains than replicas |
| A node fails | REQ-012 AC2 | Stop a node: plans within 1 minute, replicas back; with no free node, under-replicated and logged |
| Rebalancing | REQ-012 AC1, AC4, AC5, AC6, AC7; REQ-011 AC10 | Add a node under load: within 10% in the stated time, rate held, p99 within twice, no failed request; short imbalances move nothing; no move puts two replicas of a shard in one domain |
| Decommission | REQ-012 AC3, AC8, AC13; REQ-014 AC5 | Too few nodes; progress; cancel at each step; the node goes down while leaving |
| Removal | REQ-012 AC9, AC10, AC12, AC14, AC15; REQ-020 AC1, AC5 | The simulator of ADR-006 with every rule of DES-007: clusters of 2 and 3, replicas behind, interval sync, several dead nodes, removal one after another, a crash of the coordinator after each step, and without a majority of the records. Each removal has its audit event; the confirmation stays the same while other records change |
| Members going and coming | REQ-012 AC2; REQ-014 AC3; REQ-015 AC4 | A node marked down that still serves; a node that returns during a plan; half the nodes cut off at once; rebalancing while nodes fail; states as UX-002 shows them |
| Status without a majority | REQ-012 AC12 | On a voter and on another node: `no_majority` and the last known numbers |
| Status | REQ-014 AC4, AC8, AC9 | Each count against a known cluster; more than 1,000 problem shards |
| Coordinator changes | ARCH-001 | Kill the leader of the records group after each step of each plan, also after a cancelled decommission |
| Failures that last | REQ-012 AC2, AC9 | More than half of the nodes fail in one fault and stay down: after the wait they are marked down, and can be removed |

## Open questions

- (smari) Confirm the numbers for rebalancing (proposed): every minute, a goal of 5%, 2 moves at a time for each node, and one handover per second.
- (smari) Confirm the other numbers (proposed): the log message every 10 minutes, 5 s for answers during removal, plans in batches of 1,000, 4 snapshots at a time, 30 s before a new coordinator marks nodes down, 5 minutes for failures of many nodes, and the performance budgets.
- (smari) Leadership is spread over the nodes, because leaders answer strong searches (ADR-023). Confirm one handover per second (proposed).
- (smari) Confirm that memory for the index is a preference, not a condition, so a full cluster still keeps every replica (PRD-001 principle 5).
