---
id: ADR-017
type: decision
title: Build indexes in the background and search new records exactly
status: superseded
owner: smari
created: 2026-12-16
decided: 2026-12-18
superseded_by: ADR-022
links:
  requirements: [REQ-004, REQ-011, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-003, ADR-009, ADR-012, ADR-021, ADR-022]
  designs: [ARCH-001, DES-002, DES-004, DES-005, DES-007, DES-010, DES-011]
  standards: []
  plans: []
  changes: [CR-002, CR-004]
---

## Context

A strong search must see every acknowledged write (REQ-013 AC2), while a shard takes 5,000 puts per second (REQ-021 AC3). Adding a vector to an HNSW graph compares it with many others, at least the 100 candidates of `ef_construction` (ADR-009). spec/04 leaves open whether that happens during the write.

## Decision

A write never waits for an index. Graphs are built in the background for each segment, and records not yet in a graph are searched exactly.

- A segment is searchable as soon as it is published, and its graph is added when it is ready. A segment from a flush usually gets none, because the next merge would replace it (DES-004).
- Graphs are built on their own threads, half as many as the processor cores by default (proposed). Requests keep the other cores.
- **Limit on unindexed records:** above 200,000 records without a graph in one shard (proposed), compaction waits, so that building catches up. Merges of segments without a graph go on. Above 400,000 on the shard's leader (proposed), the leader slows writes.
- **Other replicas** over a limit never slow writes, and neither does one that is still copying (REQ-011 AC9). Searches prefer replicas below the limits; `query` reads the numbers from `cluster`, which gets them from the heartbeats (ADR-012).
- The length of the build queue is a metric (REQ-015 AC1).

## Options considered

- **Background build with exact search of new records** — chosen. Writes stay fast, and strong search stays complete.
- **Build during the write** — no scan needed. Rejected because it would set the write rate, and every replica would pay it before confirming.
- **Background build, with new records missing from results** — fastest. Rejected because it breaks REQ-013 AC2.

## Consequences

- Searches get slower while much data is loaded, because more records are scanned. The limits bound this.
- REQ-021 AC2 is measured with all graphs built. Search speed under heavy writes has no target yet.
- Whether building keeps up with 5,000 puts per second on 16 cores is not known yet. Compaction builds graphs again, which multiplies the work.
- **First trial (2026-12-17):** graphs on full vectors, as first planned, reached about a third of the rate that a steady load needs. Codes and 100 candidates reach it with a small margin (DES-004). The trial used artificial data on one development machine, so the gate below stays.
- **Gate:** the first change to the index module measures a load of 30 minutes (proposed) at that rate. If building falls behind, this decision and ADR-009 reopen before any other module depends on them.

## Open questions

- (smari) Confirm the thread share, the two limits and the 30-minute measurement (proposed).
