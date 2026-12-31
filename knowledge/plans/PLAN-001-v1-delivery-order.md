---
id: PLAN-001
type: plan
title: Delivery order inside v1
status: approved
owner: smari
created: 2026-12-18
links:
  decisions: [ADR-021, ADR-022]
  requirements: [REQ-009, REQ-014, REQ-021]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013, PRD-001]
  test_specs: [TST-001, TST-002, TST-003, TST-004, TST-005, TST-006, TST-007, TST-008, TST-009, TST-010, TST-011, TST-012, TST-013, TST-014]
  changes: [CR-002, CR-003, CR-004, CR-005, CR-006, CR-007, CR-008, CR-010, CR-013, CR-014]
---

## Purpose

PRD-001 asks whether v1 should be cut into delivery milestones, and says this plan proposes an order. It does: v1 is built in five checkpoints, each of which runs, is tested against its specifications, and reduces a risk before the next one depends on it.

Every step is one development CR (AGENTS.md). Steps 1, 4 to 11 and 13 change protected areas: formats on disk, including checkpoints of the index, replication, topology, security and wire protocols. smari merges their code. It enters at development under PIPE-002, builds one design, and implements the cases of its test specification that its step can run (see "Which step runs a case"). The requirements stay at milestone `v1`; the checkpoints below are an order of work, not new milestones.

## Order

Modules are built from the bottom of ARCH-001's table upwards, so each one uses only modules that exist. Steps whose needs are met may run in parallel; the checking programs still run one at a time, within 3 GB and 6 cores.

| Step | Development CR builds | Design | Test specification | Needs |
|---|---|---|---|---|
| 0 | Proofs in a native image (below); done by CR-003 | ADR-010, ADR-014, ADR-015, DES-005, DES-010 | Its measurements, recorded in its CR | — |
| 1 | Record format and codec | DES-013 | TST-013 | — |
| 2 | Distances, in a new module `math` | DES-003 | TST-003 | — |
| 3 | Observability, in a new module `observability` | DES-011 | TST-011 | 2 |
| 4 | Storage, with the crash simulator | DES-005 | TST-005 | 1, 3 |
| 5 | Index and search inside a shard: the live graph, its tail and link batches (ADR-021, ADR-022) | DES-004 | TST-004 | 2, 3, 4 |
| 6 | Credentials, permissions and certificates | DES-012 | TST-012 | 3 |
| 7 | Messages between nodes | DES-010 | TST-010 | 3, 6 |
| 8 | Replication, with the simulator of ADR-006 | DES-007 | TST-007 | 5, 7 |
| 9 | Cluster records | DES-009 | TST-009 | 8 |
| 10 | Shard map and splits, creating the module `cluster` | DES-006 | TST-006 | 9 |
| 11 | Membership, placement and node removal, extending `cluster` | DES-008 | TST-008 | 10 |
| 12 | Queries; its cases run on nodes in one process, as steps 8 to 11 do | DES-002 | TST-002 | 11 |
| 13 | Client API and the node | DES-001 | TST-001 | 12 |
| 14 | The whole cluster and the benchmarks | ARCH-001 | TST-014 | 13 |

**Step 0** comes first because each proof can reopen a decision before anything depends on it:

| Proof | Asked by | A poor result reopens |
|---|---|---|
| The Vector API in a native image, and its speed | ADR-014 | ADR-014, ADR-004 |
| Micrometer, OpenTelemetry and the JSON log encoder in a native image | ADR-015 | ADR-015 |
| micronaut-grpc in a native image, refusing a message from its length before reading it | ADR-010, DES-010 | ADR-010, the limits of DES-010 |
| CRC32C and the block cache in a native image | DES-005, ADR-020 | ADR-020, ADR-004 |

Step 0 traces to its own CR, which records the results. It takes over the measurements that ADR-014 and ADR-015 give to "the first change" of a module; their next change notes that.

CR-003 carried out step 0. The image ran distances in cache at 57 to 68% of the virtual machine, so CR-004 moved production to the virtual machine (ADR-001). The proofs therefore gate no later step.

**Step 1 is on hold.** smari put it on hold on 2026-12-18 (CR-004). CR-004 does not change DES-013, so the hold can lift when smari says.

**Gates inside steps.** Step 5 starts with a trial under `tools/`, as `index-trial` did, on real embeddings. It measures inserting into a live graph while walks run, recall at the default effort, and codes of one bit for each component (ADR-021). It also measures the p99 of one search of one shard at recall 0.95, and the cost of applying link batches on a follower. Locally it uses 500,000 rows, within 3 GB; 2 million rows need smari's go-ahead or the reference cluster. Any of these reopens ADR-021 and ADR-022 before step 8: a rate below 1,500 rows per second per thread, recall below 0.95, a p99 above 1.0 ms, or batches above 5 µs per row.

Step 5 then runs a load of 30 minutes at 5,000 puts per second, and step 8 does not start until the tail stays under its limit. Locally the load replaces keys within a set of 500,000 rows, inside 3 GB; the full load runs on the reference cluster with smari's go-ahead. Step 8 runs the cases for leases of TST-007 before any other module relies on them. Step 4 measures the cost of the block cache that ADR-020 asks for.

## Which step runs a case

A case runs at the earliest step where every module it uses exists, and that step's CR implements it. All other cases run at their specification's own step. These cases move:

| Case | Uses | Runs at step |
|---|---|---|
| TST-013 F-1, F-2, I-2, I-3 | `ShardStore` | 4 |
| TST-003 I-2 | `observability` | 3 |
| TST-003 S-2, its deadline | `index` | 5 |
| TST-011 U-18: inserts, a full tail, index memory, vectors on disk | `index` | 5 |
| TST-011 U-6 and U-11, between nodes | `transport` | 7 |
| TST-011 U-18: held writes, reads without a lease | `replication` | 8 |
| TST-011 U-18: hedged searches | `query` | 12 |
| TST-012 I-2 | `transport` | 7 |
| TST-004 U-32 | `query` | 12 |
| TST-004 I-6, I-8 | `replication` | 8 |
| TST-010 I-1 | `replication` | 8 |
| TST-010 F-1, F-2 | `metadata`, to form a cluster | 9 |
| TST-007 I-3 | `metadata` | 9 |
| TST-007 I-4 | `query`, splits | 12 |
| TST-007 I-5 | the history checker of TST-014 | 14 |
| TST-006 I-2 | the plans of DES-008 | 11 |
| TST-006 U-5, F-1 to F-3 | writes and searches through every node, and rebalancing | 13 |
| TST-008 F-1 to F-3 | load from clients across five nodes | 13 |
| TST-009 F-1 to F-3 | the client API | 13 |
| TST-012 I-1, F-1, F-2 | `api`, `metadata` | 13 |
| TST-011 I-1, I-3, F-1 to F-3 | every module, and requests across nodes | 13 |
| TST-011 S-1, UC-1; P-1 under load; S-2 and S-4 with requests; U-10 and U-11 on the two ports | `api`, `query` | 13 |
| TST-011 U-14, the certificate that ends; U-15, joining and shutdown | `security`, `metadata`, `api` | 13 |
| TST-002 I-1 | the history checker of TST-014 | 14 |

## Checkpoints

| Checkpoint | After step | What runs | What it proves |
|---|---|---|---|
| A. Storage on one machine | 5 | A shard stores, finds and searches records on disk, and survives every crash the simulator tries | REQ-009 AC1 to AC4 for one replica; recall of REQ-021 AC1 for one shard; the gates of step 5 |
| B. Replicated shard | 8 | One shard on three replicas in the simulator and in one process, with leader changes and crashes | No acknowledged write lost (ADR-016); the recovery steps on the real code |
| C. One-node cluster | 13, with one node | A node serves every operation of UX-001 and UX-002 through gRPC (UX-002 O1) | The client contract; warm-up and readiness on the virtual machine (ADR-001) |
| D. Cluster | 13, with several nodes | The cases of TST-001 to TST-012 that start several nodes: forming, splits, rebalancing, failures and removal | REQ-010 to REQ-012 as the module specifications test them |
| E. v1 | 14 | Every case of TST-014, and the reference cluster meets REQ-021 | The v1 targets, under faults checked by the history checker |

Checkpoint C needs every module, because a one-node cluster already has a records group and shards of one replica (REQ-014 AC1). Steps 9 to 13 therefore first build what one node needs, and extend it for several nodes before checkpoint D.

## Risks

| Risk | Where it shows | What then |
|---|---|---|
| Inserting into a live graph is slower than 1,500 rows per second per thread, or recall falls short on real embeddings | Step 5, its trial | Reopen ADR-021 and ADR-022 before step 8 |
| Followers cannot keep up with link batches, or rows mapped by key cost too much | Step 8 | Let followers insert themselves, and measure the cost for REQ-021 AC6 |
| The lease misses a case in the simulator | Step 8 | Leaders use the read index of ADR-005 until ADR-023 is fixed; REQ-021 AC2 is then at risk |
| The recovery steps fail on the real code where the model passed | Step 8 | The simulator's seed reproduces it; fix the step and extend the checking program |
| The reference cluster does not exist yet | Checkpoint E | ARCH-001's open question: smari decides where the benchmarks run |

## Open questions

- (smari) Confirm this order and the five checkpoints (proposed).
- (smari) Should checkpoint C be released to anyone, as a single-node product, before checkpoint D? PRD-001 names no release before v1.
