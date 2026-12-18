---
id: TST-014
type: test-spec
title: The whole cluster — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022]
  designs: [ARCH-001]
  ux: [UX-001, UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

Artemis as clients and operators see it: several nodes, each running the native image, reached only through the client port, the node port, the monitoring port and the files an operator supplies. It covers every flow of UX-001 and UX-002, faults across nodes, and the targets of REQ-021 on the reference cluster (ARCH-001 Testing).

The specifications TST-001 to TST-013 test each module. This one tests what only the whole cluster shows, and repeats the flows end to end.

## Coverage

Each flow lists its criteria in UX-001 and UX-002; the use case of a flow covers them. The criteria below need more than one flow, or a fault, to show.

| Acceptance criterion | Cases |
|---|---|
| REQ-002 AC8 | I-1 |
| REQ-008 AC1 | UC-F2 to UC-F5, UC-F7 |
| REQ-009 AC1 | I-2 |
| REQ-009 AC2 | I-2, UC-O7 |
| REQ-009 AC6 | P-4 |
| REQ-009 AC7 | I-2, UC-O8 |
| REQ-010 AC1 | UC-O3 |
| REQ-010 AC2 | P-5 |
| REQ-010 AC3 | I-3 |
| REQ-011 AC3 | I-1 |
| REQ-011 AC4 | I-1 |
| REQ-012 AC5 | P-3 |
| REQ-012 AC11 | UC-O5, I-5 |
| REQ-013 AC1 | I-4 |
| REQ-013 AC2 | I-4 |
| REQ-013 AC3 | I-4 |
| REQ-015 AC2 | UC-O12 |
| REQ-015 AC3 | UC-O12 |
| REQ-018 AC1 | S-1 |
| REQ-018 AC2 | UC-O1 |
| REQ-019 AC5 | UC-O10 |
| REQ-021 AC1 | P-1 |
| REQ-021 AC2 | P-2 |
| REQ-021 AC3 | P-6 |
| REQ-021 AC4 | P-1 |

## Unit

Not applicable: this specification tests the whole cluster. The unit cases of each module are in TST-001 to TST-013.

## Functional

Not applicable as a separate level: each flow of UX-001 and UX-002 is a use case below, and it checks the criteria its flow lists. The criteria that need faults are in Integration.

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Five nodes, 3 replicas, clients writing and searching | Stop a node, a shard leader, and the leader of the records group, one at a time | No acknowledged write lost; every shard accepts writes again within 10 s; a write is acknowledged only once a majority holds it |
| I-2 | Five nodes in virtual machines whose power can be cut | Kill processes and cut power of one, two and all nodes, under per-write and interval sync | Per-write: every acknowledged write survives. Interval: a power cut of one node loses at most its last interval; a kill loses nothing |
| I-3 | Three nodes | Load a collection past the split threshold while clients write, read and search | It splits; no request fails or waits over 1 s longer |
| I-4 | Recorded histories | Clients write, read and search under network cuts, leader changes, splits and moves; the histories checked afterwards | No key read misses a write acknowledged before it began; no strong search misses one; bounded searches miss at most the last second; every response names its consistency |
| I-5 | Removed nodes | Decommission and remove nodes; bring them back with their old data | They serve nothing once they reach a member, and cannot rejoin until their data is cleared |
| I-6 | The crash simulator of TST-005 on every node of a test cluster | Every crash point of TST-005 C-1 to C-20 and TST-007 C-1 to C-8 on one node at a time, while the others run | The cluster ends with every acknowledged write and the same state on every replica |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Encryption in transit | Capture traffic on the client port, the node port and between nodes | TLS 1.3 everywhere, except plaintext clients in development mode |
| S-2 | A node that is not a member | Start a node with a certificate of the authority but no membership; one of another authority | The first may only ask to join; the second cannot connect |
| S-3 | Access across nodes | Each kind of caller against each operation, through each node | The same answers on every node |
| S-4 | Nothing secret anywhere | Every log, metric, trace, audit event, error and file of a full run of this specification | No secret; no key, vector, metadata or payload outside the data files and the answers to authorised clients |

## Performance

Targets of REQ-021 and budgets of ARCH-001 (proposed), on the reference cluster of REQ-021: 3 nodes, 3 replicas, 16 cores, 64 GiB and NVMe each.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Recall@10 at least 0.95 under cosine at the default effort; mean recall not lower at a higher effort | The reference data set of 1 million vectors of 768 dimensions, against exact search | Met (REQ-021 AC1, AC4) |
| P-2 | p95 within 20 ms at 100 searches per second, divided as ARCH-001 says | The same data set | Met (REQ-021 AC2); each part within its share |
| P-3 | p99 within 2 times its steady value during rebalancing | Add a node under the load of P-2 | Met (REQ-012 AC5) |
| P-4 | A node with 1 GiB of unflushed log per shard ready within 60 s | Restart after a kill | Met (REQ-009 AC6) |
| P-5 | At least 0.8 × N × one node's capacity ÷ replicas stored | Fill clusters of 3 and 5 equal nodes | Met (REQ-010 AC2) |
| P-6 | 5,000 puts per second on one shard leader | 30 minutes at the default sync policy | Met (REQ-021 AC3) |

## Use cases

Each case runs its flow through the public ports of a cluster of the native image, with the steps, states and messages of its UX specification.

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-F1 | UX-001 F1 Create a collection | Create with each valid and invalid name and dimension, twice, and without cluster admin | The states and codes of F1 |
| UC-F2 | UX-001 F2 Put a record | Put with metadata and payload; each invalid input; past a storage quota | The states and codes of F2 |
| UC-F3 | UX-001 F3 Read by key | Read existing, missing and deleted keys, through every node | The states and codes of F3 |
| UC-F4 | UX-001 F4 Delete a record | Delete existing and missing keys, twice | The states and codes of F4 |
| UC-F5 | UX-001 F5 Search | Each metric, exact and approximate, each effort, strong and bounded, with vectors and payloads | The states and codes of F5 |
| UC-F6 | UX-001 F6 Filtered search | One to five conditions, unknown fields, case | The states and codes of F6 |
| UC-F7 | UX-001 F7 Write and send a statement | Each statement kind, valid and with syntax errors | The states and codes of F7 |
| UC-F8 | UX-001 F8 Handle an error and retry | Cause each error of the catalogue and retry as the message says | Each retryable error succeeds on retry once its cause is gone |
| UC-F9 | UX-001 F9 See what I can access | Callers with no, some and full access | Each sees exactly its collections and permissions |
| UC-F10 | UX-001 F10 Drop a collection | Drop, then read, write and search it on every node; make one of the same name | `COLLECTION_NOT_FOUND` everywhere; the new one empty and without old permissions |
| UC-O0 | UX-002 O0 Bootstrap the first credential | Start a new cluster with and without the setting | Refused until the first credential exists; then it works |
| UC-O1 | UX-002 O1 Start a one-node cluster | With certificates and in development mode | Ready and serving; the development warning logged |
| UC-O2 | UX-002 O2 Form a cluster | Start 3 nodes with each other's addresses, in every order | One cluster; status lists every member and the replicas |
| UC-O3 | UX-002 O3 Add a node | Add a node with one address under load | It joins; data moves to it within the time of REQ-012 AC1 |
| UC-O4 | UX-002 O4 Check cluster health | Status with a node down and shards under-replicated | The numbers and names of O4 |
| UC-O5 | UX-002 O5 Decommission a node | Decommission, follow progress, cancel, decommission again; too few nodes | The states and codes of O5 |
| UC-O6 | UX-002 O6 Ride out a node failure | Stop a node and wait | Writes resume within 10 s; replicas rebuilt |
| UC-O7 | UX-002 O7 Restart after a crash | Kill a node with damaged files and restart it | "Damage found, repairing", recovery from replicas, "Node ready" |
| UC-O8 | UX-002 O8 Set durability | Run under per-write and interval | The policy named in "Node ready"; the loss bound of I-2 |
| UC-O9 | UX-002 O9 Manage access | Create, list and revoke credentials; grant and revoke permissions; the last cluster admin | The states and codes of O9; changes in force within 10 s |
| UC-O10 | UX-002 O10 Set limits | Rate limits, request quotas and storage quotas, read back; a cluster admin past them | Enforced and read back; never against a cluster admin's administration |
| UC-O11 | UX-002 O11 Review the audit log | Read the events caused by the other use cases | Each event, in time order, with counts for combined ones |
| UC-O12 | UX-002 O12 Monitor and trace | Scrape metrics and follow a request by its id | The metrics, log lines and trace of that request |
| UC-O13 | UX-002 O13 Rotate certificates | Replace certificates and the authority under load | No request fails; then all connections renewed |
| UC-O14 | UX-002 O14 Remove a dead node | Remove a dead node that loses nothing, then one that may, with and without confirmation, also without a majority of the records | The states and codes of O14 |
| UC-O15 | UX-002 O15 Recover a lost cluster admin | With and without a majority | The states and codes of O15 |

## Test data and environments

- A test cluster of 3 to 5 nodes of the native image, in containers or virtual machines whose network and power can be cut.
- The reference cluster and the reference data set of REQ-021 for the performance cases; where they run is an open question of ARCH-001.
- A history checker for I-4, which records every request and answer with real times.
- Test certificates and secrets made for each run; no real data.
