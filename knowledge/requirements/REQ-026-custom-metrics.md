---
id: REQ-026
type: requirement
title: Custom similarity metrics
status: approved
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: []
  requirements: [REQ-005]
  designs: [ARCH-001, DES-003, PRD-001]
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
  - AC1: An operator can register a metric under a new name; searches can then select it like a built-in metric
  - AC2: A custom metric that fails, returns a non-finite score or is still running at the request's deadline never crashes the node, and the search fails with an error naming the metric
---

## Why

spec/03 asks for an extensible interface so metrics beyond the four built-ins can be added later.

## What

Operators can add similarity metrics without changing Artemis itself.

## Out of scope

- Custom index algorithms.

## Open questions

- (smari) How custom metrics are delivered (plugin jar, expression) and sandboxed; spec/03 lists it as open.
