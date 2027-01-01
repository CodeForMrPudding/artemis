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
  requirements: [REQ-004, REQ-011, REQ-012, REQ-021, REQ-028]
  designs: [ARCH-001, DES-002, DES-005, DES-006, DES-007, PRD-001]
  ux: [UX-002]
  test_specs: [TST-002, TST-005, TST-006, TST-007, TST-014]
  guides: [GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-006, CR-013]
  code: [storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/SplitPoint.java, storage/src/main/java/io/artemis/storage/SecondReplica.java, storage/src/main/java/io/artemis/storage/SecondDirectory.java]
  tests: [storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/SplitBenchmark.java]
acceptance:
  - AC1: In a cluster with more members than configured replicas, a collection larger than the split threshold (AC3) is split across shards placed on several nodes, so no single node needs to hold all of it
  - AC2: With N nodes of equal capacity, and no failure domains or the same number of nodes in each, the cluster stores at least 0.8 (proposed) times N times one node's capacity, divided by the replication factor; one node's capacity is the amount of data a one-node cluster on the same machine stores before its disk is full
  - AC3: A shard that grows past the split threshold (proposed 8 GiB or 10 million records) splits in two; during the split no read or write fails, and none takes more than 1 s (proposed) longer than it would otherwise
  - AC5: A key read or write contacts only the shard that owns the key
  - AC6: A search contacts every shard that can hold a result, and only those
---

## Why

One machine cannot hold or search every vector an application stores. Capacity must grow by adding nodes (spec.md section 2).

## What

Artemis splits each collection into shards, spreads them across nodes, and splits shards as data grows, without operator action.

## Out of scope

- Merging small shards: REQ-028, a later feature. It was AC4 here until 2026-12-16, and the other criteria keep their numbers.
- Placement constraints and moves themselves: REQ-012.
- Partitioning by vector similarity; the v1 scheme is an architecture decision (planned in CR-002).

## Open questions

- (smari) Confirm the 0.8 capacity factor (AC2), and the split threshold and the 1 s delay limit (AC3), all proposed.
- (smari) Under hash partitioning, every search contacts every shard (AC6). Is that acceptable for v1?
