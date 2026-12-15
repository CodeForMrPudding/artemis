---
id: REQ-010
type: requirement
title: Horizontal scaling through sharding
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-004, REQ-011, REQ-012, REQ-021]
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
  - AC1: A collection's records are split across shards placed on several nodes, so no single node needs to hold a whole collection
  - AC2: With N nodes of equal capacity, the cluster stores at least 0.8 (proposed) times N times one node's capacity, divided by the replication factor
  - AC3: A shard that grows past the split threshold (proposed 8 GiB or 10 million records) splits in two without any read or write failing for more than 1 s (proposed); shards that shrink below a quarter of the threshold merge
  - AC4: A key read or write contacts only the shard that owns the key
  - AC5: A search contacts every shard that can hold a result, and only those
---

## Why

One machine cannot hold or search every vector an application stores. Capacity must grow by adding nodes (spec.md section 2).

## What

Artemis splits each collection into shards, spreads them across nodes, and splits or merges shards as data grows or shrinks, without operator action.

## Out of scope

- Placement constraints and moves themselves: REQ-012.
- Partitioning by vector similarity; the v1 scheme is an architecture decision (planned in CR-002).

## Open questions

- (smari) Confirm the split threshold and the 0.8 capacity factor.
- (smari) Under hash partitioning, every search contacts every shard (AC5). Is that acceptable for v1?
