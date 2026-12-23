---
id: ADR-008
type: decision
title: Partition each collection by ranges of a keyed hash
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-22
links:
  requirements: [REQ-004, REQ-010, REQ-012, REQ-021, REQ-028]
  decisions: [ADR-002, ADR-003, ADR-005, ADR-007, ADR-018]
  designs: [ARCH-001, DES-005, DES-006, DES-009, DES-013]
  standards: []
  plans: []
  changes: [CR-002, CR-004, CR-007]
---

## Context

A collection must spread over nodes (REQ-010 AC1), split without failing requests (AC3), and send each key operation to one shard (AC5). spec/06 expects hash partitioning in v1.

## Decision

A record belongs to the shard that owns the range containing the 64-bit hash of its key.

- **Hash:** the first 64 bits of HMAC-SHA-256 from the JDK, with a random 256-bit secret per collection. The secret is stored in the cluster records (ADR-007) and never changes during the life of the collection.
- **Ranges:** each shard owns one continuous range of hash values. "Neighbouring" in REQ-028 AC1 means neighbouring ranges.
- **Start:** a new collection has one shard for each `up` node, at most 16 (proposed), with equal ranges (DES-006). CR-004 changed this from one shard, so that writes reach every node's leaders at once.
- **Split:** the range is cut where half the data lies on each side.
- **Order on disk:** records are stored by hash, then by key. A split therefore gives each half one continuous part of every segment, and both halves share the files until compaction separates them.
- **Search** contacts every shard of the collection (REQ-010 AC6).

## Options considered

- **Ranges of a keyed hash** — chosen. Data spreads evenly, and splitting is cheap.
- **Ranges of the key itself** — allows ordered scans. Rejected because keys written in order all reach one shard, and no requirement needs ordered scans.
- **A faster keyed hash such as SipHash** — less work per key. Rejected because the JDK has none, and ADR-002 rules out writing our own cryptography.
- **Fixed number of hash buckets** — simplest map. Rejected because the number must be guessed when the collection is created.
- **Grouping similar vectors** — a search would contact fewer shards. Left for later, as spec/06 suggests: groups drift as data changes, and a key no longer tells its shard.

## Consequences

- `StorageEngine.scan` promises ascending key order today. DES-005 changes that contract to hash order, then key.
- The cost of a search grows with the number of shards; the split threshold keeps that number low.
- Each request computes one hash of its key. DES-006 measures that cost against the 5,000 puts per second of REQ-021 AC3.
- The random secret stops a client from choosing keys that all land in one shard.
