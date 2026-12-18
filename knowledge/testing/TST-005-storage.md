---
id: TST-005
type: test-spec
title: Storage — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-019, REQ-020, REQ-021]
  designs: [DES-005]
  ux: [UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The `storage` module of DES-005 on one node: the log, applying entries, block files, manifest, flush, compaction, views, split, snapshots, memory and the block cache, disk space and the check in the background. The durable write and recovery path is a protected area (AGENTS.md), so every crash point of DES-005 has a case.

Replication decides what a report means (DES-007); TST-007 tests that. This specification checks that storage reports the truth and never gives a wrong record.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC10 | U-9, I-2 |
| REQ-002 AC1 | U-6, I-2 |
| REQ-002 AC2 | U-6 |
| REQ-002 AC3 | U-6, U-12 |
| REQ-002 AC9 | U-6, U-7 |
| REQ-002 AC11 | F-4 |
| REQ-003 AC1 | U-6, I-2 |
| REQ-003 AC2 | U-6 |
| REQ-004 AC7 | U-11 |
| REQ-009 AC1 | I-1, I-4, F-1 |
| REQ-009 AC2 | I-1, I-2, UC-1 |
| REQ-009 AC3 | U-3, U-4, U-15, I-1 |
| REQ-009 AC4 | U-4, F-2 |
| REQ-009 AC5 | U-2, F-1 |
| REQ-009 AC6 | P-6 |
| REQ-009 AC7 | U-2, I-1 |
| REQ-009 AC8 | U-4, F-2 |
| REQ-009 AC9 | U-1, U-2, I-1 |
| REQ-010 AC3 | U-12, I-2, P-4 |
| REQ-011 AC9 | U-13 |
| REQ-012 AC7 | U-13 |
| REQ-013 AC2 | U-11 |
| REQ-015 AC1 | U-14 |
| REQ-019 AC2 | U-9, I-2 |
| REQ-020 AC3 | U-10 |
| REQ-021 AC3 | P-1, P-2, P-3 |

## Unit

Every unit case runs against `Disk` in memory, the model of the crash simulator, unless it says otherwise.

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ShardLog.append`, `sync` | Groups up to 3 MiB; sync at once and later; the synced position | `sync` returns a position only after the model's sync covers it; an entry past 3 MiB in one `append` throws an unchecked exception |
| U-2 | Sync policies | Per-write and interval, at 1, 10 and 1,000 ms; hold back a sync | Per-write: `append` with sync waits for the sync. Interval: syncs come at the interval, and a held sync makes `append` wait as DES-005 says |
| U-3 | Telling an interrupted write from damage | For every group in a log, leave out each combination of up to 3 sectors, then change one byte | The report is `Interrupted` or `Damaged` as the table of DES-005 says. A changed byte is never taken for an interruption |
| U-4 | Damage in each type of file | In `keys`, `records`, `vectors`, index files, manifest and log: flip each bit of a small file, cut it at each sector, delete it | Each case is reported with file and offset, or is harmless. No read returns a wrong record |
| U-5 | Unknown format version | A file with a version number above the known one | The node stops with the message of UX-002 and changes nothing; not reported as damage |
| U-6 | `apply`, `get` | Random puts, replacements and deletes from a seed against a plain map, with flushes and compactions in between | Every `get` equals the map; a deleted or never written key gives not found; counts equal the map |
| U-7 | `apply` | The same entry applied twice, and a repeated put of the same record | The second changes nothing |
| U-8 | Block files | Blocks at every size up to the largest; the checksum of each | Each block reads back; a block whose checksum fails is `Damaged` |
| U-9 | Counts and sizes | Records and bytes of a range after puts, replacements and deletes, flushes and compactions | Equal to the map; bytes are the size of DES-013 |
| U-10 | Audit events by age | Events below the age limit, then the entry that removes them | They disappear from views and counts; events above the limit stay |
| U-11 | Views | One thread applies; others compare each view with the map at its position, during flush, compaction and split | Each view equals the map at its position, also for deleted and replaced records |
| U-12 | `split`, `splitPoint` | Split at the point; delete and replace records in each half while both share files; one key that holds most bytes | Each half has its records and counts; neither an old version nor a second one appears. `splitPoint` gives none for the large key |
| U-13 | `openSnapshot`, `receiveSnapshot`, `finish` | Copy a replica with its graphs; break off a transfer at each piece | The copy has the same records and counts; a broken transfer leaves nothing and starts again |
| U-14 | Block cache | Many readers and few blocks; held blocks; a wait that reaches its deadline | Each read gives the right bytes; held blocks stay; the wait ends at the deadline with `Overloaded`; hits and misses are counted by type of file |
| U-15 | Check in the background | Damage in a block that no request reads | Found within one pass, read past the cache, at no more than the rate of DES-005 |
| U-16 | Compaction rule | Shards at 14%, 15% and 30% waste, checked at the interval of DES-005 | Compaction starts from 15% and brings the shard to 10% |
| U-17 | Memory | Memtables that fill the supply; the log entries kept in memory | `apply` waits for a flush instead of passing the supply; the shares follow DES-005 |
| U-18 | Disk space | Free space just above and below each limit, and back by 1 GiB more | `OK`, `LOW` and `FULL` as the table of DES-005 says; no change back and forth near a limit |
| U-19 | `FULL` | Every kind of `append` while `FULL`; the cluster records; flushes | `DiskFull`, except for the cluster records; flushes go on; no compaction starts |
| U-20 | Leftover files | Files before the first named file, files that name a later manifest, files in `trash/`, a temporary directory | Each is ignored or deleted as DES-005 says |
| U-21 | Hard links | A file system without hard links | `open` fails with `HardLinksMissing` and the message of UX-002 |
| U-22 | Data directory lock | Two `Storage.open` on one directory | The second fails with `DataDirectoryInUse` |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-009 AC1, AC5 | On a real disk, under per-write, kill the process at random during puts; then cut power in a virtual machine | Every write that `sync` confirmed is there after the restart |
| F-2 | REQ-009 AC4, AC8 | Damage a block of a replica, then read and search it | The replica reports `Damaged`; no read returns the damaged record |
| F-3 | REQ-009 AC3 | Damage found while reading | The log names the file and offset, with the message "Damage found, repairing" of UX-002 when another replica exists |
| F-4 | REQ-002 AC11 | Delete half the records of a shard of 1 GiB: spread evenly, and all from some segments | Disk use falls by at least 40% within 1 hour |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Crash simulator (below) and `storage` | Every crash point of the table "A crash between two steps" in DES-005, under both sync policies | Every entry confirmed as durable is there; nothing is there in part; the report fits |
| I-2 | Crash simulator, `storage` and a replica that did not crash | Put, replace and delete between any two steps of a compaction, flush and split. Crash, open, apply the log again | Records and counts equal those of the replica that did not crash |
| I-3 | Crash simulator, split and snapshot | A crash at each step of a split, also one whose second replica exists, and of a snapshot that arrives | `Split` is applied again or keeps the directory as DES-005 says; a broken snapshot leaves nothing |
| I-4 | Failing disk | `Disk` fails each write, sync, rename, deletion, link and opening once, then three times in a row | The table under Failure handling of DES-005 holds for each |
| I-5 | Storage checker | `tools/storage-model/storage_model.py` with the cases `entries`, `views`, `split` and `refill`, and its nine `broken-...` cases | No failure in the four cases; a failure found in every broken case. It runs after every change to flush, compaction, split or refill |
| I-6 | Log checker | `tools/log-model/log_model.py` | No crash taken for damage, and no changed sector missed |
| I-7 | Full disk | A model disk that fills up at every step, then frees space | `DiskFull` where DES-005 says; no damage; work goes on once space returns |

### Crash simulator

The simulator replaces `Disk` with a model in memory that records every write, sync, rename and deletion (DES-005 Testing).

- After each operation it can stop the program. It then builds a disk that could exist at that moment: everything synced, and any part of the rest, by sectors of 512 bytes. A rename without a synced directory may be missing.
- Short runs try every stopping point, with every combination of up to 8 unsynced sectors. Long runs choose at random from a seed, which every failure prints.
- After each stop the shard is opened again. The checks of I-1 apply.

## Security

Disk files and snapshots from other nodes are untrusted until checked (ARCH-001).

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Bad snapshots | One refused snapshot for each check of DES-005: checksums, order and keys, records, counts, and each limit on segments, files, rows and replication state | `CorruptRecordException` before the snapshot takes effect; memory is not taken for a count before it is checked |
| S-2 | Lengths from disk | Lengths and counts in manifest, blocks and log at their largest values | Refused before memory is allocated |
| S-3 | Client data in logs | Damage in files that hold records with marker bytes | Log lines and errors name shard, file and offset, and contain no marker |

## Performance

Budgets of DES-005 (proposed), on the reference machine of REQ-021 with 768 dimensions.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | A group of 1 MiB written and synced in 3 ms at p95 | Puts at 5,000 per second | Within the budget |
| P-2 | `apply` of a new key 20 µs at p95; of a replacement 150 µs on average | 12 segments, `keys` in the cache; then keys from the disk | Within the budgets; 5,000 puts per second sustained |
| P-3 | Pause of `apply` for a flush or compaction 5 ms at p99 | Steady puts with flushes and compactions | Within the budget |
| P-4 | Pause of `apply` during a split 500 ms at p99 | A shard at the split threshold | Within the budget, inside the 1 s of REQ-010 AC3 |
| P-5 | `get` 50 µs at p95 from the cache, 1 ms with two blocks from the disk | Random keys | Within the budgets |
| P-6 | Opening a shard with 1 GiB of unflushed log in 60 s | Reference machine | Within the budget (REQ-009 AC6) |
| P-7 | Checksums and the block cache in a native image | The benchmarks above on the virtual machine and in a native image | Measured, as DES-005 asks; a poor result goes back to DES-005 |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O7 Restart after a crash, for the storage of one node | Kill a node during puts; start it again | Each replica reports `Intact` or `Interrupted`; the node logs a line for each shard recovered, and then "Node ready" |

The cluster part of O7, recovery from other replicas, is in TST-007 and TST-014.

## Test data and environments

- Random entries from fixed seeds; the model `Disk` of the crash simulator.
- A real disk and a virtual machine whose power can be cut, for F-1.
- The reference machine of REQ-021 for the performance cases, and the native image build.
- No real data and no secrets.
