---
id: DES-004
type: design
title: Index and search inside a shard
status: approved
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-004, REQ-005, REQ-006, REQ-008, REQ-009, REQ-011, REQ-012, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-009, ADR-011, ADR-014, ADR-017, ADR-021, ADR-022, ADR-023, ADR-004]
  designs: [ARCH-001, DES-002, DES-003, DES-005, DES-007, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-004]
  changes: [CR-002, CR-004, CR-005]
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
| `ShardSearcher.search` | View, metric, query vector, k, filter, exact or effort, deadline | Up to k hits in order, each with score and key, and the mode | `Damaged`, `Overloaded`, `DeadlinePassed`, `IOException`, `ViewTooOld` |
| `ShardSearcher.read` | View, hit | The record of the hit, checked (DES-013) | `Damaged`, `IOException` |
| `LinkFollower.apply` | A link batch from the leader | Nothing; the links are in the graph | `CorruptRecordException`, `NotReady`, `Gap` |
| `ShardIndex.rowNames` | First row, count of at most 100,000 | The leader's applied position; for each of its rows, its name: key, start position with its mark, and the position that made it gone | `NotLeader`, `StaleEpoch`, `InvalidRange` |
| `ShardIndex.batchesFrom` | Term, first sequence number | The kept batches from there | `NotLeader`, `StaleEpoch`, `NotKept` |
| `ShardIndex.graphFile` | — | The leader's graph as a file, with the position it covers | `NotLeader`, `StaleEpoch`, `NoGraph` |
| `ShardIndex.open` | Shard, view, checkpoint file | The index, ready for searches | `IOException` |
| `ShardIndex.status` | Shard | Rows, tail, gone share, memory used, whether full vectors are in memory, whether an old graph is still held for older views, arenas waiting to close and closes that failed | — |

The errors are expected outcomes, so they are checked exceptions, as in DES-007. `storage` calls `applied` through the interface it declares (DES-005), on the thread that applies the shard's entries.

`query` has checked the request before: dimension, finite components, k, and a query that is not all zeros under cosine (DES-002).

### Rows in memory

All memory is off-heap and little-endian (ADR-004). For each row of 768 dimensions:

| Part | Content | Bytes |
|---|---|---|
| Full vector | float32 components | 3,072 |
| Code | Scale and magnitude as float32, then one signed byte for each component | 776 |
| Links | Level 0: a count and up to 2 × `m` row numbers; higher levels in a separate area for the one row in `m` that has them | 132 with `m` = 16 |
| Row entry | Where the key starts in the key area, the row's start position with its mark in the top bit, the position that made it gone | 24 |
| Key | In the key area, with its length | The key's length + 2 |
| Key table | A hash table from each key to the row of it that counts now | 16 |
| Name table | A hash table from each key to its rows, gone rows included, until the next rebuild | 16 |

That is about 4 KiB for each row. The parts grow in pieces of 64 MiB (proposed), so a row never moves once written. The key table doubles when it is three quarters full: a new table is filled, then its pointer is published with release ordering.

**Naming a row between replicas.** Row numbers are local. Between replicas a row is named by its key, its start position and its gone position. The start position is the one that added the row; a row that `open` made has none known, so it takes the opening position, marked as such. The row is known to count from its start position until its gone position, and the name table finds it by key, also after it is gone (Matching a row).

**Publishing.** Each part of a row is written before anything that points to it. `applied` writes the new row, sets the gone position of the old one, and updates the key table and filter lists. Then `storage` publishes the applied position with release ordering (DES-005), and a search reads it with acquire ordering. A search that sees P therefore sees every row and every gone mark up to P.

**Codes.** Each component is divided by the scale and rounded to −127 to 127, as before.

- For cosine, dot and l2, the scale is the largest absolute component of that vector, divided by 127. The dot product of two codes, times both scales, is close to the dot product of the vectors. The distances follow from it and from the two magnitudes.
- Manhattan needs the same scale for all rows of a graph. It is the value that 99.9% of the absolute components of the first 10,000 rows stay below (proposed); larger components are cut off. A rebuild computes it again.
- A vector of zeros has scale 0 and codes of 0. A magnitude is computed in float64; one too large for float32 is stored as the largest float32, and final scores use the exact one (DES-013).

Every replica computes the code of a row when it applies the put (ADR-022). Java's float arithmetic gives the same bits on every node, so codes are equal everywhere.

A code only finds candidates. **Every score that leaves this module comes from the full vectors,** so scores and their order are exact for the records that were found (REQ-005 AC5).

**Graph.** Level 0 holds all rows, with up to 2 × `m` links each. Each higher level holds about one in `m` rows of the level below, with up to `m` links. The entry row and the top level are one field, published with release ordering.

**Dot product.** A graph needs a distance between stored rows, and the negative dot product is not one. The graph therefore uses vectors with one added component, `√(L² − magnitude²)`, where L is the largest magnitude in the graph, and the query gets 0 there. L is fixed when a graph starts; a row with a larger magnitude makes the rebuilder start a new graph.

### Which rows count

A row counts for a view at position P when its start position is at most P, and the position that made it gone is after P. A replica's views never start before its opening position. This holds whatever happened since: a key replaced after P still shows its old row, and never both versions or neither.

- A put adds a row and marks the key's previous row gone at its own position; the key table finds that row. A delete only marks the previous row gone.
- A row also needs its key inside the shard's range (DES-005), and under cosine a magnitude above 0 (REQ-005 AC4). Rows with magnitude 0 are not in a cosine graph.
- A walk follows links through rows that do not count, but never returns them.

Each record visible in the view has exactly one row that counts, so none is missed and none appears twice (REQ-013 AC2).

### Searching a shard

1. The searcher reads the view's position P, then uses the graph its view holds (Arena lifetime): the newest whose start position R is at most P (see Rebuilding). From the graph it takes the entry row and the watermark W.
2. With a filter, it finds the matching rows first (see Filters).
3. It walks the graph on codes with `ef` candidates. Separately it scans the codes of the tail: every row from W up to the last row added at or before P.
4. It removes rows found both ways, so each counts once. Then it scores the best `ef` on full vectors, and keeps every record whose score equals that of its last one.
5. It returns the best k. Equal scores are ordered by key (REQ-004 AC6). A tie of more than 10,000 records (proposed) is cut by row number first, before keys are compared.

**The watermark W** is the lowest row whose insert has not finished. An insert marks its row done once its links are written. W moves past a row only when it and every row below it are done, and it is published with release ordering. Every row below W is in the graph, and every row from W on is scanned, so no row that counts is left out.

A walk may reach a row from W on, because inserts run on several threads; step 4 removes the double.

**Tasks.** A shard of more than 2 million rows (proposed) may split its walk into tasks on several search threads, over parts of the graph's top level. A tail of more than 1,024 rows is scanned in tasks of 1,024.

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

**Link batches.** Each time W moves, the rows it passed form the next part of a batch. For each, the batch holds its name and its links on each level as the leader's row numbers. It also holds each link list of an older row that the inserts changed.

- A batch is cut at 1,000 rows or 2 MiB, whichever comes first, and at least once a second (proposed).
- Each batch has a sequence number that starts at 1 in each leader term. It names its term, the graph's generation, its first and last row, and the last row of the batch before it. Sequence 1 names none before it.
- A changed link list goes into a batch only once every row it links to is below W. Until then it waits for a later batch.
- The leader keeps its last batches, up to 256 MiB for each shard (proposed), so that it can send them again. At 5,000 inserts per second and about 2 KiB each, that is about 25 s of batches.

### Following the leader

A follower keeps a table from the leader's row numbers to its own.

1. `LinkFollower.apply` checks the batch (see Security). A batch from an older term, or for another generation than the follower's graph, is dropped.
2. A batch must follow the last one applied: the next sequence number in the same term, and its "batch before" equal to the last row applied. Otherwise it is a `Gap`.
3. It waits until the follower has applied the batch's last position. A batch for rows it has not applied waits, up to 10 s (proposed).
4. For each row the batch names for the first time, the follower finds its own row by the name, in its name table (Matching a row), and adds the entry.
5. It writes the link lists, translated to its own row numbers, with the same release ordering. Then it moves its own watermark past the rows the batch covered. A row it passes that has no links, because its name waits or matched nothing, goes on the follower's list of unlinked rows.

**Matching a row.** Each name is sent with a position S: a batch's last position, or the applied position of a `rowNames` answer. The follower matches a name only once it has applied S, and it judges both sides as of S.

- **Stretch as of S.** A row's stretch is the positions at which it counts, as in Which rows count: from its start position, up to but not including its gone position. Judged as of S, it stops at S, which it includes only if the row is not gone by then. A name with no gone position therefore means "not gone as of S", never "never gone".
- **The boundary.** A row gone at S does not count at S. Its name therefore never matches the follower's row that starts at S, which is the record that replaced it.
- **The rule.** A leader's row of key K matches the follower's row of K whose start position is at most S, when their stretches as of S share a position. Follower rows that start after S are not judged by this name, whether `open` made them or the follower applied them.
- **Why it is exact.** At each position one version of K counts, the same on every replica, because apply is deterministic. Each known stretch lies inside its version's true stretch, so rows of different versions never share a position. For one version gone at or before S, both stretches end just before that gone position and are not empty, so both hold the position before it. For one version still counting at S, both contain S. Either way they share a position.
- **A row that starts after S.** A follower row that the follower applied after S holds a later version, so it never matches. Only a row that `open` made, at an opening position after S, may hold the same version. A name waits only when it matched no candidate and such a row of K exists; a name that matched never waits.
- **At once.** A name whose gone position is at or before S never waits: a row that `open` made after S cannot hold a version gone by S. It is settled as no match.
- **The wait ends.** The follower asks for `rowNames` again, with the wait of Calls to the leader. `rowNames` comes in parts, each sent with its own position, and each name is judged against the position of the part that carries it. The first name sent at or after the follower's opening position settles its key's waiting name for good, because from then on each of its rows is a candidate or a later version. The leader reaches that position, since the follower applied it only once it was committed. Meanwhile links to the leader's row are left out, and the follower's row stays in its tail or on its list of unlinked rows, which every search scans. Searches therefore stay exact, and only recall can suffer.
- **No match.** A leader's row with none is one the follower never had, for example a version gone before the follower opened. Links to it are left out, which costs recall only, until the next rebuild. Two matches cannot happen; if they do, the batch is refused as damaged (see Security).

**A gap** keeps the follower's watermark where it was, so the rows after it stay in its tail and are scanned. The follower asks the leader for `batchesFrom` the missing sequence number. If the leader no longer keeps them, it asks for the graph file.

**A new term** starts at sequence 1. The follower first rebuilds its table from the new leader's `rowNames`, then applies the batches. It asks for the graph file only when a row of its own graph has no match among the names, apart from two kinds of row that start after the answer's position: rows the follower applied since, which later batches name, and rows `open` made, which wait (Matching a row).

A follower's tail is its rows from its own watermark on, and its list of unlinked rows. It is scanned like the leader's, so a row that counts is found by the walk or the scan. A row leaves the list once it has links, or once it is gone and no open view is older than its gone position.

**A new leader,** or a follower that restarted, has no table. The follower asks the new leader for `rowNames` in parts of up to 100,000 rows and 64 MiB (proposed), and builds the table. Each name holds the key, the start position with its mark, and the gone position. Until then it scans every row without links as its tail, and reports a long tail, so `query` sends it searches last (DES-002).

**Calls to the leader** have a deadline of 10 s; a call with no answer by then has failed. A failed call is asked again after 1 s, then after twice the wait, up to 30 s (proposed). Meanwhile the follower reports its tail, and searches stay correct. A tail that keeps growing makes the follower's searches slower, so `query` sends them to it last (DES-002); a search still ends by its deadline.

**When a follower becomes leader,** its graph is the old leader's as of the last batch it applied. It inserts its tail itself, from its own watermark, and the other followers ask it for names.

### Rebuilding

The leader builds a new graph from the rows that count, in the background, when:

- the rows that are gone pass 20% of the graph (proposed), or
- the shard was just split, which makes half the rows not count (DES-006), or
- a dot-product row has a magnitude above L.

**Steps.**

1. The rebuilder picks a position R. It copies the rows that count at R, numbered in the order of their old numbers, with their vectors, codes and keys. It builds a new key table, a new name table and new filter lists for them, so gone rows do not pass into the new graph.
2. From R on, `applied` changes both graphs: a new row goes into both, and a gone mark is set in both. So a row deleted or replaced during the rebuild is gone in the new graph too.
3. The rebuild inserts the copied rows and the new ones with the index threads, when no insert of the old graph is waiting.
4. When its watermark has reached the old graph's, the new graph is published with its R, with release ordering. Inserts go to the new graph from then on.

A search uses the newest graph whose R is at most its view's P (Searching a shard). A view opened before R, even one held a long time, therefore keeps the old graph, in which every row that counts at its P is present.

**The new graph's count** is the rebuilder's from step 1, and it passes to the index at the swap. A rebuild that fails, or whose shard leaves the node, gives that count back, so the new arena closes by the same rule.

**Memory of the old graph.** The old graph stays while it has users (Arena lifetime). A view holds a count on the graph it searches until it closes, so a view older than R keeps the old graph; views are short (DES-002, DES-005). Its memory, with its key table and name table, returns when its last user is done. Until then `status` reports the old graph as held.

**Copy and changes.** Step 1 copies a snapshot of the rows that count at R. Rows applied meanwhile are queued, and numbered after the copied rows once the copy is done. The index keeps one fifth of its memory free for a second graph (proposed); a rebuild that does not fit waits, and is reported.

**Followers** rebuild nothing. The leader sends the new graph as a file with R and its generation (`graphFile`), like a snapshot (DES-007). The follower checks it, loads it with its own vectors at R, and follows step 2 until it catches up. Then it swaps in the same way and builds a new table.

### Checkpoints and starting

Each replica writes its graph to a checkpoint file every 10 minutes and every 1 million inserts (proposed), whichever comes first (ADR-021).

- **Content.** For each row below the watermark that counts, its key, then its links. Gone rows are left out.
- **While inserts run,** each link list is read with acquire ordering, so each is whole, though some may be a moment old. A link to a row the file does not name is dropped when the file is read.
- **Writing.** Blocks with checksums go to a new file in the replica's `index/` directory, outside `segments/`, which is synced and renamed (DES-005).
- **Dropped** when the replica installs a snapshot, is cleared, or applies a split. The next checkpoint replaces it.

`open` builds the index of a replica that starts:

1. It reads every visible record of the view from `storage` and makes a row for each, with its full vector and code. These rows count from the view's position. Rows whose key the checkpoint names come first, so the others form the tail.
2. It reads the checkpoint, if there is one, and checks it. It gives each row the links that the checkpoint holds for its key. Links to keys that are not in the view are dropped.
3. A key whose value changed since the checkpoint keeps the old links. That costs recall until the next rebuild, never correctness.
4. The watermark starts at the first row the checkpoint does not name. On the leader the inserter takes the tail; a follower asks the leader for names.

**Without a usable checkpoint,** a follower asks the leader for `graphFile`, as after a rebuild. A leader without one inserts all rows itself, or hands over to a replica with a short tail (ADR-022). Searches stay correct meanwhile, and slower.

**Time.** 2 million rows of 768 dimensions are about 6 GiB to read. At 1 GB per second through the block cache that is 6 s, and the codes take 2 s on one thread (estimates). The checkpoint adds 0.3 GB. The budget of 30 s therefore has room for the warm-up of ADR-001.

### Memory

`artemis.storage.memory-mib` sets the memory of `storage` and `index` together (UX-002); DES-005 gives the shares.

**Arena lifetime.** Each graph has an arena of its own (ADR-004): the first graph of a shard, and each graph a rebuild makes. Its codes, full vectors, keys, row entries, key and name tables and filter lists live there. One rule decides when the arena closes: a count of its users.

| User | Holds a count |
|---|---|
| The index itself | While the graph is the shard's current one |
| A view that searches the shard | From when the view is opened until it closes, on one graph: the newest whose R is at most the view's P |
| The checkpoint writer | While it writes the graph's file |
| A `rowNames` or `graphFile` answer | While the leader reads the graph for it |
| The inserter and the link follower | While they write links into the graph |
| `applied` during a rebuild | For both graphs, from R until the swap |
| The rebuilder | On the old graph while it copies from it. On the new graph from step 1 until the swap, when the count passes to the index; given back when the rebuild fails or the shard leaves |

- **The list of live graphs.** The shard publishes its live graphs as one list, newest first, each with its R, with release ordering. A graph leaves the list when its count reaches 0. A shard that leaves the node publishes the list as gone. Only a graph whose count is above 0 is live: a reader skips one at 0 as if it were gone. The list changes only by compare-and-set of a new copy, so a swap and a removal cannot overwrite each other.
- **Taking a count.** A user reads the list with acquire ordering and picks its graph. It then adds 1 by compare-and-set, only while the count is above 0. A failed compare-and-set reads the count with acquire ordering; at 0 the graph is closing, and the user reads the list again.
  - A list marked gone refuses the request as for a replica the node does not hold (DES-005).
  - A view whose P is below the R of every live graph cannot be searched here. The searcher answers `ViewTooOld` before it scores any hit, and before the view is kept for `fetch` (DES-002). The caller in `replication` then takes a new view at the shard's applied position, which is past every R, with every check of its search path: the epoch at that position and the lease or read index (DES-007). After a `Split` that fails with `StaleEpoch`, and `query` routes again (DES-002). A later position keeps every consistency a search asks for, since REQ-013 asks only for the writes before the search began.
- **Giving it back** subtracts 1 by an atomic add with acquire and release ordering, so every earlier use of the graph comes before the close. The user that brings it to 0 hands the arena to the closing thread, and no one can take a count again.
- **The index's own count** is dropped from the old graph after a swap publishes the new list. A shard that leaves the node first publishes its list as gone, then the index drops its counts. Removing the replica does not wait: its memory returns when its last user is done.
- **Closing** runs on one background thread; a close of 64 MiB took about 4 ms (ADR-004). A close that throws is logged, counted by `status`, and tried again after 1 s (proposed). Its memory counts as used until it closes.
- A read of a closed arena throws instead of returning bytes. Artemis treats that as a fault of its own: the request fails with an internal error, and the node logs it. The counts keep it from happening.

**Memory inside an arena.** An arena is freed only as a whole. A key table that doubles, and filter lists that are replaced, leave their old copies in it until it closes. They count as used, and the next rebuild returns them.

The index takes, for each shard on the node, the codes, links, row entries, keys, key table and filter lists first. Full vectors follow while they fit. For shards where they do not, the index keeps them on disk and reports it.

When those parts of a new row would not fit, `applied` still adds the row, but the node reports the shard as full. If memory cannot be had at all, the shard's searches use exact search over its rows in `storage` until the index is rebuilt, and `status` reports it; no record is left out. The leader then refuses puts for it with `DiskFull`, as for a full disk (DES-005).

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
- **Link batches and graph files from other nodes** are checked before use, before memory is taken from them:
  - a row number is below the leader's row count that the batch names, and each count is at most its slots;
  - each level is at most the row's top level, and each link names a row that this batch or an earlier one named;
  - a key is at most 1,024 bytes, and a batch at most 2 MiB;
  - a name's start position is at most the position S it was sent with; a gone position, if there is one, is above the start and at most S; a name without one counts at S;
  - a name that matches two rows under the rule of Matching a row, among the follower's rows that start at or before S, refuses the batch;
  - a graph file's row count is at most the follower's own rows at its R, and its size at most that count times the largest row, and within the shard's memory. The receiver checks the header first.
- **Requests from followers** are checked by the leader: a count of at most 100,000, a first row below its row count, and a sequence number it has seen.
- **Checkpoints from the disk** are checked the same way, and by their checksums (DES-005).
- A wrong link can only cost recall: a walk returns only rows that count, scored on full vectors. A bound that fails therefore drops the batch or file and builds again, instead of using it.
- **Limits:** a walk has a limit on comparisons, and `ef` is at most 3,000, which the largest k at the highest effort needs. Memory for a search follows from `ef` and the number of rows, never from the request alone.
- **Waiting tasks:** at most 10,000 tasks wait on a node (proposed). A search that would add more gets `Overloaded` at once.
- Access checks and audit happen in `api`.

## Failure handling

| Failure | What the module does | What the caller sees |
|---|---|---|
| Damaged checkpoint | Ignores it; a follower asks the leader for the graph file, a leader inserts all rows | Nothing; searches prefer other replicas |
| Damaged or wrong link batch or graph file | Drops it and asks the leader for the batches or the file again; after 3 failures in a row it inserts its rows itself, as ADR-021 allows (proposed) | Nothing |
| A gap in link batches | Keeps its watermark, so the rows after it are scanned, and asks for the missing batches | Nothing |
| A call to the leader fails | Asks again after 1 s, doubling up to 30 s | Nothing; the tail is longer |
| Damaged vectors or records in `storage` | Ends the search | `Damaged`; `query` asks another replica |
| Deadline passes | Every task checks the time after each 1,000 comparisons (proposed) and stops | `DeadlinePassed` |
| The replica closes during a rebuild | The rebuild stops within 100 ms (proposed) and leaves nothing | Nothing |
| Inserting falls behind | The tail reaches its limit, and the leader holds writes (ADR-022) | Writes wait |
| A follower falls behind on batches | Its tail grows; it reports it, and `query` sends it searches last | Nothing |
| Memory runs out | As in Memory above | Slower searches, then `DiskFull` for puts, which `query` turns into `UNAVAILABLE` |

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

**Searching.** The trial walked one graph of 200,000 rows with 1,244 comparisons at `ef` 128, in 0.50 ms at p50 on full vectors. On codes a comparison costs 123 ns instead of 318 ns.

A graph ten times larger needs about a third more comparisons, so a walk costs about 0.2 ms (estimate). Scanning a full tail of 4,096 codes adds about 0.2 ms on one thread, or less in tasks.

**Loading.** Each row is inserted once, on the leader. The trial inserted 1,945 rows per second on each thread at 200,000 rows; at 2 million rows a third fewer is expected, which gives the 1,500.

A node with 16 cores and 14 index threads then builds about 21,000 rows per second for the shards it leads (estimate). Followers spend about 5 µs per row.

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
- (smari) Confirm the numbers for following the leader (proposed): batches each second, 1,000 rows or 2 MiB; 256 MiB of kept batches; a wait of 10 s; names in parts of 100,000; calls again after 1 s up to 30 s; three failures before a follower builds itself.
- (smari) Confirm checkpoints every 10 minutes and every 1 million inserts (proposed).
- (smari) Confirm the table of `ef` for each effort, and the rule for large k (proposed).
- (smari) Confirm the numbers for filters (proposed): the estimate of 11 × `ef` ÷ share, and the limit of 4 times that.
- (smari) Confirm the limits (proposed): 10,000 rows in an exact task, 10,000 waiting tasks, a check of the time each 1,000 comparisons, and 100 ms to stop a rebuild.
- (smari) Confirm 99.9% for the scale under manhattan, 10,000 records of one tie, and the performance budgets (proposed).
