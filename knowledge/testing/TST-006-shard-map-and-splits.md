---
id: TST-006
type: test-spec
title: Shard map and splits — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-010, REQ-011, REQ-021]
  designs: [DES-006]
  ux: [UX-002]
  changes: [CR-002, CR-004]
  tests: []
---

## Scope

The shard map part of the `cluster` module of DES-006: hashing a key, the map on every node, routing, new and dropped collections, splits planned by the coordinator, and capacity. The shard map is a protected area (AGENTS.md).

The split inside a shard's log is in TST-007, and its files in TST-005.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC1 | U-5, F-3 |
| REQ-001 AC6 | U-6 |
| REQ-010 AC1 | U-7, F-1 |
| REQ-010 AC2 | F-2 |
| REQ-010 AC3 | U-7, U-8, F-1, P-3 |
| REQ-010 AC5 | U-3 |
| REQ-010 AC6 | U-3 |
| REQ-011 AC2 | U-5 to U-5d |
| REQ-021 AC3 | P-1 |
| REQ-021 AC6 | U-13 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ShardMap.hash` | Fixed vectors of key, secret and hash kept in the repository; keys of 1 and 1,024 bytes; the pool of 16 prepared objects under many virtual threads; an unknown collection id | The first 8 bytes of HMAC-SHA-256, read as unsigned little-endian; the same hash from every thread; `CollectionNotFound` |
| U-2 | `shardOf`, `shards` | Ranges that cover the whole hash space after splits; the last range; an unknown collection id | Each hash in exactly one shard; `CollectionNotFound` for the unknown id |
| U-3 | Routing | Count the shards each request contacts, across splits | A key operation contacts only the owning shard; a search contacts every shard of the collection and no other |
| U-4 | `awaitChange` | On a simulated clock: the copy behind; reads from the records leader; the leader unreachable; many waits for one shard and epoch; the collection dropped during a wait; the epoch changing exactly at the deadline | The first read at 50 ms, then every 100 ms; the waits share one read; returns once the epoch changes; `CollectionNotFound` for the drop; with the leader unreachable the wait goes on; `DeadlinePassed` at the deadline |
| U-4a | Leaders and replicas | The readiness table names the leader and states; a `NotLeader` answer names a newer leader | The map uses the table; the hint is kept until the next table |
| U-5 | A new collection, writes at once | Write at once after creation, through every node | Each write succeeds after a majority holds it, or is retried until the replicas are noted |
| U-5a | A new collection, crash before the note | A node crashes after creating its replica directory, before the records note it | The directory is created again, whole, and takes part only after the note |
| U-5b | A new collection, directory lost after the note | The replica's directory is missing after the note | Treated as damage (DES-007 step 1); the shard does not serve from that replica |
| U-5c | A new collection, disk lost before the note | A replica's disk is lost before the note, after a write was sent | No vote or confirmation of that replica counted before the note; no acknowledged write is lost (REQ-011 AC2) |
| U-5d | A new collection, a replica created late | One node creates its replica after the others noted theirs, while writes go on | Writes wait or succeed with a majority of noted replicas; none is acknowledged without one |
| U-6 | Dropping a collection | Requests under way during a drop; a new collection with the same name | Requests under way end with `NotServing`, then `COLLECTION_NOT_FOUND`; later ones get `COLLECTION_NOT_FOUND`; requests carry the collection id, so none reaches the new collection |
| U-7 | Splits | Live records of exactly 8 GiB and one byte more; exactly 10 million and one more; rows of the other half and deleted rows; 2 and 3 splits on one node; a shard without a majority of whole replicas, or with a `LOW` disk | A split only past the threshold, on live records; no split right after a split; the third split waits; none in the excluded cases |
| U-8 | Split steps | A crash of the coordinator and of the leader after each of the five steps | A new coordinator goes on from the step the records or the log show; the shard id never 0 and never used twice |
| U-8a | Repeated split steps | Each of the five steps repeated; a second `split` call on the leader; step 4 written twice; two coordinators at once, an old one still running | One new shard id; one `Split` in the log; both shards written to the records once |
| U-9 | No split point | One key holds most bytes; cluster time 1 ms before and exactly 1 day after the note | The plan is removed and logged; no new try before the day, one at the day |
| U-10 | Audit shards | An audit shard past the threshold | Split at a time; the upper half takes later events |
| U-11 | Rebuilding the map | A change of the copy with 100,000 shards; a change to one collection | The map equals one built from nothing; unchanged collections keep the same objects |
| U-11a | Routing during rebuilds | Routing and `awaitChange` threads while copies change 10,000 times | Every lookup sees a whole map of one version: no gap or overlap of ranges |
| U-12 | A split without a majority | The shard loses its majority during a split | The plan waits; status shows the shard unavailable; the split goes on once the majority is back |
| U-13 | A new collection's first shards | Create on clusters of 1, 3, 5 and 20 `up` nodes | 1, 3, 5 and 16 first shards with equal ranges of hashes, placed as DES-008 says, in one command |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-010 AC1, AC3 | Load a collection past the threshold on three nodes while clients write, read and search | It splits; no request fails or waits over 1 s longer; after rebalancing, its shards are on several nodes |
| F-2 | REQ-010 AC2 | Fill clusters of 1, 3 and 5 equal nodes, with at least 10 replicas on each node, until a disk is `LOW`; also with split halves waiting for rebalancing on the same nodes | Each stores at least 0.8 × N × one node's capacity ÷ replicas (REQ-010 AC2) |
| F-3 | REQ-001 AC1 | Create a collection and write to it at once from every node | Every node routes the write to its shard |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `cluster`, `replication` and `metadata` | The leader fails between steps 3 and 4 of a split | The new leader finds `Split` in its log and repeats step 4; writes to the moving half wait up to one election |
| I-2 | `cluster` and DES-008 plans | A split waits for a change of replicas, and the other way round | One plan for each shard at a time |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | The hash secret and names | Search logs, errors, events, metrics, `DescribeCollection` and a heap dump of a test run; collections made one after another | The secret never appears in output; in the heap dump only in the records, the shard map and the HMAC pool; each collection has its own 256 random bits; logs and metrics name shard ids, never collection names |
| S-2 | Keys chosen to land in one shard | Many keys from a client that does not know the secret; the same keys in two collections | Spread over the shards like random keys; placed independently in each collection |

## Performance

Budgets of DES-006 (proposed).

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Hash of a key 1 µs at p95; finding the shard among 10,000 shards 1 µs at p95 | Every put hashed twice | Within the budgets |
| P-2 | Rebuilding the map: 10 ms for 100,000 shards | A change of the copy | Within the budget |
| P-3 | A split's steps 3 and 4 in 500 ms at p99; the longest wait of a request 650 ms at p99 | Splits under load | Within the budgets, inside the 1 s of REQ-010 AC3 |

## Use cases

Not applicable: no operator starts a split, and routing is a step of the flows of UX-001. TST-014 tests those flows across a split.

## Test data and environments

- Fixed test vectors of key, secret and hash; random keys from seeds.
- Clusters of 1, 3 and 5 nodes in one test process, and the reference cluster for F-1 and F-2.
- Test secrets made for the run; no real data.
