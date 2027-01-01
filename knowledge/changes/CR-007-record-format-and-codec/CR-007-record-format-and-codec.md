---
id: CR-007
type: change
title: Build the record format and codec (PLAN-001 step 1)
status: draft
owner: smari
created: 2026-12-22
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: done
handoff:
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-005, REQ-009, REQ-019, REQ-022]
  decisions: [ADR-004, ADR-008]
  designs: [DES-013]
  ux: []
  test_specs: [TST-013]
  guides: []
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004, CR-008, CR-013, CR-014]
  code: [storage/src/main/java/io/artemis/storage/RecordCodec.java, storage/src/main/java/io/artemis/storage/RecordView.java, storage/src/main/java/io/artemis/storage/Payload.java, storage/src/main/java/io/artemis/storage/VectorRecord.java, storage/src/main/java/io/artemis/storage/Utf8.java, storage/src/main/java/io/artemis/storage/Key.java, storage/src/main/java/io/artemis/storage/Vector.java, storage/build.gradle.kts]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/RecordViewTest.java, storage/src/test/java/io/artemis/storage/PayloadTest.java, storage/src/test/java/io/artemis/storage/VectorRecordTest.java, storage/src/test/java/io/artemis/storage/RecordCodecBenchmark.java, storage/src/test/resources/io/artemis/storage/records/]
---

## Request

smari, 2026-12-22, after CR-006 merged: "Yes continue with the plan I merged it", answering the proposal to start PLAN-001 step 1, the record format (DES-013). smari lifted the hold on step 1 on 2026-12-22 (CR-004).

## Impact assessment

Step 1 builds DES-013, which is approved, and implements the cases of TST-013 that this step can run. No requirement or design changes. If the code shows that DES-013 cannot work as written, the work stops and the change goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `storage`: `RecordCodec` | Replaced: the two `byte[]` methods give way to `sizeOf`, `encodePut`, `encodeDelete`, `encodeEvent`, `check` and `open` on `MemorySegment` |
| `storage`: `RecordView` | New: a view of one entry in memory the caller owns |
| `storage`: `Payload` | New immutable value type, up to 1,048,576 bytes |
| `storage`: `VectorRecord` | Gains `payload` as an `Optional<Payload>`, and checks the limits of REQ-002 AC7 and REQ-022 AC1 |
| TST-013 | Its cases are implemented; `links.tests` gets their paths |
| DES-013, and the requirements it covers | `links.code` gets the code paths |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for each step. The record format is a protected area (AGENTS.md), so it may enter no lower than Design. Its design, DES-013, and its test specification, TST-013, are approved, so this CR adds no design and enters at development. smari merges its code.

**What does not apply:** no product or pre-development stage, since DES-013 and TST-013 are approved. No UX or guide: the codec has no client or operator surface. No regression case: this builds new code and fixes no bug.

## Dependencies

None: this CR branches from `master`, and step 1 needs no other step (PLAN-001).

## Implementation plan

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | `Payload`; `VectorRecord` with its payload and the limits: dimension 1 to 4,096, at most 64 fields, names up to 128 bytes, values up to 1,024 bytes, text that can be written as UTF-8 | `Payload.java`, `VectorRecord.java` | U-2, U-3 and U-7 (their `VectorRecord` part), U-4, U-4a, U-5, U-6, F-3 | `gradlew.bat :storage:test` |
| 2 | `RecordCodec`: `sizeOf` and the three encoders, with metadata sorted by name as unsigned bytes and the magnitude added in float64 from component 0 | `RecordCodec.java` | U-1 (encoding), U-8 to U-10, U-17 | as above |
| 3 | `RecordCodec.open` and `check` at their two levels (DES-013): `open` checks kind, flags, each size against its limit, and the size against the bytes given, before any part is read; `check` adds finite components, the magnitude, UTF-8, sorted and unique names, zero filler and unused fields, and exact `fieldCount` and `metadataSize`. Each failure is a `CorruptRecordException` naming the rule and the offset, never client bytes. `RecordView` with its accessors, `metadataValue` and `toRecord` | `RecordView.java`, `RecordCodec.java` | U-1, U-3 and U-7 (their `check` part), U-12 to U-16, U-18, S-1 to S-3 | as above |
| 4 | Files of expected bytes, one for each kind, written once and then only read | `storage/src/test/resources/io/artemis/storage/records/` | U-11 | as above |
| 5 | Benchmarks of the budgets, with no new library: times from `System.nanoTime`, and bytes allocated on the heap from the JDK's `com.sun.management.ThreadMXBean.getThreadAllocatedBytes`. A test task of their own, outside `build`, run one at a time. The results go into this CR's Outcome | `RecordCodecBenchmark.java`; a `performanceTest` task in `storage/build.gradle.kts` | P-1 to P-4 | `gradlew.bat :storage:performanceTest`, within 3 GB and 6 cores |

**Choices inside the design** (proposed), for the reviewers. DES-013 names the inputs but not their Java types:

- `encodeEvent` takes the event id as a `Key`, the time in milliseconds as a `long`, and the content as a `Payload`.
- The hash is a `long`, and the target is a `MemorySegment` with an offset.
- Slices returned by `RecordView` are `MemorySegment`s. DES-013 promises 0 bytes on the heap for `open`, `check` and the accessors; the slices rely on the JIT removing them, and P-4 measures it. If P-4 shows more than 0 bytes, the work stops and the change goes back to pre-development, as for any design that cannot work.
- The old test `RecordCodecTest.roundTripsARecord` is replaced by the cases of TST-013.

**Not run at this step:**

- F-1, F-2, I-2 and I-3 need `ShardStore`, so they run at PLAN-001 step 4.
- I-1 needs an ARM machine. U-11 and U-9 run on x86 here; the ARM run waits for CI or an ARM machine, and the report says so.

**Traces to:** REQ-001 AC4, REQ-002 AC1, AC2, AC4, AC6 and AC7, REQ-003 AC1, REQ-005 AC4, REQ-009 AC3, REQ-019 AC2 and REQ-022 AC1, through DES-013.

**Risk and rollback.** No other code uses `RecordCodec` yet, so nothing else changes. Rolling back restores the stub from `master`.

## Open questions

- ~~(smari) The ARM run of I-1, U-9 and U-11.~~ Answered by smari on 2026-12-22: "Yes continue". The x86 run is accepted now; the ARM run becomes a new CR if no ARM machine or CI exists by PLAN-001 step 4.

DES-013 keeps its own questions: the quota counted in encoded bytes, and the budgets (proposed). The benchmarks of P-1 to P-4 give smari the measured numbers.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1 to I1-8: the date; the ARM run of I-1 left without a question; plan step 3 named only `open`'s checks; U-3 and U-7 also test `check`; the 0-byte promise read weaker than DES-013; the Java types not marked proposed; how bytes are counted; "step 4" ambiguous | DES-013; TST-013; PLAN-001 | advisory | Fixed. Round 1 passed with no blocking findings, so the CR moves to development |
| 1 | development | all four, one reviewer: the code against DES-013 | D1-1: `open` refused an event without flag bit 0, a rule DES-013 does not state | DES-013 Layout; AGENTS.md protected areas | advisory | Fixed: the rule is removed, so the code follows DES-013 |
| 1 | development | requirement-fit | D1-2: public API beyond DES-013's table: `sizeOfDelete`, `sizeOfEvent`, the `KIND_*` and size constants, `IllegalStateException` from `toRecord` for other kinds, `IllegalArgumentException` from `open` and `check` for a range outside the memory | DES-013 Java interface | advisory | Listed under Outcome, for DES-013 at its next change |
| 1 | development | requirement-fit, reliability | D1-3 to D1-6: U-12 lacked some refusals for delete and event; U-7 lacked some sequences; flipped bits did not run `toRecord`; S-3 covered one size; `toRecord` did not say what it leaves to `check` | TST-013 U-7, U-12, U-13, S-3 | advisory | Fixed. Round 1 passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome

**Development,** on branch `cr-007-record-format-and-codec`. PLAN-001 step 1 is built.

| Path | What changed |
|---|---|
| `storage/.../RecordCodec.java` | Replaced: `sizeOf`, `encodePut`, `encodeDelete`, `encodeEvent`, `open` and `check` on `MemorySegment` (DES-013) |
| `storage/.../RecordView.java` | New: accessors, `metadataValue`, `toRecord` |
| `storage/.../Payload.java`, `Utf8.java` | New: the payload type; strict UTF-8 counted and checked without objects |
| `storage/.../VectorRecord.java` | `payload` as `Optional<Payload>`; the limits of REQ-002 AC7 and REQ-022 AC1 |
| `storage/.../Key.java`, `Vector.java` | Package-private copies to memory and the magnitude; the empty key's message names size and limit |
| Tests | `RecordCodecTest`, `RecordViewTest`, `PayloadTest`, `VectorRecordTest`; three files of expected bytes written from DES-013 by a separate encoder |
| `storage/build.gradle.kts`, `RecordCodecBenchmark.java` | `performanceTest` runs P-1 to P-4 alone, outside `build` |
| `.gitattributes` | `*.bin` is binary, so the files of expected bytes never change |
| Links | Code and test paths added to REQ-001, REQ-002, REQ-003, REQ-005, REQ-009, REQ-019, REQ-022, DES-013 and TST-013; they stay approved (AGENTS.md) |

**Beyond DES-013's interface table** (D1-2), for its next change: `sizeOfDelete` and `sizeOfEvent`, which encoders of deletes and events need; constants for the kinds and the limits; `toRecord` throws `IllegalStateException` for a delete or an event; `open` and `check` throw `IllegalArgumentException` when the range lies outside the memory, a caller's error rather than damage.

**Checks, 2026-12-22.**

- `gradlew.bat build` passes; 55 tests in `storage`, none skipped.
- Every TST-013 case of this step is implemented: U-1 to U-18 with U-4a, F-3, S-1 to S-3, and P-1 to P-4. F-1, F-2, I-2 and I-3 run at PLAN-001 step 4. I-1 and the x86 half of U-9 and U-11 run here; their ARM half waits (Open questions).
- Three deliberate faults in `RecordCodec` each failed the build: no metadata sorting, no magnitude check, no filler at the end.
- `gradlew.bat :storage:performanceTest`, two runs on an Intel i5-13600K under Windows 11:

| Case | Budget | Measured at p95 |
|---|---|---|
| P-1 `encodePut` | 2 µs | 713 and 865 ns |
| P-2 `check` | 2 µs | 730 and 475 ns |
| P-3 `open` | 100 ns | 26 and 15 ns |
| P-4 heap bytes for `open`, `check`, `encodePut` without metadata | 0 | 0 |
| P-4 heap bytes for `encodePut` with 100 bytes of metadata | 400 | 288 and 328 |

No CRs raised.

**Merged and tested, 2026-12-22.** smari merged the branch as pull request #10. On `main` after the merge, `gradlew.bat build` passes: 56 tests, none failing or skipped. Every case this step runs is implemented, so no gap is raised. The CR is done; its `status` stays `draft` until smari approves it.
