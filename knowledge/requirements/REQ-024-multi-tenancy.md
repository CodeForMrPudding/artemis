---
id: REQ-024
type: requirement
title: Multi-tenancy
status: approved
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: []
  requirements: [REQ-017, REQ-019]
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
  - AC1: No response to a tenant reveals the name, existence, count or content of another tenant's collections or records
  - AC2: While every other tenant uses up to its own limits (REQ-019), a tenant's p99 latency stays within 1.5 times (proposed) its p99 when it runs alone
---

## Why

Serving several customers from one cluster lowers cost, if their data stays isolated (spec.md section 6.12, "if/when supported").

## What

One cluster serves several tenants with isolated data and fair resource use.

## Out of scope

- v1 is single-tenant per cluster.

## Open questions

- (smari) Logical isolation only, or dedicated nodes per tenant?
- (smari) Confirm the 1.5 times latency limit (AC2, proposed).
