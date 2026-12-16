---
id: PRD-001
type: design
title: Artemis product concept
status: proposed
owner: smari
created: 2026-12-15
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022, REQ-023, REQ-024, REQ-025, REQ-026, REQ-027]
  ux: [UX-001, UX-002]
  changes: [CR-002]
---

## What Artemis is

Artemis is a distributed database that stores high-dimensional vectors by key and returns the stored vectors most similar to a query vector. It scales by adding nodes, survives node failures through replication, and rebalances itself. Its similarity search is built in this repository, with no embedded third-party vector-search engine (`spec.md` section 1). Whether the storage engine and the Raft implementation are also built here is open (spec/05, spec/07); building them here is proposed and decided at pre-development (ADR-002, ADR-006).

This document turns `spec.md` sections 1 to 4 into the product definition. Architecture (`spec.md` sections 5 to 9 and `spec/`) moves to ARCH-001 and the decisions and designs planned in CR-002.

## Users

| Role | Goal | Interface |
|---|---|---|
| Application developer | Store embeddings their application produces and find the nearest ones within the targets of REQ-021, optionally within a metadata subset | Query language and client API (UX-001) |
| Operator | Run a cluster: form it, grow and shrink it, keep it healthy and secure, find out what went wrong | Administration API, node configuration, metrics, logs and health endpoints (UX-002) |

## Data model

- **Collection:** a named group of records sharing a dimension, a default similarity metric and an index configuration, like a table (REQ-001).
- **Record:** a key, a vector, string metadata and optional payload bytes (REQ-002, REQ-022). The key addresses the record; the vector is what similarity search compares; metadata is what filters match.
- **Key:** 1 to 1024 raw bytes, ordered by unsigned byte comparison (`Key` in the storage module).
- **Vector:** float32 components, all finite, with the collection's dimension (`Vector`).

## Capabilities

| Capability | Requirements | Milestone |
|---|---|---|
| Collections | REQ-001 | v1 |
| Write, read and delete records by key | REQ-002, REQ-003, REQ-022 | v1 |
| Similarity search with selectable metrics and metadata filters | REQ-004, REQ-005, REQ-006, REQ-021 | v1 |
| Query language and client API | REQ-007, REQ-008 | v1 |
| Durability, replication, consistency | REQ-009, REQ-011, REQ-013 | v1 |
| Sharding and automatic rebalancing | REQ-010, REQ-012 | v1 |
| Administration and observability | REQ-014, REQ-015 | v1 |
| Security: authentication, authorization, encryption in transit, audit, limits | REQ-016, REQ-017, REQ-018, REQ-020, REQ-019 | v1 |
| Encryption at rest | REQ-023 | later |
| Multi-tenancy | REQ-024 | later |
| Cross-region replication | REQ-025 | later |
| Custom similarity metrics | REQ-026 | later |
| Embedding provider hook | REQ-027 | later |

`v1` holds the goals of `spec.md` section 2 and the module responsibilities of section 6. `later` holds the non-goals marked "initially", the "if/when" items, and custom metrics, which spec/03 puts later. PLAN-001 (planned in CR-002) orders the work inside v1.

## Principles

1. **Small, predictable query surface** rather than a general query language (`spec.md` section 2).
2. **Acknowledged means durable.** A write is acknowledged only once it will survive the failures REQ-009 and REQ-011 name.
3. **No silent wrong answers.** Damaged data, unavailable shards and approximate results are always reported as such (REQ-009 AC3, REQ-011 AC6, REQ-004 AC11).
4. **Built from the ground up (proposed beyond vector search).** Similarity search is written here (`spec.md` section 1); writing storage and consensus here too is proposed, so their behavior is known and testable end to end.

## Non-goals

- SQL compatibility and joins.
- Generating embeddings inside Artemis in v1; clients send vectors (REQ-027 is the later hook).
- Active-active writes across regions.

## What exists today

The storage module holds the data model and the storage interface: `Key`, `Vector`, `VectorRecord`, `CloseableIterator`, `StorageEngine` and `StorageConfiguration`, with unit tests. `RecordCodec` is a stub. The node module starts a Micronaut application and binds the storage configuration. Nothing persists data, serves a network request or runs consensus yet. Requirements trace this code in `links.code`.

## Open questions

- (smari) Build the storage engine and Raft here too (proposed), or embed an existing storage engine or adapt a Raft library, as spec/05 and spec/07 allow? Decided in ADR-002 and ADR-006.
- (smari) The `v1` and `later` split follows `spec.md` section 2. Should v1 be cut further into delivery milestones (for example single-node first, then cluster)? PLAN-001 will propose an order.
