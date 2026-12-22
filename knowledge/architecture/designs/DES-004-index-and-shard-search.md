---
id: DES-004
type: design
title: Index and search inside a shard
status: approved
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-008, REQ-009, REQ-011, REQ-012, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-009, ADR-011, ADR-014, ADR-017, ADR-021, ADR-022]
  designs: [ARCH-001, DES-002, DES-003, DES-005, DES-007, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-004]
  changes: [CR-002, CR-004]
  code: [tools/index-trial/IndexTrial.java]
  tests: []
---

## Purpose

The `index` module finds the best k records of one shard for a query, and builds the files that make this fast. It works on a view of the shard (DES-005) and knows no other shard.

| Criteria | Part of this design |
|---|---|
| REQ-004 AC1, AC2, AC6, AC7, AC9, AC10, AC11 | Searching a shard, `read` |
| REQ-005 AC4, AC6 | Which records are eligible, Exact search |
| REQ-006 AC1 to AC6 | Filters |
| REQ-013 AC2 | Searching a shard: every visible record is in exactly one part |
| REQ-021 AC1, AC2, AC4 | Effort, Performance |
| REQ-021 AC3; REQ-015 AC1 | Building: rate and queue |
| REQ-011 AC9; REQ-012 AC5 | Building: copied graphs are checked, not built again |

**Words used here:**

| Word | Meaning |
|---|---|
| Distance | A number that is smaller for more similar vectors, for every metric |
| Code | A copy of a vector with one byte for each component |
| Graph | An HNSW graph: each row has links to near rows, on one or more levels |
| Walk | A search that starts at one row of a graph and follows links to closer ones |
| `ef` | The number of best candidates a walk keeps. More candidates find more true neighbours and cost more time |

## Design

### Parts

```mermaid
flowchart LR
    R[replication] -- search --> S[ShardSearcher]
    S --> F[Filter lists]
    S --> W[Graph walk]
    S --> E[Scan]
    W --> M[math]
    E --> M
    ST[storage] -- build --> B[IndexBuilder]
    B --> M
    S -- views --> ST
```

| Part | Job |
|---|---|
| `ShardSearcher` | Splits a search into tasks, one or more for each segment and memtable, and merges their results |
| `IndexBuilder` | Implements the interface that `storage` declares (DES-005). It writes codes, filter lists and graphs |

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `ShardSearcher.search` | View, metric, query vector, k, filter, exact or effort, deadline | Up to k hits in order, each with score and key, and the mode | `Damaged`, `Overloaded`, `DeadlinePassed`, `IOException` |
| `ShardSearcher.read` | View, hit | The record of the hit, checked (DES-013) | `Damaged`, `IOException` |
| `IndexBuilder.build` | See DES-005 | Files for the segment | `Damaged`, `IOException` |
| `IndexBuilder.check` | A file that came with a snapshot, number of rows | Nothing; the file is sound | `CorruptRecordException` |
| `IndexBuilder.mayCompact` | Shard, segments of the job | Yes or no | — |
| `IndexBuilder.waiting` | Shard | Number of visible rows without a graph, and jobs in the queue | — |

The errors are expected outcomes, so they are checked exceptions, as in DES-007.

`query` has checked the request before: dimension, finite components, k, and a query that is not all zeros under cosine (DES-002).

### Index files

`storage` keeps these files beside the segment, in blocks with checksums (DES-005). All numbers are little-endian.

| File | Content | Size for each row, 768 dimensions |
|---|---|---|
| `codes` | For each row a scale and a magnitude as float32, then one signed byte for each component | 776 bytes |
| `filters` | The filter lists | 4 bytes for each metadata field, and each different value once |
| `graph` | Settings, the range of rows it covers, entry row, then links | 132 bytes with `m` = 16 |

**Codes.** Each component is divided by the scale and rounded to −127 to 127.

- For cosine, dot and l2, the scale is the largest absolute component of that vector, divided by 127. The dot product of two codes, times both scales, is close to the dot product of the vectors. The distances follow from it and from the two magnitudes, which `codes` holds as float32.
- Manhattan needs the same scale for all rows of a file. It is the value that 99.9% of the absolute components stay below (proposed), and larger ones are cut off. A merge therefore makes the codes again from the full vectors, and builds the graph from nothing.
- A vector of zeros has scale 0 and codes of 0.
- A magnitude is computed in float64. One that is too large for float32 is stored as the largest float32; the final scores use the exact one (DES-013).

A code only finds candidates. **Every score that leaves this module comes from the full vectors,** so scores and their order are exact for the records that were found (REQ-005 AC5).

**Graph.** Level 0 holds all rows, with up to 2 × `m` links each. Each higher level holds about one in `m` rows of the level below, with up to `m` links. The links of a row never cross the end of a block.

A segment normally has one graph. When the memory for building is too small for all rows, it gets several, each for a range of rows (ADR-009). Each of them is walked with the full `ef`.

**Dot product.** A graph needs a distance between stored rows, and the negative dot product is not one. The graph therefore uses vectors with one added component, `√(L² − magnitude²)`, where L is the largest magnitude in the graph. L is fixed when the graph is built from nothing. The query gets 0 there. The order by l2 distance is then the same as by dot product. The added component follows from the magnitude, so nothing more is stored.

### Searching a shard

1. The searcher takes the view and finds the memtables, and the segments with and without a graph.
2. With a filter, it finds the matching rows of each segment first (see Filters).
3. It makes tasks that each compare at most about 10,000 vectors (proposed), and runs them on the search threads.
4. Each task keeps its best candidates by their distances from the full vectors. It also keeps every record whose score equals that of its last one, so no tie is cut off.
5. The searcher merges all candidates and returns the best k. Equal scores are ordered by key (REQ-004 AC6). Keys are read only for records that tie at the k-th place. These reads also check the deadline, and a tie of more than 10,000 records (proposed) is cut by row number first, before keys are read.

| Part of the shard | Approximate search | Exact search |
|---|---|---|
| Memtables | Compare the full vector of every visible record | The same |
| Segment with a graph | Walk the graph, unless few rows match | Compare the full vector of every visible row |
| Segment with codes but no graph | Compare every code, then the full vectors of the best `ef` | The same |
| Segment without codes | Compare every full vector | The same |

**Which records are eligible.** A row counts when it is visible in the view (DES-005) and matches the filter. Under cosine its magnitude must not be 0 (REQ-005 AC4). A walk follows links through rows that do not count, but never returns them. Rows with magnitude 0 are not in a cosine graph.

Each visible record is in exactly one memtable or segment, so none is missed and none appears twice.

**Exact search** is used when the request asks for it, and when the metric is not the collection's default (REQ-005 AC6). It uses no codes. The result states `exact`; every other search states `approximate`, also when all its parts were scanned.

### Effort

The effort from 1 to 10 sets `ef` (REQ-021 AC4). The table is proposed, from the trial below:

| Effort | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| `ef` | 24 | 32 | 48 | 80 | 128 | 192 | 256 | 384 | 512 | 768 |

When k is large, `ef` is at least `k × (1 + effort ÷ 5)`, so the default effort keeps twice as many candidates as results. Each graph of a shard is walked with the full `ef`.

### Filters

A filter is a list of conditions `field = value` that must all hold (REQ-006 AC3).

**Filter lists.** The file holds all pairs of field and value in the segment, sorted by their UTF-8 bytes. Each pair has the rows that have it, in ascending order. A pair is found by halving. Values are compared as bytes (REQ-006 AC5). A pair that is not there matches nothing, which is not an error (REQ-006 AC4).

1. The searcher finds the list of each condition, and starts with the shortest.
2. It removes the rows that are not in the other lists.
3. What is left are the matching rows: a sorted list, or one bit for each row when there are more than 1 in 32.

In memtables and in segments that have no filter lists yet, each record's metadata is compared directly.

**Walk or scan.** A walk gets more expensive the fewer rows match, and a scan gets cheaper. In the trial a filtered walk made about `11 × ef ÷ share` comparisons, where the share is matching rows divided by all rows of the graph.

| Case | What is done |
|---|---|
| Matching rows ≤ that estimate | Compare the codes of all matching rows, then the full vectors of the best `ef` |
| Otherwise | Walk. It stops after 4 times the estimate (proposed), or after as many comparisons as there are matching rows. Then the matching rows are scanned instead |

The limit matters when the matching rows lie far from the query. Such a walk wanders through most of the graph. With the limit, the answer comes from the scan, and recall does not suffer (REQ-006 AC6).

Rows that are not visible count as not matching. The same rule therefore covers many deleted rows, and the rows of the other half after a split.

### Building

`storage` calls `build` for each new segment. It publishes in this order:

1. **Codes and filter lists,** at once. They take one pass over the segment, or over the lists of the old segments after a compaction.
2. **The graph.** It is published when it is finished. A segment from a flush waits for it, because the next merge would throw the graph away. It gets a graph of its own when no merge has started after 60 s (proposed).

**After a compaction** the builder starts from the old graph that keeps the most rows, if at most 30% of its rows are gone (proposed):

1. It takes out the rows that are gone. A row that lost a link chooses again among the links of the lost neighbour.
2. It gives the other rows their new numbers, and inserts the rows of the other segments.

Otherwise it builds the graph from nothing. It always does so for manhattan, whose codes change with every merge. A dot product graph is also built from nothing when any row to be inserted has a larger magnitude than its L.

**Inserting a row** follows the published HNSW method. The row gets a random top level, and walks to its place with `ef_construction` candidates on each level. It links to those candidates that are not closer to a neighbour it already chose. All distances come from codes. Rows are inserted by several threads, and a short lock on each row protects its links.

**Order of jobs.** Building uses half of the cores (ADR-017). One job uses all these threads, and jobs with fewer rows go first. A job that has waited 10 minutes goes before the others (proposed).

**Memory.** Links and codes of a job are kept in memory while it runs, 908 bytes for each row of 768 dimensions. DES-005 sets aside one eighth of the storage memory for this.

| Storage memory | For building | Rows in one graph |
|---|---|---|
| 32 GiB, half of the reference machine | 4 GiB | 4.7 million |
| 1 GiB, the least | 128 MiB | 148,000 |

On the reference machine every segment therefore has one graph. With little memory a large segment has several, and searches take longer.

**Holding back.** With more than 200,000 visible rows without a graph in a shard, `mayCompact` refuses jobs whose segments all have graphs (ADR-017). Merges of segments without a graph go on, because they are the way to one. Above 400,000 the leader slows its writes.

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

**What it does not show:** real embeddings, more than 200,000 rows, and vectors that are not of length 1. Nor does it show other metrics than cosine, the block cache, and a native image. The trial stopped a walk after as many comparisons as rows match, not after 4 times the estimate. It measured `ef` from 16 to 512, so 80 and 768 in the effort table are not measured. The measurement ADR-017 demands covers these.

## Constraints

- ADR-009 and ADR-017 decide the structure, and ADR-014 how distances are computed. `math` provides them, also for codes (DES-003).
- DES-005 for files, views and memory.
- STD-003 for code.

## Security

- **Data:** filter lists contain metadata, and codes are nearly the vectors. They need the same protection as segments. Log messages name shard, segment and file, never a field, value or vector.
- **Files from other nodes:** `check` verifies a file before it is used:
  - `codes`: size is rows × (8 + dimension), every scale and magnitude is finite and not negative;
  - `filters`: pairs sorted and unique, each list ascending and inside the file, every row below the number of rows;
  - `graph`: range of rows, entry row and levels in bounds, each count at most its slots. Each link points to a row inside the graph's range that is present on that level.

  `check` does not compare filter lists with the metadata. A leader sends only files that it searches with itself (ADR-011).
- **Limits:** a walk has a limit on comparisons, and `ef` is at most 3,000, which the largest k at the highest effort needs. Memory for a search follows from `ef` and the number of rows, never from the request alone.
- **Waiting tasks:** at most 10,000 tasks wait on a node (proposed). A search that would add more gets `Overloaded` at once.
- Access checks and audit happen in `api`.

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Damaged index file | `storage` drops it, and the builder makes it again. The search scans that segment instead | Nothing |
| Damaged vectors or records | Ends the search | `Damaged`; `query` asks another replica |
| Deadline passes | Every task checks the time after each 1,000 comparisons (proposed) and stops | `DeadlinePassed` |
| A build fails | `storage` repeats it after 1 minute | Nothing; searches scan meanwhile |
| The replica closes during a build | The build stops within 100 ms (proposed) and leaves nothing | Nothing |
| Building falls behind | `waiting` rises, `query` prefers other replicas, and the leader slows writes at the limit | Writes wait |

A search changes nothing, so it can be repeated. Two replicas may have different graphs, and an approximate search may then differ slightly (ADR-009).

## Performance

Budgets on the reference cluster, with 1 million rows of 768 dimensions in one shard (all proposed):

| What | Budget |
|---|---|
| Approximate search, effort 5, all rows in graphs, memtables full | 12 ms at p95 (ARCH-001) |
| The same with 200,000 rows without a graph | 25 ms at p95. REQ-021 AC2 applies only when the graphs are built (ADR-017) |
| Exact search | 100 ms at p95, using all cores (estimate) |
| Recall@10 at effort 5 | 0.95 (REQ-021 AC1) |
| Building graphs, 8 threads | 12,500 rows per second on average under load |

**Searching.** A shard of 3 GiB has at most 3 segments of each size from 64 MiB to 1 GiB, and one larger (DES-005). That makes about 10 graphs, and 12 is the budget. In the trial one graph took 0.78 ms at p95. Twelve of them take about 10 ms one after the other, and less on several threads.

Two full memtables hold about 42,000 records. At 318 ns each, they take 13 ms on one thread, so they are split into tasks and searched in parallel.

An exact search compares 1 million full vectors, 318 s of thread time per 1,000 searches. Comparing vectors is limited by memory, so it may not get faster with every core (estimate).

**Building.** Under a steady load each row is inserted into a graph about 2.5 times. The first merge inserts every row, and each of two later merges inserts three quarters of them. At 5,000 puts per second that is 12,500 rows per second.

The trial reached 1,945 rows per second on each thread, or about 15,600 on 8 threads. Larger graphs are slower, so the margin is small. Full vectors with `ef_construction` 200 would reach about 4,200 and fall behind.

## Testing

| What | Criteria | How |
|---|---|---|
| Exact search | REQ-004 AC1, AC2, AC6, AC7, AC9, AC10; REQ-005 AC6 | Against a plain loop over all records, with many equal scores at the k-th place and at the end of a task, deleted records, and the same records in 1 to 8 segments |
| Recall and effort | REQ-021 AC1, AC4; REQ-004 AC8 | The reference data set at each effort, for each metric |
| Filters | REQ-006 AC1 to AC6 | Against a plain loop: shares from 0.01% to 100%, one to five conditions, rows of one region, fields that do not exist, and values that differ only in case |
| Replaced and deleted records | REQ-013 AC2 | Search while records are written, flushed, compacted and split. Each visible record is found by an exact search, and no other |
| Vectors of zeros | REQ-005 AC4 | Cosine never returns them; the other metrics do |
| Graph after merges | REQ-021 AC1 | Ten merges in a row with up to 30% of the rows gone; recall stays within 0.01 of a graph built from nothing |
| Dot product and manhattan | REQ-004 AC8 | Recall with vectors whose magnitudes differ by a factor of 100, and with single very large components |
| Damaged or wrong files | REQ-009 AC3; ARCH-001 Security | Flip bytes; one refused file for each check, also a link to a row that is not on its level |
| Many equal vectors | REQ-004 AC6; REQ-008 AC5 | A million identical vectors and a query equal to them: the deadline holds |
| Steady load | REQ-021 AC3; ADR-017 | 5,000 puts per second for 30 minutes: rows without a graph stay below 200,000 |
| Budgets | REQ-021 AC2 | 100 searches per second on the reference cluster, on the virtual machine and in a native image |

## Open questions

- (smari) Confirm building and walking on codes, which adds 25% to the disk space of vectors (proposed). Without them, building does not keep up with REQ-021 AC3 in the trial.
- (smari) Confirm the table of `ef` for each effort, and the rule for large k (proposed).
- (smari) Confirm the numbers for filters (proposed): the estimate of 11 × `ef` ÷ share, and the limit of 4 times that.
- (smari) Confirm the numbers for building (proposed): 60 s wait after a flush, 30% of rows gone, and 10 minutes until a job goes first.
- (smari) Confirm the limits (proposed): 10,000 comparisons in a task, 10,000 waiting tasks, a check of the time each 1,000 comparisons, and 100 ms to stop a build.
- (smari) Confirm 99.9% for the scale under manhattan, 10,000 records of one tie, and the performance budgets (proposed).
