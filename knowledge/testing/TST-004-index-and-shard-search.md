---
id: TST-004
type: test-spec
title: Index and search inside a shard — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-004, REQ-005, REQ-006, REQ-008, REQ-009, REQ-011, REQ-012, REQ-013, REQ-015, REQ-021]
  designs: [DES-004]
  decisions: [ADR-021, ADR-022]
  ux: [UX-001]
  changes: [CR-002, CR-004, CR-005]
  tests: []
---

## Scope

The `index` module of DES-004: the live graph of each shard (ADR-021), inserting right after apply with its tail (ADR-022), following the leader's link batches, rebuilding, checkpoints, opening a replica, `ShardSearcher` with filters and effort, and the checks of data from other nodes and from disk. `tools/index-trial/IndexTrial.java` is the trial these cases grow from.

Merging results of several shards is in TST-002; distances themselves are in TST-003; carrying batches between nodes is in TST-007 and TST-010.

CR-004 replaced the graphs per segment. Cases about them are struck through and keep their ids; new cases start at U-24.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-004 AC1 | U-1, U-33, F-1 |
| REQ-004 AC2 | U-1, F-1 |
| REQ-004 AC6 | U-2, U-3 |
| REQ-004 AC7 | U-1 |
| REQ-004 AC8 | F-2, F-4, U-25 |
| REQ-004 AC9 | U-4; the vector on request is in TST-002 U-19 |
| REQ-004 AC10 | U-1, for one shard; across shards in TST-002 U-16 |
| REQ-004 AC11 | U-5 |
| REQ-005 AC4 | U-6; the all-zero query is refused in TST-002 U-5 |
| REQ-005 AC6 | U-5 |
| REQ-008 AC5 | I-4 |
| REQ-006 AC1 | U-7, F-3 |
| REQ-006 AC2 | U-7 |
| REQ-006 AC3 | U-7 |
| REQ-006 AC4 | U-7 |
| REQ-006 AC5 | U-7 |
| REQ-006 AC6 | F-3 |
| REQ-009 AC3 | U-26, U-30, S-4, U-47, U-40 |
| REQ-011 AC9 | U-35, U-36, I-6, I-8, U-40, U-43, U-44, U-48 |
| REQ-012 AC5 | I-6, for writes; latency during rebalancing in TST-008 F-2 |
| REQ-013 AC2 | U-8, U-34, I-5, F-5, U-43, U-44, U-45, U-46, U-49, U-50, U-51, U-52, U-53, U-54 |
| REQ-015 AC1 | U-28 |
| REQ-021 AC1 | F-2, U-25 |
| REQ-021 AC2 | P-5, P-11 |
| REQ-021 AC3 | P-8, I-7 |
| REQ-021 AC4 | F-2 |
| REQ-021 AC5 | P-5; across the cluster in TST-014 |
| REQ-021 AC6 | P-8, P-9, U-29; across the cluster in TST-014 |
| REQ-021 AC7 | F-5, P-6, U-29 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ShardSearcher.search`, exact | Against a plain loop over all records: k below and above the number of records that count; rows in the graph, in the tail, deleted and replaced | The true top k, in order; all records that count when there are fewer |
| U-2 | Ties | Many equal scores at the k-th place and at the end of a task | Equal scores ordered by key; no tie cut off by a task |
| U-3 | Ties past the limit | More than 10,000 records tied at the k-th place | Cut by row number before keys are compared, as DES-004 says |
| U-4 | `read` | The hit of a search; a record whose bytes are damaged | The checked record of DES-013, the one that was scored, with its metadata; `Damaged` for the damaged one |
| U-5 | Mode | Exact on request; a metric that is not the collection's default; every other search | `exact`, `exact`, `approximate`, also when all rows were scanned |
| U-6 | Vectors of zeros | Stored vectors of zeros under each metric | Never returned under cosine, and never in a cosine graph; returned under the others |
| U-7 | Filters | Against a plain loop: shares from 0.01% to 100%, one to five conditions, rows of one region, a field that does not exist, values that differ only in case; rows in the graph and in the tail | Only matching records, ordered as without filter; exact search returns min(k, records that count); an unknown field gives an empty result, not an error |
| U-8 | Records that change | Search while records are put, replaced, deleted and split | Each record visible in the view is found by an exact search, and no other |
| U-9 | Effort | Each effort from 1 to 10; large k | `ef` as the table of DES-004, and at least `k × (1 + effort ÷ 5)` |
| U-10 | Walk or scan | Filtered searches around the estimate of `11 × ef ÷ share`, and walks that reach the limit | The choice and the limit of DES-004; when a walk stops, the scan answers |
| U-11 | ~~Building~~ | Retired by CR-004: graphs are no longer built per segment. See U-24 | — |
| U-11a | Large magnitudes | A stored vector whose magnitude is too large for float32 | The code holds the largest float32; the score uses the exact magnitude |
| U-12 | ~~Graphs after merges~~ | Retired by CR-004. See U-25 | — |
| U-13 | ~~`IndexBuilder.check`~~ | Retired by CR-004. See U-26 | — |
| U-14 | ~~Memory and limits~~ | Retired by CR-004. See U-27 | — |
| U-15 | ~~`waiting`~~ | Retired by CR-004. See U-28 | — |
| U-16 | Deadline and closing | A deadline that passes in a scan and in a walk; a replica closed during a rebuild | `DeadlinePassed` within 1,000 comparisons; the rebuild stops within 100 ms and leaves nothing |
| U-17 | ~~Holding back~~ | Retired by CR-004. See U-29 | — |
| U-18 | ~~Damage and read errors under a running search~~ | Retired by CR-004. See U-30 | — |
| U-19 | ~~A build that fails~~ | Retired by CR-004: no build per segment | — |
| U-20 | ~~Building on several threads~~ | Retired by CR-004. See U-31 | — |
| U-21 | ~~Order of jobs~~ | Retired by CR-004: no build jobs | — |
| U-22 | ~~Replicas behind on graphs~~ | Retired by CR-004. See U-32 | — |
| U-23 | ~~Parts of a shard~~ | Retired by CR-004. See U-33 | — |
| U-24 | `Inserter` | Rows inserted in the order of apply; the random top level from the shard id and the row's position; links chosen by the published HNSW rule on codes | The same graph from the same rows and seeds; every row reachable from the entry row |
| U-25 | Rebuild | 20% of the rows gone; just after a split; a dot-product row with a magnitude above L; manhattan with a new scale; searches during the swap | A new graph from the rows that count, numbered in the order of their old numbers; recall within 0.01 of a graph built from nothing; searches that hold the old graph finish on it, and `status` reports it held; the new name table holds no row gone before R; the old graph's memory, key table and name table return after the last |
| U-26 | Checks of link batches, graph files and checkpoints | One input refused for each check of DES-004 Security: a row at or above the count, a count above its slots, a level above the row's top level, a link to a row never named, a key over 1,024 bytes, a batch over 2 MiB, a graph file larger than its row count allows, a bad checksum; a valid input at its largest sizes | `CorruptRecordException` for each broken one, before memory is taken from it; the valid one is accepted |
| U-27 | Memory | Codes and links fit but full vectors do not; codes do not fit either; `ef` at 3,000; 10,000 waiting tasks | Full vectors read through the block cache and `status` names the shard; the shard reported full, and puts to it refused with `DiskFull`; no more memory than DES-004 allows; the next search gets `Overloaded` |
| U-28 | `status` and metrics | Tail, memory, gone share and vectors on disk, as inserts, rebuilds and memory change | Equal to the true values; `artemis_index_tail_rows` and `artemis_index_memory_bytes` follow (DES-011) |
| U-29 | The tail limit | Writes faster than inserts, on the leader | The tail stops at 4,096 rows; `replication` holds new writes until it is below; every row of the tail is found by searches meanwhile; `artemis_writes_held_seconds` records the waits |
| U-30 | Damage under a running search | Damage the vectors or records in `storage` while searches run; a read that fails with an I/O error; a damaged checkpoint at start | Damaged vectors or records: `Damaged`, and nothing from them is returned. A failed read: `IOException`. A damaged checkpoint: ignored, as U-36 says |
| U-31 | Walks during inserts | Many walks while 1 to 14 threads insert, over many seeds | No walk returns a row that does not count; no link list is read half-written; no deadlock; recall within 0.01 of inserts on one thread |
| U-32 | A follower behind | A follower that misses batches | Its tail grows and `status` reports it; `query` sends it searches last (TST-002 U-28) |
| U-33 | Graph and tail together | Searches on rows only in the graph, only in the tail, and in both | Both are searched as DES-004 says; every score from full vectors |
| U-34 | Which rows count | Views at many positions while keys are put, replaced and deleted | A row counts exactly when it was added at or before P and made gone after it; a replaced key shows exactly one version at every P |
| U-35 | `LinkFollower` | Batches in order, lost, repeated, reordered, and of an older term; a batch for rows not yet applied, applied within 10 s and after it; a table built from `rowNames` in parts | The follower's graph equals the leader's after the batches; old-term batches dropped; a batch waits for its rows, and after 10 s is dropped and names are asked again |
| U-36 | `open` | A replica with a sound checkpoint; with a checkpoint that names keys since replaced or deleted; with none; with a damaged one; on a leader and on a follower | Rows from `storage`; links from the checkpoint by key; a replaced key keeps its old links and scores on its new vector; a follower without a usable checkpoint asks for the graph file; a leader inserts all rows |
| U-37 | Checkpoints | Every 10 minutes and every 1 million inserts; a crash at each step of writing one | Written to a new file, synced and renamed; a crash leaves the old checkpoint or none, never a part |
| U-38 | Split | A split of a shard with a graph | Both halves start from the parent's graph; the other half's rows never count; each half's leader rebuilds |
| U-39 | Rows in memory | Pieces of 64 MiB filled and added; codes made on two replicas from the same puts | A row never moves once written; the codes are equal byte for byte |
| U-40 | A follower that keeps failing | Three link batches or graph files refused in a row | The follower builds its graph itself from its rows, and reports it |
| U-41 | A rebuild without room | A rebuild is due while less than a fifth of the index memory is free | It waits, `artemis_index_jobs_waiting` shows it, and it starts once memory is free |
| U-42 | Making link batches | Inserts at 100, 1,000 and 10,000 rows per second; rows with long keys and many changed lists | A batch at least once a second, at most 1,000 rows and 2 MiB; sequence numbers from 1 in each term; each names its first row, last row and the end of the batch before; 64 MiB of batches kept |
| U-43 | A gap in batches | One batch lost between two that arrive; then a gap older than the kept batches | The later batch is not applied; the follower's watermark stays, so the rows of the lost batch are scanned and found; it asks `batchesFrom`, and after `NotKept` the graph file |
| U-44 | Naming rows | A key replaced while a batch naming its old row is in flight; a version gone before the follower opened; a follower that restarted and asks for names; a leader that restarted, with rows made by `open` on the leader only, on the follower only, and on both at different opening positions; a key replaced twice between the two openings; a follower that has applied past a name's position S and replaced the key since; a batch whose last position S is the put that replaced a key; a name with no gone position against follower rows gone before S and at S; a follower opened after S, with two rows of the key after S and a key rewritten while the name waits; a batch of another generation; a name that would match two rows | Each leader row maps to the follower row of the same key whose known stretch overlaps it, gone or not; names are matched only once the follower has applied S, and judged as of S; a version replaced after S matches the old row, never the new one, and the batch is not refused; a row gone at S never matches the row that starts at S; a row that starts after S is not matched; a name that matched never waits; a waiting name is settled by the first answer sent at or after the follower's opening position, and a new term asks for no graph file for it; a name gone at or before S settles at once; searches during the wait stay exact: a follower row without links, below the watermark, is on the list of unlinked rows and found by the scan; links to a row the follower never had are left out; a batch of another generation is dropped; a name that matches two rows refuses the batch; no link lands on the wrong row |
| U-45 | The watermark | Inserts on many threads that finish out of order; walks during them | W moves past a row only when every row below is done; every row from W on is scanned; a row found by the walk and the scan counts once |
| U-46 | Changes during a rebuild | Puts, replacements and deletes between R and the swap; searches that read the graph pointer and P around the swap | Deleted and replaced rows are gone in the new graph too; a search that sees the new graph has P at or after R and finds every row that counts; the new key table and filter lists match the rows |
| U-47 | A checkpoint during inserts | Write a checkpoint while 14 threads insert; then `open` from it | Every link list in the file is whole; links to rows the file does not name are dropped; rows the file names come first, and W starts after them |
| U-48 | A call to the leader that keeps failing | `rowNames`, `batchesFrom` and `graphFile` fail again and again, then succeed; a call that hangs past 10 s; an outage of 10 minutes while puts go on | Asked again after 1 s, 2 s, 4 s and on, up to 30 s; a hanging call counts as failed at 10 s; no error reaches a caller; the tail grows and searches find every row of it, each ending by its deadline; the follower reports its tail; it catches up once a call succeeds |
| U-49 | A view older than a rebuild | A view opened at P below R, used for a search after the swap; then closed | The search uses the old graph and finds every row that counts at P; the old graph's memory returns only after that view is closed |
| U-50 | No memory for a row | Memory for the index cannot be had while rows are applied | `status` reports it; the shard's searches use exact search over `storage` and leave no record out, until the index is rebuilt |
| U-51 | Arena users | Each user of DES-004's table holding the old graph when a rebuild swaps; each holding the current graph when the shard leaves the node; a view opened at P below R before the swap and first searched after the old graph's other users are gone; a view whose P is taken before a swap and whose count after it; a rebuild that fails, and one whose shard leaves the node; forced in a test, the old graph's last other user gone between a view's read of the list and its compare-and-set; a view opened again across a `Split` | Each finishes normally. The arena closes only after the last of them, on the background thread, and its memory returns; `status` shows it waiting meanwhile. The early view searches the old graph and finds every row that counts at its P. The late view opens again past R and finds every row. A failed or abandoned rebuild's arena closes. The forced view skips the graph at 0, opens again and finds every row. The view across a `Split` gets `StaleEpoch` and `query` routes again |
| U-52 | Count race | 16 threads taking and giving counts while swaps and removals of the shard run, 1 million times, on x86 and on ARM. Each arena starts with a mark of its own in every piece, which a reader checks after each read | No count is taken at 0; no read of a closed arena; every mark read is that of the arena counted; each arena closes once, after its last user. Until CI has ARM, the case runs on x86 and the ARM run is reported as not done |
| U-53 | A close that fails | A close made to throw | Logged; counted by `status`; tried again after 1 s; the memory counts as used until it closes |
| U-54 | A read after a close | A read of a closed arena, forced in a test | An internal error and a log line, never bytes (ADR-004) |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-004 AC1, AC2 | Search a shard with fewer and with more records than k | Up to k results with key and score, most similar first |
| F-2 | REQ-004 AC8; REQ-021 AC1, AC4 | Each reference data set at each effort, for each metric | Under cosine, recall@10 at least 0.95 at the default effort. For every metric, mean recall does not fall as effort rises; the other metrics' recall is reported |
| F-3 | REQ-006 AC1, AC6 | Each reference data set with filters that keep 50%, 20%, 10% and 5%, and rows of one region | Recall against an exact filtered search meets REQ-021 AC1 |
| F-4 | REQ-004 AC8 | `dot` and `manhattan` on data whose magnitudes differ by a factor of 100, and with single very large components | Recall@10 measured and reported. smari set no target for these metrics in v1 (CR-002, 2026-12-18) |
| F-5 | REQ-013 AC2; REQ-021 AC7 | Load 90% of a data set, then search while the rest is put, with the tail at its limit | Every record acknowledged before a search began can be found by an exact search, and approximate recall@10 stays at 0.95 or more |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | ~~`index`, `storage` and `math`~~ | Retired by CR-004. See I-5 | — |
| I-2 | ~~`index` and snapshots~~ | Retired by CR-004: snapshots carry no graphs. See I-6 | — |
| I-3 | ~~Steady load~~ | Retired by CR-004. See I-7 | — |
| I-4 | Many equal vectors | One million identical vectors, and a query equal to them | The answer comes within the deadline, or `DeadlinePassed` when the deadline is too short (REQ-008 AC5) |
| I-5 | `storage` calls `applied` | Searches at each position while entries are applied, flushed and compacted | `applied` runs before the position is published, so a search at P finds every row added at or before P |
| I-6 | `index` and `replication` | Link batches, `rowNames` and graph files between a leader and two followers, with a copying replica | Each follower's graph equals the leader's; the copying replica never slows writes |
| I-7 | Steady load | 5,000 puts per second for 30 minutes on one leader | The tail stays under its limit; held writes are reported |
| I-8 | A new leader | The leader stops while inserting; a follower takes over | The new leader's graph is the old one's as of the last batch; it inserts its tail; the other follower asks it for names and catches up |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | ~~Files from other nodes~~ | Retired by CR-004. See S-4 | — |
| S-2 | Memory from a request | The largest k at the highest effort; many filter conditions | Memory follows `ef` and the number of rows, never the request alone |
| S-3 | Data in logs | Searches, inserts and rebuilds with marker bytes in keys, fields, values and vectors | Logs name shard and file, never a key, field, value or vector |
| S-4 | Data from other nodes and from disk | Flip bytes in link batches, `rowNames` answers, graph files and checkpoints; each count and row number at its largest valid value and past it; allocated bytes counted as in TST-013 S-3 | Valid values accepted; others refused before use, and before memory is taken from them |

## Performance

Budgets of DES-004 (proposed), on the reference cluster, one shard of 2 million rows of 768 dimensions. CR-004 retired P-1 to P-4, which measured graphs per segment.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | ~~12 ms at p95~~ | Retired by CR-004. See P-5 | — |
| P-2 | ~~25 ms at p95 with 200,000 rows without a graph~~ | Retired by CR-004. See P-6 | — |
| P-3 | ~~Exact search: 100 ms at p95~~ | Retired by CR-004. See P-7 | — |
| P-4 | ~~Building: 12,500 rows per second on 8 threads~~ | Retired by CR-004. See P-8 | — |
| P-5 | Approximate search at effort 5, a full tail of 4,096 rows: 1.0 ms at p99 | One search at a time, then as many at once as give the most answers per second | Within the budget; searches per second per core reported |
| P-6 | The same while the node loads at half the rate of REQ-021 AC6: 3 ms at p99 | One search at a time during the load | Within the budget |
| P-7 | Exact search: 60 ms at p95, using all cores | 10 searches per second | Within the budget |
| P-8 | Inserting on the leader: 1,500 rows per second for each index thread | 14 index threads, no searches; then with the searches of P-6 | Within the budget |
| P-9 | Applying link batches on a follower: 5 µs per row | The batches of P-8 | Within the budget |
| P-10 | `open` with a sound checkpoint: 30 s | A shard of 2 million rows | Within the budget |
| P-11 | Closing an arena: searches within 0.05 ms more at p99 (proposed) | On Linux, a node's search threads; arenas of 64 MiB every 30 ms (`tools/arena-trial`), and one of 8 GiB with the node's full number of threads | Within the budget, for each |

## Use cases

Not applicable: searching one shard is a step of the search flow F5 of UX-001, which TST-002 and TST-014 test from end to end.

## Test data and environments

- Artificial data from fixed seeds, as in the trial, and the reference data sets of REQ-021 for F-2, F-3, F-5 and the performance cases.
- The reference cluster of REQ-021.
- No real data and no secrets.
