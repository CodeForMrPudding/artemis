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
  requirements: [REQ-008]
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
  - AC2: The operator can set a storage quota per collection in records or bytes; a put that would exceed it is rejected with quota-exceeded, while reads and deletes still succeed
---

## Why

One client must not starve others or fill the cluster (spec.md section 6.1).

## What

Operators limit request rates per credential and storage per collection.

## Out of scope

- Billing or usage reporting.
