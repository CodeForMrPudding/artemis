---
id: REQ-021
type: requirement
title: Search quality and performance targets
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-001, ADR-003, ADR-004, ADR-008, ADR-009, ADR-014, ADR-017, ADR-020]
  requirements: [REQ-004, REQ-006, REQ-009, REQ-010, REQ-013]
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
  - AC1: On each reference data set, approximate top-10 search under cosine at the default recall-versus-latency setting reaches recall@10 of at least 0.95 against exact search
  - AC2: On the reference cluster, the searches of AC1 sent one at a time, at strong consistency, the default of REQ-013, answer at p99 within 2 ms, measured inside the receiving node from the request received to the answer sent
  - AC3: On the reference cluster, a shard leader sustains at least 5,000 puts per second of 768-dimension vectors at the default sync policy
  - AC4: A collection exposes a recall-versus-latency setting, per collection and, overriding it, per search; on each reference data set, mean recall@10 at a higher setting is at least the mean recall@10 at a lower one
  - AC5: On each reference data set and the reference cluster, at recall@10 of at least 0.95, Artemis answers more searches per second per processor core than each compared system
  - AC6: 'On the reference cluster, Artemis loads each reference data set at more vectors per second per processor core than each compared system, at the default sync policy; each compared system acknowledges a write only after it is synced to disk, by the setting its documentation names for that, or else its most durable setting, which the report names'
  - AC7: On the reference cluster, with the first 90% (proposed) of each reference data set loaded, the searches of AC2 at the default recall-versus-latency setting answer at p99 within 4 ms and reach recall@10 of at least 0.95, while the rest of that data set is written to the same collection at half the vectors per second of the whole cluster that Artemis reached for that data set in AC6; recall is judged against exact search over the records acknowledged before each search began
---

## Why

Artemis aims to be the fastest vector database (PRD-001). An LLM that searches as a step of its work needs the result almost at once, and every millisecond adds to each step. Approximate search trades accuracy for speed, and without numbers neither the index nor its tuning can be judged (spec.md sections 6.3 and 6.4).

## What

Artemis meets recall and latency targets, and is faster than the compared systems at searching and at loading data. Clients can tune recall against latency. smari set the goal and the targets on 2026-12-18, and answered the open questions the same day (CR-004).

| Term | Meaning |
|---|---|
| Reference data sets | The Cohere sets of VectorDBBench, the open-source benchmark behind Zilliz's public leaderboard: 1 million and 10 million vectors of dimension 768 |
| Reference cluster | 3 nodes with 3 replicas per shard, each node with 16 processor cores, 128 GiB of memory and an NVMe disk. Every node then holds a full copy of both data sets, with their search graphs |
| Compared systems | The systems on that leaderboard that can run on the reference cluster, so managed services are left out. Of those, the three with the most searches per second at recall@10 of 0.95 or more. Three bounds the cost. The set is fixed when the measuring of a release starts, and the report names the leaderboard's date and each system's version. No other system counts for AC5 and AC6 |
| How it is measured | VectorDBBench, run by us against Artemis and each compared system on the same reference cluster, on a fully loaded data set. AC2 and AC5 run with no writes during the searches. AC7 runs them while the last part of the set is written, and measures only while writes run. Each system keeps 3 copies of the data where it can. One that cannot still runs on the same 3 nodes, and the report names its setting |
| Per processor core | Divided by all the cores of the cluster that the system runs on |

AC2 and AC7 measure latency as VectorDBBench does, with one search at a time. AC5 measures throughput with as many concurrent searches as give the most answers per second.

## Out of scope

- Targets for exact mode, which is bounded by data size.
- Time outside the receiving node: the network between client and node, and turning text into a vector (REQ-027).
- GPU acceleration (spec/03, future).

## Open questions

smari answered the seven questions of the product stage on 2026-12-18 (CR-004, Decisions). One question came from writing AC7:

- (smari) AC7 loads the first 90% (proposed) of each data set, then searches while the last 10% is written. On the 10 million set that is 1 million writes. Confirm the share.
