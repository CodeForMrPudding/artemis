---
id: REQ-019
type: requirement
title: Rate limits and quotas
status: approved
owner: smari
created: 2026-12-15
priority: should
milestone: v1
links:
  decisions: [ADR-019]
  requirements: [REQ-001, REQ-008, REQ-024]
  designs: [ARCH-001, DES-001, DES-005, DES-007, DES-009, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-005, TST-007, TST-009, TST-013, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-006, CR-007, CR-013, CR-014]
  code: [storage/src/main/java/io/artemis/storage/RecordCodec.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java]
acceptance:
  - AC1: The operator can set a request rate limit per credential; a request over the limit is rejected with a retryable rate-limited error that says when to retry
  - AC2: The operator can set a storage quota per collection in records or bytes (proposed); a put that would exceed it is rejected with storage-quota-exceeded, while reads and deletes still succeed
  - AC3: The operator can set a request quota per credential per day, reset at 00:00 UTC (proposed); a request beyond it is rejected with a retryable request-quota-exceeded error that says when the quota resets
  - AC4: The operator can read back every limit and quota in force (proposed)
  - AC5: Rate limits and request quotas never reject an administration operation from a caller who holds cluster admin, so a limit cannot lock administration out (proposed)
---

## Why

One client must not starve others or fill the cluster (spec.md section 6.1).

## What

Operators limit request rates and request quotas per credential (spec/01) and storage per collection.

## Out of scope

- Billing or usage reporting.

## Open questions

- (smari) spec/01 asks for per-client request quotas (AC3). The per-collection storage quota (AC2, proposed) has no source; keep it?
- (smari) Is a daily period with a reset at 00:00 UTC right for request quotas (AC3, proposed)?
- (smari) Confirm reading limits back (AC4, proposed) and exempting cluster administration from limits (AC5, proposed).
