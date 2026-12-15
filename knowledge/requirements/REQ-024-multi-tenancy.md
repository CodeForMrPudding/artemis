---
id: REQ-024
type: requirement
title: Multi-tenancy
status: draft
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: []
  requirements: [REQ-017]
  designs: [PRD-001]
  ux: []
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: A tenant can never read, list or infer another tenant's collections or records
  - AC2: One tenant's load cannot push another tenant's p99 latency beyond its own limits
---

## Why

Serving several customers from one cluster lowers cost, if their data stays isolated (spec.md section 6.12, "if/when supported").

## What

One cluster serves several tenants with isolated data and fair resource use.

## Out of scope

- v1 is single-tenant per cluster.

## Open questions

- (smari) Logical isolation only, or dedicated nodes per tenant?
