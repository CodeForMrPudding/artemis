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
  - AC2: 'When a node has been unreachable for 30 s (proposed), re-replication starts within 1 minute (proposed): each shard that lost a replica gets a new replica on another node, when one is available, until its replication factor is restored'
  - AC3: When the operator decommissions a node, its replicas move to other nodes before the node is reported safe to remove, and no shard drops below its replication factor during the move
  - AC4: Data movement is throttled to a configurable rate, 50 MiB/s per node by default (proposed)
  - AC5: During rebalancing, client p99 latency stays within 2 times (proposed) its steady-state value
  - AC6: An imbalance that lasts less than 5 minutes (proposed, configurable) triggers no moves
  - AC7: No acknowledged write is lost and no client request fails solely because its shard is moving
---

## Why

Operators should not place shards by hand. When the cluster grows, shrinks or loses a node, it must restore balance and redundancy by itself (spec.md sections 1, 2 and 6.8).

## What

Artemis watches membership and shard sizes and moves, adds or removes replicas to keep data balanced and every shard at its replication factor.

## Out of scope

- Load-based (queries per second) balancing; v1 balances data size (see Open questions).
- Heterogeneous node capacities.

## Open questions

- (smari) Confirm the proposed thresholds, times and rates.
- (smari) Should v1 also rebalance hot shards by query load? spec/08 mentions hot spots.
- (smari) How does an operator remove a node that is permanently down and will not return? Decommission (AC3) needs the node to move its replicas away.
