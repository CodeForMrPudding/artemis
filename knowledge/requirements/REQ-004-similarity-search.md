---
id: REQ-004
type: requirement
title: Similarity search
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-002, ADR-008, ADR-009, ADR-014, ADR-017, ADR-021, ADR-022]
  requirements: [REQ-001, REQ-002, REQ-005, REQ-006, REQ-007, REQ-010, REQ-011, REQ-013, REQ-021, REQ-027]
  designs: [ARCH-001, DES-002, DES-003, DES-004, DES-005, DES-007, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-003, TST-004, TST-005, TST-007, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-008, CR-009, CR-011, CR-012, CR-013, CR-014]
  code: [math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/Kernel.java, math/src/main/java/io/artemis/math/PlainKernel.java, math/src/main/java/io/artemis/math/Kernel512.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/KnownAnswers.java, math/src/main/java/io/artemis/math/TopK.java, storage/src/main/java/io/artemis/storage/ShardView.java]
  tests: [math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/KnownAnswersTest.java, math/src/test/java/io/artemis/math/TopKTest.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java, storage/src/test/java/io/artemis/storage/ShardStoreTest.java]
acceptance:
  - AC1: A search with a query vector, a metric and k returns up to k records ordered from most to least similar under that metric, each with its key and score
  - AC2: When fewer than k records are eligible, an exact search returns all of them, ordered; an approximate search returns the ones it finds, at the recall REQ-021 AC1 sets
  - AC3: A search that names no metric uses the collection's default metric, and the response names the metric used
  - AC4: A search that names no k returns up to 10 (proposed) results; k from 1 to 1000 (proposed) is accepted and any other k is rejected with the range in the error
  - AC5: A query vector whose length differs from the collection's dimension, or that has a non-finite component, is rejected as for a put (REQ-002 AC5, AC6)
  - AC6: Records with equal scores are ordered by key in ascending unsigned byte order (proposed), so the same search over the same data always returns the same order
  - AC7: A search in exact mode returns the true top k, the same records and order as a brute-force comparison against every record
  - AC8: 'A search that does not ask for exact mode runs in approximate mode (proposed default) and meets the recall target of REQ-021, with one exception: a search on a metric with no index runs in exact mode (REQ-005 AC6)'
  - AC9: Each result includes the record's metadata; the vector is included only when the request asks for it (proposed)
  - AC10: An exact-mode search over a collection split across several shards returns the same result as over the same records held in one shard
  - AC11: Every search response states whether it was served in exact or approximate mode
---

## Why

Similarity search is why Artemis exists: find the stored vectors nearest to a query vector rather than an exact match (spec.md sections 1 and 4).

## What

A client sends a query vector, optionally a metric, a result count k, an exact or approximate mode and a metadata filter (REQ-006). Artemis returns the k most similar records with their scores. A record is eligible when it matches the filter, if there is one, and its vector can be compared under the metric (REQ-005 AC4). Approximate mode may still compare some records one by one, for example those not indexed yet; the response then still says approximate.

## Out of scope

- Paging or streaming through results beyond k (see Open questions).
- Searching several collections in one request.
- Hybrid keyword and vector search.

## Open questions

- (smari) Confirm the default k of 10 and the maximum of 1000 (AC4), both proposed.
- (smari) Is paging or streaming of large result sets needed in v1? spec/02 lists it as open.
- (smari) Confirm ties ordered by key (AC6, proposed), approximate as the default mode (AC8, proposed) and vectors returned only on request (AC9, proposed).
