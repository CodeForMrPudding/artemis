---
id: CR-009
type: change
title: A budget for the distance check at start that a cold JVM can meet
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
  requirements: [REQ-004, REQ-021]
  decisions: [ADR-014]
  designs: [DES-003]
  ux: []
  test_specs: [TST-003, TST-001]
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-008, CR-010, CR-014]
  code: []
  tests: [math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java, math/src/test/java/io/artemis/math/Bench.java]
---

## Request

smari, 2026-12-22, answering "yes" to: "Do you accept both: the separate small CR for P-3's cold-start budget (100 ms, with 1 ms kept while running), and this machine's run in place of the 512-bit and ARM hardware for now?" (CR-008, Open questions).

## Impact assessment

CR-008 built `math` and measured TST-003 P-3. DES-003 budgets 1 ms "in total" for the comparison of known answers at start. In a cold JVM the first use of the Vector API loads its classes and runs interpreted: the choice and check at start took 32 ms, and loading the 64 pairs another 7.5 ms. While serving, the check takes 39 µs. DES-003 itself says the Vector API "first runs as plain Java", which is why the check repeats every 10 minutes, so the 1 ms cannot hold at start.

| Item | What changes |
|---|---|
| DES-003 | Performance: `Kernels.start` in a cold JVM within 100 ms (proposed), counting the width, the 64 pairs, the choice and the check; each later check within 1 ms, as now. The measured numbers of CR-008 recorded |
| TST-003 | P-3 split into its two budgets, each with its method of measuring |
| `math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java` | At development: times one whole `Kernels.start` against 100 ms, the width read included, and keeps 1 ms while serving |
| TST-001, REQ-021 | Checked, unchanged: start-up to ready stays within 5 s (TST-001 P-2), and 100 ms fits in it; search latency does not change |
| REQ-004, ADR-014 | Checked, unchanged: the check and what it guards stay the same |

**Entry stage:** pre-development, at design, under PIPE-001, because the change edits an approved design and its test specification. `math` is not a protected area.

**What does not apply:** no requirement, UX or guide changes; nothing an operator or client sees.

## Dependencies

None: this CR branches from `master` after CR-008 merged (pull request #11).

## Implementation plan

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The benchmark times one whole `Kernels.start(System.nanoTime())` in a fresh JVM against 100 ms, and the later checks as now against 1 ms | `math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java` | TST-003 P-3 | `gradlew.bat :math:performanceTest`, one class in a fresh JVM at a time |

The step runs at development, after smari approves this stage.

## Open questions

- ~~(smari) The budget of 100 ms at start.~~ Approved with the stage on 2026-12-23, for everything `Kernels.start` does: about 40 ms measured.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the plan did not say what the 100 ms covers | CR-008 Outcome | advisory | Fixed: everything `Kernels.start` does. Round 1 passed with no blocking findings, so the CR moves to pre-development |
| 1 | pre-development | all four, one reviewer | PD1-1 to PD1-4: the scope of the 100 ms; P-3's method while serving; the width read fell outside the timed part; CR-008 did not name CR-009 | DES-003; TST-003 P-3; CR-008 | advisory | Fixed: the 100 ms counts the width, the pairs, the choice and the check; P-3 states both methods; the benchmark will time `Kernels.start` whole; CR-008 names CR-009. Round 1 passed with no blocking findings: DES-003 and TST-003 are proposed |
| 1 | development | all four, one reviewer | D1-1: the later checks used absolute times, but `Kernels.start(System.nanoTime())` starts the clock at the uptime, so how many checks ran depended on the uptime; past about 22 days none would | TST-003 P-3 | blocking | Fixed, verified in round 2: the times count from `startAt`; the numbers measured again |
| 1 | development | requirement-fit, architecture-standards | D1-2, D1-3: the Outcome's later-check numbers came from the shortened warm-up; an orphaned Javadoc block | TST-003 P-3; STD-003 | advisory | Fixed |
| 2 | development | all four, one reviewer | D2-1, D2-2: D1-1 verified. The Outcome compared the start with CR-008's choice and check only, and called the earlier later checks empty, though only the warm-up was shortened | TST-003 P-3; CR-008 | advisory | Fixed: compared with this CR's own whole-start runs; the rise and its unproven cause stated. Round 2 passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| pre-development | DES-003, TST-003, with the 100 ms marked proposed | smari | 2026-12-23 | in conversation: "approved continue", answering the request that named both |

## Hand-off

## Outcome

**Pre-development,** approved by smari on 2026-12-23 and merged as pull request #12: DES-003 and TST-003.

**Development,** on branch `cr-009-distance-check-budget-development`.

| Path | What changed |
|---|---|
| `math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java` | P-3 times one whole `Kernels.start(System.nanoTime())` in a fresh JVM against 100 ms, the width read and the pairs included; the later checks stay at 1 ms |
| `math/src/test/java/io/artemis/math/Bench.java` | `reportOnce` for a single measurement, which is not a p95 |

**Checks, 2026-12-23.** `gradlew.bat build` passes. `gradlew.bat :math:performanceTest --tests *KnownAnswersBenchmark*`:

- Before D1-1 was fixed: four cold runs gave `Kernels.start` 39 to 55 ms, and a later check 15 to 23 µs at p95. The 200 sampled calls did run checks; only the warm-up was shortened, to about 870 checks.
- After the fix, three cold runs: `Kernels.start` 79 to 94 ms against 100 ms, and a later check 339 to 431 µs at p95 against 1 ms. The reviewer's run gave 91.6 ms and 448 µs. P-3 is met, but the start is near its budget.
- Both numbers rose together, by about 1.7 and 20 times, while the machine also ran a game and other programs. The fix changed only the timing of the later checks, not the start, so load was the likely cause.
- smari then closed the game, and three more cold runs of the fixed benchmark on `main` gave `Kernels.start` 41 to 44 ms and a later check 14 to 23 µs at p95. Load was the cause. P-3 is met, with more than half its start budget to spare on a quiet machine.

No CRs raised.

**Merged and tested, 2026-12-23.** smari merged the development branch as pull request #13. The CR is done; its `status` stays `draft` until smari approves it.
