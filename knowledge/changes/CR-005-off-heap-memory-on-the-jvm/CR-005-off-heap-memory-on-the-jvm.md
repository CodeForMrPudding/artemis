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
  requirements: [REQ-009, REQ-021]
  decisions: [ADR-001, ADR-004, ADR-014, ADR-020, ADR-021]
  designs: [DES-001, DES-003, DES-004, DES-005, DES-013]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004]
  code: []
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

## Dependencies

None to branch: this CR branches from `master`. Its development step changes `node/build.gradle.kts`, which CR-004's unmerged branch `cr-004-fastest-vector-search-development` also changes, so that step starts after CR-004 merges. The back-link this CR adds to CR-004 sits beside a line that branch also changes, so this branch is rebased on `master` once CR-004 merges.

## Implementation plan

Filled in at pre-development.

## Open questions

- (smari) **Shared arenas for a shard's graph and search data.** Recommended: yes. Each shard's live graph, codes and full vectors get an arena of their own (ADR-021). It is closed only after Artemis's own count of its readers falls to zero. Why:
  - memory returns to the machine when a shard leaves the node, or a rebuild drops the old graph;
  - a read after the close fails with a checked error, never with another shard's data;
  - a close makes every thread pause briefly, and these closes are rare. Pre-development measures the pause.
  - The other way is `Arena.global`, as now: memory never returns, and Artemis reuses it itself.
- (smari) **The block cache and memtables keep their fixed, reused memory.** Recommended: yes. Their blocks are used again many times a second, so a close for each would cost too much. Their own hold counts keep a reused block from an old reader (ADR-020, DES-005), and pre-development adds a check of each block's owner and number before use.
- (smari) **The limit of direct memory.** The start script sets `-XX:MaxDirectMemorySize=64t` (proposed), and `artemis.storage.memory-mib` stays the only limit that counts. Operators then set nothing new. The other ways are not recommended:
  - operators set the limit themselves: one more setting to get wrong, and the default fails;
  - the start script computes it from the machine's memory: different on each operating system, for the same result.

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
