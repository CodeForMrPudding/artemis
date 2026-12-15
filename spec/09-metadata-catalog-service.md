# Module: Metadata & Catalog Service

Status: **Not yet designed** (stub)

## Purpose
The strongly-consistent source of truth for cluster topology and schema:
the shard map, collection schemas/configuration, the live node roster, and
Raft group membership for every shard. Backed by its own dedicated Raft
group (small, separate from data shards — analogous to etcd or CockroachDB's
"meta ranges" / TiKV's PD), so it survives node failure independently of
any particular data shard.

## Responsibilities
- Store and serve the shard map (shard ID → range/bucket → Raft group →
  replica node list) to the Sharding & Partitioning Manager, Query
  Processor, and Client API Gateway.
- Store collection definitions: dimensionality, default similarity metric,
  index configuration, metadata schema/indexed fields.
- Store the node roster and cluster-level configuration.
- Provide linearizable reads of topology (routing must never use stale
  data that points at a shard that's moved) with an efficient
  caching/invalidation story for hot-path lookups (routing can't afford a
  consensus round-trip per request).
- Serve as the coordination point for topology changes initiated by the
  Cluster Manager and Sharding & Partitioning Manager (compare-and-swap
  style updates to avoid conflicting concurrent changes).

## Out of Scope
- Actually moving data (Replication Layer / Cluster Manager execute moves;
  this module only records the resulting topology).
- Per-shard data Raft groups (Replication Layer) — this module's own Raft
  group is separate and much smaller/lower-throughput.

## Dependencies
- Its own internal Raft group (could reuse the Replication Layer's Raft
  implementation, generalized).
- Transport/RPC Layer.

## Open Questions
- Caching strategy for shard-map lookups on the hot path (gateway/query
  processor can't hit consensus per request) — versioned cache with
  push/pull invalidation?
- Bootstrap: how the very first metadata Raft group is formed when the
  cluster is created.
- Whether collection schema changes need to be transactional/versioned
  (e.g. changing similarity metric on an existing collection).

## TODO
- [ ] Define metadata schema (shard map, collection config, node roster).
- [ ] Define client-side caching + invalidation protocol.
- [ ] Define cluster bootstrap procedure.
- [ ] Define API surface consumed by other modules.
