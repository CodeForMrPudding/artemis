---
id: TST-002
type: test-spec
title: Queries — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-013, REQ-017, REQ-021, REQ-022]
  designs: [DES-002]
  ux: [UX-001]
  changes: [CR-002, CR-004, CR-006]
  tests: []
---

## Scope

The `query` module of DES-002: the statement parser, the checks of the plan, writes and key reads, searches over all shards with picking a replica, merging, kept views and `fetch`, partial results, the answer at the deadline, the size of the answer and the limits. Searching inside one shard is in TST-004; the client protocol in TST-001.

Each row of the answer tables of DES-002 is one case, so a wrong mapping of any answer fails a test.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC6 | U-14, U-22 |
| REQ-002 AC1 | F-1 |
| REQ-002 AC2 | F-1 |
| REQ-002 AC3 | F-1 |
| REQ-002 AC4 | U-5 |
| REQ-002 AC5 | U-5 |
| REQ-002 AC6 | U-5 |
| REQ-002 AC7 | U-5 |
| REQ-002 AC8 | U-9, F-1 |
| REQ-002 AC9 | U-11, F-2 |
| REQ-002 AC10 | U-14 |
| REQ-003 AC1 | F-1 |
| REQ-003 AC2 | F-1 |
| REQ-003 AC3 | U-14 |
| REQ-003 AC4 | U-9 |
| REQ-004 AC1 | U-16, F-3 |
| REQ-004 AC2 | F-3; the shard part in TST-004 U-1 |
| REQ-004 AC3 | U-5, U-6, U-19 |
| REQ-004 AC4 | U-5, U-6 |
| REQ-004 AC5 | U-5 |
| REQ-004 AC6 | U-16 |
| REQ-004 AC7 | F-3 |
| REQ-004 AC8 | F-3, F-5 |
| REQ-004 AC9 | U-17, U-19 |
| REQ-004 AC10 | U-16, F-3 |
| REQ-004 AC11 | U-19 |
| REQ-005 AC1 | U-5, F-3 |
| REQ-005 AC2 | F-3 |
| REQ-005 AC3 | U-5 |
| REQ-005 AC4 | U-5 |
| REQ-005 AC5 | Not tested here: TST-003 U-2 |
| REQ-005 AC6 | U-19, F-5 |
| REQ-006 AC1 | F-4 |
| REQ-006 AC2 | F-4 |
| REQ-006 AC3 | F-4, U-5 |
| REQ-006 AC4 | F-4 |
| REQ-006 AC5 | F-4 |
| REQ-006 AC6 | F-4; recall in TST-004 F-3 |
| REQ-007 AC1 | U-1 |
| REQ-007 AC2 | U-2 |
| REQ-007 AC3 | U-1 |
| REQ-007 AC4 | U-3, S-1 |
| REQ-007 AC5 | U-4 |
| REQ-007 AC6 | U-1 |
| REQ-008 AC5 | U-13, U-23 |
| REQ-008 AC7 | U-20 |
| REQ-008 AC8 | U-21, U-26, I-2 |
| REQ-009 AC8 | U-10, U-15c |
| REQ-010 AC5 | U-8 |
| REQ-010 AC6 | U-15a, U-28 |
| REQ-011 AC5 | U-10, U-13, I-2 |
| REQ-011 AC6 | U-18 |
| REQ-011 AC7 | U-18 |
| REQ-013 AC1 | U-9, I-1 |
| REQ-013 AC2 | U-28, I-1 |
| REQ-013 AC3 | U-28, I-1, U-31 |
| REQ-013 AC4 | U-9, U-19 |
| REQ-017 AC7 | U-22 |
| REQ-022 AC1 | U-5, F-1 |
| REQ-022 AC2 | U-17, U-19 |
| REQ-022 AC3 | F-4 |
| REQ-021 AC2 | U-29, P-5, P-6 |
| REQ-021 AC10 | U-31 |

## Unit

Unit cases run `query` against fake shard endpoints that give each answer on demand, and a simulated clock.

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Parser | Every rule of the EBNF of UX-001; keywords and metric names in any case; keys, fields and values with escapes; vector literals in decimal and exponent form | Each parses to its plan; keywords ignore case, keys and values do not; each number is the nearest float32, ties to even, never through float64 |
| U-2 | Syntax errors | Random statements from the grammar, each changed at random | `SYNTAX_ERROR` with the character offset and the kinds of token expected there |
| U-3 | Limits of the parser | A statement of exactly 1 MiB and of one byte more; a number, a `TOP` and an `EFFORT` of 100 and 101 characters; a huge exponent; a number that overflows float32; 64 and 65 conditions; filter names of 128 and 129 bytes and values of 1,024 and 1,025 bytes; allocated bytes counted | 1 MiB parses; a number of 100 characters parses, and a `TOP` or `EFFORT` of 100 characters gives `INVALID_TOP_K` or `INVALID_ARGUMENT` for `effort` when out of range; one more is `STATEMENT_TOO_LARGE` before parsing; 101 characters are a `SYNTAX_ERROR`; a huge exponent gives infinity or zero; overflow is `NON_FINITE_COMPONENT`; 65 conditions and the long name and value give `INVALID_ARGUMENT` for `filter`; allocation stays in proportion to the text: below 4 times the text plus 64 KiB, a figure TST-002 proposes |
| U-3a | Rules beyond the grammar | A field or `WITH` option given twice; `EFFORT` with `EXACT`; an error inside a string; a lone-surrogate escape; hex keys | `SYNTAX_ERROR` at the second; at the second; at the string's first character; at that escape; hex keys read as bytes. Offsets are counted in code points |
| U-4 | Same result both ways | Each kind of statement and its structured request, valid and with each error | The same plan, and the same code and fields for each error |
| U-5 | Checks of the plan | One case at each limit and one past it for each row of the table, in its order | The code, extra fields and message of UX-001 for each, such as the length and limit for `INVALID_KEY` and both lengths for `DIMENSION_MISMATCH`. The codes of the table: `INVALID_KEY`, `DIMENSION_MISMATCH`, `NON_FINITE_COMPONENT` with the first position, `METADATA_TOO_LARGE`, `PAYLOAD_TOO_LARGE`, `UNKNOWN_METRIC` listing the metrics, `INVALID_TOP_K` with the range, `INVALID_ARGUMENT` for `effort`, `consistency` and `filter`, `ZERO_VECTOR` |
| U-6 | Defaults | No metric, no k, no effort | The collection's default metric, k = 10, the collection's effort |
| U-7 | Order of checks | A request that breaks two checks | The error of the first in the table |
| U-8 | Routing of key operations | Puts, reads and deletes across splits | Each reaches only the shard that owns the key; the leader's node hashes again and refuses a hash outside the range |
| U-9 | Answers of a write or read: success, `NotLeader` | Success; a redirect; three redirects in a row | A read states `strong`; the request follows the redirect; after three it waits as for an unavailable shard |
| U-10 | Answers: `NotServing`, `NoMajority`, `Damaged`, `NotSent` | Each once, then success; each until the deadline | Waits from 10 ms doubling to 1 s and tries again; at the deadline `UNAVAILABLE` naming the shard |
| U-11 | Answers: `AnswerLost` | A write whose answer is lost, then success; then another error until the deadline | Sent again; a put or delete twice gives the same state; at the end `TIMEOUT` with `outcome_unknown: true`, never `UNAVAILABLE` |
| U-11a | The flag of a write: no answer | A write sent that gets no answer before the deadline | `TIMEOUT` with `outcome_unknown: true` |
| U-12 | Answers: `StaleEpoch` | With a newer epoch, an older one, and the same one during a split | Waits for the map and routes again; tries the leader again; waits with `awaitChange` |
| U-13 | The flag of a write | `OutcomeUnknown` at once; `AnswerLost` followed by each other error, also `DiskFull`, `QuotaExceeded` and `Overloaded`; the flag set and then the rule of a shard that keeps failing; `COLLECTION_NOT_FOUND` after the flag is set; reads and searches with the same answers | `TIMEOUT` with `outcome_unknown: true` in every write case but `COLLECTION_NOT_FOUND`, which stays; reads and searches never carry the flag |
| U-14 | Answers: `CollectionNotFound`, `DiskFull`, `QuotaExceeded`, `Overloaded` | Each from the map or the shard | `COLLECTION_NOT_FOUND`; `UNAVAILABLE` naming the shard; `STORAGE_QUOTA_EXCEEDED`; `OVERLOADED`, all at once |
| U-15 | ~~Searches over shards~~ | Retired by CR-004. See U-28 | — |
| U-15a | A shard answers `StaleEpoch` with a newer epoch | One shard was split while the search ran | Only the new halves of that range are asked; the answers of the other shards are kept |
| U-15b | A shard answers `StaleEpoch` with an older epoch | One replica is behind | Another replica of that shard is asked |
| U-15c | `NotServing`, `TooFarBehind`, `Damaged`, `Overloaded`, `NotSent`, `AnswerLost` | Each from one replica, counted at the fake endpoints | Another replica of the shard asked at once; then waits as for key operations |
| U-15d | `NoMajority` in a strong search | Every replica answers it | Tried again until the deadline, then `UNAVAILABLE` naming the shard |
| U-15e | `CollectionNotFound` from the map | The collection dropped during the search | `COLLECTION_NOT_FOUND` |
| U-16 | Merging | Many shards; many equal scores across shards; a tie past 10,000 inside one shard | Sorted by score, then key in ascending unsigned bytes; the same as one shard with all records, except the stated tie limit |
| U-17 | Kept views and `fetch` | `fetch` at 5 s − 1 ms and 5 s + 1 ms; views released after `fetch`, after a cancel and after a failure; 1,000 and 1,001 views on a node, 100 and 101 for one sender, also from concurrent searches; two nodes with the same search id; a restarted node reusing a search id | Served, then `Expired` and the search repeated once on that shard; the count of views back to 0 after each release; the 1,001st and 101st keep no view; views never shared between senders or across a restart |
| U-18 | Partial results | Shards that do not answer, with and without `allow_partial` | With it, `partial: true` and `missing_shards`; without it, the error naming those shards |
| U-19 | The answer | Every search | Names the metric, the mode, the consistency and whether it is partial; vectors and payloads only when asked |
| U-20 | Size of the answer | A final answer just under and just over 64 MiB; a replica whose answer is over 64 MiB; a `fetch` whose answer would pass 64 MiB | `RESPONSE_TOO_LARGE` with the size, before anything is fetched |
| U-21 | A shard that keeps failing | 3 failed attempts within 1 s; two within 1 s and a third after it; a success between failures; then one second later, and that attempt failing again; 3 failures at once; 1,000 and 1,001 requests waiting for one shard; attempts sent with 99 ms and 100 ms left | Answered at once for the next second only after 3 in a row within 1 s; a success resets the count; one attempt let through after the second, and a failure closes it again; the 1,001st ends at once; only the attempt with 99 ms does not count |
| U-22 | A collection dropped and made again | A put that waits while its collection is dropped and one of the same name is made | `COLLECTION_NOT_FOUND`; the new collection stays empty |
| U-23 | Errors at the deadline | Each last answer of the table of DES-002, without the flag; on a simulated clock, attempts with 6 ms and 4 ms left; the backoff near its cap; the time given to `transport` | The code of its row; `TIMEOUT` when no answer came. `query` stops 5 ms before the deadline: the 6 ms attempt is sent, the 4 ms one is not. Waits never pass 1 s. Each call gets only the time left |
| U-24 | A defence | A replica returns a hit whose hash lies outside its range | The hit is dropped and counted; the log names shard and replica, never the key |
| U-25 | Malformed answers | A replica's answer that does not decode; huge hit counts, key lengths and sizes in an answer, with allocated bytes counted | That replica counts as failed, as for `AnswerLost`; nothing allocated from the huge values |
| U-26 | Limits of the node | 500 and 501 searches under way for one collection; 1 GiB of shard answers held and one more; 10,000 open calls to other nodes and one more | The 501st search and the request past 1 GiB get `OVERLOADED` at once while other collections are served; the 10,001st call waits in `transport` |
| U-27 | `ShardEndpoint` checks | A request from a member and from a node that is not one; at the right epoch and at another | Only membership and the epoch are checked; the non-member is refused, the wrong epoch gets `StaleEpoch` |
| U-28 | Searches over shards | Every shard of the collection asked once; strong and bounded consistency; shards on this node and on two others | A strong search reaches only leaders; each other node gets one message naming its shards; a bounded search prefers the local replica, then the shortest tail, then fewest open searches |
| U-29 | Hedging | A leader slower than its hedge delay; the follower answers first, and the leader first; a second in which more than 10% would be hedged | The part goes to a whole follower after the delay; the first answer counts and the other is cancelled; the delay is the leader's p95 over 10 s and at least 0.5 ms; no more than 10% are hedged |
| U-30 | Records with the hits | Vectors or payloads asked for, with k times the largest record at 1 MiB and just above | At 1 MiB they come with the hits and no `fetch` follows; above it, `fetch` asks for the final k |
| U-31 | Replicas by failure domain | A bounded search with followers in the node's own domain and in others; a hedge with both; no follower in the node's domain | The node's own replica first, then its own domain, then the rules after; a hedge goes to its own domain when it can |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-002 AC1 to AC3, AC8; REQ-003 AC1, AC2; REQ-022 AC1 | On three nodes: put, replace, read, delete and read again, with payloads | The read gives exactly the last acknowledged put; not found after a delete, and for a key never put |
| F-2 | REQ-002 AC9 | Repeat each put and delete after a timeout | The same final state as once |
| F-3 | REQ-004 AC1, AC2, AC7, AC8, AC10; REQ-005 AC1, AC2 | Exact and approximate searches under each metric on a collection of one shard and the same records in several, also with fewer eligible records than k | Exact results equal a brute-force comparison and are the same for one or several shards; approximate ones meet REQ-021 AC1 |
| F-4 | REQ-006 AC1 to AC6; REQ-022 AC3 | Filtered searches with one to five conditions, an unknown field, values that differ in case, and a field equal to payload bytes | Only matching records; exact gives min(k, eligible); an unknown field gives an empty result; payloads never match |
| F-5 | REQ-005 AC6; REQ-004 AC8 | Search with a metric that has no index in the collection | `mode: exact` in the answer, with exact results |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `query`, `replication` and `cluster` on three nodes | Writes, reads and strong and bounded searches at each step of a split, during leader changes and with damaged replicas; recorded histories checked | No read misses an acknowledged write; bounded searches miss at most the last second; damaged data is never returned |
| I-2 | A dead shard | Two of three nodes of one shard stop while clients write to many collections | That shard answers as U-13 and U-23 say; other collections are not refused `OVERLOADED` |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Hostile statements | 1 MiB of digits; an exponent of a million digits; `TOP` with 101 digits; 80,000 conditions; lone surrogates; allocated bytes counted | Refused at once with the right code, within 20 ms; allocation below 4 times the text plus 64 KiB, as U-3 |
| S-2 | Client data in errors | Errors of every kind with marker bytes in keys, metadata and payloads | Errors name fields, sizes, offsets and kinds of token; no marker |
| S-3 | Collection id | A request checked for one collection id reaches a shard after the collection was made again under the same name | Refused; it never acts on the new collection |
| S-4 | Hash from another node | A sending node passes a wrong hash | The leader's node computes its own and refuses a key outside the range |

## Performance

Budgets of DES-002 (proposed), at p95.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Parsing a statement of 1 KiB in 20 µs; of 1 MiB in 20 ms (proposed) | Random valid statements | Within the budgets |
| P-2 | ~~Plan and merge of a search in 1 ms; merging 100 shards with k = 10 in 100 µs~~ | Retired by CR-004. See P-5 | — |
| P-3 | Routing a key operation in 10 µs | Puts at 5,000 per second | Within the budget |
| P-4 | ~~`fetch` of vectors and payloads adds one round trip, inside the 3 ms of ARCH-001 for the network~~ | Retired by CR-004. See P-6 | — |
| P-5 | Plan, send and merge of a search in 0.1 ms at p99; merging 100 shards with k = 10 in 100 µs | One search at a time on the reference cluster | Within the budgets |
| P-6 | Vectors and payloads that come with the hits add no round trip | Searches asking for vectors, k = 10, records of 3 KiB | Within the budget of P-5 |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-001 F5 Search, by statement and by structured request | Search with a metric, `TOP`, a filter and `effort`, both ways | The same results, with metric, mode and consistency named |
| UC-2 | UX-001 F2, F3 and F4 Put, get and delete by statement | Put a record by statement, read it by key, delete it, read again | The same record; then not found |

The other flows of UX-001 are in TST-001 and TST-014. The failure row "the node that took the request stops" is tested in TST-014 I-1, where a node is killed while clients write through it.

## Test data and environments

- Fake shard endpoints and a simulated clock for the unit cases; three nodes in one test process for F- and I- cases; the reference cluster for the budgets.
- Statements generated from the grammar with fixed seeds.
- Random records; no real data and no secrets.
