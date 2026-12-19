---
id: REQ-021
type: requirement
title: Search quality and performance targets
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-001, ADR-003, ADR-004, ADR-008, ADR-009, ADR-014, ADR-017, ADR-020]
  requirements: [REQ-004, REQ-006, REQ-010]
  designs: [ARCH-001, DES-003, DES-004, DES-005, DES-006, DES-007, DES-010, DES-011, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-003, TST-004, TST-005, TST-006, TST-007, TST-010, TST-011, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-004]
  code: []
  tests: []
acceptance:
  - AC1: 'On the reference data set (proposed: 1 million vectors of dimension 768) approximate top-10 search under cosine at the default recall-versus-latency setting (proposed) reaches recall@10 of at least 0.95 (proposed) against exact search'
  - AC2: On the reference data set and cluster, the searches of AC1 answer at p95 within 20 ms (proposed) at 100 searches per second (proposed)
  - AC3: On the reference cluster, a shard leader sustains at least 5,000 puts per second (proposed) of 768-dimension vectors at the default sync policy
  - AC4: A collection exposes a recall-versus-latency setting, per collection and, overriding it, per search (proposed); on the reference data set, mean recall@10 at a higher setting is at least the mean recall@10 at a lower one
---

## Why

Approximate search trades accuracy for speed. Without numbers, neither the index choice nor its tuning can be judged (spec.md sections 6.3 and 6.4).

## What

Artemis meets stated recall, latency and write throughput targets on a reference data set and a reference cluster, and lets clients tune recall against latency. The reference cluster is 3 nodes with 3 replicas per shard, each node with 16 CPU cores, 64 GiB of memory and an NVMe disk (proposed).

## Out of scope

- Targets for exact mode, which is bounded by data size.
- GPU acceleration (spec/03, future).

## Open questions

- (smari) Every number here is a proposal: the data set and recall (AC1, proposed), the latency and load (AC2, proposed), the write rate (AC3, proposed) and the reference cluster (What). Set them.
- (smari) Confirm the recall-versus-latency setting per collection and per search (AC4, proposed).
- (smari) Which public benchmark data set, if any, should be the reference?
