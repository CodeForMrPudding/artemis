---
id: TST-005
type: test-spec
title: Storage — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-019, REQ-020, REQ-021]
  designs: [DES-005]
  ux: [UX-002]
  changes: [CR-002, CR-004, CR-005, CR-013, CR-014]
  tests: [storage/src/test/java/io/artemis/storage/ShardLogTest.java, storage/src/test/java/io/artemis/storage/LogScanTest.java, storage/src/test/java/io/artemis/storage/LogCrashTest.java, storage/src/test/java/io/artemis/storage/VersionedFileTest.java, storage/src/test/java/io/artemis/storage/SystemDiskTest.java, storage/src/test/java/io/artemis/storage/ModelDisk.java, storage/src/test/java/io/artemis/storage/LogFaultTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/BlockCacheTest.java, storage/src/test/java/io/artemis/storage/OpenFilesTest.java, storage/src/test/java/io/artemis/storage/MemtableTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/StoreCrashTest.java, storage/src/test/java/io/artemis/storage/ManifestTest.java, storage/src/test/java/io/artemis/storage/StoreFixture.java, storage/src/test/java/io/artemis/storage/StoreCrashRun.java, storage/src/test/java/io/artemis/storage/CompactionTest.java, storage/src/test/java/io/artemis/storage/CompactionBenchmark.java, storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/SnapshotTest.java, storage/src/test/java/io/artemis/storage/SentSnapshot.java, storage/src/test/java/io/artemis/storage/SplitBenchmark.java, storage/src/test/java/io/artemis/storage/StorageTest.java, storage/src/test/java/io/artemis/storage/LogFailureTest.java, storage/src/test/java/io/artemis/storage/DiskSpaceTest.java, storage/src/test/java/io/artemis/storage/KilledNodeTest.java, storage/src/test/java/io/artemis/storage/NodeFixture.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java, storage/src/test/java/io/artemis/storage/BackgroundCheckTest.java, storage/src/test/java/io/artemis/storage/StorageMetricsTest.java, storage/src/test/java/io/artemis/storage/CheckpointFileTest.java, storage/src/test/java/io/artemis/storage/GroupMemoryTest.java, storage/src/test/java/io/artemis/storage/StoreBenchmark.java, storage/src/test/java/io/artemis/storage/Gate.java]
---

## Scope

The `storage` module of DES-005 on one node: the log and its files, applying entries, block files, the manifest, flush, compaction, views, split, snapshots, `createReplica`, `clear`, memory and the block cache, disk space and the check in the background. The durable write and recovery path is a protected area (AGENTS.md). Every crash point, failure row, concurrency rule and untrusted length of DES-005 therefore has its own case with an expected result.

Replication decides what a report means (DES-007), and logs the messages of UX-002 about repairs; TST-007 tests that. This specification checks that storage reports the truth, keeps what it confirmed, and never gives a wrong record.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC10 | U-15, C-1 to C-20 |
| REQ-002 AC1 | U-13, I-3 |
| REQ-002 AC2 | U-13 |
| REQ-002 AC3 | U-13, U-19 |
| REQ-002 AC9 | U-13, U-14 |
| REQ-002 AC11 | U-21, F-4 |
| REQ-003 AC1 | U-13, I-3 |
| REQ-003 AC2 | U-13 |
| REQ-004 AC7 | U-24 |
| REQ-009 AC1 | C-1 to C-20, C-20a to C-20c, F-1 |
| REQ-009 AC2 | C-1 to C-20, I-3, UC-1 |
| REQ-009 AC3 | U-4 to U-7, U-17, U-30, F-3, U-27b |
| REQ-009 AC4 | U-7, F-2 |
| REQ-009 AC5 | U-2, F-1 |
| REQ-009 AC6 | P-7 |
| REQ-009 AC7 | U-3, F-1 |
| REQ-009 AC8 | U-7, F-2, U-27b, U-27c |
| REQ-009 AC9 | U-2, U-3, F-1 |
| REQ-010 AC3 | U-16, U-19, C-12 to C-14, P-4 |
| REQ-011 AC9 | U-20, C-15 |
| REQ-012 AC7 | U-20 |
| REQ-013 AC2 | U-24, U-25 |
| REQ-015 AC1 | U-27 |
| REQ-019 AC2 | U-15, I-3 |
| REQ-020 AC3 | U-18 |
| REQ-021 AC3 | P-1, P-2, P-3 |

## Unit

Unit cases run against the model `Disk` of the crash simulator unless they say otherwise. Each prints its seed.

**The log**

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `append`, `sync` | Groups of 1 entry and of 3 MiB; an `append` over 3 MiB; a wrong position; a call after `close`; `sync` at once and later | `sync` returns a position only after the model's sync covers it. Over 3 MiB, a wrong position and a call after `close` throw unchecked exceptions |
| U-2 | Per-write policy, and entries synced at once | `replication` calls `sync` before confirming; entries that must be synced at once, under per-write and under interval | Each confirmed entry is covered by a sync before the confirmation; entries that must be synced at once are synced before `append` returns, under both policies |
| U-3 | Interval policy | Intervals of 1, 10 and 1,000 ms; a sync held back past the interval; a process kill | Background syncs start half an interval after the last began. While a write waits longer than the interval, `append` waits. A process kill loses nothing |
| U-4 | Telling an interrupted write from damage | For every group in a log of several files, leave out each combination of up to 3 sectors, then change one byte. Include first pages, last pages and closing groups. Also a correct page placed at another position, file or shard | `Interrupted` or `Damaged` as the table of DES-005 says. A changed byte, and a page in the wrong place, are never taken for an interruption |
| U-5 | The rule of a later group | A later group names as synced an entry that is missing | `Damaged` |
| U-6 | Three more damage cases | A gap in file numbers; a last page naming a file that does not exist; a file whose size differs from its first page; a log that ends before the flushed position | `Damaged` in each |
| U-7 | Damage in each type of file | In `keys`, `records`, `vectors`, index files, manifest, `state` and log: flip each bit of a small file, cut it at each sector, delete it. Also a correct block of another file or number | Each case reported with file and offset, or harmless. No read returns a wrong record |
| U-8 | Log file sizes | A new replica; files filled one after another; a group larger than the next size; a start; the first flush after 10 minutes without a full memtable | 256 KiB, doubling to 64 MiB; at least twice the group; 256 KiB again after a start and after such a flush |
| U-9 | Prepared file | A file half used | The next file is prepared, zero-filled and synced in the background before it is needed |
| U-10 | Closing group | No `append` for 1 s | One closing group is written and synced with the synced and commit positions; none while entries keep coming |
| U-11 | Keeping the log | `notNeededBefore` at several positions; kept files above and below 1 GiB | A file is deleted only when all its entries are flushed and not needed, or above 1 GiB when flushed. The oldest goes first; the newest is never deleted |
| U-12 | `read`, `startFileAt` | `read` of a position kept, of one deleted, and of a damaged one; `startFileAt` followed by `append`; `startFileAt` at a start | Entries with terms; `NoLongerKept`; `Damaged`. The cut starts a new file with a higher number than any file there; nothing is overwritten; replaced entries are never read |
| U-12a | Reading a log that is written | Readers of positions while one thread appends, the background sync runs and `notNeededBefore` deletes files | Every read gives the entries written, or `NoLongerKept`; never a part of a group |
| U-12b | Opening a shard | Each report: `Missing`, `Intact`, `Interrupted`, and `Damaged` in log, segments and manifest | `openReplica` changes nothing on disk; the report names what is damaged; with damage nothing is applied and the files stay; otherwise the log is applied from the flushed position to the commit position |

**Applying and reading**

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-13 | `apply`, `get` | Random puts, replacements and deletes from a seed against a plain map, with flushes and compactions in between; keys with equal `order`; events with equal times | Every `get` equals the map; a deleted or never written key gives nothing; equal `order` values are told apart by key |
| U-13a | Layout of segments | Vectors of 768 and 3,277 dimensions; the lookup of keys with spread hashes and with times | A vector never crosses the end of a block; row r has the same number in every file; a lookup finds a key in one or two blocks for hashes, and halves after three misses |
| U-14 | Applying twice | Entries at or before the applied position applied again | No change |
| U-15 | Counts and sizes | `usage` and `storedSize` after puts, replacements and deletes, flushes and compactions | Equal to the map; bytes are the size of DES-013 |
| U-16 | Entries outside the range | A `Put`, a `Delete` and an event whose `order` lies below and above the range; before and after a split; applied twice | No record, no count change, the same state on every replica |
| U-17 | `ShardStore.check` | An entry of another kind than the shard holds; one of another dimension; one that breaks DES-013 | `CorruptRecordException`; nothing enters the log |
| U-18 | Audit events by age | Events below the age limit, then the entry that removes them | They disappear from views and counts; events above the limit stay |
| U-19 | `split`, `splitPoint` | Split at the point; delete and replace records in each half while both share files; one half deletes its links and the other reads; one key that holds most bytes | Each half keeps its records and counts; no old version or second copy appears; `splitPoint` gives none for the large key |
| U-20 | Snapshots | Copy a replica; break off a transfer at each piece; a snapshot while the disk is `LOW` | The copy has the same records and counts; a broken transfer leaves nothing and starts again; at `LOW` the snapshot is refused |
| U-21 | Compaction rules | 4 segments within a factor of 4; a segment with exactly 30% waste and one with more; shards with exactly 15% waste and with more, checked each 10 minutes; a segment with every row gone | Merged; only the segment above 30% rewritten; only the shard above 15% compacted, to at most 10%; dropped |
| U-22 | Compaction limits | Several shards with jobs; a node writing at full rate | A quarter of the cores; at most 200 MiB per second; one job for each shard; reads past the cache; damaged blocks are never copied |
| U-23 | Flush triggers | 64 MiB of memtable; 10 minutes after the first entry; three quarters of the supply; a shard of non-records after 64 MiB of log; before a split or snapshot | A flush in each case; the largest memtable first when the supply is short |
| U-24 | Views | One thread applies; others compare each view with the map at its position, during flush, compaction and split | Each view equals the map at its position, also for deleted and replaced records |
| U-25 | Lifetimes | A view open during a flush and a compaction; then closed; a snapshot reader open; a view open for 61 s | Memory and files stay while a view or reader holds them, and go after; one warning for the old view |
| U-26 | Readers without locks | 16 reader threads and one applying thread for 10 million entries, on x86 and on ARM | No reader ever sees a record in part, or a position before its links |
| U-27 | Block cache | Many readers and few blocks; many readers of one missing block; 8 held blocks and a 9th; all held at the deadline; both halves after a split | One read for the waiters; the 9th waits for one to be released; `Overloaded` at the deadline; one copy of a shared block; hits and misses counted by type of file |
| U-27b | Reused blocks | A block given to another file between a reader's look-up and its hold, and between its hold and its read of the name; 32 threads reading through a cache of 4 blocks while blocks are given away, on x86 and on ARM, each block's bytes naming their file and block; a read that fails after a claim | A hold on a claimed block fails and the reader looks up again; a reader that sees another name lets go and looks up again; no reader ever gets another file's bytes. After a failed read the block is free again and the waiters get the checked error. Until CI has ARM, the case runs on x86 and the ARM run is reported as not done |
| U-27c | Memtable pieces | A piece handed out again while a broken reader still points into it, forced in a test | The check finds it: an internal error and a log line (ADR-004) |
| U-27a | Cache of log entries | Followers nearly up to date read from memory; others from files | Hits and misses of the log-entry cache counted |
| U-28 | Memory | Memtables that fill the supply; the log entries kept in memory, 8 MiB for each shard | `apply` waits for a flush instead of passing the supply. On a settable clock, without a flush, it gives up after 10 s and not before, with `IOException`. In the middle of a batch, the entries before it stay applied, counts are theirs, and a repeat applies the rest. The same holds when the machine gives no memory for a piece. When another thread's flush takes longer than 10 s while there is no memory, `apply` still gives up after 10 s. A flush that `apply` runs itself is not broken off. A full memtable whose flush takes longer than 10 s is waited for; after three failed flushes, `IOException`. The shares follow DES-005 |
| U-29 | Open files | 4,001 files in use | The least recently used is closed and opened again when needed |
| U-30 | Check in the background | Damage in a block that no request reads | Found within one pass, read past the cache, at no more than 20 MiB per second |

**Replicas and the directory**

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-31 | `createReplica`, `deleteReplica` | Create and delete replicas | Created complete, with `state`, empty manifest and first log file; deleted through `trash/` |
| U-32 | `clear` | `clear` after damage of the manifest; `clear` twice | An empty store and log. Numbers of segments, log files and manifests continue above the highest found |
| U-33 | `readState`, `writeState` | Write state, read it back; damage it | The content; `Damaged` |
| U-34 | Leftover files | Files before the first named file; files naming a later manifest; files in `trash/`; temporary directories; files no manifest names | Each ignored or deleted as DES-005 says |
| U-35 | Unknown format version | A file with a version above the known one | The node stops with "Unknown file version" of UX-002 and changes nothing |
| U-36 | Hard links and the lock | A file system without hard links; two `Storage.open` on one directory | `HardLinksMissing`; `DataDirectoryInUse` |
| U-37 | Disk space | Free space just above and below each limit, and back by 1 GiB more; deletes, events and followers at `LOW`; a follower at `FULL` | The states of DES-005, without flapping. At `LOW` deletes and events go on, compaction starts only a job that fits. At `FULL` every `append` fails except for the cluster records; flushes go on, and no compaction starts |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-009 AC1, AC5, AC7, AC9 | On a real Linux disk: kill the process at random during puts, and cut power in a virtual machine. Once under per-write, the default, and once under interval at 10 ms | Per-write: every confirmed write is there after either. Interval: a kill loses none; a power cut loses at most the writes confirmed in the last interval |
| F-2 | REQ-009 AC4, AC8 | Damage a block of a replica, then read and search it | `Damaged`; no read returns the damaged record |
| F-3 | REQ-009 AC3 | Damage found while reading | A log line names shard, file and offset |
| F-4 | REQ-002 AC11 | Delete half the records of a shard of 1 GiB: spread evenly, and all from some segments | Disk use falls by at least 40% within 1 hour |

## Integration

### Crash points

Each crash point of DES-005 is a case. The crash simulator stops the program there and builds every disk the model allows. The shard is then opened again.

| Case | Crash point | What the next start must find |
|---|---|---|
| C-1 | While a group is written, also a closing group | `Interrupted`; the entries before the group usable; none of the group was confirmed under per-write |
| C-2 | New log file: after the current file is synced, before the new one is renamed | The old file only; the prepared file deleted; the log as before |
| C-3 | New log file: after the rename, before the directory sync | With or without the new file, a usable log; no confirmed entry missing |
| C-4 | New log file: after the rename, before the last page of the old one names it | Both files used; the last page holds zeros or the number |
| C-5 | New log file: after that last page, before the first group in the new file is confirmed | Both files; the log ends after the last confirmed group |
| C-6 | `startFileAt`: before and after the rename | The log either uncut or cut, never mixed |
| C-7 | Deleting log files after `notNeededBefore` | Files before the first named one ignored and deleted |
| C-8 | Flush: before the segment is synced | Its files deleted; the log has everything |
| C-9 | Flush: after the segment sync, before the log is synced to P | The same; the manifest was not written |
| C-10 | Flush: after the manifest, before the switch and the deletion of log files | The manifest names the segment and P; leftover log files deleted later |
| C-11 | Compaction: before and after its manifest | Before: new files deleted, old ones used. After: old files deleted. Counts equal those of a replica that did not crash |
| C-12 | Split: before the rename | The temporary directory deleted; `Split` applied again |
| C-13 | Split: after the rename, before the first shard's manifest | The second replica complete and kept; `Split` applied again keeps it |
| C-14 | Split: after the first shard's manifest | Both shards as after the split |
| C-15 | Snapshot: during pieces; after the new log file, before the manifest; after the manifest | `incoming/` and the early log file deleted; or the snapshot in effect |
| C-16 | `createReplica`: before and after the rename | The replica absent, or complete |
| C-17 | `clear`: before and after its manifest | The old store or an empty one; numbers above the highest found |
| C-18 | `writeState`, any manifest: before and after the rename, before the directory sync; and a rename or directory sync that fails | The old or the new version, each complete; a failed rename or directory sync of a manifest or of `state` gives `LogFailed`. On a log that was healthy before, `writeState` called again then succeeds |
| C-19 | `deleteReplica`, a file that cannot be deleted | The replica gone at the next start; the file retried from `trash/` |
| C-20 | The log fails: a sync of it; a rename or directory sync of a manifest; the directory sync after a deletion. Then `writeState`, which succeeds; or fails and is called again; or cannot make its temporary file because the disk is full | `LogFailed` for this and every later call, except `writeState` and a second `close`; no sync of the log tried again. After a crash, `state` has the new content when `writeState` returned, and otherwise the old or the new one. Without its temporary file `writeState` gives `IOException`, and `state` is the old one. Called again on a failed log, `writeState` succeeds, and the other calls still give `LogFailed` |
| C-20b | The log fails in the background, with no call after it: a sync under `interval`; a closing group; a new file; the sync after a deletion; the sync and the manifest of a flush or compaction. Also in a call; in `close`; in the second replica of a `split`; after `clear`; and twice | The notice comes from a background thread, once for each log, with the right shard and replica number. `writeState` then succeeds, also after `close`, where `readState` gives `LogFailed`. After a crash `state` has the mark |
| C-20c | `openReplica` fails after it opened the log | The log is closed without a sync, and nothing on disk has changed. The next start syncs the whole log |
| C-20a | `close`, whose sync cannot open a file | `IOException`; the files are closed, and a second call does nothing. After a crash the log is intact or interrupted, and no synced entry is missing |

For every case: each entry confirmed as durable is there, nothing is there in part, the report fits, and records and counts equal those of a replica that did not crash.

### The crash simulator

It replaces `Disk` with a model in memory that records every write, sync, creation, size change, rename and deletion (DES-005 Testing).

- **Sectors:** after a stop, each written sector that no sync covered holds either its old bytes or its new bytes, never a mix. Old bytes of a zero-filled log file are zeros (DES-005 assumption about the disk).
- **Directories:** a creation, size change, rename or deletion that no directory sync covered may each be missing after the stop. A rename may be undone.
- **A failed sync** returns an error. Afterwards the model may drop any unsynced data of that file, as Linux may.
- **Combinations:** short runs try every stopping point, with every subset of up to 8 unsynced sectors and of the uncovered directory operations. Beyond that, 1,000 subsets are drawn from the seed (smari, 2026-12-18).
- **Replay:** a failure prints the seed, the stopping point and the subset. One command runs exactly that case again.
- **Comparing:** the report of `openReplica` is compared with what the model says is on disk, and the records and counts with a replica that did not stop.

**Mutants.** Each mistake below is built behind a switch that only tests use. The simulator must find a failure for every one; if it does not, the simulator is wrong.

| Mutant | Mistake |
|---|---|
| M-1 | A file renamed before it is synced |
| M-2 | No directory sync after a rename |
| M-3 | The manifest of a flush written before the log is synced to P |
| M-4 | The manifest written before the segment is synced |
| M-5 | The first group of a new file confirmed before the old file's last page is synced |
| M-6 | Old files deleted before the new manifest |
| M-7 | The split directory renamed before it is synced |
| M-8 | The rule of interrupted writes accepts a changed byte |
| M-9 | An entry outside the range changes a count |
| M-10 | The manifest of a compaction takes the applied position instead of F |

### Other integration cases

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Failing disk | On a settable clock, `Disk` fails each read, write, sync, rename, deletion, link and opening once, then three times in a row | The table of Failure handling holds. A read is tried again after 100 ms, and a second failure is damage. A segment write is retried after 10 s and fails with `IOException` after three. A failed log write or sync gives `LogFailed` for good, except from `writeState` |
| I-2 | Too many open files or memory short | Opening fails for those reasons during `apply` | Not damage: `apply` stops before the entry, the applied position stays, `IOException`; `apply` repeated after 100 ms succeeds |
| I-3 | Counts after a crash | Puts, replacements and deletes between any two steps of a compaction, flush and split, then a crash and the log applied again | Records and counts equal those of a replica that did not crash |
| I-4 | Storage checker | `python tools/storage-model/storage_model.py`, every case one at a time, one core, about 2 GB | Exit code 0: no failure in `entries`, `views`, `split` and `refill`, and a failure found in each of the nine `broken-...` cases. Run by hand after every change to flush, compaction, split or refill, and in CI once it exists |
| I-5 | Log checker | `python tools/log-model/log_model.py` | Exit code 0: no crash taken for damage, no changed sector missed |
| I-6 | Full disk | A model disk that fills up at every step, then frees space | `DiskFull` where DES-005 says; no damage; work goes on once space returns, except on a log whose own write or `writeState` failed |
| I-7 | ~~Damaged index file~~ | Retired by CR-004. See I-8 | — |
| I-8 | `storage` and `index` | `applied` for every put, replacement, delete and event; a failure inside `index`; checkpoints written through `checkpointFile` and a crash at each step | `applied` runs on the applying thread before the position is published; apply never fails because of `index`; a checkpoint is replaced whole or not at all |

## Security

Disk files and snapshots from other nodes are untrusted until checked (ARCH-001). Allocated bytes are counted in these cases, as in TST-013 S-3, so memory taken before a check fails the test.

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Lengths and counts from disk | Every length and count that is parsed, at its largest valid value and past it: `state` up to 64 MiB, the first page and end list of block files, the first page of a log file, group headers, entry sizes over 3 MiB, entry counts against the group size, manifest fields | The largest valid value is accepted. Past it, refused before memory is allocated |
| S-2 | Bad snapshots | One refused snapshot for each check of DES-005: checksums, order and keys, records, counts, and the limits on segments, files, rows and replication state | `CorruptRecordException` before the snapshot takes effect; nothing allocated from an unchecked count |
| S-3 | Writes of a snapshot | A piece past the size named before; a piece for a file not named; a name such as `../x` from the sender; a piece sent twice; a snapshot larger than the free space | Refused, or written under a name the receiver chose; `DiskFull` at `receiveSnapshot` |
| S-4 | Permissions | The data directory on Linux and macOS | Only the user that runs Artemis may read it; another user cannot |
| S-5 | Client data in logs | Damage in files that hold records with marker bytes | Log lines and errors name shard, file and offset, and contain no marker |

## Performance

Budgets of DES-005 (proposed), on the reference machine of REQ-021 with 768 dimensions.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | A group of 1 MiB written and synced in 3 ms at p95 | Puts at 5,000 per second | Within the budget |
| P-2 | `apply` of a new key 20 µs at p95; of a replacement 150 µs on average | 12 segments, `keys` in the cache; then keys from the disk | Within the budgets; 5,000 puts per second sustained |
| P-3 | Pause of `apply` for a flush or compaction 5 ms at p99; flush of 64 MiB in 2 s | Steady puts with flushes and compactions | Within the budgets |
| P-4 | Pause of `apply` during a split 500 ms at p99 | A shard at the split threshold | Within the budget, inside the 1 s of REQ-010 AC3 |
| P-5 | `get` 50 µs at p95 from the cache, 1 ms with two blocks from the disk; finding and holding a cached block 50 ns on average | Random keys | Within the budgets |
| P-6 | Opening a shard with 200 MiB of unflushed log in 10 s | Reference machine | Within the budget |
| P-7 | Opening a shard with 1 GiB of unflushed log in 60 s; all shards of a node with full memtables in 60 s | Reference machine | Within the budgets (REQ-009 AC6) |
| P-8 | ~~Checksums and the block cache in a native image~~ | Retired by CR-004. ADR-001 dropped the native image | — |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O7 Restart after a crash, for the storage of one node | Kill a node during puts; open its replicas again | Each replica reports `Intact` or `Interrupted`, and its confirmed writes are there |

The messages of O7, "Damage found, repairing" and "Node ready", come from `replication` and `node`; TST-007 and TST-014 check them.

## Test data and environments

- Random entries from fixed seeds; the model `Disk` of the crash simulator.
- A real Linux disk and a virtual machine whose power can be cut, for F-1.
- An x86 and an ARM machine for U-26.
- The reference machine of REQ-021 for the performance cases.
- No real data and no secrets.
