---
id: REQ-002
type: requirement
title: Write records by key
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-003, ADR-004]
  requirements: [REQ-001, REQ-003, REQ-004, REQ-006, REQ-007, REQ-009, REQ-011, REQ-013, REQ-022, REQ-027]
  designs: [ARCH-001, DES-002, DES-005, DES-007, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-002, TST-005, TST-007, TST-013, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-007, CR-013]
  code: [storage/src/main/java/io/artemis/storage/Key.java, storage/src/main/java/io/artemis/storage/Vector.java, storage/src/main/java/io/artemis/storage/VectorRecord.java, storage/src/main/java/io/artemis/storage/StorageEngine.java, storage/src/main/java/io/artemis/storage/Payload.java, storage/src/main/java/io/artemis/storage/RecordCodec.java, storage/src/main/java/io/artemis/storage/RecordView.java, storage/src/main/java/io/artemis/storage/Utf8.java, storage/src/main/java/io/artemis/storage/Memtable.java, storage/src/main/java/io/artemis/storage/MemtableMemory.java, storage/src/main/java/io/artemis/storage/Segment.java, storage/src/main/java/io/artemis/storage/SegmentWriter.java, storage/src/main/java/io/artemis/storage/SegmentReader.java, storage/src/main/java/io/artemis/storage/SegmentLayout.java, storage/src/main/java/io/artemis/storage/SpooledNumbers.java, storage/src/main/java/io/artemis/storage/Keys.java, storage/src/main/java/io/artemis/storage/Counted.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/ShardView.java, storage/src/main/java/io/artemis/storage/Compactor.java, storage/src/main/java/io/artemis/storage/CompactionRules.java, storage/src/main/java/io/artemis/storage/CompactionQueue.java, storage/src/main/java/io/artemis/storage/RowMarks.java, storage/src/main/java/io/artemis/storage/SplitPoint.java]
  tests: [storage/src/test/java/io/artemis/storage/KeyTest.java, storage/src/test/java/io/artemis/storage/VectorTest.java, storage/src/test/java/io/artemis/storage/VectorRecordTest.java, storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/MemtableTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/CompactionTest.java, storage/src/test/java/io/artemis/storage/CompactionBenchmark.java, storage/src/test/java/io/artemis/storage/SplitTest.java]
acceptance:
  - AC1: A put with a key, a vector and metadata stores the record; a later read by that key returns the same key, the same vector bit for bit, and the same metadata
  - AC2: A put to a key that already holds a record replaces the whole record, vector and metadata together
  - AC3: A delete removes the record so a later read returns not-found; deleting an absent key succeeds and changes nothing
  - AC4: A key of 1 to 1024 bytes is accepted; an empty or longer key is rejected and the error states its length and the limit
  - AC5: A vector whose length differs from the collection's dimension is rejected and the error states both lengths
  - AC6: A vector with a NaN or infinite component is rejected and the error names the position of the first such component
  - AC7: Metadata is a map from field name to string value; metadata with more than 64 fields (proposed), a field name over 128 bytes (proposed) or a value over 1024 bytes (proposed) is rejected and the error names the limit exceeded
  - AC8: 'A put or delete returns success only after it is acknowledged as REQ-011 AC2 defines: durable on a majority of the shard''s replicas'
  - AC9: Repeating the same put or delete gives the same final state as doing it once, so a client may retry after a timeout
  - AC10: A put or delete on a collection that does not exist fails with collection-not-found and writes nothing
  - AC11: 'Disk space held by deleted or replaced records is reclaimed: after half the records of a shard are deleted, its disk use falls by at least 40% within 1 hour (proposed)'
---

## Why

Artemis stores vectors addressed by a key, like a key-value store (spec.md section 2). Applications need to add, replace and remove those records reliably, and they need a clear answer when input is invalid.

## What

A client puts a record (key, vector, metadata) into a collection, replacing any record with the same key, and deletes records by key. Keys are raw bytes. Vectors are float32 components, all finite, with the collection's dimension. Metadata is string-valued and is what filtered search (REQ-006) matches on.

## Out of scope

- Batch or bulk import of many records in one request (not requested yet).
- Conditional writes (put-if-absent, compare-and-set).
- Partial updates of metadata without resending the vector.
- Opaque payload bytes: REQ-022.

## Open questions

- (smari) Confirm the metadata limits (AC7) and the space-reclaim target (AC11), all proposed.
- (smari) Metadata values are strings today (`VectorRecord`). Should v1 also support numbers and booleans, which range filters (REQ-006) would need?
