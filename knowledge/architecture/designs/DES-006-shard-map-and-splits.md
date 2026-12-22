---
id: DES-006
type: design
title: Shard map and splits
status: proposed
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-001, REQ-010, REQ-011, REQ-012, REQ-015, REQ-021]
  decisions: [ADR-004, ADR-005, ADR-006, ADR-008, ADR-019, ADR-021]
  designs: [ARCH-001, DES-001, DES-002, DES-005, DES-007, DES-008, DES-009, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-006]
  changes: [CR-002, CR-004]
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
| Hash secret | 256 random bits from the JDK's `SecureRandom`, made by the node that builds the create command (ADR-008) |
| Shards | Sorted by the start of their range. Each has its id, range, epoch, replicas with member and role, the state of each replica, and the last known leader |

- A range is a pair of unsigned 64-bit numbers: from, included, to the next start, excluded. The last range runs to the largest number, included. The ranges of a collection cover all hashes and never overlap.
- Each node builds the map again only for the collections whose shards changed, and keeps the rest.
- The leader and the state of each replica come from the readiness table (DES-010), which `cluster` reads from `metadata`. `NotLeader` answers give a newer leader, which is kept until the next table.
- **Audit shards** cover ranges of time instead of hashes, in the same structure (DES-009).

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `ShardMap.hash` | Collection id, key | The 64-bit hash | `CollectionNotFound` |
| `ShardMap.shardOf` | Collection id, hash | Shard id, range, epoch, replicas with their state, last known leader | `CollectionNotFound` |
| `ShardMap.shards` | Collection id | All its shards, as above | `CollectionNotFound` |
| `ShardMap.awaitChange` | Collection id, shard, epoch, deadline | Returns once the node's copy names another epoch for that range. After 50 ms, and then every 100 ms (proposed), it reads the shard's record from the leader of the records group. All waits of one node for the same shard and epoch share one such read | `DeadlinePassed`, `CollectionNotFound` |

Collections are named by their id, which is never used again (DES-009). A request that was checked for one collection can therefore never reach another with the same name.

`query` uses these (ARCH-001). The errors are expected outcomes, so they are checked exceptions, as in DES-007.

### Hashing a key

The hash is the first 8 bytes of HMAC-SHA-256 over the key bytes, with the collection's secret, read as an unsigned little-endian number (ADR-004, ADR-008).

- Prepared HMAC objects are kept in a small pool for each collection, up to 16 (proposed), because preparing one costs more than hashing. Virtual threads borrow one and give it back.
- A hash took 210 ns for a key of 16 bytes and 648 ns for one of 1,024 bytes (measured once on a development machine with a Java virtual machine, 2026-12-17). Each put is hashed twice: for routing, and by the leader's node (DES-013). At 5,000 puts per second that is 0.2% to 0.7% of one core (REQ-021 AC3).

### Routing

| Request | Shards contacted |
|---|---|
| Put, delete, key read | The one whose range holds the key's hash (REQ-010 AC5) |
| Search | Every shard of the collection (REQ-010 AC6) |

**A map that differs.** The map changes only through the records. A replica whose epoch differs from the request's answers `StaleEpoch` with its own (DES-007). If the replica's is newer, `query` waits with `awaitChange` and sends the request again. If it is older, the replica is behind, and `query` tries another replica or waits as for `NotServing`. `awaitChange` asks the records leader after 50 ms and then every 100 ms. A write that meets a split therefore waits at most 650 ms at p99: the 500 ms of steps 3 and 4, and 150 ms more. That is inside REQ-010 AC3.

### A new collection

`CreateCollection` writes one command (DES-009): the collection with its secret, and its first shards, with their replicas placed as DES-008 says. There is one first shard for each `up` node, at most 16 (proposed). They divide the hashes into equal ranges, so writes reach every node's leaders from the start (REQ-021 AC6).

- Its replicas start whole, not `new`, with term 0, an empty log, and the set of replicas that the command names. Each node creates its replica when its copy shows it (DES-005 `createReplica`), and reports it. The replica takes part, votes or confirms nothing until the records have noted that report (DES-007 step 1). None can therefore have confirmed an entry before the note, and a directory that is missing after it means damage.
- A node that crashes before the note creates the directory again, still whole.
- The checking program of DES-007 does not cover this start; the simulator of ADR-006 does.
- The replicas then elect a leader as usual. A write that arrives before that gets `NoMajority` or `NotLeader`, and `query` repeats it until the deadline.

### Dropping a collection

`DropCollection` removes the collection, its shards, its plans and its permissions in one command (DES-009). Nodes delete the replicas as DES-009 says. A request that was under way gets `NotServing` from the replica, and then `CollectionNotFound` from the map when it tries again (REQ-001 AC6).

### Splits

The coordinator of DES-008 checks the size of every shard each minute (proposed), from the heartbeats.

**When:** a shard splits when its live records pass 8 GiB, or 10 million (REQ-010 AC3). Live means records that are visible: deleted rows and rows of the other half do not count, so a shard does not split again right after a split.

1. **Plan.** The coordinator writes a plan `split` to the records: the shard, the id of the new shard, and the two new epochs. The id comes from the records' counter of shard ids in the same command, so it is never 0 and never used twice (DES-009). It is therefore known before any replica creates it. At most 2 splits run at a time for each node (proposed).
2. **Point.** It asks the shard's leader for `splitPoint` (DES-005): the hash with half the bytes on each side. If there is none, because one key holds most bytes, the plan is removed. The shard's record notes the cluster time (DES-009), and the shard is not tried again for a day (proposed).
3. **Entry.** It calls `split` on the leader (DES-007) with the point, the new shard's id and the two epochs. The leader divides the storage allowance and appends `Split`, which holds all of them. The new shard keeps the replica numbers of the old one, and its next replica number.
4. **Records.** Once the entry is applied, the leader tells `cluster` at once, which writes both shards to the records. The repeat of DES-007 "The cluster records catch up with the log" covers a failure in between.
5. **Done.** The plan is removed. Both shards have the same replicas; rebalancing moves them later (DES-008).

Each step can be repeated. A new coordinator reads the plan and goes on from the step the records or the shard's log show.

**Rules:**

- A shard has one plan at a time (DES-008), so a split waits for a change of replicas and the other way round.
- Both halves start with the parent's graph, in which the other half's rows do not count. Each half's leader then rebuilds its graph in the background (DES-004).
- A shard does not split while a majority of its replicas is not whole, or while its leader's disk is `LOW`. Splitting would not free space; moves do.
- From step 3 on, writes to the moving half get `StaleEpoch` and are repeated after step 4 (DES-007). Steps 3 and 4 take under 1 s, so no request waits longer than REQ-010 AC3 allows.
- **Audit shards** split the same way, at the current time instead of a hash. The upper half takes the events that come later (DES-009).

### Capacity

REQ-010 AC2 asks for 0.8 times N times the data of one node, divided by the number of replicas. A one-node cluster on the same machine pays the same reserves and waste (DES-005), so only differences between nodes count:

| Cause | Share of one node's capacity, at most |
|---|---|
| Imbalance between nodes, which rebalancing keeps within 10% of the mean (DES-008) | 9% |
| A split shard waits for rebalancing with both halves on the same nodes | Within the 10% above, from 10 replicas per node |

The fullest node holds at most 1.1 times the mean. The cluster is therefore full when the mean reaches 1 ÷ 1.1 = 0.91 of one node's capacity. It then stores 0.91 times N times one node's capacity, divided by the replicas, which is more than the 0.8 of REQ-010 AC2. Below 10 replicas per node, REQ-012 AC1 does not apply, and nor does this figure.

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
| `splitPoint` finds no point, because one key holds most bytes | The plan is removed; the shard is tried again after a day and logged | Nothing |
| A split cannot finish because the shard has no majority | The plan waits | Status shows the shard unavailable |

## Performance

| What | Budget (all proposed) |
|---|---|
| Hash of a key | 1 µs at p95 |
| Finding the shard of a hash, 10,000 shards in a collection | 1 µs at p95 |
| Rebuilding the map after a change of the copy | 10 ms for 100,000 shards |
| A split, steps 3 and 4 | 500 ms at p99 |
| Longest wait of a request that meets a split | 650 ms at p99, inside the 1 s of REQ-010 AC3 |

## Testing

| What | Criteria | How |
|---|---|---|
| Hash | ADR-008 | Fixed vectors of key, secret and hash in the repository |
| Routing | REQ-010 AC5, AC6 | Count the shards each request contacts, across splits |
| Splits | REQ-010 AC1, AC3 | Load a collection past the threshold while clients write, read and search: no request fails or waits over 1 s longer; a crash of the coordinator and of the leader after each step |
| Capacity | REQ-010 AC2 | Fill clusters of 1, 3 and 5 equal nodes until a disk is `LOW`, and compare |
| New and dropped collections | REQ-001 AC1, AC6; REQ-011 AC2 | Write at once after creation; a crash before the note; a node that creates its replica late; a disk lost before the note; requests under way during a drop |
| Secret | ADR-008 | The hash secret never appears in logs, errors, events or `DescribeCollection` |
| Budgets | REQ-021 AC3 | Benchmarks of hashing and finding |

## Open questions

- (smari) Confirm the numbers (proposed): 16 prepared hash objects for each collection, a check of sizes each minute, 2 splits at a time for each node, a day before a shard without a point is tried again, 50 ms and then every 100 ms before asking the records leader, and the budgets.
- (smari) Confirm the first shards of a new collection: one for each `up` node, at most 16, with equal ranges of hashes (proposed).
