---
id: REQ-005
type: requirement
title: Similarity metrics
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-009, ADR-014, ADR-021]
  requirements: [REQ-001, REQ-004, REQ-026]
  designs: [ARCH-001, DES-002, DES-003, DES-004, DES-013, PRD-001]
  ux: [UX-001]
  test_specs: [TST-002, TST-003, TST-004, TST-013, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-007, CR-008, CR-011, CR-012, CR-014]
  code: [storage/src/main/java/io/artemis/storage/Vector.java, storage/src/main/java/io/artemis/storage/RecordCodec.java, math/src/main/java/io/artemis/math/Metric.java, math/src/main/java/io/artemis/math/Magnitude.java, math/src/main/java/io/artemis/math/PreparedQuery.java, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/DoubleKernel.java, math/src/main/java/io/artemis/math/Scratch.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, math/src/test/java/io/artemis/math/KernelsTest.java, math/src/test/java/io/artemis/math/MetricTest.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java]
acceptance:
  - AC1: The metrics cosine, l2, dot and manhattan are each selectable by name per search and as a collection's default metric
  - AC2: 'Each result''s score is the metric''s value: cosine similarity, Euclidean distance, dot product or Manhattan distance; for cosine and dot a higher score is more similar, for l2 and manhattan a lower score is more similar, and results are always ordered most similar first'
  - AC3: A search naming an unknown metric is rejected and the error lists the supported metrics
  - AC4: Under cosine, an all-zero query vector is rejected, and stored all-zero vectors never appear in cosine results (proposed)
  - AC5: 'Scores for any vector up to the maximum dimension match a double-precision reference within 1e-5 (proposed): relative to the reference score for l2 and manhattan, relative to the product of the two vectors'' lengths for dot, and absolute for cosine'
  - AC6: A search on a metric that has no index in the collection is answered in exact mode, and the response says so
---

## Why

Different embedding models are trained for different notions of closeness. Clients must pick the metric that matches their vectors, per query (spec.md section 2).

## What

Artemis computes cosine similarity, Euclidean (L2) distance, dot product and Manhattan (L1) distance over float32 vectors, with a defined score and ordering for each.

## Out of scope

- User-defined metrics: REQ-026.
- Metrics over quantized or half-precision vectors as a client-visible type.
- GPU acceleration (spec/03 lists it as a future extension; it changes speed, not behavior).

## Open questions

- (smari) How should cosine treat all-zero vectors (AC4)? Rejecting the query and skipping stored zero vectors is proposed.
- (smari) Confirm the error bound of 1e-5 and how it is measured for each metric (AC5, proposed).
