---
id: REQ-017
type: requirement
title: Authorization
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-001, REQ-014, REQ-016, REQ-020, REQ-024]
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
  - AC1: Permissions grant read, write or admin on a named collection, or cluster administration; a request without the needed permission is rejected with permission-denied and executes nothing
  - AC2: A permission change takes effect on every node within 10 s (proposed)
  - AC3: Listing collections returns only collections the caller can read
  - AC4: Every permission-denied response is written to the audit log
---

## Why

Different applications and people sharing a cluster need different access, and administration must be restricted (spec.md section 6.12).

## What

Each authenticated identity holds permissions per collection and for cluster administration, checked on every request.

## Out of scope

- Record-level permissions.
- Tenant isolation: REQ-024.
