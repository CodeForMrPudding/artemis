---
id: CR-005
type: change
title: Off-heap memory on the virtual machine
status: draft
owner: smari
created: 2026-12-22
requested_by: smari
pipeline: PIPE-001
entry_stage: pre-development
entry_step: architecture
stage: pre-development
handoff:
links:
  requirements: [REQ-009, REQ-021, REQ-014]
  decisions: [ADR-001, ADR-004, ADR-014, ADR-020, ADR-021]
  designs: [DES-001, DES-003, DES-004, DES-005, DES-013]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004]
  code: [tools/arena-trial/ArenaCloseTrial.java]
  tests: []
---

## Request

smari, 2026-12-22, on the proposal to open a CR for ADR-004 once CR-004 moved production to the virtual machine: "yeah fix it".

The proposal was to correct two facts in ADR-004 that no longer hold, and to settle whether shared arenas come back. ADR-004 forbade them only because a native image could not combine them with the Vector API. ADR-001, as amended by CR-004, runs production on the virtual machine, where both work together.

## Impact assessment

ADR-004 decides how Artemis holds bulk data off the heap. Four parts of it rest on the native image, which production no longer uses: the Context paragraph, the rule of no shared arenas, the option rejected with it, and the second Consequence. Its first Consequence was never true: `node/build.gradle.kts` has not set the limit of direct memory. Its Context says the build turns shared arenas on, but since CR-003 the build turned them off, and since CR-004 it has no native options at all.

| Item | What changes |
|---|---|
| ADR-004 | Corrects the Context and both Consequences. Decides again how memory shared by threads is allocated and freed, with the option it rejected, and how the limit of direct memory is set |
| ADR-021 | Each shard's live graph is held off-heap. Whether its memory comes from an arena of its own, freed when the shard leaves or a rebuild ends, follows from ADR-004 |
| ADR-020 | The block cache: one area of the node, whose blocks are freed and used again by a clock pointer. Checked whether that stays, and what keeps a reused block from reaching an old reader |
| DES-005 | Memory, "taken in steps of 64 MiB and never given back", and The block cache follow from those decisions |
| DES-004 | Memory of an old graph after a rebuild, and of a shard that leaves the node: whether it returns to the machine or to Artemis's own supply |
| DES-013 | "A `RecordView` is valid as long as its memory is": what a view sees when its memory is freed |
| DES-001 | The setting check against "the limit of direct memory", and where that limit comes from |
| UX-002, GUIDE-002 | Memory: how operators set the limit of direct memory, if they must. GUIDE-002 gives the heap 4 GiB, its proposed value |
| DES-003 | Its second line on ADR-004, under Decisions, gives the native image as the reason for no shared arenas |
| TST-001, TST-004, TST-005 | Cases for the memory check, for memory that returns, and for a read after memory is freed or reused |
| ADR-014 | Checked, likely unchanged: its Context records what was checked on 2026-12-16, which stays true |
| PLAN-001 | Checked, unchanged: its rows for step 0 name ADR-004 for proofs in a native image, which CR-003 ran and closed |
| ADR-001 | Checked, unchanged: it already keeps large data off the heap (ADR-004) |
| REQ-009, REQ-021 | Checked, unchanged: durability and the latency targets do not change; the design must keep them |

**A start-up fault found at intake.** GUIDE-002 gives the heap 4 GiB (`-Xmx4g`, proposed). Java's limit of direct memory defaults to the heap's size, and arenas count against it (ADR-004). `artemis.storage.memory-mib` defaults to three quarters of the machine, 96 GiB on the reference cluster. DES-001 refuses a setting above the limit, so a node started as GUIDE-002 says would not start. Nothing sets the limit today.

**Entry stage:** pre-development, at architecture, because the change amends an approved decision, ADR-004. The bytes on disk do not change. The memory of memtables and of the block cache, which checks every read from disk, is still close to a protected area: a mistake there can serve wrong data. Architecture is above the floor of Design, and the code that later changes that memory goes to smari as protected-area code.

**What does not apply:** no requirement changes, so there is no product stage. Little-endian bytes and every file format stay as they are.

## Decisions

Made by smari on 2026-12-22, in conversation: "I accept all three recs, go ahead".

| Question | Decision |
|---|---|
| Shared arenas for a shard's graph and search data | Yes: an arena of its own for each, closed after its last user |
| The block cache and memtables | Keep their fixed, reused memory, with a check of each block's owner before use |
| The limit of direct memory | The start script sets `-XX:MaxDirectMemorySize=64t` (proposed); `artemis.storage.memory-mib` is the limit that counts |

## Design (pre-development)

A trial measured the cost of a close before the design relied on it (`tools/arena-trial/ArenaCloseTrial.java`). It ran on 2026-12-22, twice, with 5 search threads, the Z collector and 6 processors:

| What | Result |
|---|---|
| The closing thread, for an arena of 64 MiB | About 4 ms, at most 6.2 ms |
| Searches of 64 rows while an arena closes every 30 ms | p50 14.7 µs either way; p99 from 17.7–18.1 µs to 20.9–21.4 µs; p99.9 from 62–90 µs to 122–130 µs |
| The Vector API on memory of a shared arena | Works on the virtual machine |

A close therefore runs on a background thread, and costs searches a few microseconds. Artemis closes an arena only when a shard leaves or a rebuild ends, far less often than the trial.

| Item | Outcome |
|---|---|
| ADR-004 | Amended: two kinds of memory, closes in the background, a check of each reused block, one limit that counts. Context and Consequences corrected; the trial recorded |
| DES-005 | Memory names both kinds; memtable pieces and cache blocks name their owner, checked before use |
| DES-004 | Arenas: one for each shard's index and each rebuilt graph, closed in the background after the last user |
| DES-013 | When a `RecordView`'s memory stays valid, and what happens after a close |
| DES-001 | The memory check names the start script's limit of 64 TiB |
| DES-003 | Its line on ADR-004 updated |
| GUIDE-002 | Memory: do not lower the start script's limit |
| TST-001 | U-20: the setting against Java's limit |
| TST-004 | U-51: arenas of search data; P-11: searches while an arena closes (0.05 ms at p99, proposed) |
| TST-005 | U-27b: a reused block or memtable piece never reaches an old reader |
| ADR-020, ADR-021, UX-002 | Checked, unchanged: the cache stays one area of reused blocks; ADR-004 now says where a graph's memory comes from; no message changes |

## Dependencies

None to branch: this CR branches from `master`. Its development step changes `node/build.gradle.kts`, which CR-004's unmerged branch `cr-004-fastest-vector-search-development` also changes, so that step starts after CR-004 merges. The back-link this CR adds to CR-004 sits beside a line that branch also changes, so this branch is rebased on `master` once CR-004 merges.

## Implementation plan

This CR designs. The modules that allocate and free the memory are built by PLAN-001 steps 1 to 5, each in its own CR, against these designs. Its own code is one change.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The start script raises Java's limit of direct memory | `node/build.gradle.kts`: add `-XX:MaxDirectMemorySize=64t` to `applicationDefaultJvmArgs`, beside the options CR-004 sets | TST-001 U-20, its part on the start script | `gradlew.bat build` passes. `gradlew.bat :node:installDist`; `node/build/install/node/bin/node.bat` holds the option. Started with `JAVA_OPTS=-XX:+PrintFlagsFinal`, it reports `MaxDirectMemorySize` as 70368744177664 |

The step runs at development, after smari approves this stage and CR-004 merges. The rest of U-20 waits for the check of DES-001, built in PLAN-001.

**Traces to:** REQ-014 AC7 and REQ-021 AC2, through ADR-004. The trial under `tools/arena-trial` traces to this CR.

**Risk and rollback.** The limit only stops Java refusing memory; Artemis's own limit is unchanged. Rolling back removes one option.

## Open questions

smari answered the three questions of intake on 2026-12-22 (Decisions). Still for smari:

- (smari) The limit of 64 TiB and P-11's 0.05 ms (proposed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the impact search missed ADR-020 and the block cache, ADR-021, PLAN-001, DES-013, and two more parts of ADR-004 | change-requests.md step 4; ADR-020; ADR-021 | blocking | Fixed, verified in round 2: each added to the table and the links; the block cache is a question of its own |
| 1 | intake | requirement-fit | I1-2: ADR-004's "the build sets that limit high" was never true; the 4 GiB heap is GUIDE-002's proposed value | DES-001; GUIDE-002 | advisory | Fixed |
| 1 | intake | requirement-fit | I1-3: "not a protected area" was too strong; memtables and the block cache can serve wrong data | AGENTS.md Protected areas | advisory | Fixed: that code goes to smari as protected-area code |
| 1 | intake | requirement-fit | I1-4: the limit had no value marked proposed and no other ways; memtables were tied to the same answer | AGENTS.md Ask, don't guess | advisory | Fixed: 64 TiB (proposed), the other ways with reasons, the block cache and memtables a question of their own |
| 1 | intake | requirement-fit | I1-5: name CR-004's development branch | AGENTS.md Commits and merges | advisory | Fixed |
| 2 | intake | requirement-fit | I2-1, I2-2: the Context's claim that the build turns shared arenas on is wrong too; DES-003 has two lines on ADR-004 | ADR-004; DES-003 | advisory | Fixed. Round 2 verified I1-1 to I1-5 and passed with no blocking findings, so the CR moves to pre-development |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
