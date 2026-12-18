---
id: REQ-007
type: requirement
title: Query language
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-010]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-006, REQ-008]
  designs: [ARCH-001, DES-002, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: The statements for key lookup, put, delete and similarity search with optional metric, TOP and WHERE are accepted in the syntax UX-001 defines
  - AC2: A statement with a syntax error is rejected, and the error gives the character offset and what was expected there
  - AC3: Keywords and metric names are case-insensitive; keys, field names and values are case-sensitive (proposed)
  - AC4: Statement text up to 1 MiB (proposed) is accepted; longer text is rejected before parsing
  - AC5: Every statement has an equivalent structured API request (REQ-008) that gives the same result
  - AC6: Vector literals accept decimal and exponent notation and are read as the nearest float32 value
---

## Why

spec.md section 4 defines a small, predictable text syntax so a developer can write a lookup or a search in one line, from a shell or a client library.

## What

Artemis accepts statements in a small query language covering lookup, put, delete and similarity search, and reports syntax errors precisely.

## Out of scope

- SQL compatibility and joins (spec.md section 2, non-goals).
- Statements that create, drop or describe collections; those are structured requests only (REQ-001, UX-001; proposed).
- Multi-statement scripts and transactions.

## Open questions

- (smari) UX-001 changes the spec's search form from `GET "[0.12, ...]"` to an unquoted vector `GET [0.12, ...]` (proposed), because a quoted vector cannot be told apart from a quoted key, and makes the metric optional (REQ-004 AC3). Confirm.
- (smari) Confirm the case rules (AC3) and the 1 MiB text limit (AC4), both proposed.
- (smari) Collections are created, dropped and described through structured requests only, with no statements for it (Out of scope, proposed). Confirm.
