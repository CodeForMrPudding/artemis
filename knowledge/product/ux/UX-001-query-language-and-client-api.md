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

The wire protocol that carries both (gRPC, HTTP+JSON or both) is an architecture decision planned in CR-002. This specification fixes the operations, fields, states and words, not the encoding.

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| F1 Create a collection | Developer needs a place for vectors of one dimension | Collection described with its settings, or creation refused with the reason | REQ-001 AC1, AC2, AC3, AC4, AC7, AC8 |
| F2 Put a record | Application has a key, vector and metadata | Write acknowledged durable, or rejected with the reason | REQ-002 AC1, AC2, AC4, AC5, AC6, AC7, AC8; REQ-022 AC1 |
| F3 Read by key | Application knows a key | Record returned, or not-found | REQ-003 AC1, AC2, AC3, AC4 |
| F4 Delete a record | Application removes a key | Delete acknowledged | REQ-002 AC3, AC9 |
| F5 Search | Application has a query vector | Top-k results with scores, metric, mode and consistency named | REQ-004 AC1 to AC10; REQ-005 AC1 to AC6; REQ-013 AC2, AC3, AC4; REQ-021 AC4; REQ-022 AC2 |
| F6 Filtered search | Search limited to a metadata subset | Only matching records returned | REQ-006 AC1 to AC6 |
| F7 Handle an error and retry | Any request fails | Developer knows from the code and retry flag whether to fix the request or retry | REQ-007 AC2; REQ-008 AC3, AC5; REQ-011 AC5, AC6; REQ-019 AC1, AC2; REQ-016 AC1; REQ-017 AC1 |
| F8 List and drop collections | Developer cleans up | Collection gone, or not-found | REQ-001 AC5, AC6 |

```mermaid
flowchart LR
    A[Send request] --> B{Authenticated and permitted?}
    B -- no --> E1[UNAUTHENTICATED / PERMISSION_DENIED]
    B -- yes --> C{Valid?}
    C -- no --> E2[Validation error: fix the request]
    C -- yes --> D{Shards available before deadline?}
    D -- no --> E3[UNAVAILABLE / TIMEOUT: retry]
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
              [ "EXACT" ] [ "WITH" option { "," option } ] ;
key         = string | hexbytes ;            (* UTF-8 text in double quotes, or raw bytes in hex *)
hexbytes    = "0x" hexdigit hexdigit { hexdigit hexdigit } ;
vector      = "[" number { "," number } "]" ;
metadata    = "{" [ string ":" string { "," string ":" string } ] "}" ;
condition   = field "=" string ;
field       = letter { letter | digit | "_" | "-" | "." } ;
metric      = "cosine" | "l2" | "dot" | "manhattan" ;
option      = "VECTOR" | "PAYLOAD" | "PARTIAL" | "BOUNDED" ;
string      = '"' { character | escape } '"' ;  (* JSON string escapes *)
number      = JSON number ;
```

Examples:

```
GET "user-42"
PUT "user-42" [0.12, 0.98, -0.31] {"category": "shoes", "color": "red"}
DELETE "user-42"
GET [0.12, 0.98, -0.31] : cosine TOP 10 WHERE category = "shoes"
GET [0.12, 0.98, -0.31] TOP 5 EXACT WITH VECTOR, PAYLOAD
```

Rules:

- `GET` followed by a string is a key lookup; followed by `[` it is a search. The spec's form `GET "[0.12, ...]"` is not used, because a quoted vector cannot be told apart from a quoted key (REQ-007 open question).
- Keywords and metric names are case-insensitive; keys, fields and values are case-sensitive (REQ-007 AC3).
- `TOP` defaults to 10; `EXACT` selects exact mode (REQ-004 AC4, AC7). `WITH VECTOR` and `WITH PAYLOAD` add those to results (REQ-004 AC8, REQ-022 AC2). `WITH PARTIAL` accepts partial results (REQ-011 AC6). `WITH BOUNDED` selects bounded consistency (REQ-013 AC3).
- Payload bytes are set through the structured API only; statements have no payload literal (proposed).

## Structured requests

| Operation | Request fields | Success response fields |
|---|---|---|
| `CreateCollection` | `name`, `dimension`, `metric`, `index` (optional) | `collection` (see `DescribeCollection`) |
| `DescribeCollection` | `name` | `name`, `dimension`, `metric`, `index`, `record_count` |
| `ListCollections` | — | `collections[]`: `name`, `dimension` |
| `DropCollection` | `name` | — |
| `Put` | `collection`, `key`, `vector`, `metadata`, `payload` (optional) | — |
| `Get` | `collection`, `key` | `found`; when found: `key`, `vector`, `metadata`, `payload` |
| `Delete` | `collection`, `key` | — |
| `Search` | `collection`, `vector`, `metric`, `k`, `filter[]`, `exact`, `include_vector`, `include_payload`, `allow_partial`, `consistency` | `results[]`: `key`, `score`, `metadata`, `vector`, `payload`; `metric`, `mode` (`approximate`, `exact`), `consistency` (`strong`, `bounded`), `partial`, `missing_shards[]` |
| `Query` | `collection`, `statement` | the response of the operation the statement maps to |

Every request may carry `deadline_ms` (default 30000, proposed; REQ-008 AC5, AC6). Every response carries `request_id` (REQ-008 AC2).

## Surfaces and states

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `Put`, `Delete` | — | Request blocks until durable and replicated (REQ-002 AC8); no partial acknowledgement | Error catalogue; `TIMEOUT` with `outcome_unknown: true` means the write may or may not have applied, and retrying is safe (REQ-002 AC9) | Empty body with `request_id` |
| `Get` | `found: false` for an absent or deleted key; not an error (REQ-003 AC2) | — | Error catalogue | `found: true` and the record |
| `Search` | `results: []` when no record matches (REQ-006 AC4) | — | Error catalogue; with `allow_partial`, missing shards are a success with `partial: true` and `missing_shards` listed | `results` ordered most similar first, ties by key (REQ-004 AC6) |
| `Search` on a metric with no index | — | — | — | Success with `mode: exact` (REQ-005 AC6) |
| `CreateCollection` | — | Returns only when every node treats the collection as existing (REQ-001 AC8) | Error catalogue | The new collection's description |
| `ListCollections` | `collections: []` when the caller can read none (REQ-017 AC3) | — | Error catalogue | Every readable collection once |
| `Query` | As the mapped operation | As the mapped operation | `SYNTAX_ERROR` with offset | As the mapped operation |

## Content

Every error response has `code`, `message`, `retryable` and, where listed, extra fields (REQ-008 AC3). Messages state what happened and what to do. `{...}` marks a value filled in.

| Code | Retryable | Message | Extra fields |
|---|---|---|---|
| `SYNTAX_ERROR` | no | Syntax error at offset {offset}: expected {expected}, found {found}. | `offset` |
| `STATEMENT_TOO_LARGE` | no | Statement is {size} bytes; the limit is 1 MiB. Split it into smaller statements. | |
| `REQUEST_TOO_LARGE` | no | Request is {size} bytes; the limit is 16 MiB. | |
| `COLLECTION_NOT_FOUND` | no | Collection '{name}' does not exist. Create it first, or check the name. | |
| `COLLECTION_EXISTS` | no | Collection '{name}' already exists. Use it, or drop it first. | |
| `INVALID_COLLECTION_NAME` | no | Collection name '{name}' is invalid: use 1 to 64 letters, digits, '_' or '-', starting with a letter. | |
| `INVALID_DIMENSION` | no | Dimension {dimension} is out of range; use 1 to 4096. | |
| `INVALID_KEY` | no | Key is {length} bytes; keys must be 1 to 1024 bytes. | |
| `DIMENSION_MISMATCH` | no | Vector has {actual} dimensions; collection '{name}' expects {expected}. | `actual`, `expected` |
| `NON_FINITE_COMPONENT` | no | Vector component {index} is {value}; every component must be a finite number. | `index` |
| `METADATA_TOO_LARGE` | no | Metadata exceeds the limit of {limit}: {detail}. | `limit` |
| `PAYLOAD_TOO_LARGE` | no | Payload is {size} bytes; the limit is 1 MiB. | |
| `UNKNOWN_METRIC` | no | Unknown metric '{metric}'. Use one of: cosine, l2, dot, manhattan. | |
| `ZERO_VECTOR` | no | The query vector is all zeros, which has no direction under cosine. Use another vector or metric. | |
| `INVALID_TOP_K` | no | TOP {k} is out of range; use 1 to 1000. | |
| `UNAUTHENTICATED` | no | The request has no valid credential. Check the API credential your client sends. | |
| `PERMISSION_DENIED` | no | Your credential cannot {operation} on '{target}'. Ask an operator for access. | |
| `RATE_LIMITED` | yes | Too many requests for this credential. Retry after {retry_after_ms} ms. | `retry_after_ms` |
| `QUOTA_EXCEEDED` | no | Collection '{name}' has reached its storage quota of {quota}. Delete records or ask an operator to raise it. | |
| `UNAVAILABLE` | yes | Shards {shards} cannot serve this request right now. Retry, or set allow_partial for searches. | `missing_shards` |
| `TIMEOUT` | yes | The request passed its deadline of {deadline_ms} ms. | `outcome_unknown` (writes) |
| `INTERNAL` | no | Artemis hit an internal error. Report request id {request_id}. | |

Error codes are proposed; once approved they are stable, and a code is never reused with a new meaning.

## Accessibility

- Every error has a machine-readable `code` and a `retryable` flag, so a program never parses `message`.
- Field names are stable `snake_case` and never change meaning between versions.
- Syntax errors give a character offset, so an editor or shell can point at the spot.
- No meaning is carried only by formatting, colour or the HTTP status text; the response body always says it.
- Messages use plain words and name the limit or the fix.

## Open questions

- (smari) Collection named by the request, not the statement text (proposed). Or add `FROM <collection>` to statements?
- (smari) Keys as quoted UTF-8 with an `0x` hex form for raw bytes (proposed); is the hex form needed?
- (smari) `EXACT` and `WITH ...` options are proposed additions to the spec's syntax. Confirm.
- (smari) Confirm the error codes and messages; they become a stable contract once approved.
