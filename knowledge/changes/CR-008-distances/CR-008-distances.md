---
id: CR-008
type: change
title: Build the distances and exact top-k (PLAN-001 step 2)
status: draft
owner: smari
created: 2026-12-22
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: intake
handoff:
links:
  requirements: [REQ-001, REQ-004, REQ-005, REQ-021]
  decisions: [ADR-001, ADR-014, ADR-015]
  designs: [DES-003, DES-011]
  ux: [UX-002]
  test_specs: [TST-003]
  guides: []
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-007]
  code: []
  tests: []
---

## Request

smari, 2026-12-22, after CR-007 merged: "Merged continue", answering the proposal to go on with PLAN-001 step 2, the distances in a new module `math` (DES-003).

## Impact assessment

Step 2 builds DES-003, which is approved, in a new module `math`, and implements the cases of TST-003 that this step can run. No requirement or design changes. If the code shows that DES-003 cannot work as written, the work stops and the change goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `math` (new) | `Metric`, `Magnitude`, `PreparedQuery`, `Kernels` with one kernel for each width and the plain one, the float64 fallback, the known answers and their checks, `Codes` and `TopK` (DES-003) |
| `settings.gradle.kts` | Includes `math` |
| `math/build.gradle.kts` | Java 25, `--add-modules jdk.incubator.vector` for compiling and testing, SLF4J for logs (DES-011) |
| TST-003 | Its cases are implemented; `links.tests` gets their paths |
| DES-003, and the requirements it covers | `links.code` gets the code paths |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for each step. `math` is not a protected area. DES-003 and TST-003 are approved, so this CR adds no design.

**What does not apply:** no product or pre-development stage. No UX or guide: `math` has no client or operator surface; its one message, "Distance check failed", is UX-002's. No regression case: this builds new code.

## Dependencies

None: this CR branches from `master`, and step 2 needs no other step (PLAN-001). `observability` comes at step 3, so `math` keeps its two numbers itself until then (Implementation plan).

## Implementation plan

| Step | What changes | Files under `math/src/main/java/io/artemis/math/` | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The module: Gradle, `Metric` with `parse`, `Magnitude.of` | `Metric.java`, `Magnitude.java`; `math/build.gradle.kts`, `settings.gradle.kts` | U-6, U-9 | `gradlew.bat :math:test` |
| 2 | The fixed shape of ADR-014: the plain kernel in 32 lanes, and one kernel for each of 512, 256 and 128 bits. Terms are `mul` then `add`, never `fma`; the tree of lanes is fixed. The plain fallback in float64, in the same shape | `Kernel.java`, `PlainKernel.java`, `Kernel512.java`, `Kernel256.java`, `Kernel128.java`, `DoubleKernel.java` | U-1, U-2, U-4 | as above |
| 3 | Scores: `PreparedQuery`, `Kernels.score` and `scoreRows`, with the fallback where DES-003 says, cosine kept within −1 to 1, and scores as float64 | `PreparedQuery.java`, `Kernels.java` | U-3, U-5, U-7, U-8, U-17, S-1 | as above |
| 4 | The choice at start and the known answers: 64 pairs whose plain bits the build stores; the check at start and again every 10 minutes, on a clock the caller gives. "Distance check failed" of UX-002 when the plain version differs | `KnownAnswers.java`, `DistanceCheckFailedException.java`, `Kernels.java`; resource `known-answers.txt` | U-15, U-15a to U-15c, U-16, U-18, S-3 | as above, and `gradlew.bat :math:testWithoutVectorApi` |
| 5 | `Codes`: scales, codes, the histogram for `manhattan`, the whole-number kernels and the estimates | `Codes.java` | U-11 to U-14 | as above |
| 6 | `TopK` with its limit of ties and merges | `TopK.java` | U-10, U-8 (its `TopK` part) | as above |
| 7 | Benchmarks of the budgets, in a task of their own outside `build`, run one at a time, as in CR-007 | `KernelsBenchmark.java`; `performanceTest` in `math/build.gradle.kts` | P-1 to P-3, S-2 (its cost part) | `gradlew.bat :math:performanceTest`, within 3 GB and 6 cores |

**Choices inside the design** (proposed), for the reviewers. DES-003 names the operations but not all their Java types:

- `Kernels` is an object made once at start by `Kernels.start()`, not static state, so tests can give it other implementations and a clock. It holds the chosen kernel in a `volatile` field; a failed check replaces it with the plain one.
- `math` starts no thread. `Kernels.checkIfDue(nowNanos)` runs the check when 10 minutes have passed; the node calls it from its own scheduler at step 13.
- Until `observability` exists (step 3), `Kernels` gives the name of its kernel and a count of fallbacks through two methods. Step 3 turns them into `artemis_math_kernel` and `artemis_math_fallbacks_total` (DES-011), which TST-003 I-2 checks there.
- A failed plain version throws `DistanceCheckFailedException`, an unchecked exception whose message is UX-002's. The node stops on it at step 13.
- Without `jdk.incubator.vector`, `math` must still load. The kernels that use the Vector API sit in classes of their own, loaded only when the module is there. A test task without the option checks it (U-16).
- Logs go through SLF4J, as DES-011 says. Tests capture them with Logback, test scope only (ADR-015), to check that no component, code or score is logged (S-3).
- `scoreRows` takes the offsets of the rows as a `long[]` and their magnitudes as a `double[]`, and writes into a `double[]`.
- The plain kernels keep their 32 lanes in local variables, not an array, so a comparison allocates nothing (DES-003, Threads and memory).

**Not run at this step:**

- I-1 needs 512-bit hardware and ARM, and so does the 512-bit and ARM part of U-1. U-1 runs all four implementations on this x86 machine, which has 256-bit registers, so the Java virtual machine emulates 512 bits, as the trial did.
- I-2 needs `observability`: PLAN-001 step 3.
- S-2's deadline is `index`'s (DES-004): PLAN-001 step 5. Its cost, a fallback against a normal comparison, is measured here.

**Traces to:** REQ-001 AC4, REQ-004 AC6 and AC10, REQ-005 AC1, AC2, AC4 and AC5, and REQ-021 AC2, through DES-003.

**Risk and rollback.** No other code uses `math` yet. Rolling back removes the module.

## Open questions

- (smari) **The 512-bit and ARM runs of I-1 and U-1.** No such machine is available. Recommended: as for CR-007, accept the x86 run now, with 512 bits emulated, and raise the hardware runs as one new CR, together with CR-007's ARM run, if no such machine or CI exists by PLAN-001 step 4.

DES-003 keeps its own questions: scores as float64, the limit of 2⁻¹⁰⁰, the 64 pairs and their check every 10 minutes, the budgets (proposed), and where the hardware runs happen.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
