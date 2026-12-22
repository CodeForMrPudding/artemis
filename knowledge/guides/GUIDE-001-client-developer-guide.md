---
id: GUIDE-001
type: guide
title: Client developer guide
status: approved
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-011, REQ-013, REQ-016, REQ-017, REQ-018, REQ-019, REQ-021, REQ-022]
  ux: [UX-001]
  changes: [CR-002, CR-004]
---

## Who this is for

Developers whose application stores embeddings in Artemis and searches them. After this guide you can connect, create and drop collections, write, read and delete records, search with and without filters, use statements, and handle every error correctly.

You need a credential, which an operator gives you (GUIDE-002), and the address of any node. Any node serves any request, so a load balancer in front of all nodes works too.

UX-001 is the full contract: every operation, field, code and message. This guide shows how to use it.

## Tasks

### Connect

Artemis speaks gRPC over TLS 1.3, in the package `artemis.v1` (ADR-010). Every operation is one call.

1. Point your gRPC client at a node's client address, by default port 7700, with TLS. The node's certificate is signed by your cluster's authority; trust that authority in your client.
2. Send your API key in the `authorization` metadata of every call:

   ```
   authorization: artemis_<credential id>_<secret>
   ```

3. Raise your gRPC client's maximum size of a received message to 64 MiB. Client libraries refuse more than 4 MiB by default, while a search answer may be up to 64 MiB.
4. Set a deadline on each call with `deadline_ms`, or rely on the default of 30 s. A gRPC deadline alone also works: the node then ends the request 100 ms before it.
5. Call `GetMyPermissions`.

**Result:** your `credential_id`, whether you hold cluster admin, and your permissions on each collection. Every response carries a `request_id`; keep it when you report a problem.

Only a node in development mode accepts plaintext connections. Never use it in production; a production node closes a plaintext connection before any request.

**Keep the key secret.** Read it from a secret store or the environment, never from source code. Never log it, put it in a URL, or turn off the check of the server's certificate. Over a plaintext connection in development mode, the key travels in clear.

### Create a collection

You need cluster admin. Ask an operator if you do not hold it.

1. Choose a name: 1 to 64 ASCII letters, digits, `_` or `-`, starting with a letter.
2. Choose the dimension of your embeddings, 1 to 4096. It can never change.
3. Choose the default metric: `cosine`, `l2`, `dot` or `manhattan`. Use the one your embedding model was trained for.
4. Call `CreateCollection` with `name`, `dimension`, `metric`, and optionally `search_effort` from 1 to 10 (default 5).

**Result:** the collection's description, with `record_count: 0`. Every node that serves requests knows it when the call returns.

### Write, read and delete records

1. Call `Put` with `collection`, `key`, `vector`, and optionally `metadata` and `payload`:
   - a key of 1 to 1,024 bytes;
   - a vector of exactly the collection's dimension, with finite numbers only;
   - metadata of at most 64 text fields, names up to 128 bytes, values up to 1,024 bytes;
   - a payload of up to 1 MiB, which Artemis stores and returns but never searches.
2. Call `Get` with `collection` and `key`.
3. Call `Delete` with `collection` and `key`.

**Result:** `Put` returns once a majority of the shard's replicas hold the record durably under the cluster's sync policy. Under `per-write`, the default, that survives a power loss; under `interval`, a power loss can lose up to one interval of writes. Ask your operator which policy runs. A `Put` to an existing key replaces the whole record. `Get` returns `found: true` with the record exactly as written, every float bit for bit, or `found: false`. `Delete` succeeds also for a key that does not exist.

A key read always sees every write acknowledged before it began, and says `consistency: strong`.

### Search

1. Call `Search` with `collection` and `vector`. Optional fields:

   | Field | Use |
   |---|---|
   | `k` | How many results, 1 to 1,000; default 10 |
   | `metric` | Another metric than the collection's default; it is searched in exact mode |
   | `effort` | 1 (fastest) to 10 (highest recall); default the collection's `search_effort` |
   | `exact` | The true top k, compared against every record; slower |
   | `include_vector`, `include_payload` | Add these to each result |
   | `consistency` | `strong` (default), or `bounded` to allow results up to 1 s old for less latency |
   | `allow_partial` | Accept results without shards that cannot answer |

2. Read `results`, most similar first, each with `key`, `score` and `metadata`.

**Result:** for `cosine` and `dot` a higher score is more similar; for `l2` and `manhattan` a lower one. Equal scores are ordered by key. The answer names `metric`, `mode` (`approximate` or `exact`), `consistency`, and `partial` with `missing_shards`.

Approximate search finds about 95 of every 100 true neighbours at the default effort (REQ-021). Raise `effort` for more, or use `exact` for all.

### Search within a subset

1. Add `filter`, a list of `{field, value}` conditions. A record matches when it has every field with exactly that value.
2. Values compare as exact bytes: `"Red"` does not match `"red"`.

**Result:** only matching records. A field that no record has gives an empty result, not an error. A filter has at most 64 conditions.

### Use statements

Send the same operations as text through `Query`, with `collection` and `statement`:

```
GET "user-42"
PUT "user-42" [0.12, 0.98, -0.31] {"category": "shoes", "color": "red"}
DELETE 0x0a1b
GET [0.12, 0.98, -0.31] : cosine TOP 10 WHERE category = "shoes"
GET [0.12, 0.98, -0.31] TOP 5 WHERE "1st-tag" = "x" EXACT WITH VECTOR, PAYLOAD
GET [0.12, 0.98, -0.31] WITH BOUNDED, EFFORT 8
```

- Keys are quoted UTF-8 text, or raw bytes as `0x` and hex digits.
- Keywords and metric names ignore case; keys, fields and values do not.
- Clauses come in the order shown. A statement may have up to 1 MiB. Payloads are set only through `Put`.

**Result:** the same answer as the structured request. A syntax error gives `SYNTAX_ERROR` with the character `offset` and what was expected there.

### See what you can access

1. Call `ListCollections`: every collection you hold any permission on, with your permissions.
2. Call `DescribeCollection` for one of them.
3. With `admin` on a collection, call `ListPermissions` to see who else has access.

**Result:** a collection you have no permission on is invisible to you. Every request naming it answers `COLLECTION_NOT_FOUND`, exactly as if it did not exist.

### Drop a collection

1. With cluster admin, call `DropCollection` with `name`.

**Result:** the collection, its records and every permission on it are gone on every node. A new collection with the same name starts empty, with no permissions.

## When something fails

Read `code` and `retryable` from the error, never the message text. `request_id` identifies the request in the node's logs.

**Retry only what is retryable.** Wait with exponential backoff and some randomness, starting at about 100 ms as a suggestion, and stop at your own deadline. Where an error gives `retry_after_ms`, wait that long.

**Writes are safe to repeat.** A put or delete applied twice gives the same state, so retry after `TIMEOUT` or a lost connection. A write whose outcome is unknown may still be applied later. Repeat it until it succeeds before you send a newer write to the same key, or the old value can come back.

`CreateCollection` and `DropCollection` may answer `COLLECTION_EXISTS` or `COLLECTION_NOT_FOUND` on the retry when the first attempt succeeded. Another client may also have created the collection, so describe it and check its settings before using it.

| Code | Retry? | What it means | What to do |
|---|---|---|---|
| `UNAUTHENTICATED` | No | No valid credential, or it was revoked | Check the key your client sends; ask an operator for a new one |
| `PERMISSION_DENIED` | No | You lack the named permission | Ask an operator for it |
| `COLLECTION_NOT_FOUND` | No | The collection does not exist, or you have no access | Check the name; ask for access |
| `COLLECTION_EXISTS` | No | The name is taken | Use the collection, or choose another name |
| `INVALID_COLLECTION_NAME`, `INVALID_DIMENSION`, `INVALID_KEY`, `INVALID_TOP_K`, `INVALID_ARGUMENT` | No | A field breaks its rule; the message names the rule | Fix the field |
| `DIMENSION_MISMATCH`, `NON_FINITE_COMPONENT` | No | The vector has the wrong length, or a NaN or infinite number | Send a vector of the collection's dimension, with finite numbers |
| `METADATA_TOO_LARGE`, `PAYLOAD_TOO_LARGE` | No | A limit of metadata or payload | Make it smaller; keep large content outside Artemis |
| `UNKNOWN_METRIC`, `ZERO_VECTOR` | No | No such metric; a vector of zeros under cosine | Use a listed metric; another vector or metric |
| `SYNTAX_ERROR`, `STATEMENT_TOO_LARGE` | No | The statement does not parse, or is over 1 MiB | Fix it at `offset`; or send a structured request |
| `REQUEST_TOO_LARGE`, `RESPONSE_TOO_LARGE` | No | A request over 16 MiB; an answer over 64 MiB | Send less; lower `k`, or leave out vectors and payloads |
| `STORAGE_QUOTA_EXCEEDED` | No | The collection is at its quota | Delete records, or ask for a higher quota |
| `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED` | Yes | Your credential's rate or daily quota | Wait `retry_after_ms`; the daily quota resets at 00:00 UTC |
| `OVERLOADED` | Yes | The node is too busy | Back off, or try another node |
| `UNAVAILABLE` | Yes | Named shards cannot serve now, or the node cannot confirm the cluster's records | Retry; for a search, `allow_partial` returns what the other shards found |
| `TIMEOUT` | Yes, except for `CreateCredential` (GUIDE-002) | The deadline passed. With `outcome_unknown: true`, a write may have been applied | Retry; a repeated put or delete is safe |
| `INTERNAL` | No | An error in Artemis | Report the `request_id` to your operator |

**A lost connection** during a write leaves its outcome unknown, as `TIMEOUT` does. Send the write again.

**A failed TLS handshake** usually means a plaintext client, or a client that does not trust the cluster's authority.

**A client error about message size** below 64 MiB comes from the client's own limit; raise it as in "Connect".

**Searches that miss recent writes** use `bounded` consistency, which may lag by up to 1 s. Use `strong` when a search must see every acknowledged write.
