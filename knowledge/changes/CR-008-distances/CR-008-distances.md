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
stage: done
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
  changes: [CR-007, CR-009, CR-010, CR-011, CR-014]
  code: [math/src/main/java/io/artemis/math/Codes.java, math/src/main/java/io/artemis/math/CodesVector.java, math/src/main/java/io/artemis/math/DistanceCheckFailedException.java, math/src/main/java/io/artemis/math/DoubleKernel.java, math/src/main/java/io/artemis/math/Kernel.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/KnownAnswers.java, math/src/main/java/io/artemis/math/Layouts.java, math/src/main/java/io/artemis/math/Magnitude.java, math/src/main/java/io/artemis/math/Metric.java, math/src/main/java/io/artemis/math/PlainKernel.java, math/src/main/java/io/artemis/math/PreparedQuery.java, math/src/main/java/io/artemis/math/Scratch.java, math/src/main/java/io/artemis/math/TopK.java, math/src/main/java/io/artemis/math/VectorSupport.java, math/src/main/resources/io/artemis/math/known-answers.txt, math/build.gradle.kts, settings.gradle.kts, tools/math-kernels/generate.py]
  tests: [math/src/test/java/io/artemis/math/Bench.java, math/src/test/java/io/artemis/math/CodesBenchmark.java, math/src/test/java/io/artemis/math/CodesTest.java, math/src/test/java/io/artemis/math/KernelsBenchmark.java, math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/KernelsWithoutVectorApiTest.java, math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java, math/src/test/java/io/artemis/math/KnownAnswersTest.java, math/src/test/java/io/artemis/math/MagnitudeTest.java, math/src/test/java/io/artemis/math/MetricTest.java, math/src/test/java/io/artemis/math/RecordingLogs.java, math/src/test/java/io/artemis/math/TestData.java, math/src/test/java/io/artemis/math/TopKTest.java, math/src/test/resources/META-INF/services/org.slf4j.spi.SLF4JServiceProvider]
---

## Request

smari, 2026-12-22, after CR-007 merged: "Merged continue", answering the proposal to go on with PLAN-001 step 2, the distances in a new module `math` (DES-003).

## Impact assessment

Step 2 builds DES-003, which is approved, in a new module `math`, and implements the cases of TST-003 that this step can run. No requirement or design changes. If the code shows that DES-003 cannot work as written, the work stops and the change goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `math` (new) | `Metric`, `Magnitude`, `PreparedQuery`, `Kernels` with one kernel for each width and the plain one, the float64 fallback, the known answers and their checks, `Codes` and `TopK` (DES-003) |
| `settings.gradle.kts` | Includes `math` |
| `math/build.gradle.kts` | Java 25, `--add-modules jdk.incubator.vector` for compiling and testing. One library: `org.slf4j:slf4j-api` for logs (DES-011). Tests need JUnit only |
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
| 3 | `Codes`: scales, codes, the histogram for `manhattan`, the whole-number kernels and the estimates | `Codes.java` | U-11 to U-14 | as above |
| 4 | Scores: `PreparedQuery` with its codes, `Kernels.score` and `scoreRows`, with the fallback, cosine kept within −1 to 1, and scores as float64 | `PreparedQuery.java`, `Kernels.java` | U-3, U-5, U-7, U-8, U-17, S-1 | as above |
| 5 | The choice at start and the known answers: 64 pairs whose plain bits the build stores; the check at start and again every 10 minutes, on a clock the caller gives. "Distance check failed" of UX-002 when the plain version differs | `KnownAnswers.java`, `DistanceCheckFailedException.java`, `Kernels.java`; resource `known-answers.txt` | U-15, U-15a to U-15c, U-16, U-18, S-3 | as above, and `gradlew.bat :math:testWithoutVectorApi` |
| 6 | `TopK` with its limit of ties and merges | `TopK.java` | U-10, U-8 (its `TopK` part) | as above |
| 7 | Benchmarks of the budgets, in a task of their own outside `build`, run one at a time, as in CR-007 | `KernelsBenchmark.java`; `performanceTest` in `math/build.gradle.kts` | P-1 to P-3, S-2 (its cost part) | `gradlew.bat :math:performanceTest`, within 3 GB and 6 cores |

**DES-003 rules this step must keep,** named so none is taken loosely:

- **Fallback to float64,** in the same shape: for `dot` and `cosine` when the float32 result is not finite or ‖a‖ · ‖b‖ is below 2⁻¹⁰⁰; for `l2` when the sum of squares is not finite or below 2⁻¹⁰⁰; for `manhattan` only when it is not finite.
- **Order:** distances add 0.0 before comparing, so −0.0 equals 0.0; `TopK` refuses a distance that is not a number.
- **Cosine** divides the float32 dot product by both magnitudes in float64, then keeps the result within −1 to 1; a magnitude of 0 under cosine is refused.
- **Codes:** the scale is the largest absolute component ÷ 127, at least the smallest positive float32 unless all are 0; codes round with ties to even and stay within ±127. The `manhattan` scale is the upper edge of the histogram bucket where the count reaches 99.9%, ÷ 127, and the largest float32 when the edge passes it.
- **Estimates,** each formula of DES-003, with the added component e = √max(0, L² − ‖x‖²) for `dot` between rows.
- **Known answers:** 64 pairs covering all four metrics, every remainder from 0 to 31, and products below the smallest normal float32.

**Choices inside the design** (proposed), for the reviewers. DES-003 names the operations but not all their Java types; they are listed under Outcome, so DES-003's Operations table can be synced at its next change:

- `Kernels` is an object made once at start, not static state. `Kernels.start()` reads the width the processor offers; a package-private factory takes the width, the kernels and the clock as parameters, so U-15 and U-16 run on this machine with any width. It holds the chosen kernel in a `volatile` field; a failed check replaces it with the plain one.
- `math` starts no thread. `Kernels.checkIfDue(nowNanos)` runs the check when 10 minutes have passed; the node calls it from its own scheduler at step 13.
- Until `observability` exists (step 3), `Kernels` gives the name of its kernel and a count of fallbacks through two methods. Step 3 turns them into `artemis_math_kernel` and `artemis_math_fallbacks_total` (DES-011), which TST-003 I-2 checks there.
- A failed plain version throws `DistanceCheckFailedException`, an unchecked exception whose message is UX-002's. The node stops on it at step 13.
- Without `jdk.incubator.vector`, `math` must still load. The kernels that use the Vector API sit in classes of their own, loaded only when the module is there. A test task without the option checks it (U-16).
- Logs go through SLF4J, as DES-011 says. Tests capture them with a recording provider of their own, which needs only `slf4j-api`, to check that no component, code or score is logged (S-3). Logback stays in `observability` alone.
- `scoreRows` takes the offsets of the rows as a `long[]` and their magnitudes as a `double[]`, and writes into a `double[]`.
- The plain kernels copy the stored vector once into a per-thread array, and keep their 32 lanes in per-thread arrays (`Scratch`, about 16 KiB a thread), so a comparison allocates nothing. DES-003 says the lanes stay in registers; that holds for the vector kernels, and the plain ones are 1.6 times faster this way than with 32 local variables.

**Not run at this step:**

- I-1 needs 512-bit hardware and ARM, and so does the 512-bit and ARM part of U-1. U-1 runs all four implementations on this x86 machine, which has 256-bit registers, so the Java virtual machine emulates 512 bits, as the trial did.
- I-2 needs `observability`: PLAN-001 step 3.
- S-2's deadline is `index`'s (DES-004): PLAN-001 step 5. Its cost, a fallback against a normal comparison, is measured here. PLAN-001's table of moved cases has no row for it (Open questions).

**Traces to:** REQ-001 AC4, REQ-004 AC6 and AC10, REQ-005 AC1, AC2, AC4 and AC5, and REQ-021 AC2, through DES-003.

**Risk and rollback.** No other code uses `math` yet. Rolling back removes the module.

## Carried to later steps

- **Step 3** (`observability`) wires `math`: `artemis_math_kernel` and `artemis_math_fallbacks_total` (DES-011) from the two methods of `Kernels`, and runs TST-003 I-2.
- **Step 5** (`index`) runs the deadline part of TST-003 S-2.
- **Step 13** (the node) calls `Kernels.start()` before it opens its ports, stops with "Distance check failed" on `DistanceCheckFailedException`, and calls `Kernels.checkIfDue` from its scheduler.

## Open questions

- ~~(smari) TST-003 P-3, the check at start.~~ Answered by smari on 2026-12-22: "yes". A separate small CR, now CR-009, changes DES-003 and TST-003: 100 ms (proposed) for the check at start in a cold JVM, and 1 ms kept while serving. It opens after this CR merges, since both touch DES-003. Until then the benchmark asserts 1 ms and fails, as measured: 32 ms cold.
- (smari) **PLAN-001's table of moved cases** lacks "TST-003 S-2, its deadline, `index`, step 5". PLAN-001 is approved, so the row waits for smari. Recommended: add it in a small change after this CR.
- ~~(smari) The 512-bit and ARM runs of I-1 and U-1.~~ Answered by smari on 2026-12-22: "yes". The x86 run, with 512 bits emulated, is accepted now; the hardware runs join CR-007's ARM run in one new CR if no such machine or CI exists by PLAN-001 step 4.

DES-003 keeps its own questions: scores as float64, the limit of 2⁻¹⁰⁰, the 64 pairs and their check every 10 minutes, the budgets (proposed), and where the hardware runs happen.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: Logback in `math`'s tests breaks DES-011, where only `observability` uses Logback | DES-011; ADR-015; ARCH-001 | blocking | Fixed, verified in round 2: tests capture logs with a recording provider on `slf4j-api` alone; `math` has one library |
| 1 | intake | requirement-fit | I1-2: `PreparedQuery`'s codes need `Codes`, planned after it | DES-003 Operations; TST-003 U-17 | advisory | Fixed: `Codes` is step 3, scores step 4 |
| 1 | intake | requirement-fit | I1-3: PLAN-001 has no row for S-2's deadline at step 5 | PLAN-001 | advisory | Fixed: an open question for smari |
| 1 | intake | requirement-fit | I1-4, I1-5: nothing carries `checkIfDue` to step 13, or the metrics to step 3 | DES-003; DES-011 | advisory | Fixed: Carried to later steps |
| 1 | intake | requirement-fit | I1-6: DES-003's rules were named only by case | DES-003; TST-003 | advisory | Fixed: the rules are listed in the plan |
| 1 | intake | requirement-fit | I1-7: how U-16 gets its widths | TST-003 U-16 | advisory | Fixed: a factory takes width, kernels and clock |
| 2 | intake | requirement-fit | I2-1, I2-2: `testWithoutVectorApi` in `check` fails while it finds no test; the I1-1 row read "not reviewed" | AGENTS.md Code rules | advisory | Fixed: U-16 is written with the task, before the build first runs it. Round 2 verified I1-1 to I1-7 and passed with no blocking findings, so the CR moves to development |
| 1 | development | all four, one reviewer | D1-1: the tiny pairs could not find a machine that flushes small numbers to zero: their terms vanished at the last step of the tree. A simulated flush changed 0 of 64 pairs | DES-003 Known answers; REQ-004 AC6 | blocking | Fixed, verified in round 2: in pairs 32 to 63, large terms cancel exactly in each lane, then tiny terms decide the sum; `manhattan` pairs are all below the smallest normal. A simulated flushing kernel now fails the check, and the node stops (TST-003 U-18) |
| 1 | development | requirement-fit | D1-2: P-3 at start takes 32 ms in a cold JVM against 1 ms; DES-003's budget cannot hold, and the CR did not say so | DES-003 Performance; TST-003 P-3 | blocking | Open, with smari (Open questions). The benchmark is not weakened |
| 1 | development | reliability | D1-3: a kernel that throws, or cannot load, escaped instead of giving way to the plain one | DES-003 Failure handling | advisory | Fixed: both count as a kernel that differs; a U-15 case |
| 1 | development | architecture-standards | D1-4, D1-5: the CR's line on lanes in locals no longer matched the code; DES-003's Operations table was not synced | DES-003 | advisory | Fixed in the CR; the added classes and signatures are under Outcome for DES-003's next change |
| 1 | development | reliability | D1-6: no tool wrote `known-answers.txt` | DES-003 Known answers | advisory | Fixed: `KnownAnswersWriter` and `gradlew :math:writeKnownAnswers`; U-18 checks the file equals its output |
| 1 | development | reliability, security | D1-7, D1-8: the allocation case covered one kernel and metric; nothing above 4,096 dimensions; U-15a did not warm the code; small test slips; the dimension limit unstated | TST-003 U-1, U-15a, U-17 | advisory | Fixed: allocation for both kernels, every metric and the fallback; a case of 5,000 dimensions; a warm-up; the precondition in `PreparedQuery.of` |
| 2 | development | all four, one reviewer | D2-1: verified D1-1 and D1-3 to D1-8; P-3 is handled as smari's decision, and nothing claims it passes | DES-003; TST-003 P-3 | advisory | No change. Round 2 passed with no blocking findings other than P-3, which waits for smari |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome

**Development,** on branch `cr-008-distances`. PLAN-001 step 2 is built.

| Path | What changed |
|---|---|
| `math` (new) | `Metric`, `Magnitude`, `PreparedQuery`, `Kernels`, `Kernel`, `PlainKernel`, `DoubleKernel`, `Kernel512`, `Kernel256`, `Kernel128`, `KnownAnswers` with `known-answers.txt`, `DistanceCheckFailedException`, `Codes` with `CodesVector`, `TopK` (DES-003) |
| `math` helpers | `Layouts` (the little-endian float), `Scratch` (per-thread arrays of the plain kernels), `VectorSupport` (the width of the registers, loaded only with the Vector API) |
| `tools/math-kernels/generate.py` | Writes the three vector kernels from one template |
| `math/build.gradle.kts` | `testWithoutVectorApi` (in `check`), `performanceTest` (each class in a fresh JVM), `writeKnownAnswers` |
| Links | Code and test paths on REQ-001, REQ-004, REQ-005, REQ-021, DES-003 and TST-003; they stay approved (AGENTS.md) |

**Beyond DES-003's Operations table,** for its next change: `Kernels.start(long)` and a package-private factory taking width, kernels and clock; `checkIfDue`, `kernelName`, `fallbacks`; `Codes.Histogram`, `Codes.estimateDotBetweenRows`; `PreparedQuery.code`, `codeFor`, `codeScale`; `TopK.couldAccept`, `merge`, `result`; `DistanceCheckFailedException`. `TopK` keeps its entries in two sorted sets rather than a heap and a list, with the same result and O(log k).

**Carried to later steps** (above): step 3 wires the two numbers to metrics; step 5 runs S-2's deadline; step 13 calls `Kernels.start`, stops on `DistanceCheckFailedException`, and calls `checkIfDue`.

**Checks, 2026-12-22.**

- `gradlew.bat build` passes: 89 tests, none failing or skipped; 33 in `math`, two of them without the Vector API.
- Four deliberate faults each failed the tests: a reordered step of the tree, the `dot` fallback limit halved, `TopK` dropping a tie, codes rounding half up. A control, the operands of one addition swapped, passed. A simulated kernel that flushes small numbers to zero fails the known answers.
- `gradlew.bat :math:performanceTest`, each class in a fresh JVM, on an Intel i5-13600K under Windows 11:

| Case | Budget | Measured at p95 |
|---|---|---|
| P-1 full vector from memory, 256 bits | 400 ns | 158 ns |
| P-1 full vector in cache | 80 ns | 47 ns |
| P-2 code | 160 ns | 50 ns |
| P-2 plain version | 700 ns | 467 ns |
| P-2 fallback | 2 µs | 1,381 ns |
| S-2 a fallback against a normal comparison, in cache | about 5 to 23 times (DES-003) | 21 times |
| P-3 the check while serving | 1 ms | 39 µs |
| P-3 the choice and check at start, cold | 1 ms | 32 ms: not met; its budget changes in CR-009 |

**CRs raised:** CR-009, the budget of P-3 at start (smari, 2026-12-22).

**Merged and tested, 2026-12-23.** smari merged the branch as pull request #11. On `main` after the merge, `gradlew.bat build` passes: 89 tests, none failing or skipped. P-3 at start stays not met until CR-009 changes its budget. The CR is done; its `status` stays `draft` until smari approves it.
