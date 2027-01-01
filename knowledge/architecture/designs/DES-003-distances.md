---
id: DES-003
type: design
title: Distances and exact top-k
status: approved
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-001, REQ-004, REQ-005, REQ-021, REQ-026]
  decisions: [ADR-001, ADR-004, ADR-009, ADR-014, ADR-020]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-005, DES-011, DES-013]
  ux: [UX-001, UX-002]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-003]
  changes: [CR-002, CR-004, CR-005, CR-008, CR-009, CR-010, CR-011, CR-012]
  code: [tools/math-trial/MathTrial.java, math/src/main/java/io/artemis/math/Codes.java, math/src/main/java/io/artemis/math/CodesVector.java, math/src/main/java/io/artemis/math/DistanceCheckFailedException.java, math/src/main/java/io/artemis/math/DoubleKernel.java, math/src/main/java/io/artemis/math/Kernel.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/KnownAnswers.java, math/src/main/java/io/artemis/math/Layouts.java, math/src/main/java/io/artemis/math/Magnitude.java, math/src/main/java/io/artemis/math/Metric.java, math/src/main/java/io/artemis/math/PlainKernel.java, math/src/main/java/io/artemis/math/PreparedQuery.java, math/src/main/java/io/artemis/math/Scratch.java, math/src/main/java/io/artemis/math/TopK.java, math/src/main/java/io/artemis/math/VectorSupport.java, math/src/main/resources/io/artemis/math/known-answers.txt, tools/math-kernels/generate.py]
  tests: [math/src/test/java/io/artemis/math/Bench.java, math/src/test/java/io/artemis/math/CodesBenchmark.java, math/src/test/java/io/artemis/math/CodesTest.java, math/src/test/java/io/artemis/math/KernelsBenchmark.java, math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/KernelsWithoutVectorApiTest.java, math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java, math/src/test/java/io/artemis/math/KnownAnswersTest.java, math/src/test/java/io/artemis/math/MagnitudeTest.java, math/src/test/java/io/artemis/math/MetricTest.java, math/src/test/java/io/artemis/math/RecordingLogs.java, math/src/test/java/io/artemis/math/TestData.java, math/src/test/java/io/artemis/math/TopKTest.java, math/src/test/java/io/artemis/math/KernelsMetricsTest.java, math/src/test/java/io/artemis/math/KernelCompilationTest.java, math/src/test/java/io/artemis/math/FirstCompiler.java, math/src/test/java/io/artemis/math/MixedLoad.java, math/src/test/java/io/artemis/math/FreshJvm.java, math/src/test/java/io/artemis/math/MixedLoadBenchmark.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java, math/src/test/java/io/artemis/math/StartInFreshJvm.java, math/src/test/java/io/artemis/math/TinyComponentsBenchmark.java]
---

## Purpose

The `math` module computes how close a stored vector is to a query vector, under the four metrics of v1. It also keeps the best k of many results. It does no I/O, runs no threads of its own, and keeps no state except the implementation it chose at start.

| Criteria | Part of this design |
|---|---|
| REQ-005 AC1, AC2 | Metrics and scores |
| REQ-005 AC4 | Metrics and scores: cosine and vectors of zeros |
| REQ-005 AC5 | The fixed shape, The scaled query of `dot` and `cosine`, Small squares under `l2`, Fallback to double precision, Error bound |
| REQ-004 AC6, AC10 | The fixed shape: the same bits on every node; The scaled query of `dot` and `cosine`; Small squares under `l2`; Exact top-k |
| REQ-021 AC2, AC3 | Performance |
| ADR-014, its consequences | Error bound; Choosing the implementation at start; Performance |

REQ-005 AC3, an unknown metric, is checked in DES-002, and AC6, exact mode, in DES-004. Product quantization, half precision and GPUs are not in v1 (REQ-005, REQ-021 Out of scope).

**Words used here:**

| Word | Meaning |
|---|---|
| Score | The value a client sees: cosine similarity, dot product, Euclidean distance or Manhattan distance (REQ-005 AC2) |
| Distance | A number that is smaller for more similar vectors, for every metric, as in DES-004 |
| Lane | One of 32 running sums of a calculation |
| Code | A copy of a vector with one byte for each component (DES-004) |
| Fallback | Computing a score in float64, when float32 would overflow or lose precision |
| Tiny | So small that a product of two such numbers falls below the smallest normal float32, 2⁻¹²⁶ |

## Design

### Operations

| Operation | Input | Result |
|---|---|---|
| `Metric.parse` | A name, in any case | The metric, or empty when the name is unknown |
| `Magnitude.of` | Vector | Its length in float64, as DES-013 defines it |
| `PreparedQuery.of` | Metric, query vector | The query with its magnitude, a scaled copy for `dot` and `cosine`, and its code for the codes of each file |
| `Kernels.score` | Prepared query, memory segment, offset, stored magnitude | The score, float64 |
| `Kernels.scoreRows` | Prepared query, segment, offsets of rows, their magnitudes, an array for results | One score for each row, written into the array |
| `Codes.scale`, `Codes.encode` | Vector, or a histogram for manhattan | A scale; a code |
| `Codes.dot`, `Codes.manhattan` | Two codes | A whole number |
| `Codes.estimate` | Metric, the whole number, scales and magnitudes | An estimated distance, float64 |
| `TopK` | k, limit of ties | Collects distances with row numbers, merges, and returns the best |

Every operation has expected input only, so none throws a checked exception. A broken precondition is a fault of the caller and throws `IllegalArgumentException` (STD-003 rule 3):

- two vectors of different dimensions;
- a magnitude of 0 under cosine;
- a distance that is not a number, offered to `TopK`.

A read outside the segment throws `IndexOutOfBoundsException`, because every load of the Vector API and the copy of the rest check their bounds. `api` answers each of these with `INTERNAL` and the request id (DES-001).

`math` does not check that components are finite. `query` checks the query vector (DES-002), and `storage` every stored vector (DES-013 `check`).

### Metrics and scores

| Metric | Score | Better | Distance |
|---|---|---|---|
| `cosine` | a·b ÷ (‖a‖ · ‖b‖), kept within −1 to 1 | Higher | −score |
| `dot` | a·b | Higher | −score |
| `l2` | √Σ(aᵢ − bᵢ)² | Lower | score |
| `manhattan` | Σ\|aᵢ − bᵢ\| | Lower | score |

**Scores are float64.** A score from float32 sums is widened, which is exact; a score from the fallback keeps its float64 value. UX-001 and DES-002 carry them as float64, so a score that float32 cannot hold is never infinite.

**Order.** Distances are compared as numbers, so −0.0 equals 0.0; the code adds 0.0 before comparing, which turns −0.0 into 0.0. Equal distances are ordered by key, which the callers do (DES-002, DES-004).

**Cosine and vectors of zeros.** A vector of zeros has no cosine. `query` refuses such a query (DES-002), and `index` skips stored rows whose magnitude is 0 (DES-004). `math` refuses a magnitude of 0 under cosine as a broken precondition.

**Magnitude.** The squares are added in float64, one after the other from component 0, and the square root is taken (DES-013). `math` computes the magnitude of a query by the same rule. Stored magnitudes are read from the record or the segment (DES-005), never computed again.

**Cosine** divides the float32 dot product by the product of both magnitudes, in float64, and then keeps the result within −1 to 1.

### The fixed shape

ADR-014 fixes the order of every addition, so every processor gives the same bits (REQ-004 AC6, AC10).

1. Component i adds its term to lane i mod 32, in order of i.
   - `dot` and `cosine`: the term is a·b, rounded to float32. The code calls `mul` and then `add`, never `fma`.
   - `manhattan`: the term is \|a − b\|, rounded to float32.
   - `l2`: d = a − b is rounded to float32. The lane becomes `fma(d, d, lane)`, so d² + lane is rounded once.
2. Each lane starts at +0.0, and under `l2` at 2⁻¹²⁰ (proposed). See Small squares under `l2`.
3. The lanes are added as a tree. For w = 16, 8, 4, 2 and 1, lane j adds lane j + w, for each j below w. Lane 0 is the result.

There is one implementation for each register width, and the plain one:

| Implementation | Registers | Lanes in each |
|---|---|---|
| 512 bits | 2 | 16 |
| 256 bits | 4 | 8 |
| 128 bits | 8 | 4 |
| Plain Java | none | 32 single values |

Register k of width W holds lanes k·W to k·W + W − 1. What follows the whole groups of 32 depends on the number of components:

- **A multiple of 32.** The steps of the tree that join whole registers run on registers; the others run on single values.
- **With a rest after the last full group of 32.** The registers go to an array of 32 lanes, and the rest of the stored vector is copied to a second array. The rest is added to its lanes one by one, as in the plain version, and the tree runs on the array of lanes.

**No masked loads.** A kernel never loads or stores a vector with a mask. With them, a comparison took 60 to 100 times as long under a mixed load and allocated memory. Without them it did not (CR-011). That the masks are the cause is inferred from those runs.

`tools/math-trial/MathTrial.java bits` compared 90,000 calculations on 2026-12-17. They covered 15 dimensions from 1 to 4,096 and six kinds of data, and every width gave the same bits as the plain version. The processor has 256-bit registers, so the Java virtual machine emulated 512 bits. The test specification repeats the test on 512-bit hardware and on ARM.

### Choosing the implementation at start

`math` takes the widest width that the processor offers (`FloatVector.SPECIES_PREFERRED`), among 512, 256 and 128 bits. A processor with wider registers, such as ARM SVE, gets the 512-bit version.

**Known answers.** The build stores the bits that the plain version gives on 64 fixed pairs of vectors (proposed). The pairs cover all four metrics and every remainder from 0 to 31 after the last full group of 32. Some have products below the smallest normal float32. At start `math` runs the chosen implementation and the plain one on them and compares both with the stored bits. A processor or library that flushes small numbers to zero is found this way, because both versions would differ from the stored bits.

**Again while running.** On a Java virtual machine, the Vector API first runs as plain Java, and only later as compiled code. The check therefore runs again every 10 minutes (proposed), when the compiled code serves; it takes under 1 ms.

| Case | What `math` does |
|---|---|
| The Vector API is missing: a virtual machine without `--add-modules jdk.incubator.vector` | Uses the plain version and logs a warning |
| The chosen implementation differs from the stored bits | Uses the plain version and logs an error |
| The plain version differs from the stored bits | Start-up stops with "Distance check failed" of UX-002. This node would score differently from the others (REQ-004 AC6) |
| A width below 128 bits | Uses the plain version |

A later check that fails acts as at start: the chosen implementation is replaced by the plain one, and a failing plain version stops the node with "Distance check failed".

The metric `artemis_math_kernel` names the choice (DES-011). The check is a sample of 64 pairs, so it finds a faulty processor or runtime, not every possible fault. Every implementation is tested against the plain one in depth before release (Testing). The plain version is only slower.

The build of `node` turns on both options (ADR-014). Only `math` uses `jdk.incubator.vector`.

### The scaled query of `dot` and `cosine`

A product below 2⁻¹²⁶ loses precision, and many of them make a comparison far slower (CR-012; Security, Cost). `PreparedQuery.of` therefore makes a scaled copy of the query, once, so that no product of `dot` or `cosine` is that small:

1. k = 64 − ⌊log₂ ‖q‖⌋. The scaled query then has a magnitude from 2⁶⁴ to below 2⁶⁵. A query of zeros under `dot` keeps k = 0.
2. A component whose absolute value is below 2⁻⁴⁰ · ‖q‖ becomes +0.0.
3. Every other component is multiplied by 2ᵏ in float64 and then narrowed to float32. k runs from −69 to 213, so 2ᵏ itself does not always fit a float32. The result is at least 2²⁴, so it is a normal float32 and exact.

The kernel runs on this copy, and its sum is multiplied by 2⁻ᵏ in float64, which is exact. The fallback, the codes, `l2` and `manhattan` use the query as given.

- **No product is too small.** The smallest is 2²⁴ · 2⁻¹⁴⁹ = 2⁻¹²⁵, with the smallest float32 there is.
- **Overflow depends on the stored vector alone.** No sum can overflow while its magnitude is below 2⁶², about 4.6 × 10¹⁸. Above that a sum may overflow, also where it did not without the scale. Such a score falls back, stays correct, and costs a float32 and a float64 comparison.
- **Ordinary scores keep their bits,** since a power of two changes no rounding. The bits can change in five cases. A component is dropped, a product was too small before, a sum overflowed before, ‖a‖ · ‖b‖ is below 2⁻¹⁰⁰, where float64 was used before, or the stored magnitude is 2⁶² or more. Every node does the same, so every node still gets the same bits (REQ-004 AC6).

A stored component below 2⁻¹²⁶ is itself slow to use, whatever the query. This is accepted: see Security, Cost.

### Small squares under `l2`

A processor is slow when it stores a number below the smallest normal float32, 2⁻¹²⁶. Squares of small differences are such numbers. Two rules keep them out of the registers (CR-012):

- **Fused multiply-add.** The square is added to its lane inside one instruction and is never stored by itself.
- **A start of 2⁻¹²⁰.** Every term is at least 0, so no lane ever falls below its start, and each stays a normal number.

The kernel returns the sum of the lanes with their 32 starts, together 2⁻¹¹⁵. `Kernels` subtracts 2⁻¹¹⁵ in float64 before the fallback is decided. That is exact for the small sums near the limit. For larger ones it rounds, by at most 2⁻⁵³ of the sum. Equal vectors give exactly 2⁻¹¹⁵, hence 0.

A difference that is itself below 2⁻¹²⁶ is still slow to use. It needs components below about 2⁻¹⁰². This is accepted: see Security, Cost.

**The instruction must exist.** `Kernels.start` reads the option `UseFMA` of the virtual machine. When it is off, `math` logs a warning: "This processor has no fused multiply-add: l2 searches are hundreds of times slower" (proposed). CR-012 measured this for the plain version: 214 µs instead of 0.37 µs. The other versions are not measured on such a processor, and may allocate there. Scores stay correct. When the option cannot be read, nothing is logged.

### Fallback to double precision

A float32 sum can overflow, and the small squares of `l2` can lose precision. Then the score is computed in float64, with the same lanes and tree. The fallback keeps multiply, then add for every metric, and its lanes start at 0, also under `l2`. Nothing is subtracted from it. Products and sums of float32 numbers can neither overflow nor underflow in float64: the largest sum is 4,096 × (3.4 × 10³⁸)², about 4.7 × 10⁸⁰.

| Metric | Float64 at once, without float32 | Float64 after float32, when the result is |
|---|---|---|
| `dot`, `cosine` | Never | Not finite, which needs a stored magnitude of 2⁶² or more |
| `l2` | (‖a‖ + ‖b‖)² is below 2⁻¹⁰⁰ (proposed) | Not finite, or a sum of squares, without the starts, below 2⁻¹⁰⁰ (proposed) |
| `manhattan` | Never | Not finite |

(‖a‖ + ‖b‖)² is an upper limit of the sum of squares. When it is that small, the float32 result would be thrown away, so it is not computed.

**Why 2⁻¹⁰⁰.** The rounding errors of a sum are relative to the sum with its starts. At 2⁻¹⁰⁰ the starts add 2⁻¹⁵ of the sum, so they raise its error by at most that share. Below, the share grows, and small squares are lost beside the starts. A difference of two float32 numbers that is that small is exact, so `manhattan` needs no lower limit.

The fallback is rare for embeddings: the trial found none in Gaussian and uniform data. Equal vectors under `l2` always fall back, because their sum is 0. A query equal to many stored rows causes it too. `artemis_math_fallbacks_total` counts every score computed in float64, at once or after float32 (DES-011).

### Error bound

ADR-014 asks this design to show that the rounding error stays below the 1e-5 of REQ-005 AC5. Let u = 2⁻²⁴, and γₖ = k·u ÷ (1 − k·u). This is the bound for sums of Higham, *Accuracy and Stability of Numerical Algorithms*, 2nd edition, section 3.1.

With n components, each lane adds m = ⌈n ÷ 32⌉ terms. Each term passes through at most m + 5 roundings: its own, m − 1 in its lane, and 5 in the tree. The first addition, to +0.0, is exact. Under `l2` a term has no rounding of its own, but m in its lane, since the start is not 0. It has two more, because the rounded difference is squared, so its error counts twice. That makes m + 7.

| Metric | Bound, as REQ-005 AC5 measures it | n = 768 | n = 4,096 |
|---|---|---|---|
| `dot` | γ₍ₘ₊₅₎ · Σ\|aᵢbᵢ\|, which is at most γ₍ₘ₊₅₎ · ‖a‖ · ‖b‖ (Cauchy–Schwarz); relative to ‖a‖ · ‖b‖ | 1.73e-6 | 7.93e-6 |
| `cosine` | The bound of `dot` divided by ‖a‖ · ‖b‖, and one float64 division; absolute | 1.73e-6 | 7.93e-6 |
| `l2` | Every term is at least 0, so the sum has γ₍ₘ₊₇₎, times 1 + 2⁻¹⁵ for the starts. The square root halves it, and is rounded once in float64. Relative | 9.24e-7 | 4.02e-6 |
| `manhattan` | γ₍ₘ₊₅₎, every term at least 0; relative | 1.73e-6 | 7.93e-6 |

The reference adds in float64, in order, with an error below 4,096 × 2⁻⁵³ ≈ 4.5 × 10⁻¹³. The magnitudes add less than 10⁻¹². The fallback has the same shape in float64, so its bound is about 1.5 × 10⁻¹⁴. The components that the scaled query drops have a magnitude of at most √4,096 · 2⁻⁴⁰ · ‖q‖. They add at most 2⁻³⁴, about 5.8 × 10⁻¹¹, to `dot` and `cosine`, which changes no figure in the table. Every bound is therefore below 1e-5 for every dimension up to 4,096 (REQ-001 AC4).

`MathTrial.java error` measured the worst errors on 2026-12-17, with 10,000 pairs at 768 dimensions and 3,000 at 4,096 for each kind of data. The errors of `l2` are those of multiply, then add. With fused multiply-add the worst was 9.28e-8, in a trial of 60,000 other pairs (CR-012):

| Data, 4,096 dimensions | `dot` | `l2` | `manhattan` | `cosine` | Fallbacks |
|---|---|---|---|---|---|
| Gaussian | 1.5e-8 | 9.7e-8 | 1.9e-7 | 1.5e-8 | 0 |
| Uniform from 0 to 1 | 1.3e-7 | 9.4e-8 | 1.7e-7 | 1.3e-7 | 0 |
| Nearly parallel; half of the pairs equal | 2.1e-7 | 1.3e-7 | 0 | 2.1e-7 | Equal pairs under `l2` |
| Exponents from −20 to 20 | 8.6e-17 | 2.8e-15 | 1.6e-7 | 8.3e-17 | 75% |
| Components near 10³⁰ | 2.0e-16 | 6.2e-15 | 1.4e-7 | 2.0e-16 | 75% |
| Components near 10⁻³⁰ | 1.8e-16 | 5.2e-15 | 1.8e-7 | 1.8e-16 | 75% |

The fallbacks are those before the scaled query. A trial of CR-012 on 2026-12-27 compared 60,000 pairs of 1 to 1,200 dimensions with it. All 30,000 Gaussian pairs kept their bits. The other 30,000 were extreme: a random exponent from −140 to 59 for each vector, and components up to 2¹¹⁹ smaller in most of them. The worst error of all was 9.3e-8, relative to ‖a‖ · ‖b‖, without a fallback.

No error passed its bound. Real errors grow about with the square root of n, so they stay far below the bound, which grows with n.

### Codes

DES-004 builds and walks graphs on codes. `math` makes them and compares them:

- **Scale** for `cosine`, `dot` and `l2`: the largest absolute component divided by 127, in float32. A vector of zeros has scale 0. Any other vector gets at least the smallest positive float32, so tiny components still get codes.
- **Code:** each component is divided by the scale in float32 and rounded, with ties to even. The result is kept within −127 to 127. With scale 0, every code is 0.
- **Scale for `manhattan`,** one for each file: a histogram of the absolute components by the top 16 bits of their float32 bits. The sign bit is 0, so 32,768 buckets are used. The scale is the upper edge of the bucket where the count reaches 99.9% (DES-004), divided by 127. An edge above the largest float32 is taken as the largest float32. It takes one pass, and the edge is within 1/128 of the true value.
- **Whole numbers:** Σcᵢdᵢ and Σ\|cᵢ − dᵢ\| in int32. Their largest values, 4,096 × 127² and 4,096 × 254, cannot overflow. Any order gives the same result, so these kernels need no fixed shape.

An estimate only finds candidates; every score that leaves `index` comes from full vectors (DES-004). With C = Σcᵢdᵢ, s the scales and ‖x‖ the magnitudes that the `codes` file holds:

| Metric | Estimated distance, float64 |
|---|---|
| `cosine` | −s_q · s_r · C ÷ (‖q‖ · ‖r‖) |
| `dot`, query against row | −s_q · s_r · C |
| `dot`, row against row in a graph | 2L² − 2(s_a · s_b · C + e_a · e_b), where e = √max(0, L² − ‖x‖²) is the added component of DES-004 |
| `l2` | ‖q‖² + ‖r‖² − 2 · s_q · s_r · C, the square, which keeps the order |
| `manhattan` | s · Σ\|cᵢ − dᵢ\| |

The code of a query follows the same rules. Under `manhattan` it uses the scale of the file.

### Exact top-k

`TopK` keeps the best k distances with their row numbers. It also keeps every entry whose distance equals the k-th, up to a limit of ties (10,000 in DES-004). Past the limit, ties are cut by row number, as DES-004 step 5 says. That is the one case where equal scores are not ordered by key, outside REQ-004 AC6 and AC10; DES-002 names it, and DES-004 asks smari to confirm the limit.

- A heap holds the best k, and a list holds the entries equal to the k-th. When the k-th improves, the list is cleared. Each offer costs O(log k).
- Merging several `TopK` gives the same result as one over all entries, in any order. So the number of tasks and threads never changes a result.
- A distance that is not a number is refused.

### Threads and memory

- `math` has no threads. Its callers run it on the fixed pools for distance calculations (ARCH-001). Every operation is safe from several threads; a `PreparedQuery` never changes, and a `TopK` belongs to one task.
- Stored vectors are read from memory segments, little-endian (ADR-004), from the block cache (ADR-020). A query vector stays a Java array, so no arena is needed.
- Once compiled, a comparison allocates nothing, whatever dimensions, metrics and threads came before it. This is measured for 256 and 128 bits, not for 512. `scoreRows` writes into the caller's array.
- For whole groups of 32 the lanes stay in registers. For a rest, each thread keeps two arrays of its own, one for the lanes and one for the rest. They are allocated once for each thread and never shared, so threads cannot mix their scores.
- The Vector API is fast only when the compiler turns each operation into an instruction. An operation it leaves as a call gives an object, so allocated bytes show a slow kernel. Two tests look for slow kernels (TST-003 U-19, U-20).
- Each metric has three small methods in a kernel: whole groups to the result, whole groups to the array of lanes, and the rest. Java's first compiler gives up on methods that are too large.

### Later: custom metrics

`Metric` is a closed list in v1. REQ-026 adds metrics of a client's own, which ADR-001 does not allow while it forbids loading code at run time (ARCH-001 Later features). Such metrics would have no codes and no graph, so they would run in exact mode only (ADR-009).

## Constraints

- ADR-014: the Vector API, the fixed shape, the plain version, whole numbers for codes, the fallback, and magnitudes in float64.
- ADR-004: little-endian; each shard's search data in a shared arena of its own, which the Vector API reads as any other memory.
- ADR-001: Java 25 on the virtual machine; no code loaded at run time.
- ARCH-001: `math` uses no other module, except `observability`, and runs on its callers' threads.
- STD-003 for code.

## Security

- **Data:** vectors pass through memory only. `math` logs no vector, component, code or score; it logs only its choice at start, a missing fused multiply-add and failed checks.
- **Input:** dimensions and finite components are checked before `math` sees them (DES-002, DES-013). Every load of the Vector API and the copy of the rest check their bounds, so a wrong offset fails instead of reading other memory.
- **Cost:** one comparison reads at most 4,096 components. Callers bound the number of comparisons and check the deadline (DES-004). A client can still make comparisons slow on purpose, in the two ways below. The deadline, the limits of DES-004 and the limits for each credential (DES-001) hold for all of them.

| Way | One comparison at 768 dimensions, fast core | Slow core of the same processor |
|---|---|---|
| Normal, for comparison | 0.14 to 0.15 µs from memory | 0.28 to 0.31 µs |
| A fallback: stored magnitudes of 2⁶² or more under `dot` and `cosine`, which can cause one, huge components under the others, or tiny ones under `l2` | 1.8 µs from memory; after float32 also the time of a normal one | 2.6 µs |
| Components below 2⁻¹²⁶: stored ones under `dot` and `cosine`; stored ones or the query's under `l2` and `manhattan`. Under `l2` also differences below 2⁻¹²⁶ | 2.4 to 2.6 µs in cache under `dot`, `cosine` and `l2`; as a normal one under `manhattan` | 16 to 41 µs in cache |

An exact search over 1 million rows of the last kind takes about 2.5 s of thread time on fast cores, instead of about 0.15 s. It is accepted, because stored rows are kept as they were sent (DES-013). CR-012 measured these on 2026-12-26, 2026-12-27 and 2026-12-31, on an Intel i5-13600K.
- Access checks and audit happen in `api`.

## Failure handling

| Failure | What `math` does | What the caller sees |
|---|---|---|
| Vector API missing, or the comparison at start differs | Uses the plain version | Slower searches and building; the metric and the log say why |
| Overflow, or a sum of squares below 2⁻¹⁰⁰ | Falls back to float64 | Nothing; the score is within the bound |
| A processor without fused multiply-add | Logs a warning at start and computes the same bits in software | Very slow `l2` searches. The deadline ends them, up to about 0.5 s late, since callers check it after each 1,000 comparisons |
| A broken precondition, or a read outside the segment | Throws `IllegalArgumentException` or `IndexOutOfBoundsException` | `INTERNAL` with the request id (DES-001) |

`math` makes no remote calls and waits for nothing, so it needs no timeouts and no retries. Its callers check the deadline after each 1,000 comparisons (DES-004).

## Performance

`MathTrial.java speed` measured one thread of an Intel i5-13600K on 2026-12-17, with a Java virtual machine and 768 dimensions:

| Calculation | 64 rows, in cache | 300,000 rows in order, from memory |
|---|---|---|
| Plain version, 32 lanes | 608 ns | 649 ns |
| Vector API, the 256-bit version | 71 ns | 319 ns |
| Vector API, one version for every width | 89 ns | 346 ns |
| Fallback in float64, plain | 1,642 ns | 1,578 ns |
| Codes, whole numbers | 103 ns | 127 ns |

Reading memory sets the speed: a vector of 768 components is 3 KiB, so 319 ns is 9.6 GB per second. On 256 bits, a version written for the width is 20% faster in cache, so Artemis has one for each width. CR-011 measured 128 bits on the same processor, in cache: 113 to 139 ns at 768 dimensions, and 205 to 214 ns at 799. The 512-bit version is not measured.

Budgets for one comparison at 768 dimensions, or at 799 where a row says so (proposed). Those in cache are for 256 bits; 128 bits is slower and has no budget yet, and 512 bits is to be measured:

| Calculation | Budget |
|---|---|
| Full vector, from memory | 400 ns. DES-004 estimates with the 318 ns that the trials measured |
| Full vector, in cache | 80 ns |
| Full vector, in cache, after a mixed load, 768 dimensions | 120 ns, confirmed by smari on 2026-12-23. CR-011 measured 42 to 83 ns in trials; the kernels of CR-008 took up to 5,400 ns |
| The same, 799 dimensions: with a rest after the last group of 32 | 200 ns, confirmed by smari on 2026-12-23. CR-011 measured 70 to 94 ns in trials, and once 130 ns; the kernels of CR-008 took up to 6,400 ns |
| Code | 160 ns. DES-004 estimates with the 123 ns measured |
| Plain version | 700 ns |
| Fallback | 2 µs, also when the float32 pass is left out |
| `dot` and `cosine`, in cache, tiny components in the query and the row | 80 ns, as for any full vector in cache. CR-012 measured 40 to 44 ns in a trial, and 2,400 to 3,800 ns before |
| `l2`, in cache, a normal magnitude and many components of about 10⁻²⁰ | 80 ns, as for any full vector in cache. CR-012 measured 62 ns in a trial, and 2,400 to 3,100 ns before |
| `Kernels.start` in a cold JVM: reading the width, loading the 64 pairs, the choice and the check | 100 ms (proposed). The first use of the Vector API loads its classes and runs interpreted: CR-008 measured 32 ms for the choice and check, and 7.5 ms to load the pairs. It fits in start-up's 5 s (TST-001 P-2) |
| Comparison while serving, every 10 minutes | 1 ms. CR-008 measured 39 µs |

**Not measured:** ARM, 512-bit hardware, and a fallback that uses the Vector API in float64. CR-003 measured a native image, and ADR-001 no longer uses one.

## Testing

| What | Criteria | How |
|---|---|---|
| The same bits | REQ-004 AC6, AC10; ADR-014 | Each implementation against the plain one: dimensions from 1 to 4,096 with every remainder after 32, six kinds of data. On x86 with 256 and 512 bits and on ARM, on the virtual machine |
| Error bound | REQ-005 AC5 | Against the float64 reference at 1, 768 and 4,096 dimensions, with the six kinds of data of the trial. Each error is below its bound in the table |
| Fallback | REQ-005 AC5 | Both sides of each limit: overflow in a product and in a sum; for `l2` the sum of squares and (‖a‖ + ‖b‖)² just above and below 2⁻¹⁰⁰, and equal vectors |
| Small squares under `l2` | REQ-005 AC5; REQ-004 AC6 | The kernels return the sum with 2⁻¹¹⁵; the same bits in every version with tiny, mixed and nearly equal vectors; a pair worked out by hand that only fused multiply-add gets right; the error bound just above 2⁻¹⁰⁰, with one difference and with many; the warning without the instruction |
| Scaled query | REQ-005 AC5; REQ-004 AC6 | The magnitude, the dropped components and the smallest product at their limits; the same bits as without it for ordinary vectors; stored magnitudes on both sides of 2⁶²; the error bound with extreme ones |
| Scores and order | REQ-005 AC1, AC2 | Each metric on small vectors with scores worked out by hand; better is higher or lower as the table says; −0.0 equals 0.0 |
| Vectors of zeros | REQ-005 AC4 | A magnitude of 0 under cosine is refused |
| Magnitude | DES-013 | `Magnitude.of` gives the same bits as the codec on the same vectors |
| Codes | DES-004 | Ties to even, values kept within ±127; scale 0 for a vector of zeros, the smallest positive float32 for tiny components, and an edge above the largest float32; the histogram against a sorted list, within 1/128; whole numbers against plain loops at their largest values |
| `TopK` | REQ-004 AC6, AC10 | Against sorting all entries: many ties at the k-th place, the limit of ties, and merges in every order |
| Choice at start | ADR-014 | Without the module, and with the chosen implementation made to differ: the plain version, the log and the metric. With the plain version made to differ: start-up stops. The same at a later check, after the code is compiled |
| Names of metrics | REQ-005 AC1; UX-001 | `Metric.parse` in any case; an unknown name gives empty |
| Kernels stay fast | REQ-021 AC2 | The first compiler compiles every kernel, in a virtual machine of its own. After a mixed load a comparison allocates nothing, in a virtual machine of its own for each width |
| Broken preconditions | STD-003 rule 3 | Different dimensions, magnitude 0 under cosine, a distance that is not a number: `IllegalArgumentException`; an offset past the segment: `IndexOutOfBoundsException` |
| Estimates | DES-004 | Each formula of `Codes.estimate`, also the added component of `dot`, against the same distance from vectors whose components are whole multiples of the scale |
| Budgets | REQ-021 AC2, AC3 | The table above, on the virtual machine |

## Open questions

- (smari) Confirm scores as float64 to clients and between nodes (proposed). With float32, a score too large for it would be infinite.
- (smari) Confirm the scaled query: a magnitude of 2⁶⁴, and components below 2⁻⁴⁰ of it dropped (proposed).
- (smari) Confirm that one slow case stays, with the cost above: components, or differences under `l2`, below 2⁻¹²⁶ (proposed).
- (smari) Confirm the start of 2⁻¹²⁰ for `l2`, and a warning, not a refusal, on a processor without fused multiply-add (proposed).
- (smari) Confirm the limit of 2⁻¹⁰⁰ for the fallback under `l2`, the 64 pairs of known answers, and their check every 10 minutes (proposed).
- (smari) Confirm the performance budgets (proposed), among them 100 ms for the comparison at start (CR-009). The two after a mixed load are confirmed (CR-011).
- (smari) Where do the tests run on 512-bit hardware and on ARM? It is related to the open question of ARCH-001 on the reference cluster.
