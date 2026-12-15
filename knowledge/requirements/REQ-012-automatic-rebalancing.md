---
id: REQ-012
type: requirement
title: Automatic rebalancing
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-009, REQ-010, REQ-011, REQ-014, REQ-016]
  designs: [PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: When a node joins, shard replicas move to it until every node's data size is within 10% (proposed) of the cluster mean, with no operator action, finishing within the time needed to move that data at the throttle rate (AC4) plus 10 minutes (proposed); this applies from 10 shard replicas per node (proposed), below which one replica can outweigh the tolerance
  - AC2: When a node has been unreachable for 30 s (proposed) it is marked down, and within 1 minute after that (proposed) each shard that lost a replica starts getting a new one on another node, when one is available, until it is back at the configured number of replicas
  - AC3: When the operator decommissions a node, its replicas move to other nodes before the node is reported safe to remove, and no shard has fewer replicas during the move than before it; the node stays a member until its last replica has moved, and then stops being one
  - AC4: Data movement is throttled to a configurable rate, 50 MiB/s per node by default (proposed)
  - AC5: During rebalancing, client p99 latency stays within 2 times (proposed) its steady-state value
  - AC6: An imbalance that lasts less than 5 minutes (proposed, configurable) triggers no moves
  - AC7: No acknowledged write is lost and no client request fails solely because its shard is moving
  - AC8: Decommissioning a node is refused when fewer other members are up than the configured number of replicas; the error says how many are up and how many are needed
  - AC9: The operator can remove a member that is down, if every shard with a replica on it has fewer replicas down or damaged than the majority a write needs, so that the remaining replicas are certain to hold every acknowledged write; this includes a cluster of two that lost one node, and the affected shards then accept writes again
  - AC10: When that condition is not met, removal is refused, changes nothing, and lists the shards that could lose acknowledged writes; the operator can then force it by confirming that list, and each listed shard continues from its most complete remaining replica, or starts empty when none is left
  - AC11: A node that was decommissioned or removed serves no request if it comes back, and cannot rejoin until its old data is cleared (proposed)
  - AC12: The cluster's own records (members, collections, credentials, permissions, limits) are replicated and follow AC9 and AC10 like a shard; while they have no majority, cluster status and node removal still work on any node that is up, for a credential that holds cluster admin in the latest records that node has (proposed)
  - AC13: The operator can cancel a decommission until the node is safe to remove (proposed); the node then takes replicas again
---

## Why

Operators should not place shards by hand. When the cluster grows, shrinks or loses a node, it must restore balance and redundancy by itself (spec.md sections 1, 2 and 6.8).

## What

Artemis watches membership and shard sizes and moves, adds or removes replicas to keep data balanced and every shard at its replication factor.

## Out of scope

- Load-based (queries per second) balancing; v1 balances data size (see Open questions).
- Heterogeneous node capacities.

## Open questions

- (smari) Confirm the balance tolerance, finishing time and smallest size (AC1), the 30 s and 1 minute limits (AC2), the 50 MiB/s rate (AC4), the 2 times latency limit (AC5) and the 5 minute settling time (AC6), all proposed.
- (smari) Confirm that a node that left cannot return with its old data (AC11, proposed) and that a decommission can be cancelled (AC13, proposed).
- (smari) While too few nodes are up to change the cluster's records, status and removal accept a cluster admin from the latest records a node has (AC12, proposed). A cluster admin revoked just before such an outage could then still remove nodes. Without this rule the operator could not repair the cluster. Confirm.
- (smari) Should v1 also rebalance hot shards by query load? spec/08 mentions hot spots.
