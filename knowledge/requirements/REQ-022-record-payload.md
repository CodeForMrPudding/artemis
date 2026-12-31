---
id: REQ-022
type: requirement
title: Record payload
status: approved
owner: smari
created: 2026-12-15
priority: should
milestone: v1
links:
  decisions: []
  requirements: [REQ-002]
  designs: [ARCH-001, DES-002, DES-013, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-013, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-007, CR-013]
  code: [storage/src/main/java/io/artemis/storage/Payload.java, storage/src/main/java/io/artemis/storage/VectorRecord.java, storage/src/main/java/io/artemis/storage/RecordCodec.java]
  tests: [storage/src/test/java/io/artemis/storage/PayloadTest.java, storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java]
acceptance:
  - AC1: A put may carry opaque payload bytes of up to 1 MiB (proposed); a read by key returns them unchanged
  - AC2: Search results include the payload only when the request asks for it (proposed)
  - AC3: Payload bytes are never searched or filtered on
---

## Why

spec.md section 3 defines a record as key, vector, metadata and optional payload, so an application can keep the source document next to its vector.

## What

A record may hold opaque payload bytes alongside its metadata.

## Out of scope

- Searching or filtering on payload content.

## Open questions

- (smari) Confirm payload is v1; the storage data model (`VectorRecord`) defers it today.
- (smari) Confirm the 1 MiB limit (AC1, proposed) and payload in search results only on request (AC2, proposed).
