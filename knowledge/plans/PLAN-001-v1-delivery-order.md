---
id: PLAN-001
type: plan
title: Delivery order inside v1
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-009, REQ-014, REQ-021]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013, PRD-001]
  test_specs: [TST-001, TST-002, TST-003, TST-004, TST-005, TST-006, TST-007, TST-008, TST-009, TST-010, TST-011, TST-012, TST-013, TST-014]
  changes: [CR-002]
---

## Purpose

PRD-001 asks whether v1 should be cut into delivery milestones, and says this plan proposes an order. It does: v1 is built in five checkpoints, each of which runs, is tested against its specifications, and reduces a risk before the next one depends on it.

Every step is one development CR (AGENTS.md). It enters at development under PIPE-002, builds one design, and implements its whole test specification. The requirements stay at milestone `v1`; the checkpoints below are an order of work, not new milestones.

## Order

Modules are built from the bottom of ARCH-001's table upwards, so each one uses only modules that exist. Steps on the same row of a checkpoint can run in parallel.

| Step | Development CR builds | Design | Test specification | Needs |
|---|---|---|---|---|
| 0 | Proofs in a native image: the Vector API, Micrometer, OpenTelemetry and the JSON encoder, CRC32C speed, and whether gRPC can refuse a message by its length before reading it | ADR-014, ADR-015, DES-005, DES-010 | The measurements those items ask for | — |
| 1a | Record format and codec | DES-013 | TST-013 | — |
| 1b | Distances | DES-003 | TST-003 | 0 |
| 2 | Storage, with the crash simulator | DES-005 | TST-005 | 1a |
| 3 | Index and search inside a shard | DES-004 | TST-004 | 1b, 2 |
| 4a | Observability | DES-011 | TST-011 | 0 |
| 4b | Credentials, permissions and certificates | DES-012 | TST-012 | — |
| 5 | Messages between nodes | DES-010 | TST-010 | 4b |
| 6 | Replication, with the simulator of ADR-006 | DES-007 | TST-007 | 2, 3, 5 |
| 7 | Cluster records | DES-009 | TST-009 | 6 |
| 8a | Shard map and splits | DES-006 | TST-006 | 7 |
| 8b | Membership, placement and node removal | DES-008 | TST-008 | 7 |
| 9 | Queries | DES-002 | TST-002 | 8a |
| 10 | Client API and the node | DES-001 | TST-001 | 9, 8b, 4a |
| 11 | The whole cluster and the benchmarks | ARCH-001 | TST-014 | 10 |

Step 0 comes first because each proof can reopen a decision: a slow Vector API in a native image reopens ADR-014 and ADR-004, and a missing native-image library reopens ADR-015.

## Checkpoints

| Checkpoint | After step | What runs | What it proves |
|---|---|---|---|
| A. Storage on one machine | 3 | A shard stores, finds and searches records on disk, and survives every crash the simulator tries | REQ-009 AC1 to AC4 for one replica; the search targets of REQ-021 AC1 for one shard |
| B. Replicated shard | 6 | One shard on three replicas in the simulator and in one process, with leader changes and crashes | No acknowledged write lost (ADR-016); the recovery steps on the real code |
| C. One-node cluster | 10, with one node | A node serves every operation of UX-001 and UX-002 through gRPC (UX-002 O1) | The client contract; the native image of ADR-001 |
| D. Cluster | 10, with several nodes | Several nodes form a cluster, split, rebalance, survive failures and remove dead nodes | REQ-010 to REQ-012; TST-014 Integration |
| E. v1 | 11 | The reference cluster meets REQ-021, and every case of TST-014 passes | The v1 targets |

Checkpoint C needs every module, because a one-node cluster already has a records group and shards of one replica (REQ-014 AC1). Steps 7 to 10 therefore first build what one node needs, and extend it for several nodes before checkpoint D.

## Risks

| Risk | Where it shows | What then |
|---|---|---|
| The Vector API or a library does not work, or is slow, in a native image | Step 0 | Reopen ADR-014, ADR-015 or ADR-004 before step 1b or 4a |
| Graph building cannot keep up with 5,000 puts per second | Step 3 and checkpoint E | The budgets of DES-004; ADR-017 holds back compaction; reopen ADR-009 |
| The recovery steps fail on the real code where the model passed | Step 6 | The simulator's seed reproduces it; fix the step and extend the checking program |
| The reference cluster does not exist yet | Checkpoint E | ARCH-001's open question: smari decides where the benchmarks run |

## Open questions

- (smari) Confirm this order and the five checkpoints (proposed).
- (smari) Should checkpoint C be released to anyone, as a single-node product, before checkpoint D? PRD-001 names no release before v1.
