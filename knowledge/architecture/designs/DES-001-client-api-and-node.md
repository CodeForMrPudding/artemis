---
id: DES-001
type: design
title: Client API and the node
status: approved
owner: smari
created: 2026-12-17
links:
  requirements: [REQ-008, REQ-009, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  ux: [UX-001, UX-002]
  decisions: [ADR-001, ADR-004, ADR-007, ADR-010, ADR-013, ADR-015, ADR-018, ADR-019]
  designs: [ARCH-001, DES-002, DES-003, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-001]
  changes: [CR-002, CR-004, CR-005, CR-006, CR-010]
  code: [node/src/main/java/io/artemis/node/Application.java, node/src/main/java/io/artemis/node/NodeReadiness.java]
  tests: [node/src/test/java/io/artemis/node/ApplicationTest.java]
---

## Purpose

The `api` module takes every client request on the client port and checks it in the order UX-001 fixes. It passes the request on, and turns every outcome into the response of UX-001 or UX-002. The `node` module starts the program, reads and checks the settings, connects the modules, and stops them in order.

| Criteria | Part of this design |
|---|---|
| REQ-008 AC1 to AC8 | The client service, Order of checks, Errors, Limits |
| REQ-011 AC5 | Order of checks: before the answer |
| REQ-009 AC1, AC6 | Shutdown; Start-up |
| REQ-016 AC1, AC5, AC6, AC8 | Order of checks, Start-up |
| REQ-017 AC1, AC4, AC5, AC10 | Permissions of the operations, Order of checks, Audit |
| REQ-019 AC1, AC3, AC5 | Order of checks: limits |
| REQ-020 AC1, AC4, AC10 | Audit |
| REQ-012 AC12; REQ-016 AC9 | Limited mode |
| REQ-014 AC7 | Settings |
| REQ-015 AC4, AC6 | Start-up, Readiness |
| REQ-018 AC1, AC2, AC5 | Development mode |

## Design

### The client service

One gRPC package, `artemis.v1`, holds every operation of UX-001 and UX-002 (ADR-010). Each operation is one unary call. `api` implements them on the port `artemis.client.address`.

- **Credential:** the `authorization` metadata of each call (ADR-013).
- **Request id:** 16 random bytes in base32 (proposed), made when the call arrives. It is in every response and every log line of the request (REQ-008 AC2), and travels to other nodes with the trace context (ADR-015).
- **Deadline:** `deadline_ms`, 30,000 when missing (REQ-008 AC6). A value below 1 or above 600,000 (proposed) gives `INVALID_ARGUMENT` for `deadline_ms`. With only a gRPC deadline, the request ends 100 ms before it (ADR-010).
- **Errors:** a gRPC status and an `ErrorDetail` with `code`, `message`, `retryable`, `request_id` and the extra fields of UX-001 (REQ-008 AC3).

| Codes of UX-001 and UX-002 | gRPC status |
|---|---|
| `UNAUTHENTICATED` | `UNAUTHENTICATED` |
| `PERMISSION_DENIED`, `LAST_CLUSTER_ADMIN` | `PERMISSION_DENIED` |
| `COLLECTION_NOT_FOUND`, `NODE_NOT_FOUND`, `CREDENTIAL_NOT_FOUND` | `NOT_FOUND` |
| `COLLECTION_EXISTS`, `CREDENTIAL_EXISTS` | `ALREADY_EXISTS` |
| `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, `STORAGE_QUOTA_EXCEEDED`, `OVERLOADED` | `RESOURCE_EXHAUSTED` |
| `UNAVAILABLE` | `UNAVAILABLE` |
| `TIMEOUT` | `DEADLINE_EXCEEDED` |
| `INTERNAL` | `INTERNAL` |
| `REQUEST_TOO_LARGE`, `STATEMENT_TOO_LARGE`, `RESPONSE_TOO_LARGE` | `OUT_OF_RANGE` |
| `NODE_NOT_UP`, `NODE_NOT_DOWN`, `DECOMMISSION_WOULD_UNDER_REPLICATE`, `REMOVAL_WOULD_LOSE_DATA` | `FAILED_PRECONDITION` |
| Every other code: syntax, values and limits of a request | `INVALID_ARGUMENT` |

Clients read `code` from `ErrorDetail`, never the gRPC status (UX-001 Accessibility).

### Permissions of the operations

`security` decides permissions (DES-012). Each operation is in one of three classes, which set where the check happens:

| Class | Operations | Needs |
|---|---|---|
| **A**: needs cluster admin and acts on no existing collection | `CreateCollection`, `CreateCredential`, `ListCredentials`, `RevokeCredential`, `SetRateLimit`, `SetRequestQuota`, `ListStorageQuotas`, `ReadAuditLog`, `GetClusterStatus`, `DecommissionNode`, `CancelDecommission`, `RemoveNode`, and `GrantPermission` or `RevokePermission` with `cluster_admin: true` | Cluster admin. Without it, `PERMISSION_DENIED` before any name is looked up (REQ-017 AC10) |
| **B**: acts on one existing collection | `Get`, `Search`: `read`. `Put`, `Delete`: `write`. `Query`: the permission of the statement kind, known after parsing (step 6). `DescribeCollection`: any. `ListPermissions`, and `GrantPermission` or `RevokePermission` with a `collection`: `admin`. `DropCollection`, `SetStorageQuota`: cluster admin | No permission on the collection: `COLLECTION_NOT_FOUND`, as if it did not exist (REQ-017 AC5). Some but not this one: `PERMISSION_DENIED` naming it (REQ-017 AC1) |
| **C**: any valid credential | `ListCollections`, `GetMyPermissions` | Nothing more |

`CreateCredential` checks the collections in its `permissions[]` only after cluster admin, and answers `COLLECTION_NOT_FOUND` for one that does not exist (UX-002).

### Order of checks

Each request passes these steps in this order. The first that fails answers.

| Step | Check | Error |
|---|---|---|
| 1 | The node has a lease (DES-009). Without one, see Limited mode | `UNAVAILABLE`, second message of UX-001 |
| 2 | The credential is valid (DES-012). A failure is audited first (see Audit) | `UNAUTHENTICATED` |
| 3 | The node has room for the request (see Limits) | `OVERLOADED` |
| 4 | Rate limit and daily quota of the credential (`Allowances.take`, DES-009). Not for administration by a cluster admin (REQ-019 AC5). `NoMajority` from it gives `UNAVAILABLE` | `RATE_LIMITED`, `REQUEST_QUOTA_EXCEEDED`, with `retry_after_ms` |
| 5 | The message is at most 16 MiB, from its length before it is read (ADR-010), and its length fits the memory for bodies (see Limits) | `REQUEST_TOO_LARGE`, `OVERLOADED` |
| 6 | A statement is at most 1 MiB and parses (DES-002) | `STATEMENT_TOO_LARGE`, `SYNTAX_ERROR` |
| 7 | Permission, by the classes above. Class C skips this step | `PERMISSION_DENIED`, `COLLECTION_NOT_FOUND` |
| 8 | The rest of the request (DES-002, and the operations of DES-008 and DES-009) | The codes of UX-001 and UX-002 |

- Steps 2 to 7 say nothing about any collection, so a caller without access learns nothing from them (REQ-017 AC5, AC10). Step 7 passes the collection id on (DES-002).
- **Before the answer** the lease is checked again (DES-009), for requests that were served under a lease; limited mode has none. If it has ended:
  - a change whose result already came back, from a shard or from the records group, is answered with that result. It is true whatever the node's copy says, so a new credential's secret is not lost;
  - a change whose result has not come back ends by the rule of DES-002: `TIMEOUT` with `outcome_unknown`. That holds for administration changes too;
  - a read or search ends with `UNAVAILABLE`, because it may have used an old copy.

### Audit

`api` records failures through `AuditLog.record` of `metadata`, before the client gets the answer (DES-009; REQ-020 AC1):

| Event | When |
|---|---|
| `auth.failed` | Step 2 fails |
| `permission.denied` | Step 7 fails, also when it answers `COLLECTION_NOT_FOUND` for a collection that exists (REQ-017 AC4) |
| Refused administration request | Step 8 refuses a change |

A name that does not exist is not audited (UX-002).

**When the event cannot be written,** DES-009 answers `UNAVAILABLE`. That would tell a caller without access that a collection exists. So a refusal that answers `COLLECTION_NOT_FOUND` keeps its answer, and its event is counted in memory as a combined event instead (REQ-020 AC10). Other refusals answer `UNAVAILABLE`, as DES-009 says.

### Limited mode

A node without a lease, also one that is still starting or recovering, answers only `GetClusterStatus` and `RemoveNode` (REQ-012 AC12; UX-002 flows O14, O15). It accepts for them:

- a cluster admin in its latest copy, checked as usual but without the lease; or
- the recovery secret of this node (DES-012), if its hash is not among the used secrets of the latest copy. The identity is `recovery:{node id}`. It allows these two operations only, and takes no allowance (REQ-016 AC9).

Every other request gets `UNAVAILABLE` with the second message of UX-001.

### Limits

`api` owns the limits of the node; `query` adds its own for shards (DES-002).

| Limit (proposed) | Beyond it |
|---|---|
| 10,000 requests under way on the node | `OVERLOADED` at once (REQ-008 AC8) |
| 1 GiB of request bodies, reserved by their length at step 5 before they are read; at most 64 MiB of it for one credential, and 128 MiB kept for cluster admins | `OVERLOADED` at once |
| A body that arrives slower than 64 KiB per second after its first 5 s | The call ends with `OVERLOADED`, and its reservation is freed |
| 10,000 client connections, and 256 from one address | New connections are refused during the handshake |
| TLS handshake, or in development mode the first bytes, within 5 s; at most 64 at once, and 8 from one address | The connection closes |
| 8 KiB of headers on a call | The call is refused before its message |
| 100 calls at a time on one connection | Further calls wait, as gRPC does |
| HTTP/2 control frames: at most 100 reset streams, 10 pings and 10 settings frames per second on one connection | The connection closes |
| A connection idle for 5 minutes, or open for 1 hour | Closed gracefully; the client opens a new one |
| 64 MiB for a response | `RESPONSE_TOO_LARGE` (REQ-008 AC7; DES-002) |

For these limits, an IPv6 address counts by its first 64 bits. The limits for one address keep one source from taking every connection or handshake. Many addresses together, such as a botnet, can still fill the node; GUIDE-002 tells operators to put the client port behind a firewall or load balancer that limits them, and to keep a path for themselves.

### Which module answers

| Operations | Module |
|---|---|
| `Put`, `Get`, `Delete`, `Search`, `Query` | `query` (DES-002) |
| `CreateCollection`, `DropCollection`, `DescribeCollection`, `ListCollections` | `metadata` for the records, `cluster` for the shards (DES-009, DES-006) |
| Credentials, permissions, limits, quotas, `ReadAuditLog`, `GetMyPermissions`, `ListPermissions` | `metadata` (DES-009) |
| `GetClusterStatus`, `DecommissionNode`, `CancelDecommission`, `RemoveNode` | `cluster` (DES-008) |

`record_count` of `DescribeCollection` and `used` of `ListStorageQuotas` come from the readiness table (DES-010), so they may lag by about a second (ADR-019).

### Settings

Each module reads its group of settings through a configuration record (STD-003 rule 7). The groups belong to the modules of ARCH-001:

| Settings of UX-002 | Module | Design |
|---|---|---|
| `artemis.storage.*` | `storage` | DES-005 |
| `artemis.client.*` | `api` | This design |
| `artemis.cluster.*`, `artemis.rebalance.*` | `cluster` | DES-006, DES-008. `node` passes node id, addresses and seeds to `metadata` and `transport` |
| `artemis.security.*`, `artemis.tls.*` | `security` | DES-012 |
| `artemis.audit.*` | `metadata` | DES-009 |
| `artemis.replication.*` | `replication` | DES-007. `node` passes `lease-reads` to `metadata` as well (DES-009) |
| `artemis.monitoring.*`, `artemis.observability.*` | `observability` | DES-011 |

`node` checks them all before anything starts (REQ-014 AC7):

1. Every key under `artemis.` in the configuration file must belong to a record. An unknown one stops start-up with the message "Unknown setting" of UX-002.
2. Every value is checked against its rule, from either source. An invalid one stops start-up with "Invalid setting value", or "Invalid secret" for the two secrets, which never show the value.
3. An environment variable that starts with `ARTEMIS_` and matches no setting is logged with "Unknown environment variable", and start-up goes on.

### Start-up

```mermaid
flowchart TB
    A[Read and check settings] --> B[Load certificates]
    B --> C[Open data directory and lock it]
    C --> D[Monitoring port: live, not ready]
    D --> E[Identity: form, join, or ask the members]
    E --> F[Node port]
    F --> H[Client port, limited mode]
    H --> G[Open replicas, half the cores at a time]
    G --> I[Lease and replicas ready: full service]
```

| Step | Failure stops start-up with (UX-002) |
|---|---|
| Settings | "Unknown setting", "Invalid setting value", "Invalid secret", "Node id missing" |
| Certificates | "Certificate setting missing", "Certificate unreadable at start", "Certificate expired at start", "Certificate not yet valid", "Certificate of another authority", "Key does not match", "Certificate names no node", "Node id does not match" |
| Data directory | "Data directory in use", "No hard links", "Unknown file version", "Node id does not match" (the data directory names another node) |
| Identity | "Former member returns" (the node was removed, DES-009) |
| Ports | "Invalid setting value", naming the address that could not be bound |
| Distances | "Distance check failed", when the plain distance functions differ from their known answers (DES-003) |
| Memory | "Invalid setting value" for `artemis.storage.memory-mib`, when it is not below the machine's memory, or above Java's limit of direct memory. The start script sets that limit to 64 TiB (proposed), so only the first applies unless `JAVA_OPTS` lowers it (ADR-004). The node reads the limit as the option `MaxDirectMemorySize` of the HotSpot diagnostic bean; 0 means the option is not set, and the limit is then the heap's maximum |

- **Identity never waits for a majority.** A node that knows its identity goes on to the node port and the client port at once. Asking the members (DES-009) goes on in the background; until it ends the node has no lease.
- **The client port** therefore opens before the replicas, in limited mode. `GetClusterStatus` and `RemoveNode` work while replicas recover (REQ-012 AC12). Other requests get `UNAVAILABLE` until the node is ready.
- **Warm-up.** Before it reports ready, the node runs the distance, code and checksum functions on generated data. It stops when the compiler has optimized them, or after 10 s (proposed; ADR-001).
- **Recovered** means, for a replica, that its log is applied, its graph is open (DES-004), and the node's warm-up is done. Readiness reports `warming up` meanwhile (UX-002).
- **Ready** when the node has joined, has a lease, has warmed up, and each of its replicas is recovered or reported offline (REQ-015 AC4, AC6). A node with no replicas also waits for its warm-up. It logs "Node ready" of UX-002, and from then on serves everything.
- **No credential yet:** while the cluster has none, every request gets `UNAUTHENTICATED`, and a node without `artemis.security.initial-admin-secret` logs "No first credential" (REQ-016 AC5).

### Development mode

With `artemis.tls.allow-plaintext-clients` (REQ-018 AC1):

| Certificate settings | Seeds | Outcome |
|---|---|---|
| None | None | One-node cluster without a node port; the client port accepts only plaintext (REQ-018 AC5) |
| None | Some | Start-up stops with "Certificate setting missing", because a node port needs a certificate |
| All three | Any | Client port accepts TLS and plaintext |
| Some | Any | Start-up stops with "Certificate setting missing" |

With all three, TLS and plaintext share the client port, and the first bytes of a connection show which. A connection whose first bytes are neither TLS nor HTTP/2 closes within the 5 s of the handshake.

Start-up logs "Plaintext enabled" (REQ-018 AC2). Authentication still applies (REQ-016 AC6).

### Readiness

`/health/ready` (UX-002) answers from `node`, which asks `metadata` and `replication` (ARCH-001):

| State | Answer |
|---|---|
| Not joined | 503 `not joined: {reason}` |
| Joined, replicas still recovering | 503 `recovering shards: {n} of {total} done` |
| No lease | 503 `not serving: cluster records cannot be confirmed` |
| Shutting down | 503 `shutting down` |
| The node's certificate has expired (DES-012) | 503 `certificate expired` |
| Otherwise | 200, with the shards that are offline because they are damaged |

### Shutdown

On `SIGTERM`, or when the operator stops the service:

1. Readiness becomes 503 at once, so load balancers stop sending. The client port takes no new calls.
2. The node hands over leadership of each shard it leads, and of the records group if it leads that (DES-007), for up to 10 s (proposed).
3. Requests under way finish, for up to 30 s (proposed). Those still running then end as DES-002 says: a write that was sent with `TIMEOUT` and `outcome_unknown`, everything else with `UNAVAILABLE`.
4. Replicas stop taking entries. Then logs are synced, and each replica records that it ended cleanly (DES-007 `run`).
5. Connections close, and the process ends.

`node` installs its own handler for the stop signal, so a second `SIGTERM` ends the process at once. So do a stop signal during start-up and a total of 60 s (proposed). The next start then recovers as after a crash.

## Constraints

- ADR-001, ADR-007, ADR-010, ADR-013, ADR-015, ADR-018, ADR-019.
- UX-001 and UX-002 for operations, fields, codes, messages and settings.
- ARCH-001 for the order of checks and the wiring of interfaces.
- STD-003 for code; today's `Application` stays the entry point of `node`.

## Security

- **TLS** on the client port (DES-012). Plaintext only in development mode, with a warning (REQ-018 AC1, AC2).
- **Every request** has a credential and passes the order of checks before any data is touched (REQ-016 AC1).
- **Nothing about a collection** leaks from the codes of steps 2 to 7, also when the audit file fails (REQ-017 AC5, AC10). The time a refusal takes may still differ, because only a denial is written to the audit file; see Open questions.
- **Sizes and abuse** are limited before reading (Limits).
- **Secrets** from settings and requests follow DES-012; logs never hold them, and no handler logs request headers or bodies.
- **Audit** of failed logins, denials and refused administration happens before the answer (REQ-020 AC1).

## Failure handling

| Failure | What happens | What the client sees |
|---|---|---|
| A module throws an unexpected exception | The request ends; the node logs it with the request id | `INTERNAL` with the request id |
| The node loses its lease | Limited mode; requests under way end as Order of checks says | `UNAVAILABLE`, or `TIMEOUT` with `outcome_unknown` for a sent write |
| The node is too busy | Refused at once | `OVERLOADED` |
| The deadline passes | The modules stop; DES-002 decides the answer | `TIMEOUT` |
| The audit file cannot be written | As Audit says | `UNAVAILABLE`, or `COLLECTION_NOT_FOUND` |
| Shutdown | As above | `UNAVAILABLE`, then a closed connection |

## Performance

| What | Budget at p95 (all proposed) |
|---|---|
| `api`'s own work: receive, check, answer (ARCH-001) | 2 ms |
| Steps 1 to 7 for a request with a valid key | 20 µs |
| Start-up of a node without data, to ready | 5 s |
| Client port open after start, with data | 5 s, before the replicas are recovered |
| Start-up with data, to ready | REQ-009 AC6, as DES-005 budgets it |
| Shutdown | 40 s at most, normally under 5 s |

## Testing

| What | Criteria | How |
|---|---|---|
| Every operation | REQ-008 AC1, AC2 | Each operation of UX-001 and UX-002 over gRPC: request id in the answer and in the log; each code with its gRPC status |
| Order of checks | REQ-008 AC3; REQ-016 AC1; REQ-017 AC1, AC5, AC10; REQ-019 AC1, AC3, AC5 | A request that breaks several checks gets the error of the first one; every operation against every kind of caller, by the class table; `Query` with each statement kind against each permission |
| Sizes and deadlines | REQ-008 AC4 to AC7 | Just over 16 MiB, 1 MiB of statement, a missing deadline, 0 and 600,001, a gRPC deadline only, a response over 64 MiB |
| Overload and abuse | REQ-008 AC8 | Requests beyond each limit get `OVERLOADED` at once; many large slow bodies from one credential; 64 stalled handshakes from one address; a flood of idle and slow connections from one address and from many, rapid resets and pings: a client from another address still gets through |
| Limited mode | REQ-012 AC12; REQ-016 AC8, AC9 | Cut the node off, and restart it while its replicas recover: only the two operations work, with a cluster admin or an unused recovery secret; a used one is refused |
| Lease lost during a request | REQ-011 AC5; REQ-016 AC8 | The lease ends after a write or `CreateCredential` was sent: with its result back, the result; without it, `TIMEOUT` with `outcome_unknown` |
| Signals | REQ-009 AC1 | A stop signal at each step of start-up |
| Settings | REQ-014 AC7 | Unknown key in the file, unknown variable, each invalid value, each secret: message and outcome |
| Start-up and readiness | REQ-015 AC4, AC6; REQ-016 AC5, AC6; REQ-018 AC1, AC2, AC5 | Each state of readiness; each start-up failure of UX-002; development mode with none, some and all certificates, and with seeds but no certificates; a plaintext client in normal mode is refused; no first credential |
| Audit | REQ-020 AC1, AC4, AC10; REQ-017 AC4, AC5 | A failed login, a denial and a refused change each have their event before the answer; with the audit file unwritable, the answer for a caller without access is the same as for a missing name |
| Unexpected exception | REQ-008 AC3 | `INTERNAL` with the request id, and the log line |
| Shutdown | REQ-009 AC1 | Stop under load: no acknowledged write lost; leaders moved; clean end recorded; a second `SIGTERM` and the 60 s limit |

## Open questions

- (smari) A refusal of a caller without access writes an audit event, and a missing name does not, so the answer to the first may take a few milliseconds longer. Accept that (proposed), or write an event for missing names too? REQ-017 already asks about response times.
- (smari) Confirm the request id of 16 random bytes in base32 (proposed).
- (smari) Confirm the limits (proposed): deadlines from 1 to 600,000 ms; 10,000 requests and 1 GiB of bodies; 10,000 connections and 256 from one address; handshakes of 5 s, 64 at once.
- (smari) Confirm also (proposed): 8 KiB of headers, 100 calls on a connection, the HTTP/2 frame limits, 5 minutes idle and 1 hour open, 8 handshakes from one address, 64 MiB of bodies for one credential, 128 MiB kept for cluster admins, and 64 KiB per second.
- (smari) Confirm the shutdown times (proposed): 10 s for handing over, 30 s for requests, 60 s in all, and the budgets.
- (smari) Confirm a warm-up of at most 10 s before a node reports ready (proposed).
