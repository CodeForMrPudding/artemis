---
id: REQ-009
type: requirement
title: Durability and crash recovery
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-002, REQ-011, REQ-014, REQ-023]
  designs: [PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: [storage/src/main/java/io/artemis/storage/StorageEngine.java, storage/src/main/java/io/artemis/storage/RecordCodec.java, storage/src/main/java/io/artemis/storage/CorruptRecordException.java, storage/src/main/java/io/artemis/storage/StorageConfiguration.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java]
acceptance:
  - AC1: Under the default sync policy, every write acknowledged by a node survives a kill of the node's process and a power loss of its host
  - AC2: After a restart, a node's data contains every acknowledged write; a write in flight at the crash is either fully present or absent, never partly applied
  - AC3: Data damaged on disk (a flipped bit, a truncated file) is detected when it is read or recovered; the node never returns a damaged record and logs the file and offset
  - AC4: A shard whose local data is damaged recovers it from another replica (REQ-011); a node with no healthy replica to recover from keeps that shard offline and reports it, rather than serving partial data
  - AC5: The operator can choose a sync policy of per-write (default) or interval, every 10 ms by default (proposed); for interval, the guide states the maximum time window of acknowledged writes a single-node power loss can lose, and the node never exceeds it
  - AC6: A node restarting with 1 GiB (proposed) of unflushed log per shard is ready to serve that shard within 60 s (proposed)
---

## Why

A database that loses acknowledged writes is not usable. Each node must keep what it acknowledged across crashes, and must never serve damaged data (spec.md section 6.5).

## What

Each node persists the data of its shards so that acknowledged writes survive process crashes and power loss, detects damage, and recovers to a consistent state on restart.

## Out of scope

- Backup and restore to external storage (not requested yet).
- Point-in-time recovery.
- Encryption at rest: REQ-023.

## Open questions

- (smari) Confirm the recovery budget in AC6.
- (smari) Is interval sync wanted in v1, given that replication (REQ-011) already protects against a single node's power loss?
