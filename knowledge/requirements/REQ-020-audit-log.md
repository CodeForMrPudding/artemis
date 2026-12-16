---
id: REQ-020
type: requirement
title: Audit log
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-018]
  requirements: [REQ-001, REQ-015, REQ-016, REQ-017]
  designs: [ARCH-001, PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: Every administration operation that changes something (create or drop collection; node join, decommission, cancelled decommission, removal or forced removal; credential, recovery, permission, limit or quota change), every failed authentication and every permission denial is written to the audit log with time, identity, operation, target and outcome
  - AC2: Audit events never contain secrets, vectors or metadata values
  - AC3: No client or administration operation edits or deletes audit events; events older than the retention period, 90 days by default and configurable (proposed), are removed automatically
---

## Why

Operators must be able to answer who changed what and who was refused (spec.md section 6.12).

## What

Artemis records sensitive operations in an append-only audit log.

## Out of scope

- Shipping audit events to an external system; operators collect the log with their own tools.

## Open questions

- (smari) Priority is raised from should to must (proposed), because REQ-017 AC4, a must, depends on it. Confirm.
- (smari) Should successful data reads of restricted collections also be audited? spec/12 mentions "access to restricted collections".
- (smari) Confirm the 90-day default retention (AC3, proposed).
