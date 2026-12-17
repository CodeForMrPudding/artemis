---
id: DES-005
type: design
title: Storage
status: draft
owner: smari
created: 2026-12-17
links:
  ux: [UX-002]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-018, REQ-019, REQ-021, REQ-023]
  decisions: [ADR-003, ADR-004, ADR-008, ADR-016, ADR-017, ADR-018, ADR-020]
  designs: [ARCH-001, DES-007, DES-013]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

The `storage` module keeps the log and the records of every shard replica on one node's disk. It survives a crash at any moment, finds damage, and reclaims the space of deleted records. It knows nothing about other nodes.

| Criteria | Part of this design |
|---|---|
| REQ-002 AC1 to AC3, AC9; REQ-003 AC1, AC2 | Applying entries, Reading |
| REQ-002 AC11 | Compaction |
| REQ-009 AC1, AC5, AC7, AC9 | Writing to the log |
| REQ-009 AC2, AC6 | Opening a shard |
| REQ-009 AC3, AC4, AC8 | Telling an interrupted write from damage, Block files, Failure handling |
| REQ-010 AC3 | Split |
| REQ-011 AC9; REQ-012 AC7 | Snapshots |
| REQ-013 AC2; REQ-004 AC7 | Views |
| REQ-015 AC1 | Memory: the cache hit rates |
| REQ-019 AC2; REQ-001 AC10 | Counting records and bytes |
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
```

- All names are numbers or fixed words. No name ever comes from a client or another node.
- A file is written under a name that ends in `.tmp`, synced and renamed. The directory is synced after the rename. A file with its final name is therefore complete.
- `state` and `manifest` share one form: format name, version, length, CRC32C checksum, content. A new version replaces the old one by a rename.
- On Linux and macOS, only the user that runs Artemis may read the data directory.

### Operations

**`Storage`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `open` | Settings | `Storage` | `DataDirectoryInUse`, `UnknownFormat`, `HardLinksMissing`, `IOException` |
| `createReplica` | Shard, replica number, dimension, range of `order` | Empty replica | `IOException` |
| `openReplica` | Shard, replica number | `ShardLog`, `ShardStore` and a report, see Opening a shard | `UnknownFormat`, `IOException` |
| `deleteReplica` | Shard, replica number | — | `IOException` |
| `diskState` | — | `OK`, `LOW` or `FULL`, and the free bytes | — |

**`ShardLog`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `append` | Entries with term and type, commit position, sync at once or not | Position of the last one | `DiskFull`, `LogFailed` |
| `sync` | — | Position up to which the log is durable | `LogFailed` |
| `read` | First position, largest number of bytes | Entries with their terms | `Damaged`, `NoLongerKept` |
| `startFileAt` | Position | — ; everything from this position on is cut off | `LogFailed` |
| `notNeededBefore` | Position | — | — |
| `readState`, `writeState` | —; the new content | The content of `state`; —, once it is synced | `Damaged`; `LogFailed` |

**`ShardStore`**

| Operation | Input | Result | Errors |
|---|---|---|---|
| `check` | Bytes of an entry | Nothing; it fits this shard | `CorruptRecordException`, `IllegalArgumentException` for a wrong dimension |
| `apply` | Committed entries in order | New applied position | `Damaged`, `IOException` |
| `view` | — | `ShardView`, to be closed | `Damaged` |
| `storedSize` | Hash and key | Size of the record that is there, or 0 | `Damaged` |
| `usage` | Range of `order` | Records and bytes in it; for the whole shard also bytes on disk | `Damaged` |
| `splitPoint` | — | The hash with half the bytes on each side | `Damaged` |
| `split` | Position, hash, ids of the second replica, its state file | The second replica, opened | `Damaged`, `IOException` |
| `flush` | — | Flushed position | `IOException` |
| `openSnapshot` | — | `Snapshot`, to be closed | `Damaged`, `IOException` |
| `receiveSnapshot` | Description from the leader | `SnapshotTarget` | `CorruptRecordException`, `DiskFull` |
| `clear` | — | Empty store and log | `IOException` |

The names without `Exception` in these tables are checked exceptions too, and extend `IOException` (STD-003 rule 4). `Damaged` names file and offset. A wrong position, or a call after `close`, is an error in Artemis and throws `IllegalStateException`.

**What `replication` provides:** when a manifest is written, the store asks for the replica's own state at the flushed position. This is the newest set of replicas, the epochs, the splits and the allowance (DES-007), and for the cluster records the records themselves (DES-009). The store keeps it as bytes it does not read, up to 64 MiB (proposed).

## The log

### Log files

A log file has a fixed size. It is filled with zeros and synced before its first use. It consists of pages of 4,096 bytes, and each page of 8 sectors of 512 bytes.

| Part | Content |
|---|---|
| First page | Format name, version, shard, replica number, file number, size, first position, term of the entry before it, number of the manifest it belongs to, checksum |
| Other pages | Groups |
| Last page | Number of the next file, and a checksum. Written once that file exists |

A **group** holds all entries that one call to `append` writes. It starts at a new page, so no page is written again after its sync. It is at most 3 MiB in size, so it fits into every log file.

| Part of a group | Bytes | Content |
|---|---|---|
| Tag, in every sector | 8 | Number of the group in this file, from 1, and number of the sector in the group |
| Group header | 40 | Type (entries or closing), first position, synced position, commit position, number of entries, their size, checksum |
| Each entry: header | 24 | Size, checksum, term, type |
| Each entry: body | Size | Bytes of DES-013, or of DES-007 and DES-009 |

- **Synced position:** the position up to which the log was already durable when the group was written.
- **Commit position:** the last position the replica knew to be committed.
- **Checksums** are CRC32C. They include the shard, the file number and the position, so a page that the disk put in the wrong place does not pass.
- **A closing group** has no entries. It is written and synced once, when nothing was appended for 1 s (proposed). It records the last synced and commit positions.

**File sizes.** The first file of a replica has 4 MiB, and each next one twice as much, up to 64 MiB (proposed). A shard with few writes therefore stays small. The next file is prepared in the background once half of the current one is used.

### Writing to the log

1. `append` checks disk space, builds the group in memory and writes it with one call. One thread at a time writes to a log, and entries that arrive meanwhile form the next group.
2. Under `per-write`, `replication` calls `sync` before it confirms the entries. All entries written before the call are covered.
3. Under `interval`, `append` is enough for a confirmation. The data is then in the memory of the operating system and survives the end of the process.
   - The log is synced in the background. The next sync starts after half the interval.
   - While an earlier write has waited longer than the interval, `append` waits too. A power loss therefore loses at most one interval of confirmed writes (REQ-009 AC7).
4. Entries that must be synced at once (DES-007) are synced before `append` returns, under both policies.

**A new file** starts when the next group does not fit:

1. The current file is synced.
2. The first page of the prepared file is written and synced. The file is renamed to its number, and the directory is synced.
3. The last page of the old file gets the number of the new one and is synced. Only then is the first group in the new file confirmed.

**Cutting the log.** `startFileAt` starts a new file in the same way, with the position from which on the log is replaced. Nothing is overwritten. Older files still contain the replaced entries, and the rule under Opening a shard ignores them. The cut takes effect with the rename, so a crash leaves the log either uncut or cut.

**A failed write or sync** ends the use of this log. Every later call fails with `LogFailed`, and `replication` follows step 3 of DES-007. The sync is never tried again, because the operating system may have dropped the data.

### Telling an interrupted write from damage

Positions are read from the newest file that starts at or before them. Files before the first one that the manifest needs are left over and ignored. In every other file except the newest, all entries before the start of the next file must be there and valid. Otherwise the log is damaged.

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

A throwaway model tried this rule on 186,028 combinations of missing and changed sectors in up to three groups on 2026-12-17. It took no crash for damage, and it missed no changed sector. The crash simulator repeats this with the real code.

If damage looks like an interruption, the replica still counts as incomplete (DES-007 step 1). Nothing is lost by that mistake.

### Keeping the log

A log file is deleted when all its entries are at or before the flushed position, and `replication` no longer needs them. `notNeededBefore` tells the latter. When the kept files of a replica pass 1 GiB, the second condition no longer applies (ADR-016). The oldest file always goes first, and the newest is never deleted.

The last entries of each log also stay in memory, up to 8 MiB for each shard and 256 MiB for the node (proposed). Followers that are nearly up to date get them from there.

## Records in memory

A **memtable** holds the records of the newest entries. It is a skip list in off-heap memory, sorted by `order` and then by key. One thread applies entries to a shard, and any number of threads read without a lock.

- Memory comes in pieces of 2 MiB from a fixed supply for the node. A piece returns to the supply when the last reader of its memtable is done. Nothing is cleared, because a reader only reaches records that were written completely.
- Each record lies so that its vector starts at a multiple of 64 bytes.
- A memtable is closed for writing and flushed at 64 MiB (ADR-003). The size includes 24 bytes for each row that is marked as gone.
- It is also flushed 10 minutes after its first entry (proposed), and before a split or snapshot. A group whose entries hold no records is flushed after 64 MiB of log.
- When three quarters of the node's supply are used, the largest memtable of the node is flushed. When none is left, `apply` waits. Waiting writes then fill the queue of DES-007, whose limit refuses new ones.

### Applying entries

Each record in a memtable or segment is visible from the position that wrote it. Once it is gone, it also has the position that ended it. `apply` does this for each entry:

1. It skips an entry at or before the applied position, so applying twice changes nothing (REQ-002 AC9).
2. For a `Put`, `Delete` or event, it looks for the record with this key that is not gone. There is never more than one. It looks in the memtables, then in each segment.
3. For a `Put` or event, it adds the new record to the memtable.
4. It marks the old record as gone at this position.
5. It updates the count of records and bytes: plus the new size, minus the old one (DES-013).
6. It publishes the new applied position. Readers see the entry from then on.

There are no markers for deleted keys on disk. The mark on the old row is enough, and it is written with the next manifest. Until then, the log repeats it after a crash.

**Removing audit events by age** is an entry of the audit shard (DES-009). It raises the lower end of the shard's range of `order`, which is a time there. Rows below it no longer belong to the shard and are treated as gone.

## Segments

### Block files

Segment files are written once and never changed. All of them have the same form:

| Part | Content |
|---|---|
| First 4,096 bytes | Format name, version, type of file, size of the content, checksum of the list at the end, checksum of this header |
| Content | Blocks of 64 KiB; the last one may be shorter |
| List at the end | One CRC32C checksum for each block. It includes the number of the block |

| File | Content |
|---|---|
| `keys` | For each row, its `order`. Then, for each row, where its part in `records` starts |
| `records` | For each row, everything of DES-013 except the vector: header, key, metadata, payload |
| `vectors` | For each row, its vector. A vector never crosses the end of a block; the bytes that are left there are zeros. Then, for each row, its magnitude |
| Files of `index` | Graphs and filter lists (DES-004) |

Row r has the same number in every file. With 768 dimensions, a block holds 21 vectors and 1.6% of it stays empty. The worst case is 20%, for example with 3,277 dimensions.

**Finding a key:** the values of `order` are sorted and, for hashes, evenly spread. The store therefore estimates the place and usually finds it in one or two blocks. After three misses it halves the range at each step, which also works for times. With equal `order` it compares the keys.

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
| For each segment | Its number, number of rows, the files with size and checksum, and one bit for each row that is gone |
| Next segment number | Numbers are never used twice |
| First log file | Older log files do not belong to the replica any more. Only a snapshot or `clear` changes it |

All changes to a manifest run one after another: flush, compaction, new index files, split. Each one writes a complete new manifest. With 10 million rows the bits take 1.25 MB.

### Flush

1. The memtable is closed for writing at the applied position P, and a new one takes its place. `replication` gives its state at P.
2. In the background, all records that are not gone at P are written as a new segment. Its files and directories are synced.
3. The log is synced up to P.
4. A new manifest is written. It contains the new segment, P, and every row that is gone at P.
5. The store changes over to the new segment between two applied entries. Marks made since step 1 are copied to it.
6. The memtable is released after its last reader. Log files that are no longer needed are deleted.

A second memtable can be closed while the first is written. `apply` waits when both are full.

### Compaction

| Reason | What is done |
|---|---|
| 4 segments of a similar size, within a factor of 4 (proposed) | They are merged into one |
| More than 30% of a segment's bytes belong to rows that are gone or outside the range (ADR-003) | The segment is written again without them |
| More than 15% of the whole shard's bytes do, checked every 10 minutes (proposed) | The segments with the highest share are written again until it is at most 10% |
| All rows of a segment are gone or outside the range | The segment is dropped |

The third rule is what meets REQ-002 AC11. Without it, a shard that lost half its records could keep 30% of waste in many segments. Its disk use would then fall by only 29%. With 15% waste it falls by 41% or more.

**Steps:**

1. Compaction reads the segments as the manifest describes them. It leaves out only rows that the manifest marks as gone. A row that is gone only in memory is copied, because a crash may bring it back.
2. It writes the new segment, and notes for each old row its new number.
3. `index` builds graph and filter lists for the new segment. The old segments serve searches until then.
4. A new manifest replaces the old segments by the new one. All marks that the old segments got since step 1 are copied over.
5. The old files are deleted after the last reader.

**Limits:** compaction uses a fixed group of threads, a quarter of the cores (proposed). It writes at most 200 MiB per second on each node (proposed), and works on one job for each shard at a time. `index` can hold back new jobs when too many records have no graph (ADR-017). Compaction reads past the cache, so it does not push out blocks that searches need.

### Work for the index

`storage` declares this interface, and `index` implements it (ARCH-001):

| Operation | Input | Result |
|---|---|---|
| `build` | A new segment. After a compaction also the old segments, with the new number of each row | Writes block files through `storage`, which adds them to the manifest. It may do so in several steps, for example filter lists first |
| `mayCompact` | Shard | Yes or no |

After a flush the segment is visible at once, and its graph follows. After a compaction the new segment becomes visible with its graph. If `build` fails, the segment stays without those files, and the attempt is repeated after 1 minute (proposed). `build` stops when the replica closes.

## Reading

### Views

A `ShardView` shows the shard at one applied position P, however many entries follow. It names the memtables and segments of that moment, and keeps their memory and files until it is closed.

A record is visible when it was written at or before P and is not gone at or before P. A search therefore sees each key exactly once or not at all, also when the key is replaced during the search.

| Operation of a view | Result |
|---|---|
| `position` | P |
| `get` | The record for a hash and key, copied into memory of the caller, or nothing |
| `segments` | For each one: number of rows, `isVisible(row)`, the vectors and magnitudes, the record parts, the index files |
| `memtables` | The visible records of each |
| `scan` | All visible records, sorted by `order`, then key |

`isVisible` reads one bit, and then a small table of marks that are newer than the manifest. Both are in memory. An open view keeps files from being deleted, so the node logs a warning for each one that is older than 60 s (proposed).

### Memory

`artemis.storage.memory-mib` sets the memory of this module (UX-002). One eighth is the supply for memtables, and the rest is the block cache (proposed). The memory is taken in steps of 64 MiB when it is needed and never given back.

**The block cache:**

- A reader names file and block, holds the block while it uses it, and lets it go. It holds at most 8 blocks at a time (proposed).
- A block that is not there is read and its checksum is verified. Others that want the same block wait for that one read.
- When the cache is full, a block that was not used for the longest time gives way. This is approximate: each block has a "recently used" flag, and a pointer goes round and clears the flags. A block that is held never gives way.
- A scan can ask for the next blocks in advance, up to 1 MiB in one read.

**Cache hit rates** (REQ-015 AC1) exist for two caches: the block cache, by type of file, and the last log entries in memory. DES-011 names the metrics.

## Opening a shard

`openReplica` changes nothing on disk. It reads and reports, and `replication` then decides (DES-007 steps 1 and 2).

1. It reads the manifest, and checks the header and the size of each file it names.
2. It reads the log from the flushed position, and checks it as described above.
3. It reports the result:

| Report | Meaning |
|---|---|
| `Intact` | No damage and no interrupted write was found, and how far the log goes |
| `Interrupted` | Where the usable log ends |
| `Damaged` | File and offset, and whether the log, the segments or the manifest are affected |

4. `replication` writes its mark, if one is needed. It calls `sync` for the whole log and records its sync policy. Then it calls `startFileAt` with the position after the last usable entry. Each start therefore begins a new log file.
5. The store deletes leftovers and applies the log from the flushed position to the recorded commit position.

With damage, step 5 does not happen. `replication` calls `clear`, and the replica is filled again from the leader. Without a healthy replica nothing is deleted, so the files stay for a later attempt to rescue data by hand.

**An unknown format version** is not damage. The node stops with the message of UX-002, and changes nothing.

Half as many shards as the node has cores are opened at a time (proposed). The unflushed part of one log is normally at most about 200 MiB: two memtables, and the writes that wait to be applied. All shards of a node together cannot have more than the supply for memtables and those waiting writes.

## Split

`replication` calls `split` when it applies the entry `Split` at position P (DES-007). The second shard gets the part of the range from the given hash on.

1. When the entry arrives in the log, each replica starts a flush. Only little is left when the entry is applied.
2. The store flushes what is left, up to the entry before P.
3. It builds the directory of the second replica under a temporary name. It holds a hard link to each segment file and a manifest with the upper part of the range. It also holds the state file and an empty log that begins after P.
4. It syncs the directory, renames it and syncs the directory above.
5. The first shard takes the lower part of the range, and writes a manifest with the flushed position P. Only then may the second replica start. `Split` is therefore never applied again once the second replica has been in use.

Both shards now use the same file contents through links of their own, and each can delete its links at any time. The rows of the other half count as outside the range, so compaction removes them. `storage` checks at start-up that the file system has hard links.

Counts of each half come from `keys` and the marks, without reading records. Each half also counts the disk space it shares, until compaction separates them.

## Snapshots

A snapshot is a manifest and the files it names. It includes the graphs that exist (ADR-003).

**Sending:** `openSnapshot` flushes, then keeps the files of that manifest until it is closed. It returns the manifest and, for each file, its type, size and checksum. The files are read in pieces of up to 1 MiB (proposed). They are sent no faster than `artemis.rebalance.max-rate-mib-per-s` allows; DES-008 divides that rate.

**Receiving:**

1. `receiveSnapshot` checks the manifest and the sizes it names, and that the disk has space for them.
2. The pieces are written to `incoming/`, under names the receiver chooses.
3. When all are there, every block of every file is checked. The files are synced and move to `segments/` under new numbers.
4. A new log file is created that begins after the snapshot's position. It names the number of the manifest that comes next.
5. That manifest is written, with the replica's own number and the new log file as the first one. This is the moment the snapshot takes effect. Older segments and log files are deleted.

A log file that names a manifest which does not exist yet is left over from a crash between steps 4 and 5. It is deleted at the next start, or at once when step 5 fails. A transfer that breaks off starts again from the beginning.

`clear` uses steps 4 and 5 too, with a manifest that names no segments and the flushed position 0.

The manifest of another node is untrusted input until it is checked: at most 1,000 segments, 64 files in each, and 2^31 rows (proposed). Every checksum, size and position is verified before use.

## Disk space

`Storage` reads the free space every second.

| State | When (proposed) | Effect |
|---|---|---|
| `OK` | Otherwise | — |
| `LOW` | Less than 12 GiB or 10% of the disk is free, whichever is smaller | Shard leaders on this node hand over or refuse puts (DES-007). Deletes, audit events and everything a follower receives go on. No snapshot is accepted |
| `FULL` | Less than 2 GiB or 2% is free, whichever is smaller | `append` fails with `DiskFull`, except for the cluster records. No compaction starts |

- The space between the two limits is enough to compact one shard at the split threshold, with its graph. At `LOW`, compaction prefers the job that frees the most and starts only one that fits.
- The cluster records may use the last part, because removing a collection or a node goes through them.
- A state ends when 1 GiB more than its limit is free, so it does not change back and forth.

## Checking in the background

Each file is read completely and checked once in 7 days, at no more than 20 MiB per second (proposed). This finds damage in data that no request reads. It goes past the cache.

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
| Damaged index file | Drops that file from the manifest, and `index` builds it again. Searches compare these rows exactly until then | Nothing |
| Damaged manifest or log | Reports it at the start | `Damaged` in the report |
| Write or sync of the log fails | Ends the use of this log | `LogFailed` |
| Write or sync of a segment or a temporary file fails | Deletes the new files and tries again after 10 s (proposed). Nothing depends on them yet | Nothing. After three failures in a row, `IOException` |
| Rename of a manifest, or the sync of its directory, fails | The state on disk is unknown, so this counts as a failed sync | `LogFailed` |
| A file cannot be deleted | Moves it to `trash/`, and tries again each minute and at the next start | Nothing |
| No memory for memtables | `apply` waits for a flush | Nothing; writes slow down |
| Another process uses the directory | The node does not start | `DataDirectoryInUse` |

**A crash between two steps:**

| Crash | What is on disk | What the next start does |
|---|---|---|
| While a group is written | Some of its sectors | Reports `Interrupted` |
| After a new log file is renamed, before the old one names it | Both files | Uses both |
| During a flush or compaction, before the manifest | Files that no manifest names | Deletes them. The log, or the old segments, still have everything |
| After the manifest, before old files are deleted | Files that the manifest no longer names | Deletes them |
| During a split, before the rename | A temporary directory | Deletes it. `Split` is applied again |
| During a split, after the rename | A complete second replica that was never used; the first one does not know it yet | `Split` is applied again and keeps the directory |
| While a snapshot arrives | `incoming/`, perhaps a log file for a later manifest | Deletes both |

Every step can be repeated without harm. The module has no remote calls, so it needs no timeouts; callers stop waiting at their own deadline.

## Performance

All budgets are proposed, on the reference cluster of REQ-021 with 768 dimensions.

| What | Budget |
|---|---|
| Writing and syncing a group of 1 MiB | 3 ms at p95 |
| `apply` of one put, with 12 segments and their `keys` in the cache | 20 µs at p95, so one thread applies 50,000 per second |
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

**Checksum speed** is 21 GB per second for a block on a Java virtual machine (measured on 2026-12-17). A native image may be slower. The first change to this module measures it there, together with the cache.

## Testing

| What | Criteria | How |
|---|---|---|
| Crashes | REQ-009 AC1, AC2, AC7, AC9 | The crash simulator below |
| Damage | REQ-009 AC3 | In every type of file: flip each bit of a small one, cut it at each sector, delete it. Each case is reported or harmless, and never gives a wrong record |
| Interrupted or damaged | ADR-016 | For every group in a log, leave out each combination of up to 3 sectors, then change one byte. The report matches the table above |
| Records | REQ-002 AC1 to AC3, AC9; REQ-003 AC1, AC2 | Random entries from a seed against a simple map, with flushes and compactions in between. Also the counts |
| Views | REQ-013 AC2; REQ-004 AC7 | One thread applies and others compare each view with the map at its position, during flush, compaction and split |
| Reclaimed space | REQ-002 AC11 | Delete half the records: evenly, and all from some segments. Disk use falls by 40% within 1 hour |
| Opening | REQ-009 AC6 | 1 GiB of unflushed log on the reference machine |
| Split and snapshot | REQ-010 AC3; REQ-011 AC9 | Both halves, and the copy, have the same records and counts as the original. Also with a crash at each step |
| Sync policies | REQ-009 AC5, AC7 | Count syncs; hold back a sync and see that `append` waits |
| Full disk | ARCH-001 Failure handling | A simulated disk that fills up at every step; then space returns |
| Bad snapshots | REQ-018 AC6 | One refused snapshot for each check |
| Budgets | REQ-021 AC3; REQ-015 AC1 | Benchmarks on the virtual machine and in a native image |

**The crash simulator** replaces `Disk` by a model in memory. It records every write, sync, rename and deletion.

- After each operation it can stop the program. It then builds what a disk could contain at that moment: everything synced, and any part of the rest, by sectors. Renames without a synced directory may be missing.
- Short runs try every stopping point, with every combination of up to 8 unsynced sectors. Long runs choose at random from a seed.
- After each stop the shard is opened again. Every entry confirmed as durable must be there, nothing may be there in part, and the report must fit.

## Open questions

- (smari) Confirm the new compaction rule: at most 15% of a shard is waste, checked every 10 minutes (proposed). It means more background writing than ADR-003 alone.
- (smari) REQ-002 AC11 asks for a fall of 40%. The log of a shard takes 4 MiB or more, so a shard below about 100 MiB can miss that. Is it enough to meet AC11 from 100 MiB on (proposed)?
- (smari) Confirm the limits for a disk that fills up: 12 GiB or 10%, and 2 GiB or 2% (proposed).
- (smari) Confirm the sizes of the log (proposed): files from 4 to 64 MiB, and 8 and 256 MiB of entries in memory.
- (smari) Confirm the other sizes (proposed): one eighth of the memory for memtables, 64 MiB of replication state, and pieces of 1 MiB.
- (smari) Confirm these times (proposed): closing group after 1 s, flush after 10 minutes, warning about a view after 60 s, retries after 10 s and 1 minute.
- (smari) Confirm these rates (proposed): a check every 7 days at 20 MiB per second, and compaction at 200 MiB per second on a quarter of the cores.
- (smari) Confirm these counts (all proposed): 4 segments for a merge, shards opened at a time for half the cores, 8 held blocks, and the limits of a snapshot.
- (smari) Confirm the performance budgets (proposed).
