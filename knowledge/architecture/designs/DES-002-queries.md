---
id: DES-002
type: design
title: Queries
status: approved
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-013, REQ-017, REQ-022]
  ux: [UX-001]
  decisions: [ADR-010, ADR-011, ADR-017, ADR-022, ADR-023]
  designs: [ARCH-001, DES-001, DES-003, DES-004, DES-006, DES-007, DES-010, DES-011, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-002]
  changes: [CR-002, CR-004, CR-006]
  code: []
  tests: []
---

## Purpose

The `query` module turns a statement or structured request into a plan, sends it to the right shards, and merges their answers. It does not compare vectors, encode records or read disks; `index`, `replication` and `storage` do.

| Criteria | Part of this design |
|---|---|
| REQ-007 AC1 to AC6 | Statements |
| REQ-002 AC1 to AC10; REQ-003 AC1 to AC4; REQ-022 AC1 | Writes and key reads |
| REQ-004 AC1 to AC11; REQ-005 AC1 to AC6; REQ-006 AC1 to AC6; REQ-022 AC2, AC3 | Checks of the plan, Searches |
| REQ-011 AC5 to AC7; REQ-009 AC8 | Errors at the deadline, Partial results |
| REQ-013 AC1 to AC4 | Searches: picking a replica |
| REQ-008 AC5, AC7, AC8 | Deadlines, Size of the answer, Limits |
| REQ-010 AC5, AC6 | Routing (DES-006) |
| REQ-017 AC7 | The collection id |

`api` has already checked, in the order of UX-001: credential, limits, size of the request, collection and permission (DES-001). It also gives the request a deadline, 30 s when the client sets none (REQ-008 AC6).

## Design

### Parts

```mermaid
flowchart LR
    A[api] --> P[Parser]
    A --> V[Plan]
    P --> V
    V --> K[Key operations]
    V --> S[Search fan-out]
    K -- transport --> E[ShardEndpoint on the leader's node]
    E --> R[replication]
    S -- transport --> E2[ShardEndpoint on a replica's node]
    E2 --> R
    S --> M[Merge]
    V -. ShardMap .-> C[cluster]
```

| Part | Job |
|---|---|
| `Parser` | Turns statement text into a plan, or a syntax error with its offset |
| `Plan` | One form for both kinds of request (REQ-007 AC5): what to do, on which collection, with which options. It checks the request |
| `KeyOperations` | Puts, deletes and key reads on one shard |
| `SearchFanOut` | Sends a search to every shard, repeats what fails, and merges |
| `ShardEndpoint` | On the receiving node: takes a write, read or search for a replica of that node and calls `replication` |

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `parse` | Statement, up to 1 MiB | A plan | `SyntaxError` with offset, expected tokens and the kind of token found |
| `run` | Plan, collection id, caller, deadline | The response of UX-001 | The codes of UX-001, as the tables below say |
| `ShardEndpoint.write` | Shard, epoch, key, vector, metadata, payload or delete, deadline | Position | The errors of DES-007 `write` |
| `ShardEndpoint.read` | Shard, epoch, key, deadline | Record or not-found | The errors of DES-007 `read` |
| `ShardEndpoint.search` | Shard, epoch, search plan, consistency, search id, deadline | Up to k hits with key, score (float64, DES-003), metadata, and the sizes of vector and payload | The errors of DES-007 `search`; `ResponseTooLarge` with the size |
| `ShardEndpoint.fetch` | Search id, keys | Vectors and payloads of those hits, from the same view | `Expired`, `ResponseTooLarge`, the errors of DES-007 `read` |

The errors are expected outcomes, so they are checked exceptions, as in DES-007.

### The collection id

`api` passes the id of the collection whose permission it checked. The plan, the shard map and every repeat use only that id (DES-006). If the collection is dropped while the request waits, the map no longer has the id, and the request ends with `COLLECTION_NOT_FOUND`. A new collection with the same name has another id, so a repeat can never write into it (REQ-017 AC7).

### Statements

The grammar is the EBNF of UX-001. The parser reads it from left to right, one token ahead, in a parser written for it; no parser generator is used.

| Part | Rule |
|---|---|
| Size | Text over 1 MiB is refused before parsing (REQ-007 AC4). `api` checks this |
| Offsets | Counted in Unicode code points from 0 (UX-001). An error inside a string points at its first character |
| Keywords, metric names, options | Compared without case (REQ-007 AC3) |
| Strings | JSON strings of RFC 8259, with all escapes. An escape that gives a lone surrogate is a syntax error at that escape |
| Numbers | JSON numbers of at most 100 characters (UX-001). A vector component is read from its text to the nearest float32, ties to even (REQ-007 AC6), never through a float64 first, which could round twice. The exponent is clamped, so a huge one gives infinity or zero |
| Integers | `TOP` and `EFFORT` take at most 100 characters, read with a ceiling: a value above any limit gives the range error (`INVALID_TOP_K`, `INVALID_ARGUMENT`) |
| Keys | A string gives its UTF-8 bytes; `0x` gives the bytes that the hex digits encode |
| Repeats | A metadata field or a `WITH` option given twice is a syntax error at the second (UX-001). So is `EFFORT` with `EXACT` |
| Conditions | At most 64 after `WHERE` (UX-001) |

A syntax error gives `SYNTAX_ERROR` with the offset of the token where parsing failed (REQ-007 AC2). It names the tokens that would have been accepted there, and the kind of token found, never its text.

The parser takes memory in proportion to the statement only, and never recurses, because the grammar has no nesting. A statement of 1 MiB parses in under 20 ms (proposed).

### Checks of the plan

In this order, after the checks of `api`:

| Check | Error |
|---|---|
| Key of 1 to 1,024 bytes | `INVALID_KEY` |
| Vector of the collection's dimension | `DIMENSION_MISMATCH` |
| Finite components | `NON_FINITE_COMPONENT`, with the first position |
| Metadata and payload within their limits | `METADATA_TOO_LARGE`, `PAYLOAD_TOO_LARGE` |
| A known metric; none means the collection's default (REQ-004 AC3) | `UNKNOWN_METRIC` |
| k from 1 to 1,000; none means 10 (REQ-004 AC4) | `INVALID_TOP_K` |
| Effort from 1 to 10, and not with `exact` | `INVALID_ARGUMENT` for `effort` |
| `consistency` is `strong` or `bounded` | `INVALID_ARGUMENT` for `consistency` |
| Filter: at most 64 conditions, names of at most 128 bytes, values of at most 1,024 bytes (UX-001) | `INVALID_ARGUMENT` for `filter`, in statements too, so both forms give the same error (REQ-007 AC5) |
| A query vector that is not all zeros under cosine | `ZERO_VECTOR` |

For statements, the parser has already given `SYNTAX_ERROR` where UX-001 says so. The value types of DES-013 check the same limits again.

### Writes and key reads

1. The node hashes the key and finds its shard (DES-006).
2. It sends the request to that shard's last known leader, through `transport` (DES-010). A request for a replica on this node is called directly.
3. **On the leader's node,** `ShardEndpoint` hashes the key again and checks that the hash lies in the shard's range. It calls `replication.write` with hash, key, vector, metadata and payload; `replication` encodes the entry with `storage` (DES-013). A read calls `replication.read`.
4. The answer goes back to the client.

| Answer | What `query` does |
|---|---|
| Success | Answers; a read states `strong` (REQ-013 AC4) |
| `NotLeader` with a leader | Sends to that leader. After 3 redirects in a row it waits as below (proposed) |
| `StaleEpoch` with a newer epoch | Waits for the map (DES-006 `awaitChange`), then routes again |
| `StaleEpoch` with an older epoch | That replica is behind; waits as below and tries the leader again |
| `StaleEpoch` with the same epoch | The leader has appended `Split` and refuses the moving half (DES-007); waits with `awaitChange` |
| `NotServing`, `NoMajority`, `Damaged`, `NotSent` | Waits 10 ms, doubling up to 1 s (proposed), looks the shard up again, and tries again |
| `AnswerLost` | A write may have entered the log. It is sent again as above; a put or delete twice gives the same state (REQ-002 AC9) |
| `DiskFull`, `QuotaExceeded`, `Overloaded` | Answers at once: `UNAVAILABLE` naming the shard, `STORAGE_QUOTA_EXCEEDED`, `OVERLOADED` |
| `OutcomeUnknown` | Answers at once: `TIMEOUT` with `outcome_unknown: true` |
| `CollectionNotFound` from the map | Answers `COLLECTION_NOT_FOUND` (REQ-001 AC6) |

A key read meets damage only on the leader, because only the leader serves it (DES-007). It is answered after the leadership has moved to a whole replica, or ends as `UNAVAILABLE` (REQ-009 AC8).

### Errors at the deadline

`query` stops 5 ms before the deadline (DES-010), so that its answer arrives in time.

**A write keeps one flag for the whole request.** It is set as soon as any attempt ends with `AnswerLost` or `OutcomeUnknown`, or is sent and gets no answer. From then on, every end of the request other than success answers `TIMEOUT` with `outcome_unknown: true` (UX-001). That holds at the deadline, for the rule of a shard that keeps failing, and after a later error. Only `COLLECTION_NOT_FOUND` stays as it is, because the record could not be read anyway.

Without the flag, and for reads and searches, the answer follows the last thing the node knows of the shard:

| Last answer of the shard | Code for the client |
|---|---|
| `NotServing`, `NoMajority`, `Damaged`, `NotSent`, `DiskFull`, `NotLeader`, `StaleEpoch`, `TooFarBehind`, `Expired`, a malformed answer, `DeadlinePassed` from `awaitChange` or a replica, and `Refused`, `NotMember`, `OldStart`, `BadStart` or `WrongCluster` from `transport` | `UNAVAILABLE`, naming the shard in `missing_shards` (REQ-011 AC5) |
| `Overloaded` | `OVERLOADED` |
| `QuotaExceeded` | `STORAGE_QUOTA_EXCEEDED` |
| `ResponseTooLarge` | `RESPONSE_TOO_LARGE` |
| No answer yet | `TIMEOUT` (REQ-008 AC5) |

### Searches

1. The node finds all shards of the collection (DES-006) and picks one replica of each (below).
2. It groups the shards by the node of the picked replica. Each other node gets one message with the search plan, a search id, k, the filter, the options and its shards. Shards on this node are searched directly, at the same time.
3. Each replica checks its right to serve and the epoch at its read position (DES-007). It searches its view (DES-004), and returns its best k by score and then key. Each hit has key, score and metadata (REQ-004 AC9).
4. The node merges as below.
5. If the request asked for vectors or payloads, they usually come with the hits. Each shard sends them for its own hits when their sizes together are at most 256 KiB (proposed); it knows them after its search. Otherwise it sends only the sizes, and the node fetches the missing ones for the final k (`fetch`). It asks the shards that found them. Each replica keeps its view for this, so the fetched record is the one that was scored.

**Kept views.** The key of a kept view is the sending node's member number, its start number and the search id. Two searches therefore never share one. A view is released after `fetch`, when the search is cancelled or fails, or after 5 s (proposed). A node keeps at most 1,000 such views, and at most 100 for one sending node (proposed); beyond that a search keeps none, and its `fetch` gets `Expired`. A search whose `fetch` gets `Expired` is repeated once on that shard, and then ends by the rules of "Errors at the deadline".

**Picking a replica:**

| Consistency | Replica |
|---|---|
| `strong` (default) | The shard's leader, which answers under its lease (ADR-023). A whole follower only as a hedge, or when the leader fails; it confirms a read position with the leader (DES-007) |
| `bounded` | Any whole replica. It decides itself whether its read position is younger than 1 s, and asks the leader otherwise (REQ-013 AC3; DES-007) |

For a bounded search, and among followers, the node prefers the replica on its own node. Next it prefers one in its own failure domain, such as its zone (`artemis.cluster.failure-domain`), since a hop between zones costs more (ARCH-001). Then it prefers the one with the shortest tail of rows not yet in its graph, from the readiness table (ADR-022). Last, it takes the one with the fewest of its searches still open.

**Hedging.** When a leader has not answered a strong search after the hedge delay, the node sends the same shard's part to a whole follower on another node, preferring one in its own failure domain. The first answer counts, and the other is cancelled. The delay is the p95 of that leader's answers over the last 10 s, and at least 0.5 ms (proposed). At most 10% of a node's searches are hedged in any second (proposed), so a slow cluster is not loaded twice.

**When a shard fails:**

| Answer | What `query` does |
|---|---|
| `StaleEpoch` with a newer epoch, because the shard was split | Waits for the map, and sends the search to the shards that now cover that range. Answers of other shards stay valid, because each was correct when it was made |
| `StaleEpoch` with an older epoch | That replica is behind; tries another |
| `NotServing`, `TooFarBehind`, `Damaged`, `Overloaded`, `NotSent`, `AnswerLost` | Tries another replica of the shard at once, then waits as for key operations |
| `NoMajority`, for strong search | As above, until the deadline |
| `CollectionNotFound` from the map | Answers `COLLECTION_NOT_FOUND` |

**A shard that keeps failing.** The node counts, for each shard, the attempts that failed: `NotSent`, `AnswerLost`, `NotServing`, `NoMajority`, `Damaged`, or no answer in time. After 3 in a row without a success, within 1 s (proposed), it answers for that shard at once for the next second. Then it lets one attempt through. A request then ends by the rules of "Errors at the deadline". A search gets `UNAVAILABLE` naming the shard, or a partial result.

In addition, at most 1,000 requests of one node may wait for one shard (proposed). Further ones end at once in the same way. A dead shard therefore cannot fill the node's limit of DES-001. Attempts with less than 100 ms left when they were sent (proposed) do not count, so tiny deadlines cannot trip the rule.

**Partial results** (REQ-011 AC6, AC7): with `allow_partial`, shards that have not answered before the deadline go into `missing_shards`, and the answer has `partial: true`. Without it, the search fails by the rules of "Errors at the deadline", naming those shards.

**A defence:** a hit whose hash lies outside the range of the shard that was asked is dropped. The node logs the shard, the replica and a count, never the key. DES-007 prevents such hits, so one points to an error in Artemis.

**Merging:** all hits are sorted by score, best first, and by key in ascending unsigned byte order when scores are equal (REQ-004 AC6). The first k remain. Each shard returned its own first k in that order, so the result equals that of one shard with all records (REQ-004 AC10). The one exception is DES-004's limit on one tie of more than 10,000 records inside a shard, which is cut by row number.

**The answer** names the metric, the mode (`exact` when the request asked for it, or the metric has no index), the consistency, and whether it is partial (REQ-004 AC3, AC11; REQ-005 AC6; REQ-013 AC4). Vectors and payloads are included only when asked for (REQ-004 AC9, REQ-022 AC2).

### Size of the answer

Each replica answers at most 64 MiB (DES-010); a replica whose answer would be larger answers `ResponseTooLarge` with the size. Every hit carries the sizes of its vector and payload. After the merge the node therefore knows the size of the final answer before it fetches anything. When it would pass 64 MiB, the request fails with `RESPONSE_TOO_LARGE`, naming its size (REQ-008 AC7).

### Deadlines

The deadline that `api` gives is a time on the node's steady clock. Every call to another node gets what is left (DES-010). The rules of "Errors at the deadline" decide the answer.

### Limits

| Limit on one node (proposed) | What happens beyond it |
|---|---|
| The requests and bodies of DES-001, which owns those limits; and 1 GiB of shard answers held for merging | New requests get `OVERLOADED` at once (REQ-008 AC8) |
| 1,000 requests waiting for one shard | See "A shard that keeps failing" |
| 500 searches under way for one collection | New searches of that collection get `OVERLOADED` |
| 10,000 calls to other nodes that are open | New calls wait in `transport` until their deadline; the limits above keep their number bounded |

## Constraints

- ARCH-001: `query` uses `cluster` for the shard map, `replication` and `transport`. It does not use `storage`; `replication` encodes entries. The search inside a replica runs on the search threads of `index` (DES-004).
- UX-001 for grammar, fields, errors and messages; ADR-010 for gRPC.
- DES-006, DES-007, DES-004 and DES-013.
- STD-003 for code.

## Security

- **Input:** statements and requests are client input. `api` checks their size before parsing. The parser takes memory in proportion to the text, limits every number and integer to 100 characters, and refuses invalid strings.
- **Access:** `api` checks credential and permission before `query` sees a request, and passes the collection id it checked. Nodes trust each other's requests (ADR-011), so a `ShardEndpoint` checks only membership and the epoch.
- **Hash:** the leader's node computes the hash itself and does not take it from the sending node (DES-013).
- **Errors** name fields, sizes, offsets and kinds of token, never key bytes, metadata or payload (UX-001).

## Failure handling

The tables above say what each answer causes. In addition:

| Failure | What happens | What the caller sees |
|---|---|---|
| The node that took the request stops | The client loses the connection | The client library's error; a write's outcome is unknown (ADR-010) |
| A replica returns a malformed answer | That replica counts as failed for this request. The node logs the shard and the replica | As for `AnswerLost` |
| A split while a search waits | The halves are searched instead | Nothing, or a little more time |
| A replica's view expires before `fetch` | The search is repeated once on that shard | A little more time, or the code of "Errors at the deadline" |

## Performance

| What | Budget at p95 (all proposed) |
|---|---|
| Parsing a statement of 1 KiB | 20 µs |
| `query`'s own work for a search: plan, send and merge (ARCH-001) | 0.1 ms at p99 |
| Routing a key operation | 10 µs |
| Merging the answers of 100 shards with k = 10 | 100 µs |
| Fetching vectors and payloads for the final k | None when they come with the hits; otherwise one more round trip, outside the budget of REQ-021 AC2 |

## Testing

| What | Criteria | How |
|---|---|---|
| Grammar | REQ-007 AC1 to AC4, AC6 | Every rule of the EBNF, case, escapes, 1 MiB, lone surrogates; random statements from the grammar that parse, and random changes that do not, with the offset checked |
| Hostile statements | REQ-007 AC4; ARCH-001 Security | 1 MiB of digits, exponents of a million digits, `TOP` with 50 digits, 80,000 conditions: refused at once, with the right code, and within the parsing budget |
| Same result both ways | REQ-007 AC5 | Each statement against its structured request, including errors |
| Checks | REQ-002 AC4 to AC7; REQ-004 AC3 to AC5; REQ-005 AC3, AC4; REQ-022 AC1 | One case at each limit and one past it, for each code of the table |
| Writes and reads | REQ-002 AC1 to AC3, AC8 to AC10; REQ-003 AC1 to AC4; REQ-013 AC1 | Leader changes, splits and dropped collections at each step; a connection that breaks after a write was sent ends with `outcome_unknown`, also when later attempts fail otherwise; repeats never write twice; `StaleEpoch` with the same epoch during a split |
| A dead shard | REQ-008 AC8; REQ-011 AC5 | Two of three nodes of a shard stop while clients write to many collections: other collections are not refused |
| Kept views | REQ-004 AC9 | `fetch` after expiry, after the limit of views, and two nodes with the same search id |
| A collection dropped and made again | REQ-017 AC7; REQ-001 AC6 | A put that waits while its collection is dropped and a new one of the same name is made: `COLLECTION_NOT_FOUND`, and the new one stays empty |
| Searches | REQ-004 AC1 to AC11; REQ-006 AC1 to AC6; REQ-013 AC2 to AC4 | Many shards, many equal scores across shards, strong and bounded searches at each step of a split, damaged replicas |
| Leaders and hedging | REQ-013 AC2; REQ-021 AC2 | Strong searches reach only leaders; a slow leader is hedged after the delay and the first answer wins; the 10% limit holds; one message per node |
| Partial results and errors | REQ-011 AC5 to AC7; REQ-009 AC8 | Stop shards, with and without `allow_partial`; the answer at the deadline follows its table |
| Size and overload | REQ-008 AC5, AC7, AC8 | An answer just over 64 MiB; requests beyond each limit; a shard without a majority under load does not fill the node |

## Open questions

- (smari) Confirm the limits on statements (proposed): numbers and integers of at most 100 characters, and at most 64 conditions with names and values as metadata allows. They are new in UX-001.
- (smari) Confirm the other numbers (proposed): 20 ms for 1 MiB of text, 3 redirects, and waits of 10 ms up to 1 s.
- (smari) Confirm also (proposed): 5 s and 1,000 views, 3 failures in 1 s, 1,000 requests for one shard, the limits on one node, and the budgets.
- (smari) Confirm hedging and answers with the hits (proposed): a delay of the leader's p95 and at least 0.5 ms, at most 10% of searches hedged, and records sent with the hits up to 256 KiB for each shard.
