# Module: Sharding & Partitioning Manager

Status: **Not yet designed** (stub)

## Purpose
Decides how a collection's key/vector space is split into shards, and
tracks which shard owns which portion of the space. Produces the shard map
that the Client API Gateway and Query Processor use to route requests, and
works with the Cluster Manager to trigger shard splits/merges as data
volume or load changes.

## Responsibilities
- Define the partitioning scheme:
  - Hash-based (partition by hash of key) — simple, even distribution,
    but no locality between similar vectors.
  - Range-based (partition by key range) — enables range scans, needs
    active rebalancing as ranges grow.
  - Cluster-aware/semantic partitioning (partition by proximity in vector
    space, e.g. coarse clustering) — can reduce fan-out for similarity
    queries at the cost of rebalancing complexity.
- Maintain the authoritative shard map (shard ID → key/vector range or
  hash bucket → owning Raft group → replica node list), persisted via the
  Metadata & Catalog Service.
- Detect when a shard should split (too large / too hot) or merge (too
  small), and initiate the operation in coordination with the Cluster
  Manager and Replication Layer.
- Provide the routing function used by the Query Processor: given a key or
  query vector, which shard(s) must be contacted.

## Out of Scope
- Physical replica placement across nodes (Cluster Manager).
- Consensus/replication mechanics of a shard once defined (Replication
  Layer).

## Dependencies
- Metadata & Catalog Service (shard map source of truth)
- Cluster Manager (executes placement/rebalancing decisions)
- Replication Layer (shard = one Raft group)

## Open Questions
- Default partitioning scheme for v1 (likely hash-based for simplicity;
  semantic partitioning as a later optimization).
- Split/merge thresholds (size-based, QPS-based, or both).
- How query routing behaves for similarity search under hash partitioning
  (must fan out to all shards, since similar vectors aren't co-located) vs.
  under semantic partitioning (can route to a subset — this is a key
  design tradeoff to resolve here).
- Re-sharding without downtime: how in-flight queries are handled during a
  split/merge.

## TODO
- [ ] Decide v1 partitioning scheme and document tradeoffs.
- [ ] Define shard map schema.
- [ ] Define split/merge protocol and triggers.
- [ ] Define routing algorithm for both KV and similarity queries.
