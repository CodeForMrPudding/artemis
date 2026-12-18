---
id: DES-006
type: design
title: Shard map and splits
status: draft
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-001, REQ-010, REQ-012, REQ-015, REQ-021]
  decisions: [ADR-004, ADR-005, ADR-006, ADR-008, ADR-019]
  designs: [ARCH-001, DES-002, DES-005, DES-007, DES-008, DES-009, DES-010, DES-013]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

This part of the `cluster` module says which shard owns a key, keeps that answer on every node, and splits shards that grow too large. DES-008 places the replicas of the shards, and DES-007 carries out a split inside a shard.

| Criteria | Part of this design |
|---|---|
| REQ-010 AC1, AC2 | Splits, Capacity |
| REQ-010 AC3 | Splits |
| REQ-010 AC5, AC6 | Routing |
| REQ-001 AC1, AC6 | A new collection, Dropping a collection |
| REQ-021 AC3 | Hashing a key |

## Design

### The shard map

The cluster records hold the shards of every collection (DES-009). The shard map is a view of them that each node keeps in memory, built when its copy changes:

| For each collection | Content |
|---|---|
| Hash secret | 256 random bits, made when the collection is created (ADR-008) |
| Shards | Sorted by the start of their range. Each has its id, range, epoch, replicas with member and role, and the last known leader |

- A range is a pair of unsigned 64-bit numbers: from, included, to the next start, excluded. The ranges of a collection cover all hashes and never overlap.
- The last known leader comes from the readiness table (DES-010). `NotLeader` answers give a newer one, which is kept until the next table.
- **Audit shards** cover ranges of time instead of hashes, in the same structure (DES-009).

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `ShardMap.hash` | Collection, key | The 64-bit hash | — |
| `ShardMap.shardOf` | Collection, hash | Shard id, epoch, replicas, last known leader | `CollectionNotFound` |
| `ShardMap.shards` | Collection | All its shards | `CollectionNotFound` |
| `ShardMap.awaitNewer` | Collection, shard, epoch, deadline | Returns once the node's copy names a newer epoch for that range | `DeadlinePassed` |

`query` uses these (ARCH-001). The errors are expected outcomes, so they are checked exceptions, as in DES-007.

### Hashing a key

The hash is the first 8 bytes of HMAC-SHA-256 over the key bytes, with the collection's secret, read as an unsigned little-endian number (ADR-004, ADR-008).

- Each thread keeps one prepared HMAC object for each collection it used last, up to 64 (proposed). Preparing one costs more than hashing.
- A hash took 210 ns for a key of 16 bytes and 648 ns for one of 1,024 bytes (measured once on a development machine with a Java virtual machine, 2026-12-17). Each put is hashed twice: for routing, and by the leader's node (DES-013). At 5,000 puts per second that is 0.2% to 0.7% of one core (REQ-021 AC3).

### Routing

| Request | Shards contacted |
|---|---|
| Put, delete, key read | The one whose range holds the key's hash (REQ-010 AC5) |
| Search | Every shard of the collection (REQ-010 AC6) |

**A map that is behind.** The map changes only through the records. A request that meets a newer epoch gets `StaleEpoch` with that epoch (DES-007). `query` then waits with `awaitNewer` until its copy has it, and sends the request again. The node's copy is never more than the lease behind (DES-009), so this wait ends quickly.

### A new collection

`CreateCollection` writes one command (DES-009): the collection with its secret, and one shard that covers all hashes, with its replicas placed as DES-008 says.

- Its replicas start whole, not `new`. None has confirmed an entry yet, so none can have lost one. Each node creates its replica when its copy shows it (DES-005 `createReplica`), and the records note it as DES-007 step 1 says. A directory that is missing later therefore still means damage.
- The checking program of DES-007 does not cover this start; the simulator of ADR-006 does.
- The replicas then elect a leader as usual. A write that arrives before that gets `NoMajority` or `NotLeader`, and `query` repeats it until the deadline.

### Dropping a collection

`DropCollection` removes the collection, its shards and its permissions in one command (DES-009). Nodes delete the replicas as DES-009 says. A request that was under way gets `NotServing` from the replica, and then `CollectionNotFound` from the map (REQ-001 AC6).

### Splits

The coordinator of DES-008 checks the size of every shard each minute (proposed), from the heartbeats.

**When:** a shard splits when its live records pass 8 GiB, or 10 million (REQ-010 AC3). Live means records that are visible: deleted rows and rows of the other half do not count, so a shard does not split again right after a split.

1. **Plan.** The coordinator writes a plan `split` to the records: the shard, the id of the new shard, and the two new epochs. The id is therefore known before any replica creates it (DES-009).
2. **Point.** It asks the shard's leader for `splitPoint` (DES-005): the hash with half the bytes on each side.
3. **Entry.** It calls `split` on the leader (DES-007) with the point and the plan. The leader divides the storage allowance and appends `Split`.
4. **Records.** Once the entry is applied, the leader tells `cluster` at once, which writes both shards to the records. The repeat of DES-007 "The cluster records catch up with the log" covers a failure in between.
5. **Done.** The plan is removed. Both shards have the same replicas; rebalancing moves them later (DES-008).

Each step can be repeated. A new coordinator reads the plan and goes on from the step the records or the shard's log show.

**Rules:**

- A shard has one plan at a time (DES-008), so a split waits for a change of replicas and the other way round.
- A shard does not split while a majority of its replicas is not whole, or while its leader's disk is `LOW`. Splitting would not free space; moves do.
- From step 3 on, writes to the moving half get `StaleEpoch` and are repeated after step 4 (DES-007). Steps 3 and 4 take under 1 s, so no request waits longer than REQ-010 AC3 allows.
- **Audit shards** split the same way, at the current time instead of a hash. The upper half takes the events that come later (DES-009).

### Capacity

REQ-010 AC2 asks for 0.8 times N times the data of one node, divided by the number of replicas. A one-node cluster on the same machine pays the same reserves and waste (DES-005), so only differences between nodes count:

| Cause | Share of one node's capacity, at most |
|---|---|
| Imbalance between nodes, which rebalancing keeps within 10% of the mean (DES-008) | 9% |
| A split shard waits for rebalancing with both halves on the same nodes | Within the 10% above, from 10 replicas per node |

So the cluster stores at least 0.9 times what REQ-010 AC2 names before 0.8. Below 10 replicas per node, REQ-012 AC1 does not apply, and nor does this figure.

## Constraints

- ADR-005, ADR-008 and ADR-019 decide the structure.
- DES-007 for the split inside a shard, DES-005 for `splitPoint` and the shared files, DES-008 for the coordinator and placement, DES-009 for the records.
- STD-003 for code.

## Security

- **The hash secret** keeps clients from choosing keys that all land in one shard (ADR-008). It is stored in the records and never sent to clients, logged, or put in an event.
- **Shard ids** appear in metrics and logs, never collection names (REQ-015 AC5).
- Access checks happen in `api` before routing.

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| The map is behind | `StaleEpoch`, wait for the copy, send again | A short delay |
| The coordinator fails during a split | The next one reads the plan and goes on | Nothing |
| The leader fails between steps 3 and 4 | The new leader finds `Split` in its log and repeats step 4 (DES-007) | Writes to the moving half wait up to one election |
| `splitPoint` finds no point, because one key holds most bytes | No split; the shard is logged once a day (proposed) | Nothing |
| A split cannot finish because the shard has no majority | The plan waits | Status shows the shard unavailable |

## Performance

| What | Budget (all proposed) |
|---|---|
| Hash of a key | 1 µs at p95 |
| Finding the shard of a hash, 10,000 shards in a collection | 1 µs at p95 |
| Rebuilding the map after a change of the copy | 10 ms for 100,000 shards |
| A split, steps 3 and 4 | 500 ms at p99, inside the 1 s of REQ-010 AC3 |

## Testing

| What | Criteria | How |
|---|---|---|
| Hash | ADR-008 | Fixed vectors of key, secret and hash in the repository |
| Routing | REQ-010 AC5, AC6 | Count the shards each request contacts, across splits |
| Splits | REQ-010 AC1, AC3 | Load a collection past the threshold while clients write, read and search: no request fails or waits over 1 s longer; a crash of the coordinator and of the leader after each step |
| Capacity | REQ-010 AC2 | Fill clusters of 1, 3 and 5 equal nodes until a disk is `LOW`, and compare |
| New and dropped collections | REQ-001 AC1, AC6 | Write at once after creation; requests under way during a drop |
| Budgets | REQ-021 AC3 | Benchmarks of hashing and finding |

## Open questions

- (smari) Confirm the numbers (proposed): 64 prepared hash objects for each thread, a check of sizes each minute, a log line each day for a shard that cannot split, and the budgets.
