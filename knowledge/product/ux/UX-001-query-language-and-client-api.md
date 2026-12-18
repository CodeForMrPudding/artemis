---
id: UX-001
type: ux
title: Query language and client API — interface specification
status: draft
owner: smari
created: 2026-12-15
links:
  decisions: [ADR-009, ADR-010]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-011, REQ-013, REQ-014, REQ-016, REQ-017, REQ-018, REQ-019, REQ-021, REQ-022]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-007, DES-009, DES-011, DES-012, DES-013, PRD-001]
  test_specs: [TST-001, TST-002, TST-004, TST-007, TST-009, TST-012, TST-014]
  guides: [GUIDE-001]
  changes: [CR-002]
---

## Users and goals

An **application developer** stores the embeddings their application produces and finds the nearest ones, sometimes within a metadata subset. They call the client API from their own code, read errors there, and decide from the response whether to retry.

The developer meets Artemis through two equivalent surfaces (REQ-007 AC5):

- **Statements:** one-line text in the query language, sent to a collection.
- **Structured requests:** the same operations as typed fields, sent through the client API (REQ-008).

The wire protocol that carries both (gRPC, HTTP+JSON or both) is an architecture decision planned in CR-002. This specification fixes the operations, fields, states and words, not the encoding. Operation names, field names, grammar additions and error codes in this document are proposed; once approved they are a stable contract.

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| F1 Create a collection | Developer with cluster admin needs a place for vectors of one dimension | Collection described with its settings, or creation refused with the reason | REQ-001 AC1, AC2, AC3, AC4, AC7, AC8, AC9; REQ-017 AC6, AC10; REQ-021 AC4 |
| F2 Put a record | Application has a key, vector and metadata | Write acknowledged durable, or rejected with the reason | REQ-002 AC1, AC2, AC4, AC5, AC6, AC7, AC8, AC10; REQ-022 AC1; REQ-019 AC2 |
| F3 Read by key | Application knows a key | Record returned with its consistency level, or not-found | REQ-003 AC1, AC2, AC3, AC4; REQ-013 AC1, AC4; REQ-022 AC1 |
| F4 Delete a record | Application removes a key | Delete acknowledged, also for an absent key | REQ-002 AC3, AC8, AC9, AC10 |
| F5 Search | Application has a query vector | Top-k results with scores, and the metric, mode and consistency named | REQ-004 AC1 to AC11; REQ-005 AC1 to AC6; REQ-013 AC2, AC3, AC4; REQ-021 AC4; REQ-022 AC2 |
| F6 Filtered search | Search limited to a metadata subset | Only matching records returned | REQ-006 AC1 to AC6; REQ-022 AC3 |
| F7 Write and send a statement | Developer types or builds a statement | Statement runs as its structured request, or fails with the offset of the error | REQ-007 AC1 to AC6; REQ-008 AC1, AC2, AC4, AC6 |
| F8 Handle an error and retry | Any request fails | Developer knows from `code` and `retryable` whether to fix the request or retry | REQ-008 AC3, AC5, AC7, AC8; REQ-002 AC9; REQ-009 AC8; REQ-011 AC5, AC6, AC7; REQ-019 AC1, AC3; REQ-016 AC1, AC2, AC8; REQ-017 AC1, AC5, AC10 |
| F9 See what I can access | Developer holds some or full access and wants to know to what | The caller's own permissions read; every visible collection listed and described; for a collection admin, who else has access | REQ-001 AC5, AC9, AC10; REQ-017 AC3, AC5, AC6, AC9, AC11, AC12 |
| F10 Drop a collection | Developer with cluster admin cleans up | Collection, its records and its permissions gone | REQ-001 AC6, AC8, AC9; REQ-017 AC7 |

```mermaid
flowchart LR
    A[Send request] --> Z{Node can confirm credentials?}
    Z -- no --> E6[UNAVAILABLE: retry, or try another node]
    Z -- yes --> B{Valid credential?}
    B -- no --> E0[UNAUTHENTICATED: fix the credential]
    B -- yes --> Q{Node has capacity, and caller is within rate limit and quota?}
    Q -- no --> E3[RATE_LIMITED / REQUEST_QUOTA_EXCEEDED / OVERLOADED: retry later]
    Q -- yes --> R{Small enough to read, and statement parses?}
    R -- no --> E7[REQUEST_TOO_LARGE / STATEMENT_TOO_LARGE / SYNTAX_ERROR: fix the request]
    R -- yes --> V{Collection exists and caller holds any permission on it?}
    V -- no --> E4[COLLECTION_NOT_FOUND: check the name or ask for access]
    V -- yes --> P{Holds the permission this operation needs?}
    P -- no --> E1[PERMISSION_DENIED: ask for access]
    P -- yes --> C{Valid request?}
    C -- no --> E2[Validation error: fix the request]
    C -- yes --> D{Shards answer before the deadline?}
    D -- no --> E5[UNAVAILABLE / TIMEOUT: retry]
    D -- yes --> S[Success]
```

A node that cannot confirm credentials still answers two administration operations, `GetClusterStatus` and `RemoveNode`, for a cluster admin or the recovery secret (REQ-012 AC12; UX-002 flows O14, O15). Rate limits and request quotas do not apply to administration operations from a caller who holds cluster admin (REQ-019 AC5). The collection check applies to operations that act on one existing collection. `ListCollections` and `GetMyPermissions` skip it. `CreateCollection`, and every administration operation in UX-002 that needs cluster admin and acts on no single collection, answer `PERMISSION_DENIED` to every caller without cluster admin before looking up any name (REQ-017 AC10). Errors for an unreadable request or statement come before the collection check, so they say nothing about the collection.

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
metric      = identifier ;                   (* cosine, l2, dot or manhattan; another name gives UNKNOWN_METRIC *)
option      = "VECTOR" | "PAYLOAD" | "PARTIAL" | "BOUNDED" | "EFFORT" integer ;
integer     = digit { digit } ;              (* unsigned decimal *)
letter      = "A" .. "Z" | "a" .. "z" ;      (* ASCII only *)
digit       = "0" .. "9" ;
hexdigit    = digit | "A" .. "F" | "a" .. "f" ;
string      = JSON string ;                  (* RFC 8259: double quotes, JSON escapes, UTF-8 *)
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
- Spaces, tabs and line breaks may stand between any two tokens and are needed only where two words would run together. A statement has no comments and no trailing semicolon.
- The metric may be left out, unlike in `spec.md` section 4; the collection's default then applies (REQ-004 AC3, proposed).
- A metadata field given twice, or a `WITH` option given twice, is a `SYNTAX_ERROR` at the second one. `EFFORT` together with `EXACT` is also a `SYNTAX_ERROR`, because exact mode has no effort setting.
- `offset` in a `SYNTAX_ERROR` counts Unicode code points from 0 at the start of the statement.
- Keywords, metric names and options are case-insensitive, also in structured requests; keys, field names and values are case-sensitive (REQ-007 AC3). Reserved words: `GET`, `PUT`, `DELETE`, `TOP`, `WHERE`, `AND`, `EXACT`, `WITH`, `VECTOR`, `PAYLOAD`, `PARTIAL`, `BOUNDED`, `EFFORT`. An unquoted identifier is never a reserved word; a field with one of these names is written quoted.
- Numbers in a vector are read as the nearest float32 value, ties to even (REQ-007 AC6). A number that is finite in decimal but overflows float32 is rejected with `NON_FINITE_COMPONENT`. A number or integer of more than 100 characters is a `SYNTAX_ERROR` (proposed).
- A filter has at most 64 conditions, with field names of at most 128 bytes and values of at most 1,024 bytes, as metadata allows (proposed). A filter beyond these gives `INVALID_ARGUMENT` for `filter`, in statements and structured requests alike.
- In a structured request, `effort` together with `exact` gives `INVALID_ARGUMENT` for `effort`, and a `consistency` other than `strong` or `bounded` gives `INVALID_ARGUMENT` for `consistency`.
- A `SYNTAX_ERROR` names the kind of token found, never its text, so it does not repeat a key or a value.
- `TOP` defaults to 10 (REQ-004 AC4). `EXACT` selects exact mode; without it the search is approximate, except on a metric with no index, which is searched in exact mode (REQ-004 AC7, AC8; REQ-005 AC6). `WITH VECTOR` and `WITH PAYLOAD` add those to results (REQ-004 AC9, REQ-022 AC2). `WITH PARTIAL` accepts partial results (REQ-011 AC7). `WITH BOUNDED` selects bounded consistency (REQ-013 AC3). `WITH EFFORT n` sets the recall-versus-latency setting for this search, from 1 (fastest) to 10 (highest recall) (REQ-021 AC4).
- Statement text over 1 MiB is rejected before parsing (REQ-007 AC4). Payload bytes are set through structured requests only; statements have no payload literal (proposed).
- Every statement runs exactly as the structured request it maps to (REQ-007 AC5): the same checks, permissions, errors and response.

## Structured requests

Permissions are `read`, `write` or `admin` on a collection, or cluster admin (REQ-017). Cluster admin is its own field, `cluster_admin`, never a collection name, because `cluster` is also a legal name for a collection.

- **Cluster admin** includes every permission on every collection (REQ-017 AC6), so whoever creates a collection can use it at once.
- **Collection `admin`** includes `read` and `write` (REQ-017 AC9, proposed). Its holder sees who has access with `ListPermissions` (REQ-017 AC12, proposed) and changes it with `GrantPermission` and `RevokePermission` (UX-002; REQ-014 AC6, proposed). The person receiving access gives them the credential id, which `GetMyPermissions` shows.
- **Any permission on a collection** makes it visible: the caller can list it, describe it and see in `permissions` what they hold (REQ-017 AC3). An operation they lack the permission for answers `PERMISSION_DENIED` and names it.
- **No permission on a collection** makes it invisible: every operation naming it answers `COLLECTION_NOT_FOUND`, exactly as if it did not exist (REQ-017 AC5).
- **Dropping a collection** removes every permission on it (REQ-017 AC7).

| Operation | Needs | Request fields | Success response fields |
|---|---|---|---|
| `CreateCollection` | cluster admin | `name`, `dimension`, `metric`, `search_effort` (optional, 1 to 10, default 5), `index` (optional object; its fields are set by the v1 index decision, ADR-009; `{}` gives the defaults) | `name`, `dimension`, `metric`, `search_effort`, `index`, `record_count`, `permissions[]` (what the caller holds: `read`, `write`, `admin`) |
| `DescribeCollection` | any permission on it | `name` | as `CreateCollection` |
| `ListCollections` | any valid credential | — | `collections[]`: `name`, `dimension`, `permissions[]`; only visible ones |
| `GetMyPermissions` | any valid credential | — | `credential_id`, `name`, `cluster_admin` (true or false), `permissions[]` of `{collection, permission}` granted to the caller |
| `ListPermissions` | `admin` on it | `collection` | `grants[]`: `credential_id`, `name`, `permission`; cluster admins are not listed, because their access is not a grant on the collection |
| `DropCollection` | cluster admin | `name` | — |
| `Put` | `write` | `collection`, `key`, `vector`, `metadata` (optional, default `{}`), `payload` (optional bytes) | — |
| `Get` | `read` | `collection`, `key` | `found`, `consistency`; when found: `key`, `vector`, `metadata`, `payload` |
| `Delete` | `write` | `collection`, `key` | — |
| `Search` | `read` | `collection`, `vector`, `metric` (optional), `k` (optional), `filter[]` of `{field, value}` (optional), `exact` (default false), `effort` (optional, 1 to 10; refused together with `exact`), `include_vector`, `include_payload`, `allow_partial` (all default false), `consistency` (`strong` default, or `bounded`) | `results[]`: `key`, `score` (float64, DES-003), `metadata`, and `vector`, `payload` when asked; `metric`, `mode` (`approximate`, `exact`), `consistency`, `partial`, `missing_shards[]` |
| `Query` | as the mapped operation | `collection`, `statement` | the response of the operation the statement maps to |

Every request may carry `deadline_ms` (default 30000; REQ-008 AC5, AC6). Every response, success or error, carries `request_id` (REQ-008 AC2), which also appears in the node's logs for that request.

## Surfaces and states

Every operation is synchronous: the response arrives once the work is done, or at the deadline. No operation has an in-progress state the developer can observe, so "In progress" below says what the request waits for.

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `CreateCollection` | Not applicable: creates something | Waits until every node that serves requests treats the collection as existing (REQ-001 AC8); a down node does not hold it up | Content catalogue | The collection's description, `record_count: 0` |
| `DescribeCollection` | `record_count: 0` for a collection with no records | Waits for the read only | `COLLECTION_NOT_FOUND` (absent or no access), common errors | The description, with the caller's `permissions` |
| `ListCollections` | `collections: []` when the caller holds no permission on any collection, or the cluster has none; `GetMyPermissions` tells the two apart for a cluster admin | Waits for the read only | Common errors | Every visible collection once, with the caller's `permissions` (REQ-001 AC5) |
| `GetMyPermissions` | `cluster_admin: false` and `permissions: []` for a credential with no access yet | Waits for the read only | Common errors | The caller's own permissions (REQ-017 AC11) |
| `ListPermissions` | `grants: []` when only cluster admins have access | Waits for the read only | `COLLECTION_NOT_FOUND`, common errors | Every grant on the collection |
| `DropCollection` | Dropping an absent collection fails with `COLLECTION_NOT_FOUND` (REQ-001 AC6) | Waits until every node that serves requests treats the collection as absent | Content catalogue | Empty body; the collection, its records and every permission on it are gone, and later requests on it fail with `COLLECTION_NOT_FOUND` |
| `Put` | Not applicable: writes a record | Waits until the write is durable and replicated (REQ-002 AC8); never partly acknowledged | Content catalogue; on `TIMEOUT`, `outcome_unknown: true` (the write may have applied; retrying is safe, REQ-002 AC9) | Empty body |
| `Delete` | Deleting an absent key succeeds and changes nothing (REQ-002 AC3) | As `Put` | As `Put` | Empty body |
| `Get` | `found: false` for an absent or deleted key; not an error (REQ-003 AC2) | Waits for the read only | Content catalogue | `found: true`, the record, `consistency` |
| `Search` | `results: []` when no record matches (REQ-006 AC4) | Waits for every shard it contacts, or for the deadline | Content catalogue; with `allow_partial`, shards that are down or have not answered by the deadline give a success with `partial: true` and `missing_shards` instead of `UNAVAILABLE` or `TIMEOUT` (REQ-011 AC7) | `results` most similar first, ties by key (REQ-004 AC6); `mode`, `metric`, `consistency` named |
| `Search` on a metric with no index | As `Search` | As `Search` | As `Search` | Success with `mode: exact` (REQ-005 AC6); `effort` has no effect |
| `Query` | As the mapped operation | As the mapped operation | `SYNTAX_ERROR` with offset, `STATEMENT_TOO_LARGE`, or the mapped operation's errors | As the mapped operation |

**Retrying collection operations.** `CreateCollection` and `DropCollection` that hit `TIMEOUT` carry `outcome_unknown: true`. A retry may then return `COLLECTION_EXISTS` or `COLLECTION_NOT_FOUND`, usually because the first attempt succeeded. Another client may have created the collection instead, so describe it and check its settings before using it.

**Damaged data.** A read or search that meets damaged data on one node is answered from a healthy replica, so the developer sees a normal response. With no healthy replica it fails with `UNAVAILABLE` (REQ-009 AC8).

**Plaintext connections.** A plaintext connection to a node that is not in development mode is closed during connection set-up, before any request, so there is no error code. The client library reports a failed TLS handshake (REQ-018 AC1).

## Content

Every error response has `code`, `message`, `retryable`, `request_id` and, where listed, extra fields (REQ-008 AC3). Messages state what happened and what to do. `{...}` marks a value filled in. The common errors, used by every operation here and in UX-002, are `UNAUTHENTICATED`, `PERMISSION_DENIED`, `INVALID_ARGUMENT`, `REQUEST_TOO_LARGE`, `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, `OVERLOADED`, `UNAVAILABLE`, `TIMEOUT` and `INTERNAL`. A caller who holds cluster admin never gets the two limit codes for an administration operation (REQ-019 AC5).

| Code | Retryable | Message | Extra fields |
|---|---|---|---|
| `SYNTAX_ERROR` | no | Syntax error at offset {offset}: expected {expected}, found {found}. Fix the statement at that position. ({found} is a kind of token, such as `string` or `number`.) | `offset` |
| `STATEMENT_TOO_LARGE` | no | Statement is {size} bytes; the limit is 1 MiB. Shorten it, or send the same operation as a structured request. | |
| `REQUEST_TOO_LARGE` | no | Request is {size} bytes; the limit is 16 MiB. Send a smaller request. | |
| `RESPONSE_TOO_LARGE` | no | The response would be {size} bytes; the limit is 64 MiB. Lower k, or leave out vectors and payloads. | |
| `INVALID_ARGUMENT` | no | Field '{field}' is invalid: {rule}. Fix the field and send the request again. | `field` |
| `COLLECTION_NOT_FOUND` | no | Collection '{name}' does not exist, or you have no access to it. Check the name, or ask an operator for access. | |
| `COLLECTION_EXISTS` | no | Collection '{name}' already exists. Use it, or drop it first. | |
| `INVALID_COLLECTION_NAME` | no | Collection name '{name}' is invalid: use 1 to 64 ASCII letters, digits, '_' or '-', starting with a letter. | |
| `INVALID_DIMENSION` | no | Dimension {dimension} is out of range; use 1 to 4096. | |
| `INVALID_KEY` | no | Key is {length} bytes; keys must be 1 to 1024 bytes. Use a key within that range. | |
| `DIMENSION_MISMATCH` | no | Vector has {actual} dimensions; collection '{name}' expects {expected}. Send a vector of {expected} components. | `actual`, `expected` |
| `NON_FINITE_COMPONENT` | no | Vector component {index} is {value}; every component must be a finite float32 number. Replace it. | `index` |
| `METADATA_TOO_LARGE` | no | One of: "Metadata has {count} fields; the limit is 64. Remove fields." / "Metadata field name '{name}' is {length} bytes; the limit is 128. Shorten it." / "Metadata value of field '{name}' is {length} bytes; the limit is 1024. Shorten it." | `limit` |
| `PAYLOAD_TOO_LARGE` | no | Payload is {size} bytes; the limit is 1 MiB. Store a smaller payload, or keep large content outside Artemis. | |
| `UNKNOWN_METRIC` | no | Unknown metric '{metric}'. Use one of: cosine, l2, dot, manhattan. | |
| `ZERO_VECTOR` | no | The query vector is all zeros, which has no direction under cosine. Use another vector or metric. | |
| `INVALID_TOP_K` | no | k is {k}; use a k from 1 to 1000. | |
| `UNAUTHENTICATED` | no | The request has no valid credential. Check the credential your client sends. | |
| `PERMISSION_DENIED` | no | One of: "Your credential cannot {operation} on collection '{collection}'; it needs {permission} on it. Ask an operator for access." / "Your credential cannot {operation}; it needs cluster admin. Ask an operator." | `permission` (`read`, `write`, `admin` or `cluster_admin`) |
| `RATE_LIMITED` | yes | Too many requests for this credential. Retry after {retry_after_ms} ms. | `retry_after_ms` |
| `REQUEST_QUOTA_EXCEEDED` | yes | This credential has used its daily request quota of {quota}. Retry after {retry_after_ms} ms, when it resets at 00:00 UTC. | `retry_after_ms` |
| `STORAGE_QUOTA_EXCEEDED` | no | This put would take collection '{name}' over its storage quota of {quota}. Delete records or ask an operator to raise it. | |
| `OVERLOADED` | yes | The node is too busy to take this request. Retry with backoff. | |
| `UNAVAILABLE` | yes | One of: "Shards {shards} cannot serve this request right now. Retry. For a search, you can also accept partial results: allow_partial in a request, WITH PARTIAL in a statement." / "This node cannot confirm the cluster's records, because too few nodes are up or reachable. Retry, or ask an operator to check the cluster status." | `missing_shards` (empty in the second case) |
| `TIMEOUT` | yes, except `CreateCredential` (UX-002) | The request passed its deadline of {deadline_ms} ms. Retry it; retrying a put or delete is safe. | `outcome_unknown` (writes and collection operations) |
| `INTERNAL` | no | Artemis hit an internal error. Report request id {request_id} to your operator. | |

## Accessibility

- Every error has a machine-readable `code` and a `retryable` flag, so a program never parses `message`.
- Field names are stable `snake_case` and never change meaning between versions.
- Syntax errors give a character offset, so an editor or shell can point at the spot.
- No meaning is carried only by formatting, colour or a transport status; the response body always says it.
- Messages use plain words and name the limit or the fix.

## Open questions

- (smari) Collection named by the request, not the statement text (proposed). Or add `FROM <collection>` to statements?
- (smari) Search uses an unquoted vector, `GET [0.12, ...]`, instead of the spec's `GET "[0.12, ...]"` (proposed), so keys and vectors can be told apart; and the metric is optional, where the spec requires it (proposed). Confirm.
- (smari) Keys as quoted UTF-8 with an `0x` hex form for raw bytes (proposed); is the hex form needed?
- (smari) `EXACT`, `WITH ...` and `search_effort`/`effort` (1 to 10, default 5) are proposed additions. Confirm, or wait for ADR-009 to set index-specific knobs.
- (smari) Confirm the error codes and messages; they become a stable contract once approved.
