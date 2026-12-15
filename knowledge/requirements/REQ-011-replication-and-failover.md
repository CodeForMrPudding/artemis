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
  - AC1: Each shard keeps a configurable number of replicas, 3 by default (proposed), on distinct nodes, and on distinct failure domains when the operator labels them
  - AC2: A write is acknowledged only after a majority of the shard's replicas has made it durable
  - AC3: With 3 replicas, losing any one node loses no acknowledged write, and every shard serves reads and writes again once any leader failover (AC4) completes
  - AC4: When a shard's leader fails, the shard accepts writes again within 10 s (proposed)
  - AC5: When a majority of a shard's replicas is unavailable, writes to that shard fail with a retryable unavailable error that names the shard
  - AC6: A search during a shard outage fails by default with an error naming the unavailable shards
  - AC7: A search that asks for partial results (a per-request option, proposed) returns the results of the available shards, marks the response partial and lists the missing shards
---

## Why

Nodes fail. Data must survive the failure of a node and stay available for reads and writes (spec.md section 2, sections 6.7 and 6.9).

## What

Each shard is replicated across nodes with majority agreement on every write, and fails over to a new leader on its own.

## Out of scope

- Cross-region replication: REQ-025.
- Choosing which nodes hold replicas: REQ-012.

## Open questions

- (smari) Confirm the 10 s failover target and 3 replicas by default (spec/07 leaves 3 or 5 open).
- (smari) spec/02 says partial failure follows "the configured" trade-off. AC7 proposes a per-request option; should it be a collection or cluster setting instead?
