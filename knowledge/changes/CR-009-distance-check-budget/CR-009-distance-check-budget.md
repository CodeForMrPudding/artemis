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
stage: intake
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
  changes: [CR-008]
  code: []
  tests: []
---

## Request

smari, 2026-12-22, answering "yes" to: "Do you accept both: the separate small CR for P-3's cold-start budget (100 ms, with 1 ms kept while running), and this machine's run in place of the 512-bit and ARM hardware for now?" (CR-008, Open questions).

## Impact assessment

CR-008 built `math` and measured TST-003 P-3. DES-003 budgets 1 ms "in total" for the comparison of known answers at start. In a cold JVM the first use of the Vector API loads its classes and runs interpreted: the choice and check at start took 32 ms, and loading the 64 pairs another 7.5 ms. While serving, the check takes 39 µs. DES-003 itself says the Vector API "first runs as plain Java", which is why the check repeats every 10 minutes, so the 1 ms cannot hold at start.

| Item | What changes |
|---|---|
| DES-003 | Performance: the comparison at start in a cold JVM within 100 ms (proposed); while serving within 1 ms, as now. The measured numbers of CR-008 recorded |
| TST-003 | P-3 split into its two budgets |
| `math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java` | At development: asserts 100 ms at start, 1 ms while serving |
| TST-001, REQ-021 | Checked, unchanged: start-up to ready stays within 5 s (TST-001 P-2), and 100 ms fits in it; search latency does not change |
| REQ-004, ADR-014 | Checked, unchanged: the check and what it guards stay the same |

**Entry stage:** pre-development, at design, under PIPE-001, because the change edits an approved design and its test specification. `math` is not a protected area.

**What does not apply:** no requirement, UX or guide changes; nothing an operator or client sees.

## Dependencies

None: this CR branches from `master` after CR-008 merged (pull request #11).

## Implementation plan

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The benchmark asserts DES-003's two budgets | `math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java` | TST-003 P-3 | `gradlew.bat :math:performanceTest`, one class in a fresh JVM at a time |

The step runs at development, after smari approves this stage.

## Open questions

- (smari) The budget of 100 ms at start (proposed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
