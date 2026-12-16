---
id: REQ-027
type: requirement
title: Embedding provider hook
status: approved
owner: smari
created: 2026-12-15
priority: could
milestone: later
links:
  decisions: []
  requirements: [REQ-002, REQ-004]
  designs: [ARCH-001, PRD-001]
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
  - AC1: A collection can name an embedding provider; a put or search may then send text instead of a vector, and Artemis stores or searches the provider's vector
  - AC2: When the provider fails or times out, the request fails with an error naming the provider, and nothing is written
---

## Why

spec.md section 2 keeps embedding generation out of v1 but names an optional embedding-provider hook as a later module.

## What

Artemis can call an external embedding provider to turn text into vectors.

## Out of scope

- Running embedding models inside Artemis.

## Open questions

- (smari) Which providers, and who holds their credentials?
