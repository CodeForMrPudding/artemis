---
id: REQ-011
type: requirement
title: Replication and failover
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-002, REQ-004, REQ-009, REQ-010, REQ-012, REQ-013, REQ-025]
  designs: [PRD-001]
  ux: [UX-001, UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: The operator configures how many replicas each shard keeps, 3 by default (proposed); replicas of a shard are on distinct nodes, and on distinct failure domains when the operator labels them
  - AC2: A write is acknowledged only after a majority of the shard's effective replication factor (AC8) has made it durable
  - AC3: With 3 replicas, losing any one node loses no acknowledged write, and every shard serves reads and writes again once any leader failover (AC4) completes
  - AC4: When a shard's leader fails, the shard accepts writes again within 10 s (proposed)
  - AC5: When a majority of a shard's replicas is unavailable, writes and key reads on that shard fail with a retryable unavailable error that names the shard
  - AC6: A search that needs a shard which cannot serve it fails by default, with an error naming the shards
  - AC7: A search that asks for partial results in its request returns the results of the shards that answered before the deadline, marks the response partial and lists the missing shards
  - AC8: A shard's effective replication factor is the smaller of the configured number and the number of cluster members; a member counts whether it is up or down, so a failure never lowers the factor or the majority a write needs
  - AC9: While the effective factor is below the configured number, status reports the shards as under-replicated; when nodes join, replicas are added until the configured number is reached, with no operator action
---

## Why

Nodes fail. Data must survive the failure of a node and stay available for reads and writes (spec.md section 2, sections 6.7 and 6.9).

## What

Each shard is replicated across nodes with majority agreement on every write, and fails over to a new leader on its own. A cluster with fewer members than the configured number still works, with less protection: one member has no protection against losing that node, and with two members losing either one stops writes until it returns.

## Out of scope

- Cross-region replication: REQ-025.
- Choosing which nodes hold replicas: REQ-012.

## Open questions

- (smari) Confirm 3 replicas by default (AC1, proposed; spec/07 leaves 3 or 5 open) and the 10 s failover target (AC4, proposed).
