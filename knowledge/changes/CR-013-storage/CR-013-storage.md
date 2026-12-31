---
id: CR-013
type: change
title: Build storage, with the crash simulator (PLAN-001 step 4)
status: draft
owner: smari
created: 2026-12-31
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: intake
handoff:
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-019, REQ-020, REQ-021]
  decisions: [ADR-003, ADR-004, ADR-016, ADR-020]
  designs: [DES-005]
  ux: []
  test_specs: [TST-005]
  guides: []
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-007]
  code: []
  tests: []
---

## Request

smari, 2026-12-31: "I want you to publish all the PRs till tokens run out. I want you to provide evidence of work. If something fails fix it and run a review round on the proposed fix." The message before it showed storage as the next step of PLAN-001, after CR-012.

## Impact assessment

Step 4 builds DES-005, which is approved, and implements the cases of TST-005. No requirement or design changes. If the code shows that DES-005 cannot work as written, the work stops there and goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `storage` | New: the disk interface, the log, memtables, segments, the block cache, the store of a shard, compaction, splits, snapshots, and `Storage` for the node. `StorageEngine` is removed at the end (DES-005) |
| TST-005 | Its cases are implemented; `links.tests` gets their paths |
| TST-013 F-1, F-2, I-2, I-3 | They use `ShardStore`, so they run at this step (PLAN-001) |
| DES-005, and the requirements it covers | `links.code` gets the code paths |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for each step. The log, segments, manifest and snapshots are a protected area (AGENTS.md), so they enter no lower than Design. Their design and test specification are approved, so this CR adds no design. smari merges its code.

**What does not apply:** no product or pre-development stage, since DES-005 and TST-005 are approved. No UX or guide: only other modules call `storage`. No regression case: this builds new code and fixes no bug.

## Dependencies

None: steps 1 and 3 of PLAN-001 are merged. CR-012 was to come first by smari's choice of order. Its design waits for approval as pull request #17, and nothing here depends on it.

## Implementation plan

The step is built in four parts, each a merge request of its own (proposed), so that each can be reviewed closely. A part that needs an unmerged one branches from it, and names it here.

| Part | What it builds | Cases of TST-005 |
|---|---|---|
| 1. The log | `Disk`, the crash simulator, `ShardLog`, `state` | U-1 to U-6; U-7 and S-1 for the log and `state`; U-8 to U-12a; U-12b for the log; U-27a, U-33; C-1 to C-7, C-18 for `state`, C-20; I-1 and I-6 for the log; I-5; M-1, M-2, M-5, M-8 |
| 2. Files and memory | Block files, the block cache, memtables, their memory | U-7 and S-1 for block files; U-13a, U-26, U-27 to U-27c, U-28, U-29 |
| 3. The store | Manifest, `apply`, views, flush, opening a shard | U-12b to U-18, U-23 to U-25; C-8 to C-10; I-2, I-3, I-8; M-3, M-4, M-6, M-9; TST-013 F-1, F-2, I-2, I-3 |
| 4. The node | Compaction, split, snapshots, `clear`, `Storage`, disk space, the check in the background, metrics | All other cases, and the benchmarks |

**Part 1,** on branch `cr-013-storage`:

| Step | What changes | Files in `storage/src/main/java/io/artemis/storage/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The interface to files, and its version for the real disk | `Disk.java`, `SystemDisk.java` | Used by all | `gradlew.bat :storage:test` |
| 2 | The crash simulator: a model of the disk that keeps what a power loss may leave | `ModelDisk.java` and `CrashRun.java` in the tests | Used by all | as above |
| 3 | The bytes of log files, groups and `state`, and their checks | `LogFormat.java`, `StateFile.java`, `Checksum.java` | U-4, U-5, U-7, S-1, U-33 | as above |
| 4 | Opening a log: interrupted or damaged | `LogScan.java`, `LogReport.java` | U-4 to U-7, U-12b | as above |
| 5 | `ShardLog`: append, sync, both policies, new files, cuts, closing groups, deletion, reading, the last entries in memory | `ShardLog.java`, `LogTail.java`, `LogEntry.java`, `SyncPolicy.java`, `Background.java`, and the errors `Damaged`, `LogFailed`, `DiskFull`, `NoLongerKept`, `UnknownFormat` | U-1 to U-3, U-8 to U-12a, U-27a, C-1 to C-7, C-18, C-20, I-1, I-6 | as above |
| 6 | The mistakes that the simulator must find | A switch only tests can set | M-1, M-2, M-5, M-8 | as above |

**Choices inside the design** (proposed), for the reviewers. DES-005 leaves them open:

- `append` also takes the position of its first entry. A wrong one is then refused (TST-005 U-1), instead of being stored elsewhere than the caller believes.
- The limit of 3 MiB for one group counts the bytes on disk, with headers and tags.
- Every byte of a group's pages that carries no data is zero and is checked, so a flipped bit there is damage too.
- The checksum of a first page stands at the same place in every version. A damaged version number is then damage, and not an unknown version.
- A tag must also fit its place: a group starts at a page, and its sectors follow each other. This finds a page in the wrong place more often than the tag alone.
- After each deleted log file the directory is synced. Otherwise a power loss could bring back an older file without the next one, which looks like a missing file.
- Under `interval`, `append` checks the oldest unsynced write just before it returns, so the write it confirms is covered too.
- The last entries in memory are copies on the Java heap, counted against the log's share.

**Not run in part 1:** F-1 needs Linux and a virtual machine whose power can be cut. U-26 and U-27b on ARM need such a machine. The reference machine for P-1 to P-7 does not exist yet, so part 4 runs them here and reports that.

**Traces to:** the criteria in the coverage table of TST-005; part 1 to REQ-009 AC1 to AC5 and AC7 to AC9, and REQ-015 AC1 for the cache of log entries.

**Risk and rollback.** No other module uses the log yet, so nothing else changes. Rolling back removes the new classes.

## Open questions

- (smari) Confirm the four parts with a merge request each (proposed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
