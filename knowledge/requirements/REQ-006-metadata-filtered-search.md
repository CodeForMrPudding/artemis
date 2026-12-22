---
id: REQ-006
type: requirement
title: Metadata-filtered search
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-009, ADR-021]
  requirements: [REQ-002, REQ-004, REQ-007, REQ-021]
  designs: [ARCH-001, DES-002, DES-004, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-004, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004]
  code: []
  tests: []
acceptance:
  - AC1: A search with the filter field = value returns only records whose metadata has that field with exactly that value, ordered as REQ-004 defines
  - AC2: In exact mode, a filtered search returns min(k, number of eligible records) results (REQ-004 defines eligible); a filter never makes an exact search return fewer records than are eligible
  - AC3: Several equality conditions joined with AND (proposed) return only records matching all of them
  - AC4: A filter on a field that no record has returns an empty result, not an error (proposed)
  - AC5: 'Filter values compare as exact strings: case-sensitive and byte-equal in UTF-8'
  - AC6: In approximate mode, a filtered search meets the recall target of REQ-021 measured against an exact filtered search
---

## Why

Applications rarely want the nearest vectors overall; they want the nearest among a subset, such as products in one category (spec.md section 3, `WHERE category = "shoes"`).

## What

A search may carry a filter over metadata. Only records that match the filter are eligible results.

## Out of scope

- OR, NOT, ranges, prefix or full-text conditions (see Open questions).
- Filters without a query vector (metadata-only queries).

## Open questions

- (smari) Is equality with AND (AC3, proposed) enough for v1? spec/02 asks between equality only and ranges or booleans.
- (smari) Are metadata fields schemaless (proposed, matching `VectorRecord` today) or declared per collection, as spec/09 suggests ("metadata schema/indexed fields")? AC4 (proposed) follows from schemaless fields and conflicts with spec/02, which validates that "filter references valid metadata fields".
