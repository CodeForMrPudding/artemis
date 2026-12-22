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
stage: intake
handoff:
links:
  requirements: [REQ-009, REQ-021]
  decisions: [ADR-001, ADR-004, ADR-014]
  designs: [DES-001, DES-003, DES-004, DES-005]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005]
  guides: [GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-004]
  code: []
  tests: []
---

## Request

smari, 2026-12-22, on the proposal to open a CR for ADR-004 once CR-004 moved production to the virtual machine: "yeah fix it".

The proposal was to correct two facts in ADR-004 that no longer hold, and to settle whether shared arenas come back. ADR-004 forbade them only because a native image could not combine them with the Vector API. ADR-001, as amended by CR-004, runs production on the virtual machine, where both work together.

## Impact assessment

ADR-004 decides how Artemis holds bulk data off the heap. Three parts of it rest on the native image, which production no longer uses.

| Item | What changes |
|---|---|
| ADR-004 | Corrects the build facts (the Context paragraph and the first Consequence). Decides again how memory shared by threads is allocated and freed (No shared arenas), and how the limit of direct memory is set |
| DES-005 | Memory: "taken in steps of 64 MiB and never given back" follows from that decision |
| DES-004 | Memory of an old graph after a rebuild, and of a shard that leaves the node: whether it returns to the system or to Artemis's own supply |
| DES-001 | The setting check against "the limit of direct memory", and where that limit comes from |
| UX-002, GUIDE-002 | Memory: how operators set the limit of direct memory, if they must |
| DES-003 | Its line on ADR-004 gives the native image as the reason for no shared arenas |
| TST-001, TST-004, TST-005 | Cases for the memory check, for memory that returns, and for access after memory is freed |
| ADR-014 | Checked, likely unchanged: its Context records what was checked on 2026-12-16, which stays true |
| ADR-001 | Checked, unchanged: it already keeps large data off the heap (ADR-004) |
| REQ-009, REQ-021 | Checked, unchanged: durability and the latency targets do not change; the design must keep them |

**A start-up fault found at intake.** GUIDE-002 gives the heap 4 GiB (`-Xmx4g`). Java's limit of direct memory defaults to the heap's size, and arenas count against it (ADR-004). `artemis.storage.memory-mib` defaults to three quarters of the machine, 96 GiB on the reference cluster. DES-001 refuses a setting above the limit, so a node started as GUIDE-002 says would not start. Nothing sets the limit today.

**Entry stage:** pre-development, at architecture, because the change amends an approved decision, ADR-004. It is not a protected area: the bytes on disk and the write and recovery path do not change.

**What does not apply:** no requirement changes, so there is no product stage. Little-endian bytes and every file format stay as they are.

## Dependencies

None to branch: this CR branches from `master`. Its development step changes `node/build.gradle.kts`, which CR-004's unmerged development branch also changes, so that step starts after CR-004 merges. The back-link this CR adds to CR-004 sits beside a line that branch also changes, so this branch is rebased on `master` once CR-004 merges.

## Implementation plan

Filled in at pre-development.

## Open questions

- (smari) **Shared arenas.** Recommended: allow them again for large pieces that live long and are freed rarely: a shard's graph and search data, and the block cache. An arena is closed only after Artemis's own count of its readers falls to zero. Memtables keep their fixed set of reused blocks. Why:
  - memory returns to the machine when a shard leaves the node or a rebuild drops the old graph;
  - a read of freed memory fails with a checked error, where a reused block would hand back another shard's data;
  - the cost is a short pause of every thread at each close, so closes stay rare and in bulk. Pre-development measures it.
  - The other way is to keep `Arena.global` and reuse every block, as now: simpler, but memory never returns, and a reuse fault can serve wrong data.
- (smari) **The limit of direct memory (proposed).** The start script sets `-XX:MaxDirectMemorySize` far above any machine, and `artemis.storage.memory-mib` stays the only limit that counts. Operators then set nothing new.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
