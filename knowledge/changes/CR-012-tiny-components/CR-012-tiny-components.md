---
id: CR-012
type: change
title: Keep comparisons of extremely small components fast, and steady P-1 and P-2
status: draft
owner: smari
created: 2026-12-27
requested_by: smari
pipeline: PIPE-001
entry_stage: pre-development
entry_step: architecture
stage: done
handoff:
links:
  requirements: [REQ-004, REQ-005, REQ-021]
  decisions: [ADR-014]
  designs: [DES-003, DES-011]
  ux: []
  test_specs: [TST-003]
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-011]
  code: [math/src/main/java/io/artemis/math/DoubleKernel.java, math/src/main/java/io/artemis/math/Kernel.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/KnownAnswers.java, math/src/main/java/io/artemis/math/PlainKernel.java, math/src/main/java/io/artemis/math/PreparedQuery.java, math/src/main/java/io/artemis/math/Scratch.java, math/src/main/resources/io/artemis/math/known-answers.txt, observability/src/main/java/io/artemis/observability/MetricCatalogue.java, tools/math-kernels/generate.py]
  tests: [math/src/test/java/io/artemis/math/Bench.java, math/src/test/java/io/artemis/math/CodesBenchmark.java, math/src/test/java/io/artemis/math/KernelCompilationTest.java, math/src/test/java/io/artemis/math/KernelsBenchmark.java, math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/KnownAnswersTest.java, math/src/test/java/io/artemis/math/MixedLoad.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java, math/src/test/java/io/artemis/math/StartInFreshJvm.java, math/src/test/java/io/artemis/math/TestData.java, math/src/test/java/io/artemis/math/TinyComponentsBenchmark.java]
---

## Request

On 2026-12-26 an agent asked: "do you want me to open CR-012 for the slow comparisons of tiny numbers and the five-round P-1 and P-2, before step 4 (storage)?" smari answered on 2026-12-27: "Merged continue". Both points were found in CR-011.

On 2026-12-31 smari asked whether the computation itself can be made faster. An agent proposed a faster `l2`, which changes ADR-014. smari answered: "I approve the faster l2. Run the review and continue with the dev".

## Impact assessment

**What goes wrong.** When many components are extremely small, a comparison takes 17 to 70 times as long as a normal one of the same metric and run on a fast core. On a slow core it is 220 to 260 times. DES-003 allows 2 µs for a fallback, and its Cost line builds on about 1.6 µs. The cost is higher than both.

**Why.** Two small numbers can have a product too small for a normal float32, below about 1.2 × 10⁻³⁸. The processor handles such products slowly. A sum of squares under `l2` is affected in the same way, through small differences.

**Measured** on 2026-12-26, on an Intel i5-13600K under Windows 11, bound to its fast or its slow cores. A probe outside the repository called `Kernels.score` with the 256-bit kernel at 768 dimensions. It scored one pair of vectors in cache, 12,000 times to settle, and took the median of 40 samples of 50 comparisons. There were 4 processes on fast cores, 2 of them not bound, and 2 on slow ones. The times are for `dot`, `cosine` and `l2`, in µs. CR-011 has the same table without these conditions (Outcome):

| Vectors | Counted as a fallback | Fast core | Slow core |
|---|---|---|---|
| Normal | no | 0.06 to 0.15 | 0.14 to 0.15 |
| All components about 10⁻²⁰, in both | yes | 3.7 to 4.9 | 35 to 36 |
| One normal component, the rest about 10⁻²⁰, in both | **no** | 2.4 to 3.3 | 33 to 34 |
| The float64 version alone, for any of them | | 1.2 to 1.8 | 1.5 to 2.1, once 3.1 |

Two smaller facts from the same runs, recorded only here:

- A normal stored vector with a query of 10⁻²⁰ was not slow, since the products are large enough. With a query of 10⁻⁴⁰, `dot` and `cosine` took 2.5 to 3.3 µs on fast cores and 34 µs on slow ones. In both cases one component of the query was normal.
- `manhattan` multiplies nothing. It was slow only for components near 10⁻⁴⁰, and only on slow cores, with 16 to 36 µs. `l2` with a query of 10⁻⁴⁰ and normal rows was slow only there too, with 16 to 17 µs.

**Who meets it.** Normal embeddings do not. A client can cause it on purpose, with tiny vectors it stored or with a tiny query. An exact search of 1 million such rows would take about 4 to 5 s of thread time on fast cores, estimated from the times in cache. DES-003 says 1.6 s. The deadline still ends such a search (DES-004).

**The aim:** every score within the 2 µs that DES-003 allows a fallback, on a fast core in cache at 768 dimensions (proposed). Where the design cannot reach it at no cost for normal vectors, it says so and states the cost. Slow cores are measured and recorded, without a budget (proposed).

**What the design must settle:**

1. **When a score goes to float64 at once.** For `dot` and `cosine` both magnitudes are known before the comparison, so the slow float32 pass can be left out. For `l2` the two magnitudes give an upper limit of the sum, which can serve the same way. This covers the second row of the table.
2. **Vectors of a normal magnitude with many tiny components,** the third row. It also covers such a query against normal stored rows, as with 10⁻⁴⁰ above. The magnitude does not show them. The design compares ways to find them that cost nothing for normal vectors, and may also accept this case and state its cost.
3. **What `artemis_math_fallbacks_total` counts** when the float32 pass is left out.
4. **`manhattan`** with components near 10⁻⁴⁰: whether it is handled, or accepted with its cost stated.
5. **The cost** that DES-003 states for a client that causes this on purpose.
6. **P-1 and P-2:** how they are measured, so that a short slow phase does not decide them. The next paragraph says why.

**What the design settled,** by trials outside the repository on 2026-12-27:

| Point | Answer | In cache, fast core | Slow core |
|---|---|---|---|
| 1 and 2, `dot` and `cosine` | The query is scaled by a power of two, and its components below 2⁻⁴⁰ of its magnitude are dropped. No product is then too small, and no float64 is needed while the stored magnitude is below 2⁶² | 2.4 to 3.8 µs before; 40 to 44 ns now | 34 to 35 µs before; 0.10 to 0.11 µs now |
| 1, `l2`, both vectors tiny | Float64 at once, by the upper limit (‖a‖ + ‖b‖)² | 4.1 to 4.9 µs before; about 1.7 µs now | 36 µs before; about 2.1 µs now |
| 2, `l2`, a normal magnitude | Fused multiply-add, and lanes that start at 2⁻¹²⁰. At first this case was accepted, because only a further multiplication was considered. Changed on 2026-12-31 | 2.4 to 3.1 µs before; 48 to 62 ns now | 33 to 37 µs before; 0.10 µs now |
| 2, components below 2⁻¹²⁶, stored ones or under `l2` differences | Accepted: only marking or changing stored rows would help | 2.4 to 2.6 µs | 16 to 41 µs |
| 3, the counter | Counts every score computed in float64. Its text changes | | |
| 4, `manhattan` | Accepted: slow only on slow cores | as normal | 16 to 36 µs |
| 6, P-1 and P-2 | 2,048,000 comparisons to settle, then the median of five rounds. In 16 processes with that, P-1 in cache was 53 to 60 ns and the plain version 401 to 451 ns | | |

**From memory,** on 2026-12-27, for the Cost table of DES-003. The probe scanned 100,000 rows of 768 dimensions in order, three times, and took the third scan. It ran once on each kind of core, on the same machine, in ns for each comparison:

| Rows and query | `dot` before | `l2` before | Float64 under `l2` |
|---|---|---|---|
| Normal | 135; slow core 283 | 146; 314 | 1,835; 2,623 |
| All about 10⁻²⁰ | 3,869; 41,767 | 4,431; 41,892 | 1,817; 2,558 |
| One normal component, the rest about 10⁻²⁰ | 2,626; 39,308 | 2,562; 38,405 | 1,840; 2,656 |

**The trial of the bits and the error,** on 2026-12-27, compared the 256-bit kernel on the scaled query with the unscaled one and with a float64 reference. It took 60,000 random pairs of 1 to 1,200 dimensions:

- 30,000 Gaussian pairs: every score had the same bits.
- 30,000 extreme pairs: a random exponent from −140 to 59 for each vector, and components up to 2¹¹⁹ smaller in most of them. The worst error of all pairs was 9.31 × 10⁻⁸ of ‖a‖ · ‖b‖. No sum overflowed.
- Stored components of about 10¹⁸ in all 768 dimensions did not fall back. The first review showed that components of about 10²¹ do, with a normal query. Without the scale they do not.

**The trial of the faster `l2`,** on 2026-12-31, on the same machine. A copy of `main` outside the repository got the change in its generator, its plain version and `Kernels`. One process for each version, 768 dimensions, the median of five rounds of 40 samples of 128 comparisons over 64 rows:

| Vectors, in cache | 256 bits, before → now | 128 bits | Plain | 256 bits, slow core |
|---|---|---|---|---|
| Normal | 48 → 45 ns | 122 → 116 | 399 → 371 | 109 → 99 |
| One normal component, the rest about 10⁻²⁰ | 2,430 → 62 | 4,787 → 95 | 19,156 → 370 | 36,643 → 98 |
| The same with 10⁻³⁰ | 48 → 48 | 102 → 162 | 433 → 373 | 17,277 → 98 |
| The same with 10⁻⁴⁰ | 48 → 2,409 | 101 → 4,797 | 513 → 19,398 | 36,773 → 37,789 |

- **From memory,** 100,000 rows, the median of five scans. Normal: 146 → 153 ns on a fast core, and 311 → 313 on a slow one. With 10⁻²⁰: 2,673 → 133 and 41,083 → 313.
- **At 799 dimensions,** with a rest: normal 68 → 72 ns, and 2,675 → 133 with 10⁻²⁰, at 256 bits on a fast core.
- **At 128 bits** the row of 10⁻³⁰ was slower than before, 162 instead of 102 ns. At 799 dimensions it was not, 115 instead of 121. It was measured once.
- **One case is worse now:** components about 10⁻⁴⁰ in both vectors on fast cores. The product of two such numbers was 0, which is fast. Now the number itself is an input of the instruction. `dot` has had this cost all along.
- **Bits and error.** 60,000 random pairs of 1 to 1,200 dimensions, and of 4,096, half of them with exponents from −140 to 59. The versions for 256 and 128 bits had the bits of the plain one for every pair. The worst relative error of a score that stayed in float32 was 9.28 × 10⁻⁸.
- **The tests of `math`** passed on the copy, all 34, with new known answers for `l2`. Among them are U-1, U-2, U-19 and U-20.
- **Without the instruction** (`-XX:-UseFMA`), the plain version took 214 µs for a normal pair, and up to 460 µs for tiny ones. At 256 bits a vector of 768 components stayed fast, at 66 to 163 ns. So the option may not show what a processor without the instruction does there.
- **Not measured:** 512 bits and ARM.

So the aim is reached except in the one accepted case on fast cores, which takes up to about 2.6 µs instead of 2.

**The benchmarks.** P-1 in cache missed its 80 ns in 4 of 8 runs on 2026-12-26, and the plain version in P-2 its 700 ns in 6 of 8. The machine was quiet. Each takes one 95th percentile, which can fall into a short slow phase of the process. Every process came back to its normal speed when it was measured on. P-4 had the same fault and now takes the median of five rounds. Five rounds alone would still miss for 1 of 8 processes in P-1, so the design also looks at the time to settle.

| Item | What changes |
|---|---|
| DES-003 | Two new sections, The scaled query and Small squares under `l2`. The fixed shape: the term and the start of `l2`. Fallback to double precision: when a score goes to float64 at once. Error bound; Security, Cost; Performance: the cost of tiny components |
| TST-003 | U-3, which scores go to float64, and U-21, the scaled query. U-20: huge components too, since tiny ones no longer fall back under `dot` and `cosine`. U-22, small squares under `l2`. S-2: each slow way, not "about five times". P-5, the time of tiny components. P-1 and P-2: five rounds. U-4 is checked, unchanged |
| DES-011 | The text of `artemis_math_fallbacks_total`: "computed in float64 instead of float32", since the first pass can be left out |
| `Kernel`, the generated kernels, `PlainKernel` and `known-answers.txt` | At development: the faster `l2` |
| `Kernels` and `PreparedQuery`; tests and benchmarks of `math` | At development, by a plan written at design |
| `MetricCatalogue` in `observability` | The same text as in DES-011, which `/metrics` shows |
| ADR-014 | Changed: `l2` uses fused multiply-add, so the processor must have it. Unchanged: a result too low to be precise is computed in float64 |
| REQ-004, REQ-005 | Checked, unchanged: the same results on every node (REQ-004 AC6, AC10), within the same error (REQ-005 AC5). The bits of a score change only where a component of the query is dropped, where a product was too small or a sum overflowed before, where ‖a‖ · ‖b‖ is below 2⁻¹⁰⁰ and float64 was used before, or where the stored magnitude is 2⁶² or more. Under `l2` they change for any pair, in the last places, since fewer roundings are made. No score is stored, and Artemis has no release, so no mixed cluster exists. DES-003 shows the error |
| REQ-021 | Checked, unchanged: its data sets are normal embeddings |
| DES-002, DES-004, DES-005, DES-013 | Checked, unchanged: no format, limit or message changes. DES-004 estimates with normal vectors. Stored vectors are not marked, so DES-013 stays as it is |

**Entry stage:** pre-development, at architecture since 2026-12-31, under PIPE-001. ADR-014 ruled out fused multiply-add. Before that it was at design, since the rules for the fallback and the budgets are in DES-003.

**What does not apply:** no requirement, UX or guide changes, since no request, answer or error message changes. The log gets one new warning at start. `math` is not a protected area.

## Dependencies

None. CR-011 is merged. PLAN-001 step 4, storage, waits for this CR only by smari's choice of order; nothing in it depends on this.

## Implementation plan

For development, on a new branch from `main` after this stage merges.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The unit cases, before the code | `KernelsTest.java`, and `ScaledQueryTest.java` (new), in `math/src/test/java/io/artemis/math/` | U-3, U-21, U-22 | U-3 and U-22 fail today, since tiny components fall back and lanes start at 0 |
| 2 | The scaled copy and its exponent in the prepared query; `dot` and `cosine` on it; `l2` in float64 at once. The comment in `KnownAnswers` that names the old limit. In the load of U-20, huge components for every metric, and tiny ones fall back only under `l2`. Also the faster `l2`: the start in `Kernel`, the terms in the generator and in the plain version, the subtraction and the warning in `Kernels`, and new known answers, written by `gradlew.bat :math:writeKnownAnswers` | `PreparedQuery.java`, `Kernels.java`, `KnownAnswers.java`, `Kernel.java`, `PlainKernel.java`, `Kernel128.java`, `Kernel256.java`, `Kernel512.java` in `math/src/main/java/io/artemis/math/`; `known-answers.txt`; `tools/math-kernels/generate.py`; `MixedLoad.java`, `KernelCompilationTest.java`, and `KnownAnswersTest.java`, whose flushing kernel gets the new shape of `l2`, in the tests | U-1 to U-5, U-15 to U-22, S-1, S-3 | `gradlew.bat :math:check` |
| 3 | The text of the metric | `MetricCatalogue.java` in `observability`, and tests that compare it | I-2, and the cases of TST-011 that read the catalogue | `gradlew.bat build` |
| 4 | One way to measure for P-1, P-2 and P-5 | `Bench.java`, `KernelsBenchmark.java`, `CodesBenchmark.java`, `TinyComponentsBenchmark.java` (new) | P-1, P-2, P-5; P-3 and P-4 again | `gradlew.bat :math:performanceTest`, alone, three times |

The new test classes go into `links.tests` of DES-003, TST-003, REQ-021 and this CR, and `MetricCatalogue` into its `links.code`. REQ-004 and REQ-005 get the two classes of unit tests too, and REQ-005 gets `Scratch` as code.

S-2 needs exact searches and a deadline, so it runs with `index`, step 5 of PLAN-001 (CR-008). Its cost part is now P-2 and P-5.

**Traces to:** REQ-021 AC2, REQ-005 AC5 and REQ-004 AC6, through ADR-014 and DES-003.

**Risk and rollback.** A mistake in the scaling would give wrong scores for every query. U-21 compares ordinary pairs bit for bit with the unscaled kernel, and U-2 and U-22 check the error. Rolling back restores the classes and the known answers.

## Open questions

- **P-5's budget, settled.** P-5 misses its 80 ns in some runs on this machine, which is in use while the benchmarks run (Outcome). smari accepted on 2026-12-31: the miss is accepted for now, the budget stays at 80 ns, and P-5 runs again when smari says the machine is idle.
- Settled by the approval of 2026-12-31: the aim of 2 µs on a fast core, the one case that misses it, no budget on slow cores, 2⁶⁴ and 2⁻⁴⁰ for the scaled query, 2⁻¹²⁰ under `l2`, and the warning at start.
- Processors with only slow cores, or of other makers, are not measured. The figures hold for one processor.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: `MetricCatalogue` holds the text of the metric too, and was not listed | DES-011 | blocking | Fixed: listed |
| 1 | intake | requirement-fit | I1-2: figures for the query alone and for `manhattan` cited CR-011, which does not have them | lens checklist, invented facts | blocking | Fixed: the probe, its date and its conditions are given here |
| 1 | intake | requirement-fit | I1-3 to I1-6: `manhattan` not settled; a ratio that the table does not support; no aim; the benchmarks missing from the title and the list | DES-003 Fallback, Performance; CR-012 Request | advisory | Fixed |
| 2 | intake | requirement-fit | Passed, no blocking finding. I1-1 to I1-6 verified | | | Moved to pre-development, at design |
| 2 | intake | requirement-fit | I2-1: a tiny query against normal rows was in no point | CR-012, The aim | advisory | Fixed after the round, in point 2 |
| 1 | pre-development | requirement-fit, reliability | D1-1: the scaled sum can overflow where the unscaled one did not, from a stored magnitude of 2⁶² on, against the claim that ordinary scores keep their bits | REQ-004 AC6; REQ-005 AC5 | blocking | Fixed: DES-003 names the case, its fallback and its cost; U-21 tests it |
| 1 | pre-development | requirement-fit | D1-2: DES-003 cited times from memory and a trial that this CR did not record | lens checklist, invented facts | blocking | Fixed: both are recorded above |
| 1 | pre-development | reliability, architecture-standards, requirement-fit | D1-3 to D1-8: no test on both sides of 2⁶²; 2ᵏ as a float32; "ordinary" not defined; P-5's rows; the order of steps 2 and 3; `KnownAnswers` and the links missing in the plan | AGENTS.md; STD-003; DES-003 | advisory | Fixed |
| 2 | pre-development | requirement-fit | D2-1: DES-003 gave the worst error as 9.4e-8, where this CR has 9.31 × 10⁻⁸, and 40 to 44 ns, where it had 0.04 µs | lens checklist, invented facts | blocking | Fixed, not reviewed: 9.3e-8 in DES-003, and the range recorded above |
| 2 | pre-development | requirement-fit, reliability | D2-2 to D2-6: "ordinary" lacked a finite sum; k is at least −69; `l2` on slow cores not recorded; U-3's pairs did not reach the limit after float32; `l2` at the limit missing where bits change | DES-003; AGENTS.md | advisory | Fixed, not reviewed |
| 2 | pre-development | all | D1-1 and D1-3 to D1-8 verified; D1-2 in part, see D2-1 | | | |
| 3 | pre-development | all | Passed, no blocking finding. D2-1 to D2-6 verified, and the calculation of the scaled query checked again | | | DES-003, TST-003 and DES-011 are `proposed` |
| 3 | pre-development | requirement-fit, reliability | D3-1: the cases where bits change lacked ‖a‖ · ‖b‖ below 2⁻¹⁰⁰, where float64 is used today | REQ-004 AC6; REQ-005 AC5 | advisory | Fixed after the round, in DES-003 and here |
| 3 | pre-development | reliability, architecture-standards | D3-2 to D3-4: "below" did not say absolute value; above 2⁶² a sum may overflow, not always can; the new section was missing in the criteria table | STD-001; STD-002; DES-003 | advisory | Fixed after the round |
| 4 | pre-development | all | The faster `l2`. Passed, no blocking finding. The arithmetic was worked out again: roundings, bound, equal vectors, the limit, overflow | | | ADR-014, DES-003 and TST-003 are `proposed`, DES-011 still is |
| 4 | pre-development | requirement-fit, reliability | D4-1, D4-2: no case showed that `l2` is fused, and none had many small terms near the limit | ADR-014; DES-003 | advisory | Fixed after the round: U-22 has a pair worked out by hand, and 4,096 equal differences |
| 4 | pre-development | architecture-standards, reliability | D4-3, D4-4: the float64 fallback could be read as fused too; `KnownAnswersTest` was missing in the plan | ADR-014; DES-003 | advisory | Fixed after the round |
| 4 | pre-development | requirement-fit, reliability, architecture-standards | D4-5 to D4-10: when the subtraction is exact; what the warning rests on; the figures at 10⁻³⁰, in two places; three texts that did not know the warning or the new section; the date of older errors | lens checklist; DES-003 | advisory | Fixed after the round |
| 1 | development | requirement-fit | E1-1: the question about P-5 named a quiet machine of CR-014, which does not exist | CR-014; lens checklist, invented facts | blocking | Fixed: the question offers only choices that exist |
| 1 | development | requirement-fit | E1-2 to E1-5: no hand-off for P-5; its cause stated as a fact; no figures for slow cores; differences from DES-003 not named | AGENTS.md; STD-001; DES-003 | advisory | Fixed |
| 1 | development | architecture-standards | E1-6, E1-7, E1-10: `Scratch` in no `links.code`; tests that did not cite their case; a comment without P-5 | AGENTS.md; STD-003 | advisory | Fixed: `Scratch` is in REQ-005 |
| 1 | development | security, reliability | E1-8, E1-9: nothing checked for other warnings beside the new one; no short vector after a long one | TST-003 S-3, U-1 | advisory | Fixed |
| 2 | development | all | Passed, no blocking finding. E1-1 to E1-10 verified; E1-2 and E1-5 in part, see E2-1 | | | |
| 2 | development | requirement-fit, architecture-standards | E2-1 to E2-4: the hand-off without its branch; the division of `cosine` missing for DES-003; a split table; a sentence on the budgets wider than the evidence | STD-001; DES-003, The scaled query | advisory | Fixed after the round |
| 2 | development | architecture-standards, reliability | E2-5 to E2-7: a criterion not cited; a pair of U-22 that could pass in float64; a check of U-21 that could not fail | STD-003; TST-003 U-21, U-22 | advisory | Fixed after the round |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| pre-development | ADR-014, DES-003, TST-003, DES-011, with the numbers under Open questions | smari | 2026-12-31 | in conversation: "I approve all four, merged 17 and 19, continue", answering the request that named the four. Pull request #17 listed the numbers |

## Hand-off

Handed to smari on 2026-12-27, because round 2 of the design review raised a blocking finding. smari answered on 2026-12-31: "run a third review round". Round 3 passed, so the hand-off has ended.

smari approved the faster `l2` as a change of the design on 2026-12-31, which starts a further review round.

Round 4 passed on 2026-12-31.

smari approved the four items on 2026-12-31 and merged pull request #17, so development has started.

Handed to smari on 2026-12-31 for one decision: P-5 does not pass in every run, and two remedies did not help (Outcome). The question is under Open questions. The branch is `cr-012-tiny-components-development`, and no review finding is open.

smari answered on 2026-12-31: "I accept all four recs, merged 20." The first of the four is the one on P-5, so the hand-off has ended.

smari merged pull request #21 on 2026-12-31, so this CR is done.

## Outcome

Built on 2026-12-31, as the plan says, with two additions that the benchmarks asked for.

| Addition | Why |
|---|---|
| `DoubleKernel` converts pieces of 256 components to float64 in loops of their own | The fallback at once took 1,783 to 3,060 ns at p95 in ten runs, and missed its 2,000 ns in six. Now it takes 541 to 882 ns in nine runs. The bits are the same, and a case of U-1 in `KernelsTest` compares them with the plain loop. Each thread keeps 4 KiB more |
| `cosine` divides by the magnitude of the scaled query | The first version was 6 ns slower than `main` for normal vectors, 64 against 58 ns. Now it is 60 against 58. The bits are the same, and U-21 checks it |

`SmallSquaresTest` and `StartInFreshJvm` are new files that the plan did not name. They hold U-22.

**Checks** on an Intel i5-13600K under Windows 11, with the 256-bit version:

- `gradlew.bat build --rerun-tasks`: 325 tests passed, none failed or skipped. 44 of them are in `math`.
- 13 defects were put back one at a time, and each was found. Among them: multiply, then add under `l2`; the starts not subtracted; no float64 at once; no warning; tiny components not dropped; the last piece of the fallback left out.
- Normal vectors against `main`, in cache, at 768 dimensions, the median of the medians of 16 processes each. `dot`: 54 against 55 ns. `l2`: 60 against 64. `cosine`, alone and with 36 processes each: 60 against 58.

**The benchmarks** on the final code, all of them, alone, three times, at p95 in ns:

| Benchmark | Budget | Run 1 | Run 2 | Run 3 |
|---|---|---|---|---|
| P-1, from memory | 400 | 179 | 150 | 160 |
| P-1, in cache | 80 | 65 | 63 | 60 |
| P-2, a code | 160 | 53 | 63 | 54 |
| P-2, the plain version | 700 | 432 | 435 | 416 |
| P-2, fallback after float32 | 2,000 | 601 | 556 | 573 |
| P-2, fallback at once | 2,000 | 560 | 541 | 542 |
| P-4, the slowest of 768 dimensions | 120 | 52 | 64 | 51 |
| P-4, the slowest of 799 dimensions | 200 | 84 | 87 | 89 |
| P-5, `dot`, one normal component; all tiny | 80 | 63; 63 | 58; 54 | 56; 67 |
| P-5, `cosine`, one normal component; all tiny | 80 | 75; 60 | 65; 61 | **87; 82** |
| P-5, `l2`, one normal component | 80 | 74 | 60 | 65 |
| P-5, `dot` with stored components of 10⁻⁴⁰ | none | 2,714 | 2,733 | 2,782 |
| P-5, `l2` with 10⁻⁴⁰ in both | none | 2,544 | 2,643 | 2,750 |

P-3 passes too: the start took 41 to 42 ms of 100, and the check 17 to 18 µs of 1,000.

**P-5 is not steady on this machine.** Runs 1 and 2 passed every budget. Run 3 missed P-5 in two rows.

- Before the final code there were 14 runs of P-5, and 9 of them missed at least one row. The rows differed from run to run, with up to 186 ns.
- Two of those runs missed others too. In one the plain version took 827 ns of 700. In the other P-1 took 81 ns of 80, and one case of P-4 took 147 ns of 120.
- The cause is probably not the code. That is inferred, not shown. In three processes with 20 rounds for each row, the median of a round was 50 to 65 ns in most rounds, and the compiler had finished before. The slowest 5% rose in bursts of three to five rounds in a row. One round takes only about 8 ms, so one burst covers most of the five.
- Two remedies were tried and dropped. Keeping to one thread of each core did not prevent misses. A pause of 100 ms between the rounds made them more frequent: 38 of 50 rows, against 18 of 50.

Before this CR these rows took 2,400 to 4,900 ns on a fast core. So the aim of 2 µs is reached with a wide margin, except in the accepted case. In the three runs of the final code only P-5 missed a budget, in one of them.

**On slow cores,** the final code, three processes, the median of the medians of five rounds:

| Vectors | `dot` | `cosine` | `l2` |
|---|---|---|---|
| One normal component, the rest about 10⁻²⁰ | 107 ns | 126 ns | 127 ns |
| All about 10⁻²⁰ | 113 ns | 121 ns | 1,007 ns, in float64 |

At p95 they took 116 to 271 ns, `l2` in float32 up to 531, and in float64 up to 1,567. Before this CR they took 33,000 to 37,000 ns. Components of 10⁻⁴⁰ were not measured again on slow cores.

**What DES-003 takes up at its next change:**

- The fallback is faster than its tables say.
- The accepted case took 2,544 to 2,782 ns at p95 in the three final runs, and up to 4,977 ns in earlier ones. DES-003 says 2.4 to 2.6 µs, from medians.
- Under `cosine` the sum is divided by the magnitude of the scaled query, and not multiplied by 2⁻ᵏ first. The bits are the same.
- Each thread keeps two more arrays for the fallback, 4 KiB together.
