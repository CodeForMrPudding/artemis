# Artemis: A Distributed Vector Database

## 1. Overview

Artemis is a distributed, horizontally-scalable NoSQL database purpose-built for
storing high-dimensional vectors and retrieving them by similarity rather than
by exact match. It is designed from the ground up (no third-party vector-search
engine embedded) as a set of cooperating modules: a query layer that
understands a similarity-search query language, a mathematical engine that
implements the distance/similarity metrics and approximate nearest-neighbor
(ANN) algorithms, and a storage/consensus layer that shards and replicates
data across a cluster using per-shard Raft groups ("Multi-Raft"), with
automatic rebalancing as the cluster grows, shrinks, or experiences failures.

This document is the top-level architecture spec. Each module gets its own
detailed design document under [`spec/`](spec/), written and refined
separately. This file defines module boundaries, responsibilities, and how
they interact, so the individual specs stay consistent with each other.

## 2. Goals and Non-Goals

**Goals**
- Store vectors (+ associated metadata/payload) as the primary data type,
  addressed by a key, similar to a key-value store.
- Answer approximate and exact nearest-neighbor queries with a pluggable
  choice of similarity metric (cosine, Euclidean/L2, dot product, Manhattan,
  etc.) selected per query.
- Scale horizontally via sharding; tolerate node failure via replication and
  consensus; rebalance automatically without manual operator intervention.
- Provide a small, predictable query surface rather than a general-purpose
  query language.

**Non-Goals (initially)**
- Full SQL compatibility or relational joins.
- Built-in embedding generation (turning raw text/images into vectors) is
  out of scope for v1 — clients supply already-vectorized data. A pluggable
  embedding-provider hook may be considered later as an optional module.
- Multi-region active-active writes (single-region, multi-AZ is the initial
  target; cross-region replication is a future extension).

## 3. Data Model

- **Collection**: a named group of vectors sharing dimensionality, a default
  similarity metric, and an index configuration (analogous to a table).
- **Record**: `{ key, vector: [f32; N], metadata: {...}, payload?: bytes }`.
  The key is the primary identifier used for direct GET/PUT/DELETE; the
  vector is what similarity search is performed over; metadata supports
  filtered search (e.g. `WHERE category = "x"`).
- **Vector**: a fixed-length array of floats (dimensionality fixed per
  collection). Stored both in raw form (for exactness/rebuild) and inside
  whatever ANN index structure the collection is configured to use.

## 4. Query Model (illustrative, subject to change)

Two query shapes are supported:

1. **Key lookup** (standard KV semantics): `GET <key>` → returns the record.
2. **Similarity search**: a query vector plus a similarity model selector,
   e.g.:

   ```
   GET "<vectorized_characters>" : <similarity_model> [TOP k] [WHERE <metadata_filter>]
   ```

   Example: `GET "[0.12, 0.98, ...]" : cosine TOP 10 WHERE category = "shoes"`

   The `<similarity_model>` token selects the distance function (`cosine`,
   `l2`, `dot`, `manhattan`, ...) and implicitly which ANN index variant is
   eligible to serve the query. The Query Processor is responsible for
   parsing this syntax into an internal query plan; the exact grammar is
   owned by that module's spec, not fixed here.

Writes follow standard KV verbs: `PUT <key> <vector> [metadata]`,
`DELETE <key>`.

## 5. High-Level Architecture

```
                     ┌─────────────────────┐
        client  ───▶ │  Client API Gateway  │
                     └─────────┬───────────┘
                               ▼
                     ┌─────────────────────┐
                     │   Query Processor    │  (parse, plan, route, merge)
                     └─────────┬───────────┘
                               ▼
        ┌──────────────────────────────────────────┐
        │              Per-Shard Execution           │
        │  ┌────────────┐   ┌──────────────────┐     │
        │  │Math Engine │◀─▶│  Index Manager    │     │
        │  │(similarity)│   │ (HNSW / IVF / PQ) │     │
        │  └────────────┘   └────────┬─────────┘     │
        │                             ▼               │
        │                    ┌────────────────┐       │
        │                    │ Storage Engine  │       │
        │                    └────────┬───────┘       │
        │                             ▼               │
        │                    ┌────────────────┐       │
        │                    │Replication Layer│       │
        │                    │  (Multi-Raft)   │       │
        │                    └────────────────┘       │
        └──────────────────────────────────────────────┘
                               ▲
                               │ topology, shard map
                     ┌─────────┴───────────┐
                     │ Metadata / Catalog    │◀──▶ Cluster Manager
                     │ Service (Raft-backed) │     (membership, rebalancer)
                     └──────────────────────┘

  Cross-cutting: Transport/RPC Layer, Observability, Security
```

## 6. Modules

Each module below will have its own spec file in `spec/`. This section
defines *what* each module is responsible for and its boundaries with
neighboring modules, so the detailed specs don't drift apart.

### 6.1 Client API Gateway
Front door for all client traffic. Terminates client connections
(gRPC/HTTP), authenticates requests, applies rate limits/quotas, and hands
parsed-but-not-yet-planned requests to the Query Processor. Stateless and
horizontally scalable — any gateway node can serve any client. Also exposes
cluster admin endpoints (create/drop collection, cluster status).

### 6.2 Query Processor
Owns the query language: parsing (`GET "<vector>" : <model>` syntax and KV
verbs), validation (dimensionality checks, known-metric checks), query
planning (which shards must be contacted, whether a metadata filter can be
pushed down), fan-out to the relevant shard leaders/replicas, and result
merging (k-way merge of top-k lists returned per shard into a final top-k).
Does not itself compute distances or touch disk — it orchestrates.

### 6.3 Mathematical Engine
Implements the actual similarity/distance functions (cosine similarity,
Euclidean/L2, dot product, Manhattan, and extensible custom metrics) and the
core numerical kernels used during both index build and query time
(distance computation, normalization, quantization arithmetic for
compressed vectors). Optimized for the hardware (SIMD where available).
Consumed by both the Index Manager (build/search) and, for brute-force
fallback paths, directly by shard execution.

### 6.4 Index Manager
Builds and maintains the ANN index structures per shard/collection (e.g.
HNSW graphs, IVF lists, product quantization codebooks — the specific
algorithm mix is decided in this module's own spec). Handles incremental
inserts, background rebuilds/merges/compaction of indexes, and exposes a
search interface to the Query Processor. Reads/writes index data through
the Storage Engine.

### 6.5 Storage Engine
Local, single-node persistence for a shard: raw vectors, metadata, the
serialized index structures, and the write-ahead log (WAL) used for
crash recovery and Raft log application. Owns on-disk layout, compaction,
and snapshotting (used both for crash recovery and for Raft snapshot
transfer to new replicas). No network or cluster awareness — purely local.

### 6.6 Sharding & Partitioning Manager
Decides how the vector key space is split into shards (hash-based,
range-based, or cluster-aware partitioning of the vector space) and which
shard a given key/query belongs to. Produces and maintains the shard map
that the Query Processor and Client API Gateway consult to route requests.
Works closely with the Cluster Manager to trigger splits/merges of shards
as data volume changes.

### 6.7 Replication Layer (Multi-Raft)
Provides consistency and fault tolerance for each shard via an independent
Raft consensus group per shard ("Multi-Raft", as in CockroachDB/TiKV).
Handles leader election, log replication, and applying committed writes to
the Storage Engine. Exposes a consistent read/write interface to the shard
so the rest of the system doesn't deal with consensus directly.

### 6.8 Cluster Manager
Tracks live cluster membership (node join/leave/failure detection, e.g. via
a gossip protocol), and runs the **automatic rebalancer**: monitors shard
sizes/load/hot-spots and shard-to-node placement, and triggers shard
moves/splits/merges and replica re-placement to keep the cluster balanced
after topology changes (node added/removed/died). Coordinates with the
Metadata/Catalog Service, which is the source of truth it reads from and
writes decisions to.

### 6.9 Metadata & Catalog Service
The strongly-consistent source of truth for cluster topology: the shard
map, collection schemas/configs, node roster, and Raft group membership
for every shard. Itself backed by a dedicated Raft group (or small
Raft-backed metadata store, akin to etcd/PD) so it survives node failure.
All other modules treat this as the authority on "where is shard X" and
"what does collection Y look like."

### 6.10 Transport / RPC Layer
Cross-cutting networking substrate used by every other module for
inter-node communication: Raft RPCs, shard-to-shard traffic, gateway-to-shard
routing. Owns connection pooling, serialization, retries/backoff, and
TLS transport security.

### 6.11 Observability
Cross-cutting metrics, structured logging, and distributed tracing across
all modules, plus health/readiness endpoints used by the Cluster Manager
and external orchestration (e.g. Kubernetes).

### 6.12 Security
Cross-cutting authentication (who is the client), authorization (what
collections/operations they can access), encryption in transit (via the
Transport Layer) and at rest (via the Storage Engine), and multi-tenancy
isolation if/when supported.

## 7. Module Interaction Summary

| Module | Talks to | Owns |
|---|---|---|
| Client API Gateway | Query Processor | client connections, authN entry point |
| Query Processor | Sharding Manager, Index Manager (via shard RPC), Math Engine (brute-force paths) | query parsing/planning/merging |
| Mathematical Engine | (library, called by Index Manager & Query Processor) | distance/similarity math, SIMD kernels |
| Index Manager | Storage Engine, Math Engine | ANN index structures & search |
| Storage Engine | Replication Layer (applies committed entries) | on-disk vectors/metadata/WAL/snapshots |
| Sharding & Partitioning Manager | Metadata/Catalog Service, Cluster Manager | shard map, split/merge decisions |
| Replication Layer (Multi-Raft) | Transport Layer, Storage Engine | per-shard consensus & replication |
| Cluster Manager | Metadata/Catalog Service, Sharding Manager | membership, failure detection, rebalancing |
| Metadata & Catalog Service | (its own Raft group) | topology/schema source of truth |
| Transport/RPC Layer | everyone | inter-node networking |
| Observability | everyone | metrics/logs/traces |
| Security | Transport Layer, Client API Gateway, Storage Engine | authN/Z, encryption |

## 8. Per-Module Specs

Detailed design for each module lives under [`spec/`](spec/):

- [`spec/01-client-api-gateway.md`](spec/01-client-api-gateway.md)
- [`spec/02-query-processor.md`](spec/02-query-processor.md)
- [`spec/03-mathematical-engine.md`](spec/03-mathematical-engine.md)
- [`spec/04-index-manager.md`](spec/04-index-manager.md)
- [`spec/05-storage-engine.md`](spec/05-storage-engine.md)
- [`spec/06-sharding-partitioning.md`](spec/06-sharding-partitioning.md)
- [`spec/07-replication-multiraft.md`](spec/07-replication-multiraft.md)
- [`spec/08-cluster-manager.md`](spec/08-cluster-manager.md)
- [`spec/09-metadata-catalog-service.md`](spec/09-metadata-catalog-service.md)
- [`spec/10-transport-rpc.md`](spec/10-transport-rpc.md)
- [`spec/11-observability.md`](spec/11-observability.md)
- [`spec/12-security.md`](spec/12-security.md)

Each is currently a stub (purpose + responsibilities + open questions) to be
fleshed out with concrete design, data structures, and APIs as we build
that module.

## 9. Open Questions

- Exact query grammar (BNF) for the similarity-search syntax — belongs to
  `spec/02-query-processor.md`.
- Which ANN algorithm(s) are v1 (HNSW vs IVF-PQ vs both) — belongs to
  `spec/04-index-manager.md`.
- Consistency model exposed to clients per operation (linearizable reads by
  default? bounded staleness for search?) — belongs to
  `spec/07-replication-multiraft.md`.
- Shard key strategy for vectors specifically (hash of key vs.
  cluster-aware partitioning of the vector space itself, i.e. sharding by
  semantic locality) — belongs to `spec/06-sharding-partitioning.md`.
