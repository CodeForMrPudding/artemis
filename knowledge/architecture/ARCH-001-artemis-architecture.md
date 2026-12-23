---
id: ARCH-001
type: design
title: Artemis architecture
status: approved
owner: smari
created: 2026-12-16
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022, REQ-023, REQ-024, REQ-025, REQ-026, REQ-027, REQ-028]
  decisions: [ADR-001, ADR-002, ADR-003, ADR-004, ADR-005, ADR-006, ADR-007, ADR-008, ADR-009, ADR-010, ADR-011, ADR-012, ADR-013, ADR-014, ADR-015, ADR-016, ADR-017, ADR-018, ADR-019, ADR-020, ADR-021, ADR-022, ADR-023]
  designs: [DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-014]
  changes: [CR-002, CR-004, CR-006, CR-010]
  code: []
  tests: []
---

## Purpose

Artemis is one program that runs on every node and does every job: it serves clients, plans searches, stores shards and takes part in consensus. This document sets the modules, their boundaries, the paths a request takes and the rules all designs follow. It covers the v1 requirements, REQ-001 to REQ-022, and replaces `spec.md` sections 5 to 7 once approved.

Each module has its own design, DES-001 to DES-013, planned in CR-002.

## Design

### A node and its neighbours

```mermaid
flowchart TB
    C[Client] -- "gRPC, TLS (ADR-010)" --> API
    M[Monitoring] -- "HTTP, own port" --> OBS
    subgraph N1[Node]
        API["api: requests, limits, errors"] --> Q["query: parse, plan, route, merge"]
        API --> CL["cluster: shard map, placement, rebalancing"]
        API --> MD["metadata: cluster records"]
        Q --> CL
        CL --> MD
        CL --> R
        Q --> R
        MD --> R["replication: Raft groups, shard replicas"]
        R --> IX["index: graphs, exact scan"]
        IX --> MA["math: distances"]
        IX --> ST["storage: log, memtable, segments"]
        R --> ST
        OBS[observability]
    end
    R <-- "transport: gRPC, mutual TLS (ADR-011)" --> N2[Other nodes]
    Q <-- "transport" --> N2
```

The diagram shows the main paths only; the table below lists every allowed use. Every node runs the same program. Roles such as shard leader or cluster records voter move between nodes while they run.

### Modules

Each module is a Gradle project and a package `io.artemis.<module>` (STD-003). `storage` and `node` exist today.

| Module | Owns | May use | Design |
|---|---|---|---|
| `storage` | Data types, record codec, log, memtable, segments, manifest, block cache, compaction, snapshots | — | DES-005, DES-013 |
| `math` | Distance functions, exact top-k | — | DES-003 |
| `security` | Credential and permission rules, certificates, interfaces for looking up credentials | — | DES-012 |
| `observability` | Metrics, traces, log format, health and metrics endpoints | — | DES-011 |
| `transport` | Connections, deadlines and retries between nodes | `security` | DES-010 |
| `index` | The live graph, codes and filter lists of each shard, and search inside one shard; follows the records each shard applies (ADR-021, ADR-022) | `storage`, `math` | DES-004 |
| `replication` | Raft, leader leases, the replica of a shard, running searches and reads on it, snapshots and graph link batches between nodes | `storage`, `index`, `transport` | DES-007 |
| `metadata` | Cluster records, serving lease, forming a cluster, allowances, audit events | `replication`, `security`, `transport` | DES-009 |
| `cluster` | Shard map, split decisions, membership, placement, rebalancing, node removal | `metadata`, `replication`, `transport` | DES-006, DES-008 |
| `query` | Statement parser, plans, routing of key operations and searches, fan-out, merging | `cluster`, `replication`, `transport` | DES-002 |
| `api` | Client protocol, authentication, limits, error catalogue | `query`, `cluster`, `metadata`, `security` | DES-001 |
| `node` | Start-up, configuration, shutdown | all | DES-001 |

Every module may also use `observability`. A module uses only the modules in its row, so there are no cycles. Lower modules declare small interfaces for what they need from higher ones, and `node` connects them at start-up:

| Interface | Declared by | Implemented by |
|---|---|---|
| Credential and permission lookup | `security` | `metadata` |
| Is this caller a current member? | `transport` | `metadata` |
| Right to serve: lease and shard epoch | `replication` | `metadata` |
| Storage allowance of a shard | `replication` | `metadata` |
| Tell the index which records a shard applied | `storage` | `index` |
| Is this node ready, and why not? | `observability` | `node`, from `metadata` and `replication` |

Each group of settings belongs to one module, which reads it through a configuration record (STD-003 rule 7). `node` checks that no unknown setting exists under `artemis.` (REQ-014 AC7). It passes single values, such as the node id, to lower modules that need them.

| Settings under `artemis.` | Module |
|---|---|
| `storage` | `storage` |
| `client` | `api` |
| `cluster`, `rebalance` | `cluster` |
| `security`, `tls` | `security` |
| `audit` | `metadata` |
| `monitoring`, `observability` | `observability` |

### State and who owns it

| State | Where | Copies | Decision |
|---|---|---|---|
| Records of a shard | The shard's log, memtable and segments | Configured replicas, 3 by default | ADR-003, ADR-016 |
| Live graph, codes and filter lists of a shard | Memory, with a checkpoint file on each replica | Built by the leader; followers copy its link changes. Never in the shard's log | ADR-021, ADR-022 |
| Cluster records: members, collections, shard map, credentials, permissions, limits | Their own Raft group | Every member | ADR-007 |
| Audit events | Internal audit shard, with a local file on the way | As a shard | ADR-018 |
| Rate allowances | Memory of the cluster records' leader | One | ADR-019 |
| Daily request allowances | Cluster records | As those | ADR-019 |
| Storage allowances and use | Cluster records and the shard's own data | As those | ADR-019 |
| Node identity | A file in the data directory | None | DES-009 |
| Certificates and settings | Files the operator supplies | None | DES-012 |

The records, cluster records and audit events are protected areas (AGENTS.md), and so are all formats on disk and on the network.

### Request paths

**Put or delete.**

1. `api` checks, in the order UX-001 gives: the serving lease, the credential, the limits, the size and syntax, the collection and permission, and then the rest of the request.
2. `query` asks `cluster` which shard owns the key's hash (ADR-008) and sends the request to that shard's leader.
3. The leader checks its right to serve (ADR-005) and the storage allowance (ADR-019), then appends the write to the log and sends it to the followers.
4. After a majority holds it durably, the leader applies it and the client gets success (REQ-011 AC2).

**Key read.** The path is the same up to the leader. The leader reads under its read lease (ADR-023). When the lease has ended, it confirms that it still leads, waits until it has applied every committed entry, and reads (REQ-013 AC1).

**Search.**

1. `query` turns a statement or structured request into one plan (REQ-007 AC5).
2. A strong search goes to the leader of every shard in the collection, which answers under its lease (ADR-023). Shards led on this node are searched in the process; each other node gets one message for all its shards. A bounded search may go to any replica with a read index less than 1 s old (ADR-005).
3. Each shard walks its live graph on codes, scans its few rows not yet in the graph, and scores the best on full vectors (ADR-021, ADR-022). It returns its best k with scores.
4. A leader that has not answered within the hedge delay gets a copy of its part sent to a follower, which uses a read index (DES-002). The first answer counts.
5. `query` merges the lists by score, then key. A shard that fails is tried on another replica until the deadline. After that the search fails, or is marked partial if the request allows it (REQ-011 AC6, AC7).

**Administration.** A change becomes one conditional entry in the cluster records, with its audit event (ADR-007, ADR-018).

### Work that changes shards

| Work | Decided by | Carried out by |
|---|---|---|
| Split | `cluster`, on the node that leads the cluster records | An entry in the shard's log, then the shard map |
| Move or add a replica | `cluster`, same node | A learner copies a snapshot, then a joint membership change (ADR-006) |
| Removal of a dead node whose groups lost their majority, confirmed or not | The operator | A new epoch in the cluster records (ADR-007); the chosen replicas continue from it |

Each step is written to the cluster records before it starts, so a new leader continues it or undoes it. Running a step twice has the same result as once.

### Threads

Waiting work, such as requests and disk syncs, runs on virtual threads. Searches run on a fixed pool with one thread for each core. Graph building has the cores less two (ADR-022), and compaction a pool of its own, so background work cannot take every core from searches.

### Deployment

One node is one Java virtual machine on one machine, with one data directory that no other process uses (ADR-001). It listens on three ports. A one-node cluster in development mode without certificates opens no node port (REQ-018 AC5).

| Port | Setting (UX-002) | Who connects |
|---|---|---|
| Client | `artemis.client.address` | Applications and operators |
| Node | `artemis.cluster.address` | Other nodes only |
| Monitoring | `artemis.monitoring.port` | Monitoring tools and load balancers; it has no credential, so operators keep it off public networks |

Any node serves any client, so a load balancer may spread connections over all nodes that report ready.

### Later features

| Requirement | Builds on | What it may reopen |
|---|---|---|
| Encryption at rest (REQ-023) | File formats with versions (ADR-003), read block by block into a cache (ADR-020) | The block format, which then also holds what decryption needs (DES-005) |
| Multi-tenancy (REQ-024) | Permissions and allowances (ADR-007, ADR-019) | Sharing of threads between collections |
| Cross-region replication (REQ-025) | The shard's log as a stream of changes (ADR-016) | How long the log is kept |
| Custom metrics (REQ-026) | Exact search for metrics without an index (ADR-021) | The rule against runtime code loading (ADR-001) |
| Embedding provider (REQ-027) | A step in `api` before the put or search | Nothing known |
| Merging small shards (REQ-028) | Entries in the shards' logs, the epoch and the shard map (ADR-005) | The set of entries a shard's log may hold (DES-007), and how allowances are added up (ADR-019) |

## Constraints

- All decisions ADR-001 to ADR-023. Once smari approves them, ADR-021 replaces ADR-009 and ADR-022 replaces ADR-017.
- STD-003 for code.
- Every file and message format has a version number. A node refuses a version it does not know and names it.
- Rolling upgrades are out of scope (REQ-014), so all nodes run the same version.
- **Open to a database service (PRD-001 principle 6).** Every design review checks that the design keeps the four things of PRD-001's Later direction possible. A design that closes one off is a finding.

## Security

**Sensitive data:** vectors, metadata and payloads of clients; secrets; private keys. Disk files are not encrypted in v1 (REQ-023 is later), so the operator protects the data directory.

| Boundary | Check |
|---|---|
| Client to node | TLS 1.3, API key on every request, permission on the collection, size limits before parsing (ADR-010, ADR-013, REQ-017) |
| Node to node | Mutual TLS with the cluster authority; the certificate names the node, which must be a current member; the epoch on every shard message (ADR-005, ADR-011) |
| Monitoring to node | No credential, so only counts and shard ids (REQ-015 AC5) |
| Disk to process | Length, checksum and version checked before use (ADR-003, ADR-016) |
| Operator files to process | Every setting checked at start-up; secrets never logged (REQ-014 AC7, REQ-016 AC3) |

The receiving node checks credentials and permissions once. Other nodes trust its requests because they accept them only from current members (ADR-011).

A stolen node certificate therefore gives access to all data. The remedy is to remove that node and replace the cluster authority.

Every length read from the network or disk is compared with its limit before memory is allocated.

## Failure handling

| Failure | What happens | What the client sees |
|---|---|---|
| Node process or host stops | Its shards elect new leaders; after 30 s it is marked down and replicas are rebuilt | Retryable errors on affected shards for up to 10 s (REQ-011 AC4) |
| A node cannot confirm the cluster records | Its shard leaders hand over after its lease ends, and it reports not ready | `UNAVAILABLE` from that node; other nodes answer |
| A shard loses its majority | The shard stops; others continue | `UNAVAILABLE` naming the shard |
| Cluster records lose their majority | Nodes stop serving after 10 s; status and node removal still work | `UNAVAILABLE` |
| Damaged block or log | The replica stops counting for the majority and rebuilds from the shard's leader (ADR-016) | Nothing, or `UNAVAILABLE` with no healthy replica (REQ-009 AC8) |
| Disk full | The leader hands over to a replica with space. Puts stop before the disk is full, which keeps space to compact (DES-005) | `UNAVAILABLE` for puts when no replica that can lead has space, and for all writes when a majority is full |
| Node overloaded | New requests are refused at once | `OVERLOADED` (REQ-008 AC8) |
| A leader's lease ends or its clocks disagree | It answers with a read index until a majority renews the lease (ADR-023) | Nothing; the search takes one round trip longer |
| A leader answers slowly | `query` sends that part to a follower after the hedge delay (DES-002) | Nothing |
| A shard's graph is lost or damaged | It is rebuilt from the records; meanwhile searches go to other replicas (ADR-021) | Nothing, or `UNAVAILABLE` with no replica that has a graph |
| Memory for the index runs out | Full vectors fall back to the block cache; when even codes do not fit, puts stop as for a full disk (ADR-021) | Slower searches; then as for a full disk |
| Process error in one request | Only that request fails | `INTERNAL` with the request id |

Between nodes, every call has a deadline taken from the client's. A write that timed out between nodes is reported with `outcome_unknown`, and repeating it is safe (REQ-002 AC9).

## Performance

The budgets below divide REQ-021 AC2, a search p99 of 2 ms inside the receiving node, over the modules (all proposed). They hold on the reference cluster with each reference data set loaded, one search at a time.

| Part | Budget at p99 |
|---|---|
| `api`: receive, authenticate, answer | 0.2 ms |
| `query`: plan, send to the leaders, merge | 0.1 ms |
| Network to the other nodes' leaders and back | 0.4 ms |
| Shard search, slowest shard | 1.0 ms |
| Reserve, collector pauses included | 0.3 ms |

While data loads at half the rate of AC6, the shard search may take 3 ms, which keeps the whole within the 4 ms of AC7.

**On the cloud reference cluster** (REQ-021 AC8 to AC12, CR-006). Its nodes are virtual, so leaders use the read index by default, alongside the search (ADR-023, DES-007). A shard's part then costs the longer of its search and one round trip to a majority.

| Part | One zone (AC8), p99 | Three zones (AC10), p99 |
|---|---|---|
| `api` and `query` | 0.3 ms | 0.3 ms |
| Network to the other nodes' leaders and back | 0.4 ms | 2.0 ms |
| Shard search, or the read index if longer | 1.0 ms | 1.5 ms |
| Reserve | 0.3 ms | 0.2 ms |
| Whole | 2.0 ms | 4.0 ms |

All are proposed. Published tests put a round trip between AWS zones at about 0.5 to 1.6 ms, depending on the pair of zones; within a zone it is shorter than the search. The search message across zones gets 2.0 ms, since it carries the hits and their records (DES-010). The confirmation is a small heartbeat, 1.5 ms across zones. The node's confirmation of its cluster records (DES-009) takes two hops, to the records leader and from it to a majority: about 3 ms across zones (proposed). It starts with the request and runs beside the 3.5 ms of network and search, so it fits. These budgets assume one search at a time, as REQ-021 measures latency, so fewer than 2 rounds are in flight; TST-014 P-13 also measures searches at the concurrency of AC5. TST-014 measures them on the cloud reference cluster.

A put at the default sync policy has no latency requirement. Each shard leader takes at least 5,000 puts per second (REQ-021 AC3), and loading is compared per core with other systems (AC6). Loading is as fast as the leaders build graphs (ADR-022).

## Testing

| What | How |
|---|---|
| Each module's logic | Unit tests against its interface, without Micronaut |
| Consensus and membership changes | Deterministic simulation with seeded faults (ADR-006) |
| Crash recovery | Crash simulator: kill during a write, cut and damage files (CR-002) |
| The cluster as a whole | Several nodes in one test, with nodes stopped and network links cut |
| Performance | VectorDBBench with the reference data sets on the reference cluster, against the compared systems (REQ-021, TST-014) |
| Leases and clocks | Deterministic simulation with clocks that drift, stand still and jump (ADR-023) |

The test specifications planned in CR-002 cover each criterion by number.

## Open questions

- (smari) Confirm the division of the 2 ms search budget (proposed).
- (smari) Confirm the budgets of the cloud reference cluster (proposed), once TST-014 has measured them.
- (smari) A reference cluster of 3 nodes, each with 16 cores and 128 GiB, is needed to check REQ-021. Where will those tests run?
