---
id: REQ-010
type: requirement
title: Horizontal scaling through sharding
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-003, ADR-005, ADR-008, ADR-018]
  requirements: [REQ-004, REQ-011, REQ-012, REQ-021]
  designs: [ARCH-001, DES-007, PRD-001]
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
  - AC1: In a cluster with more members than configured replicas, a collection larger than the split threshold (AC3) is split across shards placed on several nodes, so no single node needs to hold all of it
  - AC2: With N nodes of equal capacity, and no failure domains or the same number of nodes in each, the cluster stores at least 0.8 (proposed) times N times one node's capacity, divided by the replication factor; one node's capacity is the amount of data a one-node cluster on the same machine stores before its disk is full
  - AC3: A shard that grows past the split threshold (proposed 8 GiB or 10 million records) splits in two; during the split no read or write fails, and none takes more than 1 s (proposed) longer than it would otherwise
  - AC4: Two shards that own neighbouring parts of the key space and both hold less than a quarter of the split threshold (proposed) merge into one, with the same guarantee as AC3
  - AC5: A key read or write contacts only the shard that owns the key
  - AC6: A search contacts every shard that can hold a result, and only those
---

## Why

One machine cannot hold or search every vector an application stores. Capacity must grow by adding nodes (spec.md section 2).

## What

Artemis splits each collection into shards, spreads them across nodes, and splits or merges shards as data grows or shrinks, without operator action.

## Out of scope

- Placement constraints and moves themselves: REQ-012.
- Partitioning by vector similarity; the v1 scheme is an architecture decision (planned in CR-002).

## Open questions

- (smari) Confirm the 0.8 capacity factor (AC2), the split threshold and the 1 s delay limit (AC3), and the merge point (AC4), all proposed.
- (smari) Under hash partitioning, every search contacts every shard (AC6). Is that acceptable for v1?
