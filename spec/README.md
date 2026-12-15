# Module Specs

Detailed design docs for each module defined in [`../spec.md`](../spec.md#6-modules).
Each is currently a stub (purpose, responsibilities, dependencies, open
questions, TODO) to be fleshed out as we design and build that module.

| # | Module | File |
|---|---|---|
| 1 | Client API Gateway | [01-client-api-gateway.md](01-client-api-gateway.md) |
| 2 | Query Processor | [02-query-processor.md](02-query-processor.md) |
| 3 | Mathematical Engine | [03-mathematical-engine.md](03-mathematical-engine.md) |
| 4 | Index Manager | [04-index-manager.md](04-index-manager.md) |
| 5 | Storage Engine | [05-storage-engine.md](05-storage-engine.md) |
| 6 | Sharding & Partitioning Manager | [06-sharding-partitioning.md](06-sharding-partitioning.md) |
| 7 | Replication Layer (Multi-Raft) | [07-replication-multiraft.md](07-replication-multiraft.md) |
| 8 | Cluster Manager | [08-cluster-manager.md](08-cluster-manager.md) |
| 9 | Metadata & Catalog Service | [09-metadata-catalog-service.md](09-metadata-catalog-service.md) |
| 10 | Transport / RPC Layer | [10-transport-rpc.md](10-transport-rpc.md) |
| 11 | Observability | [11-observability.md](11-observability.md) |
| 12 | Security | [12-security.md](12-security.md) |

Cross-module interactions and the overall architecture diagram live in the
top-level [`spec.md`](../spec.md).
