---
id: CR-005
type: change
title: Off-heap memory on the virtual machine
status: approved
owner: smari
created: 2026-12-22
requested_by: smari
pipeline: PIPE-001
entry_stage: pre-development
entry_step: architecture
stage: done
handoff:
links:
  requirements: [REQ-009, REQ-021, REQ-014]
  decisions: [ADR-001, ADR-004, ADR-014, ADR-020, ADR-021]
  designs: [DES-001, DES-003, DES-004, DES-005, DES-013, DES-007]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004, CR-006]
  code: [tools/arena-trial/ArenaCloseTrial.java, node/build.gradle.kts]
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
| A third review round at pre-development, 2026-12-22 | Allowed: "Continue with the third review", limited to the fixes of round 2 |
| A fourth review round at pre-development, 2026-12-22 | Allowed: "Run the fourth review round", limited to the fixes of round 3 |

## Design (pre-development)

A trial measured the cost of a close before the design relied on it (`tools/arena-trial/ArenaCloseTrial.java`). It ran on 2026-12-22, twice, on Windows 11, with 5 search threads, the Z collector and 6 processors. The searches read one arena; another of 64 MiB, which no reader touched, was closed every 30 ms:

| What | Result |
|---|---|
| The closing thread, for an arena of 64 MiB | About 4 ms, at most 6.2 ms |
| Searches of 64 rows while an arena closes every 30 ms | p50 14.7 µs either way; p99 from 17.7–18.1 µs to 20.9–21.4 µs; p99.9 from 62–90 µs to 122–130 µs |
| The Vector API on memory of a shared arena | Works on the virtual machine |

A close therefore runs on a background thread. It costs searches about 3 µs at p99, and about doubles p99.9. Arenas of many GiB and a node's full number of threads are not measured; TST-004 P-11 does that on Linux. Artemis closes an arena only when a shard leaves or a rebuild ends, far less often than the trial.

| Item | Outcome |
|---|---|
| ADR-004 | Amended: two kinds of memory, closes in the background, a check of each reused block, one limit that counts. Context and Consequences corrected; the trial recorded |
| DES-005 | Memory names both kinds. A cache block is claimed before reuse, and a reader checks its name after its hold. A memtable piece names its memtable as a check for faults |
| DES-004 | Arena lifetime: one arena for each graph; every user named, with one rule for taking and giving back a count; closes in the background, retried when they fail |
| DES-013 | When a `RecordView`'s memory stays valid, and what happens after a close |
| DES-001 | The memory check names the start script's limit of 64 TiB, and how the node reads Java's limit |
| DES-003 | Its line on ADR-004 updated |
| DES-007 | A search answered `ViewTooOld` by `index` is taken again with a new view and every check of the search path |
| GUIDE-002, UX-002 | Memory: do not lower the start script's limit; without the script, pass it by hand |
| TST-001 | U-20: the setting against Java's limit |
| TST-004 | U-51 to U-54: every user, the count race, a failed close, a read after a close. P-11: searches while arenas close, also of 8 GiB, on Linux (0.05 ms at p99, proposed) |
| TST-005 | U-27b: reused blocks under many threads; U-27c: the memtable check |
| ADR-020, ADR-021 | Checked, unchanged: the cache stays one area of reused blocks; ADR-004 now says where a graph's memory comes from |
| ADR-014 | Checked, unchanged: its line that shared arenas cannot be combined with the Vector API holds for the native image, which is no longer built |
| `node/build.gradle.kts` | Its native options, with the comment "ADR-004: no shared arenas", are removed by CR-004's development step, not here |

## Dependencies

CR-004 merged on 2026-12-22 (pull request #4), and this branch was rebased on `master` after it. Nothing else waits.

## Implementation plan

This CR designs. The modules that allocate and free the memory are built by PLAN-001 steps 1 to 5, each in its own CR, against these designs. Its own code is one change.

| Step | What changes | Files | Test cases | How to verify locally |
|---|---|---|---|---|
| 1 | The start script raises Java's limit of direct memory | `node/build.gradle.kts`: add `-XX:MaxDirectMemorySize=64t` to `applicationDefaultJvmArgs`, beside the options CR-004 sets | TST-001 U-20, its part on the start script | `gradlew.bat build` passes. `gradlew.bat :node:installDist`; `node/build/install/node/bin/node.bat` holds the option. Started with `JAVA_OPTS=-XX:+PrintFlagsFinal`, it reports `MaxDirectMemorySize` as 70368744177664 |

The step runs at development, after smari approves this stage. The rest of U-20 waits for the check of DES-001, built in PLAN-001.

**Traces to:** REQ-014 AC7 and REQ-021 AC2, through ADR-004. The trial under `tools/arena-trial` traces to this CR.

**Risk and rollback.** The limit only stops Java refusing memory; Artemis's own limit is unchanged. Rolling back removes one option.

## Open questions

smari answered the three questions of intake on 2026-12-22 (Decisions), and approved the numbers marked proposed with the stage: the limit of 64 TiB, P-11's 0.05 ms and the retry of a failed close after 1 s. None is open.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the impact search missed ADR-020 and the block cache, ADR-021, PLAN-001, DES-013, and two more parts of ADR-004 | change-requests.md step 4; ADR-020; ADR-021 | blocking | Fixed, verified in round 2: each added to the table and the links; the block cache is a question of its own |
| 1 | intake | requirement-fit | I1-2: ADR-004's "the build sets that limit high" was never true; the 4 GiB heap is GUIDE-002's proposed value | DES-001; GUIDE-002 | advisory | Fixed |
| 1 | intake | requirement-fit | I1-3: "not a protected area" was too strong; memtables and the block cache can serve wrong data | AGENTS.md Protected areas | advisory | Fixed: that code goes to smari as protected-area code |
| 1 | intake | requirement-fit | I1-4: the limit had no value marked proposed and no other ways; memtables were tied to the same answer | AGENTS.md Ask, don't guess | advisory | Fixed: 64 TiB (proposed), the other ways with reasons, the block cache and memtables a question of their own |
| 1 | intake | requirement-fit | I1-5: name CR-004's development branch | AGENTS.md Commits and merges | advisory | Fixed |
| 2 | intake | requirement-fit | I2-1, I2-2: the Context's claim that the build turns shared arenas on is wrong too; DES-003 has two lines on ADR-004 | ADR-004; DES-003 | advisory | Fixed. Round 2 verified I1-1 to I1-5 and passed with no blocking findings, so the CR moves to pre-development |
| 1 | pre-development | all four, one reviewer | PD1-1: not every user of an arena held a count; Rebuilding and Arenas gave two rules | AGENTS.md reliability lens; DES-004 | blocking | Fixed, verified in round 2: DES-004 Arena lifetime names every user, with one rule used by Rebuilding and ADR-004 |
| 1 | pre-development | reliability | PD1-2: the count could be taken at 0, the current graph had no owner, the ordering was not given, and a failed close had no handling | AGENTS.md reliability lens; STD-003 | blocking | Fixed, verified in round 2: the index holds a count; compare-and-set only above 0; release and acquire ordering; a failed close is logged, counted and retried |
| 1 | pre-development | reliability | PD1-3: the owner check of a cache block did not close the race of look-up and hold; file ids could repeat; the memtable check was called a guard | AGENTS.md reliability lens | blocking | Fixed, verified in round 2: claim before reuse, hold by compare-and-set, name read again with acquire; file ids are random and 128 bits; the memtable check detects faults |
| 1 | pre-development | reliability | PD1-4: one scripted case each; no count race, no user during a swap or removal, no failed close, no stress of the cache | AGENTS.md reliability lens | blocking | Fixed, verified in round 2: TST-004 U-51 to U-54; TST-005 U-27b under 32 threads on x86 and ARM, U-27c |
| 1 | pre-development | reliability | PD1-5: the trial closed other arenas, of 64 MiB, on an unnamed system; the summary understated p99.9 | ADR-004; REQ-021 AC2 | advisory | Fixed: ADR-004, the CR and the trial's header say what was measured, on Windows 11; P-11 adds 8 GiB and the full thread count on Linux |
| 1 | pre-development | reliability | PD1-6: how the node reads Java's limit; a node started without the script | DES-001; GUIDE-002; UX-002 | advisory | Fixed: the HotSpot diagnostic bean, 0 meaning the heap's maximum; GUIDE-002 and UX-002 say to pass the option by hand; U-20 |
| 1 | pre-development | security | PD1-7: raising the limit also raises Netty's | Security lens | advisory | Fixed: ADR-004 names the limits that bound network input; U-20 checks the reservations |
| 1 | pre-development | architecture-standards | PD1-8: the build's native options and ADR-014 still speak of no shared arenas | ADR-014; ADR-001 | advisory | Fixed: ADR-004 says the native image is no longer built; CR-004 removes the options; ADR-014 checked |
| 1 | pre-development | architecture-standards | PD1-9: replaced key tables and filter lists stay in the arena | DES-004; DES-005 | advisory | Fixed: they count as used until the arena closes |
| 1 | pre-development | requirement-fit | PD1-10: U-27b fits REQ-009 AC8 loosely | REQ-009 | advisory | Fixed: U-27b also under AC3, a record never returned wrong |
| 1 | pre-development | architecture-standards | PD1-11: a stray space in DES-004; ADR-004's decision date | STD-001 | advisory | Fixed the space. The date is set when smari approves |
| 2 | pre-development | all four, one reviewer | PD2-1: a view took its count at its first search, so a view opened before R could find the old graph closed and search the new one, missing rows gone before R | REQ-013; DES-004 Rebuilding | blocking | Fixed in part, round 3: a view takes its count when it opens, on the newest graph whose R is at most its P; the shard publishes a list of live graphs; a view below every R opens again at a newer position; U-51 |
| 2 | pre-development | reliability | PD2-2: the new graph had no count before the swap, and nothing for a rebuild that fails or whose shard leaves | DES-004 | advisory | Fixed: the rebuilder's count passes to the index at the swap, or is given back; U-51 |
| 2 | pre-development | reliability | PD2-3: the last giver needs acquire as well as release; a failed take must read with acquire; "gone" was not a value of the pointer | STD-003; AGENTS.md reliability lens | advisory | Fixed: an atomic add with acquire and release; the count read with acquire; the list is published as gone |
| 2 | pre-development | reliability | PD2-4: a failed read after a claim left the block claimed and out of the table | ADR-020 | advisory | Fixed: the block is freed, the waiters get the checked error, the cache counts it; U-27b |
| 2 | pre-development | reliability | PD2-5: the stress cases named no oracle, and ARM depends on CI | AGENTS.md reliability lens | advisory | Fixed: a mark in every piece or block, checked after each read; until CI has ARM the run is reported as not done |
| 3 | pre-development | all four, one reviewer: the round 2 fixes | PD3-1: a view opened again at a later position skipped the epoch check and the right to serve, so after a `Split` it could search half the range | DES-007; REQ-013 AC2 | blocking | Fixed, verified in round 4: the new view repeats both checks and fails with `StaleEpoch`; `query` routes again; U-51 |
| 3 | pre-development | requirement-fit | PD3-2: when the reopen happens and who does it | DES-002; DES-005 | advisory | Fixed: at open, before any hit is scored or the view is kept; `storage` closes the old view and opens a new one |
| 3 | pre-development | reliability | PD3-3: a graph at count 0 still in the list; no single writer of the list | ADR-004 | advisory | Fixed: only a count above 0 is live; the list changes by compare-and-set of a new copy |
| 3 | pre-development | reliability | PD3-4: the users table lacked the rebuilder's count on the new graph | DES-004 | advisory | Fixed |
| 3 | pre-development | reliability | PD3-5: no forced interleaving of the count drop and a view's compare-and-set | PD2-1 | advisory | Fixed: U-51 |
| 3 | pre-development | reliability | PD3-6: whether waiters of a failed read get the error at once | DES-005 | advisory | Fixed: after the one retry |
| 4 | pre-development | all four, one reviewer: the round 3 fixes | PD4-1: verified PD3-1 to PD3-6; no interleaving with a split, a leader change or a lease end serves a wrong or partial answer | REQ-013 AC2; DES-007 | none | No finding |
| 4 | pre-development | architecture-standards | PD4-2: the repeated checks belong to `replication`, and the text did not say the reopen goes back to it | DES-007 | advisory | Fixed, not reviewed: `index` answers `ViewTooOld`, and `replication` takes a new view with every check of its search path (DES-004, DES-007). Round 4 passed with no blocking findings |
| 1 | development | all four, one reviewer: commit 10f444d | D1-1: the plan's step is done as written; `JAVA_OPTS` can still lower the limit, since it comes after the script's options and Java takes the last | CR-005 Implementation plan; GUIDE-002 | none | No finding |
| 1 | development | architecture-standards | D1-2: STD-002 keeps an approved item approved for an added back-link, and does not name a code path in `links.code` | STD-002; AGENTS.md Code rules | advisory | REQ-014 stays approved; the addition is listed under Outcome and in the merge request. The wording of STD-002 is for smari. Round 1 passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| pre-development | ADR-004, DES-001, DES-003, DES-004, DES-005, DES-007, DES-013, UX-002, GUIDE-002, TST-001, TST-004, TST-005, with the numbers marked proposed under Open questions | smari | 2026-12-22 | in conversation: "I approve the pre-development stage", answering the request that named these items and numbers; round 4 passed with no blocking findings |
| done | the CR itself | smari | 2026-12-23 | in conversation: "004 and 005 are approved" |

## Hand-off

**2026-12-22, closed: the stage passed.** Round 4, which smari allowed, passed with no blocking findings. Every item the stage changed is now `proposed`, for smari's approval. Its one advisory fix, PD4-2, is not reviewed.

The earlier hand-offs below are kept as the record.

**2026-12-22, to smari, after pre-development round 3.** smari allowed a third round on the round 2 fixes. It verified PD2-2 to PD2-5, and found that the fix of PD2-1 opened a view again without the epoch check (PD3-1).

- **What is open:** the fix of PD3-1, not reviewed, with the advisory PD3-2 to PD3-6. They touch DES-004 (Arena lifetime), DES-005 (The block cache) and TST-004 U-51.
- **Needed from smari:** a fourth round limited to these fixes, or approval of the stage as it stands.

**2026-12-22, to smari, after pre-development round 2.** Round 2 verified PD1-1 to PD1-4 and raised one blocking finding, PD2-1, so the stage stops here as AGENTS.md requires.

- **What was tried:** two rounds with one reviewer each and all four lenses. Round 1 found 4 blocking findings; round 2 verified them and found 1.
- **What is open:** the fix of PD2-1, not reviewed. It touches DES-004 (Searching a shard, Rebuilding, Arena lifetime) and TST-004 U-51 and U-52.
- **Branch:** `cr-005-off-heap-memory-on-the-jvm`; nothing is pushed.
- **Needed from smari:** a third round limited to the PD2 fixes, or approval of the stage as it stands.

## Outcome

**Pre-development, approved by smari on 2026-12-22, merged as pull request #5.** ADR-004 amended; DES-001, DES-003, DES-004, DES-005, DES-007, DES-013, UX-002, GUIDE-002, TST-001, TST-004 and TST-005 changed and approved. `tools/arena-trial/ArenaCloseTrial.java` added.

**Development,** on branch `cr-005-off-heap-memory-on-the-jvm-development`, commit 10f444d, pull request #7:

| Path | What changed |
|---|---|
| `node/build.gradle.kts` | `-XX:MaxDirectMemorySize=64t` added to `applicationDefaultJvmArgs` (ADR-004) |
| REQ-014 `links.code` | `node/build.gradle.kts` added, as AGENTS.md asks. A link only, so REQ-014 stays `approved` |

**Checks, 2026-12-22.** `gradlew.bat build` passed. `:node:installDist`; `node.bat` holds the option. Started with `JAVA_OPTS="-XX:+PrintFlagsFinal -Xmx1g"`, the node reported `MaxDirectMemorySize = 70368744177664` from the command line, with the Z collector, and "Startup completed". The rest of TST-001 U-20 waits for the check of DES-001, built in PLAN-001.

**For smari, outside this CR:** STD-002 names back-links, not code paths, as edits that keep an item approved. AGENTS.md asks for code paths in `links.code`. A line in STD-002 would join the two.

No CRs raised.

**Merged and tested, 2026-12-22.** smari merged the development branch as pull request #7. On `main` after the merge, `gradlew.bat build` passes. The step's test was the start check above; the rest of TST-001 U-20 waits for DES-001's check in PLAN-001, so no gap is raised. The CR is done; its `status` stays `draft` until smari approves it.
