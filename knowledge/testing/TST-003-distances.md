---
id: TST-003
type: test-spec
title: Distances and exact top-k — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-004, REQ-005, REQ-021]
  designs: [DES-003]
  ux: [UX-002]
  changes: [CR-002, CR-004, CR-008, CR-009, CR-010, CR-011, CR-012, CR-014]
  tests: [math/src/test/java/io/artemis/math/Bench.java, math/src/test/java/io/artemis/math/CodesBenchmark.java, math/src/test/java/io/artemis/math/CodesTest.java, math/src/test/java/io/artemis/math/KernelsBenchmark.java, math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/KernelsWithoutVectorApiTest.java, math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java, math/src/test/java/io/artemis/math/KnownAnswersTest.java, math/src/test/java/io/artemis/math/MagnitudeTest.java, math/src/test/java/io/artemis/math/MetricTest.java, math/src/test/java/io/artemis/math/RecordingLogs.java, math/src/test/java/io/artemis/math/TestData.java, math/src/test/java/io/artemis/math/TopKTest.java, math/src/test/java/io/artemis/math/KernelsMetricsTest.java, math/src/test/java/io/artemis/math/KernelCompilationTest.java, math/src/test/java/io/artemis/math/FirstCompiler.java, math/src/test/java/io/artemis/math/MixedLoad.java, math/src/test/java/io/artemis/math/FreshJvm.java, math/src/test/java/io/artemis/math/MixedLoadBenchmark.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java, math/src/test/java/io/artemis/math/StartInFreshJvm.java, math/src/test/java/io/artemis/math/TinyComponentsBenchmark.java]
---

## Scope

The `math` module of DES-003: the four metrics, the fixed shape of ADR-014 in each register width, the fallback to float64, the known answers at start, codes and their estimates, and `TopK`. `tools/math-trial/MathTrial.java` is the trial these cases grow from; the cases run against the real module.

Searches that use `math` are in TST-004 and TST-002.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-004 AC6 | U-1, U-10, U-21, U-22, I-1 |
| REQ-004 AC10 | U-1, U-10, I-1 |
| REQ-005 AC1 | U-5, U-6 |
| REQ-005 AC2 | U-5 |
| REQ-005 AC4 | U-7 |
| REQ-005 AC5 | U-2, U-3, U-4, U-21, U-22, I-1 |
| REQ-021 AC2 | P-1, P-2, P-4, P-5, U-19, U-20 |
| REQ-001 AC4 | U-1, U-2, at 4,096 dimensions |
| REQ-021 AC3 | Not tested here: the write rate is tested in TST-005 P-1 and P-2, TST-007 P-1, and TST-004 P-8 and I-7 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Each implementation: 512, 256 and 128 bits, and plain | Every metric, dimensions 1 to 4,096 with every remainder after 32, six kinds of data of the trial | Every implementation gives the bits of the plain one |
| U-2 | Error bound | Every metric at 1, 768 and 4,096 dimensions, against the float64 reference, with the six kinds of data; each error measured as REQ-005 AC5 says: relative to ‖a‖ · ‖b‖ for `dot`, absolute for `cosine`, relative for `l2` and `manhattan` | Each error is below its bound in the table of DES-003, and below 1e-5 |
| U-3 | Fallback limits | Overflow in a product and in a sum; for `l2`, the sum of squares just above and below 2⁻¹⁰⁰, with two vectors of a normal magnitude that differ a little, so that (‖a‖ + ‖b‖)² is far above; (‖a‖ + ‖b‖)² just above and below 2⁻¹⁰⁰; and equal vectors; `dot` and `cosine` with components of about 10⁻²⁰ and 10⁻⁴⁰ | The fallback runs exactly where DES-003 says, and never for tiny components under `dot` and `cosine`; `l2` calls the kernel in the first of these pairs, and not where (‖a‖ + ‖b‖)² is below the limit; every score is finite and within its bound; `artemis_math_fallbacks_total` counts each |
| U-4 | Fallback shape | Inputs that fall back, on every implementation | The same float64 bits everywhere |
| U-5 | Scores and order | Each metric on small vectors with scores worked out by hand | The scores; higher is better for `cosine` and `dot`, lower for `l2` and `manhattan`; −0.0 equals 0.0 |
| U-6 | `Metric.parse` | Each name in lower, upper and mixed case; an unknown name | The metric; empty for the unknown name |
| U-7 | Vectors of zeros | A magnitude of 0 under cosine | `IllegalArgumentException` |
| U-8 | Broken preconditions | Different dimensions; a distance that is not a number given to `TopK`; an offset past the segment | `IllegalArgumentException`, and `IndexOutOfBoundsException` for the offset |
| U-9 | `Magnitude.of` | The vectors of TST-013 U-9 | The same bits as the codec |
| U-10 | `TopK` | Against sorting all entries: many ties at the k-th place, the limit of 10,000 ties, and merges of tasks in every order | The same set and order; past the limit, ties are cut by row number |
| U-11 | `Codes.scale`, `Codes.encode` | Ties to even; values past ±127; a vector of zeros; tiny components; an edge above the largest float32 for `manhattan` | As DES-003 says: scale 0, the smallest positive float32, and the largest float32 |
| U-12 | Manhattan histogram | The scale against a sorted list of all components | Within 1/128 of the 99.9% value |
| U-13 | `Codes.dot`, `Codes.manhattan` | Codes at ±127 and 4,096 dimensions, against plain loops | Equal; no overflow |
| U-14 | `Codes.estimate` | Each formula, also the added component of `dot`, on vectors whose components are whole multiples of the scale | Equal to the distance from the full vectors |
| U-15 | Known answers at start | The chosen implementation made to differ; the plain one made to differ | The plain version with an error log and the metric; a stop with "Distance check failed" of UX-002 |
| U-15a | The check while running | A settable clock: the check at 10 and 20 minutes, after the code is compiled, with the chosen implementation made to differ | The check runs every 10 minutes; at the failure the node switches to the plain version |
| U-15b | Several threads, and switching under load | 16 threads score, each its own vectors, with each metric, at 768, 799 and 7 dimensions. They do so with each width, and while the implementation is replaced | Every score has the bits of the plain version; no mixed or partial result |
| U-15c | The plain version fails while running | The same, with the plain version made to differ after the switch | The node stops with "Distance check failed" |
| U-16 | Choice at start | Without `jdk.incubator.vector`; registers below 128 bits; of 128, 256 and 512 bits; wider ones | The plain version with a warning; the plain version; otherwise the widest version up to 512 bits |
| U-17 | `PreparedQuery.of`, `Kernels.scoreRows` | Offsets of many rows in one segment; a results array; cosine of equal and opposite vectors; a query under `manhattan` against two files | One score for each row, equal to `score` for that row; cosine kept within −1 to 1; the query's code uses each file's scale. That a comparison allocates nothing is U-20 |
| U-18 | The pairs of known answers | The 64 stored pairs | They cover all four metrics, every remainder from 0 to 31, and products below the smallest normal float32 |
| U-19 | The first compiler | A JVM of its own with `-XX:TieredStopAtLevel=3 -Xbatch -XX:+PrintCompilation` calls each of these 1,000 times at 799 dimensions, then at 768. The order matters: with 768 first, the kernels of CR-008 are compiled before a rest was seen, and the fault does not show. The methods are `dot`, `squaredL2` and `manhattan` of `Kernel512`, `Kernel256`, `Kernel128` and `PlainKernel`, the fallback, and `Codes.dot` and `Codes.manhattan`. The test reads the list that the JVM prints | Each method called is on the list as compiled, and no method of `io.artemis.math` as skipped |
| U-20 | Kernels under a mixed load | A JVM of its own with 6 processors (`-XX:ActiveProcessorCount=6`) for each width the processor has, and for the plain version. Six rows at each dimension from 1 to 96, with each metric. Then 5 threads for 2 s; each turn takes a random metric and dimension and makes 20 calls of 8 rows. The dimensions are 1, 7, 33, 64, 96, 128, 384, 768, 799, 1,536, 3,072 and 4,096. Then, on one thread, each metric at 768 and 799 dimensions, with normal, tiny (about 10⁻³⁰) and huge (about 5 × 10³⁷) components, 4,000 calls of 64 rows to settle and 500 counted | Allocated bytes divided by comparisons is 0, in whole numbers, for each metric and dimension. The fallback runs for `l2` with tiny components, and for every metric with huge ones |
| U-21 | The scaled query | Queries with magnitudes from the smallest float32 to the largest; components just above and below 2⁻⁴⁰ of the magnitude; a query of zeros under `dot`; the smallest float32 as stored component. A normal query against stored magnitudes just below 2⁶², and against components of about 10²¹. Then random pairs on every implementation: ordinary ones, and ones with exponents from −140 to 60. A pair is ordinary when no component is dropped, no unscaled product except 0 has an absolute value below 2⁻¹²⁶, the unscaled float32 sum is finite, and the stored magnitude is below 2⁶² | The scaled magnitude is from 2⁶⁴ to below 2⁶⁵; components below the limit are +0.0, the others exact; no product is below 2⁻¹²⁶, except 0. Just below 2⁶² nothing falls back; at 10²¹ the score falls back. Ordinary pairs have the bits of the kernel on the unscaled query. Every score is within its bound, with the same bits on every implementation |
| U-22 | Small squares under `l2` | Each implementation, at 1, 31, 768, 799 and 4,096 dimensions. Equal vectors. One normal component and the rest about 10⁻²⁰, 10⁻³⁰ and 10⁻⁴⁰. Nearly equal vectors. A single difference whose square is just above 2⁻¹⁰⁰, and 4,096 equal differences whose squares add up to just above it. A pair worked out by hand, at 33 and at 64 dimensions: component 0 differs by 2⁻¹², component 32 by 1 + 2⁻¹², the others are 0. Then 10,000 random pairs with exponents from −140 to 60. `Kernels.start` in a JVM of its own with `-XX:-UseFMA`, and in one without that option | The kernel returns exactly 2⁻¹¹⁵ for equal vectors, and their score is 0. The pair by hand gives 1 + 2⁻¹¹ + 2⁻²³; multiply, then add would give 1 + 2⁻¹¹. Every implementation has the bits of the plain one. Every score is within its bound against the float64 reference. The warning of DES-003 is logged only with `-XX:-UseFMA` |

## Functional

Not applicable: `math` has no request of its own. Its criteria are checked through its interface in Unit, and through searches in TST-004 and TST-002.

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `math` on x86 with 256 and 512 bits, and on ARM, on the Java virtual machine | U-1, U-2 and U-15 from the same seeds | The same bits everywhere |
| I-2 | `math` and `observability` | The kernel in use, and fallbacks | `artemis_math_kernel` names the width; `artemis_math_fallbacks_total` counts (DES-011) |

## Security

`math` reads vectors that other modules checked; it holds no secret and crosses no boundary.

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Reads outside memory | Offsets and lengths past the end of a segment; a row of 799 components with only 768 inside it, for each width | `IndexOutOfBoundsException`; nothing outside is read |
| S-2 | Cost of slow comparisons | Each way that DES-003 names under Cost, against 1 million rows in exact mode | The deadline still ends each search (DES-004); the time for each row is recorded |
| S-3 | Data in logs | Every log line of `math` during the cases above | Only the choice at start, the warning of U-22 and failed checks; no component, code or score |

## Performance

Budgets of DES-003 (proposed), one thread, 768 dimensions unless a case names another.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | A full vector from memory in 400 ns; in cache in 80 ns | 300,000 rows in order; 64 rows in cache. Measured as the paragraph below says | Within the budgets, on the virtual machine |
| P-2 | A code in 160 ns; the plain version in 700 ns; a fallback in 2 µs | 64 rows in cache, measured as P-1. The fallback once after float32, with huge components under `dot`, and once at once, with components of about 10⁻²⁰ under `l2` | Within the budgets |
| P-3 | The check of known answers: `Kernels.start` within 100 ms in a cold JVM, with the width, the pairs, the choice and the check; each later check within 1 ms | At start: one `Kernels.start` timed whole, in a fresh JVM. While serving: 2,000 checks to warm up, then the 95th percentile of 200 checks | Within each budget |
| P-4 | A full vector in cache after the mixed load of U-20: 120 ns at 768 dimensions, 200 ns at 799 | The mixed load, then 64 rows in cache, one thread, a JVM with 6 processors (`-XX:ActiveProcessorCount=6`) for each dimension. For each metric 32,000 calls of 64 rows to settle, then five rounds of 200 samples of 640 comparisons. The result is the median of the 95th percentiles of the five rounds; 256 bits; other widths are recorded without a budget | Within the budget for each metric |
| P-5 | Tiny components in cache: 80 ns under `dot`, `cosine` and `l2` | 64 rows and a query. The rows and the query all have one normal component and the rest about 10⁻²⁰, then all components about 10⁻²⁰. Under `l2` only the first, since the second goes to float64 at once (P-2). Measured as P-1; 256 bits. `dot` with stored components of about 10⁻⁴⁰, and `l2` with a normal component and the rest about 10⁻⁴⁰ in both, are recorded | Within the budget for each metric |

**How P-1, P-2 and P-5 measure.** Each measurement makes 2,048,000 comparisons to settle, then five rounds of 200 samples of 640 comparisons. The result is the median of the 95th percentiles of the five rounds, as in P-4. One short slow phase of the process then does not decide it (CR-012).

A poor result reopens ADR-014.

## Use cases

Not applicable: no user or operator acts on `math` directly. The one message it causes, "Distance check failed", is checked in U-15.

## Test data and environments

- Random vectors from fixed seeds in the six kinds of the trial; the 64 pairs of known answers kept in the build.
- An x86 machine with 512-bit registers and an ARM machine for I-1 (DES-003 Open questions asks where).
- No real data and no secrets.
