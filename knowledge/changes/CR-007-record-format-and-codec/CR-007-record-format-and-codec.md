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
stage: development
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
  changes: [CR-004]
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

- (smari) **The ARM run of I-1, U-9 and U-11.** TST-013 runs I-1 at this step, but no ARM machine is available. Recommended: accept the x86 run now, and raise the ARM run as a new CR if no ARM machine or CI appears by PLAN-001 step 4.

DES-013 keeps its own questions: the quota counted in encoded bytes, and the budgets (proposed). The benchmarks of P-1 to P-4 give smari the measured numbers.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1 to I1-8: the date; the ARM run of I-1 left without a question; plan step 3 named only `open`'s checks; U-3 and U-7 also test `check`; the 0-byte promise read weaker than DES-013; the Java types not marked proposed; how bytes are counted; "step 4" ambiguous | DES-013; TST-013; PLAN-001 | advisory | Fixed. Round 1 passed with no blocking findings, so the CR moves to development |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
