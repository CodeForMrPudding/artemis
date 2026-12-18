---
id: TST-006
type: test-spec
title: Shard map and splits — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-001, REQ-010, REQ-011, REQ-021]
  designs: [DES-006]
  ux: [UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The shard map part of the `cluster` module of DES-006: hashing a key, the map on every node, routing, new and dropped collections, splits planned by the coordinator, and capacity. The shard map is a protected area (AGENTS.md).

The split inside a shard's log is in TST-007, and its files in TST-005.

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
| REQ-011 AC2 | U-5 |
| REQ-021 AC3 | P-1 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ShardMap.hash` | Fixed vectors of key, secret and hash kept in the repository; keys of 1 and 1,024 bytes; the pool of 16 prepared objects under many virtual threads | The first 8 bytes of HMAC-SHA-256, read as unsigned little-endian; the same hash from every thread |
| U-2 | `shardOf`, `shards` | Ranges that cover the whole hash space after splits; the last range; an unknown collection id | Each hash in exactly one shard; `CollectionNotFound` for the unknown id |
| U-3 | Routing | Count the shards each request contacts, across splits | A key operation contacts only the owning shard; a search contacts every shard of the collection and no other |
| U-4 | `awaitChange` | The copy behind; a read from the records leader after 50 ms and every 100 ms; many waits for one shard and epoch | Returns once the epoch changes; the waits share one read; `DeadlinePassed` at the deadline |
| U-5 | A new collection | Write at once after creation; a crash before the note; a node that creates its replica late; a disk lost before the note | The write succeeds or fails cleanly; a replica takes part only after the note (REQ-011 AC2) |
| U-6 | Dropping a collection | Requests under way during a drop; a new collection with the same name | Later requests get `COLLECTION_NOT_FOUND`; requests carry the collection id, so none reaches the new collection |
| U-7 | Splits | Live records past 8 GiB and past 10 million; rows of the other half and deleted rows; at most 2 splits per node; a shard without a majority of whole replicas, or with a `LOW` disk | A split exactly when the threshold passes on live records; no split right after a split; none in the excluded cases |
| U-8 | Split steps | A crash of the coordinator and of the leader after each of the five steps | A new coordinator goes on from the step the records or the log show; the shard id never 0 and never used twice |
| U-9 | No split point | One key holds most bytes | The plan is removed, logged, and the shard is not tried again for a day |
| U-10 | Audit shards | An audit shard past the threshold | Split at a time; the upper half takes later events |
| U-11 | Rebuilding the map | A change of the copy with 100,000 shards | The map equals one built from nothing |
| U-12 | A split without a majority | The shard loses its majority during a split | The plan waits; status shows the shard unavailable; the split goes on once the majority is back |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-010 AC1, AC3 | Load a collection past the threshold on three nodes while clients write, read and search | It splits; no request fails or waits over 1 s longer; after rebalancing, its shards are on several nodes |
| F-2 | REQ-010 AC2 | Fill clusters of 1, 3 and 5 equal nodes until a disk is `LOW` | Each stores at least 0.8 × N × one node's capacity ÷ replicas, as DES-006 computes it |
| F-3 | REQ-001 AC1 | Create a collection and write to it at once from every node | Every node routes the write to its shard |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `cluster`, `replication` and `metadata` | The leader fails between steps 3 and 4 of a split | The new leader finds `Split` in its log and repeats step 4; writes to the moving half wait up to one election |
| I-2 | `cluster` and DES-008 plans | A split waits for a change of replicas, and the other way round | One plan for each shard at a time |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | The hash secret | Search logs, errors, events and `DescribeCollection` of a test run | The secret never appears |
| S-2 | Keys chosen to land in one shard | Many keys from a client that does not know the secret | Spread over the shards like random keys |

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
