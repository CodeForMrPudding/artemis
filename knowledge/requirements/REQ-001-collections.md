---
id: REQ-001
type: requirement
title: Collections
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-007]
  requirements: [REQ-002, REQ-004, REQ-005, REQ-007, REQ-008, REQ-014, REQ-017, REQ-019, REQ-020]
  designs: [ARCH-001, DES-002, DES-003, DES-005, DES-006, DES-009, DES-013, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-003, TST-005, TST-006, TST-009, TST-013, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-007, CR-008, CR-011, CR-013]
  code: [storage/src/main/java/io/artemis/storage/VectorRecord.java, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/PlainKernel.java, math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel128.java, storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/Compactor.java, storage/src/main/java/io/artemis/storage/CompactionRules.java, storage/src/main/java/io/artemis/storage/CompactionQueue.java, storage/src/main/java/io/artemis/storage/RowMarks.java]
  tests: [storage/src/test/java/io/artemis/storage/VectorRecordTest.java, storage/src/test/java/io/artemis/storage/RecordCodecTest.java, math/src/test/java/io/artemis/math/KernelsTest.java, storage/src/test/java/io/artemis/storage/LogCrashTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/StoreCrashTest.java, storage/src/test/java/io/artemis/storage/CompactionTest.java]
acceptance:
  - AC1: Creating a collection with a name, a dimension and a default metric makes it available for writes and searches
  - AC2: Creating a collection whose name already exists is rejected, and the existing collection and its records are unchanged
  - AC3: A collection name of 1 to 64 characters from ASCII letters, digits, '_' and '-', starting with a letter, is accepted (proposed); any other name is rejected and the error states the rule
  - AC4: A dimension from 1 to 4096 (proposed) is accepted; a dimension outside that range is rejected and the error states the range
  - AC5: Listing collections returns every collection visible to the caller (REQ-017 AC3) exactly once, with its name, its dimension and the permissions the caller holds on it
  - AC6: Dropping a collection removes it and all its records; later reads, writes and searches on it fail with collection-not-found, and dropping an absent collection fails the same way
  - AC7: No operation changes a collection's dimension after creation; creating a collection under an existing name with a different dimension is rejected as in AC2
  - AC8: Once create or drop returns success, every node that serves requests treats the collection as existing or absent accordingly; a node that was down or cut off learns of the change before it serves that collection again
  - AC9: Creating and dropping a collection need cluster admin (proposed); describing it needs any permission on it
  - AC10: Describing a collection returns its name, dimension, default metric, index configuration, the permissions the caller holds on it, and its record count (record count proposed)
---

## Why

Vectors only compare meaningfully when they share a dimension and a metric. A collection groups records with the same dimension, default metric and index configuration, the way a table groups rows (spec.md section 3). It is also the unit that permissions (REQ-017) and quotas (REQ-019) apply to.

## What

Clients create, describe, list and drop collections. A collection has a name, a fixed dimension, a default similarity metric (REQ-005) and an index configuration. Every record belongs to exactly one collection.

## Out of scope

- Renaming a collection.
- Changing the index configuration or default metric of an existing collection (see Open questions).
- Collections that hold vectors of different dimensions.

## Open questions

- (smari) Confirm the name rule (AC3) and the dimension range 1 to 4096 (AC4), both proposed.
- (smari) Can the default metric or index configuration change after creation, for example with a background rebuild? spec/09 asks whether schema changes are versioned.
- (smari) Should index configuration be part of this requirement's interface, or chosen automatically until the decision on the v1 index (ADR-009, planned in CR-002) settles the knobs?
- (smari) Is the record count in a description (AC10, proposed) wanted?
- (smari) Creating and dropping need cluster admin (AC9, proposed), because no collection permission can exist before the collection does. Or add a separate create-collection permission?
