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
  requirements: [REQ-010, REQ-011, REQ-014]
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
  - AC1: When a node joins, shard replicas move to it until every node's data size is within 10% (proposed) of the cluster mean, with no operator action, finishing within the time needed to move that data at the throttle rate (AC4) plus 10 minutes (proposed)
  - AC2: When a node has been unreachable for 30 s (proposed) it is marked down, and within 1 minute after that (proposed) each shard that lost a replica starts getting a new one on another node, when one is available, until it is back at the configured number of replicas
  - AC3: When the operator decommissions a node, its replicas move to other nodes before the node is reported safe to remove, and no shard has fewer replicas during the move than before it
  - AC4: Data movement is throttled to a configurable rate, 50 MiB/s per node by default (proposed)
  - AC5: During rebalancing, client p99 latency stays within 2 times (proposed) its steady-state value
  - AC6: An imbalance that lasts less than 5 minutes (proposed, configurable) triggers no moves
  - AC7: No acknowledged write is lost and no client request fails solely because its shard is moving
  - AC8: Decommissioning a node is refused when fewer other members are up than the configured number of replicas (proposed); the error says how many are up and how many are needed
  - AC9: The operator can remove a member that is down and will not return (proposed); the removal is refused, changing nothing, while any shard has no majority of its replicas up, because it could lose acknowledged writes
---

## Why

Operators should not place shards by hand. When the cluster grows, shrinks or loses a node, it must restore balance and redundancy by itself (spec.md sections 1, 2 and 6.8).

## What

Artemis watches membership and shard sizes and moves, adds or removes replicas to keep data balanced and every shard at its replication factor.

## Out of scope

- Load-based (queries per second) balancing; v1 balances data size (see Open questions).
- Heterogeneous node capacities.

## Open questions

- (smari) Confirm the balance tolerance and finishing time (AC1), the 30 s and 1 minute limits (AC2), the 50 MiB/s rate (AC4), the 2 times latency limit (AC5) and the 5 minute settling time (AC6), all proposed.
- (smari) Decommissioning is refused below the configured number of replicas (AC8, proposed), so a 3-node cluster with 3 replicas cannot shrink on purpose. Is that right?
- (smari) Removing a dead member (AC9, proposed) is new: members count while down (REQ-011 AC8), so a dead one must be removable. Confirm.
- (smari) Should v1 also rebalance hot shards by query load? spec/08 mentions hot spots.
