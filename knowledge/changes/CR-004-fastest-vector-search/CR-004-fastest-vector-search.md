---
id: CR-004
type: change
title: Make Artemis the fastest vector database
status: draft
owner: smari
created: 2026-12-18
requested_by: smari
pipeline: PIPE-001
entry_stage: product
entry_step:
stage: intake
handoff:
links:
  requirements: [REQ-004, REQ-005, REQ-013, REQ-021]
  decisions: [ADR-001, ADR-005, ADR-009, ADR-014, ADR-020]
  designs: [ARCH-001, PRD-001, DES-002, DES-003, DES-004, DES-005, DES-007]
  ux: [UX-001]
  test_specs: [TST-003, TST-004, TST-014]
  guides: []
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-003]
  code: []
  tests: []
---

## Request

smari, 2026-12-18: "We need to be the fastest vector db on the planet. That is the goal. An LLM needs to perform a search and be able to get a result almost instantly."

Then, on the proposal to open this CR: "yes, open CR-004 and put step 1 on hold".

## Impact assessment

The goal changes what REQ-021 measures and how far it reaches. Every number in REQ-021 is still a proposal that smari has not set, so no approved target is lowered. Each decision below was sound for a p95 of 20 ms, and each costs time against a p99 of a few milliseconds.

**Product stage, changed here:**

| Item | What changes |
|---|---|
| REQ-021 | Sets the targets: a public benchmark, recall, p99 latency inside the server, and searches per second per core, against the fastest published results (Open questions) |
| PRD-001 | States the goal: the fastest vector database, so that an agent's search returns almost at once. It becomes the first principle that settles trade-offs of speed |
| REQ-013 | Decides whether a search is strong or bounded by default. A strong search costs a round trip to the shard's leader (ADR-005); REQ-013 already asks this of smari |
| REQ-005 | Checked, likely unchanged. Its scope excludes quantized vectors only "as a client-visible type". Compressed copies inside the index, with final scores from float32, still meet AC5 |
| REQ-004 | Checked for what a faster search may change in results: approximate results, partial results and their marking (AC11) |
| UX-001 | Changes only if the default consistency of a search or the recall setting of REQ-021 AC4 changes |

**Pre-development, planned.** Each is reopened only if the targets set here require it.

| Item | Question it reopens |
|---|---|
| ADR-001 | The virtual machine or a native image in production. CR-003 measured the image at 57 to 68% of the virtual machine for distances in cache |
| ADR-014, DES-003, TST-003 | Whether the fixed 32-lane order, which gives the same bits on every node, is worth its cost in speed |
| ADR-009, DES-004, TST-004 | Compressed vectors for the graph walk, with exact scores for the final list; fewer, larger graphs per shard |
| ADR-020, DES-005 | Whether search graphs and vectors stay in memory instead of a block cache read from disk |
| ADR-005, DES-007 | How a search gets a fresh enough view without a round trip to the leader |
| DES-002 | Fan-out to every shard: the slowest shard sets p99. Hedged requests to a second replica |
| ARCH-001 | The latency budget of a search, from 20 ms to the new target |
| TST-014 | A benchmark case for the targets of REQ-021 |
| PLAN-001 | Step 1 on hold (below); a benchmark step; the order of steps after the decisions |

**Entry stage:** product, under PIPE-001, because the change sets requirement targets and adds a product goal.

**What does not apply:** no guide changes until a design changes what clients or operators do. Code is untouched: the only product code is the stub module `storage` and the start-up of `node`.

## PLAN-001 step 1 on hold

smari put PLAN-001 step 1, the record format, on hold on 2026-12-18. The format depends on what this CR decides: compressed vectors beside float32 (ADR-009) and what stays in memory (ADR-020).

PLAN-001 itself is not edited now, because it is approved and an edit returns it to draft. The hold is recorded here: no work starts on step 1 until smari lifts it. CR-004 changes PLAN-001 at pre-development, with the steps the decisions require.

Step 0's open question, the block checksum (CR-003), is decided separately and does not wait for this CR.

## Dependencies

CR-003, unmerged. This CR uses CR-003's measurements of the virtual machine against the native image as evidence for ADR-001, and links it. The branch starts from `cr-003-native-image-proofs`, so the two CRs link each other without a conflict when both merge. CR-003 merges first; this branch is rebased on `master` after it.

## Implementation plan

Filled in at pre-development.

## Open questions

Each number is proposed in conversation by the agent on 2026-12-18. smari accepted the plan to open this CR with them as proposals, and sets them at the product stage.

1. (smari) **The benchmark.** VectorDBBench, the open-source benchmark behind the public leaderboard of vector databases, with its Cohere data sets of 1 million and 10 million vectors of dimension 768 (proposed).
2. (smari) **Latency.** p99 at most 2 ms inside the server, from request received to answer sent, at recall@10 of at least 0.95, on both data sets (proposed).
3. (smari) **Throughput.** The most searches per second per processor core of any system on that leaderboard, on the same class of hardware (proposed).
4. (smari) **What "fastest" is measured against:** which systems, and their published runs or runs repeated by us on the same machines.
5. (smari) **Where it is measured:** one node, or the reference cluster of REQ-021 with 3 replicas. The cluster adds replication and fan-out to every search.
6. (smari) **Write speed.** Does the goal also cover puts, or only searches? REQ-021 AC3 asks for 5,000 puts per second per shard leader (proposed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
