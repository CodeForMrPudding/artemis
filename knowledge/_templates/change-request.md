---
id: CR-000
type: change
title: Short title in plain words
status: draft
owner: smari
created: YYYY-MM-DD
requested_by: name
pipeline: PIPE-001        # PIPE-001 standard | PIPE-002 bug fix or refactor
entry_stage: product      # a stage of the pipeline: product | pre-development | development
entry_step:               # optional: the step to start at in the entry stage (pre-development: architecture | design)
stage: intake             # stays intake until the intake review passes; done after merge
handoff:                  # person the item is handed to, when stuck
links:
  requirements: []
  decisions: []
  designs: []
  ux: []
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: []             # CRs this one raised, depends on, or was raised from
  code: []
  tests: []
---

## Request

What is being asked and why, in the requester's words.

## Impact assessment

| Item | What changes |
|---|---|
| REQ-000 | |

**Entry stage:** product, because ...

## Dependencies

Other CRs that must merge first, and why. "None" when the CR branches from `master`.

## Implementation plan

Filled in at pre-development (PIPE-001) or at the start of development (PIPE-002). A configuration or content change entering PIPE-001 at development may say "not needed" with a reason.

1. Step, files touched, test specification cases it implements.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

Empty unless the item is handed to a person: what was tried, why it failed, open findings, branch.

## Outcome

Items created or changed, the PR, and any CRs raised as gaps.
