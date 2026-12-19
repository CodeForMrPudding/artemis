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
stage: product
handoff:
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-001, ADR-003, ADR-004, ADR-005, ADR-008, ADR-009, ADR-014, ADR-017, ADR-020]
  designs: [ARCH-001, PRD-001, DES-002, DES-003, DES-004, DES-005, DES-007, DES-009, DES-010, DES-011, DES-013]
  ux: [UX-001]
  test_specs: [TST-002, TST-003, TST-004, TST-005, TST-013, TST-014]
  guides: [GUIDE-001]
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

The goal changes what REQ-021 measures and how far it reaches. REQ-021 is approved, but every number in it is still marked proposed and listed for smari to set; this CR sets them. Each decision below was sound for a p95 of 20 ms, and each costs time against a p99 of a few milliseconds.

REQ-021, REQ-013 and PRD-001 are approved. Editing them returns each to draft, and the CR asks smari to approve them again at the end of the product stage. The same holds for any approved item changed later, at pre-development.

**Product stage, changed here:**

| Item | What changes |
|---|---|
| REQ-021 | Sets the targets: a public benchmark, recall, p99 latency inside the server, and searches per second per core, against the fastest published results (Open questions) |
| PRD-001 | States the goal: the fastest vector database, so that an agent's search returns almost at once. It becomes the first principle that settles trade-offs of speed |
| REQ-013 | Decides whether a search is strong or bounded by default. A strong search costs a round trip to the shard's leader (ADR-005); REQ-013 already asks this of smari |
| REQ-005 | Checked, likely unchanged. Its scope excludes quantized vectors only "as a client-visible type". Compressed copies inside the index, with final scores from float32, still meet AC5 |
| REQ-004 | Checked, likely unchanged: a response still says whether it is exact or approximate (AC11). Partial results are REQ-011 AC7 and do not change |
| REQ-006 | Checked: AC6 holds filtered searches to the recall target of REQ-021, so it follows whatever recall this CR sets |
| REQ-015 | Checked, likely unchanged: AC1 asks for latency by operation, which a 2 ms target needs as much as a 20 ms one |
| UX-001 | Changes only if the default consistency of a search or the recall setting of REQ-021 AC4 changes |

**Pre-development, planned.** Each is reopened only if the targets set here require it.

| Item | Question it reopens |
|---|---|
| ADR-001 | The virtual machine or a native image in production. CR-003 measured the image at 57 to 68% of the virtual machine for distances in cache |
| ADR-014, DES-003, TST-003 | Whether the fixed 32-lane order, which gives the same bits on every node, is worth its cost in speed |
| ADR-009, DES-004, TST-004 | Compressed vectors for the graph walk, with exact scores for the final list; fewer, larger graphs per shard |
| ADR-020, DES-005 | Whether search graphs and vectors stay in memory instead of a block cache read from disk |
| ADR-005, DES-007 | How a search gets a fresh enough view without a round trip to the leader |
| ADR-017 | New records are searched exactly until their segment has a graph. Under heavy writes, that scan adds to every search |
| ADR-008, ADR-003 | Checked, likely unchanged. Hash partitioning sends every search to every shard, which is why DES-002's fan-out matters. The log-structured engine stays |
| ADR-004 | Checked, likely unchanged: an index kept in memory still lives off the heap in little-endian form |
| DES-010 | A call between nodes takes 200 µs at p95. A 2 ms p99 leaves room for one such hop, not several |
| DES-011 | Histogram buckets start at 0.5 ms, and its overhead sentence measures against the 20 ms budget. Both change with the target |
| DES-009 | Checked, likely unchanged: 20 ms at p95 is for a change to the cluster records, not a search. The right-to-serve check takes 1 µs |
| DES-013, TST-013 | The record format of PLAN-001 step 1. It changes only if a compressed copy of the vector is stored in each record. Segments already store vectors apart from the rest of the record (DES-013), so a compressed copy would more likely live in segment files (DES-005) |
| TST-005 | Storage budgets: `get` 50 µs from the cache and 1 ms from the disk. They change with ADR-020 |
| TST-002 | Checked, likely unchanged: parsing a statement of 1 KiB takes 20 µs |
| DES-002 | Fan-out to every shard: the slowest shard sets p99. Hedged requests to a second replica |
| ARCH-001 | The latency budget of a search, from 20 ms to the new target |
| TST-014 | A benchmark case for the targets of REQ-021 |
| PLAN-001 | Step 1 on hold (below); a benchmark step; the order of steps after the decisions |

**Entry stage:** product, under PIPE-001, because the change sets requirement targets and adds a product goal.

**What does not apply:** no guide changes until a design changes what clients or operators do. GUIDE-001 changes if a search becomes bounded by default (REQ-013). Code is untouched: the only product code is the stub module `storage` and the start-up of `node`.

## PLAN-001 step 1 on hold

smari put PLAN-001 step 1, the record format, on hold on 2026-12-18. The hold is a precaution. DES-013 changes only if this CR stores a compressed copy of the vector in each record; compressed vectors in the index and an index kept in memory change DES-004 and DES-005, not the codec.

PLAN-001 itself is not edited now, because it is approved and an edit returns it to draft. The hold is recorded here: no work starts on step 1 until smari lifts it. An agent that starts development of a PLAN-001 step first checks the open CRs that link PLAN-001, this one among them. CR-004 changes PLAN-001 at pre-development, with the steps the decisions require.

Step 0's open question, the block checksum (CR-003), is decided separately and does not wait for this CR.

## Dependencies

CR-003, unmerged. This CR cannot wait for it: smari asked for it to open now, and it cites CR-003's Outcome, which exists only on CR-003's branch. This CR uses CR-003's measurements of the virtual machine against the native image as evidence for ADR-001, and links it. The branch starts from `cr-003-native-image-proofs`, so the two CRs link each other without a conflict when both merge. CR-003 merges first; this branch is rebased on `master` after it.

## Implementation plan

Filled in at pre-development.

## Open questions

Each number is proposed in conversation by the agent on 2026-12-18. smari accepted the plan to open this CR with them as proposals, and sets them at the product stage.

1. (smari) **The benchmark.** VectorDBBench, the open-source benchmark behind Zilliz's public leaderboard of vector databases, with its Cohere data sets of 1 million and 10 million vectors of dimension 768 (proposed).
2. (smari) **Latency.** p99 at most 2 ms inside the server, from request received to answer sent, at recall@10 of at least 0.95, on both data sets (proposed). This replaces both the percentile and the 20 ms of REQ-021 AC2. AC2's load of 100 searches per second is replaced by the load smari sets in question 3.
3. (smari) **Throughput.** The most searches per second per processor core of any system on that leaderboard, on the same class of hardware (proposed).
4. (smari) **What "fastest" is measured against:** which systems, and their published runs or runs repeated by us on the same machines.
5. (smari) **Where it is measured:** one node, or the reference cluster of REQ-021 with 3 replicas. The cluster adds replication and fan-out to every search.
6. (smari) **Write speed.** Does the goal also cover puts, or only searches? REQ-021 AC3 asks for 5,000 puts per second per shard leader (proposed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the impact search missed items that carry a latency, recall or memory choice: ADR-003, ADR-004, ADR-008, ADR-017, DES-009, DES-010, DES-011, DES-013, REQ-006, REQ-015, TST-002, TST-005, TST-013 | change-requests.md step 4; REQ-021 links | blocking | Fixed, verified in round 2: each is linked and in the impact assessment, checked or reopened |
| 1 | intake | requirement-fit | I1-2: the hold of step 1 claimed the record format depends on this CR, but DES-013 holds no compressed copy | PLAN-001; DES-013 | blocking | Fixed, verified in round 2: the hold is a precaution, with the one case that would change DES-013; DES-013 and TST-013 linked |
| 1 | intake | requirement-fit | I1-3 to I1-6: approved items return to draft when edited; REQ-004 AC11 is not about partial results; why this CR cannot wait for CR-003; a reader of PLAN-001 alone would miss the hold | STD-002; REQ-004; AGENTS.md | advisory | Fixed |
| 1 | intake | requirement-fit | I1-7 to I1-9: GUIDE-001 changes if search becomes bounded; the benchmark named as fact; the entry stage and cited figures confirmed | REQ-013; AGENTS.md | advisory | Fixed: GUIDE-001 linked, the leaderboard named as Zilliz's; nothing to fix in I1-9 |
| 2 | intake | requirement-fit | I2-1, I2-2: the round 1 rows went stale; question 2 did not say that AC2's percentile and load are both replaced | change-requests.md; REQ-021 AC2 | advisory | Fixed. Round 2 passed with no blocking findings, so the CR moves to product |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
