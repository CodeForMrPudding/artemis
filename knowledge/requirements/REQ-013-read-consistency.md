---
id: REQ-013
type: requirement
title: Read consistency
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-005, ADR-006, ADR-009, ADR-017, ADR-021, ADR-022, ADR-023]
  requirements: [REQ-002, REQ-003, REQ-004, REQ-011, REQ-021]
  designs: [ARCH-001, DES-002, DES-004, DES-005, DES-007, DES-011, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-004, TST-005, TST-007, TST-011, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-006, CR-013]
  code: [storage/src/main/java/io/artemis/storage/ShardView.java, storage/src/main/java/io/artemis/storage/StoreParts.java, storage/src/main/java/io/artemis/storage/ShardStore.java]
  tests: [storage/src/test/java/io/artemis/storage/ShardStoreTest.java]
acceptance:
  - AC1: A key read reflects every write to that key acknowledged before the read began (proposed)
  - AC2: 'By default (strong), a search reflects every write acknowledged before the search began: new and replaced records are eligible, and a record deleted by such a write never appears'
  - AC3: A search may ask for bounded consistency (proposed); it then reflects every write acknowledged at least 1 s (proposed) before it began, possibly missing later ones
  - AC4: Every read and search response states the consistency level it was served at; writes have no consistency level
---

## Why

Clients must know whether a write they just made is visible. spec.md section 9 leaves the consistency model open; this requirement fixes it from the client's side.

## What

Reads and searches are strongly consistent by default. Searches may opt into bounded staleness in exchange for lower latency and load spread across replicas.

smari confirmed strong as the default for search on 2026-12-18 (CR-004). REQ-021 measures its latency target at it.

## Out of scope

- Transactions across keys.
- Session guarantees beyond what strong reads already give.

## Open questions

- (smari) spec.md section 9 and spec/07 leave the consistency model open. Key reads that always see acknowledged writes (AC1) and an opt-in bounded search (AC3) are proposed. Confirm both.
- (smari) Confirm the 1 s staleness bound (AC3, proposed).
