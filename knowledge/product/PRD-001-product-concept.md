---
id: PRD-001
type: design
title: Artemis product concept
status: proposed
owner: smari
created: 2026-12-15
links:
  plans: [PLAN-001]
  designs: [ARCH-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022, REQ-023, REQ-024, REQ-025, REQ-026, REQ-027, REQ-028]
  ux: [UX-001, UX-002]
  changes: [CR-002, CR-004, CR-006]
---

## What Artemis is

Artemis is a distributed database that stores high-dimensional vectors by key and returns the stored vectors most similar to a query vector. It scales by adding nodes, survives node failures through replication, and rebalances itself. Its similarity search is built in this repository, with no embedded third-party vector-search engine (`spec.md` section 1). The storage engine and the Raft implementation are built here too (ADR-002, ADR-006).

This document turns `spec.md` sections 1 to 4 into the product definition. The architecture (`spec.md` sections 5 to 9 and `spec/`) is in ARCH-001, its decisions and the designs planned in CR-002.

## Users

| Role | Goal | Interface |
|---|---|---|
| Application developer | Store embeddings their application produces and find the nearest ones within the targets of REQ-021, optionally within a metadata subset | Query language and client API (UX-001) |
| Operator | Run a cluster on their own machines or a cloud provider's virtual machines: form it, grow and shrink it, keep it healthy and secure, find out what went wrong | Administration API, node configuration, metrics, logs and health endpoints (UX-002) |
| Service builder (later) | Offer Artemis to their own customers as a database service | Programs that call the administration API, and metrics for each customer (Later direction) |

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
| The targets of REQ-021 on cloud virtual machines | REQ-021 AC8 to AC12 | v1 |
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
| Merging small shards | REQ-028 | later |
| The engine of a database service | None yet (Later direction) | later |

`v1` holds the goals of `spec.md` section 2 and the module responsibilities of section 6. `later` holds the non-goals marked "initially", the "if/when" items, custom metrics, which spec/03 puts later, and merging shards, which smari moved out of v1 (CR-002). PLAN-001 (planned in CR-002) orders the work inside v1.

## Principles

1. **Small, predictable query surface** rather than a general query language (`spec.md` section 2).
2. **Acknowledged means durable.** A write is acknowledged only once it will survive the failures REQ-009 and REQ-011 name. On disks that lose their data with the machine, it survives through the replicas (REQ-009 AC10).
3. **No silent wrong answers.** Damaged data, unavailable shards and approximate results are always reported as such (REQ-009 AC3, REQ-011 AC6, REQ-004 AC11).
4. **Built from the ground up.** Similarity search (`spec.md` section 1), storage and consensus (ADR-002) are written here, so their behavior is known and testable end to end.
5. **The fastest vector database.** An LLM's search returns almost at once, and Artemis searches and loads data faster than the systems REQ-021 compares it with. When two designs differ in speed, the faster one wins. Speed gives way to principles 2 and 3: an acknowledged write stays durable, and no answer is silently wrong.
6. **Open to a database service.** Designs made now keep the database service of Later direction possible. They never trade principles 2, 3 or 5 for it.

## Later direction: a database service

smari asked on 2026-12-22 that Artemis can later be the engine of a database service, run by others for their own customers (CR-006). It has no requirement yet. Until it does, every design keeps four things possible:

- **Customers told apart.** Each customer's data could be named in every name, limit and metric.
- **Run by programs.** Everything an operator does could be done by a program, through the administration API (REQ-014).
- **Use measured.** What each customer uses could be counted, for billing (REQ-015, REQ-019).
- **Both ways of hosting.** A cluster for each customer, or one cluster shared by many (REQ-024), would both still be possible.

A review that finds a design closing one of these off raises it as a finding.

## Non-goals

- SQL compatibility and joins.
- Generating embeddings inside Artemis in v1; clients send vectors (REQ-027 is the later hook).
- Active-active writes across regions.

## What exists today

The storage module holds the data model and the storage interface: `Key`, `Vector`, `VectorRecord`, `CloseableIterator`, `StorageEngine` and `StorageConfiguration`, with unit tests. `RecordCodec` is a stub. The node module starts a Micronaut application and binds the storage configuration. Nothing persists data, serves a network request or runs consensus yet. Requirements trace this code in `links.code`.

## Open questions

- (smari) The `v1` and `later` split follows `spec.md` section 2. Should v1 be cut further into delivery milestones (for example single-node first, then cluster)? PLAN-001 will propose an order.
