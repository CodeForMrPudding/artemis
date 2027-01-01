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
  decisions: [ADR-001, ADR-003, ADR-004, ADR-008, ADR-009, ADR-014, ADR-017, ADR-020, ADR-021, ADR-022, ADR-023]
  requirements: [REQ-004, REQ-006, REQ-009, REQ-010, REQ-013, REQ-011]
  designs: [ARCH-001, DES-003, DES-004, DES-005, DES-006, DES-007, DES-010, DES-011, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-003, TST-004, TST-005, TST-006, TST-007, TST-010, TST-011, TST-014, TST-002, TST-008]
  guides: [GUIDE-001]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-004, CR-005, CR-006, CR-008, CR-009, CR-010, CR-011, CR-012, CR-013, CR-014]
  code: [node/build.gradle.kts, math/src/main/java/io/artemis/math/Kernels.java, math/src/main/java/io/artemis/math/Kernel256.java, math/src/main/java/io/artemis/math/Codes.java, math/src/main/java/io/artemis/math/CodesVector.java, observability/src/main/java/io/artemis/observability/Meters.java, observability/src/main/java/io/artemis/observability/LogQueue.java, observability/src/main/java/io/artemis/observability/Spans.java, math/src/main/java/io/artemis/math/Kernel128.java, math/src/main/java/io/artemis/math/Kernel512.java, storage/src/main/java/io/artemis/storage/GroupMemory.java]
  tests: [math/src/test/java/io/artemis/math/KernelsBenchmark.java, math/src/test/java/io/artemis/math/CodesBenchmark.java, math/src/test/java/io/artemis/math/KnownAnswersBenchmark.java, observability/src/test/java/io/artemis/observability/RequestBenchmark.java, observability/src/test/java/io/artemis/observability/PortBenchmark.java, math/src/test/java/io/artemis/math/KernelCompilationTest.java, math/src/test/java/io/artemis/math/MixedLoadBenchmark.java, math/src/test/java/io/artemis/math/ScaledQueryTest.java, math/src/test/java/io/artemis/math/SmallSquaresTest.java, math/src/test/java/io/artemis/math/StartInFreshJvm.java, math/src/test/java/io/artemis/math/TinyComponentsBenchmark.java, storage/src/test/java/io/artemis/storage/StoreBenchmark.java]
acceptance:
  - AC1: On each reference data set, approximate top-10 search under cosine at the default recall-versus-latency setting reaches recall@10 of at least 0.95 against exact search
  - AC2: On the reference cluster, the searches of AC1 sent one at a time, at strong consistency, the default of REQ-013, answer at p99 within 2 ms, measured inside the receiving node from the request received to the answer sent
  - AC3: On the reference cluster, a shard leader sustains at least 5,000 puts per second of 768-dimension vectors at the default sync policy
  - AC4: A collection exposes a recall-versus-latency setting, per collection and, overriding it, per search; on each reference data set, mean recall@10 at a higher setting is at least the mean recall@10 at a lower one
  - AC5: On each reference data set and the reference cluster, at recall@10 of at least 0.95, Artemis answers more searches per second per processor core than each compared system
  - AC6: 'On the reference cluster, Artemis loads each reference data set at more vectors per second per processor core than each compared system, at the default sync policy; each compared system acknowledges a write only after it is synced to disk, by the setting its documentation names for that, or else its most durable setting, which the report names'
  - AC7: On the reference cluster, with the first 90% of each reference data set loaded, the searches of AC2 at the default recall-versus-latency setting answer at p99 within 4 ms and reach recall@10 of at least 0.95, while the rest of that data set is written to the same collection at half the vectors per second of the whole cluster that Artemis reached for that data set in AC6; recall is judged against exact search over the records acknowledged before each search began
  - AC8: On the cloud reference cluster in one zone, the searches of AC2 answer at p99 within 2 ms, measured as in AC2
  - AC9: On the cloud reference cluster in one zone, AC5 and AC6 hold per virtual processor against each compared system, each run by us on the same virtual machines
  - AC10: On the cloud reference cluster spread over three zones, one replica of each shard in each zone, the searches of AC2 answer at p99 within 4 ms (proposed), measured as in AC2; pre-development sets the number once the network between zones is measured
  - AC11: On the cloud reference cluster with the provider's network disks in place of the local disks, Artemis loads each reference data set, at the default sync policy, at no less than half (proposed) the vectors per second of the whole cluster that it reached for that data set on the local disks in AC9; the report names the disk type
  - AC12: On the cloud reference cluster spread over three zones, one replica of each shard in each zone, losing a whole zone loses no acknowledged write, and every shard serves reads and writes again once its leader failover ends (REQ-011 AC4)
---

## Why

Artemis aims to be the fastest vector database (PRD-001). An LLM that searches as a step of its work needs the result almost at once, and every millisecond adds to each step. Many operators run on a cloud provider's virtual machines, so the targets must hold there too, for the hardware those machines give. Approximate search trades accuracy for speed, and without numbers neither the index nor its tuning can be judged (spec.md sections 6.3 and 6.4).

## What

Artemis meets recall and latency targets, and is faster than the compared systems at searching and at loading data. Clients can tune recall against latency. smari set the goal and the targets on 2026-12-18 (CR-004), and added the cloud targets, AC8 to AC12, on 2026-12-22 (CR-006).

| Term | Meaning |
|---|---|
| Reference data sets | The Cohere sets of VectorDBBench, the open-source benchmark behind Zilliz's public leaderboard: 1 million and 10 million vectors of dimension 768 |
| Reference cluster | 3 nodes with 3 replicas per shard, each node with 16 processor cores, 128 GiB of memory and an NVMe disk. Every node then holds a full copy of both data sets, with their search graphs |
| Compared systems | The systems on that leaderboard that can run on the reference cluster, so managed services are left out. Of those, the three with the most searches per second at recall@10 of 0.95 or more. Three bounds the cost. The set is fixed when the measuring of a release starts, and the report names the leaderboard's date and each system's version. No other system counts for AC5 and AC6 |
| How it is measured | VectorDBBench, run by us against Artemis and each compared system on the same reference cluster, on a fully loaded data set. AC2 and AC5 run with no writes during the searches. AC7 runs them while the last part of the set is written. That run lasts as long as the writes, and every search made during them counts. Each system keeps 3 copies of the data where it can. One that cannot still runs on the same 3 nodes, and the report names its setting |
| Per processor core | Divided by all the cores of the cluster that the system runs on |
| Cloud reference cluster | 3 virtual machines of AWS type `i4i.4xlarge` (proposed), 3 replicas per shard. Each has 16 virtual processors, which are 8 cores with 2 threads each, 128 GiB of memory and one local NVMe disk of 3,750 GB (AWS documentation, 2026-12-22). All three sit in one zone of one region, unless a criterion spreads them over zones. Zones are labelled as failure domains (REQ-011 AC10) |
| Per virtual processor | Divided by all the virtual processors of the cluster that the system runs on, as the provider sells them. Used for the cloud reference cluster only |
| Local disks of a cloud machine | Instance storage: their data survives a restart, but is lost when the machine is stopped or its host fails. Durability then rests on the replicas (REQ-009 AC10) |

AC2, AC7, AC8 and AC10 measure latency as VectorDBBench does, with one search at a time. AC5 measures throughput with as many concurrent searches as give the most answers per second.

On the cloud reference cluster the compared systems are the same set, run the same way. A compared system's own managed service still does not count.

## Out of scope

- Targets for exact mode, which is bounded by data size.
- Time outside the receiving node: the network between client and node, and turning text into a vector (REQ-027).
- GPU acceleration (spec/03, future).
- Other cloud providers and machine types, until the targets hold on the cloud reference cluster.
- Searches between regions (REQ-025).

## Open questions

smari answered the seven questions of the product stage on 2026-12-18, and accepted AC7's split of 90% loaded and 10% written on 2026-12-21 (CR-004, Decisions).

- (smari) The machine type of the cloud reference cluster (proposed).
- (smari) AC10's 4 ms across zones and AC11's half the rate on network disks (proposed). Pre-development measures both and proposes an edit of REQ-021 if they differ.
