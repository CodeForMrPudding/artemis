---
id: REQ-019
type: requirement
title: Rate limits and quotas
status: draft
owner: smari
created: 2026-12-15
priority: should
milestone: v1
links:
  decisions: []
  requirements: [REQ-001, REQ-008]
  designs: [PRD-001]
  ux: [UX-001, UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: The operator can set a request rate limit per credential; a request over the limit is rejected with a retryable rate-limited error that says when to retry
  - AC2: The operator can set a storage quota per collection in records or bytes (proposed); a put that would exceed it is rejected with quota-exceeded, while reads and deletes still succeed
  - AC3: The operator can set a request quota per credential per day (proposed); a request beyond it is rejected with a retryable quota-exceeded error that says when the quota resets
---

## Why

One client must not starve others or fill the cluster (spec.md section 6.1).

## What

Operators limit request rates and request quotas per credential (spec/01) and storage per collection.

## Out of scope

- Billing or usage reporting.

## Open questions

- (smari) spec/01 asks for per-client request quotas (AC3). The per-collection storage quota (AC2) is proposed with no source; keep it?
- (smari) Is the per-day period for request quotas right?
