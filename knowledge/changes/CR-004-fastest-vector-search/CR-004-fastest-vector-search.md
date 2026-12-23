---
id: CR-004
type: change
title: Make Artemis the fastest vector database
status: approved
owner: smari
created: 2026-12-18
requested_by: smari
pipeline: PIPE-001
entry_stage: product
entry_step:
stage: done
handoff:
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-001, ADR-003, ADR-004, ADR-005, ADR-008, ADR-009, ADR-010, ADR-011, ADR-012, ADR-014, ADR-015, ADR-017, ADR-020, ADR-021, ADR-022, ADR-023]
  designs: [ARCH-001, PRD-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-013]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-003, TST-004, TST-005, TST-006, TST-007, TST-008, TST-010, TST-011, TST-013, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-003, CR-005, CR-006, CR-007]
  code: [node/build.gradle.kts]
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

**Pre-development, as done.** The plan at intake listed what each item might reopen. The Design direction below says what changed and why; this table gives the outcome for each item.

| Item | Outcome |
|---|---|
| ADR-001 | Amended: production runs on the virtual machine of Oracle GraalVM 25 with the Z collector; no native image |
| ADR-014, DES-003, TST-003 | The fixed 32 lanes stay. Only lines about a native image changed |
| ADR-009, ADR-017 | Superseded by ADR-021 and ADR-022, on smari's instruction of 2026-12-22 |
| ADR-021, ADR-022, ADR-023 | New: one live graph per shard; inserts right after apply with a small tail; reads under a leader lease |
| DES-004, TST-004 | Rewritten for the live graph, its tail, link batches, rebuilds and checkpoints |
| ADR-020, DES-005, TST-005 | Search data stays in memory; segments hold no index files; `storage` calls `applied` |
| ADR-003 | Amended: graphs live apart from segments and snapshots |
| ADR-005, DES-007, TST-007 | Strong reads and searches under a lease; graph messages; writes held at the tail limit |
| DES-002, TST-002 | Strong searches go to leaders, one message per node, with hedging; small records come with the hits |
| DES-010, TST-010 | Messages for graphs; budgets for one hop at p99 |
| DES-011, TST-011 | Buckets from 25 µs; metrics for the tail, memory, held writes, reads without a lease and hedges |
| DES-006, TST-006 | A collection starts with one shard for each node, at most 16 |
| DES-008, TST-008 | Placement counts memory; leaders spread evenly |
| DES-001, TST-001 | The node warms up before it reports ready |
| UX-002, GUIDE-002 | Memory defaults to three quarters and holds the graphs; operators run the virtual machine |
| ADR-010, ADR-011, ADR-015, DES-013, TST-013 | Lines that asked for a native image removed. The record format does not change |
| ARCH-001 | Budgets of 2 ms at p99 and 4 ms while loading; the new search path, threads and failures |
| TST-014 | P-7 to P-11 measure every target of REQ-021 |
| PLAN-001 | Step 0 done by CR-003; step 1 on hold; a trial opens step 5; new risks |
| ADR-008 | Amended: a new collection starts with one shard for each `up` node, at most 16. The hash scheme stays |
| ADR-012 | The heartbeat carries each graph's tail instead of rows without a graph |
| REQ-010, REQ-011, REQ-012 | Checked, unchanged: splits still happen at the same sizes, and a search over up to 16 first shards is the fan-out REQ-010 allows; failover and the 10 s of REQ-011 AC4 hold; leaders spread within REQ-012's rebalancing |
| ADR-004, DES-009, UX-001, GUIDE-001 | Checked, unchanged: off-heap little-endian holds for the graph; the cluster records are not on the search path; clients see no change |

**Entry stage:** product, under PIPE-001, because the change sets requirement targets and adds a product goal.

**What does not apply:** GUIDE-001 stays as it is, because search stays strong by default (REQ-013) and clients see no change. The only code this CR changes is the build of `node` (Implementation plan); the modules themselves are built by the steps of PLAN-001.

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

Made by smari on 2026-12-21, in conversation, at the pre-development hand-off: "Keep CRC32C, run the third review round".

| Question | Decision |
|---|---|
| The block checksum of CR-003 | Keep CRC32C; the move to XXH64 is dropped. On the virtual machine CRC32C runs at about 26 GB per second |
| A third review round at pre-development | Allowed, limited to the three fixes no reviewer has seen: PD2-B1, PD2-B2 and PD2-D1 |

## PLAN-001 step 1 on hold

smari put PLAN-001 step 1, the record format, on hold on 2026-12-18. The hold is a precaution. DES-013 changes only if this CR stores a compressed copy of the vector in each record; compressed vectors in the index and an index kept in memory change DES-004 and DES-005, not the codec.

PLAN-001 itself is not edited now, because it is approved and an edit returns it to draft. The hold is recorded here: no work starts on step 1 until smari lifts it. An agent that starts development of a PLAN-001 step first checks the open CRs that link PLAN-001, this one among them. CR-004 changes PLAN-001 at pre-development, with the steps the decisions require.

Step 0's open question, the block checksum (CR-003), is decided separately and does not wait for this CR.

**Lifted by smari on 2026-12-22,** with the pre-development stage approved. DES-013 did not change in this CR, so step 1 may start in its own CR.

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

**Why reliability holds.** A graph is derived data: it is rebuilt from the records when it is lost or damaged, and it only chooses candidates. A leader lease counts on a clock that is never set, with a margin for drift. It also compares the clock of the day, as ADR-007 does. A leader takes its view first and checks its lease after, so a pause between the two cannot serve old data.

**Added to the impact.** DES-006: a new collection starts with one shard for each node, so writes reach every leader at once. DES-008: leaders spread evenly, since they now answer every strong search, and placement counts memory as well as disk. DES-013 does not change, so the hold on PLAN-001 step 1 can be lifted (smari).

## Implementation plan

This CR designs; the steps of PLAN-001 build the modules, each in its own CR. Its own code is one change, which ADR-001 asks for.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | Drop the native image options from `node`, and run the node with the Z collector | `node/build.gradle.kts`: remove the `graalvmNative` block and the line `graalvmNative.toolchainDetection = false`; add `-XX:+UseZGC` to `applicationDefaultJvmArgs` beside `--add-modules=jdk.incubator.vector` | None new: the existing tests of `storage` and `node` must pass | `gradlew.bat build` passes. `gradlew.bat :node:installDist`, then start `node/build/install/node/bin/node.bat` with `JAVA_OPTS=-Xlog:gc`: it logs "Startup completed", and the first line of the log names ZGC |

The step runs at development, after smari approves ADR-001 and merges this stage.

**Traces to:** REQ-021 AC2, through ADR-001.

**Risk and rollback.** The change is small and only affects the build. Rolling back restores the file from `master`; CR-003's native trial in `tools/native-trial` keeps its own options and is not touched.

**Out of plan:** every module of PLAN-001 steps 1 to 14, built later in their own CRs; the trial that opens step 5.

## Open questions

Questions 1 to 6 of intake and the eight of the product stage were answered by smari on 2026-12-18 (Decisions). smari accepted AC7's split of 90% and 10% on 2026-12-21, and kept CRC32C the same day. PRD-001 keeps one older question, on delivery milestones, which this CR does not touch.

smari approved the pre-development stage on 2026-12-22 (Approvals), and with it the virtual machine instead of a native image (ADR-001). Still for smari:

- (smari) **AGENTS.md** still names the GraalVM native image under Code rules. Only smari changes that file; it should name the virtual machine once ADR-001 is approved.
- (smari) **REQ-001 and UX-001** name ADR-009 for the index settings. ADR-021 keeps them, so the references hold once ADR-009 is superseded; no edit is proposed.
- (smari) The numbers marked proposed in the new and changed items, each in its own Open questions. They cover the lease, the tail limit, link batches, checkpoints and hedging. They also cover first shards, warm-up, memory shares and the budgets.

## Known to be out of date until pre-development

Resolved at pre-development: ARCH-001, TST-014, ADR-017, ADR-009 and DES-004 now state the targets of REQ-021, or are replaced (Impact assessment). UX-001 and GUIDE-001 stay as they are.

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
| 1 | pre-development | all four, reviewer A: decisions and ARCH-001 | PD1-A1: a follower that restarts can vote at once inside a lease | ADR-023; REQ-013 AC2 | blocking | Fixed, verified in round 2: no vote for the shortest election timeout after a start or on becoming a voter (ADR-023, DES-007, TST-007 U-25) |
| 1 | pre-development | reviewer A | PD1-A2: ADR-005's "leader without a lease" read as the new lease | ADR-005; ADR-007 | blocking | Fixed, verified in round 2: "serving lease (ADR-007)"; ADR-023 names its lease the read lease |
| 1 | pre-development | reviewer A | PD1-A3 to A15: the view, the clock tolerance, one election timeout, what a hedge covers, follower tails, a new leader's tail, naming rows, encryption, estimates, collector pauses, long sentences, ADR-007 | ADR-021 to ADR-023; STD-001 | advisory | Fixed, except long sentences in older text and tables, left as earlier rounds did. ADR-007 got only a back-link |
| 1 | pre-development | reviewer B: DES-004, DES-005, DES-007, DES-002, DES-010 | PD1-B1: a lost link batch leaves rows neither in the graph nor in the tail | REQ-013 AC2; ADR-022 | blocking | Fixed, verified in round 2: numbered batches; a gap keeps the watermark and asks `batchesFrom`, then `graphFile` |
| 1 | pre-development | reviewer B | PD1-B2: rows mapped by key alone are ambiguous after a replacement | REQ-013 AC2; ADR-021 | blocking | Fixed, verified in round 2: key and adding position; rows made by `open` stand for the version at the opening position |
| 1 | pre-development | reviewer B | PD1-B3: the tail assumed inserts finish in order | REQ-004 AC6; REQ-013 AC2 | blocking | Fixed, verified in round 2: a watermark of the lowest unfinished row, release ordering, doubles removed; `open` numbers named rows first |
| 1 | pre-development | reviewer B | PD1-B4: a rebuild could bring back deleted rows and race with P | REQ-013 AC2 | blocking | Fixed, verified in round 2: changes go to both graphs from R; the pointer is read before P; key table and filter lists rebuilt; counts free the old graph |
| 1 | pre-development | reviewer B | PD1-B5 to B15: key table, retries, a leader without a graph, ordering of other fields, checkpoint consistency and time, batch bytes, request checks, filter memory, record sizes for the hits, long sentences | DES-004; DES-002; DES-010 | advisory | Fixed |
| 1 | pre-development | reviewer C: other designs, UX-002, GUIDE-002, PLAN-001, the CR | PD1-C1: memory as a condition could leave a shard under-replicated | PRD-001 principle 5; REQ-011 AC9 | blocking | Fixed, verified in round 2: memory is a preference after failure domains; the replica is always placed |
| 1 | pre-development | reviewer C | PD1-C2: warm-up made readiness wait with no reason in UX-002 | UX-002; REQ-015 AC4 | blocking | Fixed, verified in round 2: warm-up is part of recovery; readiness reports `warming up`; GUIDE-002 row added |
| 1 | pre-development | reviewer C | PD1-C3: ADR-008 still started a collection with one shard | ADR-008; DES-006 | blocking | Fixed, verified in round 2: ADR-008 amended, listed for approval |
| 1 | pre-development | reviewer C | PD1-C4 to C18: open questions, REQ-010 to REQ-012, AGENTS.md, the plan's check, PLAN-001 load and trial, step 0, metrics, series, heap, guide metrics, stale lines, long sentences | CR; PLAN-001; DES-011; GUIDE-002 | advisory | Fixed; AGENTS.md and the ADR-009 references in REQ-001 and UX-001 are listed for smari |
| 1 | pre-development | reviewer D: test specifications | PD1-D1: TST-002 coverage cited the retired U-15 | authoring.md | blocking | Fixed, verified in round 2 |
| 1 | pre-development | reviewer D | PD1-D2: no case for three failure modes of DES-004 | AGENTS.md reliability lens | blocking | Fixed, verified in round 2: TST-004 U-40 to U-42, with U-43 to U-47 for reviewer B's findings |
| 1 | pre-development | reviewer D | PD1-D3: only handover ends a lease in the cases | ADR-023; DES-007 | blocking | Fixed, verified in round 2: TST-007 U-24 to U-27 |
| 1 | pre-development | reviewer D | PD1-D4 to D14: references, U-19 wording, older term, crash points, checkpoints during inserts, full puts, collector pauses, P-11, long cells, a blank line | TST-001 to TST-014 | advisory | Fixed, except long table cells, left as earlier rounds did |
| 2 | pre-development | reviewer A | PD2-A1, A2: ADR-023 cited ADR-006 for a setting it does not name; ARCH-001's key read still described only the read index | ADR-006; ADR-023 | advisory | Fixed. Reviewer A passed: no blocking findings |
| 2 | pre-development | reviewer B | PD2-B1: a view opened before a rebuild's R could search the new graph, which lacks rows gone before R | REQ-013 AC2 | blocking | Fixed, verified in round 3: each graph keeps its R; a search uses the newest graph whose R is at most its P; the old graph stays while such views are open; TST-004 U-49 |
| 2 | pre-development | reviewer B | PD2-B2: a follower could not find a gone row by key and position, and read it as damage | REQ-013 AC2; ADR-021 | blocking | Fixed in part, round 3: a name table keeps gone rows until a rebuild; `rowNames` gives gone positions; TST-004 U-44. The leader's own rows from `open` are still not covered (PD3-1) |
| 2 | pre-development | reviewer B | PD2-B3 to B12: graph file bounds, term changes, generations, links above W, kept history, checkpoint location and invalidation, memory failure, follower self-build, rebuild numbering | DES-004; ADR-021 | advisory | Fixed, with TST-004 U-50. Dismissed: storing adding positions in checkpoints, because storage holds no positions; a changed key keeps old links, which costs recall only until a rebuild |
| 2 | pre-development | reviewer C | PD2-C1 to C7: heartbeat field, warm-up on a node without replicas, stale lines in DES-003 and DES-007, the ADR-012 link, small machines, the plan's build line and heap | DES-001; DES-008; GUIDE-002 | advisory | Fixed. Reviewer C passed: no blocking findings |
| 2 | pre-development | reviewer D | PD2-D1: no case for a call to the leader that keeps failing | AGENTS.md reliability lens; DES-004 | blocking | Fixed, verified in round 3: TST-004 U-48 |
| 2 | pre-development | reviewer D | PD2-D2: U-40 missing from REQ-009 AC3 | DES-004 Testing | advisory | Fixed |
| 3 | pre-development | all four, one reviewer: the three round 2 fixes | PD3-1: a leader's own rows made by `open` have no adding position, so a follower cannot match them by key and adding position | REQ-013 AC2; ADR-021; AGENTS.md reliability lens | blocking | Fixed in part, round 4: rows named by key and the stretch where they are known to count; TST-004 U-44. The rule fails when the follower is past the position the name was sent with (PD4-1) |
| 3 | pre-development | requirement-fit | PD3-2: Rebuilding does not say the new name table drops gone rows, or what happens to the old table while a view holds the old graph; no test of its size | REQ-013 AC2; AGENTS.md reliability lens | advisory | Fixed, verified in round 4: a new name table at rebuild; old tables go with the old graph; U-25 |
| 3 | pre-development | reliability | PD3-3: `status` does not report an old graph held by a view; ADR-021 says only that the new graph takes over | REQ-021 AC2; DES-004 | advisory | Fixed, verified in round 4 |
| 3 | pre-development | reliability | PD3-4: U-48 does not check a call that hangs past the 10 s deadline, or a long outage with the search deadline held | AGENTS.md reliability lens | advisory | Fixed, verified in round 4 |
| 4 | pre-development | all four, one reviewer: the round 3 fixes | PD4-1: a leader name with no gone position reads as never gone. A follower past the sent position P has replaced the key since, so the name overlaps both versions; and a follower row that starts above P cannot be judged | REQ-013 AC2; ADR-021 | blocking | Fixed in part, round 5: names judged as of their position S; rows that start after S wait; U-44. Exact except at the boundary of a row gone at S (PD5-1) |
| 4 | pre-development | reliability | PD4-2: the Security check on names does not say what a missing gone position means | DES-004 Security | advisory | Fixed, verified in round 5 |
| 4 | pre-development | architecture-standards | PD4-3: the `rowNames` row of the operations table lost its cell separator; the applied position reads as an input | STD-003 | advisory | Fixed, verified in round 5 |
| 5 | pre-development | all four, one reviewer: the round 4 fixes | PD5-1: a stretch "ends at S" reads as including S. A row gone at S would then match the follower's row that starts at S, its replacement | REQ-013 AC2; DES-004 Which rows count | blocking | Fixed, verified in round 6: a stretch includes its start and excludes its gone position; U-44 |
| 5 | pre-development | requirement-fit | PD5-2: the waiting rule also catches a name that already matched; a hot key could make a name wait again and again | DES-004; TST-004 U-44 | advisory | Fixed, verified in round 6 |
| 5 | pre-development | architecture-standards | PD5-3: A new term asks for the graph file when a row has no match, also a row that starts after S and only waits | DES-004 | advisory | Fixed, verified in round 6 |
| 5 | pre-development | reliability | PD5-4: U-44 lacks a name with no gone position against rows gone before or at S, two rows after S, the wait ending, and exact searches during it | AGENTS.md reliability lens | advisory | Fixed, verified in round 6 |
| 5 | pre-development | requirement-fit | PD5-5: the Security check for two matches does not limit itself to rows that start at or before S | DES-004 Security | advisory | Fixed, verified in round 6 |
| 6 | pre-development | all four, one reviewer: the round 5 fixes | PD6-1: "searches stay exact" during the wait was not shown; a follower row without links could fall below the watermark and be missed | REQ-013 AC2; DES-004 Searching a shard | advisory | Fixed, not reviewed: such rows go on a list of unlinked rows, scanned with the tail; U-44. Round 6 passed with no blocking findings |
| 6 | pre-development | requirement-fit | PD6-2: a name gone at or before S waits for nothing | DES-004 Matching a row | advisory | Fixed: settled at once as no match |
| 6 | pre-development | architecture-standards | PD6-3: `rowNames` comes in parts with their own positions; the new-term exception was wider than the waiting case | DES-004; STD-003 | advisory | Fixed: judged per part; the exception names its two kinds of row |
| 1 | development | all four, one reviewer: commit a53665b | D1-1: the plan's step is done as written; nothing else depends on the `graalvmNative` options of `node` | CR-004 Implementation plan; ADR-001 | none | No finding |
| 1 | development | architecture-standards | D1-2: the CR did not say that `node/build.gradle.kts` was added to REQ-021 `links.code` | STD-002; AGENTS.md Code rules | advisory | Fixed: listed under Outcome; REQ-021 stays `approved` |
| 1 | development | reliability | D1-3: ADR-004 still says `node/build.gradle.kts` turns shared arenas on, and that the build sets the limit of direct memory; neither holds | ADR-004; ADR-001 | advisory | Noted under Outcome for smari, since ADR-004 is approved and outside this change. Round 1 passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| product | REQ-021, REQ-013, PRD-001 | smari | 2026-12-21 | in conversation: "Check with a reviewer and continue if there are no more issues", answering the request to approve these three; round 4 passed with no blocking findings |
| pre-development | ARCH-001, ADR-001, ADR-003, ADR-005, ADR-008, ADR-010, ADR-011, ADR-012, ADR-014, ADR-015, ADR-020, ADR-021, ADR-022, ADR-023, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-010, DES-011, DES-013, GUIDE-002, PLAN-001, UX-002, TST-001, TST-002, TST-003, TST-004, TST-005, TST-006, TST-007, TST-008, TST-010, TST-011, TST-013, TST-014 | smari | 2026-12-22 | in conversation: "I approve the pre-development stage", answering the request to approve these items; round 6 passed with no blocking findings |
| pre-development | ADR-009 and ADR-017 set `superseded`, by ADR-021 and ADR-022 | smari | 2026-12-22 | in conversation: "Continue", answering the question that named both |
| done | the CR itself | smari | 2026-12-22 | in conversation: "004 and 005 are approved" |

## Hand-off

**2026-12-22, closed: the stage passed.** smari allowed rounds 3 to 6, each limited to the fixes of the round before. Round 6 passed with no blocking findings. Its three advisory findings are fixed; PD6-1 is not reviewed. Every item the stage changed is now `proposed`, for smari's approval.

The earlier hand-offs below are kept as the record.

**2026-12-22, to smari, after round 5.** smari allowed a fifth round on the round 4 fixes. It found the rule exact except at one boundary, a row gone at S, and raised that as PD5-1. PD4-2 and PD4-3 are verified.

- **What is open:** PD5-1, and the advisory PD5-2 to PD5-5. They touch DES-004 (Matching a row, A new term, Security) and TST-004 U-44.
- **Needed from smari:** whether to fix PD5-1 and verify it in a sixth round, or to approve the stage with the fix unreviewed.

**2026-12-22, to smari, after round 4.** smari allowed a fourth round on the round 3 fixes. It verified PD3-2 to PD3-4, and raised one blocking finding, PD4-1, on the rule of PD3-1.

- **What is open:** PD4-1, and the advisory PD4-2 and PD4-3. They touch DES-004 (Matching a row, Security, Operations) and TST-004 U-44.
- **Branch:** `cr-004-fastest-vector-search-pre-development`; nothing is pushed.
- **Needed from smari:** whether to fix PD4-1 and verify it in a fifth round, or to approve the stage with the fix unreviewed.

**2026-12-21, to smari, after round 3.** smari allowed a third round on the three unreviewed fixes. It verified PD2-B1 and PD2-D1, and raised one blocking finding, PD3-1, on the rest of PD2-B2.

- **What was tried:** three rounds. Round 1 found 12 blocking findings, round 2 verified them and found 3, round 3 verified 2 of those.
- **What is open:** PD3-1, and the advisory PD3-2 to PD3-4. They touch DES-004 (Naming a row between replicas, Matching a row, A new leader, Rebuilding), ADR-021 and TST-004 U-44 and U-48.
- **Branch:** `cr-004-fastest-vector-search-pre-development`, on top of the product branch; nothing is pushed.
- **Needed from smari:** whether to fix PD3-1 and verify it in a fourth round, or to approve the stage with the fix unreviewed.

**2026-12-21, earlier, after round 2.** Round 2 raised PD2-B1, PD2-B2 and PD2-D1. smari allowed round 3.

The product-stage hand-off of 2026-12-21 closed the same day: smari allowed round 4, which passed, and approved the product stage.

## Outcome

**Pre-development, approved by smari on 2026-12-22, merged as pull requests #2 (CR-003) and #3 (this CR's product and pre-development stages).**

- New: ADR-021, ADR-022, ADR-023.
- Changed and approved: ARCH-001; ADR-001, ADR-003, ADR-005, ADR-008, ADR-010, ADR-011, ADR-012, ADR-014, ADR-015, ADR-020; DES-001 to DES-008, DES-010, DES-011, DES-013; UX-002, GUIDE-002, PLAN-001; TST-001 to TST-008, TST-010, TST-011, TST-013, TST-014.
- Superseded: ADR-009 by ADR-021, ADR-017 by ADR-022.
- The hold on PLAN-001 step 1 is lifted.

**Development,** on branch `cr-004-fastest-vector-search-development`, commit a53665b:

| Path | What changed |
|---|---|
| `node/build.gradle.kts` | The `graalvmNative` block and `graalvmNative.toolchainDetection = false` removed; `-XX:+UseZGC` added to `applicationDefaultJvmArgs` (ADR-001, REQ-021 AC2) |
| REQ-021 `links.code` | `node/build.gradle.kts` added, as AGENTS.md asks. A link only, so REQ-021 stays `approved` |

**Checks, 2026-12-22.** `gradlew.bat build` passed: the tests of `storage` and `node` pass. `RecordCodecTest.roundTripsARecord` is skipped, as before this change, until PLAN-001 step 1. `:node:installDist`, then `node.bat` with `JAVA_OPTS=-Xlog:gc`: the first line reads "Using The Z Garbage Collector", then "Startup completed in 370ms".

**For smari, outside this CR:**

- ADR-004 says `node/build.gradle.kts` turns shared arenas on, and that the build sets the limit of direct memory. Neither holds now. It needs a small edit, which returns ADR-004 to draft for approval. The limit of direct memory is set when DES-005 is built.
- AGENTS.md still names the GraalVM native image under Code rules; it should name the virtual machine with the Z collector.

No CRs raised.

**Merged and tested, 2026-12-22.** smari merged the development branch as pull request #4. On `master` after the merge, `gradlew.bat build` passes: 19 tests of `storage` and `node`, none failing, and `RecordCodecTest.roundTripsARecord` skipped as before. The step's test cases were the existing ones, so no gap is found. The CR is done; its `status` stays `draft` until smari approves it.
