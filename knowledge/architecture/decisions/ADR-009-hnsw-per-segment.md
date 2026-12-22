---
id: ADR-009
type: decision
title: Index each segment with HNSW and scan exactly where there is no index
status: superseded
owner: smari
created: 2026-12-16
decided: 2026-12-18
superseded_by: ADR-021
links:
  ux: [UX-001]
  requirements: [REQ-004, REQ-005, REQ-006, REQ-013, REQ-021]
  decisions: [ADR-002, ADR-003, ADR-004, ADR-014, ADR-017, ADR-020, ADR-021, ADR-022]
  designs: [ARCH-001, DES-003, DES-004]
  standards: []
  plans: []
  changes: [CR-002, CR-004]
---

## Context

Approximate search must reach recall@10 of 0.95 at a p95 of 20 ms over 1 million vectors (REQ-021 AC1, AC2). It must also work with filters (REQ-006 AC6) and deletes (REQ-013 AC2). spec/04 leaves the choice between HNSW and IVF-PQ open.

HNSW (hierarchical navigable small world) is a graph that links each vector to near neighbours. IVF-PQ groups vectors into lists and compresses them.

## Decision

Each segment gets its own immutable HNSW graph for the collection's default metric, and everything without a graph is searched exactly.

- **Search in a shard:** search every segment's graph, scan the memtable and any segment without a graph, then merge. A record counts only if it is the newest version of its key.
- **Copies:** a new replica receives the finished graphs with the snapshot (ADR-003) and builds only the missing ones. A graph file means the same on every node (ADR-004).
- **Exact mode, and metrics other than the default:** scan all vectors (REQ-005 AC6).
- **Filters:** each segment lists its records by metadata field and value, so the number of matches is known first. Few matches are scanned exactly. Otherwise the graph is walked, and the walk continues until it has enough matching candidates. DES-004 sets the switch-over point from measurements, so that REQ-006 AC6 holds on both sides of it.
- **Collection settings (`index` in UX-001):** `m`, links per vector, 4 to 64, 16 by default; `ef_construction`, candidates while building, 16 to 1,000, 100 by default (all proposed). Another value gives `INVALID_ARGUMENT` with the range.
- **Effort 1 to 10** sets how many candidates a search keeps. DES-004 sets the numbers from measurements.
- **Several graphs** for one segment are allowed when the memory for building is too small for one (DES-004).
- **Codes (proposed):** graphs are built and walked on copies of the vectors with one byte for each component. The full vectors stay, and every score in a result comes from them.

## Options considered

- **HNSW per segment** — chosen. A graph that never changes needs no locks and no crash recovery, and a replica can build its own.
- **One HNSW graph per shard, updated in place** — one graph to search. Rejected because deletes damage the graph, and changing it safely on disk needs its own log.
- **IVF-PQ** — far less memory. Rejected for v1 because it needs training data and more tuning to reach the recall target. It can be added later as a second index type.
- **Graphs on the full vectors** — no copies. This was the first choice. Rejected because a trial built only 3,165 to 7,153 rows per second on 6 threads, against 11,671 with codes and the same recall (DES-004).
- **Exact search only** — perfect recall. Rejected: scanning 1 million vectors of 768 dimensions reads about 3 GiB for each search.

## Consequences

- Compaction rebuilds graphs, which is the largest use of CPU while data is loaded. Copying the largest graph and adding the other records to it reduces that.
- A search is fast only when vectors and graphs fit in memory. With codes, one million vectors of 768 dimensions need about 0.9 GiB for the walks. Full vectors are read only for the last candidates.
- Replicas can have different graphs, so an approximate search may return slightly different results on another replica. Exact search does not (ADR-014).

## Open questions

- (smari) Confirm the ranges and defaults of `m` and `ef_construction` (proposed).
- (smari) Confirm codes (proposed). They add 25% to the disk space of the vectors.
