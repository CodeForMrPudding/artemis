---
id: UX-001
type: ux
title: Query language and client API — interface specification
status: draft
owner: smari
created: 2026-12-15
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-011, REQ-013, REQ-016, REQ-017, REQ-019, REQ-021, REQ-022]
  designs: [PRD-001]
  test_specs: []
  guides: []
  changes: [CR-002]
---

## Users and goals

An **application developer** stores the embeddings their application produces and finds the nearest ones, sometimes within a metadata subset. They work from a client library or a shell, read errors in code, and decide from the response whether to retry.

The developer meets Artemis through two equivalent surfaces (REQ-007 AC5):

- **Statements:** one-line text in the query language, sent to a collection.
- **Structured requests:** the same operations as typed fields, sent through the client API (REQ-008).

The wire protocol that carries both (gRPC, HTTP+JSON or both) is an architecture decision planned in CR-002. This specification fixes the operations, fields, states and words, not the encoding. Operation names, field names, grammar additions and error codes in this document are proposed; once approved they are a stable contract.

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| F1 Create a collection | Developer with cluster administration needs a place for vectors of one dimension | Collection described with its settings, or creation refused with the reason | REQ-001 AC1, AC2, AC3, AC4, AC7, AC8, AC9; REQ-021 AC4 |
| F2 Put a record | Application has a key, vector and metadata | Write acknowledged durable, or rejected with the reason | REQ-002 AC1, AC2, AC4, AC5, AC6, AC7, AC8, AC10; REQ-022 AC1; REQ-019 AC2 |
| F3 Read by key | Application knows a key | Record returned with its consistency level, or not-found | REQ-003 AC1, AC2, AC3, AC4; REQ-013 AC1, AC4; REQ-022 AC1 |
| F4 Delete a record | Application removes a key | Delete acknowledged, also for an absent key | REQ-002 AC3, AC8, AC9, AC10 |
| F5 Search | Application has a query vector | Top-k results with scores, and the metric, mode and consistency named | REQ-004 AC1 to AC11; REQ-005 AC1 to AC6; REQ-013 AC2, AC3, AC4; REQ-021 AC4; REQ-022 AC2 |
| F6 Filtered search | Search limited to a metadata subset | Only matching records returned | REQ-006 AC1 to AC6; REQ-022 AC3 |
| F7 Write and send a statement | Developer types or builds a statement | Statement runs as its structured request, or fails with the offset of the error | REQ-007 AC1 to AC6; REQ-008 AC1, AC2, AC4, AC6 |
| F8 Handle an error and retry | Any request fails | Developer knows from `code` and `retryable` whether to fix the request or retry | REQ-008 AC3, AC5, AC7, AC8; REQ-002 AC9; REQ-011 AC5, AC6, AC7; REQ-019 AC1, AC3; REQ-016 AC1; REQ-017 AC1 |
| F9 List, describe and drop collections | Developer looks around or cleans up | Readable collections listed; collection described; collection gone | REQ-001 AC1, AC5, AC6, AC9; REQ-017 AC3 |

```mermaid
flowchart LR
    A[Send request] --> B{Valid credential?}
    B -- no --> E0[UNAUTHENTICATED: fix the credential]
    B -- yes --> P{Permitted?}
    P -- no --> E1[PERMISSION_DENIED: ask for access]
    P -- yes --> C{Valid request?}
    C -- no --> E2[Validation error: fix the request]
    C -- yes --> D{Capacity, quota and shards available before the deadline?}
    D -- no --> E3[OVERLOADED / RATE_LIMITED / UNAVAILABLE / TIMEOUT: retry]
    D -- yes --> S[Success]
```

## Query language

All statements run against one collection, named by the request that carries them, not in the statement text (proposed). This keeps the statement forms of `spec.md` section 4 and lets permissions apply per collection.

```ebnf
statement   = lookup | put | delete | search ;
lookup      = "GET" key ;
put         = "PUT" key vector [ metadata ] ;
delete      = "DELETE" key ;
search      = "GET" vector [ ":" metric ] [ "TOP" integer ] [ "WHERE" condition { "AND" condition } ]
              [ "EXACT" ] [ "WITH" option { "," option } ] ;      (* clauses in exactly this order *)
key         = string | hexbytes ;            (* UTF-8 text in double quotes, or raw bytes in hex *)
hexbytes    = "0x" hexdigit hexdigit { hexdigit hexdigit } ;
vector      = "[" number { "," number } "]" ;
metadata    = "{" [ string ":" string { "," string ":" string } ] "}" ;
condition   = field "=" string ;
field       = identifier | string ;          (* a quoted field allows any metadata name *)
identifier  = letter { letter | digit | "_" | "-" | "." } ;
metric      = "cosine" | "l2" | "dot" | "manhattan" ;
option      = "VECTOR" | "PAYLOAD" | "PARTIAL" | "BOUNDED" | "EFFORT" integer ;
integer     = digit { digit } ;              (* unsigned decimal *)
string      = '"' { character | escape } '"' ;  (* JSON string escapes *)
number      = JSON number ;                  (* decimal and exponent forms, e.g. -1.5e-3 *)
```

Examples:

```
GET "user-42"
PUT "user-42" [0.12, 0.98, -0.31] {"category": "shoes", "color": "red"}
DELETE 0x0a1b
GET [0.12, 0.98, -0.31] : cosine TOP 10 WHERE category = "shoes"
GET [0.12, 0.98, -0.31] TOP 5 WHERE "1st-tag" = "x" EXACT WITH VECTOR, PAYLOAD
GET [0.12, 0.98, -0.31] WITH BOUNDED, EFFORT 8
```

Rules:

- `GET` followed by a string or a hex key is a key lookup; followed by `[` it is a search (REQ-007 AC1). The spec's form `GET "[0.12, ...]"` is not used, because a quoted vector cannot be told apart from a quoted key (proposed; Open questions).
- Keywords, metric names and options are case-insensitive; keys, field names and values are case-sensitive (REQ-007 AC3). Reserved words: `GET`, `PUT`, `DELETE`, `TOP`, `WHERE`, `AND`, `EXACT`, `WITH`, `VECTOR`, `PAYLOAD`, `PARTIAL`, `BOUNDED`, `EFFORT` and the metric names; a field with one of these names is written quoted.
- Numbers in a vector are read as the nearest float32 value, ties to even (REQ-007 AC6). A number that is finite in decimal but overflows float32 is rejected with `NON_FINITE_COMPONENT`.
- `TOP` defaults to 10 (REQ-004 AC4). `EXACT` selects exact mode; without it the search is approximate (REQ-004 AC7, AC8). `WITH VECTOR` and `WITH PAYLOAD` add those to results (REQ-004 AC9, REQ-022 AC2). `WITH PARTIAL` accepts partial results (REQ-011 AC7). `WITH BOUNDED` selects bounded consistency (REQ-013 AC3). `WITH EFFORT n` sets the recall-versus-latency setting for this search (REQ-021 AC4).
- Statement text over 1 MiB is rejected before parsing (REQ-007 AC4). Payload bytes are set through structured requests only; statements have no payload literal (proposed).
- Every statement runs exactly as the structured request it maps to (REQ-007 AC5): the same checks, permissions, errors and response.

## Structured requests

Permissions are from REQ-017 AC1: `read`, `write` or `admin` on a collection, or `admin` on `cluster`. Collection `admin` includes `read` and `write` and lets the holder grant permissions on that collection (proposed). Creating and dropping collections need `cluster` admin (REQ-001 AC9).

| Operation | Needs | Request fields | Success response fields |
|---|---|---|---|
| `CreateCollection` | `cluster` admin | `name`, `dimension`, `metric`, `search_effort` (optional, 1 to 10, default 5), `index` (optional object; its fields are set by the v1 index decision, ADR-009; `{}` gives the defaults) | `name`, `dimension`, `metric`, `search_effort`, `index`, `record_count` |
| `DescribeCollection` | `read` on it | `name` | as `CreateCollection` |
| `ListCollections` | any valid credential | — | `collections[]`: `name`, `dimension`; only readable ones |
| `DropCollection` | `cluster` admin | `name` | — |
| `Put` | `write` | `collection`, `key`, `vector`, `metadata` (optional, default `{}`), `payload` (optional bytes) | — |
| `Get` | `read` | `collection`, `key` | `found`, `consistency`; when found: `key`, `vector`, `metadata`, `payload` |
| `Delete` | `write` | `collection`, `key` | — |
| `Search` | `read` | `collection`, `vector`, `metric` (optional), `k` (optional), `filter[]` of `{field, value}` (optional), `exact` (default false), `effort` (optional, 1 to 10), `include_vector`, `include_payload`, `allow_partial` (all default false), `consistency` (`strong` default, or `bounded`) | `results[]`: `key`, `score`, `metadata`, and `vector`, `payload` when asked; `metric`, `mode` (`approximate`, `exact`), `consistency`, `partial`, `missing_shards[]` |
| `Query` | as the mapped operation | `collection`, `statement` | the response of the operation the statement maps to |

Every request may carry `deadline_ms` (default 30000; REQ-008 AC5, AC6). Every response, success or error, carries `request_id` (REQ-008 AC2), which also appears in the node's logs for that request.

## Surfaces and states

Every operation is synchronous: the response arrives once the work is done, or at the deadline. No operation has an in-progress state the developer can observe, so "In progress" below says what the request waits for.

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `CreateCollection` | Not applicable: creates something | Waits until every node treats the collection as existing (REQ-001 AC8) | Content catalogue | The collection's description, `record_count: 0` |
| `DescribeCollection` | `record_count: 0` for a collection with no records | Waits for the read only | `COLLECTION_NOT_FOUND`, `PERMISSION_DENIED`, common errors | The description |
| `ListCollections` | `collections: []` when the caller can read none (REQ-017 AC3) | Waits for the read only | Common errors | Every readable collection once (REQ-001 AC5) |
| `DropCollection` | Dropping an absent collection fails with `COLLECTION_NOT_FOUND` (REQ-001 AC6) | Waits until every node treats the collection as absent | Content catalogue | Empty body; later requests on it fail with `COLLECTION_NOT_FOUND` |
| `Put` | Not applicable: writes a record | Waits until the write is durable and replicated (REQ-002 AC8); never partly acknowledged | Content catalogue; on `TIMEOUT`, `outcome_unknown: true` (the write may have applied; retrying is safe, REQ-002 AC9) | Empty body |
| `Delete` | Deleting an absent key succeeds and changes nothing (REQ-002 AC3) | As `Put` | As `Put` | Empty body |
| `Get` | `found: false` for an absent or deleted key; not an error (REQ-003 AC2) | Waits for the read only | Content catalogue | `found: true`, the record, `consistency` |
| `Search` | `results: []` when no record matches (REQ-006 AC4) | Waits for every shard it contacts, or for the deadline | Content catalogue; with `allow_partial`, missing shards give a success with `partial: true` and `missing_shards` | `results` most similar first, ties by key (REQ-004 AC6); `mode`, `metric`, `consistency` named |
| `Search` on a metric with no index | As `Search` | As `Search` | As `Search` | Success with `mode: exact` (REQ-005 AC6) |
| `Query` | As the mapped operation | As the mapped operation | `SYNTAX_ERROR` with offset, `STATEMENT_TOO_LARGE`, or the mapped operation's errors | As the mapped operation |

**Retrying collection operations.** `CreateCollection` and `DropCollection` that hit `TIMEOUT` carry `outcome_unknown: true`. A retry may then return `COLLECTION_EXISTS` or `COLLECTION_NOT_FOUND`; after a timed-out create or drop, those codes mean the first attempt succeeded.

## Content

Every error response has `code`, `message`, `retryable`, `request_id` and, where listed, extra fields (REQ-008 AC3). Messages state what happened and what to do. `{...}` marks a value filled in. The common errors, used by every operation here and in UX-002, are `UNAUTHENTICATED`, `PERMISSION_DENIED`, `INVALID_ARGUMENT`, `OVERLOADED`, `TIMEOUT` and `INTERNAL`.

| Code | Retryable | Message | Extra fields |
|---|---|---|---|
| `SYNTAX_ERROR` | no | Syntax error at offset {offset}: expected {expected}, found {found}. Fix the statement at that position. | `offset` |
| `STATEMENT_TOO_LARGE` | no | Statement is {size} bytes; the limit is 1 MiB. Split it into smaller statements. | |
| `REQUEST_TOO_LARGE` | no | Request is {size} bytes; the limit is 16 MiB. Send fewer or smaller records per request. | |
| `RESPONSE_TOO_LARGE` | no | The response would be {size} bytes; the limit is 64 MiB. Lower k, or leave out vectors and payloads. | |
| `INVALID_ARGUMENT` | no | Field '{field}' is invalid: {rule}. Fix the field and send the request again. | `field` |
| `COLLECTION_NOT_FOUND` | no | Collection '{name}' does not exist. Create it first, or check the name. | |
| `COLLECTION_EXISTS` | no | Collection '{name}' already exists. Use it, or drop it first. | |
| `INVALID_COLLECTION_NAME` | no | Collection name '{name}' is invalid: use 1 to 64 letters, digits, '_' or '-', starting with a letter. | |
| `INVALID_DIMENSION` | no | Dimension {dimension} is out of range; use 1 to 4096. | |
| `INVALID_KEY` | no | Key is {length} bytes; keys must be 1 to 1024 bytes. | |
| `DIMENSION_MISMATCH` | no | Vector has {actual} dimensions; collection '{name}' expects {expected}. Send a vector of {expected} components. | `actual`, `expected` |
| `NON_FINITE_COMPONENT` | no | Vector component {index} is {value}; every component must be a finite float32 number. Replace it. | `index` |
| `METADATA_TOO_LARGE` | no | One of: "Metadata has {count} fields; the limit is 64. Remove fields." / "Metadata field name '{name}' is {length} bytes; the limit is 128. Shorten it." / "Metadata value of field '{name}' is {length} bytes; the limit is 1024. Shorten it." | `limit` |
| `PAYLOAD_TOO_LARGE` | no | Payload is {size} bytes; the limit is 1 MiB. Store a smaller payload, or keep large content outside Artemis. | |
| `UNKNOWN_METRIC` | no | Unknown metric '{metric}'. Use one of: cosine, l2, dot, manhattan. | |
| `ZERO_VECTOR` | no | The query vector is all zeros, which has no direction under cosine. Use another vector or metric. | |
| `INVALID_TOP_K` | no | k is {k}; it must be 1 to 1000. Ask for fewer results. | |
| `UNAUTHENTICATED` | no | The request has no valid credential. Check the credential your client sends. | |
| `PERMISSION_DENIED` | no | Your credential cannot {operation} on '{target}'; it needs {permission}. Ask an operator for access. | `permission` |
| `RATE_LIMITED` | yes | Too many requests for this credential. Retry after {retry_after_ms} ms. | `retry_after_ms` |
| `REQUEST_QUOTA_EXCEEDED` | yes | This credential has used its daily request quota of {quota}. Retry after {retry_after_ms} ms, when it resets. | `retry_after_ms` |
| `STORAGE_QUOTA_EXCEEDED` | no | Collection '{name}' has reached its storage quota of {quota}. Delete records or ask an operator to raise it. | |
| `OVERLOADED` | yes | The node is too busy to take this request. Retry with backoff. | |
| `UNAVAILABLE` | yes | Shards {shards} cannot serve this request right now. Retry, or set allow_partial for searches. | `missing_shards` |
| `TIMEOUT` | yes | The request passed its deadline of {deadline_ms} ms. Retry it; retrying a put or delete is safe. | `outcome_unknown` (writes and collection operations) |
| `INTERNAL` | no | Artemis hit an internal error. Report request id {request_id} to your operator. | |

## Accessibility

- Every error has a machine-readable `code` and a `retryable` flag, so a program never parses `message`.
- Field names are stable `snake_case` and never change meaning between versions.
- Syntax errors give a character offset, so an editor or shell can point at the spot.
- No meaning is carried only by formatting, colour or a transport status; the response body always says it.
- Messages use plain words and name the limit or the fix.

## Open questions

- (smari) Collection named by the request, not the statement text (proposed). Or add `FROM <collection>` to statements?
- (smari) Search uses an unquoted vector, `GET [0.12, ...]`, instead of the spec's `GET "[0.12, ...]"` (proposed), so keys and vectors can be told apart. Confirm.
- (smari) Keys as quoted UTF-8 with an `0x` hex form for raw bytes (proposed); is the hex form needed?
- (smari) `EXACT`, `WITH ...` and `search_effort`/`effort` (1 to 10, default 5) are proposed additions. Confirm, or wait for ADR-009 to set index-specific knobs.
- (smari) Collection `admin` including `read`, `write` and granting on that collection is proposed.
- (smari) Confirm the error codes and messages; they become a stable contract once approved.
