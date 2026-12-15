# Module: Cluster Manager

Status: **Not yet designed** (stub)

## Purpose
Tracks live cluster membership and runs the automatic rebalancer: monitors
shard size/load and shard-to-node placement, and triggers shard
moves/splits/merges and replica re-placement to keep the cluster balanced
as nodes join, leave, or fail.

## Responsibilities
- Node membership: detect node join/leave, detect failures (e.g. via a
  gossip protocol or heartbeats), maintain the live node roster.
- Replica placement: decide which nodes host which shard replicas,
  respecting constraints (e.g. spread replicas across failure domains/AZs).
- Automatic rebalancing: continuously (or periodically) evaluate
  shard-to-node distribution and trigger replica moves to correct
  imbalance after topology changes.
- React to node failure: initiate re-replication of shards that lost a
  replica to restore the target replication factor.
- Coordinate with the Sharding & Partitioning Manager for split/merge
  triggers, and execute the resulting placement via the Replication Layer's
  membership-change operations.

## Out of Scope
- Deciding shard boundaries themselves (Sharding & Partitioning Manager).
- Raft group internals (Replication Layer).
- Persisting the authoritative topology (Metadata & Catalog Service) — this
  module reads/writes through that service, it isn't the source of truth
  itself.

## Dependencies
- Metadata & Catalog Service (topology source of truth)
- Sharding & Partitioning Manager (split/merge triggers)
- Replication Layer (executes replica add/remove)
- Transport/RPC Layer (membership/health protocol)
- Observability (feeds load/health signals into rebalancing decisions)

## Open Questions
- Membership/failure-detection protocol: gossip (SWIM-style) vs. relying
  entirely on the Metadata & Catalog Service's Raft group for liveness.
- Rebalancing trigger cadence and thresholds (avoid thrashing on transient
  imbalance).
- Placement constraints model (failure domains, rack/AZ awareness,
  heterogeneous node capacity).
- How rebalancing throttles itself to avoid saturating the network/disk
  during large data moves.

## TODO
- [ ] Choose membership/failure-detection protocol.
- [ ] Define placement constraint model.
- [ ] Define rebalancer algorithm and trigger conditions.
- [ ] Define throttling/backpressure for data movement.
