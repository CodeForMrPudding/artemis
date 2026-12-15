# Module: Index Manager

Status: **Not yet designed** (stub)

## Purpose
Builds, maintains, and searches the approximate nearest-neighbor (ANN)
index structures for each collection/shard. Bridges the Mathematical
Engine (which supplies distance computation) and the Storage Engine (which
persists the index and raw vectors).

## Responsibilities
- Maintain in-memory and/or on-disk ANN index structures per
  shard/collection (candidate algorithms: HNSW graph, IVF with inverted
  lists, IVF-PQ with product quantization — final choice(s) documented
  here once decided).
- Support incremental insert of new vectors without a full rebuild.
- Run background maintenance: index compaction/merges, periodic full
  rebuilds if needed for quality, garbage collection of deleted vectors.
- Serve nearest-neighbor search requests from the Query Processor for a
  given shard, returning a local top-k with scores.
- Support metadata filter pushdown where the index structure allows
  filtering during traversal rather than post-filtering.
- Expose index build/rebuild as an operation the Cluster Manager can
  trigger during rebalancing (e.g. after a shard split).

## Out of Scope
- Distance math itself (Mathematical Engine).
- Persistence format details beyond what's needed to (de)serialize the
  index (Storage Engine).
- Sharding decisions (Sharding & Partitioning Manager).

## Dependencies
- Mathematical Engine (distance computation during build & search)
- Storage Engine (persist/load index structures, raw vectors)

## Open Questions
- Which ANN algorithm(s) ship in v1 — HNSW (better recall/latency,
  higher memory) vs. IVF-PQ (better memory efficiency, more tuning)?
  Support both, selectable per collection?
- Index build cost model: synchronous on write vs. async background build
  with brute-force fallback until ready.
- How index rebuild interacts with Multi-Raft log application (must stay
  deterministic/replayable across replicas).
- Recall/latency tuning knobs exposed to the user per collection (e.g.
  `ef_search`, `nprobe`).

## TODO
- [ ] Algorithm selection and comparison (HNSW vs IVF-PQ vs others).
- [ ] Incremental update strategy.
- [ ] Index serialization format (shared with Storage Engine spec).
- [ ] Background maintenance scheduling.
