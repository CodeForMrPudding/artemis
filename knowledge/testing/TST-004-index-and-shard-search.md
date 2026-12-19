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
  ux: [UX-001]
  changes: [CR-002, CR-004]
  tests: []
---

## Scope

The `index` module of DES-004: `ShardSearcher` on a view of one shard, filters, effort, and `IndexBuilder` with codes, filter lists, graphs and the checks of files from other nodes. `tools/index-trial/IndexTrial.java` is the trial these cases grow from.

Merging results of several shards is in TST-002; distances themselves are in TST-003.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-004 AC1 | U-1, U-23, F-1 |
| REQ-004 AC2 | U-1, F-1 |
| REQ-004 AC6 | U-2, U-3 |
| REQ-004 AC7 | U-1 |
| REQ-004 AC8 | F-2, F-4, U-12 |
| REQ-004 AC9 | U-4; the vector on request is in TST-002 U-19 |
| REQ-004 AC10 | U-1, for segments of one shard; across shards in TST-002 U-16 |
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
| REQ-009 AC3 | U-13, U-18, S-1 |
| REQ-011 AC9 | U-13, I-2 |
| REQ-012 AC5 | I-2, for writes; latency during rebalancing in TST-008 F-2 |
| REQ-013 AC2 | U-8 |
| REQ-015 AC1 | U-15 |
| REQ-021 AC1 | F-2, U-12 |
| REQ-021 AC2 | P-1, P-2 |
| REQ-021 AC3 | P-4, I-3 |
| REQ-021 AC4 | F-2 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ShardSearcher.search`, exact | Against a plain loop over all records: k below and above the number of eligible records; the same records in 1 to 8 segments and memtables | The true top k, in order; all eligible records when there are fewer |
| U-2 | Ties | Many equal scores at the k-th place and at the end of a task | Equal scores ordered by key; no tie cut off by a task |
| U-3 | Ties past the limit | More than 10,000 records tied at the k-th place | Cut by row number before keys are read, as DES-004 step 5 says |
| U-4 | `read` | The hit of a search; a record whose bytes are damaged | The checked record of DES-013, the one that was scored, with its metadata; `Damaged` for the damaged one |
| U-5 | Mode | Exact on request; a metric that is not the collection's default; every other search | `exact`, `exact`, `approximate`, also when all parts were scanned |
| U-6 | Vectors of zeros | Stored vectors of zeros under each metric | Never returned under cosine, and never in a cosine graph; returned under the others |
| U-7 | Filters | Against a plain loop: shares from 0.01% to 100%, one to five conditions, rows of one region, a field that does not exist, values that differ only in case; memtables and segments without filter lists | Only matching records, ordered as without filter; exact search returns min(k, eligible); an unknown field gives an empty result, not an error |
| U-8 | Records that change | Search while records are written, flushed, compacted and split | Each visible record is found by an exact search, and no other |
| U-9 | Effort | Each effort from 1 to 10; large k | `ef` as the table of DES-004, and at least `k × (1 + effort ÷ 5)` |
| U-10 | Walk or scan | Filtered searches around the estimate of `11 × ef ÷ share`, and walks that reach the limit | The choice and the limit of DES-004; when a walk stops, the scan answers |
| U-11 | Building | Codes and filter lists at once; a graph after a flush that waits for a merge, and after 60 s alone; after a compaction with 0%, 30% and 31% of rows gone; manhattan; dot with a larger magnitude | Published in the order of DES-004; built from an old graph or from nothing as it says |
| U-11a | Large magnitudes | A stored vector whose magnitude is too large for float32 | `codes` holds the largest float32; the score uses the exact magnitude |
| U-12 | Graphs after merges | Ten merges in a row with up to 30% of the rows gone | Recall stays within 0.01 of a graph built from nothing |
| U-13 | `IndexBuilder.check` | One file refused for each check of DES-004, also a link to a row that is not on its level; a valid file at its largest sizes | `CorruptRecordException` for each broken one; the valid one is accepted |
| U-14 | Memory and limits | A segment larger than the memory for building; `ef` at 3,000; 10,000 waiting tasks | Several graphs, each walked with the full `ef`; no more memory than DES-004 allows; the next search gets `Overloaded` |
| U-15 | `waiting` | Rows without a graph and jobs in the queue, as builds start and end | Equal to the true counts; `artemis_index_rows_without_graph` and `artemis_index_jobs_waiting` follow (DES-011) |
| U-16 | Deadline and closing | A deadline that passes in a scan and in a walk; a replica closed during a build | `DeadlinePassed` within 1,000 comparisons; the build stops within 100 ms and leaves nothing |
| U-17 | Holding back | More than 200,000 and 400,000 visible rows without a graph | `mayCompact` refuses jobs whose segments all have graphs; the leader slows writes above 400,000 |
| U-18 | Damage and read errors under a running search | Damage `codes`, `filters`, `graph`, `vectors` and `records` of a segment while searches run; a read that fails with an I/O error | Damaged index files: `storage` drops them, the search scans that segment, the caller sees nothing. Damaged vectors or records: `Damaged`, and nothing from the damaged data is returned. A failed read: `IOException` |
| U-19 | A build that fails | `build` fails, with a simulated clock | Repeated after 1 minute; searches scan the segment meanwhile |
| U-20 | Building on several threads | Builds with 1 and 8 threads over many seeds, while searches run and the graph is published | Every graph passes `check`; no link lost; no deadlock; recall within 0.01 of a build on one thread |
| U-21 | Order of jobs | Jobs of different sizes; one that waited 10 minutes | One job at a time using all build threads; smaller jobs first; the one that waited 10 minutes goes before the others |
| U-22 | Replicas behind on graphs | Many rows without a graph on one replica | `waiting` rises, and `query` prefers other replicas (TST-002 U-15) |
| U-23 | Parts of a shard | Approximate search on memtables, on segments with codes but no graph, on segments without codes, and on segments with a graph | Each part searched as the table of DES-004 says; every score from full vectors |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-004 AC1, AC2 | Search a shard with fewer and with more records than k | Up to k results with key and score, most similar first |
| F-2 | REQ-004 AC8; REQ-021 AC1, AC4 | The reference data set at each effort, for each metric | Under cosine, recall@10 at least 0.95 at the default effort. For every metric, mean recall does not fall as effort rises; the other metrics' recall is reported |
| F-3 | REQ-006 AC1, AC6 | The reference data set with filters that keep 50%, 20%, 10% and 5%, and rows of one region | Recall against an exact filtered search meets REQ-021 AC1 |
| F-4 | REQ-004 AC8 | `dot` and `manhattan` on data whose magnitudes differ by a factor of 100, and with single very large components | Recall@10 measured and reported. smari set no target for these metrics in v1 (CR-002, 2026-12-18) |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `index`, `storage` and `math` | Builds called by `storage` for each new segment; searches on views during flush and compaction | Files published as DES-004 says; searches use the files that exist |
| I-2 | `index` and snapshots (DES-005) | Graphs and filter lists that come with a snapshot | Checked, not built again; the copying replica never slows writes |
| I-3 | Steady load | 5,000 puts per second for 30 minutes | Rows without a graph stay below 200,000 (ADR-017) |
| I-4 | Many equal vectors | One million identical vectors, and a query equal to them | The answer comes within the deadline, or `DeadlinePassed` when the deadline is too short (REQ-008 AC5) |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Files from other nodes | Flip bytes in `codes`, `filters` and `graph`; each size field at its largest valid value and past it: rows, list lengths, levels, the entry row, the range; allocated bytes counted as in TST-013 S-3 | Valid values accepted; others refused before use, and before memory is taken from them |
| S-2 | Memory from a request | The largest k at the highest effort; many filter conditions | Memory follows `ef` and the number of rows, never the request alone |
| S-3 | Data in logs | Searches and builds with marker bytes in fields, values and vectors | Logs name shard, segment and file, never a field, value or vector |

## Performance

Budgets of DES-004 (proposed), on the reference cluster, one shard of 1 million rows of 768 dimensions.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Approximate search at effort 5, all rows in graphs, memtables full: 12 ms at p95 | 100 searches per second | Within the budget |
| P-2 | The same with 200,000 rows without a graph: 25 ms at p95 | The same | Within the budget |
| P-3 | Exact search: 100 ms at p95, using all cores | 10 searches per second | Within the budget |
| P-4 | Building: 12,500 rows per second on 8 threads under load | 5,000 puts per second | Within the budget, on the virtual machine and in a native image |

## Use cases

Not applicable: searching one shard is a step of the search flow F5 of UX-001, which TST-002 and TST-014 test from end to end.

## Test data and environments

- Artificial data from fixed seeds, as in the trial, and the reference data set of REQ-021 for F-2, F-3 and the performance cases.
- The reference cluster of REQ-021.
- No real data and no secrets.
