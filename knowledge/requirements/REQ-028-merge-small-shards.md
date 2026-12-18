---
id: REQ-028
type: requirement
title: Merging small shards
status: approved
owner: smari
created: 2026-12-16
priority: should
milestone: later
links:
  decisions: [ADR-005, ADR-008]
  requirements: [REQ-010, REQ-011]
  designs: [ARCH-001, DES-007, PRD-001]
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
  - AC1: Two shards that own neighbouring parts of the key space and both hold less than a quarter of the split threshold (proposed) merge into one
  - AC2: During a merge no read or write fails, and none takes more than 1 s (proposed) longer than it would otherwise
---

## Why

A search contacts every shard of its collection (REQ-010 AC6). A collection that shrinks a lot keeps the shards it had, so its searches do more work than its data needs.

## What

Artemis joins small neighbouring shards as data shrinks, without operator action.

## Out of scope

- v1 never merges shards. smari moved this from REQ-010 AC4 on 2026-12-16 and accepted the longer searches.

## Open questions

- (smari) Confirm the quarter of the split threshold (AC1) and the 1 s delay (AC2), both proposed.
