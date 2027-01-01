---
id: CR-014
type: change
title: Run the cases that need an ARM processor or 512-bit registers
status: draft
owner: smari
created: 2026-12-31
requested_by: smari
pipeline: PIPE-001
entry_stage: development
entry_step:
stage: development
handoff: smari
links:
  requirements: [REQ-004, REQ-005, REQ-009, REQ-019, REQ-021]
  decisions: [ADR-014]
  designs: []
  ux: []
  test_specs: [TST-003, TST-005, TST-013]
  guides: []
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-007, CR-008, CR-009, CR-011, CR-013]
  code: []
  tests: []
---

## Request

On 2026-12-22 smari accepted runs on this x86 machine in place of the other hardware. The runs left out join in one new CR if no such machine or CI exists by PLAN-001 step 4 (CR-007 and CR-008, Open questions). Step 4 began on 2026-12-31 with CR-013, and neither exists.

## Impact assessment

Tests that exist run on other hardware. They prove REQ-004 AC6 and AC10, REQ-005 AC5, REQ-009 AC3 and AC8, REQ-019 AC2 and REQ-021 AC2 there. No code changes unless one fails; a failure becomes a CR of its own.

| Item | What changes |
|---|---|
| TST-013 | U-9 and U-11 run on ARM, and with them I-1 |
| TST-003 | U-1 and I-1, and with them U-2 and U-15, run on an x86 processor with 512-bit registers and on ARM. So do the speed and allocation cases U-19, U-20, P-3 and P-4, also on a processor with 128-bit registers, as many ARM ones have (CR-009, CR-011) |
| TST-005 | U-26 and U-27b run on ARM, once CR-013 has built them |

**Entry stage:** development, under PIPE-001. Nothing is designed or specified anew; the CR records results.

## Dependencies

CR-013, for the cases of TST-005. The others can run at once.

## Implementation plan

1. smari names a machine or a CI service for each kind of processor.
2. On each, `./gradlew build` runs with Java 25 on GraalVM, then `./gradlew :math:performanceTest` alone.
3. The results go into this CR's Outcome.

## Open questions

- (smari) Which ARM machine, and which x86 machine with 512-bit registers, can be used? Cloud machines cost money, so nothing is started without smari's word.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the speed and allocation runs that CR-009 and CR-011 left were missing | CR-009; CR-011; TST-003 | blocking | Fixed |
| 1 | intake | requirement-fit | I1-2: the criteria that the runs prove were not named | lens checklist | advisory | Fixed |
| 2 | intake | requirement-fit | Passed, no blocking finding | | | Moved to development, and to smari for the machines |
| 2 | intake | requirement-fit | I2-1: REQ-009 AC3 and AC8, which U-27b proves, were not named | TST-005 | advisory | Fixed after the round |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

To smari, 2026-12-31: the runs need machines, and smari decides which. See Open questions.

## Outcome
