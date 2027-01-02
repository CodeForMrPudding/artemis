---
id: REQ-009
type: requirement
title: Durability and crash recovery
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-002, ADR-003, ADR-004, ADR-016, ADR-020, ADR-021]
  requirements: [REQ-002, REQ-011, REQ-012, REQ-014, REQ-015, REQ-021, REQ-023]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-005, DES-007, DES-008, DES-009, DES-011, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-004, TST-005, TST-007, TST-008, TST-009, TST-011, TST-013, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-004, CR-005, CR-006, CR-007, CR-013, CR-014]
  code: [storage/src/main/java/io/artemis/storage/RecordCodec.java, storage/src/main/java/io/artemis/storage/CorruptRecordException.java, storage/src/main/java/io/artemis/storage/StorageConfiguration.java, storage/src/main/java/io/artemis/storage/RecordView.java, storage/src/main/java/io/artemis/storage/Utf8.java, storage/src/main/java/io/artemis/storage/Disk.java, storage/src/main/java/io/artemis/storage/SystemDisk.java, storage/src/main/java/io/artemis/storage/ShardLog.java, storage/src/main/java/io/artemis/storage/LogScan.java, storage/src/main/java/io/artemis/storage/LogFormat.java, storage/src/main/java/io/artemis/storage/LogFileReader.java, storage/src/main/java/io/artemis/storage/VersionedFile.java, storage/src/main/java/io/artemis/storage/LogTail.java, storage/src/main/java/io/artemis/storage/LogMemory.java, storage/src/main/java/io/artemis/storage/SyncPolicy.java, storage/src/main/java/io/artemis/storage/LogEntry.java, storage/src/main/java/io/artemis/storage/LogFile.java, storage/src/main/java/io/artemis/storage/LogReport.java, storage/src/main/java/io/artemis/storage/LogShared.java, storage/src/main/java/io/artemis/storage/LogSettings.java, storage/src/main/java/io/artemis/storage/Checksum.java, storage/src/main/java/io/artemis/storage/CheckedRead.java, storage/src/main/java/io/artemis/storage/ReplicaId.java, storage/src/main/java/io/artemis/storage/Background.java, storage/src/main/java/io/artemis/storage/BackgroundThreads.java, storage/src/main/java/io/artemis/storage/Mistake.java, storage/src/main/java/io/artemis/storage/Damaged.java, storage/src/main/java/io/artemis/storage/DiskFull.java, storage/src/main/java/io/artemis/storage/LogFailed.java, storage/src/main/java/io/artemis/storage/NoLongerKept.java, storage/src/main/java/io/artemis/storage/UnknownFormat.java, storage/src/main/java/io/artemis/storage/NotOpened.java, storage/src/main/java/io/artemis/storage/BlockFormat.java, storage/src/main/java/io/artemis/storage/BlockFileWriter.java, storage/src/main/java/io/artemis/storage/BlockFile.java, storage/src/main/java/io/artemis/storage/SegmentWriter.java, storage/src/main/java/io/artemis/storage/SegmentReader.java, storage/src/main/java/io/artemis/storage/BlockFileType.java, storage/src/main/java/io/artemis/storage/FileId.java, storage/src/main/java/io/artemis/storage/OpenFiles.java, storage/src/main/java/io/artemis/storage/Leftover.java, storage/src/main/java/io/artemis/storage/Manifest.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/Replica.java, storage/src/main/java/io/artemis/storage/ReplicaReport.java, storage/src/main/java/io/artemis/storage/Compactor.java, storage/src/main/java/io/artemis/storage/CompactionRules.java, storage/src/main/java/io/artemis/storage/CompactionQueue.java, storage/src/main/java/io/artemis/storage/RowMarks.java, storage/src/main/java/io/artemis/storage/ReplicaPlace.java, storage/src/main/java/io/artemis/storage/SecondDirectory.java, storage/src/main/java/io/artemis/storage/SnapshotTarget.java, storage/src/main/java/io/artemis/storage/SegmentCheck.java, storage/src/main/java/io/artemis/storage/Storage.java, storage/src/main/java/io/artemis/storage/OpenLogs.java, storage/src/main/java/io/artemis/storage/ReplicaListener.java, storage/src/main/java/io/artemis/storage/Trash.java, storage/src/main/java/io/artemis/storage/DataDirectoryInUse.java, storage/src/main/java/io/artemis/storage/HardLinksMissing.java, storage/src/main/java/io/artemis/storage/MemoryShares.java, storage/src/main/java/io/artemis/storage/FormatCheck.java, storage/src/main/java/io/artemis/storage/Space.java, storage/src/main/java/io/artemis/storage/DiskSpace.java, storage/src/main/java/io/artemis/storage/DiskState.java, storage/src/main/java/io/artemis/storage/BackgroundCheck.java, storage/src/main/java/io/artemis/storage/GroupMemory.java, storage/src/main/java/io/artemis/storage/CheckpointFile.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java, storage/src/test/java/io/artemis/storage/RecordViewTest.java, storage/src/test/java/io/artemis/storage/ShardLogTest.java, storage/src/test/java/io/artemis/storage/LogScanTest.java, storage/src/test/java/io/artemis/storage/LogCrashTest.java, storage/src/test/java/io/artemis/storage/VersionedFileTest.java, storage/src/test/java/io/artemis/storage/SystemDiskTest.java, storage/src/test/java/io/artemis/storage/LogFaultTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/OpenFilesTest.java, storage/src/test/java/io/artemis/storage/StoreCrashTest.java, storage/src/test/java/io/artemis/storage/ManifestTest.java, storage/src/test/java/io/artemis/storage/StoreFixture.java, storage/src/test/java/io/artemis/storage/StoreCrashRun.java, storage/src/test/java/io/artemis/storage/CompactionTest.java, storage/src/test/java/io/artemis/storage/CompactionBenchmark.java, storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/SnapshotTest.java, storage/src/test/java/io/artemis/storage/StorageTest.java, storage/src/test/java/io/artemis/storage/LogFailureTest.java, storage/src/test/java/io/artemis/storage/DiskSpaceTest.java, storage/src/test/java/io/artemis/storage/KilledNodeTest.java, storage/src/test/java/io/artemis/storage/NodeFixture.java, storage/src/test/java/io/artemis/storage/BackgroundCheckTest.java, storage/src/test/java/io/artemis/storage/GroupMemoryTest.java, storage/src/test/java/io/artemis/storage/StoreBenchmark.java, storage/src/test/java/io/artemis/storage/CheckpointFileTest.java]
acceptance:
  - AC1: Under the default sync policy, every write acknowledged by a node survives a kill of the node's process and a power loss of its host
  - AC2: After a restart, a node's data contains every write it acknowledged, except writes the interval policy allows a power loss to lose (AC7); a write in flight at the crash is either fully present or absent, never partly applied
  - AC3: Data damaged on disk (a flipped bit, a truncated file) is detected when it is read or recovered; the node never returns a damaged record and logs the file and offset
  - AC4: A shard whose local data is damaged recovers it from another replica (REQ-011); a node with no healthy replica to recover from keeps that shard offline and reports it, rather than serving partial data
  - AC5: The operator can choose a sync policy of per-write (the default) or interval, every 10 ms unless configured otherwise (interval value proposed)
  - AC6: A node restarting with 1 GiB (proposed) of unflushed log per shard is ready to serve that shard within 60 s (proposed)
  - AC7: Under the interval policy, a single-node power loss loses at most the writes that node acknowledged during the last sync interval, and the operator guide states this
  - AC8: A client read that meets damaged data is answered from a healthy replica, or fails with a retryable unavailable error when there is none (proposed); it never returns the damaged data
  - AC9: 'A write counts as durable on a node once the node''s sync policy covers it: under per-write it survives a process kill and a power loss; under interval it survives a process kill at once, and a power loss from the next sync on'
  - AC10: Some disks lose their data when the machine stops or its host fails, such as a cloud machine's instance storage. On them, AC1, AC2 and AC9 hold for a kill of the process and a restart only. A write the cluster acknowledged survives the loss of one machine through its replicas (REQ-011 AC3), and the lost replica is copied again (REQ-011 AC9). Losing more than one machine at once, such as every machine stopped or a zone lost under a cluster in one zone, can lose acknowledged writes. GUIDE-002 says how to stop such a cluster safely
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

- (smari) Confirm the recovery budget (AC6, proposed).
- (smari) Is interval sync wanted in v1, and is 10 ms the right default interval (AC5, proposed)? Replication (REQ-011) already protects against a single node's power loss.
- (smari) Confirm that a client read meeting damage is answered from another replica or fails as unavailable (AC8, proposed).
