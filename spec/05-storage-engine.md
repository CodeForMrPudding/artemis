# Module: Storage Engine

Status: **Not yet designed** (stub)

## Purpose
Local, single-node persistence layer for a shard's data: raw vectors,
metadata, serialized ANN index structures, and the write-ahead log (WAL).
Purely local — no network or cluster awareness. The Replication Layer
applies committed Raft log entries through this module's write path.

## Responsibilities
- On-disk layout and storage format for records (key, vector, metadata,
  payload) and index structures.
- Write-ahead logging for crash recovery and as the substrate Raft log
  entries are applied through.
- Read path: point lookup by key, and support for the Index Manager's
  vector/index reads.
- Compaction and garbage collection (e.g. reclaiming space from deleted or
  overwritten vectors).
- Snapshotting: full-state snapshots used both for local crash recovery and
  for transferring state to new Raft replicas (shard replica catch-up).
- Durability guarantees (fsync policy) configurable against
  throughput/latency tradeoffs.

## Out of Scope
- Replication/consensus across nodes (Replication Layer).
- Index algorithm internals (Index Manager) — this module stores/loads
  whatever byte representation the Index Manager gives it.

## Dependencies
- None externally (foundational). Called by Replication Layer (apply path)
  and Index Manager (index persistence).

## Open Questions
- Underlying storage substrate: custom LSM-tree, embedded engine (e.g.
  RocksDB-like), or memory-mapped files tailored to fixed-width vectors?
- Snapshot format and incremental snapshot support for large shards.
- Separation of hot (in-memory index) vs. cold (on-disk raw vectors)
  storage tiers.
- WAL retention/truncation policy tied to Raft log compaction.

## TODO
- [ ] Choose/justify storage substrate.
- [ ] Define on-disk record and index file formats.
- [ ] Define snapshot protocol (format + transfer mechanics).
- [ ] Define compaction strategy and triggers.
