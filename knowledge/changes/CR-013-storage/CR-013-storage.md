---
id: CR-013
type: change
title: Build storage, with the crash simulator (PLAN-001 step 4)
status: draft
owner: smari
created: 2026-12-31
requested_by: smari
pipeline: PIPE-001
entry_stage: pre-development
entry_step: design
stage: testing
handoff:
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-019, REQ-020, REQ-021, REQ-022, REQ-014]
  decisions: [ADR-003, ADR-004, ADR-016, ADR-020]
  designs: [DES-005, DES-013]
  ux: [UX-002]
  test_specs: [TST-005, TST-013]
  guides: []
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-007, CR-014]
  code: [storage/src/main/java/io/artemis/storage/Disk.java, storage/src/main/java/io/artemis/storage/SystemDisk.java, storage/src/main/java/io/artemis/storage/ShardLog.java, storage/src/main/java/io/artemis/storage/LogScan.java, storage/src/main/java/io/artemis/storage/LogFormat.java, storage/src/main/java/io/artemis/storage/LogFileReader.java, storage/src/main/java/io/artemis/storage/VersionedFile.java, storage/src/main/java/io/artemis/storage/LogTail.java, storage/src/main/java/io/artemis/storage/LogMemory.java, storage/src/main/java/io/artemis/storage/SyncPolicy.java, storage/src/main/java/io/artemis/storage/LogEntry.java, storage/src/main/java/io/artemis/storage/LogFile.java, storage/src/main/java/io/artemis/storage/LogReport.java, storage/src/main/java/io/artemis/storage/LogShared.java, storage/src/main/java/io/artemis/storage/LogSettings.java, storage/src/main/java/io/artemis/storage/Checksum.java, storage/src/main/java/io/artemis/storage/CheckedRead.java, storage/src/main/java/io/artemis/storage/ReplicaId.java, storage/src/main/java/io/artemis/storage/Background.java, storage/src/main/java/io/artemis/storage/BackgroundThreads.java, storage/src/main/java/io/artemis/storage/Mistake.java, storage/src/main/java/io/artemis/storage/Damaged.java, storage/src/main/java/io/artemis/storage/DiskFull.java, storage/src/main/java/io/artemis/storage/LogFailed.java, storage/src/main/java/io/artemis/storage/NoLongerKept.java, storage/src/main/java/io/artemis/storage/UnknownFormat.java, storage/src/main/java/io/artemis/storage/NotOpened.java, storage/src/main/java/io/artemis/storage/BlockFormat.java, storage/src/main/java/io/artemis/storage/BlockFileType.java, storage/src/main/java/io/artemis/storage/FileId.java, storage/src/main/java/io/artemis/storage/BlockFileWriter.java, storage/src/main/java/io/artemis/storage/BlockFile.java, storage/src/main/java/io/artemis/storage/OpenFiles.java, storage/src/main/java/io/artemis/storage/BlockCache.java, storage/src/main/java/io/artemis/storage/BlockReader.java, storage/src/main/java/io/artemis/storage/Overloaded.java, storage/src/main/java/io/artemis/storage/SegmentWriter.java, storage/src/main/java/io/artemis/storage/SpooledNumbers.java, storage/src/main/java/io/artemis/storage/SegmentLayout.java, storage/src/main/java/io/artemis/storage/Segment.java, storage/src/main/java/io/artemis/storage/SegmentReader.java, storage/src/main/java/io/artemis/storage/Counted.java, storage/src/main/java/io/artemis/storage/Keys.java, storage/src/main/java/io/artemis/storage/Memtable.java, storage/src/main/java/io/artemis/storage/MemtableMemory.java, storage/src/main/java/io/artemis/storage/Leftover.java, storage/src/main/java/io/artemis/storage/Manifest.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/StoreParts.java, storage/src/main/java/io/artemis/storage/StoreShared.java, storage/src/main/java/io/artemis/storage/StoreSettings.java, storage/src/main/java/io/artemis/storage/AppliedEntry.java, storage/src/main/java/io/artemis/storage/ShardIndex.java, storage/src/main/java/io/artemis/storage/ShardView.java, storage/src/main/java/io/artemis/storage/Replica.java, storage/src/main/java/io/artemis/storage/ReplicaReport.java, storage/src/main/java/io/artemis/storage/ReplicaPlace.java, storage/src/main/java/io/artemis/storage/SecondReplica.java, storage/src/main/java/io/artemis/storage/SecondDirectory.java, storage/src/main/java/io/artemis/storage/SplitPoint.java, storage/src/main/java/io/artemis/storage/Snapshot.java, storage/src/main/java/io/artemis/storage/SnapshotFile.java, storage/src/main/java/io/artemis/storage/SnapshotTarget.java, storage/src/main/java/io/artemis/storage/SegmentCheck.java, storage/src/main/java/io/artemis/storage/Storage.java, storage/src/main/java/io/artemis/storage/OpenLogs.java, storage/src/main/java/io/artemis/storage/ReplicaListener.java, storage/src/main/java/io/artemis/storage/Trash.java, storage/src/main/java/io/artemis/storage/Space.java, storage/src/main/java/io/artemis/storage/DiskSpace.java, storage/src/main/java/io/artemis/storage/DiskState.java, storage/src/main/java/io/artemis/storage/DataDirectoryInUse.java, storage/src/main/java/io/artemis/storage/HardLinksMissing.java, storage/src/main/java/io/artemis/storage/MemoryShares.java, storage/src/main/java/io/artemis/storage/StorageConfiguration.java, storage/src/main/java/io/artemis/storage/FormatCheck.java, node/src/main/java/io/artemis/node/Application.java, storage/src/main/java/io/artemis/storage/BackgroundCheck.java, storage/src/main/java/io/artemis/storage/StorageMetrics.java, storage/src/main/java/io/artemis/storage/CheckpointFile.java, storage/src/main/java/io/artemis/storage/GroupMemory.java]
  tests: [storage/src/test/java/io/artemis/storage/ShardLogTest.java, storage/src/test/java/io/artemis/storage/LogScanTest.java, storage/src/test/java/io/artemis/storage/LogCrashTest.java, storage/src/test/java/io/artemis/storage/VersionedFileTest.java, storage/src/test/java/io/artemis/storage/SystemDiskTest.java, storage/src/test/java/io/artemis/storage/ModelDisk.java, storage/src/test/java/io/artemis/storage/LogFaultTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/BlockCacheTest.java, storage/src/test/java/io/artemis/storage/OpenFilesTest.java, storage/src/test/java/io/artemis/storage/MemtableTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/StoreCrashTest.java, storage/src/test/java/io/artemis/storage/ManifestTest.java, storage/src/test/java/io/artemis/storage/StoreFixture.java, storage/src/test/java/io/artemis/storage/StoreCrashRun.java, storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/SnapshotTest.java, storage/src/test/java/io/artemis/storage/SentSnapshot.java, storage/src/test/java/io/artemis/storage/SplitBenchmark.java, storage/src/test/java/io/artemis/storage/StorageTest.java, storage/src/test/java/io/artemis/storage/LogFailureTest.java, storage/src/test/java/io/artemis/storage/DiskSpaceTest.java, storage/src/test/java/io/artemis/storage/KilledNodeTest.java, storage/src/test/java/io/artemis/storage/NodeFixture.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java, storage/src/test/java/io/artemis/storage/BackgroundCheckTest.java, storage/src/test/java/io/artemis/storage/StorageMetricsTest.java, storage/src/test/java/io/artemis/storage/CheckpointFileTest.java, storage/src/test/java/io/artemis/storage/GroupMemoryTest.java, storage/src/test/java/io/artemis/storage/StoreBenchmark.java, storage/src/test/java/io/artemis/storage/Gate.java]
---

## Request

smari, 2026-12-31: "I want you to publish all the PRs till tokens run out. I want you to provide evidence of work. If something fails fix it and run a review round on the proposed fix." The message before it showed storage as the next step of PLAN-001, after CR-012.

## Impact assessment

Step 4 builds DES-005, which was approved at the start, and implements the cases of TST-005. No requirement changes. At the start, DES-005 was to get one addition only, the position that `append` takes (Choices). If the code shows that DES-005 cannot work as written, the work stops there and goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `storage` | New: the disk interface, the log, memtables, segments, the block cache, the store of a shard, compaction, splits, snapshots, and `Storage` for the node. `StorageEngine` is removed at the end (DES-005) |
| TST-005 | Its cases are implemented; `links.tests` gets their paths |
| TST-013 F-1, F-2, I-2, I-3 | They use `ShardStore`, so they run at this step (PLAN-001) |
| TST-013 F-1, F-2, I-2, I-3: paths | The paths of these tests go into `links.tests` of TST-013 and DES-013, which stay approved |
| DES-005, and the requirements it covers | `links.code` gets the code paths. Part 4 removes the path of `StorageEngine.java` from REQ-009 and wherever else it stands |
| STD-003 | It cites `StorageEngine` as an example in rules 4 to 6 and its closing paragraph. Part 4 proposes another example, which smari approves |
| CR-014 | New: the runs on ARM. smari accepted on 2026-12-22 that they become a new CR if no ARM machine or CI exists by step 4 (CR-007), and none does |

**Escalated on 2026-12-31.** Parts 1 to 3 ran under PIPE-002 and are merged. The change of the design after them belongs to PIPE-001, so this CR went to pre-development, step design. smari approved DES-005 and TST-005 on the same day, so it is back in development for part 4.

**Entry stage at the start:** development, under PIPE-002, as PLAN-001 says for each step. The log, segments, manifest and snapshots are a protected area (AGENTS.md), so they enter no lower than Design. Their design and test specification are approved, so this CR adds no design. smari merges its code.

**What does not apply,** as assessed at the start: no product or pre-development stage, since DES-005 and TST-005 were approved. No UX or guide: only other modules call `storage`. No regression case: this builds new code and fixes no bug.

## Dependencies

None: steps 1 and 3 of PLAN-001 are merged. CR-012 was to come first by smari's choice of order. Its design waits for approval as pull request #17, and nothing here depends on it.

The first merge request of part 4 branches from `cr-013-storage-design` (#22), because both change this CR. Its code follows the text on compaction, which that change leaves as it was approved.

## Implementation plan

The step is built in four parts, each a merge request of its own (proposed), so that each can be reviewed closely. A part that needs an unmerged one branches from it, and names it here.

| Part | What it builds | Cases of TST-005 run whole | Cases run for its own files or steps |
|---|---|---|---|
| 1. The log | `Disk`, the crash simulator, `ShardLog`, `state` | U-1 to U-6, U-9 to U-12a, U-27a, U-33; I-5; M-1, M-2, M-5, M-8 | The log in C-1 to C-7 and C-20: its report and its entries; U-8 but its flush; log and `state` in U-7, U-12b, U-34, U-35, S-1, C-18, I-1 and I-6 |
| 2. Segments and memory | Block files, writing and searching segments, the block cache, memtables, their memory | U-13a, U-27c, U-29 | U-27 but the split; U-27b on x86; block files in U-7, U-35, S-1 and I-1 |
| 3. The store | Manifest, `apply`, views, flush, opening a shard | U-14, U-17, U-18; C-8 to C-10; I-2; M-3, M-4, M-9; TST-013 F-1, F-2, I-2, I-3 | U-28 but the shares of memory, which `Storage` gives out; I-8 but the checkpoints; records and counts in C-1 to C-7 and C-20; the process kill of F-1; the flush of U-8; U-13, U-15, U-16, U-23 to U-25 and I-3 with flushes only; U-26 on x86; the manifest in U-7, U-12b, U-34, U-35, S-1 and C-18; flushes in I-1 and I-6 |
| 4. The node | Compaction, split, snapshots, `clear`, `Storage`, disk space, the check in the background, metrics, and `checkpointFile` for `index` | U-19 to U-22, U-30 to U-32, U-36, U-37; F-2 to F-4; C-11 to C-17, C-19; I-4; M-6, M-7, M-10; S-2, S-3, S-5; UC-1 | The rest of every case in the column above; P-1 to P-7 on this machine |

**Part 1,** on branch `cr-013-storage`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The interface to files, and its version for the real disk | `Disk.java`, `SystemDisk.java` | Used by all | `gradlew.bat :storage:test` |
| 2 | The crash simulator: a model of the disk that keeps what a power loss may leave | `ModelDisk.java`, `LogCrashRun.java`, `LogFixture.java` and `ManualBackground.java` in the tests | Used by all | as above |
| 3 | The bytes of log files, groups and `state`, and their checks | `LogFormat.java`, `LogFileReader.java`, `VersionedFile.java`, `Checksum.java` | U-4, U-5, U-7, S-1, U-33 | as above |
| 4 | Opening a log: interrupted or damaged | `LogScan.java`, `LogReport.java`, `LogFile.java` | U-4 to U-7, U-12b, U-34, U-35; I-5 with `python tools/log-model/log_model.py` | as above |
| 5 | `ShardLog`: append, sync, both policies, new files, cuts, closing groups, deletion, reading, the last entries in memory | `ShardLog.java`, `LogTail.java`, `LogMemory.java`, `LogEntry.java`, `LogShared.java`, `CheckedRead.java`, `ReplicaId.java`, `SyncPolicy.java`, `Background.java`, `BackgroundThreads.java`, `LogSettings.java`, and the errors `Damaged`, `LogFailed`, `DiskFull`, `NoLongerKept`, `UnknownFormat` | U-1 to U-3, U-8 to U-12a, U-27a, C-1 to C-7, C-18, C-20, I-1, I-6 | as above |
| 6 | The mistakes that the simulator must find | `Mistake.java`, a switch only tests can set | M-1, M-2, M-5, M-8 | as above |

**Part 2,** on branch `cr-013-storage-segments`. It branches from `cr-013-storage`, because it uses the disk and the simulator of part 1, and merges after it:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | Block files: header, blocks, list of checksums; writing and reading | `BlockFormat.java`, `BlockFileType.java`, `FileId.java`, `BlockFileWriter.java`, `BlockFile.java` | Block files in U-7, U-35, S-1, I-1, I-6 | `gradlew.bat :storage:test` |
| 2 | The limit of open files | `OpenFiles.java`, `NotOpened.java`, `CheckedRead.java`, `Leftover.java` | U-29 | as above |
| 3 | The block cache, and a reader that holds at most 8 blocks | `BlockCache.java`, `BlockReader.java`, `Overloaded.java` | U-27 but the split, U-27b on x86 | as above |
| 4 | Segments: writing, finding a key, reading a row | `SegmentWriter.java`, `SpooledNumbers.java`, `SegmentLayout.java`, `Segment.java`, `SegmentReader.java`, `Counted.java`, `Keys.java` | U-13a; the parts of U-7, S-1 and I-1 for rows | as above |
| 5 | Memtables and their memory | `Memtable.java`, `MemtableMemory.java` | U-27c; finding and visibility as U-13 and U-15 need them | as above |

**Part 3,** on branch `cr-013-storage-store`. It branches from `cr-013-storage-segments` and merges after it:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The manifest and its limits | `Manifest.java`, `VersionedFile.java`, `BlockFile.java`, `BlockFormat.java` | The manifest in U-7, U-33 to U-35, S-1 | `gradlew.bat :storage:test` |
| 2 | Marks of rows that are gone, in memtables | `Memtable.java` | U-15, U-24 | as above |
| 3 | The store: check, apply, counts, range, flush and its triggers | `ShardStore.java`, `StoreParts.java`, `StoreShared.java`, `StoreSettings.java`, `AppliedEntry.java`, `ShardIndex.java` | U-13 to U-18, U-23, U-28, I-2, I-8, TST-013 F-1, F-2, I-2 | as above |
| 4 | Views | `ShardView.java`, `SegmentReader.java`, `Segment.java` | U-24 to U-26, TST-013 I-3 | as above |
| 5 | Opening a replica, and what was found | `Replica.java`, `ReplicaReport.java`, `ShardLog.java` | U-12b; the process kill of F-1 | as above |
| 6 | Crashes, failing disks and the mistakes that must be found | `Mistake.java`; `StoreCrashRun.java` and `StoreFixture.java` in the tests | C-1 to C-10, C-18, C-20; I-1, I-3, I-6; M-1 to M-4, M-9 | as above |

**Part 4** comes as four merge requests (proposed), because it is larger than the others. Part 4c was split in two when it began:

| Request | What it builds | Cases |
|---|---|---|
| 4a | Compaction | U-21, U-22, C-11, M-6, M-10, F-4; compactions in U-13, U-15, U-16, U-24, U-25, I-1 and I-3; I-4; P-3 |
| 4b | Split, snapshots, `clear` | U-19, U-20, U-32; C-12 to C-15, C-17; M-7; S-2, S-3; P-4 |
| 4c | `Storage` with its directories and its lock, disk space, the shares of memory, and the code for the change of the design. Also the memory of a store whose log ended (P4-3) | U-28, U-31, U-34 to U-37, C-16, C-18 to C-20c, I-1 and I-6 for these, UC-1 |
| 4d | First the findings R5-1 to R5-3. Then the check in the background, metrics, `checkpointFile`, the log line for damage, and `StorageEngine` removed | U-30, F-2, F-3, I-8, S-5, P-1, P-2, P-5 to P-7, and all others |

**Part 4a,** on branch `cr-013-storage-node`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | Which segments are written again, and the limits of the node | `CompactionRules.java`, `CompactionQueue.java` | U-21, U-22 | `gradlew.bat :storage:test` |
| 2 | Copying rows past the cache | `Compactor.java`, `Blocks.java`, `DirectBlocks.java`, `BlockReader.java`, `SegmentReader.java` | U-22 | as above |
| 3 | The new manifest, and the change between two entries | `ShardStore.java`, `StoreParts.java`, `RowMarks.java`, `Segment.java` | U-13, U-15, U-16, U-24, U-25, I-1, I-3, C-11, M-6, M-10 | as above |
| 4 | Space and pauses on a real disk | `CompactionBenchmark.java` in the tests; `BlockCache.java` | F-4, P-3 | `gradlew.bat :storage:performanceTest` |

**Part 4b,** on branch `cr-013-storage-copies`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | Hard links, moving a directory, deleting a whole directory | `Disk.java`, `SystemDisk.java`, `OpenFiles.java`, `Leftover.java`; `ModelDisk.java` in the tests | C-12 to C-15 | `gradlew.bat :storage:test` |
| 2 | The point of a split, the second replica, and the range of the first one | `SplitPoint.java`, `SecondReplica.java`, `SecondDirectory.java`, `ShardStore.java`, `ShardView.java`, `Manifest.java`, `Mistake.java` | U-19, U-27, C-12 to C-14, M-7, I-1, I-3 | as above |
| 3 | Sending and receiving a snapshot | `Snapshot.java`, `SnapshotFile.java`, `SnapshotTarget.java`, `SegmentCheck.java`, `BlockFile.java`, `BlockCache.java`, `Compactor.java` | U-20, C-15, S-2, S-3, I-1 | as above |
| 4 | A new store and log in the place of the old ones, also for `clear` | `Replica.java`, `ReplicaPlace.java`, `ShardLog.java`, `ShardStore.java` | U-32, C-15, C-17, I-1 | as above |
| 5 | The pause of a split on a real disk | `SplitBenchmark.java` in the tests | P-4 | `gradlew.bat :storage:performanceTest --tests *SplitBenchmark` |

**Part 4c,** on branch `cr-013-storage-whole`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The change of the design in code: the notice, `writeState` after a failure, an opening that fails, the limit of 10 s | `OpenLogs.java`, `ReplicaListener.java`, `ShardLog.java`, `Replica.java`, `ShardStore.java`, `StoreShared.java`, `BackgroundThreads.java` | U-28, C-18, C-20 to C-20c | `gradlew.bat :storage:test` |
| 2 | What cannot be deleted goes to `trash/` | `Trash.java`, `Leftover.java`, `SecondDirectory.java`, `SnapshotTarget.java` | U-34, C-19 | as above |
| 3 | The data directory: lock, hard links, versions, leftovers, and the replicas in it | `Storage.java`, `SystemDisk.java`, `OpenFiles.java`, `FormatCheck.java`, `BlockFile.java`, `DataDirectoryInUse.java`, `HardLinksMissing.java`, `UnknownFormat.java`, `ReplicaId.java` | U-31, U-34 to U-36, C-16, C-19, I-1, I-6, UC-1, S-4 | as above |
| 4 | Disk space, and which compaction starts | `DiskSpace.java`, `DiskState.java`, `Space.java`, `CompactionRules.java`, `Compactor.java` | U-37 | as above |
| 5 | Settings and the shares of memory. A node checks these settings when it starts | `StorageConfiguration.java`, `MemoryShares.java`; `Application.java` in `node` | U-28 | `gradlew.bat :storage:test :node:test` |
| 6 | A start syncs the names that a killed run left unsynced (found in this part) | `ShardLog.java`, `ShardStore.java`, `Storage.java` | The programs of `StoreCrashTest` (C-8 to C-11), C-12 and C-16, each with a kill and then a power loss | as above |

**Part 4d,** on branch `cr-013-storage-check`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The findings R5-1 to R5-3 | `ShardStore.java`, `StoreShared.java`, `Replica.java` | U-36, I-1 | `gradlew.bat :storage:test` |
| 2 | Damage is told to `replication`, whoever finds it, with one log line | `BlockFile.java`, `Segment.java`, `SegmentReader.java`, `ShardLog.java`, `OpenLogs.java`, `ReplicaListener.java`, `Compactor.java` | F-2, F-3, S-5, U-22 | as above |
| 3 | The check in the background | `BackgroundCheck.java`, `StoreSettings.java`, `LogFileReader.java` | U-30 | as above |
| 4 | Metrics | `StorageMetrics.java`, `Storage.java`, `LogMemory.java`, `MemtableMemory.java` | The part of TST-011 F-1 for this module | as above |
| 5 | Checkpoints of `index` | `CheckpointFile.java`, `ShardStore.java` | I-8, I-1 | as above |
| 6 | The old interface goes, and STD-003 gets other examples | `StorageEngine.java`, `CloseableIterator.java` | The whole build | `gradlew.bat build` |
| 7 | The times of DES-005, and less time for a large group (found in this part) | `StoreBenchmark.java` in the tests; `GroupMemory.java`, `LogFormat.java` | P-1, P-2, P-5 to P-7, U-1 | `gradlew.bat :storage:performanceTest --tests *StoreBenchmark` |

**A change of the design** between parts 3 and 4, on branch `cr-013-storage-design`. It is at the level of Design, as AGENTS.md asks for a protected area. It changes DES-005 and TST-005 only:

| What | Where |
|---|---|
| `apply` gives up after 10 s without memory, so that `replication` can react | DES-005, Records in memory and Failure handling; TST-005 U-28 |
| `writeState` still tries after the log failed, as DES-007 step 3 needs | DES-005, Writing to the log; TST-005 C-18, C-20 and I-1 |
| What a failed `close` leaves behind | DES-005, Operations; TST-005 C-20a |
| The log tells `replication` when it fails in the background (proposed). `writeState` used to show that, and no longer does | DES-005, Operations and Writing to the log; TST-005 C-20b |
| `writeState` works after `close`, so that a failed `close` can be marked. An opening that fails closes the log without a sync (proposed) | DES-005, Operations and Opening a shard; TST-005 C-20b, C-20c |
| The choices of parts 1 to 3 below, as built | DES-005, in the sections they belong to |

Checked, unchanged: DES-007, whose step 3 now has what it needs, and whose queue handles the wait. DES-009, which uses the store through `replication`. The code for the first two rows, the notice and the row after it comes with part 4, after the approval.

**Choices inside the design** (proposed), for the reviewers. DES-005 leaves them open. Those that a caller, a file on disk or an operator can notice are in DES-005 since the change above:

- `append` also takes the position of its first entry. TST-005 U-1 expects that a wrong one is refused, and the Operations table of DES-005 names no such input. The table gets it.
- The limit of 3 MiB for one group counts the bytes on disk, with headers and tags.
- Every byte of a group's pages that carries no data is zero and is checked, so a flipped bit there is damage too.
- The checksum of a first page, of `state` and of the manifest stands at the same place in every version. A damaged version number is then damage, and not an unknown version.
- A tag must also fit its place: a group starts at a page, and its sectors follow each other. This finds a page in the wrong place more often than the tag alone.
- After each deleted log file the directory is synced. Otherwise a power loss could bring back an older file without the next one, which looks like a missing file. If that sync fails, the log fails, as for a rename.
- Under `interval`, `append` checks the oldest unsynced write just before it returns, so the write it confirms is covered too.
- A file that cannot be opened, or a new log file that cannot be made, gives a plain `IOException` from `append`, `sync` and `startFileAt`. Nothing was written then, and the same call may be tried again. Failure handling in DES-005 says so, but the Operations table names only `LogFailed`.
- `startFileAt` can also throw `Damaged`, when the entry before the position cannot be read, and `NoLongerKept`, when its file was deleted. The log is not cut then.
- `close` throws `LogFailed` when a write or sync failed before, also in the background. It syncs a log that was only opened, because DES-007 step 2 calls a stop clean only after a sync.
- A leftover file that cannot be deleted stays until the next new file or start. Only a file of a manifest that was never written stops the log, because the next manifest would bring it back.
- The last entries in memory lie off the Java heap (ADR-004), in pieces of 64 KiB from a supply for the node. A shard that gets no piece drops its own oldest entries. Each entry counts 64 bytes more, for what it takes on the Java heap.

Those of part 2:

- The checksum of a block file's header also stands at the same place in every version.
- One block file holds at most 1 TiB, so the list of checksums that opening it reads has a limit.
- Its writer keeps the start of each row's record and its magnitude in memory up to 1 MiB each. Then they go to a temporary file with checksums, until they are written at the end.
- A new block is held from the moment it gets its name until the table names it. DES-005 sets its state to 0 before that. Another reader could then claim it in between, and the table would keep a wrong entry.
- A file that was written stays open until its user closes it, whatever the limit. Closing it early could hide a failed write.
- When all open files are in use, or a closed one cannot be opened again, the read fails with `NotOpened`, a plain `IOException`. DES-005 says that this is not damage. `writeState` can throw it too, when its temporary file could not be made, for whatever reason. Nothing was written then.
- A temporary file that cannot be deleted does not fail a complete segment. It is logged, and the next start deletes it (part 3).
- When the machine has no memory for the next step, the block cache stays as small as it is. A memtable waits, as when the supply is in use.
- A memtable takes memory in pieces of 2 MiB. It is full at 32 pieces, 64 MiB. An empty one takes nothing. The 24 bytes for each row that is marked as gone come with part 3, which makes those marks.
- A vector in a memtable starts at a multiple of 64 bytes.

Those of part 3:

- `apply` takes entries that `replication` has already read: a record, a new low end of the range, or nothing. The store cannot know the types of entries. `replication` therefore also reads the log again after a start, from the flushed position on.
- An entry that changes the state of `replication` brings a way to get that state. The store keeps it with the position, and asks when it writes the manifest, from any thread. So the state always belongs to the flushed position, whoever starts the flush.
- The marks of rows that are gone lie in the memtable that was the newest when they were made. They count towards its 64 MiB. The first one also takes a table of 512 KiB.
- The manifest keeps one checksum for each file of a segment: that of the file's header, which covers the list of all others.
- A flush that would pass a limit of the manifest fails before it writes one, because the next start could not read it. Its records stay in the log and in memory.
- Each try of a flush uses a new segment number. No number is used twice.
- When the rename or the directory sync of a manifest fails, nobody knows which one is on disk. The log then ends with `LogFailed`, and the files of both stay (C-18).
- Leftover files are deleted by `start`, after the caller has read the report. Opening alone changes nothing on disk.
- `index` is not told of audit events that leave by age. It has no graph for them.
- At most 8 helpers of a shard read blocks for the next entries. Each keeps the keys of its batch in memory, so their number has a limit.
- `apply` waited for memory as long as it took. Since part 4c it gives up after 10 s (DES-005).
- When the largest memtable of the node cannot be flushed, the next largest one is. One broken shard then stops no other.
- A view that a caller asks for has a time limit for its reads, because they may wait for memory.

Those of part 4a:

- A shard looks for a job after its start, after each flush and each job, and every 10 minutes. Segments without any row left go first. Then comes the one with the most waste above 30%, then four similar ones, the smallest first, and then the waste of the whole shard.
- Waste is what the manifest marks as gone or leaves out of the range. What only memory knows does not count yet.
- Marks that no manifest has yet are kept beside the new segment until the next flush. They are collected before the manifest is written and while entries go on. Only those made meanwhile are added while none is applied.
- The manifest names segments in the order of their numbers, whichever of a flush and a compaction ends first.
- After damage is found, the shard is not compacted again until it is opened again. For now the log of the node says so. Part 4d tells `replication`, together with the check in the background.
- Other failures are tried again after 10 s, and not earlier.
- What needs much memory happens before a manifest is written, in a flush and in a compaction. If the small rest still fails, readers would stay behind the manifest. The use of the log then ends, as when nobody knows which manifest is on disk. Reading goes on, no other manifest is written, and a start goes on from the one on disk.
- Any error in the rename of a manifest or of `state`, or in the sync after it, leaves the name unsure and ends the log. This includes a lack of memory. Any earlier error leaves the old file, and the new segment is deleted.
- An entry that fails in the middle, for example for lack of memory, ends the log too. Readers do not see it. Applied again, it would count the record it replaced twice.
- A job holds its segments, but no memtable, so the memory of a flush comes back while the job runs.
- Old files are deleted in the background, not on the thread of the last reader.
- The rate of 200 MiB per second counts the bytes of records.
- The block cache takes each step of 64 MiB but the first in the background, once three quarters of the one before are used. Until it is there, old blocks give way.

Those of part 4b:

- `clear` and the end of a snapshot give back a new `Replica`, with a new log and a new store. The old ones are closed. The caller goes on as after an opening. This works for a replica that is damaged or whose log failed, too.
- `clear` therefore belongs to `Replica`, and takes the collection, the dimension and the range. The manifest that holds them may be the damaged part. The Operations table of DES-005 names no input.
- The new manifest gets a number two above that of the manifest, and above every number that a readable log file names. After a failed rename, a manifest one higher than known may be on disk.
- The new log and store are opened before the manifest is written. Hardly anything can fail after it then.
- `start` deletes the log files of a later manifest before anything else, and fails when it cannot. Flushes without an `append` would otherwise reach the number of that manifest, and the file would count.
- `split` gives the second replica opened but not started. It gives none when its directory was there already, for example after a crash, and that directory stays as it is.
- The directories `shards` and `shards/<shard>` are synced at each try of a split, also when the second replica was there. If one of these syncs fails, the log ends, because the names on disk are not known then.
- Any other failure before the manifest leaves the split undone. The same call may be made again.
- The bytes of the upper half come from the starts of its rows. Only rows that are gone are looked at one by one, because entries wait meanwhile.
- `splitPoint` counts the range in 65,536 equal pieces, and then the piece in the middle again. When two points are equally good, the lower one is taken.
- A snapshot must hold exactly the three files of each segment. It is refused when it belongs to another shard, collection or dimension, or ends before the applied position.
- One snapshot at a time arrives in a replica. Its files get names from the number in the manifest's list and from their type, never from the sender.
- After a write or sync of an arriving file failed, the whole transfer starts again. So it does after any failed end of a snapshot.
- A snapshot drops all entries of the old log, also those after its position. `replication` (step 8) must use one only when that is right.
- A snapshot is refused when its position or term is above 2^62 (proposed), because the shard would have no room to go on.
- After the manifest of a snapshot or of `clear`, no failure reaches the caller. Old files that could not be given up stay until the next start.
- The block cache refuses a file that has the id of another one and another checksum. Otherwise a wrong snapshot could change what the other file's readers see. This stops accidents. A member of the cluster that forges the checksum too could still do it. ARCH-001 accepts that a stolen node certificate gives access to all data.
- While a snapshot takes effect or `clear` runs, `replication` applies and appends nothing. It closes snapshots before it closes their store.

Those of part 4c:

- `openReplica` also takes whether the log may use the last part of the disk, as the cluster records do, and the `index` of the shard. The Operations table of DES-005 names neither.
- `openReplica` and `deleteReplica` refuse a replica that is open. `deleteReplica` also fails with `IOException` while a view or a snapshot reads its files. The same call may be made again.
- The notice has threads of its own, which are made when needed. It therefore never waits for a flush or a compaction. When the machine has no thread for it, it comes within a second.
- Nobody is told of a failed log that `replication` has already replaced, because the notice names only the replica.
- After the notice, `replication` closes the replica, as DES-007 step 3 says. Its memtables are free then, which settles P4-3.
- Only the newest log of a replica may write `state`. Older ones get an `IllegalStateException`, and so does every log once the storage is closed.
- A process can be killed between a rename and its sync. The next run sees the new name, but a power loss could still take it away. A start therefore syncs the names of all replicas, and the first sync of a log covers the directory of its replica. Nothing is deleted before these syncs.
- A new replica that fails after it has its name is moved to `trash/`. When that fails too, nobody can use it, and the next call about it tries again.
- A log file that cannot be deleted stays in its place, and is tried again each minute. DES-005 says that it moves to `trash/`. It can still be read where it is, and a log needs its files without a gap. Files left by a cut are tried again with the next new file.
- Once the storage is closed, `clear`, `finish` and `split` are refused too. Closing waits for those that run.
- When the directory above the data directory may not be read, its sync is not possible. A start that would have to make the data directory then stops, and leaves nothing behind unless it is killed just then. With a directory that was there before, it logs a warning.
- At the start, the version of every file of every replica is checked before anything is deleted. This reads the manifest and `state` whole, and only the first bytes of each log file and block file, for 16 replicas at a time. A damaged file does not stop the start, because the opening of its replica reports it.
- The data directory is made private when the node starts, also when somebody else made it. If that fails, a warning says so.
- Ids are 0 or more. Shard 0 is the one of the cluster records (DES-009).
- On a disk below 100 GiB a state ends at 1% of the disk above its limit, and not at 1 GiB (proposed). Otherwise it could never end on a very small disk.
- A compaction that does not fit never starts, in any state of the disk. It would fill the disk before it ends. Those that run at the same time share the room above the limit of `FULL`.
- At `FULL`, segments without any row left stay too, because DES-005 says that no compaction starts.
- When the free space cannot be read, the last state stays. The start fails without it.
- The background has as many threads as the machine has cores, and those for compactions on top.
- The block cache gets all memory that DES-005 leaves for `index`, until `index` exists. It never gives any back, so step 5 of PLAN-001 must take the share of `index` before the cache grows.
- Settings are read as text, so that a value that is no number gets the message of UX-002 too.

Those of part 4d:

- `replication` gets a second notice, `damageFound`, with the replica and the damage. DES-005 says that it is told of damage, and not how. It comes once for each opening, whoever finds the damage first: a read, a compaction, a split, a snapshot or the check.
- Each damage also gives a log line with shard, replica, file, offset and rule. There is at most one line a minute for each replica.
- The check reads every file of a replica: its manifest, `state`, the log and the segments. It reads past the block cache, in pieces of 1 MiB (proposed), one piece at a time on the whole node. The manifest and `state` are read whole, and a change of that file waits meanwhile.
- It begins one minute after the start of the node (proposed). Nobody knows when a file was last read before a start, so each replica is due then. They come in a random order, because a node that starts often would otherwise read the same ones each time.
- A replica that was damaged is not checked again until it is opened again. When its files could not be read for another reason, the check tries again after 10 minutes (proposed).
- Closing a replica waits for the piece that is being read, because the caller may delete the files then.
- The newest log file is checked up to the last group of the moment when the check of its replica begins. A closing group at the end of an older file is not checked. A start reads older files only up to their last entry.
- Checkpoints are left out. They are replaced every 10 minutes, and damage in one costs time and never an answer.
- A manifest that is whole but older than the last one counts as damage. The next start would otherwise go back to it.
- A new checkpoint is written beside the old one in `index/`, and `finish` puts it in place. One is written at a time, and never after the store was closed. Reading checkpoints, and dropping them after a snapshot, `clear` or a split, comes with `index` in step 5 of PLAN-001.
- `artemis_replica_bytes` counts segments and log files. It leaves out the empty log file that waits for later entries.
- `artemis_log_sync_duration_seconds` counts the syncs of entries, and not those that prepare a new log file.
- A metric that cannot be registered gives a warning, and the replica starts without it.
- Groups of 128 KiB and more are built in one of four pieces of 3 MiB that the node uses again (proposed). Their 12 MiB come on top of the shares of memory. The bytes on disk are the same.
- PRD-001, ADR-008 and DES-005 still name `StorageEngine` in sentences about the code of their time. They are corrected at their next change.

**Not run in this step:**

- F-1 needs a Linux disk and a virtual machine whose power can be cut. U-3 in part 1 and F-1 in part 3 kill the process on Windows, and the simulator stands for the power loss. The rest waits for a Linux machine.
- S-4 needs Linux or macOS. Its code and its test are written, and the test is skipped on Windows.
- U-26 and U-27b on ARM go to CR-014.
- P-1 to P-7 name the reference machine of REQ-021, which does not exist yet. Part 4 runs them here, and the report says so.

**Traces to:** the criteria in the coverage table of TST-005; part 1 to REQ-009 AC1 to AC5 and AC7 to AC9, and REQ-015 AC1 for the cache of log entries; part 2 to REQ-002 AC1 to AC3 and REQ-003 AC1, AC2 for records in memory and in segments, REQ-009 AC3 and AC8 for damage in block files, and REQ-015 AC1 for the block cache; part 3 to the same criteria through the store, REQ-001 AC10, REQ-002 AC9, REQ-004 AC7, REQ-009 AC1, AC2, AC5, AC9, REQ-013 AC2 and REQ-020 AC3; part 4a to REQ-001 AC10, REQ-002 AC1 to AC3 and AC11, and REQ-009 AC1, AC2, AC4 and AC9; part 4b to REQ-002 AC3, REQ-009 AC1, AC2 and AC3, REQ-010 AC3, REQ-011 AC9, REQ-012 AC7, and REQ-015 AC1 for blocks that two shards share; part 4c to REQ-009 AC1 to AC4 and AC9 for the start and for replicas that come and go, REQ-002 AC11 for disk space, and REQ-014 AC7 for the settings; part 4d to REQ-009 AC3, AC4, AC6 and AC8, where checkpoints serve AC6, the time of a restart, REQ-015 AC1 and AC5, and REQ-021 AC3.

**Risk and rollback.** No other module uses the log yet, so nothing else changes. Rolling back removes the new classes.

## Open questions

- (smari) Confirm the choices of part 4d, listed under "Those of part 4d".
- (smari) Approve STD-003 again. Only its examples changed, because `StorageEngine` and `CloseableIterator` are gone.
- (smari) Should DES-005 get these at its next change (proposed)? They are the notice `damageFound`, the rules of the check, and the 12 MiB for building groups. A new segment that is damaged at once also counts there as a failed write.
- (smari) F-1 with a power cut and S-4 need a Linux machine. Which one can be used?
- (smari) The notice is an interface that `storage` declares and `replication` implements. ARCH-001 lists such interfaces. Should its table get the row at its next change (proposed)?
- (smari) When memory runs out in the middle of an entry, or between a manifest and the change for readers, the log of the shard ends. `replication` then fills the replica again. Should DES-005 get a row for both cases at its next change (proposed)?
- Settled on 2027-01-01, after part 4c (Approvals): its choices are accepted. At its next change, DES-005 says what the first sync of a start covers. It also gets the two inputs of `openReplica`, the margin for small disks, and that log files which cannot be deleted stay in place. TST-005 gets a case for closing the storage during another call.
- Settled on 2026-12-31, after part 4b (Approvals): its choices are accepted. The Operations table of DES-005 names, at its next change, the inputs of `clear`, the new replica that `clear` and `finish` give back, and that `split` may give none. The block cache gets no protection against a member that forges a file's id and checksum.
- Settled on 2026-12-31 (Approvals): the choices of part 3; `apply` gives up after 10 s without memory; `writeState` still tries after the log failed. The code follows with part 4c.
- Settled by the approval of DES-005 and TST-005 on 2026-12-31: the choices of parts 1 and 2, the notice when a log fails, `writeState` after `close`, and the closing of an opening that failed. smari merged parts 1 to 4a as merge requests of their own, so 4b and 4c follow in the same way.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1, I1-2: cases given to a part that can run only half of them, and the other half to none | TST-005; PLAN-001 | blocking | Fixed: the table names whole cases and shares of cases, and part 4 takes the rest |
| 1 | intake | requirement-fit | I1-3: the CR for the ARM runs, due at this step, was missing | CR-007 Open questions | blocking | Fixed: CR-014 |
| 1 | intake | requirement-fit | I1-4: the last log entries were to lie on the Java heap | DES-005 Memory; ADR-004 | blocking | Fixed: off the heap |
| 1 | intake | requirement-fit | I1-5: TST-013 and DES-013 not linked | STD-002 | blocking | Fixed |
| 1 | intake | requirement-fit | I1-6 to I1-12: F-1 and S-4 not placed; where the choices are recorded; a failed directory sync; segments and I-5 in no part; the reading of the request; the stale path of `StorageEngine` | TST-005; DES-005; STD-002; AGENTS.md | advisory | Fixed |
| 2 | intake | requirement-fit | I1-3 to I1-12 verified; I1-1 and I1-2 but for I2-2 | | | |
| 2 | intake | requirement-fit | I2-1: `writeState` after a failure was a choice, though DES-005 forbids it and DES-007 needs it | DES-005; DES-007 step 3; TST-005 C-20 | blocking | Fixed: the choice is gone, the code follows DES-005, and smari is asked |
| 2 | intake | requirement-fit | I2-2: C-1 to C-7 and C-20 also compare records and counts, which part 1 does not have | TST-005 Crash points | blocking | Fixed: part 3 takes that share |
| 2 | intake | requirement-fit | I2-3: the choices were not under Open questions | AGENTS.md | blocking | Fixed |
| 2 | intake | requirement-fit | I2-4 to I2-7: `append` changes a table of DES-005; the place of the checksum also for `state`; which case kills the process; STD-003 cites `StorageEngine` | DES-005; TST-005; STD-003 | advisory | Fixed |
| 3 | intake | requirement-fit | Passed, no blocking finding; the reviewer of round 2 checked its own findings. smari allowed further rounds on 2026-12-31 | | | Moved to development |
| 3 | intake | requirement-fit | I3-1 to I3-3: the kill of F-1 in no row; the addition to DES-005 against "no design changes"; the closing paragraph of STD-003 | TST-005; DES-005; STD-003 | advisory | Fixed after the round |
| 1 | development, part 1 | reliability | D1-1: a stop during deletions after a cut was taken for damage, and `startFileAt` could refuse every position | DES-005; TST-005 C-6, C-7 | blocking | Fixed: the lowest first position of all files counts. New: program `cut-and-delete`, cuts and deletions in the random programs, and a case of its own |
| 1 | development, part 1 | reliability | D1-2: the first sync after a start failed when a deletion ran beside it | DES-005 Failure handling | blocking | Fixed: a file that left the list is left out |
| 1 | development, part 1 | reliability | D1-3: after a cut of unsynced entries, the background planned syncs without end | DES-005 Writing to the log | blocking | Fixed, with a test |
| 1 | development, part 1 | reliability | D1-4: a file that could not be opened ended the log | DES-005 Failure handling | blocking | Fixed: a plain `IOException`, and the call can be tried again |
| 1 | development, part 1 | requirement-fit | D1-5 to D1-7: I-1, I-6, U-4 and U-7 ran less than TST-005 asks | TST-005 | blocking | Fixed: `LogFaultTest`; U-4 over every sector of every file; U-7 flips each bit |
| 1 | development, part 1 | security | D1-8: S-1 did not see memory off the Java heap, and left out numbers | TST-005 S-1 | blocking | Fixed: `Disk.memory` is counted in tests; first page, entry sizes and 64 MiB of `state` added |
| 1 | development, part 1 | reliability | D1-9: the simulator did not check that the report fits | TST-005 Comparing | blocking | Fixed: state, last position and term are compared with the sectors on disk |
| 1 | development, part 1 | reliability, architecture-standards | D1-10 to D1-14: draws and replay, deletion after `close`, open files after an error, a missing `log/`, links and the fourth lock | TST-005; AGENTS.md | advisory | Fixed |
| 2 | development, part 1 | all | D1-1 to D1-14 verified | | | |
| 2 | development, part 1 | reliability | D2-1: `close` said nothing when a sync had failed in the background, so a stop looked clean | DES-005 Failure handling; DES-007 step 2; TST-005 C-20 | blocking | Fixed: the first `close` throws `LogFailed`. It also syncs a log that was only opened |
| 2 | development, part 1 | requirement-fit | D2-2, D2-3: the count of new tests; U-12b without an interrupted log | TST-005 U-12b | advisory | Fixed |
| 2 | development, part 1 | architecture-standards | D2-4: small entries in memory took heap that no limit counted | DES-005 Memory | advisory | Fixed: each entry counts 64 bytes more |
| 2 | development, part 1 | reliability | D2-5, D2-6: a directory that could not be opened, or a leftover file that could not be deleted, stopped the log | DES-005 Failure handling | advisory | Fixed: both are tried again. Only a file of a later manifest must be gone first |
| 2 | development, part 1 | reliability | Found by the author: the model of a killed process took all its data as synced, so no case saw a missing first sync | TST-005 Comparing | blocking | Fixed: after each stop, the process also ends alone, the log goes on, and then the power fails |
| 3 | development, part 1 | all | The fixes of round 2 verified | | | |
| 3 | development, part 1 | reliability | D3-1: with the new count for small entries, the test with readers and a writer never read from memory | TST-005 U-12a; AGENTS.md reliability | blocking | Fixed: its tail holds 192 KiB, and the test demands hits |
| 3 | development, part 1 | reliability | D3-2: the replay command of a failure after a kill ran another case | TST-005, The crash simulator | blocking | Fixed: `name:stop:kill`. The case also syncs before it writes, which finds a first sync that leaves files out |
| 3 | development, part 1 | reliability | D3-3, D3-4: a directory sync tried again after the log failed; the first deletion of a run without a sync before it | DES-005 Writing to the log, Keeping the log | advisory | Fixed, each with a test |
| 3 | development, part 1 | requirement-fit, architecture-standards | D3-5, D3-6: `close` of a damaged log after a failed `writeState`; `SyncPolicy.every(null)` | DES-007 step 2; STD-003 | advisory | Fixed |
| 4 | development, part 1 | all | The fixes of round 3 verified | | | |
| 4 | development, part 1 | reliability | D4-1: a read from memory could return a part of a group, when a cut and an append came between its two steps | TST-005 U-12a; AGENTS.md reliability | blocking | Fixed: it starts again after a cut, as a read from files does. A new case forces this order |
| 4 | development, part 1 | reliability | D4-2: a prepared file could be deleted under the name of a leftover, which ended the log | DES-005 Failure handling | advisory | Fixed, with a test |
| 5 | development, part 1 | all | The fixes of round 4 verified | | | |
| 5 | development, part 1 | reliability | D5-1: a cut read the list of files twice. A deletion in between made it take the wrong file, and so a wrong term or an error | DES-005 Cutting the log; TST-005 U-12 | blocking | Fixed: it reads the list once. The other uses of the list were checked for the same mistake. A new case tries it 100,000 times |
| 6 | development, part 1 | all | Passed, no blocking finding; the fix of round 5 verified | | | |
| 6 | development, part 1 | reliability, requirement-fit | D6-1 to D6-3: two threads could lower the position that is no longer needed; a failing case could hang the build; two errors of `startFileAt` were not recorded | DES-005 Keeping the log, Operations; AGENTS.md | advisory | Fixed after the round |
| 1 | development, part 2 | reliability | S1-1: the cache could miss a waiting reader when a place became free after a failed read, because the processor may swap the two steps | AGENTS.md reliability; DES-005 Memory | blocking | Fixed. No test can show the swap; it follows from the Java memory model. A new case finds a wake-up that is missing altogether |
| 1 | development, part 2 | reliability | S1-2: when too many files were open, a new log file or `writeState` could end the log | DES-005 Failure handling | blocking | Fixed: a file that will be written stays open from its opening on, and `writeState` can be tried again |
| 1 | development, part 2 | requirement-fit, reliability | S1-3: no case read rows whose numbers had gone to the temporary file, nor let that file fail | TST-005 U-13a, I-1 | blocking | Fixed: 270,000 rows are written and read back, and the failing disk covers the temporary files |
| 1 | development, part 2 | requirement-fit, reliability | S1-4: the case for a claimed block passed without the check it is for | TST-005 U-27b | blocking | Fixed: it looks at the holds of the place |
| 1 | development, part 2 | all | S1-5 to S1-9: a writer used again after a failure; `NotOpened` counted as a failed read; rows past the end; requirements not named; a wrong criterion cited | DES-005; AGENTS.md | advisory | Fixed |
| 2 | development, part 2 | reliability | S2-1: a log file that was closed for another one, and then deleted, was reported as damage when a read went on | TST-005 U-12a; DES-005 Keeping the log | blocking | Fixed: the read looks at the new list of files. A new case deletes the file at that moment |
| 2 | development, part 2 | reliability | S2-2: `writeState` ended the log when its temporary file could not be made | DES-005 Failure handling | blocking | Fixed: it gives `NotOpened`, and the same call works later |
| 2 | development, part 2 | architecture-standards | S2-3: I-1 never let a deletion fail, and a leftover temporary file failed a complete segment | TST-005 I-1; DES-005 Failure handling | blocking | Fixed: the leftover stays and is logged, and I-1 lets deletions fail |
| 2 | development, part 2 | requirement-fit | S2-4: no test of part 2 cited REQ-002 or REQ-003 | AGENTS.md Code rules | blocking | Fixed |
| 2 | development, part 2 | security | S2-5: no test accepted the largest block file, or refused one byte more for that reason alone | TST-005 S-1 | blocking | Fixed |
| 2 | development, part 2 | reliability | S2-6, S2-7: no test for `NotOpened` with waiting readers; a disk that filled up during a temporary file was not named | DES-005 Failure handling; TST-005 I-6 | advisory | Fixed, with tests |
| 3 | development, part 2 | all | The fixes of round 2 verified | | | |
| 3 | development, part 2 | security, requirement-fit | S3-1: no test let the limits of a key and of an entry decide alone, and none read the largest row | TST-005 S-1 | blocking | Fixed: a new case reads the largest row, and refuses larger claims in a file that is long enough |
| 3 | development, part 2 | reliability | S3-2 to S3-4: the reasons to try `writeState` again were not all named; a second close of a writer threw; a machine without memory gave an `Error` | DES-005 Failure handling; STD-003 | advisory | Fixed, with tests |
| 4 | development, part 2 | all | Passed, no blocking finding; the fixes of round 3 verified | | | |
| 4 | development, part 2 | reliability, requirement-fit | S4-1, S4-2: reading in advance gave an `Error` on a machine without memory; nothing said who counts the marks of rows that are gone | DES-005 Failure handling, Records in memory | advisory | Fixed after the round. Part 3 counts the marks |
| 1 | development, part 3 | reliability, architecture-standards | T1-1: a flush on another thread could ask for the state of `replication` before it had changed | DES-005 Flush step 1 | blocking | Fixed: the entry brings the state |
| 1 | development, part 3 | reliability | T1-2: a failed sync of the log was hidden behind another error of opening | DES-005 Failure handling; ADR-016 | blocking | Fixed: `LogFailed` comes first |
| 1 | development, part 3 | reliability | T1-3: a scan left out a record when it was called again after a failed read | DES-005 Views | blocking | Fixed |
| 1 | development, part 3 | architecture-standards | T1-4: `apply` gave up after 10 s, which DES-005 does not allow | DES-005 Records in memory | blocking | Fixed: it waits and logs. The limit is an open question to smari |
| 1 | development, part 3 | requirement-fit | T1-5: I-8 and U-28 were called whole, and parts of them were in no part | TST-005 I-8, U-28 | blocking | Fixed: part 4 takes the checkpoints and the shares |
| 1 | development, part 3 | reliability | T1-6: I-1 left out the reads of a flush and of `apply` | TST-005 I-1 | blocking | Fixed: 114 operations, and a case for `apply` |
| 1 | development, part 3 | reliability | T1-7: no crash case and no view met entries that came during a flush | TST-005 I-3, U-24 | blocking | Fixed: entries before each step, in the simulator and beside views; U-26 flushes beside the writer |
| 1 | development, part 3 | security | T1-8: the largest valid manifest was not tried | TST-005 S-1 | blocking | Fixed |
| 1 | development, part 3 | requirement-fit | T1-9: not every bit of a manifest on disk was flipped, and no cut was tried | TST-005 U-7 | blocking | Fixed |
| 1 | development, part 3 | reliability, requirement-fit | T1-10 to T1-12: one broken shard stopped the relief of memory; helpers used a batch after `apply` returned; a missing link and a wrong case number | DES-005; STD-002, STD-003 | advisory | Fixed |
| 2 | development, part 3 | reliability | T2-1: a flush that failed was tried again only when the background had started it | DES-005 Failure handling | blocking | Fixed: every failed flush plans the next try. A test moves only the clock |
| 2 | development, part 3 | reliability | T2-2: after a manifest that nobody can know, `apply` could wait for memory without end | DES-005 Failure handling; TST-005 C-18 | blocking | Fixed: `LogFailed` at once |
| 2 | development, part 3 | requirement-fit, reliability | T2-3: the simulator's entries ran out before the later steps of a flush, against T1-7 and the text of this CR | TST-005 I-3 | blocking | Fixed: an entry at every step, however many there are |
| 2 | development, part 3 | requirement-fit, architecture-standards | T2-4: the process kill of F-1 ran under neither of its two policies | TST-005 F-1 | blocking | Fixed: three kills with a sync per write, three with one every 10 ms |
| 2 | development, part 3 | requirement-fit, architecture-standards, reliability | T2-5 to T2-7: events in I-8 and a second time in U-16 were missing; the text of `apply` promised an error that never comes; a deadline that could overflow | TST-005 I-8, U-16; DES-005; STD-003 | advisory | Fixed |
| 2 | development, part 3 | all | T1-1 to T1-6 and T1-8 to T1-12 verified; T1-7 in part, see T2-3 | | | |
| 3 | development, part 3 | reliability, architecture-standards, requirement-fit | T3-1: with no memory left, a failed flush was tried again after 10 ms, not 10 s, so a short disk error reached the caller. After the log had ended, each try still wrote a segment | DES-005 Failure handling; TST-005 I-1 | blocking | Fixed: a failed flush is left alone for 10 s by all but an explicit `flush()`. Nothing is written for a log that has ended |
| 3 | development, part 3 | reliability | T3-2: a shard with nothing to flush could count as flushed, so the relief of memory stopped there | DES-005 Records in memory | advisory | Fixed: the next shard is tried |
| 3 | development, part 3 | security | T3-3: the largest possible number of a segment overflowed a check of the manifest | DES-005 Security; TST-005 S-1 | advisory | Fixed |
| 3 | development, part 3 | reliability | T3-4: the simulator puts no entry before the flush's own sync of the log, and the text said "every step" | TST-005 I-3 | advisory | The text names the steps now |
| 3 | development, part 3 | all | T2-1 to T2-7 verified | | | |
| 4 | development, part 3 | all | Passed, no blocking finding. T3-1 to T3-4 verified; the test of T3-2 in part, see T4-1 | | | |
| 4 | development, part 3 | reliability, requirement-fit | T4-1: the test of T3-2 found its defect only by chance, because two equal stores had no fixed order | DES-005 Records in memory | advisory | Fixed after the round: of equal ones, the oldest store is flushed first |
| 4 | development, part 3 | reliability | T4-2: a flush that ended in an `Error`, such as no memory, planned no further try | DES-005 Failure handling | advisory | Fixed after the round, with a test |
| 4 | development, part 3 | reliability, requirement-fit | T4-3, T4-4: a log that had ended was reported every 10 s; the text on waiting left out `flush()` | DES-005 Failure handling, Operations | advisory | Fixed after the round, with a test for the first |
| 1 | pre-development, change of the design | reliability, requirement-fit | D1-1: an error of `close` was said to be repeatable, and the table left `IOException` out. A second call does nothing, so a caller could take the log for synced | DES-007 step 2 | blocking | Fixed: `close` is described on its own; TST-005 C-20a |
| 1 | pre-development, change of the design | requirement-fit, reliability | D1-2: a log file that a cut left empty was said to be deleted at once. It waits until it is the oldest and the flushed position reaches the cut | `ShardLog.nextToDelete` | blocking | Fixed |
| 1 | pre-development, change of the design | reliability | D1-3: a `writeState` that cannot make its temporary file does not end the log, and the text said it did | `VersionedFile.createNew` | blocking | Fixed: three outcomes, each named |
| 1 | pre-development, change of the design | requirement-fit, reliability | D1-4: five choices of parts 1 and 2 were said to be in DES-005 and were not | AGENTS.md | blocking | Fixed: all five are there; a failed directory sync after a deletion also in Failure handling |
| 1 | pre-development, change of the design | architecture-standards | D1-5: a change of a design under PIPE-002 | AGENTS.md Entry stage | advisory | Fixed: escalated to PIPE-001 |
| 1 | pre-development, change of the design | requirement-fit, reliability | D1-6 to D1-9: who deletes leftover log files; what a successful `writeState` says about the log; which wait has the limit of 10 s; the state must be the same each time it is asked for | DES-007 step 3; `AppliedEntry` | advisory | Fixed |
| 1 | pre-development, change of the design | reliability | D1-10: cases for a batch given up in the middle, and for more ways in which `writeState` and the log fail | TST-005 | advisory | Fixed: U-28, C-18, C-20 |
| 1 | pre-development, change of the design | architecture-standards | D1-11: paragraphs of more than three sentences | STD-001 | advisory | Fixed |
| 2 | pre-development, change of the design | reliability | D2-1: the design said that a restart marks the replica after a failed sync that nobody saw. ADR-016 counts such a log as whole when only the process restarted, so the failure could be forgotten | ADR-016 statement 4; DES-007 steps 1 and 3 | blocking | Fixed: the log tells `replication` at once; TST-005 C-20b |
| 2 | pre-development, change of the design | reliability, requirement-fit | D2-2 to D2-8: which failures come from the background; two rules for a file that cannot be deleted; what `start` deletes; errors of `read`; what still works on a failed and on a damaged log; how the 10 s count | DES-005 Failure handling; `ShardLog`; `ShardStore` | advisory | Fixed |
| 2 | pre-development, change of the design | reliability, requirement-fit | D2-9 to D2-13: missing expectations in U-28, C-20 and I-6; C-20a in no line of the coverage table; a cache without any block; the state that `openReplica` returns | TST-005; `Replica` | advisory | Fixed |
| 2 | pre-development, change of the design | architecture-standards | D2-14, D2-15: text of the assessment that the escalation made wrong; long paragraphs | STD-001 | advisory | Fixed |
| 2 | pre-development, change of the design | all | D1-1 to D1-6, D1-8 to D1-10 verified; D1-7 and D1-11 not, see D2-1 and D2-15 | | | |
| 3 | pre-development, change of the design | reliability, requirement-fit | D3-1: after a failed `close`, `replication` could not write its mark, because `writeState` was refused; the order of a clean stop was unclear | DES-007 steps 2 and 3; DES-001; ADR-016 | blocking | Fixed: `writeState` works after `close`; the order is named; TST-005 C-20b |
| 3 | pre-development, change of the design | reliability, requirement-fit | D3-2: the second replica of a split had no notice | ADR-016 statement 3; DES-007 | blocking | Fixed: `Storage.open` gets one notice for all replicas |
| 3 | pre-development, change of the design | reliability, requirement-fit, architecture-standards | D3-3 to D3-11: the notice is under Open questions; an opening that fails; more failures in the background; calls after a failure; what `apply` takes; a flush that `apply` runs itself; stale text in this CR; two long paragraphs | DES-005; TST-005; STD-001 | advisory | Fixed |
| 4 | pre-development, change of the design | all | Passed, no blocking finding. D1-1 to D3-11 verified, but for long paragraphs and one stale sentence, see D4-6 and D4-7 | | | |
| 4 | pre-development, change of the design | reliability, requirement-fit | D4-1 to D4-4: `readState` after `close`; a second `close`; a case for the slow flush of another thread; which mark a failed `close` needs | DES-007 steps 1 to 3; TST-005 | advisory | Fixed after the round |
| 4 | pre-development, change of the design | architecture-standards | D4-5 to D4-7: the notice is not in the table of ARCH-001; long paragraphs; a stale sentence in this CR | ARCH-001; STD-001 | advisory | The first is an open question for smari. The others were fixed after the round |
| 1 | development, part 4a | reliability, requirement-fit | P1-1: a job held the memtables that were there when it began, so their memory came back only at its end. With little memory, writes would have waited for the whole job | DES-005 Records in memory, Flush; TST-005 U-25 | blocking | Fixed: a job holds segments only, with a test |
| 1 | development, part 4a | reliability | P1-2: when memory ran out just after the manifest of a compaction, the next try listed every row twice, and a deleted record could come back | REQ-009 AC2; DES-005 Manifest | blocking | Fixed: each manifest names the segments that readers see; a fault test with four ways to go on |
| 1 | development, part 4a | requirement-fit | P1-3: the flush of 64 MiB in 2 s of P-3 was not measured | TST-005 P-3 | blocking | Fixed: measured |
| 1 | development, part 4a | reliability, requirement-fit, architecture-standards | P1-4 to P1-8: two steps whose time grows with the number of marks, while no entry is applied; who reports damage; a retry before 10 s; P-3 did not check that a compaction ran; the range rose before the job and not during it | DES-005; TST-005 | advisory | Fixed; for damage, the choices name part 4c |
| 2 | development, part 4a | reliability, architecture-standards | P2-1, caused by the fix of P1-2: memory ran out just after the manifest of a flush, and a compaction then wrote one without the new segment. A power loss would have lost the flushed records | REQ-009 AC2; DES-005 Manifest | blocking | Fixed: after such a failure no manifest is written any more, and the log ends. Two fault tests, each with the end of the process and a power loss |
| 2 | development, part 4a | reliability | P2-2, from part 3: after the same failure, a second try of the flush would have shown deleted rows again. P2-3: each failed compaction left a whole segment until the next start | REQ-009 AC2; DES-005 Failure handling | advisory | Fixed with P2-1: there is no second try |
| 2 | development, part 4a | requirement-fit | P2-4 to P2-6: no test for the wait of 10 s, for a range that rises after the marks were collected, and for views in other threads during compactions | TST-005 U-16, U-21, U-24 | advisory | Fixed: tests added |
| 3 | development, part 4a | reliability | P3-1: after a compaction had ended the log, a writer without memory waited for ever, because nothing told it that no flush would come | DES-005 Writing to the log, Failure handling | blocking | Fixed: every try of a flush notes that the log ended, with a test |
| 3 | development, part 4a | reliability | P3-2: when memory ran out before the manifest, each try left a whole new segment on disk until the next start | DES-005 Failure handling; REQ-002 AC11 | blocking | Fixed: an error of any kind before the rename deletes the new files, with a test |
| 3 | development, part 4a | reliability | P3-3 to P3-5: an unexpected kind of exception at the rename; an entry that failed in the middle could be applied again; a segment stayed open after an error while it was opened | DES-005 Failure handling; REQ-009 AC2 | advisory | Fixed, with tests for the first two |
| 4 | development, part 4a | architecture-standards | P4-1: a comment named the wrong lock for a field. P4-2: DES-005 does not list the two new cases in which a lack of memory ends the log | ADR-004; DES-005 Failure handling | advisory | P4-1 fixed after the round. P4-2 is an open question for smari |
| 4 | development, part 4a | reliability | P4-3: a store whose log ended keeps its memtables until it is closed, and other shards may wait for that memory | DES-005 Memory | advisory | Part 4c: `Storage` closes such a store or gives its memtables back |

| 1 | development, part 4b | reliability | Q1-1: when memory ran out just after the manifest of a snapshot, the files that it names were deleted. The next start would have found a damaged replica | DES-005 Snapshots step 5, Failure handling; REQ-009 AC2 | blocking | Fixed: nothing after that manifest can fail for the caller. A fault test for snapshots and `clear` |
| 1 | development, part 4b | architecture-standards | Q1-2: each operation of a split, a snapshot and `clear` failed once in the tests, but never three times in a row | TST-005 I-1 | blocking | Fixed: once and three times |
| 1 | development, part 4b | security | Q1-3: the position and term in the manifest of another node had no upper limit | DES-005 Snapshots, Security | advisory | Fixed: at most 2^62 (proposed), and a term exactly when there is an entry |
| 1 | development, part 4b | reliability | Q1-4: a split relied on its caller to sync the entry. Otherwise a power loss could have left a log that ends before the flushed position | DES-005 Flush step 3; REQ-009 AC2 | advisory | Fixed: `split` syncs the log first, with a test |
| 1 | development, part 4b | requirement-fit | Q1-5: no test read views in other threads during a split | TST-005 U-24 | advisory | Fixed: four readers of both halves |
| 2 | development, part 4b | security | Q2-1: the block cache refuses another file with a known id only by its checksum, which a hostile member can forge | DES-005 Security | advisory | Recorded as a limit and as an open question: ARCH-001 accepts that such a member has access to all data |
| 2 | development, part 4b | reliability | Q2-2: files of a snapshot do not stay when its store is closed and the replica cleared or opened again. Q2-3: nothing said that no entry may be applied while a snapshot takes effect | DES-005 Snapshots; AGENTS.md, Concurrency | advisory | Both rules are in the code comments and the choices |
| 2 | development, part 4b | architecture-standards, requirement-fit | Q2-4: `finish` and `split` differ from the Operations table, and not only `clear`. Q2-5, Q2-7: two texts of this CR were not exact | DES-005 Operations; TST-005 P-4 | advisory | Q2-4 is part of the open question; the texts are corrected |
| 2 | development, part 4b | requirement-fit | Q2-6: I-1 did not cover sending a snapshot | TST-005 I-1 | advisory | Fixed: a test fails each operation once and three times |
| 2 | development, part 4b | architecture-standards | Q2-8: `SecondReplica` kept arrays without copying them. Q2-9: two tests cited no case | STD-003 rules 1 and 9 | advisory | Fixed |
| 1 | development, part 4c | reliability | R1-1: after a kill during a split, the directory of all shards was not synced at the next start. A power loss could have lost the second half with its confirmed entries | REQ-009 AC1; DES-005 Testing | blocking | Fixed: `Storage.open` syncs the names of all replicas; a test stops a split at each step |
| 1 | development, part 4c | reliability, requirement-fit | R1-2: only the manifest and `state` were checked for an unknown version before the start deletes anything | DES-005 Opening a shard; TST-005 U-35 | blocking | Fixed: log files and block files too, each with a test |
| 1 | development, part 4c | architecture-standards | R1-3: no test for two cases of U-28, a full memtable and a flush of its own that take longer than 10 s, and one test compared counts of zero | TST-005 U-28 | blocking | Fixed: tests added |
| 1 | development, part 4c | architecture-standards, requirement-fit | R1-4: three new classes were linked from no requirement | AGENTS.md Code rules | blocking | Fixed: linked from REQ-009 |
| 1 | development, part 4c | reliability | R1-5: the trash was emptied, and log files deleted, before the syncs that make this safe | DES-005 Failure handling; TST-005 C-19 | advisory | Fixed, with tests |
| 1 | development, part 4c | reliability | R1-6: a slow listener could have stopped the look at the free space. R1-7: a move to `trash/` could have met a name from an earlier run. R1-8: two new replicas of one new shard at once could fail | DES-005 Disk space, Operations | advisory | Fixed |
| 1 | development, part 4c | reliability | R1-9: a `writeState` that runs while the storage closes could write after the lock is given back. R1-10: what a notice means when the log was replaced meanwhile. R1-11: room of a compaction could be lost when memory runs out | DES-005 Operations, Disk space | advisory | Fixed; R1-10 is a rule in `ReplicaListener` |
| 2 | development, part 4c | all | R1-1 to R1-11 verified, but for one race in the trash (R2-2) and the same calls as R1-9 in other places (R2-4) | | | |
| 2 | development, part 4c | architecture-standards, reliability | R2-1: no test let an operation of a start fail, or ran a start on a full disk | TST-005 I-1, I-6 | blocking | Fixed: each operation of a start fails once and three times; starts on full disks |
| 2 | development, part 4c | reliability | R2-2: a replica that moved to the trash while it was being emptied could lose files before its move was synced | TST-005 C-19 | advisory | Fixed, with a test |
| 2 | development, part 4c | reliability | R2-3: a full or broken disk was reported as one without hard links. R2-4: `clear`, `finish` and `split` could run after the storage was closed. R2-5: a directory above that may not be read stopped every start | UX-002; DES-005 Operations, Files | advisory | Fixed, with tests |
| 2 | development, part 4c | requirement-fit | R2-6: the log lines for the disk space were not those of UX-002. R2-10: a node did not check the settings of `storage` when it starts | UX-002 Log messages; REQ-014 AC7 | advisory | Fixed, with tests |
| 2 | development, part 4c | architecture-standards | R2-7: no test of `apply` on a machine without memory. R2-8: the margin on small disks differs from DES-005. R2-9: log files do not move to `trash/` | TST-005 U-28; DES-005 | advisory | R2-7: test added. R2-8 and R2-9: choices, asked under Open questions |
| 2 | development, part 4c | requirement-fit, architecture-standards | R2-11: this text named more cases than ran, and no requirements for part 4c. R2-12: tests without a case, and no check for null. R2-13: the notice can come for two replicas at the same time | AGENTS.md; STD-003 rules 3 and 9 | advisory | Fixed |
| 3 | development, part 4c | all | R2-1 to R2-13 verified in the code; the tests of R2-1, R2-2 and R2-4 were too weak (below) | | | |
| 3 | development, part 4c | reliability, architecture-standards | R3-1: the test of R2-2 tried only a power loss that undoes everything, so it passed with the fault put back. The mutation check found the same | TST-005 C-19 | blocking | Fixed: 256 disks after a power loss. It fails now with the fault put back |
| 3 | development, part 4c | reliability | R3-2: the test on a full disk would have accepted a start that fails. R3-3: a second start took the data directory of a failed first one for an old one. R3-4: no test closed the storage while `clear` ran, or called `finish` after it | TST-005 I-6, U-36; DES-005 Files | advisory | Fixed, with tests |
| 3 | development, part 4c | requirement-fit | R3-5: this text said that the version check reads a small piece of every file, but it reads `state` and the manifest whole | DES-005 Performance | advisory | Fixed |
| 4 | development, part 4c | all | Passed. R3-1 to R3-5 verified. smari allowed rounds 3 and later on 2026-12-31 | | | |
| 4 | development, part 4c | reliability | R4-1: no test closed the storage while a snapshot took effect or a split ran. The new test found a fault: closing left the files of a replica open that was opened and not started | DES-005 Operations; TST-005 U-36 | advisory | Fixed: `StoreShared` also knows the stores that were not started |
| 4 | development, part 4c | reliability, requirement-fit | R4-2: a failure to take back a new data directory hid the first one. R4-3: the version check runs for 16 replicas at a time, not for 16 files | DES-005 Files; STD-001 | advisory | Fixed |
| 5 | development, part 4c, the last change | reliability | Passed. R5-1: closing the storage does not wait for a `start` that runs, which could then still delete leftover files. `replication` closes its replicas first, so this needs a fault there | DES-005 Operations; TST-005 U-36 | advisory | Part 4d, first step |
| 5 | development, part 4c, the last change | reliability | R5-2, R5-3: when memory runs out just after a store was made, or while one is closed, its segments are released twice or it still counts as open | ADR-004; AGENTS.md reliability lens | advisory | Part 4d, first step |
| 5 | development, part 4c, the last change | requirement-fit | R5-4: U-36 does not name the case of closing the storage during another call, which the tests run | AGENTS.md Code rules | advisory | Asked under Open questions |
| 1 | development, part 4d | reliability, requirement-fit | S1-1: damage that a cut or a split met was not logged and not told | REQ-009 AC3 | blocking | Fixed, with a test for each |
| 1 | development, part 4d | reliability | S1-2: the test for closing during the check could not fail, because the other thread waited for the lock of the model disk. The mutation check found the same | AGENTS.md reliability lens | blocking | Fixed: `Gate` stops the read before that lock. The tests for the start and the rate had similar gaps, and are fixed too |
| 1 | development, part 4d | requirement-fit, architecture-standards | S1-3: P-2 ran with about 30 segments and printed 12 | TST-005 P-2 | blocking | Fixed: 12 segments, counted, and measured again |
| 1 | development, part 4d | reliability | S1-4: a closing group was not checked. S1-5: after a `clear` with an unknown end, intact files counted as damaged. S1-6: syncs waited for the check of `state` | DES-005; AGENTS.md reliability lens | advisory | Fixed, with tests |
| 1 | development, part 4d | reliability | S1-7: two more places where missing memory left segments held or a replica waiting. S1-8: `finish` of a checkpoint and the closing of its store are not one step | ADR-004; DES-005 Work for the index | advisory | S1-7 fixed. S1-8: the contract says that the caller does not do both at once |
| 1 | development, part 4d | architecture-standards, requirement-fit | S1-9: the 12 MiB of `GroupMemory` were not on the list for DES-005. S1-10: `CheckpointFile` traced to no requirement | ADR-004; AGENTS.md Code rules | advisory | Fixed |
| 2 | development, part 4d | reliability | S2-1: a write of `state` that waited for its check still held up syncs (S1-6). S2-2: after a restart, the closing group of the run before was not checked (S1-4) | AGENTS.md reliability lens; DES-005, Checking in the background | advisory | Fixed, with tests |
| 2 | development, part 4d | reliability | S2-3: a new segment that was damaged when it was first opened stopped compaction for good, and nobody was told | REQ-009 AC3 | advisory | Fixed: it counts as a write that failed, and is tried again. With a test |
| 2 | development, part 4d | architecture-standards, requirement-fit | S2-4: DES-005 did not list the new tests. S2-5: a test cited no case | STD-002; STD-003 rule 9 | advisory | Fixed |
| 3 | development, part 4d, the fixes of round 2 | reliability, architecture-standards | S3-1: S2-3 was tested for a flush only, not for a compaction. S3-2: the lock order in the text of `ShardLog` left out `stateFile`. S3-3: DES-005 does not say that a new segment that is damaged at once counts as a failed write | AGENTS.md reliability lens; STD-003; DES-005 Failure handling | advisory | S3-1 and S3-2 fixed. S3-3 is with the questions for DES-005 |

Rounds 2 and 3 of part 4a also ended with blocking findings, and the same instruction of smari covers rounds 3 and 4.

Rounds 2 and 3 of the change of the design ended with blocking findings, which would hand the stage to smari. smari's standing instruction of 2026-12-31 covers it: "If something fails fix it and run a review round on the proposed fix."

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| development, part 3 | Its choices inside the design, and two changes of DES-005: `apply` gives up after 10 s without memory, and `writeState` still tries after the log failed | smari | 2026-12-31 | in conversation: "I accept all four recs, merged 20", answering a list that named them. The new texts of DES-005 and TST-005 are not approved by this |
| pre-development, change of the design | DES-005 and TST-005, with the three new additions and the written-down choices of parts 1 and 2 | smari | 2026-12-31 | in conversation: "I approve DES-005 and TST-005, continue", answering the question that named them. smari also merged pull requests #22 and #23 |
| development, part 4b | Its choices inside the design; an update of the Operations table at the next change of DES-005; no protection of the block cache against a forging member | smari | 2026-12-31 | in conversation: "I accept all three recs, merged 24, continue", answering the three questions of the report |
| development, part 4c | Its choices inside the design; the additions to DES-005 and the new case of TST-005 at their next change, as listed under Open questions | smari | 2027-01-01 | in conversation: "I accept recs, merged 25 continue", answering the three questions of the report |

## Hand-off

## Outcome

**Part 1, the log,** on branch `cr-013-storage`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `Disk`, `SystemDisk` | Every operation on files, and the real disk |
| `ShardLog` | Append, sync, both policies, new files, cuts, closing groups, deletion, reading, `state` |
| `LogScan`, `LogReport`, `LogFileReader`, `LogFormat`, `LogFile`, `Checksum` | The bytes of a log, and whether it is whole, interrupted or damaged |
| `VersionedFile` | The form that `state` and `manifest` share |
| `LogTail`, `LogMemory` | The last entries in memory, off the Java heap |
| `Background`, `BackgroundThreads`, `CheckedRead`, `LogShared`, `LogSettings`, `SyncPolicy`, `ReplicaId`, `LogEntry`, `Mistake`, six exceptions | What these need |

`ModelDisk`, `LogCrashRun`, `LogFixture` and `ManualBackground` in the tests are the crash simulator and its clock.

**Links.** Code and test paths went into DES-005, TST-005, REQ-001, REQ-009 and REQ-015. They stay approved (AGENTS.md).

**Checks, 2026-12-31,** on the i5-13600K under Windows 11, after the fixes of review round 6:

- `gradlew.bat build --rerun-tasks`: 264 tests passed, none skipped; 94 of them are new.
- Crash simulator: 16 programs, 1,148 stops, 89,297 disks. Each stop tries every disk that a power loss could leave, or 1,000 drawn ones when more than 8 things are open. No confirmed entry was lost. It found each of the four built-in mistakes.
- U-4: 73,810 combinations of up to three missing sectors, in every file, gave the report of the table. A changed bit was damage each time.
- U-7: all 294,912 bits of three small files were flipped, and each was reported.
- I-1: each of 142 disk operations of one program failed once, and then three times in a row. I-6: the disk filled up at each of 87 steps. No case lost a confirmed entry or left a file open.
- U-12a: about 1.2 million entries were written with 2,042 cuts, while four threads read 16.0 million. About 631,000 reads found their entries in memory, and 2 million went to files.
- U-3: a real process was killed five times under a sync interval of 1 s. No confirmed entry was lost.
- I-5: `log_model.py` tried 186,028 cases without a failure.
- Each of the four defects of round 1 was put back in turn, with three more mistakes. A test found every one. The same was done with fifteen defects around the findings of rounds 2 to 4, and each was found.
- The defect of round 5 depends on a few nanoseconds. Nothing can force it, so its case found it in 2 of 5 runs when it was put back.

To run a failed crash case again, use the command that the failure prints. It sets `ARTEMIS_CRASH` and runs `LogCrashTest.replay`.

**In DES-005 since its change of 2026-12-31:** the choices under Implementation plan, and what happens to a file that a cut left without entries. A full disk also ends the log when the write of `writeState` meets it.

**Part 2, segments and memory,** on branch `cr-013-storage-segments`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `BlockFormat`, `BlockFileWriter`, `BlockFile`, `BlockFileType`, `FileId` | The form that every segment file shares |
| `OpenFiles` | A `Disk` that keeps at most 4,000 files open |
| `BlockCache`, `BlockReader`, `Overloaded` | Blocks in memory for the whole node, and one reader of a file |
| `SegmentWriter`, `SegmentLayout`, `Segment`, `SegmentReader`, `SpooledNumbers` | The three files of a segment, and finding and reading a row |
| `Memtable`, `MemtableMemory` | Records in memory, off the Java heap |
| `Counted`, `Keys` | Hold counts, and comparing keys where they lie |

**Links of part 2.** Code and test paths went into DES-005, TST-005, REQ-002, REQ-003, REQ-009 and REQ-015. They stay approved (AGENTS.md).

**Checks of part 2, 2026-12-31,** on the same machine:

- `gradlew.bat build --rerun-tasks`: 315 tests passed, none skipped; 51 of them are new in part 2.
- U-7: all 102,368 bits of three small segment files were flipped, and the files were cut at each byte. Each case was reported with its file.
- U-13a: of 20,000 look-ups of hashes among 300,000 rows, 19,566 read one block and 434 read two. For very uneven times, the most was 8.
- U-27b: 32 threads held blocks 426,000 times in a cache of 4 blocks, while blocks were given away. Every block had the bytes of its file and number. This ran on x86; ARM is CR-014.
- U-29: with 4,001 files, the one not used for the longest time was closed and opened again.
- 270,000 rows were written and each one read back. That is more than the 131,072 whose numbers stay in memory.
- I-1 and I-6: each of 36 disk operations of a segment failed once and three times, and the disk filled up. The same work succeeded after that. No file was left, except a temporary one whose deletion failed.
- Memtable: four threads read 212,000 times while 60,000 records were written, and saw no part of a record.
- 44 defects were put back one at a time, and a test found each. One more was not found: the swapped steps of S1-1.

**Part 3, the store,** on branch `cr-013-storage-store`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `Manifest` | Which files belong to a replica, and what the shard was at the flushed position |
| `ShardStore`, `StoreParts`, `StoreShared`, `StoreSettings` | Check, apply, counts, range, flush, and the memory that the stores of a node share |
| `ShardView` | The shard at one position: one key, rows, or everything in order |
| `Replica`, `ReplicaReport` | Creating and opening a replica, and what was found |
| `AppliedEntry`, `ShardIndex` | What `replication` gives, and what `index` is told |

`StoreFixture` and `StoreCrashRun` in the tests drive a store beside a plain map, also through crashes.

**Links of part 3.** Code and test paths went into DES-005, DES-013, TST-005, TST-013, REQ-001 to REQ-004, REQ-009, REQ-013, REQ-020 and REQ-022. They stay approved (AGENTS.md).

**Checks of part 3, 2026-12-31,** on the same machine, with six cores:

- `gradlew.bat build --rerun-tasks`: 368 tests passed, none skipped; 53 of them are new in part 3.
- Crash simulator with stores: 4 programs, 589 stops, 29,922 disks. One program applies an entry before every step of two flushes on the files of segments and the manifest. The sync of the log inside a flush and reads are not among these steps. After each stop, records and counts equalled those of a plain map, and the store went on. It found M-1 to M-4 and M-9.
- U-26: 16 threads read 302 million records and 12,804 whole views while 10 million entries were applied and 246 flushes ran. None saw a part of a record. This ran on x86; ARM is CR-014.
- F-1 without the power cut: a real process was killed six times during flushes, three times with a sync per write and three with one every 10 ms. No confirmed record was lost.
- I-1: each of 114 disk operations of three flushes, reads included, failed once, and then three times in a row. Six left a manifest that nobody can know, and ended the log. The others were tried again and succeeded.
- I-6: the disk filled up at 87 places of a flush. Each flush succeeded once there was space.
- U-7: every bit of a small manifest on disk was flipped, and it was cut at each byte. Each case was reported as damage of the manifest.
- S-1: the largest valid numbers of rows, segments and bytes of state were accepted, and one more was refused. 300,000 random or changed manifests gave a manifest or `Damaged`, and took less than 1 MiB of memory each.
- 36 defects were put back one at a time. Tests found 29 at first. Four cases were made stronger and two were added, and they found the other seven. After review round 1, 11 more were put back, after round 2 another two, after round 3 another five, and after round 4 another four. All were found, one of them only after its test was made stronger.

**Defects that these tests found in part 3 itself,** before the first review, all fixed:

- The 1,001st segment gave a manifest that the next start would have refused. The flush now fails before it writes one.
- The helpers of a batch had no limit, so a slow disk could have filled the memory with waiting batches.
- `apply` told nobody when it waited for memory for memtables that never came free.

**Part 4a, compaction,** on branch `cr-013-storage-node`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `CompactionRules` | Which segments are written again, and why |
| `CompactionQueue` | How many jobs run on a node, and how fast they write |
| `Compactor` | One job: counting waste, and copying rows |
| `Blocks`, `DirectBlocks` | Reading blocks past the cache |
| `RowMarks` | Marks that a new segment took over and that no manifest has yet |

**Checks of part 4a, 2026-12-31,** on the same machine:

- `gradlew.bat build --rerun-tasks`: 398 tests passed, none failed or skipped; 283 of them are in `storage`, 30 more than after part 3. This was after the fixes of review round 3, like F-4 and P-3 below.
- Crash simulator: a program with two compactions and an entry before each of their steps, and one with a flush that ends inside a compaction. It found M-6 and M-10.
- I-4, before the first review: `storage_model.py` ended with exit code 0. Its four cases have no failure, and it found one in each of the nine broken ones.
- F-4 on a shard of 1 GiB: 55% less disk space when the deleted half was spread evenly, 50% when it came from some segments. This took 5 to 6 s. The check every 10 minutes can add 600 s.
- P-3: at 5,000 puts per second, with flushes and a compaction, the slowest of 100,000 `apply` calls took 0.8 ms. The highest of the runs on that day was 1.6 ms. The budget for a pause is 5 ms. A full memtable of 64 MiB was flushed in 49 ms at the median and 61 ms at most. The budget is 2 s.
- Defects were put back one at a time: 12 before the first review, 7 after round 1, 7 after round 2, two of them for the second time, and 5 after round 3. Tests found 8, 6, 7 and 5 of them at first. The others were found after tests were added or made stronger.

**Defects that these tests found,** before the first review, both fixed:

- The manifest named segments in an order that the next start would have refused.
- The block cache took its memory on the thread of a reader. Each step of 64 MiB held that reader, and others with it, for about 10 ms. This was in part 2.

**Part 4b, split, snapshots and `clear`,** on branch `cr-013-storage-copies`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `SplitPoint` | Finds the hash that halves the bytes of a shard |
| `SecondReplica`, `SecondDirectory` | What the second half of a split gets, and its directory with hard links |
| `Snapshot`, `SnapshotFile` | The files of a shard, for a replica on another node |
| `SnapshotTarget`, `SegmentCheck` | Files that arrive, and the check of every byte and row |
| `ReplicaPlace` | Where a replica is, and what it shares with others |
| `Replica.clear`, `Replica.replace`, `ShardLog.replaceBy` | A new store and log in the place of the old ones |

**Checks of part 4b, 2026-12-31,** on the same machine:

- `gradlew.bat build --rerun-tasks`: 446 tests passed, none failed or skipped; 321 of them are in `storage`, 38 more than after part 4a. This was after the fixes of review round 2.
- Crash simulator: a split was stopped at 159 steps, which gave 6,920 disks. Three programs with snapshots and `clear` were stopped at 459 steps, which gave 19,714 disks. None lost or brought back a record. It found M-7.
- I-1: each of 107 operations of a split, 152 of receiving a snapshot, 66 of sending one and 23 of `clear` failed once, and then three times in a row. Each time the old state went on, or the log ended and the next start found the old or the new state.
- S-2: 236 changed bytes in the files of a snapshot were all found. So were 18 rows and counts that broke a rule although every checksum was right.
- U-24: 8.2 million records were read by four threads while six shards were split.
- P-4: a shard of 8 GiB with 2.6 million records was split 100 times, each time with a new block cache that had only what 550 writes before it had read. Entries waited 176 ms at the median, 204 ms at p99 and 206 ms at most. The budget is 500 ms at p99. The files were in the memory of the operating system.
- Defects were put back one at a time, 41 in all. Tests found 34 of them at first, and 40 after tests were added or made stronger. The last one takes away a check that others repeat: a wrong start in `keys` also breaks the order, a record or the sum.

**Defects found before the first review,** all fixed, each with a test:

- A new store deleted segments that a compaction had replaced while a view still read them.
- The end of an old transfer deleted the files of a new one, when the replica had been opened again in between.
- A failed sync of one arriving file could be forgotten when the caller went on with the next.
- The crash simulator took two directories for one when they had the same name one after the other. Each directory now has an identity of its own.

**Part 4c, the storage of a node,** on branch `cr-013-storage-whole`.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `Storage` | The data directory of a node: its lock, its start, and the replicas that come and go |
| `FormatCheck` | Looks at the version of every file before a start changes anything |
| `OpenLogs`, `ReplicaListener` | The newest log of each replica, and the notice when one fails |
| `Trash` | What could not be deleted yet, and replicas that were deleted |
| `DiskSpace`, `DiskState`, `Space` | The free space, and what it allows |
| `MemoryShares` | How the memory is divided between blocks, memtables and logs |
| `DataDirectoryInUse`, `HardLinksMissing` | Why a start was refused |

**Checks of part 4c, 2026-12-31,** on the same machine:

- `gradlew.bat build --rerun-tasks`: 504 tests ran and none failed. One was skipped, S-4, because it needs Linux or macOS. 378 of them are in `storage`, 57 more than after part 4b. This was on the final code.
- Making and deleting a replica was stopped at each of 44 steps, which gave 2,394 disks. The replica was there complete or gone.
- A kill and then a power loss: making and deleting a replica was stopped at 168 steps, which gave 5,463 disks. No confirmed write was lost.
- I-1: each of 50 operations of a start, and each of 57 of making, opening and deleting a replica, failed once and then three times in a row. Each time the next start had every confirmed write.
- I-6: 33 sizes of free space were too small for a new replica, and none left a part of one. 18 starts with at most 4 KiB free all worked.
- UC-1: a process with three replicas was killed four times while it wrote. No confirmed write was lost.
- Defects were put back one at a time, 88 in all. Tests found 85 of them, some only after tests were added or made stronger.

The three defects that no test finds:

- The sync of the directory above is left out after a replica was deleted. The simulator takes a rename for one step, so it cannot show this.
- A failed opening forgets its files. That log holds no file at that time.
- The notice comes for a log that was replaced a moment before. The time between the two steps is too short for a test.

**Defects found in this part,** all fixed, each with a test:

- **A confirmed write could be lost,** also in the code that part 3 merged. A process was killed between a rename and its sync, the next run confirmed writes, and then the power failed. The new name was gone, and with it the writes. A start now syncs these names first.
- Shard 0, the one of the cluster records, was not found again after a restart.
- A new replica that failed and could not be taken back stayed usable.
- Closing the storage did not wait for a replica that was being opened. It also left the files of one open that was not started.

**Part 4d, the check in the background,** on branch `cr-013-storage-check`. It is the last part of step 4.

| Path in `storage/src/main/java/io/artemis/storage/` | What it is |
|---|---|
| `BackgroundCheck` | Reads every file of every replica again within 7 days, at no more than 20 MiB a second |
| `StorageMetrics` | The numbers that an operator sees |
| `CheckpointFile` | The saved index of a shard, for step 5: written whole or not at all |
| `GroupMemory` | Memory for building large log groups, used again and again |
| `ReplicaListener.damageFound` | Tells `replication` about damage, so that it can repair the replica |

`StorageEngine` and `CloseableIterator` are gone. Nothing used them any more.

**Checks of part 4d, 2027-01-01,** on the same machine:

- `gradlew.bat build --rerun-tasks`: 538 tests ran and none failed. One was skipped, S-4, because it needs Linux or macOS. 412 of them are in `storage`, 34 more than after part 4c. One more test came after that, for the turns of the replicas. It passed with the rest of its class, and no product code changed.
- U-30: one bit was changed at 108 places in 14 files, 44 of them in log files. The check found each one within one round.
- F-2: 960 reads met damage and said so, 1,200 gave the right record, and none gave a damaged one.
- I-8: writing a checkpoint was stopped at each step, which gave 1,579 disks. The old or the new checkpoint was there, always whole.
- Defects were put back one at a time, 68 in all. Tests found 67 of them, some only after tests were added or made stronger.

The defect that no test finds: a closed replica stays in the turn of the check. It has no files then, so the check passes over it at once.

**Speed,** on the six fast cores of this PC. The reference machine does not exist yet. These runs were on the final code.

| Case | Result | Budget |
|---|---|---|
| P-1: write and sync a group of 1 MiB | 1.27 ms at p50, 2.40 ms at p95 | 3 ms |
| P-2: apply a new key, 12 segments at the start | 5.1 µs at p50, 10.4 µs at p95 | 20 µs |
| P-2: apply a replacement, `keys` from the disk | 10.4 µs on average | 150 µs |
| P-5: get from the cache | 3.0 µs at p50, 4.5 µs at p95 | 50 µs |
| P-5: get past the cache | 25.5 µs at p50, 48.0 µs at p95 | 1 ms |
| P-5: find, hold and release a cached block | 30 ns on average | 50 ns |
| P-6: open a log of 200 MiB | 0.7 s | 10 s |
| P-7: recover 1 GiB, and 16 shards of 60 MiB | 2.8 s and 1.9 s | 60 s |

What these numbers do not show:

- On all cores, the slow ones too, the same runs took about twice as long. P-1 and P-2 then missed their budgets.
- After about 250 MB of synced writes, the SSD of this PC slows down from about 1 ms to 7.5 ms. P-1 fails then, and so does the bare disk.
- In P-5, the files were in the memory of the operating system. A real disk read takes longer.

**Defects found in this part** are in the review table, rounds 1 to 3 of part 4d. All are fixed.
