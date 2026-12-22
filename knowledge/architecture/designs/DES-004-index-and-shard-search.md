---
id: DES-004
type: design
title: Index and search inside a shard
status: draft
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-008, REQ-009, REQ-011, REQ-012, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-009, ADR-011, ADR-014, ADR-017, ADR-021, ADR-022, ADR-023]
  designs: [ARCH-001, DES-002, DES-003, DES-005, DES-007, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-004]
  changes: [CR-002, CR-004]
  code: [tools/index-trial/IndexTrial.java]
  tests: []
---
## Purpose

The `index` module finds the best k records of one shard for a query. It keeps each shard's live graph in memory, inserts new records into it, and copies the leader's graph on followers (ADR-021, ADR-022). It knows no other shard.

| Criteria | Part of this design |
|---|---|
| REQ-004 AC1, AC2, AC6, AC7, AC9, AC10, AC11 | Searching a shard, `read` |
| REQ-005 AC4, AC6 | Which rows count, Exact search |
| REQ-006 AC1 to AC6 | Filters |
| REQ-013 AC2 | Which rows count: positions of each row |
| REQ-021 AC1, AC2, AC4, AC5 | Effort, Performance |
| REQ-021 AC3, AC6, AC7; REQ-015 AC1 | Inserting, Following the leader, Performance |
| REQ-011 AC9; REQ-012 AC5 | Starting a replica: a copied graph is checked, not built again |

**Words used here:**

| Word | Meaning |
|---|---|
| Distance | A number that is smaller for more similar vectors, for every metric |
| Code | A copy of a vector with one byte for each component |
| Graph | An HNSW graph: each row has links to near rows, on one or more levels |
| Walk | A search that starts at one row of a graph and follows links to closer ones |
| `ef` | The number of best candidates a walk keeps. More candidates find more true neighbours and cost more time |
| Row | One record version in a shard's index, numbered by this replica in the order it applied them |
| Tail | Rows that count but are not yet in the graph (ADR-022) |

## Design

### Parts

```mermaid
flowchart LR
    ST[storage] -- applied records --> SI[ShardIndex]
    SI --> IN[Inserter, leader only]
    IN --> G[Live graph]
    IN -- link batches --> R[replication]
    R -- link batches --> FO[Follower, other node]
    Q[replication: search] --> S[ShardSearcher]
    S --> G
    S --> T[Tail scan]
    S --> F[Filter lists]
    G --> M[math]
    T --> M
```

| Part | Job |
|---|---|
| `ShardIndex` | One for each shard replica. Holds the rows, codes, full vectors, links, filter lists and the row entries in off-heap memory |
| `Inserter` | On the leader: inserts rows into the graph, in the order of apply, and makes link batches |
| `LinkFollower` | On a follower: checks link batches and applies them |
| `ShardSearcher` | Splits a search into tasks, walks the graph, scans the tail, and merges |
| `Rebuilder` | Builds a new graph from the live rows when too many are gone, or after a split |
| `Checkpointer` | Writes and reads each replica's checkpoint file |

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `ShardIndex.applied` | Records that the shard applied at one position, in order | Rows added, older versions marked gone | — |
| `ShardSearcher.search` | View, metric, query vector, k, filter, exact or effort, deadline | Up to k hits in order, each with score and key, and the mode | `Damaged`, `Overloaded`, `DeadlinePassed`, `IOException` |
| `ShardSearcher.read` | View, hit | The record of the hit, checked (DES-013) | `Damaged`, `IOException` |
| `LinkFollower.apply` | A link batch from the leader | Nothing; the links are in the graph | `CorruptRecordException`, `NotReady` |
| `ShardIndex.rowNames` | From row, count | For each row of the leader, its key | `NotLeader` |
| `ShardIndex.open` | Shard, view, checkpoint file | The index, ready for searches | `IOException` |
| `ShardIndex.status` | Shard | Rows, tail, gone share, memory used, whether full vectors are in memory | — |

The errors are expected outcomes, so they are checked exceptions, as in DES-007. `storage` calls `applied` through the interface it declares (DES-005), on the thread that applies the shard's entries.

`query` has checked the request before: dimension, finite components, k, and a query that is not all zeros under cosine (DES-002).

### Rows in memory

All memory is off-heap and little-endian (ADR-004). For each row of 768 dimensions:

| Part | Content | Bytes |
|---|---|---|
| Full vector | float32 components | 3,072 |
| Code | Scale and magnitude as float32, then one signed byte for each component | 776 |
| Links | Level 0: a count and up to 2 × `m` row numbers; higher levels in a separate area for the one row in `m` that has them | 132 with `m` = 16 |
| Row entry | Where the key starts in the key area, the position that added the row, the position that made it gone | 24 |
| Key | In the key area, with its length | The key's length + 2 |

That is about 4 KiB for each row. The parts grow in pieces of 64 MiB (proposed), so a row never moves once written.

**Codes.** Each component is divided by the scale and rounded to −127 to 127, as before.

- For cosine, dot and l2, the scale is the largest absolute component of that vector, divided by 127. The dot product of two codes, times both scales, is close to the dot product of the vectors. The distances follow from it and from the two magnitudes.
- Manhattan needs the same scale for all rows of a graph. It is the value that 99.9% of the absolute components of the first 10,000 rows stay below (proposed); larger components are cut off. A rebuild computes it again.
- A vector of zeros has scale 0 and codes of 0. A magnitude is computed in float64; one too large for float32 is stored as the largest float32, and final scores use the exact one (DES-013).

Every replica computes the code of a row when it applies the put (ADR-022). Java's float arithmetic gives the same bits on every node, so codes are equal everywhere.

A code only finds candidates. **Every score that leaves this module comes from the full vectors,** so scores and their order are exact for the records that were found (REQ-005 AC5).

**Graph.** Level 0 holds all rows, with up to 2 × `m` links each. Each higher level holds about one in `m` rows of the level below, with up to `m` links. The entry row and the top level are one field, published with release ordering.

**Dot product.** A graph needs a distance between stored rows, and the negative dot product is not one. The graph therefore uses vectors with one added component, `√(L² − magnitude²)`, where L is the largest magnitude in the graph, and the query gets 0 there. L is fixed when a graph starts; a row with a larger magnitude makes the rebuilder start a new graph.

### Which rows count

A row counts for a view at position P when the position that added it is at most P, and the position that made it gone is after P. This holds whatever happened since: a key replaced after P still shows its old row, and never both versions or neither.

- A put adds a row and marks the key's previous row gone at its own position. A delete only marks the previous row gone.
- A row also needs its key inside the shard's range (DES-005), and under cosine a magnitude above 0 (REQ-005 AC4). Rows with magnitude 0 are not in a cosine graph.
- A walk follows links through rows that do not count, but never returns them.

Each record visible in the view has exactly one row that counts, so none is missed and none appears twice (REQ-013 AC2).

### Searching a shard

1. The searcher takes the view's position P, the graph's entry row, and the number of rows in the graph.
2. With a filter, it finds the matching rows first (see Filters).
3. It walks the graph on codes with `ef` candidates. Separately it scans the codes of the tail: the rows after those in the graph, up to the last row added at or before P.
4. It scores the best `ef` of both on full vectors. It keeps every record whose score equals that of its last one, so no tie is cut off.
5. It returns the best k. Equal scores are ordered by key (REQ-004 AC6). A tie of more than 10,000 records (proposed) is cut by row number first, before keys are compared.

A shard of more than 2 million rows (proposed) may split its walk into tasks over parts of the graph's top level, on several search threads. A tail of more than 1,024 rows is scanned in tasks of 1,024.

**Exact search** is used when the request asks for it, and when the metric is not the collection's default (REQ-005 AC6). It compares the full vector of every row that counts, in tasks of about 10,000 rows (proposed), and uses no codes. The result states `exact`; every other search states `approximate`, also when all its rows were scanned.

**Full vectors outside memory.** When the node keeps a shard's full vectors only on disk (ADR-021), step 4 reads each of the best `ef` through the block cache by key. `status` reports such shards.

### Effort

The effort from 1 to 10 sets `ef` (REQ-021 AC4). The table is proposed, from the trial below:

| Effort | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| `ef` | 24 | 32 | 48 | 80 | 128 | 192 | 256 | 384 | 512 | 768 |

When k is large, `ef` is at least `k × (1 + effort ÷ 5)`, so the default effort keeps twice as many candidates as results. A larger `ef` always finds at least as many true neighbours on average (REQ-021 AC4).

### Filters

A filter is a list of conditions `field = value` that must all hold (REQ-006 AC3).

**Filter lists.** For each pair of field and value, the index keeps the rows that have it, in ascending order. The pairs are found through a hash table keyed by their UTF-8 bytes. Values are compared as bytes (REQ-006 AC5). A pair that is not there matches nothing, which is not an error (REQ-006 AC4). Every replica updates the lists when it applies a put.

1. The searcher finds the list of each condition, and starts with the shortest.
2. It removes the rows that are not in the other lists.
3. What is left are the matching rows: a sorted list, or one bit for each row when there are more than 1 in 32.

**Walk or scan.** A walk gets more expensive the fewer rows match, and a scan gets cheaper. In the trial a filtered walk made about `11 × ef ÷ share` comparisons, where the share is matching rows divided by all rows of the graph.

| Case | What is done |
|---|---|
| Matching rows ≤ that estimate | Compare the codes of all matching rows, then the full vectors of the best `ef` |
| Otherwise | Walk. It stops after 4 times the estimate (proposed), or after as many comparisons as there are matching rows. Then the matching rows are scanned instead |

The limit matters when the matching rows lie far from the query. With it, the answer comes from the scan, and recall does not suffer (REQ-006 AC6). Rows that do not count also count as not matching, which covers many deleted rows and the rows of the other half after a split.

### Inserting

Only the shard's leader inserts (ADR-021). `applied` adds each row to the tail; the `Inserter` takes rows from the tail in order.

**Inserting a row** follows the published HNSW method. The row gets a random top level, from a generator seeded with the shard id and the row's position. It walks to its place with `ef_construction` candidates on each level, and links to those that are not closer to a neighbour it already chose. All distances come from codes.

**Threads.** Several index threads insert at once (ADR-022). A short lock on each row orders writers. A writer fills a link list, then publishes its count with release ordering; a walk reads the count with acquire ordering and the links after it. A walk may therefore miss a link made a moment ago, which costs recall at most, never a wrong row.

**The tail limit.** When the leader's tail reaches 4,096 rows (ADR-022), `replication` holds new writes before the log until it is below. The leader reports the wait as a metric.

**Link batches.** For each inserted row, the leader records its key once, then the row's links on each level, as the leader's row numbers. It also records each link list of an older row that the insert changed. It sends a batch to each follower at least once a second, and whenever it holds 1,000 rows (proposed). A batch names the leader's term and the position of the last row it covers.

### Following the leader

A follower keeps a table from the leader's row numbers to its own. The first time a batch names a row, the follower finds its own row by key among the rows it applied; it then adds the entry.

1. `LinkFollower.apply` checks the batch (see Security).
2. It waits until the follower has applied the batch's last position. A batch for rows it has not applied waits, up to 10 s (proposed); then it is dropped and the follower asks for names again.
3. It writes the link lists, translated to its own row numbers, with the same release ordering.

A follower's tail is its rows after the last row of the last batch it applied. It is scanned like the leader's.

**A new leader,** or a follower that restarted, has no table. The follower asks the leader for `rowNames` in parts of up to 100,000 rows and 64 MiB (proposed), and builds the table by key. Until it is built, it scans rows without links as its tail, and reports a long tail, so `query` sends it searches last (DES-002).

**When a follower becomes leader,** its graph is already the old leader's as of the last batch. It inserts its tail itself, and the other followers ask it for names.

### Rebuilding

The leader builds a new graph from the rows that count, in the background, when:

- the rows that are gone pass 20% of the graph (proposed), or
- the shard was just split, which makes half the rows gone (DES-006), or
- a dot-product row has a magnitude above L.

The rebuild uses the index threads when no insert is waiting. It numbers rows anew, in the order of their old numbers, and copies their vectors, codes and keys. Rows applied during the rebuild are inserted into the new graph before it takes over. The new graph replaces the old one between two searches; searches that hold the old one finish on it. Memory for the old one returns when the last of them is done.

Followers rebuild nothing. The leader sends the new graph as a file, like a snapshot (DES-007). The follower checks it, loads it with its own vectors by key, and builds a new table.

**Memory.** A rebuild needs room for a second graph. The index keeps one fifth of its memory free for this (proposed); a rebuild that does not fit waits and is reported.

### Checkpoints and starting

Each replica writes its graph to a checkpoint file every 10 minutes and every 1 million inserts (proposed), whichever comes first (ADR-021). The file holds, for each row, its key, then the links. It is written in blocks with checksums to a new file, synced, and renamed (DES-005).

`open` builds the index of a replica that starts:

1. It reads every visible record of the view from `storage` and makes a row for each, with its full vector and code. These rows count from the view's position.
2. It reads the checkpoint, if there is one, and checks it. It gives each row the links that the checkpoint holds for its key. A key whose value changed since then keeps the old links, which costs recall until the next rebuild, never correctness.
3. Rows that the checkpoint does not name are the tail. On the leader the inserter takes them; a follower asks the leader for names.

A follower with no usable checkpoint, such as a new replica, asks the leader for its graph as a file, as after a rebuild. A leader without one inserts all rows itself. Until then all rows are the tail, and searches prefer other replicas (DES-002).

### Memory

`artemis.storage.memory-mib` sets the memory of `storage` and `index` together (UX-002); DES-005 gives the shares. The index takes, for each shard on the node, the codes, links, row entries and keys first. Full vectors follow while they fit; for shards where they do not, the index keeps them on disk and reports it.

When the codes, links, row entries and keys of a new row would not fit, `applied` still adds the row, but the node reports the shard as full. The leader then stops taking puts for it, as for a full disk (DES-005), and placement moves shards (DES-008).

### What the trial measured

`tools/index-trial/IndexTrial.java` builds and searches such a graph on artificial data. Measured on 2026-12-17 with 200,000 vectors of 768 dimensions, 6 threads of an Intel i5-13600K, and a Java virtual machine:

| Distances while building and walking | `ef_construction` | Rows built per second, last three quarters | Recall@10 at `ef` 64, 128, 256 |
|---|---|---|---|
| Full vectors | 200 | 3,165 | 0.989, 0.996, 0.998 |
| Full vectors | 100 | 7,153 | 0.986, 0.994, 0.996 |
| Codes | 200 | 5,692 | 0.989, 0.995, 0.998 |
| **Codes** | **100** | **11,671** | **0.986, 0.993, 0.997** |

With the last setting:

| What | Result at `ef` 128 |
|---|---|
| Search of one graph | 1,244 comparisons, 0.50 ms at p50, 0.78 ms at p95 |
| Filter that keeps 50%, 20%, 10%, 5% | Recall 0.995, 0.997, 0.998, 0.999; 2,156, 6,516, 13,629, 25,776 comparisons |
| Filter on rows of one region, 4% of all, with the limit of the trial | 7,848 comparisons, 4.86 ms at p95. Most walks reached the limit, and then the scan answered, so recall is 1.000 by design |
| 20% of the rows taken out and links repaired | Recall 0.993, at 79 µs for each row on one thread |
| Comparing one code in a scan | 123 ns; a full vector 318 ns |

**What it does not show:** real embeddings, more than 200,000 rows, and vectors that are not of length 1. Nor does it show other metrics than cosine, the block cache, and a native image. The trial stopped a walk after as many comparisons as rows match, not after 4 times the estimate. It measured `ef` from 16 to 512, so 80 and 768 in the effort table are not measured. PLAN-001 measures these before the index is built (CR-004).

## Constraints

- ADR-021 and ADR-022 decide the structure, and ADR-014 how distances are computed. `math` provides them, also for codes (DES-003).
- ADR-023 for which replica answers. DES-005 for views, files and memory; DES-007 for carrying link batches and graph files.
- STD-003 for code.

## Security

- **Data:** filter lists contain metadata, keys are client data, and codes are nearly the vectors. They need the same protection as segments. Log messages name shard and file, never a key, field, value or vector.
- **Link batches and graph files from other nodes** are checked before use. A row number must be below the leader's row count that the batch names; each count is at most its slots; each level is at most the row's top level; each link names a row that the batch or an earlier one named. A batch for an older term than the follower's is dropped. A key in a batch or in `rowNames` is at most 1,024 bytes.
- **Checkpoints from the disk** are checked the same way, and by their checksums (DES-005).
- A wrong link can only cost recall: a walk returns only rows that count, scored on full vectors. A bound that fails therefore drops the batch or file and builds again, instead of using it.
- **Limits:** a walk has a limit on comparisons, and `ef` is at most 3,000, which the largest k at the highest effort needs. Memory for a search follows from `ef` and the number of rows, never from the request alone.
- **Waiting tasks:** at most 10,000 tasks wait on a node (proposed). A search that would add more gets `Overloaded` at once.
- Access checks and audit happen in `api`.

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Damaged checkpoint | Ignores it; a follower asks the leader for the graph file, a leader inserts all rows | Nothing; searches prefer other replicas |
| Damaged or wrong link batch or graph file | Drops it and asks the leader for names or the file again; after 3 failures it builds the graph itself (proposed) | Nothing |
| Damaged vectors or records in `storage` | Ends the search | `Damaged`; `query` asks another replica |
| Deadline passes | Every task checks the time after each 1,000 comparisons (proposed) and stops | `DeadlinePassed` |
| The replica closes during a rebuild | The rebuild stops within 100 ms (proposed) and leaves nothing | Nothing |
| Inserting falls behind | The tail reaches its limit, and the leader holds writes (ADR-022) | Writes wait |
| A follower falls behind on batches | Its tail grows; it reports it, and `query` sends it searches last | Nothing |
| Memory runs out | As in Memory above | Slower searches, then as for a full disk |

A search changes nothing, so it can be repeated. Two replicas may differ by the batches in flight, so an approximate search may differ slightly between them (ADR-021).

## Performance

Budgets on the reference cluster, with 768 dimensions and one shard of 2 million rows (all proposed):

| What | Budget |
|---|---|
| Approximate search, effort 5, a full tail of 4,096 rows | 1.0 ms at p99 (ARCH-001) |
| The same while the node loads at half the rate of REQ-021 AC6 | 3 ms at p99 (REQ-021 AC7) |
| Exact search | 60 ms at p95, using all cores (estimate) |
| Recall@10 at effort 5 | 0.95 (REQ-021 AC1) |
| Inserting on the leader | 1,500 rows per second for each index thread |
| Applying link batches on a follower | 5 µs per row |
| `open` with a sound checkpoint | 30 s at most (ADR-001 warm-up included) |

**Searching.** The trial walked one graph of 200,000 rows with 1,244 comparisons at `ef` 128, in 0.50 ms at p50 on full vectors. On codes a comparison costs 123 ns instead of 318 ns. A graph ten times larger needs about a third more comparisons, so a walk costs about 0.2 ms. Scanning a full tail of 4,096 codes adds about 0.2 ms on one thread, or less in tasks.

**Loading.** Each row is inserted once, on the leader. The trial inserted 1,945 rows per second on each thread at 200,000 rows. At 2 million rows a third fewer is expected, which gives the 1,500. A node with 16 cores and 14 index threads then builds about 21,000 rows per second for the shards it leads. Followers spend about 5 µs per row.

**Memory on the reference cluster.** 11 million rows of 768 dimensions take about 44 GB on each node, since each node holds a replica of every shard.

## Testing

| What | Criteria | How |
|---|---|---|
| Exact search | REQ-004 AC1, AC2, AC6, AC7, AC9, AC10; REQ-005 AC6 | Against a plain loop over all records, with many equal scores at the k-th place and at the end of a task, and deleted and replaced records |
| Recall and effort | REQ-021 AC1, AC4; REQ-004 AC8 | The reference data sets at each effort, for each metric |
| Filters | REQ-006 AC1 to AC6 | Against a plain loop: shares from 0.01% to 100%, one to five conditions, rows of one region, fields that do not exist, and values that differ only in case |
| Which rows count | REQ-013 AC2 | Search while records are put, replaced, deleted and split, at many positions. Each visible record is found by an exact search, and no other; a replaced key shows exactly one version |
| Tail and inserting | REQ-021 AC7; ADR-022 | Writes faster than inserts: the tail stays at its limit, writes wait, and every row in the tail is found |
| Following the leader | REQ-011 AC9 | A follower's graph equals the leader's after the batches; lost, repeated and reordered batches; a new leader; a restart that asks for names |
| Concurrent walks and inserts | ADR-021 | Many walks while many threads insert: no walk returns a row that does not count, and recall stays within 0.01 |
| Rebuild | REQ-021 AC1 | 20% of rows gone, and after a split: recall within 0.01 of a graph built from nothing, searches during the swap |
| Vectors of zeros | REQ-005 AC4 | Cosine never returns them; the other metrics do |
| Dot product and manhattan | REQ-004 AC8 | Recall with magnitudes that differ by a factor of 100, and single very large components |
| Damaged or wrong batches, files and checkpoints | REQ-009 AC3; Security | Flip bytes; one refused input for each check |
| Many equal vectors | REQ-004 AC6; REQ-008 AC5 | A million identical vectors and a query equal to them: the deadline holds |
| Steady load | REQ-021 AC3, AC6 | 5,000 puts per second for 30 minutes on one leader: the tail stays under its limit |
| Budgets | REQ-021 AC2, AC5, AC7 | On the reference cluster (TST-014) |

## Open questions

- (smari) Confirm the numbers for memory and rows (proposed): pieces of 64 MiB, a fifth of the index memory kept free for rebuilds, splitting walks above 2 million rows.
- (smari) Confirm the numbers for following the leader (proposed): batches each second or 1,000 rows, a wait of 10 s, names in parts of 100,000, three failures before a follower builds itself.
- (smari) Confirm checkpoints every 10 minutes and every 1 million inserts (proposed).
- (smari) Confirm the table of `ef` for each effort, and the rule for large k (proposed).
- (smari) Confirm the numbers for filters (proposed): the estimate of 11 × `ef` ÷ share, and the limit of 4 times that.
- (smari) Confirm the limits (proposed): 10,000 rows in an exact task, 10,000 waiting tasks, a check of the time each 1,000 comparisons, and 100 ms to stop a rebuild.
- (smari) Confirm 99.9% for the scale under manhattan, 10,000 records of one tie, and the performance budgets (proposed).
