---
id: DES-002
type: design
title: Queries
status: draft
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-013, REQ-022]
  ux: [UX-001]
  decisions: [ADR-010, ADR-011, ADR-017]
  designs: [ARCH-001, DES-004, DES-006, DES-007, DES-010, DES-013]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

The `query` module turns a statement or structured request into a plan, sends it to the right shards, and merges their answers. It also builds the entry of a write on the leader's node. It does not compare vectors or read disks; `index`, `replication` and `storage` do.

| Criteria | Part of this design |
|---|---|
| REQ-007 AC1 to AC6 | Statements |
| REQ-002 AC1 to AC10; REQ-003 AC1 to AC4; REQ-022 AC1 | Writes and key reads |
| REQ-004 AC1 to AC11; REQ-005 AC1 to AC6; REQ-006 AC1 to AC6; REQ-022 AC2, AC3 | Searches |
| REQ-011 AC5 to AC7; REQ-009 AC8 | Errors and retries, Partial results |
| REQ-013 AC1 to AC4 | Consistency |
| REQ-008 AC5, AC7 | Deadlines, Size of the answer |
| REQ-010 AC5, AC6 | Routing (DES-006) |

`api` has already checked, in the order of UX-001: credential, limits, size of the request, collection and permission (DES-001). `query` checks the rest of the request.

## Design

### Parts

```mermaid
flowchart LR
    A[api] --> P[Parser]
    A --> V[Plan]
    P --> V
    V --> K[Key operations]
    V --> S[Search fan-out]
    K -- transport --> L[Leader's node: entry builder]
    L --> R[replication]
    S -- transport --> SR[Replica: shard search]
    SR --> R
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
| `parse` | Statement, up to 1 MiB | A plan | `SyntaxError` with offset, expected and found |
| `run` | Plan, caller, deadline | The response of UX-001 | The codes of UX-001, as the tables below say |
| `ShardEndpoint.write` | Shard, epoch, key, record or delete, deadline | Position | The errors of DES-007 `write` |
| `ShardEndpoint.read` | Shard, epoch, key, deadline | Record or not-found | The errors of DES-007 `read` |
| `ShardEndpoint.search` | Shard, epoch, search plan, consistency, deadline | Up to k hits with their records, and ties | The errors of DES-007 `search` |

The errors are expected outcomes, so they are checked exceptions, as in DES-007.

### Statements

The grammar is the EBNF of UX-001. The parser reads it from left to right, one token ahead, in a parser written for it; no parser generator is used.

| Part | Rule |
|---|---|
| Size | Text over 1 MiB is refused before parsing (REQ-007 AC4). `api` checks this |
| Offsets | Counted in Unicode code points from 0 (UX-001) |
| Keywords, metric names, options | Compared without case (REQ-007 AC3) |
| Strings | JSON strings of RFC 8259, with all escapes. Invalid UTF-8 or a lone surrogate is a syntax error |
| Numbers | JSON numbers. A vector component is read straight from its text to the nearest float32, ties to even (REQ-007 AC6). It is never read as a float64 first, which could round twice |
| Keys | A string gives its UTF-8 bytes; `0x` gives the bytes of the hex digits |
| Repeats | A metadata field or a `WITH` option given twice is a syntax error at the second (UX-001) |

A syntax error gives `SYNTAX_ERROR` with the offset of the token where parsing failed (REQ-007 AC2). It also names the tokens that would have been accepted there, and the token found.

Parsing allocates objects on the heap for one statement only. A statement of 1 MiB parses in under 20 ms (proposed).

### Checks of the plan

In this order, after the checks of `api`:

1. Key: 1 to 1,024 bytes (`INVALID_KEY`).
2. Vector: the collection's dimension (`DIMENSION_MISMATCH`), and finite components (`NON_FINITE_COMPONENT`, with the first position).
3. Metadata and payload limits (`METADATA_TOO_LARGE`, `PAYLOAD_TOO_LARGE`).
4. Search: a known metric (`UNKNOWN_METRIC`), k from 1 to 1,000 (`INVALID_TOP_K`), effort from 1 to 10 and not with `EXACT`, and a query vector that is not all zeros under cosine (`ZERO_VECTOR`).

The value types of DES-013 check the same limits again. These checks come first so that the client gets the codes of UX-001.

### Writes and key reads

1. The node hashes the key and finds its shard (DES-006).
2. It sends the request to that shard's last known leader, through `transport` (DES-010). A request for a replica on this node is called directly.
3. **On the leader's node,** `ShardEndpoint` hashes the key again, encodes the entry (DES-013), checks that its `order` is in the shard's range, and calls `replication.write`. A read calls `replication.read`.
4. The answer goes back to the client.

| Answer from the shard | What `query` does | What the client sees at the end |
|---|---|---|
| Success | Answers | Success; a read states `strong` (REQ-013 AC4) |
| `NotLeader` with a leader | Sends to that leader | — |
| `StaleEpoch` | Waits until the map is newer (DES-006 `awaitNewer`), then routes again | — |
| `NotServing`, `NoMajority`, `Damaged`, `Unreachable` | Waits 10 ms, doubling up to 1 s (proposed), and tries again, also another replica for a read | `UNAVAILABLE` naming the shard, at the deadline (REQ-011 AC5; REQ-009 AC8) |
| `DiskFull` | Answers | `UNAVAILABLE` naming the shard |
| `QuotaExceeded`, `Overloaded` | Answers | `STORAGE_QUOTA_EXCEEDED`, `OVERLOADED` |
| `OutcomeUnknown`, or the deadline passes after a write was sent | Answers | `TIMEOUT` with `outcome_unknown: true` (UX-001) |

A write is sent again only after an answer that says it did not enter the log: `NotLeader`, `StaleEpoch`, `NotServing`, `NoMajority` before the log, `DiskFull`, or no connection. Sending the same put or delete twice gives the same state anyway (REQ-002 AC9).

### Searches

1. The node finds all shards of the collection (DES-006) and picks one replica of each.
2. It sends each the search plan, with k, the filter and the options.
3. Each replica checks its right to serve and the read position (DES-007), searches its view (DES-004), and returns its best k with their records. It adds every record that ties with its k-th score.
4. The node merges as below and answers.

**Picking a replica:**

| Consistency | Replica |
|---|---|
| `strong` (default) | Any whole replica. It confirms a read position with its leader (DES-007) |
| `bounded` | Any whole replica with a read position younger than 1 s (REQ-013 AC3) |

Among those, the node prefers the replica on its own node. Next it prefers the one with the fewest rows without a graph in the readiness table (ADR-017). Last, it takes the one with the fewest of its searches still open.

**When a shard fails:**

| Answer | What `query` does |
|---|---|
| `StaleEpoch`, because the shard was split | Waits until the map is newer, and sends the search to the shards that now cover that range. Answers of other shards stay valid, because each was correct when it was made |
| `NotServing`, `TooFarBehind`, `Damaged`, `Unreachable` | Tries another replica of the shard at once, then waits as for key operations |
| `NoMajority`, for strong search | As above, until the deadline |
| Deadline passes | Stops waiting for that shard |

**Partial results** (REQ-011 AC6, AC7): with `allow_partial`, shards that have not answered by the deadline go into `missing_shards`, and the answer has `partial: true`. Without it, the search fails with `UNAVAILABLE` or `TIMEOUT`, naming those shards.

**Merging:** all hits are sorted by score, best first, and by key in ascending unsigned byte order when scores are equal (REQ-004 AC6). The first k remain. Each shard returned every tie at its own k-th place, so the result equals that of one shard with all records (REQ-004 AC10).

**The answer** names the metric, the mode (`exact` when the request asked for it, or the metric has no index), the consistency, and whether it is partial (REQ-004 AC3, AC11; REQ-005 AC6; REQ-013 AC4). Vectors and payloads are included only when asked for (REQ-004 AC9, REQ-022 AC2).

### Size of the answer

Each replica answers at most 64 MiB (DES-010). When the merged answer would pass 64 MiB, the request fails with `RESPONSE_TOO_LARGE`, naming its size (REQ-008 AC7). The node merges answers as they arrive and keeps only the best k with their ties. It therefore holds little more than one answer and the result.

### Deadlines

The request's `deadline_ms` (UX-001) is turned into a time on the node's steady clock when the request arrives. Every call to another node gets what is left (DES-010). When it has passed, the node answers `TIMEOUT` (REQ-008 AC5).

### Limits on one node

| Limit (proposed) | What happens beyond it |
|---|---|
| 1,000 searches that wait for shards | New searches get `OVERLOADED` (REQ-008 AC8) |
| 10,000 calls to other nodes that are open | New calls wait in `transport` until their deadline |

## Constraints

- ARCH-001: `query` uses `cluster` for the shard map, `replication` and `transport`. The search inside a replica runs on the search threads of `index` (DES-004).
- UX-001 for grammar, fields, errors and messages; ADR-010 for gRPC.
- DES-006, DES-007, DES-004 and DES-013.
- STD-003 for code.

## Security

- **Input:** statements and requests are client input. Sizes are checked by `api` before parsing, and the parser never takes more memory than a fixed multiple of the text. Strings are checked for valid UTF-8.
- **Access:** `api` checks credential and permission before `query` sees a request. Nodes trust each other's requests (ADR-011), so a `ShardEndpoint` checks only membership and the epoch.
- **Hash:** the leader's node computes the hash itself and does not take it from the sending node (DES-013).
- **Errors** name fields, sizes and offsets, never key bytes, metadata or payload (UX-001).

## Failure handling

The tables above say what each answer of a shard causes. In addition:

| Failure | What happens | What the caller sees |
|---|---|---|
| The node that took the request stops | The client loses the connection | The client library's error; a write's outcome is unknown (ADR-010) |
| A replica returns a malformed answer | That replica counts as failed for this request, and the node logs it | As for `Unreachable` |
| A split while a search waits | The halves are searched instead | Nothing, or a little more time |

## Performance

| What | Budget at p95 (all proposed) |
|---|---|
| Parsing a statement of 1 KiB | 20 µs |
| `query`'s own work for a search: plan and merge (ARCH-001) | 1 ms |
| Routing a key operation | 10 µs |
| Merging the answers of 100 shards with k = 10 | 100 µs |

## Testing

| What | Criteria | How |
|---|---|---|
| Grammar | REQ-007 AC1 to AC4, AC6 | Every rule of the EBNF, case, escapes, 1 MiB, invalid UTF-8; random statements from the grammar that parse, and random changes that do not, with the offset checked |
| Same result both ways | REQ-007 AC5 | Each statement against its structured request, including errors |
| Checks | REQ-002 AC4 to AC7; REQ-004 AC4, AC5; REQ-005 AC3, AC4; REQ-022 AC1 | One case at each limit and one past it |
| Writes and reads | REQ-002 AC1 to AC3, AC8 to AC10; REQ-003 AC1 to AC4; REQ-013 AC1 | Leader changes, splits and dropped collections at each step; a write that times out says `outcome_unknown` |
| Searches | REQ-004 AC1 to AC11; REQ-006 AC1 to AC6; REQ-013 AC2 to AC4 | Many shards, ties across shards, a split during the search, damaged replicas, both consistencies |
| Partial results and errors | REQ-011 AC5 to AC7; REQ-009 AC8 | Stop shards, with and without `allow_partial` |
| Size and overload | REQ-008 AC5, AC7, AC8 | An answer just over 64 MiB; 1,001 waiting searches |

## Open questions

- (smari) Confirm the numbers (proposed): 20 ms for 1 MiB of text, waits of 10 ms up to 1 s, 1,000 waiting searches and 10,000 open calls, and the budgets.
