---
id: DES-001
type: design
title: Client API and the node
status: draft
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-008, REQ-009, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  ux: [UX-001, UX-002]
  decisions: [ADR-001, ADR-004, ADR-010, ADR-013, ADR-015, ADR-019]
  designs: [ARCH-001, DES-002, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-012]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

The `api` module takes every client request on the client port and checks it in the order UX-001 fixes. It passes the request on, and turns every outcome into the response of UX-001 or UX-002. The `node` module starts the program, reads and checks the settings, connects the modules, and stops them in order.

| Criteria | Part of this design |
|---|---|
| REQ-008 AC1 to AC8 | The client service, Order of checks, Errors, Limits |
| REQ-016 AC1, AC8; REQ-017 AC1, AC5, AC10 | Order of checks |
| REQ-019 AC1, AC3, AC5 | Order of checks: limits |
| REQ-020 AC1, AC4 | Order of checks: audit of failures |
| REQ-012 AC12; REQ-016 AC9 | Without a lease |
| REQ-014 AC7 | Settings |
| REQ-015 AC4, AC6 | Start-up, Readiness |
| REQ-018 AC1, AC2, AC5 | Start-up |

## Design

### The client service

One gRPC package, `artemis.v1`, holds every operation of UX-001 and UX-002 (ADR-010). Each operation is one unary call. `api` implements them on the port `artemis.client.address`.

- **Credential:** the `authorization` metadata of each call (ADR-013).
- **Request id:** 16 random bytes in base32, made when the call arrives. It is in every response and every log line of the request (REQ-008 AC2), and travels to other nodes with the trace context (ADR-015).
- **Deadline:** `deadline_ms`, 30,000 when missing (REQ-008 AC6), at most 600,000 (proposed). With only a gRPC deadline, the request ends 100 ms before it (ADR-010).
- **Errors:** a gRPC status and an `ErrorDetail` with `code`, `message`, `retryable`, `request_id` and the extra fields of UX-001 (REQ-008 AC3).

| Code of UX-001 | gRPC status |
|---|---|
| `UNAUTHENTICATED` | `UNAUTHENTICATED` |
| `PERMISSION_DENIED` | `PERMISSION_DENIED` |
| `COLLECTION_NOT_FOUND`, `NODE_NOT_FOUND`, `CREDENTIAL_NOT_FOUND` | `NOT_FOUND` |
| `COLLECTION_EXISTS`, `CREDENTIAL_EXISTS` | `ALREADY_EXISTS` |
| `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, `STORAGE_QUOTA_EXCEEDED`, `OVERLOADED` | `RESOURCE_EXHAUSTED` |
| `UNAVAILABLE` | `UNAVAILABLE` |
| `TIMEOUT` | `DEADLINE_EXCEEDED` |
| `INTERNAL` | `INTERNAL` |
| `REQUEST_TOO_LARGE`, `STATEMENT_TOO_LARGE`, `RESPONSE_TOO_LARGE` | `OUT_OF_RANGE` |
| Every other code of UX-001 and UX-002 | `INVALID_ARGUMENT` or `FAILED_PRECONDITION`, as its kind |

Clients read `code` from `ErrorDetail`, never the gRPC status (UX-001 Accessibility).

### Order of checks

Each request passes these steps in this order. The first that fails answers.

| Step | Check | Error |
|---|---|---|
| 1 | The node has a lease (DES-009). Exception: see "Without a lease" | `UNAVAILABLE`, second message of UX-001 |
| 2 | The credential is valid (DES-012). A failure writes an audit event first (DES-009) | `UNAUTHENTICATED` |
| 3 | The node has room for the request (see Limits) | `OVERLOADED` |
| 4 | Rate limit and daily quota of the credential (`Allowances.take`, DES-009). Not for administration by a cluster admin (REQ-019 AC5) | `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, with `retry_after_ms` |
| 5 | The message is at most 16 MiB, from its length before it is read (ADR-010) | `REQUEST_TOO_LARGE` |
| 6 | A statement is at most 1 MiB and parses (DES-002) | `STATEMENT_TOO_LARGE`, `SYNTAX_ERROR` |
| 7 | Permission: operations that need cluster admin and name no collection; then the collection and the permission (DES-012). A denial writes an audit event first | `PERMISSION_DENIED`, `COLLECTION_NOT_FOUND` |
| 8 | The rest of the request (DES-002, and the operations of DES-008 and DES-009) | The codes of UX-001 and UX-002 |

Steps 2 to 7 say nothing about any collection, so a caller without access learns nothing from them (REQ-017 AC5, AC10). Step 7 passes the collection id on (DES-002).

**Audit.** Steps 2 and 7 write their events to `audit/` before the client gets the answer (REQ-020 AC1). A refused administration request does the same at step 8. If the file cannot be written, the answer is `UNAVAILABLE` (DES-009).

### Without a lease

A node without a lease answers only `GetClusterStatus` and `RemoveNode` (REQ-012 AC12). It accepts for them:

- a cluster admin in its latest copy, checked as usual but without the lease; or
- the recovery secret of this node, compared with the hash of its setting (DES-012, REQ-016 AC9).

Every other request gets `UNAVAILABLE` with the second message of UX-001.

### Limits

| Limit (proposed) | Beyond it |
|---|---|
| 10,000 client connections | New connections are refused during the handshake |
| 100 calls at a time on one connection | Further calls wait, as gRPC does |
| 20,000 requests under way on the node | `OVERLOADED` at once (REQ-008 AC8) |
| 64 MiB for a response | `RESPONSE_TOO_LARGE` (REQ-008 AC7; DES-002) |
| A connection idle for 5 minutes | Closed |

`query` adds its own limits (DES-002). A request refused by any of them never waits.

### Which module answers

| Operations | Module |
|---|---|
| `Put`, `Get`, `Delete`, `Search`, `Query` | `query` (DES-002) |
| `CreateCollection`, `DropCollection`, `DescribeCollection`, `ListCollections` | `metadata` for the records, `cluster` for the shards (DES-009, DES-006) |
| Credentials, permissions, limits, quotas, `ReadAuditLog`, `GetMyPermissions`, `ListPermissions` | `metadata` (DES-009) |
| `GetClusterStatus`, `DecommissionNode`, `CancelDecommission`, `RemoveNode` | `cluster` (DES-008) |

`record_count` of `DescribeCollection` and `used` of `ListStorageQuotas` come from the readiness table (DES-010), so they may lag by about a second (ADR-019).

### Settings

Each module reads its group of settings through a configuration record (STD-003 rule 7; ARCH-001). `node` checks them before anything starts (REQ-014 AC7):

1. Every key under `artemis.` in the configuration file must belong to a record. An unknown one stops start-up with the message "Unknown setting" of UX-002.
2. Every value is checked against its rule, from either source. An invalid one stops start-up with "Invalid setting value", or "Invalid secret" for the two secrets, which never show the value.
3. An environment variable that starts with `ARTEMIS_` and matches no setting is logged with "Unknown environment variable", and start-up goes on.

### Start-up

```mermaid
flowchart TB
    A[Read and check settings] --> B[Load certificates]
    B --> C[Open data directory and lock it]
    C --> D[Monitoring port: live, not ready]
    D --> E[Identity: form, join or ask (DES-009)]
    E --> F[Node port (DES-010)]
    F --> G[Open replicas, half the cores at a time (DES-005, DES-007)]
    G --> H[Client port]
    H --> I[Ready]
```

| Step | Failure stops start-up with (UX-002) |
|---|---|
| Settings | "Unknown setting", "Invalid setting value", "Invalid secret", "Node id missing" |
| Certificates | "Certificate setting missing", "Certificate unreadable at start", "Node id does not match" |
| Data directory | "Data directory in use", "No hard links", "Unknown file version" |

- **Development mode:** with `artemis.tls.allow-plaintext-clients` and no seeds, a node without certificates runs as a one-node cluster, opens no node port, and logs "Plaintext enabled" (REQ-018 AC1, AC2, AC5).
- **Client port** opens after the replicas, so the first requests do not wait for recovery. Until the node has a lease, it answers as "Without a lease" says.
- **Ready** when the node has joined, has a lease, and each of its replicas is recovered or reported offline (REQ-015 AC4, AC6). It logs "Node ready" of UX-002.
- **Memory:** `node` checks that `artemis.storage.memory-mib` is below the machine's memory, and that the limit of direct memory is above it (ADR-004). Otherwise start-up stops with "Invalid setting value".

### Readiness

`/health/ready` (UX-002) answers from `node`, which asks `metadata` and `replication` (ARCH-001):

| State | Answer |
|---|---|
| Not joined | 503 `not joined: {reason}` |
| Joined, replicas still recovering | 503 `recovering shards: {n} of {total} done` |
| No lease | 503 `not serving: cluster records cannot be confirmed` |
| Otherwise | 200, with the shards that are offline because they are damaged |

### Shutdown

On `SIGTERM`, or when the operator stops the service:

1. Readiness becomes 503 at once, so load balancers stop sending. The client port takes no new calls.
2. The node hands over leadership of each shard it leads (DES-007), for up to 10 s (proposed).
3. Requests under way finish, for up to 30 s (proposed). Those still running then end with `UNAVAILABLE`, or `TIMEOUT` with `outcome_unknown` for writes.
4. Logs are synced, and each replica records that it ended cleanly (DES-007 `run`).
5. Connections close, and the process ends.

A second `SIGTERM`, or 60 s in all (proposed), ends the process at once; the next start then recovers as after a crash.

## Constraints

- ADR-001, ADR-010, ADR-013, ADR-015, ADR-019.
- UX-001 and UX-002 for operations, fields, codes, messages and settings.
- ARCH-001 for the order of checks and the wiring of interfaces.
- STD-003 for code; today's `Application` stays the entry point of `node`.

## Security

- **TLS** on the client port (DES-012). Plaintext only in development mode, with a warning (REQ-018 AC1, AC2).
- **Every request** has a credential and passes the order of checks before any data is touched (REQ-016 AC1).
- **Nothing about a collection** leaks before step 7 (REQ-017 AC5, AC10).
- **Sizes** are checked before reading (step 5), and statements before parsing (step 6).
- **Secrets** from settings and requests follow DES-012; logs never hold them.
- **Audit** of failed logins, denials and refused administration happens before the answer (REQ-020 AC1).

## Failure handling

| Failure | What happens | What the client sees |
|---|---|---|
| A module throws an unexpected exception | The request ends; the node logs it with the request id | `INTERNAL` with the request id |
| The node loses its lease | Every request but the two of "Without a lease" | `UNAVAILABLE` |
| The node is too busy | Refused at once | `OVERLOADED` |
| The deadline passes | The modules stop; DES-002 decides the answer | `TIMEOUT` |
| The audit file cannot be written | Denials and failed logins are not answered as such | `UNAVAILABLE` |
| Shutdown | As above | `UNAVAILABLE`, then a closed connection |

## Performance

| What | Budget at p95 (all proposed) |
|---|---|
| `api`'s own work: receive, check, answer (ARCH-001) | 2 ms |
| Steps 1 to 7 for a request with a valid key | 20 µs |
| Start-up of a node without data | 5 s |
| Start-up with data, to ready | REQ-009 AC6, as DES-005 budgets it |
| Shutdown | 40 s at most, normally under 5 s |

## Testing

| What | Criteria | How |
|---|---|---|
| Every operation | REQ-008 AC1, AC2 | Each operation of UX-001 and UX-002 over gRPC: request id in the answer and in the log |
| Order of checks | REQ-008 AC3; REQ-016 AC1; REQ-017 AC1, AC5, AC10; REQ-019 AC1, AC3, AC5 | A request that breaks several checks gets the error of the first one; a caller without access learns nothing |
| Sizes and deadlines | REQ-008 AC4 to AC7 | Just over 16 MiB, 1 MiB of statement, a missing deadline, a gRPC deadline only, a response over 64 MiB |
| Overload | REQ-008 AC8 | Requests beyond each limit get `OVERLOADED` at once |
| Without a lease | REQ-012 AC12; REQ-016 AC8, AC9 | Cut the node off: only the two operations work, with a cluster admin or the recovery secret |
| Settings | REQ-014 AC7 | Unknown key in the file, unknown variable, each invalid value, each secret: message and outcome |
| Start-up and readiness | REQ-015 AC4, AC6; REQ-018 AC1, AC2, AC5 | Each state of readiness; development mode; each start-up failure of UX-002 |
| Audit | REQ-020 AC1, AC4 | A failed login, a denial and a refused change each have their event before the answer |
| Shutdown | REQ-009 AC1 | Stop under load: no acknowledged write lost; leaders moved; clean end recorded |

## Open questions

- (smari) Confirm the limits (proposed): 600,000 ms as the largest deadline, 10,000 connections, 100 calls on one, 20,000 requests, and 5 minutes idle.
- (smari) Confirm the shutdown times (proposed): 10 s for handing over, 30 s for requests, 60 s in all.
- (smari) Confirm the budgets (proposed).
