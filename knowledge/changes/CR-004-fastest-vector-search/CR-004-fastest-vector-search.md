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
stage: pre-development
handoff:
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-009, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-001, ADR-003, ADR-004, ADR-005, ADR-008, ADR-009, ADR-014, ADR-017, ADR-020, ADR-021, ADR-022, ADR-023]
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

REQ-021, PRD-001 and REQ-013 were approved; editing them returned each to draft, and the CR asks smari to approve them again. REQ-009 got only back-links, so it stays approved. The same holds for any approved item changed later, at pre-development.

**Product stage, changed here:**

| Item | What changes |
|---|---|
| REQ-021 | Sets the targets: a public benchmark, recall, p99 latency inside the server, searches per second per core and loading speed, against our own runs of the compared systems (Decisions) |
| PRD-001 | States the goal: the fastest vector database, so that an agent's search returns almost at once. It becomes principle 5, which settles trade-offs of speed |
| REQ-013 | Confirms strong as the default for search (AC2), on smari's answer. A strong search costs a round trip to the shard's leader (ADR-005), measured at pre-development |
| REQ-005 | Checked, likely unchanged. Its scope excludes quantized vectors only "as a client-visible type". Compressed copies inside the index, with final scores from float32, still meet AC5 |
| REQ-004 | Checked, likely unchanged: a response still says whether it is exact or approximate (AC11). Partial results are REQ-011 AC7 and do not change |
| REQ-009 | Checked, unchanged: loading is now compared with other systems (REQ-021 AC6), but only at the default sync policy, so an acknowledged write stays durable |
| REQ-006 | Checked: AC6 holds filtered searches to the recall target of REQ-021, so it follows whatever recall this CR sets |
| REQ-015 | Checked, likely unchanged: AC1 asks for latency by operation, which a 2 ms target needs as much as a 20 ms one |
| UX-001 | Checked, unchanged: search stays strong by default, and REQ-021 AC4 keeps its meaning |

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

**What does not apply:** no guide changes until a design changes what clients or operators do. GUIDE-001 stays as it is, because search stays strong by default (REQ-013). Code is untouched: the only product code is the stub module `storage` and the start-up of `node`.

## Decisions

Made by smari on 2026-12-18, in conversation, on the open questions of intake.

| Question | Decision |
|---|---|
| The targets (questions 1 to 3) | Accepted: VectorDBBench's Cohere sets of 1 million and 10 million vectors; p99 at most 2 ms inside the server at recall@10 of at least 0.95; the most searches per second per processor core |
| What "fastest" is measured against (question 4) | Our own runs of the compared systems, on the same machines as Artemis |
| Where it is measured (question 5) | The reference cluster, with 3 replicas |
| Write speed (question 6) | The goal covers writes as well as searches |

**At the product stage:** REQ-021 takes the targets, with loading compared as AC6. PRD-001 gains the goal as principle 5.

Made by smari on 2026-12-18, in conversation, on the open questions of the product stage. smari accepted each recommendation.

| Question | Decision |
|---|---|
| Default consistency of a search (REQ-013) | Strong. REQ-021 AC2 is measured at it. Pre-development measures what the trip to the leader costs |
| Reference cluster (REQ-021) | 128 GiB of memory per node, so that every node holds both data sets with their graphs |
| Searches during writes (REQ-021) | A new criterion, AC7: p99 within 4 ms while loading at half the AC6 rate |
| Compared systems (REQ-021) | The three self-hostable systems on the leaderboard with the most searches per second at recall@10 of 0.95 or more |
| Durability of the compared systems (REQ-021 AC6) | As written: each acknowledges a write only once it is synced to disk |
| Write rate of a shard leader (REQ-021 AC3) | Kept as a floor of 5,000 puts per second, beside AC6 |
| Recall-versus-latency setting (REQ-021 AC4) | Confirmed, per collection and per search |
| Order of principles (PRD-001) | Confirmed: speed gives way to durability and to correct answers |
| AC7's split (REQ-021), 2026-12-21, after round 3 | Accepted: load the first 90% of each data set, then search while the last 10% is written. No minimum length for the run |

## PLAN-001 step 1 on hold

smari put PLAN-001 step 1, the record format, on hold on 2026-12-18. The hold is a precaution. DES-013 changes only if this CR stores a compressed copy of the vector in each record; compressed vectors in the index and an index kept in memory change DES-004 and DES-005, not the codec.

PLAN-001 itself is not edited now, because it is approved and an edit returns it to draft. The hold is recorded here: no work starts on step 1 until smari lifts it. An agent that starts development of a PLAN-001 step first checks the open CRs that link PLAN-001, this one among them. CR-004 changes PLAN-001 at pre-development, with the steps the decisions require.

Step 0's open question, the block checksum (CR-003), is decided separately and does not wait for this CR.

## Dependencies

CR-003, unmerged. This CR cannot wait for it: smari asked for it to open now, and it cites CR-003's Outcome, which exists only on CR-003's branch. This CR uses CR-003's measurements of the virtual machine against the native image as evidence for ADR-001, and links it. The branch starts from `cr-003-native-image-proofs`, so the two CRs link each other without a conflict when both merge. CR-003 merges first; this branch is rebased on `master` after it.

## Design direction (pre-development)

smari gave the design a free hand on 2026-12-21: "You have full creative freedom to come up with any sort of design that can reduce the amount of latency while maintaining enterprise grade data reliability." PRD-001 principle 5 sets the order: durability and correct answers come before speed.

The v1 design spends its time in five places. Each move below removes one, and the items it changes follow.

| Where time goes today | Move | Items |
|---|---|---|
| A native image runs in-cache distances at 57 to 68% of the virtual machine, and CRC32C at 8% (CR-003) | Production runs on the virtual machine, with a collector whose pauses stay under 1 ms | ADR-001 amended; ARCH-001; GUIDE-002 |
| About 10 graphs per shard, each walked with the full `ef`; 42,000 memtable records and up to 200,000 rows without a graph scanned exactly | One graph per shard, changed in place and held in memory. New records join it right after apply; the few not yet in it are scanned on codes | ADR-021 and ADR-022, replacing ADR-009 and ADR-017; DES-004; DES-005 |
| Vectors read through the block cache, each access held and released | Codes, links and full vectors of the searched shards stay in memory, loaded with checked reads. Nothing is mapped | ADR-020 amended; DES-005 |
| A strong search confirms a read index: a round trip to a majority | Shard leaders answer searches under a leader lease, with no round trip. A slow leader is hedged by a follower with a read index | ADR-005 amended; DES-002; DES-007 |
| Every replica builds its own graphs: three times the work for each record | The leader builds; followers load its graph checkpoints and keep them warm | ADR-021; DES-007; DES-004 |

**Unchanged:** the record format (DES-013), the log, segments and manifest (ADR-003), Raft's safety rules, off-heap little-endian data (ADR-004) and the fixed 32 lanes (ADR-014). Every score that leaves a shard still comes from the full vectors.

**Why reliability holds.** A graph is derived data: it is rebuilt from the records when it is lost or damaged, and it only chooses candidates. A leader lease counts on a clock that is never set, with a margin for drift, and compares the clock of the day as ADR-007 does. A leader takes its view first and checks its lease after, so a pause between the two cannot serve old data.

**Added to the impact.** DES-006: a new collection starts with one shard for each node, so writes reach every leader at once. DES-008: leaders spread evenly, since they now answer every strong search, and placement counts memory as well as disk. DES-013 does not change, so the hold on PLAN-001 step 1 can be lifted (smari).

## Implementation plan

Filled in at pre-development.

## Open questions

Questions 1 to 6 of intake and the eight of the product stage were answered by smari on 2026-12-18 (Decisions). smari accepted AC7's split of 90% and 10% on 2026-12-21. PRD-001 keeps one older question, on delivery milestones, which this CR does not touch.

## Known to be out of date until pre-development

These linked items still state the old targets. They are changed at pre-development, once REQ-021 is approved:

- ARCH-001: the search budget divides a p95 of 20 ms at 100 searches per second, and the write rate cites REQ-021 AC3.
- TST-014: P-1 uses 1 million vectors only; P-2 tests a p95 of 20 ms; no case covers AC5, AC6 or AC7. AC7's run on the 1 million set is short, so TST-014 sets a minimum number of searches.
- ADR-017: "Search speed under heavy writes has no target yet"; AC7 now sets one.
- ADR-009 and DES-004: both still cite a p95 of 20 ms. DES-004 gives 25 ms at p95 with 200,000 rows without a graph, far above AC7's 4 ms at p99. Shrinking or speeding up the part without a graph is a risk pre-development must resolve.

UX-001 and GUIDE-001 cite only REQ-021 AC4, whose meaning is unchanged, so they stay as they are.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the impact search missed items that carry a latency, recall or memory choice: ADR-003, ADR-004, ADR-008, ADR-017, DES-009, DES-010, DES-011, DES-013, REQ-006, REQ-015, TST-002, TST-005, TST-013 | change-requests.md step 4; REQ-021 links | blocking | Fixed, verified in round 2: each is linked and in the impact assessment, checked or reopened |
| 1 | intake | requirement-fit | I1-2: the hold of step 1 claimed the record format depends on this CR, but DES-013 holds no compressed copy | PLAN-001; DES-013 | blocking | Fixed, verified in round 2: the hold is a precaution, with the one case that would change DES-013; DES-013 and TST-013 linked |
| 1 | intake | requirement-fit | I1-3 to I1-6: approved items return to draft when edited; REQ-004 AC11 is not about partial results; why this CR cannot wait for CR-003; a reader of PLAN-001 alone would miss the hold | STD-002; REQ-004; AGENTS.md | advisory | Fixed |
| 1 | intake | requirement-fit | I1-7 to I1-9: GUIDE-001 changes if search becomes bounded; the benchmark named as fact; the entry stage and cited figures confirmed | REQ-013; AGENTS.md | advisory | Fixed: GUIDE-001 linked, the leaderboard named as Zilliz's; nothing to fix in I1-9 |
| 2 | intake | requirement-fit | I2-1, I2-2: the round 1 rows went stale; question 2 did not say that AC2's percentile and load are both replaced | change-requests.md; REQ-021 AC2 | advisory | Fixed. Round 2 passed with no blocking findings, so the CR moves to product |
| 1 | product | requirement-fit | P1-1: AC2 did not say at which consistency a search is measured, and REQ-013 leaves the default open | REQ-013 AC2, AC3; ADR-005 | blocking | Fixed, verified in round 2: AC2 is measured at REQ-013's default, with an open question tying the two |
| 1 | product | requirement-fit | P1-2: the compared systems could change between runs, and "open-source" and "three" were not marked as proposals | CR-004 Decisions; authoring.md | blocking | Fixed, verified in round 2: the set is fixed when measuring starts and named in the report; "three" is proposed; managed services are left out because they cannot run on the reference cluster |
| 1 | product | requirement-fit | P1-3: "closest to surviving a power loss" could not be tested | REQ-009 AC5; authoring.md | blocking | Fixed, verified in round 2: a write is acknowledged only once synced, by the documented setting or the most durable one, named in the report (proposed) |
| 1 | product | requirement-fit | P1-4: ARCH-001 and TST-014 still state the old targets, and the CR had no list of them | ARCH-001; TST-014 | blocking | Fixed, verified in round 2: listed under "Known to be out of date until pre-development"; UX-001 and GUIDE-001 confirmed unchanged |
| 1 | product | requirement-fit | P1-5 to P1-10: searches during writes; AC4 said one data set; a set that does not fit; systems that cannot keep 3 copies; a sentence of 27 words in PRD-001; links to REQ-013; a count of open questions | authoring.md; STD-001 | advisory | Fixed: no writes during AC2 and AC5, with an open question on mixed load; AC4 covers each set; the cluster must hold both sets; the same 3 nodes; the sentence split; REQ-013 linked; the count added |
| 2 | product | requirement-fit | P2-1 to P2-4: two sentences over 25 words in REQ-021; the CR implied REQ-013 returns to draft; stale review rows | STD-001; STD-002 | advisory | Fixed. Round 2 passed with no blocking findings: REQ-021 and PRD-001 are proposed, for smari's approval |
| 3 | product | requirement-fit | P3-1: AC7's "half the vectors per second of AC6" did not say whether per core or for the whole cluster, a gap of up to 48 times | REQ-021 AC6; lenses.md | blocking | Fixed, verified in round 4: half the rate of the whole cluster |
| 3 | product | requirement-fit | P3-2, P3-3: AC7 did not hold recall, said "a reference data set" and named no source for the written vectors or ground truth for recall | REQ-021 AC1, AC5, AC6 | advisory | Fixed: recall@10 of 0.95 at the default setting; each data set; the last 10% of the same set is written; recall against exact search over records acknowledged before each search |
| 3 | product | requirement-fit | P3-4: ADR-017, ADR-009 and DES-004 were missing from the out-of-date list; DES-004's 25 ms with rows not yet in a graph is far from 4 ms | ADR-017; ADR-009; DES-004 | advisory | Fixed: added to the list, with the risk named |
| 3 | product | requirement-fit | P3-5: the eight decisions match the items; 128 GiB holds both sets with codes and graphs; REQ-013's strong default matches ADR-005; UX-001 and GUIDE-001 unchanged | REQ-013; ADR-005 | none | No finding. REQ-013 and PRD-001 passed this round |
| 4 | product | requirement-fit | P4-1: AC7 has no minimum length, and REQ-021 did not say how long its run lasts | lenses.md; CR Decisions | advisory | Fixed: the run lasts as long as the writes and every search counts; TST-014 sets a minimum number of searches at pre-development |
| 4 | product | requirement-fit | P4-2: no round 4 row, and P3-1 still read "not verified" | AGENTS.md | advisory | Fixed. Round 4, which smari allowed, verified P3-1 to P3-4 and passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| product | REQ-021, REQ-013, PRD-001 | smari | 2026-12-21 | in conversation: "Check with a reviewer and continue if there are no more issues", answering the request to approve these three; round 4 passed with no blocking findings |

## Hand-off

The hand-off of 2026-12-21 after round 3 closed the same day: smari allowed round 4, which passed, and approved the product stage.

## Outcome
