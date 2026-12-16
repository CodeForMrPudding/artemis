---
id: REQ-020
type: requirement
title: Audit log
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-013, ADR-018]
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
  - AC1: Every administration operation that changes something (create or drop collection; node join, decommission, cancelled decommission, removal or forced removal; credential, recovery, permission, limit or quota change), every failed authentication and every permission denial is written to the audit log with time, identity, operation, target and outcome; AC4 and AC5 state the only exceptions
  - AC2: Audit events never contain secrets, vectors or metadata values
  - AC3: No client or administration operation edits or deletes audit events; events older than the retention period, 90 days by default and configurable (proposed), are removed automatically
  - AC4: Above 100 failed authentications and permission denials in one minute on one node (proposed), further ones are combined into events that carry a count, per client address and operation for up to 100 combinations (proposed) and in one event for the rest; while audit storage is unavailable and a node's 256 MiB buffer (proposed) is full, they are counted in one event per operation
  - AC5: No administration change is made without its audit event; a node that never returns may take failed authentications and denials not yet copied from it, normally those of its last 1 s (proposed), and a node that fails may lose the counts of its current minute
---

## Why

Operators must be able to answer who changed what and who was refused (spec.md section 6.12).

## What

Artemis records sensitive operations in an append-only audit log.

## Out of scope

- Shipping audit events to an external system; operators collect the log with their own tools.

## Open questions

- (smari) Confirm the limits of 100 events and 100 combinations and the 256 MiB buffer (AC4), and the 1 s (AC5), all proposed.
- (smari) Priority is raised from should to must (proposed), because REQ-017 AC4, a must, depends on it. Confirm.
- (smari) Should successful data reads of restricted collections also be audited? spec/12 mentions "access to restricted collections".
- (smari) Confirm the 90-day default retention (AC3, proposed).
