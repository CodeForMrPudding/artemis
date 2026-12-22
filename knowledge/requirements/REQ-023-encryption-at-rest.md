---
id: REQ-023
type: requirement
title: Encryption at rest
status: approved
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: [ADR-020, ADR-021]
  requirements: [REQ-009, REQ-018]
  designs: [ARCH-001, DES-005, PRD-001]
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
  - AC1: With at-rest encryption enabled, no record, index or log file on disk contains a vector, metadata value or payload in the clear
  - AC2: Encryption keys can be rotated with no request failing during the rotation
---

## Why

Some deployments must protect data on disks that leave their control. spec/12 asks whether this is v1 or later; spec.md does not list it as a goal.

## What

Artemis can encrypt everything it writes to disk.

## Out of scope

- Running a key management service; Artemis uses one the operator provides.

## Open questions

- (smari) Which key management service is assumed?
