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
handoff:
links:
  requirements: [REQ-004, REQ-021]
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

**What goes wrong.** After some starts, a distance kernel stays about 60 to 75 times slower. `l2` then takes about 4,000 ns for 768 dimensions instead of about 55 ns, and makes 37 KB of garbage for each comparison. DES-003 allows 400 ns and no garbage. It had not recovered after 6.4 million comparisons.

**Why.** Java compiles a busy method twice: first quickly, to learn how it is used, then with the optimizing compiler. The Vector API makes a kernel very large inside the first compiler, which gives up: "out of virtual registers in LIR generator". The method then seems to miss what the second compiler needs, and stays slow. This last step is inferred from the runs, not read from the JVM's source.

**Evidence,** on an Intel i5-13600K with Oracle GraalVM 25.0.4, with the kernels of CR-008:

| Run | Compiler gave up | Kernels that stayed slow |
|---|---|---|
| Probe in the order of TST-003 U-17, 256 bits, 768 dimensions | In each run where it was recorded | `l2` and `manhattan`, in 9 of 9 runs; `dot` in 1 |
| The same, 799 dimensions | 3 of 3 | `dot`, `l2` and `manhattan`, in 3 of 3 |
| 128 bits, 768 dimensions | 1 of 1 | `l2`, in 1 of 1 |
| `-XX:-TieredCompilation`, without the first compiler | 0 of 3 | None |
| `-XX:TieredStopAtLevel=3`, the first compiler alone | The same 6 methods in 3 of 3: the three kernels of 256 and of 128 bits | Does not apply |

The 512-bit kernels compile. TST-003 U-17 can fail for this reason, so `gradlew.bat build` sometimes fails.

| Item | What changes |
|---|---|
| `tools/math-kernels/generate.py`; `Kernel128`, `Kernel256`, `Kernel512` | The step for the components after the last group of 32 moves into a small method of its own, one for each metric. The operations and their order stay |
| TST-003 | A new case U-19: the first compiler compiles every kernel |
| DES-003, ADR-014 | Checked, unchanged: the fixed shape, the bits, the budgets and "a comparison allocates nothing" stay. The fix makes the code keep them |
| REQ-004, REQ-021 | Checked, unchanged: the same results, and the latency they ask for |
| `CodesVector`, `PlainKernel`, `DoubleKernel` | Checked: U-19 covers them too; no change is expected |

**Entry stage:** development, under PIPE-002, because only the implementation is wrong. `math` is not a protected area.

**What does not apply:** no requirement, UX, design or guide changes. No format, setting or message changes.

## Dependencies

None: this CR branches from `main`. CR-010 is not merged and edits the links of DES-003 and TST-003, REQ-021 too. Whichever merges second takes both sides of those lines.

## Implementation plan

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The regression case, before the fix. It starts a JVM with `-XX:TieredStopAtLevel=3 -XX:+PrintCompilation`, runs every kernel, the codes and the fallback, and reads what the JVM prints | `math/src/test/java/io/artemis/math/KernelCompilationTest.java`, and its main class beside it | TST-003 U-19 | It fails on today's kernels and names the 6 methods |
| 2 | The generator gives each metric a method for one masked step; the three classes are generated again | `tools/math-kernels/generate.py`, `Kernel512.java`, `Kernel256.java`, `Kernel128.java` | U-1, U-2, U-4, U-17, U-19 | `gradlew.bat build` |
| 3 | The budgets, and the probe of the table above again, on the new kernels | None | P-1 to P-3 | `gradlew.bat :math:performanceTest`, alone |

**Two shapes were tried in a scratch folder.** Moving only the masked step was enough: 8 of 8 runs were fast, and the compiler never gave up. Moving each step of the main loop too gave the same speed with more methods. The first is chosen, because it changes less.

**What must hold after the fix:**

- The same bits as the plain version, for every width and every remainder (U-1).
- No allocation for a comparison (U-17), also with a remainder.
- The budgets of P-1 to P-3. With 256 bits a comparison took 52 to 78 ns in the scratch runs, as the good runs of today's kernels do.

**Traces to:** REQ-021 AC2, and REQ-004 AC6 and AC10, through DES-003 (Performance; Threads and memory).

**Risk and rollback.** The bits could change by mistake; U-1 compares every width with the plain version. Rolling back restores the generator and the three classes.

## Open questions

- (smari) TST-003 is approved, and U-19 returns it to draft. It waits for approval by name.
- A later Java version may give up on other methods. U-19 then fails in the build, which is its purpose.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
