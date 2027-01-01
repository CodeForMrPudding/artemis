---
id: REQ-011
type: requirement
title: Replication and failover
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-002, ADR-005, ADR-006, ADR-007, ADR-011, ADR-012, ADR-016, ADR-017, ADR-022, ADR-023]
  requirements: [REQ-002, REQ-004, REQ-009, REQ-010, REQ-012, REQ-013, REQ-014, REQ-025, REQ-028, REQ-021]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-004, TST-005, TST-006, TST-007, TST-008, TST-010, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-006, CR-013]
  code: [storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/Snapshot.java, storage/src/main/java/io/artemis/storage/SnapshotFile.java, storage/src/main/java/io/artemis/storage/SnapshotTarget.java, storage/src/main/java/io/artemis/storage/SegmentCheck.java]
  tests: [storage/src/test/java/io/artemis/storage/SnapshotTest.java]
acceptance:
  - AC1: The operator configures how many replicas each shard keeps, 3 by default (proposed); replicas of a shard are always on distinct nodes
  - AC2: A write is acknowledged only after it is durable (REQ-009 AC9) on a majority of the shard's current replicas; a replica on a down node still counts towards the number needed, and a replica that is new, was rebuilt or has lost writes is never counted as holding a write it does not hold
  - AC3: With 3 replicas, losing any one node loses no acknowledged write, and every shard serves reads and writes again once any leader failover (AC4) completes
  - AC4: When a shard's leader fails, the shard accepts writes again within 10 s (proposed)
  - AC5: When a majority of a shard's replicas is unavailable, writes and key reads on that shard fail with a retryable unavailable error that names the shard; a write that was already under way may instead end with a timeout error that says its outcome is unknown
  - AC6: A search that needs a shard which cannot serve it fails by default, with an error naming the shards
  - AC7: A search that asks for partial results in its request returns the results of the shards that answered before the deadline, marks the response partial and lists the missing shards
  - AC8: The number of replicas a shard aims for is the smaller of the configured number and the number of cluster members; a member counts whether it is up or down, so a failure never lowers that number or the majority a write needs
  - AC9: When nodes join, replicas are added until the configured number is reached, with no operator action and no request failing or waiting because a new replica is still copying; until then status reports the shards as under-replicated
  - AC10: When the operator labels failure domains, a shard's replicas are spread as evenly as possible over them, also when that leaves nodes unevenly filled; with fewer domains than replicas the number of replicas stays the same, and status reports how many shards have replicas sharing a domain
---

## Why

Nodes fail. Data must survive the failure of a node and stay available for reads and writes (spec.md section 2, sections 6.7 and 6.9).

## What

Each shard is replicated across nodes with majority agreement on every write, and fails over to a new leader on its own. A cluster with fewer members than the configured number still works, with less protection: one member has no protection against losing that node, and with two members losing either one stops every request except status and node removal, until the node returns or is removed (REQ-012 AC9, AC12). When failure domains have different numbers of nodes, the smallest domains fill first and limit how much the cluster can store.

## Out of scope

- Cross-region replication: REQ-025.
- Choosing which nodes hold replicas: REQ-012.

## Open questions

- (smari) Confirm 3 replicas by default (AC1, proposed; spec/07 leaves 3 or 5 open) and the 10 s failover target (AC4, proposed).
