---
id: REQ-003
type: requirement
title: Read a record by key
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-003]
  requirements: [REQ-002, REQ-007, REQ-013]
  designs: [ARCH-001, DES-002, DES-005, DES-013, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-005, TST-013, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-007, CR-013]
  code: [storage/src/main/java/io/artemis/storage/StorageEngine.java, storage/src/main/java/io/artemis/storage/CloseableIterator.java, storage/src/main/java/io/artemis/storage/RecordView.java, storage/src/main/java/io/artemis/storage/Memtable.java, storage/src/main/java/io/artemis/storage/MemtableMemory.java, storage/src/main/java/io/artemis/storage/Segment.java, storage/src/main/java/io/artemis/storage/SegmentWriter.java, storage/src/main/java/io/artemis/storage/SegmentReader.java, storage/src/main/java/io/artemis/storage/SegmentLayout.java, storage/src/main/java/io/artemis/storage/SpooledNumbers.java, storage/src/main/java/io/artemis/storage/Keys.java, storage/src/main/java/io/artemis/storage/Counted.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/ShardView.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/RecordViewTest.java, storage/src/test/java/io/artemis/storage/MemtableTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java]
acceptance:
  - AC1: A read by key returns the record's key, vector and metadata exactly as the last acknowledged put stored them
  - AC2: A read of a key that was never put, or was deleted, returns a not-found result, distinct from an error
  - AC3: A read on a collection that does not exist fails with collection-not-found
  - AC4: A read's consistency is the one REQ-013 AC1 defines, and the response states it (REQ-013 AC4)
---

## Why

Applications fetch a known record directly, without a similarity search (spec.md section 4, key lookup).

## What

A client reads one record by collection and key.

## Out of scope

- Reading several keys in one request.
- Range scans over keys for clients (the storage engine's ordered scan is internal).
