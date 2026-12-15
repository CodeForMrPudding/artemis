# Module: Replication Layer (Multi-Raft)

Status: **Not yet designed** (stub)

## Purpose
Provides consistency and fault tolerance for each shard by running an
independent Raft consensus group per shard ("Multi-Raft", following the
CockroachDB/TiKV model). Handles leader election, log replication, and
applying committed entries to the Storage Engine, so the rest of the system
can treat a shard's data as consistently replicated without dealing with
consensus directly.

## Responsibilities
- Run one Raft group per shard: leader election, log replication to
  followers, commit/apply pipeline.
- Provide linearizable (or configurably relaxed) reads and writes for a
  shard through its current leader.
- Handle replica lifecycle: adding/removing a replica (used by the Cluster
  Manager during rebalancing), snapshot transfer to bootstrap a new
  replica (via the Storage Engine's snapshot mechanism).
- Detect and recover from leader failure (re-election) and lagging
  followers (log truncation/snapshot catch-up).
- Batch/pipeline Raft groups efficiently across many shards per node
  (a node hosts replicas for many shards — naive one-thread-per-group
  doesn't scale, hence "Multi-Raft" optimizations like shared heartbeats).

## Out of Scope
- Deciding shard boundaries (Sharding & Partitioning Manager).
- Deciding which nodes host which replicas (Cluster Manager) — this module
  executes replica membership changes once decided, it doesn't decide
  placement.
- Local persistence format (Storage Engine).

## Dependencies
- Storage Engine (apply committed entries, snapshot read/write)
- Transport/RPC Layer (Raft RPCs between replicas)
- Cluster Manager (replica placement decisions feed into membership
  changes here)

## Open Questions
- Read consistency options exposed upward: leader-only linearizable reads
  vs. follower reads with bounded staleness for search workloads.
- Multi-Raft scheduling/batching strategy (shared thread pool, heartbeat
  coalescing) to support many shards per node efficiently.
- Snapshot size/transfer strategy for large vector shards (index +
  raw vectors can be large — incremental snapshots?).
- Write batching/quorum tuning (replica count, e.g. 3 vs. 5).

## TODO
- [ ] Raft implementation approach (from scratch vs. adapting an existing
      library, per this codebase's language/runtime).
- [ ] Define per-shard Raft group lifecycle (create, add/remove replica,
      destroy).
- [ ] Define snapshot transfer protocol (ties to Storage Engine spec).
- [ ] Define read-consistency modes exposed to Query Processor.
