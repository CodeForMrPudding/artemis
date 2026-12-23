---
id: TST-014
type: test-spec
title: The whole cluster — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022]
  designs: [ARCH-001]
  ux: [UX-001, UX-002]
  changes: [CR-002, CR-004, CR-006]
  tests: []
---

## Scope

Artemis as clients and operators see it: several nodes, each running on the Java virtual machine (ADR-001), reached only through the client port, the node port, the monitoring port and the files an operator supplies. It covers every flow of UX-001 and UX-002, faults across nodes checked by a history checker, and the targets of REQ-021 on the reference cluster (ARCH-001 Testing).

TST-001 to TST-013 test each module. This specification tests what only the whole cluster shows, and repeats the flows end to end. Values that a design or requirement marks (proposed) stay proposed here.

## Coverage

Each flow lists its criteria in UX-001 and UX-002; the use case of a flow covers them. The criteria below need faults, several flows, or measurement.

| Acceptance criterion | Cases |
|---|---|
| REQ-002 AC8 | I-1 |
| REQ-002 AC11 | UC-O4 |
| REQ-008 AC1 | UC-F2 to UC-F5, UC-F7 |
| REQ-009 AC1 | I-2 |
| REQ-009 AC2 | I-2, I-6, UC-O7 |
| REQ-009 AC6 | P-4 |
| REQ-009 AC7 | I-2, UC-O8 |
| REQ-009 AC8 | UC-O7 |
| REQ-010 AC1 | I-3 |
| REQ-010 AC2 | P-5 |
| REQ-010 AC3 | I-3, I-3a |
| REQ-010 AC5 | I-8 |
| REQ-010 AC6 | I-8 |
| REQ-011 AC2 | I-1 |
| REQ-011 AC3 | I-1 |
| REQ-011 AC4 | I-1 |
| REQ-011 AC5 | I-7 |
| REQ-011 AC6 | I-7 |
| REQ-011 AC7 | I-7 |
| REQ-012 AC5 | P-3 |
| REQ-012 AC11 | UC-O5, I-5 |
| REQ-012 AC12 | I-7 |
| REQ-013 AC1 | I-4, I-9 |
| REQ-013 AC2 | I-4 |
| REQ-013 AC3 | I-4 |
| REQ-013 AC4 | I-4 |
| REQ-015 AC2 | UC-O12 |
| REQ-015 AC3 | UC-O12 |
| REQ-015 AC5 | UC-O12, S-4 |
| REQ-015 AC6 | I-7 |
| REQ-016 AC8 | I-7 |
| REQ-018 AC1 | S-1 |
| REQ-018 AC2 | UC-O1 |
| REQ-018 AC6 | S-2 |
| REQ-019 AC5 | UC-O10 |
| REQ-021 AC1 | P-7 |
| REQ-021 AC2 | P-8 |
| REQ-021 AC3 | P-6 |
| REQ-021 AC4 | P-7 |
| REQ-021 AC5 | P-9 |
| REQ-021 AC6 | P-10 |
| REQ-021 AC7 | P-11 |
| REQ-021 AC8 | P-12 |
| REQ-021 AC9 | P-13 |
| REQ-021 AC10 | P-14 |
| REQ-021 AC11 | P-15 |
| REQ-021 AC12 | P-16 |
| REQ-009 AC10 | P-16 |

## Unit

Not applicable: this specification tests the whole cluster. The unit cases of each module are in TST-001 to TST-013.

## Functional

Not applicable as a separate level: each flow of UX-001 and UX-002 is a use case below, and it checks the criteria its flow lists. The criteria that need faults are in Integration.

## Integration

### The history checker

Faults are judged by recorded histories, not by what a test happens to read.

- **Record:** for each request, the client, operation, collection, key or query, the value written or the results read, the consistency level, the times of sending and of the answer, and the outcome with its code.
- **Clock:** all clients run on one test machine and use its steady clock, so the order of times is exact. Node clocks may be wrong on purpose; the checker never uses them.
- **Unknown outcomes:** a write that ends `TIMEOUT` with `outcome_unknown` may or may not have taken effect, at any time after it was sent. Every other failed write took no effect.
- **Order of writes:** a key's writes are ordered by the times their acknowledgements could have happened; overlapping writes may take either order.

The checker states these rules and reports every history that breaks one:

| Rule | A history breaks it when |
|---|---|
| H-1 Key reads | A key read returns a value older than one acknowledged before the read was sent, or a deleted record (REQ-013 AC1) |
| H-2 Strong search | A strong search misses an eligible record acknowledged before it was sent, or returns one deleted before it was sent (REQ-013 AC2) |
| H-3 Bounded search | A bounded search misses a record acknowledged at least 1 s before it was sent (REQ-013 AC3) |
| H-4 Consistency named | A response does not name the consistency it was served at (REQ-013 AC4) |
| H-5 Nothing lost | After the faults end and the cluster heals, a read of every key acknowledged in the run gives its last value, or one of the unknown outcomes after it. Under interval sync, a write may be missing only if every replica that held it lost power within one interval after confirming it |
| H-6 One leader | Two replicas of one shard accepted writes, or served strong reads, in overlapping times for one epoch; nodes record each acceptance with term and epoch for this rule |

Every fault schedule comes from a seed. A failure prints the seed and the schedule, and one command runs it again.

### Cases

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Five nodes, 3 replicas, clients writing and searching | Kill, and in another run stop gracefully, a node, a shard leader, and the leader of the records group, one at a time. Cut both followers of a shard off while a client writes to it. Damage a replica and let it rebuild while writes go on | H-1 to H-6 hold. Every shard accepts writes again within 10 s. With both followers cut off, no write is acknowledged. A rebuilding replica never counts towards a majority (TST-007 U-6e) |
| I-2 | Five nodes in virtual machines whose power can be cut | Kill processes and cut power of one, two and all nodes, under per-write and under interval sync at 10 ms | Per-write: H-5 holds. Interval: a kill loses nothing; a power cut loses at most the writes each cut node confirmed in its last interval, and a write stays acknowledged only if a majority still holds it, unless every holder lost it to the cut |
| I-3 | Three nodes | Load a collection past the split threshold while clients write, read and search | It splits, and its shards end on several nodes; H-1 to H-5 hold; no request fails, or waits over 1 s longer than its p99 before the split |
| I-3a | Three nodes | The same, with the shard leader killed during the split | H-1 to H-5 hold; writes resume within 10 s; the split completes or resumes |
| I-4 | Recorded histories under faults | From the seed: network cuts, one-way and partial partitions, leader changes, splits and moves, kills during a split and a move, one node's clock stepped by hours and drifting, and a process paused longer than its lease | H-1 to H-6 hold for every schedule |
| I-5 | Removed nodes | Decommission and remove nodes; bring them back with their old data, under recorded histories | They serve nothing once they reach a member and cannot rejoin until their data is cleared; H-1 to H-6 hold |
| I-6 | The crash simulator of TST-005 on every node of a test cluster | Every crash point of TST-005 C-1 to C-20 and TST-007 C-1 to C-13, and the checkpoint writes of TST-004 U-37 and TST-005 I-8, on one node at a time while the others run | After catch-up, every replica of each shard has the same digest of records and counts, and H-5 holds |
| I-7 | Loss of a majority | Stop two of three replicas of one shard; then a majority of the records group | Writes and key reads on that shard: `UNAVAILABLE` naming it, or `TIMEOUT` with `outcome_unknown` for a write under way. Searches fail naming the shard, or with `allow_partial` return `partial: true` and `missing_shards`. Without the records' majority, after 10 s every node refuses with `UNAVAILABLE`, readiness answers 503 `not serving: cluster records cannot be confirmed`, and `GetClusterStatus` and `RemoveNode` still work. Everything recovers once the nodes return |
| I-8 | Routing across nodes | Count the shards each key operation and search contacts, on a collection of several shards | A key operation contacts only the owning shard; a search contacts every shard of the collection and no other |
| I-9 | An old leader cut off | Isolate a shard leader from the other replicas while clients still reach it, and let a new leader be elected | The old leader refuses writes and strong reads once its lease ends; H-6 holds |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Encryption in transit | Capture traffic on the client port, the node port and between nodes; a TLS 1.2 client; a plaintext client with and without development mode | TLS 1.3 everywhere; TLS 1.2 refused; plaintext refused except in development mode |
| S-2 | Nodes that are not members | A node with a certificate of the authority but no membership; one of another authority; one whose certificate names another node id | The first may only ask to join; the others cannot connect |
| S-3 | Access across nodes | Each kind of caller against each operation, through each node | The same answers on every node |
| S-4 | Nothing secret anywhere | Marker strings made for the run in collection names, keys, vectors, metadata, payloads and secrets; then every log, metric, trace, audit event, error and file of a full run searched | No secret anywhere. Keys, vectors, metadata and payloads only in data files and in answers to authorised clients. Collection names only in answers and audit events, never in metrics or the monitoring port |

## Performance

Targets of REQ-021 and budgets of ARCH-001, on the reference cluster of REQ-021: 3 nodes, 3 replicas, 16 cores, 128 GiB and NVMe each. The reference data sets are VectorDBBench's Cohere sets of 1 million and 10 million vectors of 768 dimensions, and VectorDBBench runs the searches, as REQ-021 says. CR-004 retired P-1 and P-2.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | ~~Recall@10 at least 0.95 under cosine at the default effort; mean recall not lower at a higher effort~~ | Retired by CR-004. See P-7 | — |
| P-2 | ~~p95 within 20 ms at 100 searches per second, divided as ARCH-001 says~~ | Retired by CR-004. See P-8 | — |
| P-3 | p99 within 2 times its steady value during rebalancing | Add a node under the load of P-8 | Met (REQ-012 AC5) |
| P-4 | A node with 1 GiB of unflushed log per shard ready within 60 s | Restart after a kill | Met (REQ-009 AC6) |
| P-5 | At least 0.8 × N × one node's capacity ÷ replicas stored | Fill clusters of 3 and 5 equal nodes | Met (REQ-010 AC2) |
| P-6 | 5,000 puts per second on one shard leader | 30 minutes (proposed) at the default sync policy | Met (REQ-021 AC3) |
| P-7 | Recall@10 at least 0.95 under cosine at the default effort; mean recall not lower at a higher effort | Each reference data set, against exact search | Met (REQ-021 AC1, AC4) |
| P-8 | p99 within 2 ms inside the receiving node, divided as ARCH-001 says | Each reference data set fully loaded, no writes; VectorDBBench sends one strong search at a time, at least 10,000 (proposed) | Met (REQ-021 AC2); each part within its share, and pauses of the Z collector under 1 ms, from `-Xlog:gc` |
| P-9 | More searches per second per processor core than each compared system, at recall@10 of 0.95 or more | Each reference data set; for each system, the concurrency that gives it the most searches per second; 3 copies where the system can keep them | Met (REQ-021 AC5). The report names the leaderboard's date, each system's version and settings |
| P-10 | More vectors loaded per second per processor core than each compared system | Each reference data set, from empty until the system reports it ready to search; Artemis at its default sync policy; each other system acknowledging only after a sync to disk, by its documented setting or else its most durable one | Met (REQ-021 AC6). The report names each system's setting |
| P-11 | p99 within 4 ms and recall@10 of 0.95 or more while loading | The first 90% of each data set loaded; the rest written at half the whole cluster's rate of P-10, while VectorDBBench sends one strong search at a time. Recall against exact search over the records acknowledged before each search. Runs are repeated from a fresh load until together they hold at least 10,000 searches (proposed), and the p99 is taken over all of them | Met (REQ-021 AC7) |
| P-12 | p99 within 2 ms inside the receiving node, in one zone (REQ-021 AC8) | The cloud reference cluster in one zone, each reference data set fully loaded, `lease-reads` at `auto` | Met |
| P-13 | More searches and more vectors loaded per second per virtual processor than each compared system (AC9) | As P-9 and P-10, on the cloud reference cluster in one zone | Met |
| P-14 | p99 within 4 ms over three zones (AC10, proposed) | The cloud reference cluster with one machine in each of three zones | Met; the report gives the round trip between each pair of zones |
| P-15 | Loading on network disks at no less than half the rate of P-13 (AC11, proposed) | As P-13, with the provider's network disks | Met; the report names the disk type |
| P-16 | A zone lost (AC12), and a machine whose local disk comes back empty (REQ-009 AC10) | Load as P-14, then every machine of one zone stopped; separately one machine stopped and started | No acknowledged write lost; every shard serves again after failover; the empty machine rejoins and is copied again |

P-12 to P-16 run on AWS (CR-006). They need an account and a budget from smari, and run when TST-014 runs for v1. Until then, the cloud budgets of ARCH-001 stay proposed.

## Use cases

Each case runs its flow through the public ports of a cluster, with the steps, states and messages of its UX specification. Codes are those of the UX catalogues.

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-F1 | UX-001 F1 Create a collection | Create with valid and invalid names and dimensions, twice, with another dimension, and without cluster admin | Success and the collection on every node; `INVALID_COLLECTION_NAME`, `INVALID_DIMENSION`, `COLLECTION_EXISTS` with the existing one unchanged, `PERMISSION_DENIED` |
| UC-F2 | UX-001 F2 Put a record | Put with metadata and payload; each invalid input; past a storage quota; to a missing collection | Success after a majority holds it; `INVALID_KEY`, `DIMENSION_MISMATCH`, `NON_FINITE_COMPONENT`, `METADATA_TOO_LARGE`, `PAYLOAD_TOO_LARGE`; `STORAGE_QUOTA_EXCEEDED`; `COLLECTION_NOT_FOUND` |
| UC-F3 | UX-001 F3 Read by key | Read existing, missing and deleted keys through every node; a missing collection | The record with `strong`; not found, distinct from an error; `COLLECTION_NOT_FOUND` |
| UC-F4 | UX-001 F4 Delete a record | Delete existing and missing keys, twice | Success each time; a later read gives not found |
| UC-F5 | UX-001 F5 Search | Each metric, exact and approximate, each effort, strong and bounded, with vectors and payloads; an unknown metric; an all-zero query under cosine; k of 1, 1,000, 0 and 1,001 | Results ordered, with metric, mode and consistency named; `UNKNOWN_METRIC` listing the metrics; `ZERO_VECTOR`; `INVALID_TOP_K` |
| UC-F6 | UX-001 F6 Filtered search | One to five conditions; 64 and 65 conditions; unknown fields; values that differ in case | Only matching records; 65 conditions give `INVALID_ARGUMENT` for `filter`; an empty result for an unknown field |
| UC-F7 | UX-001 F7 Write and send a statement | Each statement kind, valid and with syntax errors; statements of exactly 1 MiB and one byte more | The same results as the structured requests; `SYNTAX_ERROR` with the offset; `STATEMENT_TOO_LARGE` |
| UC-F8 | UX-001 F8 Handle an error and retry | Cause each retryable error: `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, `OVERLOADED`, `UNAVAILABLE`, `TIMEOUT`; retry as the message says. Cause non-retryable ones, such as `REQUEST_TOO_LARGE` with a body over 16 MiB | Each retry succeeds once its cause is gone; `retry_after_ms` where UX-001 gives it; `retryable: false` on the others |
| UC-F9 | UX-001 F9 See what I can access | Callers with no, some and full access list and describe | Each sees exactly its collections and permissions; a collection without access answers `COLLECTION_NOT_FOUND` |
| UC-F10 | UX-001 F10 Drop a collection | Drop, then read, write and search it on every node; make one of the same name | `COLLECTION_NOT_FOUND` everywhere; the new one empty and without old permissions |
| UC-O0 | UX-002 O0 Bootstrap the first credential | Start without the setting; with a secret of 31 bytes; then with a valid one; revoke `initial-admin` before and after creating another cluster admin | `UNAUTHENTICATED` and "No first credential"; "Invalid secret" stops start-up; `initial-admin` works; `LAST_CLUSTER_ADMIN`, then the revocation succeeds |
| UC-O1 | UX-002 O1 Start a one-node cluster | With certificates; without a certificate outside development mode; in development mode | Ready and serving; "Certificate setting missing" naming the setting; "Plaintext enabled" in development mode |
| UC-O2 | UX-002 O2 Form a cluster | Start 3 nodes with each other's addresses, in every order, with failure domains | One cluster; status lists every member, the replicas spread over the domains, and `shards_sharing_domain` when domains are fewer than replicas |
| UC-O3 | UX-002 O3 Add a node | Add a node with one address under load; an imbalance that lasts under 5 minutes | It joins with no restarts; data within 10% of the mean within the time of REQ-012 AC1, at the throttled rate; no request fails because shards move; the short imbalance moves nothing |
| UC-O4 | UX-002 O4 Check cluster health | Status with a node down, shards under-replicated, and after deleting half the records of a collection | The member states and counts of O4; data sizes fall by 40% within 1 hour |
| UC-O5 | UX-002 O5 Decommission a node | Decommission with too few nodes; then with enough; follow progress; cancel; decommission again until done; repeat | `DECOMMISSION_WOULD_UNDER_REPLICATE`; `safe_to_remove: false` with `replicas_remaining` falling; cancel makes the node `up`; `safe_to_remove: true`, also on the repeat |
| UC-O6 | UX-002 O6 Ride out a node failure | Stop a node and wait; then stop one more where no node can take its replicas | Writes resume within 10 s; the node `down` after 30 s; new replicas started within 1 minute; `under_replicated_shards` back to 0; with no free node the shards stay under-replicated and "No re-replication target" is logged |
| UC-O7 | UX-002 O7 Restart after a crash | Kill a node with damaged files, read the damaged records, and restart it | Reads served from a healthy replica; "Damage found, repairing", recovery from replicas, "Node ready" |
| UC-O8 | UX-002 O8 Set durability | Run under per-write and interval | The policy named in "Node ready"; the loss bounds of I-2 |
| UC-O9 | UX-002 O9 Manage access | Create, list and revoke credentials; grant and revoke permissions; revoke the last cluster admin | The secret shown once; `CREDENTIAL_EXISTS`, `CREDENTIAL_NOT_FOUND`, `LAST_CLUSTER_ADMIN`; changes in force within 10 s |
| UC-O10 | UX-002 O10 Set limits | Rate limits, request quotas and storage quotas, read back; a quota across 00:00 UTC; a cluster admin past them | Enforced with `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED` and `STORAGE_QUOTA_EXCEEDED`; read back; the daily quota resets at 00:00 UTC; never against a cluster admin's administration |
| UC-O11 | UX-002 O11 Review the audit log | Read the events caused by the other use cases | Each event, in time order, with counts for combined ones |
| UC-O12 | UX-002 O12 Monitor and trace | Scrape metrics; follow a request by its id; probe the endpoints during I-7 | The metrics, log lines and trace of that request; no collection names on the port; readiness 503 while the records cannot be confirmed |
| UC-O13 | UX-002 O13 Rotate certificates | Replace certificates and the authority under load | No request fails; "Certificate reloaded"; connections renewed |
| UC-O14 | UX-002 O14 Remove a dead node | Remove an `up` node; a dead node that loses nothing; one that may, without and with `confirmation`; a repeat; without a majority of the records | `NODE_NOT_DOWN`; removed and its shards writable; `REMOVAL_WOULD_LOSE_DATA` with the shards and a `confirmation`, then removed with it; `NODE_NOT_FOUND`; the same without a majority, with a cluster admin or the recovery secret |
| UC-O15 | UX-002 O15 Recover a lost cluster admin | With a majority; then without one | `recovered-admin-{n}` created and audited; without a majority the node logs that recovery is waiting, the secret allows status and removal, and the credential appears once the records can change; the same secret never works twice |

## Test data and environments

- A test cluster of 3 to 5 nodes, in containers or virtual machines whose network, clocks, processes and power can be controlled.
- The history checker of Integration, with a client library that records every request on the test machine's steady clock.
- The reference cluster and the reference data sets of REQ-021 for the performance cases; where they run is an open question of ARCH-001.
- VectorDBBench and the compared systems at the versions the report names, installed on the same reference cluster.
- Test certificates and secrets made for each run; no real data.
