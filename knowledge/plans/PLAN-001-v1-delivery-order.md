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
  changes: [CR-002, CR-003, CR-004]
---

## Purpose

PRD-001 asks whether v1 should be cut into delivery milestones, and says this plan proposes an order. It does: v1 is built in five checkpoints, each of which runs, is tested against its specifications, and reduces a risk before the next one depends on it.

Every step is one development CR (AGENTS.md). Steps 1, 4 to 11 and 13 change protected areas: formats on disk, including index files, replication, topology, security and wire protocols. smari merges their code. It enters at development under PIPE-002, builds one design, and implements the cases of its test specification that its step can run (see "Which step runs a case"). The requirements stay at milestone `v1`; the checkpoints below are an order of work, not new milestones.

## Order

Modules are built from the bottom of ARCH-001's table upwards, so each one uses only modules that exist. Steps whose needs are met may run in parallel; the checking programs still run one at a time, within 3 GB and 6 cores.

| Step | Development CR builds | Design | Test specification | Needs |
|---|---|---|---|---|
| 0 | Proofs in a native image (below) | ADR-010, ADR-014, ADR-015, DES-005, DES-010 | Its measurements, recorded in its CR | — |
| 1 | Record format and codec | DES-013 | TST-013 | — |
| 2 | Distances, in a new module `math` | DES-003 | TST-003 | 0 |
| 3 | Observability, in a new module `observability` | DES-011 | TST-011 | 0, 2 |
| 4 | Storage, with the crash simulator | DES-005 | TST-005 | 0, 1, 3 |
| 5 | Index and search inside a shard | DES-004 | TST-004 | 2, 3, 4 |
| 6 | Credentials, permissions and certificates | DES-012 | TST-012 | 3 |
| 7 | Messages between nodes | DES-010 | TST-010 | 0, 3, 6 |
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

**Gates inside steps.** Step 5 runs the 30-minute load of ADR-017 at 5,000 puts per second; step 8 does not start until it passes. Step 4 measures the cost of the block cache that ADR-020 asks for.

## Which step runs a case

A case runs at the earliest step where every module it uses exists, and that step's CR implements it. All other cases run at their specification's own step. These cases move:

| Case | Uses | Runs at step |
|---|---|---|
| TST-013 F-1, F-2, I-2, I-3 | `ShardStore` | 4 |
| TST-003 I-2 | `observability` | 3 |
| TST-012 I-2 | `transport` | 7 |
| TST-004 U-22 | `query` | 12 |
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
| TST-011 I-1, I-3, F-1 to F-3, and the part of I-2 that repeats F-1 to F-3 | every module, and requests across nodes | 13 |
| TST-002 I-1 | the history checker of TST-014 | 14 |

## Checkpoints

| Checkpoint | After step | What runs | What it proves |
|---|---|---|---|
| A. Storage on one machine | 5 | A shard stores, finds and searches records on disk, and survives every crash the simulator tries | REQ-009 AC1 to AC4 for one replica; recall of REQ-021 AC1 for one shard; the gate of ADR-017 |
| B. Replicated shard | 8 | One shard on three replicas in the simulator and in one process, with leader changes and crashes | No acknowledged write lost (ADR-016); the recovery steps on the real code |
| C. One-node cluster | 13, with one node | A node serves every operation of UX-001 and UX-002 through gRPC (UX-002 O1) | The client contract; the native image of ADR-001 |
| D. Cluster | 13, with several nodes | The cases of TST-001 to TST-012 that start several nodes: forming, splits, rebalancing, failures and removal | REQ-010 to REQ-012 as the module specifications test them |
| E. v1 | 14 | Every case of TST-014, and the reference cluster meets REQ-021 | The v1 targets, under faults checked by the history checker |

Checkpoint C needs every module, because a one-node cluster already has a records group and shards of one replica (REQ-014 AC1). Steps 9 to 13 therefore first build what one node needs, and extend it for several nodes before checkpoint D.

## Risks

| Risk | Where it shows | What then |
|---|---|---|
| A library or the Vector API fails, or is slow, in a native image | Step 0 | Reopen the decision named above before the step that needs it |
| Graph building cannot keep up with 5,000 puts per second | Step 5, the gate of ADR-017 | Reopen ADR-009 before step 8 |
| The recovery steps fail on the real code where the model passed | Step 8 | The simulator's seed reproduces it; fix the step and extend the checking program |
| The reference cluster does not exist yet | Checkpoint E | ARCH-001's open question: smari decides where the benchmarks run |

## Open questions

- (smari) Confirm this order and the five checkpoints (proposed).
- (smari) Should checkpoint C be released to anyone, as a single-node product, before checkpoint D? PRD-001 names no release before v1.
