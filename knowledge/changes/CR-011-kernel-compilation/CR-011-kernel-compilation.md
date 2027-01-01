---
id: CR-011
type: change
title: Keep the distance kernels fast under every load
status: draft
owner: smari
created: 2026-12-23
requested_by: smari
pipeline: PIPE-001
entry_stage: pre-development
entry_step: design
stage: done
handoff:
links:
  requirements: [REQ-001, REQ-004, REQ-005, REQ-021]
  decisions: [ADR-014]
  designs: [DES-003]
  ux: []
  test_specs: [TST-003]
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-008, CR-012, CR-014]
  code: [math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/Scratch.java, tools/math-kernels/generate.py]
  tests: [math/src/test/java/io/artemis/math/KernelCompilationTest.java, math/src/test/java/io/artemis/math/FirstCompiler.java, math/src/test/java/io/artemis/math/MixedLoad.java, math/src/test/java/io/artemis/math/FreshJvm.java, math/src/test/java/io/artemis/math/MixedLoadBenchmark.java, math/src/test/java/io/artemis/math/KernelsTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java]
---

## Request

smari, 2026-12-23: "yes, fix the kernel defect in its own CR next". The defect was found while CR-010 was built.

## Impact assessment

**What goes wrong.** A distance kernel can become about 60 to 100 times slower, and stay so. `l2` at 768 dimensions then takes 5,000 to 5,400 ns in cache instead of about 50, and makes 37 KB of garbage for each comparison. The budget is 80 ns, and a comparison may allocate nothing (DES-003).

**When.** Under a mixed load, today's kernels were slow in 8 of 8 runs. A busy node would meet it, not only an unlucky start. A plain start can bring it too, so `gradlew.bat build` sometimes fails in TST-003 U-17: 2 of 5 full builds in CR-010 (its Outcome).

**Why.** The kernels load the components after the last group of 32 with masks. Kernels without masked loads were never slow, with the rest of the code alike. Two mechanisms were seen:

- Java's first compiler gives up on the kernels of 256 and 128 bits, which are too large with the masked loads inlined ("out of virtual registers in LIR generator"). It did so on the same 6 methods in 3 of 3 runs with that compiler alone. It does so only when vectors with a rest come first.
- Smaller methods stop that, but not the slowness: the optimizing compiler still leaves vector operations as calls that allocate. That this comes from the masked loads is inferred from the runs, not read from the compiler's source.

**Evidence,** on an Intel i5-13600K with Oracle GraalVM 25.0.4. **The mixed load:** one JVM scores six rows at each dimension from 1 to 96. Then 5 threads score for 2 s, each time with a random metric and one of 12 dimensions from 1 to 4,096. The dimensions are those of TST-003 U-20. A check of known answers follows, except in 3 of the 4 runs of today's kernels at 799 dimensions. Then one thread scores 64 rows in cache with each metric in turn. The times are the 95th percentile of 200 samples of 640 comparisons, in ns.

| Kernels | 768 dimensions, 256 bits | 799 dimensions, 256 bits | 128 bits |
|---|---|---|---|
| Today's | 3 of 3 runs slow: three metrics at 3,600 to 5,400 | 4 of 4 slow: three metrics at 3,600 to 6,400 | 1 of 1 slow: all metrics at 4,300 to 12,700 |
| Masked step in a small method | 1 of 1 slow, all metrics | not run | not run |
| The same, after a warm-up at start | 3 of 3 slow, all metrics | 1 of 1 slow, one metric | 1 of 1 slow, all metrics |
| No masks, the rest in the same method | 0 of 6 slow: 48 to 88 | 0 of 3 slow: 67 to 92 | 0 of 3 slow: 127 to 222 |
| **No masks, the rest in a method of its own** | **0 of 6 slow: 45 to 83** | **0 of 3 slow: 78 to 92** | **0 of 3 slow: 113 to 214** |

In both rows without masks, 3 of the 6 runs at 768 dimensions used an early draft with a slower way to add the rest. At 799 dimensions the drafts took 94 to 126, in 1 run each, and are not in the table.

**The proposed shape, measured longer,** in ns:

| Runs | 768 dimensions, 256 bits | 799 dimensions, 256 bits |
|---|---|---|
| After the mixed load, about 2 million comparisons to settle | 4 runs: 42 to 56 | 8 runs: 70 to 94, and one value of 130 among 32 |
| After a plain start, each metric in turn | 3 runs: 52 to 70 | 3 runs: 67 to 94, except `dot` at 145 and 163 |
| P-1 (`dot`), after a plain start | 3 runs: 50 in cache, 153 to 166 from memory | not part of P-1 |

The higher values at 799 dimensions pass: `dot` was slow for one of six rounds, then back at 63 to 85, without garbage. This fits a new compilation in the background, which is not confirmed. So the budget at 799 dimensions is 200 ns, not 120. Today's kernels took 47 in cache in P-1, and 3,617 for `dot` at 799 after a plain start.

 With 2 processors the two shapes without masks were not slow, in 1 run each. Codes were not slow in 4 of 4 runs of a simpler probe; they use no masks.

| Item | What changes |
|---|---|
| DES-003 | The fixed shape: how the components after the last group of 32 are added, without masked loads. Threads and memory: what keeps a kernel fast. Performance: budgets for the time after a mixed load, without and with a rest, both (proposed) |
| TST-003 | U-19, the first compiler, and U-20, a mixed load, both in a JVM of their own. The count of allocated bytes moves from U-17 to U-20, where it is stricter. P-4, the time after a mixed load. U-15b also covers several threads with a rest, and S-1 a rest outside the segment |
| `tools/math-kernels/generate.py`; `Kernel128`, `Kernel256`, `Kernel512`; tests of `math` | At development, by the plan below |
| ADR-014 | Checked, unchanged: 32 lanes, the fixed order, no fused multiply-add. The bits stay the same: 0 of 32,400 comparisons differed, at dimensions 1 to 200; U-1 covers them up to 4,096 |
| REQ-001, REQ-004, REQ-005, REQ-021 | Checked, unchanged: every dimension up to 4,096, the same results within the same error, and the latency they ask for |
| DES-001, DES-004, TST-001 | Checked, unchanged: nothing is added to the start. DES-004 estimates with vectors read from memory, where the rest costs little beside the read |
| CR-008, ADR-014 and the four requirements | A back-link to this CR; the approved ones stay approved (STD-002) |

**Entry stage:** pre-development, at design, under PIPE-001. The CR began under PIPE-002; smari moved it on 2026-12-23, when a warm-up at start seemed needed. That warm-up is not proposed any more. The change of DES-003 still is, so that no later kernel brings masked loads back.

**What does not apply:** no requirement, UX or guide changes. No format, setting or message changes. `math` is not a protected area.

## Dependencies

None: this CR branches from `main`. CR-010 merged first, on 2026-12-23, and also edited the links of CR-008, DES-003, TST-003 and REQ-021. This branch took in `main` and keeps both sides of those lines.

## Implementation plan

For development, on a new branch from `main` after this stage merges.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The regression cases, before the fix. Each starts a JVM of its own from the test, with `-Xmx512m`, one at a time, and reads what it prints. A JVM that runs over 60 s is stopped and fails the test. The count of allocated bytes leaves U-17's test | `KernelCompilationTest.java` with its main classes `FirstCompiler.java` and `MixedLoad.java`, `KernelsTest.java`, all in `math/src/test/java/io/artemis/math/` | U-15b, U-17, U-19, U-20, S-1 | On today's kernels U-19 names the 6 methods, U-20 fails, and U-15b and S-1 pass |
| 2 | The generator writes three small methods for each metric: whole groups to the result, whole groups to an array of 32 lanes, and the rest. The three classes are generated again. The two arrays come from `Scratch` | `tools/math-kernels/generate.py`; `Kernel512.java`, `Kernel256.java`, `Kernel128.java`, `Scratch.java` in `math/src/main/java/io/artemis/math/` | U-1, U-2, U-4, U-15 to U-17, U-19, U-20, S-1 | `gradlew.bat build`, three times, since the defect came and went |
| 3 | The benchmark of P-4 in a class of its own, so that its load does not change P-1; all budgets | `MixedLoadBenchmark.java`, beside `KernelsBenchmark.java` | P-1 to P-4 | `gradlew.bat :math:performanceTest`, alone |

**What was tried and dropped:** smaller methods alone, each step of the loop in a method, and a warm-up at start until a comparison allocates nothing. Each was slow under the mixed load or before it.

**Traces to:** REQ-021 AC2, REQ-001 AC4, REQ-004 AC6 and AC10, and REQ-005 AC5, through DES-003.

**Risk and rollback.** The bits could change by mistake; U-1 compares every width with the plain version. A dimension that is not a multiple of 32 costs about 10 to 30 ns more in cache than a good run of today's kernels, and 768 dimensions up to 20 ns more. Rolling back restores the generator and the classes it writes.

## Open questions

- (smari) Confirmed on 2026-12-23: the two budgets of DES-003 in cache after a mixed load, 120 ns at 768 dimensions and 200 ns at 799. Both are for 256 bits.
- Processors with 128 bits, among them many ARM ones, have no budget in cache yet. They need a run on such hardware, with the 512-bit run below.
- The 512-bit kernel runs emulated on this machine, so its speed and its allocations are measured only that way, which says nothing of real hardware. It joins the hardware runs that CR-008 left for a CR of their own.
- (smari) Decided on 2026-12-24: TST-003 U-20 and P-4 name 6 processors, and P-4 compares the median of five rounds. The budgets stay.
- Products too small for float32 are slow in the processor itself: up to 5 µs for a comparison on a fast core, and 36 µs on a slow one. DES-003 gives 2 µs for a fallback and builds its Cost line on it. This needs a CR of its own (Outcome).
- (smari) P-1 and P-2 miss their budgets by chance, since each takes one sample of the 95th percentile. Recommended: five rounds, as in P-4, in the same later CR. This changes TST-003 (Outcome).
- A later Java version may compile the kernels differently. U-19 and U-20 then fail in the build, which is their purpose.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: no case counted allocated bytes with a remainder, though the fix moves that step into a method that takes and gives a vector | DES-003 Threads and memory | blocking | Fixed, not reviewed: U-17 also runs 799 dimensions, for each width the processor has |
| 1 | intake | requirement-fit | I1-2: U-19 could pass or fail by chance: the JVM compiled in the background, and it also skips methods of its own | AGENTS.md Code rules; TST-003 U-19 | blocking | Fixed, not reviewed: `-Xbatch`, only methods of `io.artemis.math`, and the number of calls |
| 1 | intake | requirement-fit | I1-3: REQ-001 and REQ-005 were not linked | STD-002 | blocking | Fixed, not reviewed |
| 1 | intake | requirement-fit | I1-4 to I1-7: the back-links not listed; the wrong budget compared; the failed builds and the probe not described; CR-008 missing under Dependencies | STD-001; STD-002; DES-003 | advisory | Fixed, not reviewed |
| 2 | intake | requirement-fit | I2-1: after a start with dimensions 1 to 96, the planned shape stays slow at 768 | DES-003 Threads and memory, Performance; REQ-021 AC2 | blocking | Reproduced: 3 of 3 runs. Answered by a new design without masked loads, not reviewed |
| 2 | intake | requirement-fit | I2-2: U-17 as changed depends on which widths ran before in the same JVM | AGENTS.md Code rules; TST-003 U-17 | blocking | Fixed, not reviewed: U-20 counts the bytes, each width in a JVM of its own |
| 2 | intake | requirement-fit | I2-3, I2-4: the compiler giving up is not the only way to the slow state; the plan's files and U-19's methods were not all named | STD-001; PIPE-002 | advisory | Fixed, not reviewed. I1-2 to I1-7 are verified as fixed |
| 1 | pre-development | requirement-fit, reliability | D1-1: U-19 passes on the slow kernels when 768 dimensions come before 799 | AGENTS.md Code rules; the plan's step 1 | blocking | Reproduced and fixed: the case calls 799 first |
| 1 | pre-development | reliability | D1-2: no case checks the bits of several threads with a rest, though each thread now keeps arrays | AGENTS.md Concurrency; REQ-004 AC6 | blocking | Fixed: U-15b |
| 1 | pre-development | requirement-fit | D1-3 to D1-7: claims wider than the evidence: widths, the 6,400 ns, the cause, "allocates nothing", the dimensions of the bit check | STD-001 | advisory | Fixed in DES-003 and here |
| 1 | pre-development | all | D1-8 to D1-13: the mixed load not fully named; "no byte" unclear; no limits on the started JVMs; P-4 sharing a JVM with P-1; the methods and the copy of the rest not named; no case for a rest outside the segment | STD-001; AGENTS.md | advisory | Fixed in DES-003, TST-003 and the plan. Three more runs showed that U-20 needs no check of known answers |
| 2 | pre-development | all | Passed, no blocking finding. D1-1 to D1-13 verified, D1-8 in part | | | DES-003 and TST-003 are `proposed` |
| 2 | pre-development | requirement-fit, architecture-standards | D2-1 to D2-6: the mixed load, P-4's settling and U-15b's metrics not fully named; no P-1 figure for the new shape; the rows for 799 dimensions; the tree with a rest | STD-001; REQ-021 AC2 | advisory | Fixed after the round, not reviewed. Measuring for D2-4 raised the budget at 799 dimensions from 120 to 200 ns |
| 1 | development | reliability | V1-1: the tiny query of U-20 never reached the fallback, so its allocations were not counted | DES-003 Threads and memory; TST-003 U-20 | advisory | Fixed after the round, not reviewed: tiny rows, huge ones for `manhattan`, and a check of the count of fallbacks |
| 1 | development | requirement-fit, architecture-standards | V1-2, V1-3: the claims on 512 bits; a comment not wrapped | STD-001 | advisory | Fixed |
| 1 | development | all | Passed, no blocking finding. The three kernels equal the generator's output, and 0 of 5,400 bits differed, also with −0.0, NaN and infinities | | | |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| pre-development | DES-003, TST-003, with the budgets of 120 ns and 200 ns | smari | 2026-12-23 | in conversation: "I approve DES-003 and TST-003, push and open the PR", answering the request that named both and the budgets |
| development | TST-003: 6 processors in U-20 and P-4; the median of five rounds in P-4 | smari | 2026-12-24 | in conversation: "I approve both changes to TST-003, add them to #16", answering the request that named both |

## Hand-off

To smari, 2026-12-23: intake round 2 raised two blocking findings, which is the limit for a stage.

**What was tried.** Smaller kernel methods, so that the first compiler no longer gives up. That works for a start with one dimension. It does not when a node first sees many small dimensions.

**Why it failed.** There is a second way into the slow state. The optimizing compiler can compile a kernel while it has seen only short vectors. It then seems to leave the vector operations as calls that allocate, and nothing makes it compile again. This is inferred from the runs.

**Measured afterwards,** 256 bits, in ns for each comparison. "Small first" means six comparisons at each dimension from 1 to 96 before the measured ones; "all widths first" does so for 512, 256 and 128 bits.

| Kernels | Start | Result |
|---|---|---|
| Today's | Small first, then 768 | `l2` slow in 2 of 2 runs, about 4,100; `manhattan` in 1. The reviewer's 3 runs were fast |
| Smaller methods | Small first, then 768 | All four metrics slow in 3 of 3 runs, about 2,000 to 3,100 |
| Smaller methods | Small first, then 799 | Fast in 1 of 1 |
| Today's, warmed up for 300 ms at 799 dimensions | Small first, then 768 | Slow in 2 of 2 runs, for two of the metrics |
| **Smaller methods, warmed up for 300 ms at 799 dimensions** | Small first, then 768 or 799; all widths first, then 768 | **Fast in 5 of 5 runs, 69 to 80, without garbage** |
| Either, with the JDK's own compiler (`-XX:-UseJVMCICompiler`) | As above | About 1,000 in 9 of 9 runs, so it is no way out |

**Recommended:** both together. `Kernels.start` warms up the chosen kernel before the node opens its ports.

- This changes DES-003: a new step at start, and more than its 100 ms for `Kernels.start`. How short the warm-up can be is not measured yet.
- So the CR moves to PIPE-001 at design, keeps its owner, and needs approval of DES-003 and TST-003 before code (AGENTS.md, Entry stage).
- A warmed-up kernel took 69 to 80 ns in cache, against 45 to 65 for a good start today. The budget is 80 ns at the 95th percentile, so P-1 must be measured before the design settles.

**Needed from smari:** agreement to that move, and to a longer start.

smari, 2026-12-23: "move CR-011 to design". Done.

**What changed after that.** A mixed load showed that the warm-up does not hold either: the kernels were slow again in most runs. The search for the cause then led to the masked loads. Kernels without them need no warm-up, so the start stays as it is.

## Outcome

**Development,** on branch `cr-011-kernel-compilation-development`. The plan is built as written.

| Path | What changed |
|---|---|
| `tools/math-kernels/generate.py`; `Kernel512`, `Kernel256`, `Kernel128` | No masked loads. Each metric has three small methods: whole groups to the result, whole groups to the array of lanes, and the rest |
| `Scratch` | Only its comment: the kernels for registers use its lanes and its copy too. Both arrays were there already |
| `FreshJvm`, `FirstCompiler`, `MixedLoad`, `KernelCompilationTest` | U-19 and U-20, in virtual machines of their own |
| `MixedLoadBenchmark` | P-4 |
| `KernelsTest` | U-15b with each width, each metric, a rest and each thread's own vectors; S-1 with a rest outside the segment; the count of allocated bytes left U-17 |
| `MonitoringPortTest` in `observability` | A race in the test of TST-011 U-16, see below |
| Links | Test paths on DES-003, TST-003 and REQ-021, code paths on REQ-021. They stay approved (AGENTS.md) |

**The tests on the old kernels.** U-19 named the 6 methods. U-20 failed for 128 bits, and for 256 bits in 3 of 3 runs with 6 processors. U-15b and S-1 passed, as planned.

**U-20 after the review.** Its tiny query met rows of normal size, so no score fell back to float64. The rows are now tiny too, and `manhattan` also gets components near 5 × 10³⁷, since it falls back only on overflow. The case checks that every counted score fell back. The old 256-bit kernels fail it in 6 of 6 runs, and the new ones pass.

**The number of processors matters.** It sets how many threads compile. With all 20 of this machine, the old 256-bit kernels passed U-20 in 5 of 5 runs, while the load of the trials still made them slow in 2 of 2, under one metric each. `FreshJvm` therefore always gives 6, as the trials had.

**The new kernels,** on an Intel i5-13600K under Windows 11:

- No comparison allocated in 13 runs of the load of U-20: 256 bits with 2, 4, 6, 8, 12 and 20 processors, both orders of the dimensions, and ZGC; 128 bits with 2, 6 and 20.
- With 512 bits, which this processor does not have, the kernel allocates about 19 to 28 KB for each comparison. The likely cause is the emulation; that is inferred, and says nothing of such hardware.
- With one `Scratch` shared by all threads, planted for the check, U-15b fails.

`gradlew.bat :math:performanceTest`, two runs, and P-4 a third time after the review's fixes, at p95:

| Case | Budget | Measured |
|---|---|---|
| P-1 full vector from memory | 400 ns | 163 and 170 ns |
| P-1 full vector in cache | 80 ns | 50 and 53 ns |
| P-2 code; plain version; fallback | 160 ns; 700 ns; 2 µs | 52; 430; 1,427 ns at most |
| P-3 `Kernels.start`; a later check | 100 ms; 1 ms | 43 ms; 17 µs at most |
| P-4 256 bits, 768 dimensions | 120 ns | 43 to 62 ns |
| P-4 256 bits, 799 dimensions | 200 ns | 71 to 85 ns, and once 178 ns |
| P-4 128 bits, 768 dimensions | none | 101 to 129 ns, and once each 193 and 298 ns |
| P-4 128 bits, 799 dimensions | none | 132 to 214 ns |

**P-4 can miss its budget at 799 dimensions.** Sixteen more runs gave 64 values: the median is 79 ns, and the three highest are 110, 116 and 205 ns. So about 1 run in 16 passes 200 ns. These are the short slow phases of the design stage; no comparison allocates.

**P-4 with five rounds,** on 2026-12-24, with the machine at its normal speed:

| Case, 256 bits | Budget | Measured |
|---|---|---|
| P-4, 768 dimensions, in `performanceTest` | 120 ns | 45 to 52 ns |
| P-4, 799 dimensions, in `performanceTest` | 200 ns | 65 to 81 ns |
| P-4, 799 dimensions, 8 more runs | 200 ns | 32 medians from 71 to 84 ns; the highest of their 160 single rounds is 131 ns |

The old kernels took 7,400 to 18,800 ns in P-4, in 3 runs on the same day, so the median still finds the fault. P-1 in cache took 94 ns in that `performanceTest`, over its 80 ns. Run alone five times more, it took 47 to 53 ns.

**Earlier that day the machine was slow for everything.** P-1 from memory took 431 ns and the plain version 877 ns, and P-4 missed its budgets. P-4 as it was before the change was as slow.

- Windows ran the benchmark on the slow cores of the processor, at about 3.9 GHz, in both runs that were watched. Why it chose them is not known.
- Bound to the fast cores, 14 runs at 799 dimensions gave 9 of 56 medians over 200 ns. So the median does not help when the whole machine is unsteady.

**P-1 and P-2 on a quiet machine,** on 2026-12-26. P-4 passed in 2 of 2 runs of `performanceTest`. In 8 more runs at 799 dimensions its 32 medians were 68 to 88 ns. P-1 and P-2 each missed a budget in both runs:

| Case | Budget | All runs of the day |
|---|---|---|
| P-1, full vector in cache | 80 ns | 48 to 52 ns in 4 runs; 83 to 97 ns in 4 |
| P-2, plain version | 700 ns | 411 and 417 ns in 2 runs; 778 to 878 ns in 6 |

- The cores do not explain it: both speeds came with any core and with the fast cores only.
- It does not last. A probe outside the repository repeated the measurement six times in each of 16 JVMs. Every JVM came back to the normal speed. Why the slow phases come is not known.
- The code of the plain version and both benchmarks are unchanged by this CR.
- Five rounds would help, not cure: for 1 of the 8 JVMs of the kernel, the median of the first five values is still 92 ns.

**U-20 ran into its time limit.** One full build failed on 2026-12-24: the JVM of the plain version was stopped after 60 s. Every value it had printed was 0 bytes. Alone, a JVM of U-20 took 13 to 47 s on any core, and 8 s on the fast ones. The limit is now 180 s; what U-20 checks is unchanged.

**Why U-20 is slow there.** Its tiny components give products too small for float32, and the processor handles those slowly. A plain loop over 800 components, in a probe outside the repository:

| Components of about | Fast core | Slow core |
|---|---|---|
| 1 | 0.17 µs | 0.27 µs |
| 10⁻²⁰ | 20 µs | 130 µs |
| 10⁻³⁰ | 0.13 µs | 65 µs |

The plain loop overstates it for a node. The 256-bit kernel through `Kernels.score`, at 768 dimensions, measured on 2026-12-26 in µs, for `dot`, `cosine` and `l2`:

| Vectors | Counted as a fallback | Fast core | Slow core |
|---|---|---|---|
| Normal | no | 0.06 to 0.15 | 0.14 to 0.15 |
| All components about 10⁻²⁰ | yes | 3.7 to 4.9 | 35 to 36 |
| One normal component, the rest about 10⁻²⁰ | **no** | 2.4 to 3.3 | 33 to 34 |
| The float64 version alone, for any of them | | 1.2 to 1.8 | 1.5 to 2.1, once 3.1 |

- A comparison can therefore cost more than the 2 µs of DES-003, and `artemis_math_fallbacks_total` does not always show it.
- Going to float64 at once when both magnitudes are tiny covers the second row only. The third row has a normal magnitude and needs another test.
- That is a change of the design, and not part of this CR.

**A race in a test of `observability`.** With the new tests beside it, `closesConnectionsAboveTheLimits` failed in 2 of 3 full builds, and in 2 of 7 more with a diagnosis added. The ninth connection was served and the eighth was closed. The server counts connections on several threads, so it kept to its limit of 8 each time. The test now waits for an answer on each connection before it opens the next.

**Full builds.** `gradlew.bat build --rerun-tasks` then passed 9 times of 9, with 172 tests, none skipped. After the review's fixes it passed 3 times of 3. It takes 31 s; U-19 and U-20 take about 25 s of that, beside the other modules.

**Merged and tested, 2026-12-27.** smari merged the branch as pull request #16. `gradlew.bat build --rerun-tasks` then passed on `main`: 172 tests, none failing or skipped. The CR is done; its `status` stays `draft` until smari approves it. CR-012 takes up the two open points on tiny components and on P-1 and P-2.
