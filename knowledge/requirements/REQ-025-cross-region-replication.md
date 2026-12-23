---
id: REQ-025
type: requirement
title: Cross-region replication
status: approved
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: []
  requirements: [REQ-011]
  designs: [ARCH-001, PRD-001]
  ux: []
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-006]
  code: []
  tests: []
acceptance:
  - AC1: A collection can be replicated to a second region, and reads there reflect writes from the first region within 5 s (proposed)
  - AC2: Losing a whole region loses no write acknowledged more than 5 s (proposed) before the loss
---

## Why

Applications in several regions want nearby reads and survival of a region outage. spec.md section 2 makes v1 single-region and names cross-region replication as a future extension.

## What

Artemis replicates collections across regions.

## Out of scope

- Active-active writes in several regions (spec.md section 2, non-goals).

## Open questions

- (smari) Confirm the 5 s lag for reads (AC1, proposed) and for region loss (AC2, proposed), and define failover behavior.
