---
id: DES-005
type: design
title: Storage
status: approved
owner: smari
created: 2026-12-17
links:
  ux: [UX-002]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-019, REQ-020, REQ-021, REQ-023]
  decisions: [ADR-001, ADR-003, ADR-004, ADR-008, ADR-016, ADR-017, ADR-018, ADR-020, ADR-021, ADR-022]
  designs: [ARCH-001, DES-001, DES-003, DES-004, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-005]
  changes: [CR-002, CR-003, CR-004, CR-005, CR-006, CR-013]
  code: [tools/log-model/log_model.py, tools/storage-model/storage_model.py, storage/src/main/java/io/artemis/storage/Disk.java, storage/src/main/java/io/artemis/storage/SystemDisk.java, storage/src/main/java/io/artemis/storage/ShardLog.java, storage/src/main/java/io/artemis/storage/LogScan.java, storage/src/main/java/io/artemis/storage/LogFormat.java, storage/src/main/java/io/artemis/storage/LogFileReader.java, storage/src/main/java/io/artemis/storage/VersionedFile.java, storage/src/main/java/io/artemis/storage/LogTail.java, storage/src/main/java/io/artemis/storage/LogMemory.java, storage/src/main/java/io/artemis/storage/SyncPolicy.java, storage/src/main/java/io/artemis/storage/LogEntry.java, storage/src/main/java/io/artemis/storage/LogFile.java, storage/src/main/java/io/artemis/storage/LogReport.java, storage/src/main/java/io/artemis/storage/LogShared.java, storage/src/main/java/io/artemis/storage/LogSettings.java, storage/src/main/java/io/artemis/storage/Checksum.java, storage/src/main/java/io/artemis/storage/CheckedRead.java, storage/src/main/java/io/artemis/storage/ReplicaId.java, storage/src/main/java/io/artemis/storage/Background.java, storage/src/main/java/io/artemis/storage/BackgroundThreads.java, storage/src/main/java/io/artemis/storage/Mistake.java, storage/src/main/java/io/artemis/storage/Damaged.java, storage/src/main/java/io/artemis/storage/DiskFull.java, storage/src/main/java/io/artemis/storage/LogFailed.java, storage/src/main/java/io/artemis/storage/NoLongerKept.java, storage/src/main/java/io/artemis/storage/UnknownFormat.java, storage/src/main/java/io/artemis/storage/NotOpened.java, storage/src/main/java/io/artemis/storage/BlockFormat.java, storage/src/main/java/io/artemis/storage/BlockFileType.java, storage/src/main/java/io/artemis/storage/FileId.java, storage/src/main/java/io/artemis/storage/BlockFileWriter.java, storage/src/main/java/io/artemis/storage/BlockFile.java, storage/src/main/java/io/artemis/storage/OpenFiles.java, storage/src/main/java/io/artemis/storage/BlockCache.java, storage/src/main/java/io/artemis/storage/BlockReader.java, storage/src/main/java/io/artemis/storage/Overloaded.java, storage/src/main/java/io/artemis/storage/SegmentWriter.java, storage/src/main/java/io/artemis/storage/SpooledNumbers.java, storage/src/main/java/io/artemis/storage/SegmentLayout.java, storage/src/main/java/io/artemis/storage/Segment.java, storage/src/main/java/io/artemis/storage/SegmentReader.java, storage/src/main/java/io/artemis/storage/Counted.java, storage/src/main/java/io/artemis/storage/Keys.java, storage/src/main/java/io/artemis/storage/Memtable.java, storage/src/main/java/io/artemis/storage/MemtableMemory.java, storage/src/main/java/io/artemis/storage/Leftover.java, storage/src/main/java/io/artemis/storage/Manifest.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/StoreParts.java, storage/src/main/java/io/artemis/storage/StoreShared.java, storage/src/main/java/io/artemis/storage/StoreSettings.java, storage/src/main/java/io/artemis/storage/AppliedEntry.java, storage/src/main/java/io/artemis/storage/ShardIndex.java, storage/src/main/java/io/artemis/storage/ShardView.java, storage/src/main/java/io/artemis/storage/Replica.java, storage/src/main/java/io/artemis/storage/ReplicaReport.java, storage/src/main/java/io/artemis/storage/Compactor.java, storage/src/main/java/io/artemis/storage/CompactionRules.java, storage/src/main/java/io/artemis/storage/CompactionQueue.java, storage/src/main/java/io/artemis/storage/RowMarks.java, storage/src/main/java/io/artemis/storage/Blocks.java, storage/src/main/java/io/artemis/storage/DirectBlocks.java, storage/src/main/java/io/artemis/storage/ReplicaPlace.java, storage/src/main/java/io/artemis/storage/SecondReplica.java, storage/src/main/java/io/artemis/storage/SecondDirectory.java, storage/src/main/java/io/artemis/storage/SplitPoint.java, storage/src/main/java/io/artemis/storage/Snapshot.java, storage/src/main/java/io/artemis/storage/SnapshotFile.java, storage/src/main/java/io/artemis/storage/SnapshotTarget.java, storage/src/main/java/io/artemis/storage/SegmentCheck.java, storage/src/main/java/io/artemis/storage/Storage.java, storage/src/main/java/io/artemis/storage/OpenLogs.java, storage/src/main/java/io/artemis/storage/ReplicaListener.java, storage/src/main/java/io/artemis/storage/Trash.java, storage/src/main/java/io/artemis/storage/Space.java, storage/src/main/java/io/artemis/storage/DiskSpace.java, storage/src/main/java/io/artemis/storage/DiskState.java, storage/src/main/java/io/artemis/storage/DataDirectoryInUse.java, storage/src/main/java/io/artemis/storage/HardLinksMissing.java, storage/src/main/java/io/artemis/storage/MemoryShares.java, storage/src/main/java/io/artemis/storage/StorageConfiguration.java, storage/src/main/java/io/artemis/storage/FormatCheck.java, storage/src/main/java/io/artemis/storage/BackgroundCheck.java, storage/src/main/java/io/artemis/storage/StorageMetrics.java, storage/src/main/java/io/artemis/storage/CheckpointFile.java, storage/src/main/java/io/artemis/storage/GroupMemory.java]
  tests: [storage/src/test/java/io/artemis/storage/ShardLogTest.java, storage/src/test/java/io/artemis/storage/LogScanTest.java, storage/src/test/java/io/artemis/storage/LogCrashTest.java, storage/src/test/java/io/artemis/storage/VersionedFileTest.java, storage/src/test/java/io/artemis/storage/SystemDiskTest.java, storage/src/test/java/io/artemis/storage/ModelDisk.java, storage/src/test/java/io/artemis/storage/LogFaultTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/BlockCacheTest.java, storage/src/test/java/io/artemis/storage/OpenFilesTest.java, storage/src/test/java/io/artemis/storage/MemtableTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/StoreCrashTest.java, storage/src/test/java/io/artemis/storage/ManifestTest.java, storage/src/test/java/io/artemis/storage/StoreFixture.java, storage/src/test/java/io/artemis/storage/StoreCrashRun.java, storage/src/test/java/io/artemis/storage/CompactionTest.java, storage/src/test/java/io/artemis/storage/CompactionBenchmark.java, storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/SnapshotTest.java, storage/src/test/java/io/artemis/storage/SentSnapshot.java, storage/src/test/java/io/artemis/storage/SplitBenchmark.java, storage/src/test/java/io/artemis/storage/StorageTest.java, storage/src/test/java/io/artemis/storage/LogFailureTest.java, storage/src/test/java/io/artemis/storage/DiskSpaceTest.java, storage/src/test/java/io/artemis/storage/KilledNodeTest.java, storage/src/test/java/io/artemis/storage/NodeFixture.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java, storage/src/test/java/io/artemis/storage/BackgroundCheckTest.java, storage/src/test/java/io/artemis/storage/CheckpointFileTest.java, storage/src/test/java/io/artemis/storage/GroupMemoryTest.java, storage/src/test/java/io/artemis/storage/StorageMetricsTest.java, storage/src/test/java/io/artemis/storage/StoreBenchmark.java, storage/src/test/java/io/artemis/storage/Gate.java]
---

## Purpose

The `storage` module keeps the log and the records of every shard replica on one node's disk. It survives a crash at any moment, finds damage, and reclaims the space of deleted records. It knows nothing about other nodes. The shards of the cluster records and of audit events use it like any other shard.

| Criteria | Part of this design |
|---|---|
| REQ-002 AC1 to AC3, AC9; REQ-003 AC1, AC2 | Applying entries, Reading |
| REQ-002 AC11 | Compaction |
| REQ-009 AC1, AC5, AC7, AC9 | Writing to the log |
| REQ-009 AC2, AC6 | Opening a shard |
| REQ-009 AC3, AC4, AC8 | Telling an interrupted write from damage, Block files, Opening a shard, Failure handling |
| REQ-010 AC3 | Split |
| REQ-011 AC9; REQ-012 AC7 | Snapshots |
| REQ-013 AC2; REQ-004 AC7 | Views |
| REQ-015 AC1 | Memory: the cache hit rates |
| REQ-019 AC2; REQ-001 AC10 | Applying entries (step 5), Manifest |
| REQ-020 AC3 | Applying entries: removing audit events by age |
| REQ-021 AC3 | Performance |

**Words used here:**

| Word | Meaning |
|---|---|
| Entry | One item of the log. A `Put`, `Delete` or audit event holds the bytes of DES-013 |
| Position | The number of an entry in the log of its shard, from 1 |
| Applied position | The last entry whose effect is in memory. It is always a committed one |
| Flushed position | The last entry whose effect is in the segments |
| Row | One record in a segment, named by its number in the order of the segment |
| Gone | A row or a record in memory that was deleted or replaced |
| Sync | Waiting until the disk confirms that data survives a power loss |

## Design

### Parts

```mermaid
flowchart LR
    R[replication] -- append, sync, read --> L[ShardLog]
    R -- apply, split, snapshot --> S[ShardStore]
    IX[index] -- views --> S
    S --> M[Memtables]
    S --> G[Segments]
    S --> C[Compaction]
    G --> B[BlockCache]
    C --> D[Disk]
    L --> D
    B --> D
```

| Part | Job |
|---|---|
| `Storage` | One for each node: the data directory, memory, background work and disk space |
| `ShardLog` | The log files of one replica |
| `ShardStore` | Memtables, segments and the manifest of one replica |
| `BlockCache` | Blocks of all files in memory, for the whole node (ADR-020) |
| `Disk` | Every file operation of the module goes through this small interface. The crash simulator replaces it |

`StorageEngine`, the interface in today's code, is replaced by `ShardLog` and `ShardStore`. It took single puts, and the engine now takes log entries with a position (ADR-016).

### Files

```
<data-dir>/
  LOCK                              held while the node runs
  shards/<shard id>/<replica number>/
    state                           term, vote and mark (DES-007)
    manifest                        segments and counts
    log/<file number>               log files
    segments/<segment number>/      keys, records, vectors, files of the index
    incoming/                       a snapshot that is arriving
  trash/                            replicas and segments waiting for deletion
  node/                             identity of the node (DES-009)
  audit/                            audit events on their way (ADR-018, DES-009)
```

- All names are numbers or fixed words. No name ever comes from a client or another node.
- A file is written under a name that ends in `.tmp`, synced and renamed. The directory is synced after the rename. A file with its final name is therefore complete.
- **Windows** cannot sync a directory from Java. There, the renamed file is synced again instead, which does not promise that the rename survives a power loss. Production therefore runs on Linux (ADR-001).
- `state` and `manifest` share one form: format name, version, length, CRC32C checksum, content. A new version replaces the old one by a rename.
- On Linux and macOS, only the user that runs Artemis may read the data directory.

### Operations

**`Storage`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `open` | Settings, and whom to tell when the log of a replica fails | `Storage` | `DataDirectoryInUse`, `UnknownFormat`, `HardLinksMissing`, `IOException` |
| `replicas` | — | Shard and replica number of each directory | `IOException` |
| `createReplica` | Shard, replica number, dimension, range of `order`, first content of `state` | Empty replica | `IOException` |
| `openReplica` | Shard, replica number | `ShardLog`, `ShardStore`, the state of `replication` at the flushed position, and a report, see Opening a shard | `UnknownFormat`, `IOException` |
| `deleteReplica` | Shard, replica number | — | `IOException` |
| `diskState` | — | `OK`, `LOW` or `FULL`, and the free bytes | — |

**`ShardLog`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `append` | Position of the first entry, entries with term and type, commit position, sync at once or not | Position of the last one | `DiskFull`, `LogFailed`, `IOException` |
| `sync` | — | Position up to which the log is durable | `LogFailed`, `IOException` |
| `read` | First position, largest number of bytes | Entries with their terms | `Damaged`, `NoLongerKept`, `LogFailed`, `IOException` |
| `startFileAt` | Position | — ; everything from this position on is cut off | `LogFailed`; `Damaged`, `NoLongerKept`, `IOException`, and then nothing is cut |
| `notNeededBefore` | Position | — | — |
| `readState`, `writeState` | —; the new content | The content of `state`; —, once it is synced | `Damaged`, `LogFailed`; `LogFailed` only when this write fails, `IOException` |
| `close` | — | —, once everything is synced; for a damaged log, without a sync | `LogFailed`, also when a write or sync failed earlier; `IOException` |

**`ShardStore`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `check` | Bytes of an entry | Nothing. The entry follows DES-013, and its kind and dimension fit this shard | `CorruptRecordException` |
| `start` | — | —; files left over from a crash are deleted | `IOException` |
| `apply` | Committed entries in order, as `replication` read them | New applied position | `Damaged`, `IOException` |
| `view` | How long its reads may wait for memory | `ShardView`, to be closed | `Overloaded`, `Damaged` |
| `storedSize` | Hash and key | Size of the record that is there, or 0 | `Damaged` |
| `usage` | Range of `order` | Records and bytes in it; for the whole shard also bytes on disk | `Damaged` |
| `splitPoint` | — | The hash with half the bytes on each side, or none when one key holds more than half | `Damaged` |
| `split` | Position, hash, ids of the second replica, its state file | The second replica, opened | `Damaged`, `IOException` |
| `flush` | — | Flushed position | `IOException` |
| `openSnapshot` | — | `Snapshot`, to be closed | `Damaged`, `IOException` |
| `receiveSnapshot` | Manifest from the leader | `SnapshotTarget` | `CorruptRecordException`, `DiskFull` |
| `clear` | — | Empty store and log | `IOException` |

**Objects these return.** `ShardView` is under Views.

| Operation | Input | Result | Errors |
|---|---|---|---|
| `Snapshot.manifest`, `Snapshot.files` | — | The manifest; type, size and checksum of each file | — |
| `Snapshot.read` | File, offset, memory of the caller | Number of bytes, from blocks whose checksum was verified | `Damaged`, `IOException` |
| `SnapshotTarget.write` | File, offset, bytes | — | `CorruptRecordException` outside the size named before, `DiskFull`, `IOException` |
| `SnapshotTarget.finish` | — | The store now has the snapshot | `CorruptRecordException`, `IOException` |
| `BlockReader.hold`, `BlockReader.release` | File and block; — | The block's memory, checked; — | `Damaged`, `IOException`, `Overloaded` |
| `BlockFileWriter.append`, `BlockFileWriter.finish` | Bytes; — | —; the synced file | `DiskFull`, `IOException` |

`Snapshot`, `SnapshotTarget` and `BlockFileWriter` are closed by the caller. Closing one before `finish` deletes what it wrote.

`createReplica` builds the directory under a temporary name with `state`, an empty manifest and the first log file. It syncs and renames it, and syncs the directory above. A replica directory is therefore complete or absent.

The names without `Exception` in these tables are checked exceptions too, and extend `IOException` (STD-003 rule 4). `Damaged` names file and offset. Wrong use is an error in Artemis and throws an unchecked exception: a wrong position, a call after `close` other than those named below, or more than 3 MiB in one `append`.

**What `replication` provides:** when a manifest is written, the store asks for the replica's own state at the flushed position. This is the newest set of replicas, the epochs, the splits and the allowance (DES-007), and for the cluster records the records themselves (DES-009). The store keeps it as bytes it does not read, up to 64 MiB (proposed).

**What `storage` tells `replication`:** when a write or sync ends the log of a replica, it calls the notice that `Storage.open` got (proposed). It passes the shard, the replica number and the cause. `replication` then follows step 3 of DES-007 for that replica, also when it has no traffic.

- The notice covers every replica that is open: from `openReplica`, the second one of a `split`, and one that was cleared or filled by a snapshot.
- It comes once for each log, without delay and from a background thread, whichever thread met the failure. A caller that met it gets its `LogFailed` too.
- It also comes when the sync inside `close` fails.

**What `apply` takes:** for each entry its position, its term and its size in the log. With them comes one of three things: a record, a new lower end of the range, or nothing.

The store does not know the types of entries, so `replication` reads the entries. After a start it also reads the log from the flushed position on.

An entry that changes the state of `replication` brings a way to ask for that state. The store keeps it with the position, and asks when it writes the manifest.

It may ask from any thread and more than once. The answer must be the same each time, whatever was applied since. The state in the manifest therefore always belongs to the flushed position, whichever thread runs the flush.

**An `IOException` of the log that is not one of the named errors** means that a file could not be opened, made or deleted. No entry was written, and the same call may be tried again.

`close` is the exception, because it closes the files whatever happens. After any error from it, the log is not known to be synced, and a second call does nothing.

**After `close`,** `readState` and `writeState` can still be used, because they need no file of the log. On a failed log, `readState` gives `LogFailed` as before, and `writeState` still tries. `replication` can therefore write its mark also when `close` failed.

**A clean stop** has this order (DES-001, DES-007 step 2): `sync`, then `writeState` with the end of the run, then `close`. Nothing is left to sync then. For a damaged log no clean stop is recorded, and its `close` syncs nothing.

If that `close` gives `LogFailed` all the same, `replication` marks the replica `damaged`, as after every failed sync. This takes the clean stop back. Another `IOException` from it needs no mark, because the `sync` before it succeeded.

## The log

### Log files

A log file has a fixed size. It is filled with zeros and synced before its first use. It consists of pages of 4,096 bytes, and each page of 8 sectors of 512 bytes.

| Part | Content |
|---|---|
| First page | Format name, version, shard, replica number, file number, size, first position, term of the entry before it, number of the manifest it belongs to, checksum |
| Other pages | Groups |
| Last page | Number of the next file, and a checksum, both in the first sector. Written once that file exists |

A **group** holds all entries that one call to `append` writes. It starts at a new page, so no page is written again after its sync. It is at most 3 MiB on disk, with headers and tags (proposed). One batch of DES-007 and one largest entry need at most 2.2 MiB.

| Part of a group | Bytes | Content |
|---|---|---|
| Tag, in every sector | 8 | Number of the group in this file, from 1, and number of the sector in the group |
| Group header | 40 | Type (entries or closing), first position, synced position, commit position, number of entries, their size, checksum |
| Each entry: header | 24 | Size, checksum, term, type |
| Each entry: body | Size | Bytes of DES-013, or of DES-007 and DES-009 |

- **Synced position:** the position up to which the log was already durable when the group was written.
- **Commit position:** the last position the replica knew to be committed.
- **Checksums** are CRC32C. The group header has one of its own, so its positions can be trusted also when the group is incomplete. Each entry has one too. They include the shard, the file number and the position, so a page that the disk put in the wrong place does not pass.
- **Bytes without data** in the pages of a group are zeros, and they are checked. A tag must also fit its place.
- **The checksum** of a first page, of `state`, of the manifest and of a block file's header stands at the same place in every version. A damaged version number is then damage, and not an unknown version.
- **A closing group** has no entries. It is written and synced once, when nothing was appended for 1 s (proposed). It records the last synced and commit positions.

**File sizes.** The first file of a replica has 256 KiB, and each next one twice as much, up to 64 MiB (proposed). When a group does not fit, the new file has at least twice the size of the group. A node with many shards that are hardly used therefore stays small. A start begins with 256 KiB again, and so does the first flush after 10 minutes without a full memtable. The old file can then be deleted, so a quiet shard keeps no large log. The next file is prepared in the background once half of the current one is used (proposed).

### Writing to the log

1. `append` checks disk space, builds the group in memory and writes it with one call. One thread at a time writes to a log, and entries that arrive meanwhile form the next group.
2. Under `per-write`, `replication` calls `sync` before it confirms the entries. All entries written before the call are covered.
3. Under `interval`, `append` is enough for a confirmation. The data is then in the memory of the operating system and survives the end of the process.
   - The log is synced in the background. The next sync starts half an interval after the last one began (proposed).
   - While an earlier write has waited longer than the interval, `append` waits too. It checks this again just before it returns. A power loss therefore loses at most one interval of confirmed writes (REQ-009 AC7).
4. Entries that must be synced at once (DES-007) are synced before `append` returns, under both policies.

**A new file** starts when the next group does not fit:

1. The current file is synced.
2. The first page of the prepared file is written and synced. The file is renamed to its number, and the directory is synced.
3. The last page of the old file gets the number of the new one and is synced. Only then is the first group in the new file confirmed.

**Cutting the log.** After `startFileAt`, the next `append` starts a new file in the same way. Its first position is the one from which on the log is replaced. Nothing is overwritten.

Older files still contain the replaced entries, and the rule in the next section ignores them. The cut takes effect with the rename, so a crash leaves the log either uncut or cut.

A cut can leave a file without any entry that still counts. Such a file is not kept for `replication`. It is deleted when it is the oldest one and the flushed position has reached the last position before the cut.

**A failed write or sync** ends the use of this log. Every later call of `append`, `sync`, `read`, `startFileAt` and `readState` fails with `LogFailed`, and so does the first `close`. `replication` follows step 3 of DES-007. The sync is never tried again, because the operating system may have dropped the data.

**`writeState` is the exception.** DES-007 writes the mark of the replica at exactly that moment, so `writeState` still tries. It writes and syncs a whole new file, and reuses nothing of an earlier try.

- **Its own write, sync, rename or directory sync fails:** it gives `LogFailed` and ends the use of the log. A full disk counts too, when the write meets it. The old or the new content is on disk, and a later call may try again.
- **Its temporary file cannot be made:** it gives an `IOException`. Nothing has changed, and the log is as it was before.
- **It succeeds:** this says nothing about the log.

**A failure in the background** is met by no caller. It can come from a sync under `interval`, a closing group, a new file, a deletion, or the sync and the manifest of a flush or compaction. `storage` therefore tells `replication` itself (Operations).

Until the mark is on disk, the end of the process would make the replica forget the failure. This short gap follows every failed sync, whoever met it (Open questions).

### Telling an interrupted write from damage

Two kinds of files are left over and ignored: those before the first one that the manifest names, and those that name a later manifest than the current one (see Snapshots).

In the others, a position is read from the newest file that starts at or before it. Every position from the flushed one to the start of the newest file must be there and valid. Otherwise the log is damaged. Entries that a cut replaced are never read, so their state does not matter.

In the newest file, reading stops after the last group whose sectors and checksums are all right. The rest of the file then decides:

| Rest of the file | Result |
|---|---|
| Only zeros | The log ends here |
| Every sector that is not all zeros has the tag of a later group. At least one sector of the next group is all zeros. No later group names a missing entry as synced | **Interrupted.** Everything after the last good group is unusable |
| Anything else | **Damaged** |

Three more cases are damage:

- A file is missing: the numbers have a gap, or the last page of a file names one that does not exist.
- A file has another size than its first page says.
- The log ends before the flushed position. The log was synced up to there before the manifest was written.

**Why this is enough.** The disk writes a sector completely or leaves it as it was (assumption). An interrupted write therefore leaves sectors with the right tag and sectors with zeros, and nothing else. A changed byte breaks a checksum in a sector that has its tag, which an interruption never does.

`tools/log-model/log_model.py` tries this rule on 186,028 combinations of missing and changed sectors in three groups. On 2026-12-17 it took no crash for damage, and it missed no changed sector. It covers entries in one file, with at most 10 unsynced sectors, and 5 when a sector is changed too. Closing groups, first and last pages and several files are left to the crash simulator, which works with the real code.

If damage looks like an interruption, the replica still counts as incomplete (DES-007 step 1). Nothing is lost by that mistake.

### Keeping the log

A log file is deleted when all its entries are at or before the flushed position, and `replication` no longer needs them. `notNeededBefore` tells the latter. When the kept files of a replica pass 1 GiB, the second condition no longer applies (ADR-016). The oldest file always goes first, and the newest is never deleted.

The directory is synced after each deletion. Otherwise a power loss could bring back an older file without the next one, which looks like a missing file. If that sync fails, the use of the log ends, as after a failed rename.

The last entries of each log also stay in memory, up to 8 MiB for each shard (proposed) and a limit for the node (see Memory). Followers that are nearly up to date get them from there. 

They lie off the Java heap (ADR-004), in pieces of 64 KiB (proposed). Each entry counts 64 bytes more, for what it takes on the Java heap. A shard that gets no piece drops its own oldest entries.

## Records in memory

A **memtable** holds the records of the newest entries. It is a skip list in off-heap memory, sorted by `order` and then by key. One thread applies entries to a shard, and any number of threads read without a lock.

- Memory comes in pieces of 2 MiB (proposed) from a fixed supply for the node. A piece returns to the supply when the last reader of its memtable is done. That rule is the guard. Each piece also names its memtable, as a check for faults: a reader that reaches a piece of another memtable stops with an internal error, and the node logs it (ADR-004). Nothing is cleared, because a reader only reaches records that were written completely.
- Each record lies so that its vector starts at a multiple of 64 bytes.
- A memtable is closed for writing and flushed at 64 MiB (ADR-003), which is 32 pieces. Everything counts: records, the links of the skip list, and 24 bytes for each row that is marked as gone. The marks lie in the memtable that is the newest when they are made. The first mark also takes a table of 512 KiB.
- It is also flushed 10 minutes after its first entry (proposed), and before a split or snapshot. A shard whose entries are not records, such as the cluster records, is flushed after 64 MiB of log (proposed).
- When three quarters of the node's supply are used (proposed), the largest memtable of the node is flushed. When it cannot be flushed, the next largest one is, so one broken shard stops no other.
- When none is left, or the machine has no memory for another piece, `apply` waits. Each entry waits at most 10 s, counted from when no memory was there. Flushes that run meanwhile count too. One that `apply` runs itself is not broken off, so the wait can be longer by that one flush.
- Then `apply` stops before the entry with an `IOException`. Entries of the batch before it stay applied, and the applied position says so.
- `replication` then repeats `apply`, as after every such error (Failure handling). Meanwhile, waiting writes fill the queue of DES-007, whose limit refuses new ones.

### Applying entries

Each record in a memtable or segment is visible from the position that wrote it. Once it is gone, it also has the position that ended it. `apply` does this for each entry:

1. It skips an entry at or before the applied position, so applying twice changes nothing (REQ-002 AC9). An entry whose `order` is outside the range has no effect and changes no count. DES-007 keeps such entries out of the log, and this rule makes sure that all replicas treat one alike.
2. For a `Put`, `Delete` or event, it looks for the record with this key that is not gone. There is never more than one. It looks in the memtables, then in each segment.
3. For a `Put` or event, it adds the new record to the memtable.
4. It marks the old record as gone at this position.
5. It updates the count of records and bytes: plus the new size, minus the old one (DES-013).
   Then it tells `index` what the entry added and made gone (Work for the index), so the rows are there before readers see the position.
6. It publishes the new applied position. Readers see the entry from then on. The position and the links of the skip list are written with release and read with acquire semantics. A reader therefore never reaches a record that is written only in part.

Before a batch is applied, the blocks that its lookups need are read together. Replacing a record needs its key from `records`, and one read after the other would be too slow. At most 8 helpers of a shard do this (proposed), because each keeps the keys of its batch in memory.

There are no markers for deleted keys on disk. The mark on the old row is enough, and it is written with the next manifest. Until then, the log repeats it after a crash.

**Removing audit events by age** is an entry of the audit shard (DES-009). It raises the lower end of the shard's range of `order`, which is a time there. Rows below it no longer belong to the shard and are treated as gone.

## Segments

### Block files

Segment files are written once and never changed. All of them have the same form:

| Part | Content |
|---|---|
| First 4,096 bytes | Format name, version, type of file, a random 128-bit file id, size of the content, checksum of the list at the end, checksum of this header |
| Content | Blocks of 64 KiB (proposed, ADR-020); the last one may be shorter |
| List at the end | One CRC32C checksum for each block. It includes the file id and the number of the block, so a block of another file or place does not pass |

Encryption at rest (REQ-023) will need more data for each block. It gets a new format version with room in the list at the end.

A block file holds at most 1 TiB (proposed), so the list that opening it reads has a limit too.

The writer of a segment keeps two numbers for each row until the end: where its record starts, and its magnitude. It holds up to 1 MiB of each in memory (proposed). More goes to a temporary file with checksums.

A temporary file that cannot be deleted afterwards does not fail the segment (Failure handling).

| File | Content |
|---|---|
| `keys` | For each row, its `order`. Then, for each row, where its part in `records` starts |
| `records` | For each row, everything of DES-013 except the vector: header, key, metadata, payload |
| `vectors` | For each row, its vector. A vector never crosses the end of a block; the bytes that are left there are zeros. Then, for each row, its magnitude |

Row r has the same number in every file. With 768 dimensions, a block holds 21 vectors and 1.6% of it stays empty. The worst case is 20%, for example with 3,277 dimensions.

**Finding a key:** the values of `order` are sorted and, for hashes, evenly spread. The store therefore estimates the place and usually finds it in one or two blocks. After three misses (proposed) it halves the range at each step, which also works for times. With equal `order` it compares the keys.

### Manifest

The manifest says which files belong to the replica. Everything else in `segments/` is left over from a crash and is deleted at the next start.

| Field | Meaning |
|---|---|
| Number | Rises with each new manifest |
| Shard, replica number, collection, dimension | Must match the directory and the cluster records |
| Range of `order` | Rows outside it do not belong to the shard |
| Flushed position and its term | What the segments contain |
| Records, bytes | The counts at the flushed position |
| State of `replication` | Bytes that the store does not read |
| For each segment | Its number, number of rows, the files with size and the checksum of their header, and one bit for each row that is gone. The header covers the list of all other checksums |
| Next segment number | Numbers are never used twice. Each try of a flush takes a new one |
| First log file | Older log files do not belong to the replica any more. Only a snapshot or `clear` changes it |

**A manifest always describes the shard at its flushed position F, whoever writes it.** Bits, counts and the state of `replication` are those at F. Marks with a later position stay in memory only, because the log repeats them after a crash.

- Only a flush, a split, a snapshot and `clear` change F.
- Compaction keeps F, the counts and the state of the manifest before. Compaction takes over that manifest's bits under the new row numbers.
- Without this rule, a crash would apply an entry again whose mark is already on disk. The old size would not be subtracted, and this replica would count more than the others.

All changes run one after another: flush, compaction, split, snapshot and `clear`. Before the last two, the background work of the replica stops. Each change writes a complete new manifest. With 10 million rows the bits take 1.25 MB. A change whose manifest would pass a limit (Snapshots) fails before it is written, because the next start could not read it.

### Flush

1. The memtable is closed for writing at the applied position P, and a new one takes its place. `replication` gives its state at P.
2. In the background, all records that are not gone at P are written as a new segment. Its files and directories are synced.
3. The log is synced up to P.
4. A new manifest is written. It contains the new segment, P, and every row that is gone at P.
5. The store changes over to the new segment between two applied entries. Marks made since step 1 have later positions than P. They move to the new in-memory tables.
6. The memtable is released after its last reader. Log files that are no longer needed are deleted.

One memtable can be flushed while the next one fills. When that is full too, `apply` waits for the flush.

The limit of 10 s without memory does not apply here. This wait ends with the flush, or with an `IOException` after three failed ones (Failure handling).

### Compaction

| Reason | What is done |
|---|---|
| 4 segments of a similar size, within a factor of 4 (proposed) | They are merged into one |
| More than 30% of a segment's bytes belong to rows that are gone or outside the range (ADR-003) | The segment is written again without them |
| More than 15% of the whole shard's bytes do, checked every 10 minutes (proposed) | The segments with the highest share are written again until it is at most 10% |
| All rows of a segment are gone or outside the range | The segment is dropped |

The third rule is what meets REQ-002 AC11. Without it, a shard that lost half its records could keep 30% of waste in many segments. Its disk use would then fall by only 29%. With 15% waste it falls by 41% or more.

**Steps:**

1. Compaction reads the segments as the manifest describes them. It leaves out only rows that the manifest marks as gone, and rows outside the range in the manifest. A row that is gone only in memory is copied, because a crash may bring it back.
2. It writes the new segment, and notes for each old row its new number.
3. A new manifest replaces the old segments by the new one. Rows that the latest manifest marks as gone are marked in the new segment too. Marks in memory move to its table, under the new row numbers.
4. The old files are deleted after the last reader.

**Limits:** compaction uses a fixed group of threads, a quarter of the cores (proposed). It writes at most 200 MiB per second on each node (proposed), and works on one job for each shard at a time. Compaction reads past the cache, so it does not push out blocks that searches need. It verifies the checksum of every block it reads, so damage is never copied under a new checksum.

### Work for the index

`storage` declares this interface, and `index` implements it (ARCH-001):

| Operation | Input | Result |
|---|---|---|
| `applied` | Shard, position, each record the entry added as a `RecordView`, each key whose record it made gone | Nothing. It runs on the applying thread, before the position is published (step 6) |
| `opened`, `closed` | Shard and its first view; shard | Nothing. `index` builds or drops the shard's index (DES-004) |
| `checkpointFile` | Shard | A `BlockFileWriter` for a new checkpoint, and a way to replace the old one with it, synced and renamed |

`index` is not told of audit events that leave by age, since it has no graph for them.

`applied` must not fail: `index` handles its own errors and reports them. Its work is a few microseconds for each record, mostly the code (ADR-022). Segments hold no files of `index`; flush and compaction never wait for it (ADR-021).

## Reading

### Views

A `ShardView` shows the shard at one applied position P, however many entries follow. It names the memtables and segments of that moment, and keeps their memory and files until it is closed.

A record is visible when it was written at or before P and is not gone at or before P. Its `order` must also lie in the range that the shard had at P. A search therefore sees each key exactly once or not at all, also when the key is replaced during the search.

The range matters after a split, because both shards still have the files with all rows. Without it, a record that was deleted in one shard could come back from the files of the other. Rows are sorted by `order`, so a view finds the first and last row inside the range of each segment once, when it opens.

The bits have no positions, so a flush never changes them in place. It makes new bits and new tables, and a view that is already open keeps the ones it started with. A mark is written before its position is published, with the release and acquire semantics of step 6. After the change, no mark is added to the old tables. A view that uses them does not need it, because the position is later than its own.

| Operation of a view | Result |
|---|---|
| `position` | P |
| `get` | The record for a hash and key, copied into memory of the caller, or nothing |
| `segments` | For each one: the first and last row inside the range, `isVisible(row)`, and a `BlockReader` for each of its files |
| `memtables` | The visible records of each, as `RecordView` (DES-013) |
| `scan` | All visible records, sorted by `order`, then key |

Reading fails with `Damaged`, `IOException`, or `Overloaded` when no block becomes free in time.

`isVisible` compares the row with the range, reads one bit, and then a small table of marks that are newer than the manifest. Both are in memory. An open view keeps files from being deleted, so the node logs a warning for each one that is older than 60 s (proposed).

### Memory

`artemis.storage.memory-mib` sets the memory of this module (UX-002). The minimum of 1 GiB leaves room for two full memtables. Both kinds of memory of ADR-004 count against it:

- memtables and the block cache take their memory from `Arena.global`, in steps of 64 MiB (proposed) when it is needed, and never give it back;
- the search data of each shard comes from an arena of its own, which returns its memory to the machine when the shard leaves the node or a rebuild ends (DES-004).

| Share (proposed) | Use |
|---|---|
| One eighth | Supply for memtables |
| One sixteenth, at most 256 MiB | Last entries of the logs |
| What the shards on the node need, at most three quarters | The live graphs of `index`: codes, links, keys, row entries and full vectors (DES-004) |
| The rest, at least one sixteenth | Block cache |

Not included are the Java heap and the writes that wait, up to 64 MiB for each busy shard (DES-007). Measurements decide how much memory GUIDE-002 recommends in total.

**The block cache:**

- A reader names file and block, holds the block while it uses it, and lets it go.
- **A block names what it holds:** a file id and a block number. The file id is the random 128-bit id in the file's header, so two files never share one. Each block also has a state: the number of its holds, or claimed.
  1. A reader looks up file and block in the cache's table, and finds a block.
  2. It holds the block: it adds 1 to the holds by compare-and-set, which fails while the block is claimed. On failure it looks up again.
  3. It reads the block's name with acquire ordering. When the name is not the one it asked for, it lets go and looks up again.
  4. It reads the bytes, then lets go: it subtracts 1 with release ordering.
- **Giving a block to another file.** The cache claims a block whose holds are 0, by compare-and-set, and removes it from the table. It reads the new data, checks its checksum and writes the new name. It then holds the block itself, until the table names it. So nobody can claim it in between. A read that fails, or a checksum that does not match, sets the name to none and the state to 0, and leaves the block out of the table. The readers that waited for it get the checked error after the one retry of "A read fails", and the cache counts it. A reader that held the block before the claim is done; one that holds it after sees the new name. So a block never hands an old reader another file's bytes (ADR-004). It holds at most 8 blocks at a time (proposed).
- The key of a block is the file id and its number. After a split, both shards therefore share the blocks in memory.
- A block that is not there is read and its checksum is verified. Others that want the same block wait for that one read.
- When the cache is full, a block that was not used for the longest time gives way. This is approximate: each block has a "recently used" flag, and a pointer goes round and clears the flags. A block that is held never gives way. When all are held, a reader waits up to its deadline and then gets `Overloaded`.
- The cache takes its memory in steps, as it fills. When the machine has none for the next step, the cache stays as small as it is. Only a cache that has no block at all then makes readers wait, up to `Overloaded`.
- A scan can ask for the next blocks in advance, up to 1 MiB in one read (proposed).

**Open files:** at most 4,000 files are open at a time, log files included (proposed). The one not used for the longest time is closed, and opened again when needed. A file that is being written stays open until its user closes it, because closing it could hide a failed write. When no file can be opened, the read fails with `NotOpened`, an `IOException` and not damage.

**Cache hit rates** (REQ-015 AC1) exist for two caches: the block cache, by type of file, and the last log entries in memory. DES-011 names the metrics, `artemis_cache_requests_total` and `artemis_cache_bytes`.

## Opening a shard

`openReplica` changes nothing on disk. It reads and reports, and `replication` then decides (DES-007 steps 1 and 2).

When it ends with an error, it closes the log without a sync, because it wrote nothing. The next start syncs it.

1. It reads the manifest, and checks the header and the size of each file it names.
2. It reads the log from the flushed position, and checks it as described above.
3. It reports the result:

| Report | Meaning |
|---|---|
| `Missing` | There is no such directory. DES-007 step 1 says what that means |
| `Intact` | No damage and no interrupted write was found; position and term of the last entry |
| `Interrupted` | Position and term of the last usable entry |
| `Damaged` | File and offset, and whether the log, the segments or the manifest are affected |

4. `replication` writes its mark, if one is needed. With damage, it stops here: a damaged log refuses `append`, `sync`, `read` and `startFileAt` with `LogFailed`.

   Otherwise it calls `sync` for the whole log and records its sync policy. Then it calls `startFileAt` with the position after the last usable entry.

   Each start therefore uses a new log file, with a higher number than any file that is there. The file is made with the first `append`, so a shard without writes costs nothing at a start.
5. `start` deletes `manifest.tmp`, and everything in `segments/` that the manifest does not name. The log is applied from the flushed position to the recorded commit position.
   - Leftover log files are deleted with the first new log file, and `state.tmp` by the next `writeState`.
   - For one that cannot be deleted, see Failure handling.
   - A log file that names a later manifest must go first, because that manifest's number will be used again. Until it is gone, `append` gives an `IOException`.

With damage, step 5 does not happen. `replication` calls `clear` only once a leader is ready to fill the replica again (DES-007 step 5). Without one nothing is deleted, so the files stay for a later attempt to rescue data by hand.

**An unknown format version** is not damage. The node stops with the message of UX-002, and changes nothing.

Half as many shards as the node has cores are opened at a time (proposed). The unflushed part of one log is normally at most about 200 MiB: two memtables, and the writes that wait to be applied. All shards of a node together cannot have more than the supply for memtables and those waiting writes.

## Split

`replication` calls `split` when it applies the entry `Split` at position P (DES-007). The second shard gets the part of the range from the given hash on.

If the second replica already exists, steps 3 and 4 are skipped and it stays as it is. This happens after a crash, or when the first replica was filled again later (DES-007). Step 2 always runs, because step 5 says that everything up to P is in the segments.

1. When the entry arrives in the log, each replica starts a flush. Only little is left when the entry is applied.
2. The store flushes what is left, up to the entry before P.
3. It builds the directory of the second replica under a temporary name. It holds a hard link to each segment file and a manifest with the upper part of the range. It also holds the state file and an empty log that begins after P.
4. It syncs the directory, renames it and syncs the directory above.
5. The first shard takes the lower part of the range, and writes a manifest with the flushed position P. Only then may the second replica start. After a crash, `Split` is therefore applied again only when the second replica was never used.

Both shards now use the same file contents through links of their own, and each can delete its links at any time. The rows of the other half count as outside the range, so compaction removes them. `storage` checks at start-up that the file system has hard links.

Counts of each half come from `keys` and the marks, without reading records. Each half also counts the disk space it shares, until compaction separates them.

## Snapshots

A snapshot is a manifest and the files it names (ADR-003). It holds no graph; `index` gets the leader's graph separately (DES-004).

**Sending:** `openSnapshot` flushes, then keeps the files of that manifest until it is closed. It returns the manifest and, for each file, its type, size and checksum. The files are read in pieces of up to 1 MiB (proposed). The caller decides how fast it reads them; DES-008 divides the rate that the operator allows (REQ-012 AC4).

**Receiving:**

1. `receiveSnapshot` checks the manifest and the sizes it names, and that the disk has space for them.
2. The pieces are written to `incoming/`, under names the receiver chooses.
3. When all are there, `finish` checks them completely:
   - the checksum of every block;
   - `order` and key ascending, and each start in `keys` inside `records`;
   - every record with `RecordCodec.check` (DES-013);
   - number of records and bytes against the rows that are not gone.

   Graphs and filter lists are checked by `index` (DES-004). The files are synced and move to `segments/` under new numbers.
4. A new log file is created that begins after the snapshot's position. It names the number of the manifest that comes next.
5. That manifest is written, with the replica's own number and the new log file as the first one. This is the moment the snapshot takes effect. Older segments and log files are deleted.

A log file that names a manifest which does not exist yet is left over from a crash between steps 4 and 5. It is deleted at the next start, or at once when step 5 fails. A transfer that breaks off starts again from the beginning.

`clear` uses steps 4 and 5 too, with a manifest that names no segments and the flushed position 0. The numbers of segments, log files and manifests go on above the highest one found in the directory, also when the old manifest is damaged.

The manifest of another node is untrusted input until it is checked. The limits are 1,000 segments, 64 files in each, 2^28 rows in all, and 64 MiB of replication state (proposed). Those rows need 32 MiB of bits.

The number of rows must fit the size of `keys` and of the bits, before memory is taken for them. Every checksum, size and position is verified before use.

## Disk space

`Storage` reads the free space every second (proposed).

| State | When (proposed) | Effect |
|---|---|---|
| `OK` | Otherwise | — |
| `LOW` | Less than 12 GiB or 10% of the disk is free, whichever is smaller | Shard leaders on this node hand over or refuse puts (DES-007). Deletes, audit events and everything a follower receives go on. No snapshot is accepted |
| `FULL` | Less than 2 GiB or 2% is free, whichever is smaller | Every `append` fails with `DiskFull`, also of deletes and on followers, except for the cluster records. No compaction starts. Flushes go on, because they let log files be deleted |

- On a disk of 120 GiB or more, the space between the two limits is 10 GiB. That is enough to compact one shard at the split threshold.
- At `LOW`, compaction prefers the job that frees the most and starts only one that fits. On a smaller disk a large shard may have none, and the state then lasts until space is freed in another way.
- A follower that gets `DiskFull` confirms nothing and asks again every second (proposed). It counts as a replica that is behind.
- The cluster records may use the last part, because removing a collection or a node goes through them.
- A state ends when 1 GiB more than its limit is free (proposed), so it does not change back and forth.

## Checking in the background

Each file is read completely and checked once in 7 days, at no more than 20 MiB per second (proposed). This finds damage in data that no request reads. It goes past the cache and verifies every checksum.

## Constraints

- ADR-003, ADR-004, ADR-016 and ADR-020 decide the structure, and DES-013 the bytes of a record.
- DES-007 decides when a replica counts, marks itself or is filled again. This module only reports.
- STD-003 for code. Today's `StorageConfiguration` keeps the settings of this module.

**Assumptions about the disk:** a sector of 512 bytes is written completely or not at all. What a successful sync confirmed stays; ADR-016 accepts the exception. A rename is complete or did not happen, once the directory is synced.

## Security

- **Data:** files contain keys, vectors, metadata and payloads in the clear until REQ-023. Only the user that runs Artemis can read them, and operators protect the machine.
- **Log messages and metrics** name shard, file and offset, never a key, a collection or content (REQ-015 AC5).
- **Bytes from disk:** format name, version, size and checksum are checked before any field is used. A size is compared with its limit and with the file before memory is taken; for a log entry the limit is the 3 MiB of a group.
- **Bytes from other nodes** arrive as entries and snapshots. `check` and `receiveSnapshot` verify them completely before they count. File names never come from the sender.
- **Protected area:** every format and every order of syncs in this design. Changes need the lenses of AGENTS.md.
- **Access checks and audit** are not done here. Only `replication`, `index` and `node` can call this module.

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Crash or power loss at any step | The next start finds the state before or after that step. See the table below | The report |
| Damaged block in `keys`, `records` or `vectors` | Logs file and offset. The replica is marked and filled again (DES-007) | `Damaged` |
| Damaged checkpoint of `index` | Reports it; `index` starts without it (DES-004) | Nothing |
| A read fails | Tries once more after 100 ms (proposed). A second failure counts as damage of that file | `Damaged` |
| A file cannot be opened because too many are open, or memory is short | Nothing is wrong with the data, so this is not damage. `apply` stops before the entry, and the applied position stays | `IOException`. `query` tries another replica, and `replication` repeats `apply` after 100 ms (proposed) |
| Damaged manifest or log | Reports it at the start | `Damaged` in the report |
| Write or sync of the log fails | Ends the use of this log, and tells `replication`. Only `writeState` still tries | `LogFailed` |
| Write or sync of a segment or a temporary file fails | Deletes the new files and tries again after 10 s (proposed). Nothing depends on them yet | Nothing. After three failures in a row (proposed), `IOException` |
| Rename of a manifest, or the sync of its directory, fails | The state on disk is unknown, so this counts as a failed sync. The files of both manifests stay | `LogFailed` |
| The sync of the directory after a log file was deleted fails | Ends the use of this log, as above | `LogFailed` |
| A file cannot be deleted | Moves it to `trash/`, and tries again each minute (proposed) and at the next start | Nothing |
| No memory for memtables | `apply` waits, at most 10 s for each entry. Then it stops before the entry, and those before it stay applied. The log of the node says so | Writes slow down; after 10 s `IOException`, and `replication` repeats `apply` after 100 ms (proposed) |
| Another process uses the directory | The node does not start | `DataDirectoryInUse` |

**A crash between two steps:**

| Crash | What is on disk | What the next start does |
|---|---|---|
| While a group is written | Some of its sectors | Reports `Interrupted` |
| After a new log file is renamed, before the old one names it | Both files. The last page of the old one has zeros, or the number, because one sector is never half written | Uses both |
| During a flush or compaction, before the manifest | Files that no manifest names | Deletes them. The log, or the old segments, still have everything |
| After the manifest, before old files are deleted | Files that the manifest no longer names | Deletes them |
| During a split, before the rename | A temporary directory | Deletes it. `Split` is applied again |
| During a split, after the rename | A complete second replica that was never used; the first one does not know it yet | `Split` is applied again and keeps the directory |
| While a replica is created | A temporary directory | Deletes it. The replica does not exist |
| While a snapshot arrives | `incoming/`, perhaps a log file for a later manifest | Deletes both |

Every step can be repeated without harm. The module has no remote calls, so it needs no timeouts; callers stop waiting at their own deadline.

## Performance

All budgets are proposed, on the reference cluster of REQ-021 with 768 dimensions.

| What | Budget |
|---|---|
| Writing and syncing a group of 1 MiB | 3 ms at p95 |
| The same on a network disk of the cloud reference cluster | Measured by TST-014 for REQ-021 AC11. A sync there takes longer, so more entries wait and join each group; the number of syncs, not the bytes, falls |
| `apply` of a put with a new key, with 12 segments and their `keys` in the cache | 20 µs at p95, so one thread applies 50,000 per second |
| `apply` of a put that replaces a record whose key must come from the disk | 150 µs on average, with the blocks of a batch read together. This fits the 200 µs that 5,000 per second leave |
| Flush of 64 MiB | 2 s |
| Pause of `apply` when a flush or compaction takes effect | 5 ms at p99 |
| Pause of `apply` during a split | 500 ms at p99, inside the 1 s of REQ-010 AC3 |
| `get` from the cache | 50 µs at p95 |
| `get` with two blocks from the disk | 1 ms at p95 |
| Finding and holding a cached block | 50 ns on average |
| Opening a shard with 200 MiB of unflushed log | 10 s, and 60 s with 1 GiB (REQ-009 AC6) |
| Opening all shards of a node whose memtables were full | 60 s |

**Writes to disk** at 5,000 puts per second, which is 15.4 MiB per second of records:

| Part | Share |
|---|---|
| Zeros for new log files | 1 × |
| Log | 1 × |
| Flush | 1 × |
| Compaction from 64 MiB to 8 GiB, in steps of 4 | up to 4 × |
| Together | about 110 MiB per second for each busy shard, without graphs |

**Checksum speed** is 21 GB per second for a block on a Java virtual machine (measured once on a development machine, 2026-12-17). A native image reached only about 2 GB per second (CR-003), one reason production runs on the virtual machine (ADR-001).

## Testing

| What | Criteria | How |
|---|---|---|
| Crashes | REQ-009 AC1, AC2, AC7, AC9 | The crash simulator below |
| Damage | REQ-009 AC3, AC4, AC8 | In every type of file: flip each bit of a small one, cut it at each sector, delete it. Each case is reported or harmless, and never gives a wrong record |
| Counts after a crash | REQ-019 AC2; REQ-001 AC10 | Put, replace and delete records between any two steps of a compaction, flush and split. Crash, apply the log again, and compare counts and records with a replica that did not crash |
| Entries outside the range | REQ-010 AC3; REQ-020 AC3 | Such an entry changes nothing. Events below the age limit disappear from views and counts |
| Interrupted or damaged | ADR-016 | For every group in a log, leave out each combination of up to 3 sectors, then change one byte. The report matches the table above |
| Records | REQ-002 AC1 to AC3, AC9; REQ-003 AC1, AC2 | Random entries from a seed against a simple map, with flushes and compactions in between. Also the counts |
| Records after a split | REQ-002 AC3; REQ-010 AC3 | Delete and replace records in each half while both still share files. Neither the old version nor a second one appears in any view |
| Views | REQ-013 AC2; REQ-004 AC7 | One thread applies and others compare each view with the map at its position, during flush, compaction and split |
| Reclaimed space | REQ-002 AC11 | Delete half the records of a shard of 1 GiB: evenly, and all from some segments. Disk use falls by 40% within 1 hour |
| Opening | REQ-009 AC6 | 1 GiB of unflushed log on the reference machine |
| Split and snapshot | REQ-010 AC3; REQ-011 AC9; REQ-012 AC7 | Both halves, and the copy, have the same records and counts as the original. Also with a crash at each step, and a split whose second replica exists |
| Failing disk | REQ-009 AC1, AC3 | `Disk` fails each write, sync, rename, deletion, link and opening once, and then three times. The table under Failure handling holds |
| Block cache | REQ-015 AC1 | Many readers and few blocks: each read gives the right bytes, held blocks stay, waiting ends at the deadline, hits are counted |
| Sync policies | REQ-009 AC5, AC7 | Count syncs; hold back a sync and see that `append` waits |
| Full disk | ARCH-001 Failure handling | A simulated disk that fills up at every step; then space returns |
| Bad snapshots | ARCH-001 Security | One refused snapshot for each check |
| Budgets | REQ-021 AC3; REQ-015 AC1 | Benchmarks on the virtual machine |

**The crash simulator** replaces `Disk` by a model in memory. It records every write, sync, rename and deletion.

- After each operation it can stop the program. It then builds what a disk could contain at that moment: everything synced, and any part of the rest, by sectors. Renames without a synced directory may be missing.
- Short runs try every stopping point, with every combination of up to 8 unsynced sectors. Long runs choose at random from a seed.
- After each stop the shard is opened again. Every entry confirmed as durable must be there, nothing may be there in part, and the report must fit.

**The storage checker.** `tools/storage-model/storage_model.py` is a small model of flush, compaction, split, crash, refill and one open view. It tries every order of their steps, and compares manifest, memory and view with a plain map after each one. Results of 2026-12-17:

| Case | Limits: entries, crashes, refills | States | Result |
|---|---|---|---|
| `entries` | 5, 1, 0 | 1,537,856, all | No failure |
| `views`, with one open view | 4, 1, 0 | 2,988,674, all | No failure |
| `split`, with one open view | 4, 1, 0 | 4,177,133, all | No failure |
| `refill`, with a split | 4, 1, 1 | 483,254, all | No failure |

- Nine cases named `broken-...` contain one deliberate mistake each, and the program finds a failure in every one. Among them are S1-B1, S2-B1 and S2-B2 of the reviews in CR-002.
- Not covered: the order of syncs inside a step, the log, checkpoints of `index`, several views, and events that are removed by age. The crash simulator covers these with the real code.
- It runs again after every change to these steps.

## Open questions

- (smari) Confirm the new compaction rule: when 15% of a shard is waste, it is brought down to 10%, checked every 10 minutes (proposed). It means more background writing than ADR-003 alone.
- (smari) REQ-002 AC11 asks for a fall of 40%. The log of a quiet shard still takes 256 KiB, so a very small shard can miss that. Is it enough to meet AC11 from 10 MiB on (proposed)?
- (smari) Confirm the limits for a disk that fills up: 12 GiB or 10%, and 2 GiB or 2%. They are read every second and end with 1 GiB more (proposed).
- (smari) Confirm the assumption that a disk writes a sector of 512 bytes completely or not at all. It has no source yet. If it does not hold, an interrupted write is reported as damage, and the replica is filled again.
- (smari) Confirm the sizes of the log (proposed): files from 256 KiB to 64 MiB, with the next one prepared at half, and groups of at most 3 MiB.
- (smari) Confirm the notice to `replication` when a log fails (proposed). Confirm also the short gap after it: if the process ends before the mark is on disk, the failure is forgotten. DES-007 writes the mark after every failed sync, so it has the same gap.
- (smari) Confirm 8 MiB of log entries in memory for each shard (proposed).
- (smari) Confirm the shares of the memory and its steps (proposed): one eighth, one sixteenth, up to three quarters for `index`, and the rest, taken in steps of 64 MiB.
- (smari) Confirm the numbers for memtables (proposed): pieces of 2 MiB, and a flush when three quarters of the supply are used.
- (smari) Confirm the other sizes (proposed): 64 MiB of replication state, flush of shards without records after 64 MiB of log, and pieces and reads in advance of 1 MiB.
- (smari) Confirm these times (proposed): closing group after 1 s, sync after half an interval, flush after 10 minutes, warning about a view after 60 s.
- (smari) Confirm the retries (proposed): a read and `apply` after 100 ms, and a follower on a full disk after 1 s.
- (smari) Confirm also (proposed): a new file after 10 s and three times, deletions after 1 minute.
- (smari) Confirm these rates (proposed): a check every 7 days at 20 MiB per second, and compaction at 200 MiB per second on a quarter of the cores.
- (smari) Confirm these counts (proposed): 4 segments for a merge, a factor of 4 between their sizes, and shards opened at a time for half the cores.
- (smari) Confirm also (proposed): 8 held blocks, 4,000 open files, three misses before halving, and the limits of a snapshot.
- (smari) Confirm the performance budgets (proposed).
