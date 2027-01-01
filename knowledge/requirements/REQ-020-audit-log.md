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
  decisions: [ADR-013, ADR-018]
  requirements: [REQ-001, REQ-015, REQ-016, REQ-017]
  designs: [ARCH-001, DES-001, DES-005, DES-008, DES-009, DES-011, DES-012, PRD-001]
  ux: [UX-002]
  test_specs: [TST-001, TST-005, TST-008, TST-009, TST-011, TST-012, TST-014]
  guides: [GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-010, CR-013]
  code: [observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/SpanAttribute.java, storage/src/main/java/io/artemis/storage/ShardStore.java]
  tests: [observability/src/test/java/io/artemis/observability/LogLineTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java]
acceptance:
  - AC1: Every administration operation that changes something (create or drop collection; node join, decommission, cancelled decommission, removal or forced removal; credential, recovery, permission, limit or quota change), every failed authentication and every permission denial is written to the audit log with time, identity, operation, target and outcome; AC4, AC6, AC8 and AC10 state the only exceptions
  - AC2: Audit events never contain secrets, vectors or metadata values
  - AC3: No client or administration operation edits or deletes audit events; events older than the retention period, 90 days by default and configurable (proposed), are removed automatically
  - AC4: On each node, the first 100 failed authentications, permission denials and refused administration requests of a minute are recorded one by one (proposed); further ones are combined into at most 100 events by client address and operation (proposed) and one event for the rest, each with the number of failures it stands for
  - AC5: No administration change takes effect without its audit event
  - AC6: While audit storage is unavailable, a node keeps up to 256 MiB of events (proposed); beyond that it counts failed authentications and denials in one event per operation
  - AC7: While audit storage is available, an event is stored there within 1 s (proposed), and a combined event within 1 s after its minute ends
  - AC8: A node that fails loses at most the counts of its current minute, and if it never returns also its events not yet stored; events of administration changes are never lost
  - AC9: While 10,000 administration events wait for audit storage (proposed), further administration changes are refused as unavailable, except revoking a credential, recovery and node removal
  - AC10: While a node cannot write its local audit file, a denial answered with collection-not-found (REQ-017 AC5) keeps that answer and is counted as AC4 combines events
---

## Why

Operators must be able to answer who changed what and who was refused (spec.md section 6.12).

## What

Artemis records sensitive operations in an append-only audit log.

## Out of scope

- Shipping audit events to an external system; operators collect the log with their own tools.

## Open questions

- (smari) Confirm the limits of 100 events and 100 combinations (AC4), the 256 MiB buffer (AC6), the 1 s (AC7) and the 10,000 waiting events (AC9), all proposed.
- (smari) Priority is raised from should to must (proposed), because REQ-017 AC4, a must, depends on it. Confirm.
- (smari) Should successful data reads of restricted collections also be audited? spec/12 mentions "access to restricted collections".
- (smari) Confirm the 90-day default retention (AC3, proposed).

AC10 was added on 2026-12-17 by smari's decision on CR-002, so that REQ-017 AC5 and AC1 agree when the audit file fails.
