---
id: CR-011
type: change
title: Keep the distance kernels fast however the node starts
status: draft
owner: smari
created: 2026-12-23
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: intake
handoff: smari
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
  changes: [CR-008]
  code: []
  tests: []
---

## Request

smari, 2026-12-23: "yes, fix the kernel defect in its own CR next". The defect was found while CR-010 was built.

## Impact assessment

**What goes wrong.** After some starts, a distance kernel stays about 60 to 75 times slower. `l2` then takes about 4,000 ns for 768 dimensions instead of about 55 ns, and makes 37 KB of garbage for each comparison. The budget for a vector in cache is 80 ns, and a comparison may allocate nothing (DES-003). It had not recovered after 6.4 million comparisons.

**Why.** Java compiles a busy method twice: first quickly, to learn how it is used, then with the optimizing compiler. The Vector API makes a kernel very large inside the first compiler, which gives up: "out of virtual registers in LIR generator". The method then seems to miss what the second compiler needs, and stays slow. This last step is inferred from the runs, not read from the JVM's source.

**Evidence,** on an Intel i5-13600K with Oracle GraalVM 25.0.4, with the kernels of CR-008:

| Run | Compiler gave up | Kernels that stayed slow |
|---|---|---|
| Probe in the order of TST-003 U-17, 256 bits, 768 dimensions | In each run where it was recorded | `l2` and `manhattan`, in 9 of 9 runs; `dot` in 1 |
| The same, 799 dimensions | 3 of 3 | `dot`, `l2` and `manhattan`, in 3 of 3 |
| 128 bits, 768 dimensions | 1 of 1 | `l2`, in 1 of 1 |
| `-XX:-TieredCompilation`, without the first compiler | 0 of 3 | None |
| `-XX:TieredStopAtLevel=3`, the first compiler alone | The same 6 methods in 3 of 3: the three kernels of 256 and of 128 bits | Does not apply |

The 512-bit kernels compile. TST-003 U-17 can fail for this reason, and then `gradlew.bat build` fails: 2 of 5 full builds in CR-010 did (its Outcome, on its own branch).

**The probe.** One JVM with 6 processors and 512 MB. It scores 64 rows with `Kernels.scoreRows` once under each metric, and then row by row with `score`. After that it takes `cosine`, `dot`, `l2` and `manhattan` in turn, each with a normal query and with one of tiny components, 5,000 calls or more for a normal query. It counts the bytes and the time of each 500 calls. "Slow" means that the last 500 calls still allocate.

| Item | What changes |
|---|---|
| `tools/math-kernels/generate.py`; `Kernel128`, `Kernel256`, `Kernel512` | The step for the components after the last group of 32 moves into a small method of its own, one for each metric. The operations and their order stay |
| TST-003 | A new case U-19: the first compiler compiles every kernel. U-17 also counts allocated bytes with a remainder, for each width the processor has |
| DES-003, ADR-014 | Checked, unchanged: the fixed shape, the bits, the budgets and "a comparison allocates nothing" stay. The fix makes the code keep them |
| REQ-001, REQ-004, REQ-005, REQ-021 | Checked, unchanged: every dimension up to 4,096, the same results within the same error, and the latency they ask for |
| CR-008, ADR-014, DES-003 and the four requirements | A back-link to this CR; the approved ones stay approved (STD-002) |
| `CodesVector`, `PlainKernel`, `DoubleKernel` | Checked: U-19 covers them too; no change is expected |

**Entry stage:** development, under PIPE-002, because only the implementation is wrong. `math` is not a protected area.

**What does not apply:** no requirement, UX, design or guide changes. No format, setting or message changes.

## Dependencies

None: this CR branches from `main`. CR-010 is not merged, and it also edits the links of CR-008, DES-003, TST-003 and REQ-021. Whichever merges second takes both sides of those lines.

## Implementation plan

**Not to be built as it stands.** Review round 2 showed that this plan is not enough; see Hand-off.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The regression case, before the fix. It starts a JVM with `--add-modules=jdk.incubator.vector -XX:TieredStopAtLevel=3 -Xbatch -XX:+PrintCompilation`. That JVM calls each method of every kernel, the codes and the fallback 1,000 times, and the test reads what it prints. `-Xbatch` makes each call wait for the compiler, so nothing is still open at the end. Only methods of `io.artemis.math` count: each must be listed as compiled, and none as skipped. U-17 also gets 799 dimensions, and 128 bits | `math/src/test/java/io/artemis/math/KernelCompilationTest.java`, and its main class beside it | TST-003 U-17, U-19 | U-19 fails on today's kernels and names the 6 methods |
| 2 | The generator gives each metric a method for one masked step; the three classes are generated again | `tools/math-kernels/generate.py`, `Kernel512.java`, `Kernel256.java`, `Kernel128.java` | U-1, U-2, U-4, U-17, U-19 | `gradlew.bat build` |
| 3 | The budgets, and the probe above again, on the new kernels | None | P-1 to P-3 | `gradlew.bat :math:performanceTest`, alone |

**Two shapes were tried in a scratch folder.** Moving only the masked step was enough: 8 of 8 runs were fast, and the compiler never gave up. Moving each step of the main loop too gave the same speed with more methods. The first is chosen, because it changes less.

**What must hold after the fix:**

- The same bits as the plain version, for every width and every remainder (U-1).
- No allocation for a comparison, also with a remainder, where the moved step runs (U-17 with 799 dimensions).
- The budgets of P-1 to P-3. With 256 bits a comparison took 52 to 78 ns in the scratch runs, as the good runs of today's kernels do.

**Traces to:** REQ-021 AC2, REQ-001 AC4, REQ-004 AC6 and AC10, and REQ-005 AC5, through DES-003 (Performance; Threads and memory).

**Risk and rollback.** The bits could change by mistake; U-1 compares every width with the plain version. Rolling back restores the generator and the three classes.

## Open questions

- (smari) TST-003 is approved, and the changes to U-17 and U-19 return it to draft. It waits for approval by name.
- A later Java version may give up on other methods. U-19 then fails in the build, which is its purpose.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: no case counted allocated bytes with a remainder, though the fix moves that step into a method that takes and gives a vector | DES-003 Threads and memory | blocking | Fixed, not reviewed: U-17 also runs 799 dimensions, for each width the processor has |
| 1 | intake | requirement-fit | I1-2: U-19 could pass or fail by chance: the JVM compiled in the background, and it also skips methods of its own | AGENTS.md Code rules; TST-003 U-19 | blocking | Fixed, not reviewed: `-Xbatch`, only methods of `io.artemis.math`, and the number of calls |
| 1 | intake | requirement-fit | I1-3: REQ-001 and REQ-005 were not linked | STD-002 | blocking | Fixed, not reviewed |
| 1 | intake | requirement-fit | I1-4 to I1-7: the back-links not listed; the wrong budget compared; the failed builds and the probe not described; CR-008 missing under Dependencies | STD-001; STD-002; DES-003 | advisory | Fixed, not reviewed |
| 2 | intake | requirement-fit | I2-1: after a start with dimensions 1 to 96, the planned shape stays slow at 768 | DES-003 Threads and memory, Performance; REQ-021 AC2 | blocking | Reproduced by the author: 3 of 3 runs. Open, with smari (Hand-off) |
| 2 | intake | requirement-fit | I2-2: U-17 as changed depends on which widths ran before in the same JVM | AGENTS.md Code rules; TST-003 U-17 | blocking | Open: each width gets a JVM of its own, in the new plan |
| 2 | intake | requirement-fit | I2-3, I2-4: the compiler giving up is not the only way to the slow state; the plan's files and U-19's methods were not all named | STD-001; PIPE-002 | advisory | Open: goes into the new plan. I1-2 to I1-7 are verified as fixed |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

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

**Branch:** `cr-011-kernel-compilation`, not pushed. No product code has changed.

## Outcome
