---
id: TST-001
type: test-spec
title: Client API and the node — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-008, REQ-009, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  designs: [DES-001]
  ux: [UX-001, UX-002]
  changes: [CR-002, CR-004, CR-005, CR-006, CR-009]
  tests: []
---

## Scope

The `api` and `node` modules of DES-001: the gRPC service with every operation of UX-001 and UX-002, the request id and deadline, the classes of permissions, the order of checks, audit of refusals, limited mode, the limits of the node, settings, start-up, development mode, readiness and shutdown. The client wire protocol is a protected area (AGENTS.md), so every limit on bytes from clients has a case.

How `security` checks secrets and certificates is in TST-012; what `query` does with a request is in TST-002.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-008 AC1 | F-1 |
| REQ-008 AC2 | F-1, U-1 |
| REQ-008 AC3 | U-2, U-14 |
| REQ-008 AC4 | U-6 |
| REQ-008 AC5 | U-7; `TIMEOUT` and its flag in TST-002 U-13 and U-23 |
| REQ-008 AC6 | U-7 |
| REQ-008 AC7 | U-6 |
| REQ-008 AC8 | U-8, U-9, S-2 |
| REQ-009 AC1 | U-17, U-18, F-4 |
| REQ-009 AC6 | Not tested here: TST-005 P-7 |
| REQ-011 AC5 | U-11 |
| REQ-012 AC12 | U-10 |
| REQ-014 AC7 | U-12, U-20 |
| REQ-015 AC4 | U-15, U-19 |
| REQ-015 AC6 | U-15 |
| REQ-016 AC1 | U-3, U-4, F-3 |
| REQ-016 AC5 | U-13 |
| REQ-016 AC6 | U-13, U-16 |
| REQ-016 AC8 | U-10, U-11 |
| REQ-016 AC9 | U-10 |
| REQ-017 AC1 | U-3, U-4 |
| REQ-017 AC4 | U-5 |
| REQ-017 AC5 | U-3, U-5 |
| REQ-017 AC10 | U-3 |
| REQ-018 AC1 | U-16, F-2 |
| REQ-018 AC2 | U-16 |
| REQ-018 AC5 | U-16 |
| REQ-019 AC1 | U-4 |
| REQ-019 AC3 | U-4 |
| REQ-019 AC5 | U-4 |
| REQ-020 AC1 | U-5 |
| REQ-020 AC4 | U-5 |
| REQ-020 AC10 | U-5 |

## Unit

Unit cases run `api` and `node` against fakes of the lower modules, with a settable clock, and over real gRPC where they say so.

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Request id | Every response, success and error; every log line of the request | 16 random bytes in base32, the same in the response, in `ErrorDetail` and in the log |
| U-2 | Errors | Each code of UX-001 and UX-002 | The gRPC status of the table of DES-001, and `ErrorDetail` with `code`, `message`, `retryable`, `request_id` and the extra fields |
| U-3 | Classes of permissions | Every operation against every kind of caller: none, another collection, read, write, admin, cluster admin; a collection that does not exist; `Query` with each statement kind; `CreateCredential` naming a missing collection | Class A: `PERMISSION_DENIED` before any name is looked up. Class B: `COLLECTION_NOT_FOUND` without any permission, the same as for a missing name; `PERMISSION_DENIED` naming the permission with some. Class C: allowed |
| U-4 | Order of checks | A request that breaks each pair of checks of the table; rate limit and daily quota, also for administration by a cluster admin; `NoMajority` from allowances | The error of the first check that fails; limits never refuse a cluster admin's administration; `UNAVAILABLE` for `NoMajority` |
| U-5 | Audit of refusals | A failed login, a denial, a denial answered `COLLECTION_NOT_FOUND`, a refused change, a missing name; the audit file unwritable for each | Each event written before the answer; none for the missing name. Unwritable: `UNAVAILABLE`, except the refusal answered `COLLECTION_NOT_FOUND`, which keeps its answer and is counted |
| U-6 | Sizes | Bodies of 16 MiB and one byte more, reserved from their length before reading; statements of 1 MiB and one byte more; responses of exactly 64 MiB and one byte more | The first of each pair accepted; then `REQUEST_TOO_LARGE`, `STATEMENT_TOO_LARGE` and `RESPONSE_TOO_LARGE`, with nothing executed for the first two |
| U-7 | Deadlines | No deadline; `deadline_ms` −1, 0, 1, 600,000 and 600,001; a gRPC deadline only | 30,000 ms; `INVALID_ARGUMENT` for −1, 0 and 600,001; the request ends 100 ms before the gRPC deadline |
| U-8 | Limits of the node | 10,000 requests under way and one more; 1 GiB of bodies and one byte more; 64 MiB for one credential and one byte more; bodies of other callers filling all but the 128 MiB kept for cluster admins | `OVERLOADED` at once past each limit. A cluster admin's body still fits in the 128 MiB kept for it; that reserve is the only exemption |
| U-8a | Slow bodies | Bodies at exactly 64 KiB per second, and below it, after the first 5 s; below it during the first 5 s | Only the body below the rate after 5 s ends with `OVERLOADED` |
| U-8b | Reservations always freed | Requests that end by success, error, client cancel, deadline, an exception and a dropped connection; connections and handshakes that end by close, reset, handshake timeout and error; then many threads racing at the limits of 10,000 requests and 1 GiB | After each, the counts of requests, reserved bytes, connections and handshakes return to what they were; under the race they never pass the limits and end at 0 |
| U-9 | Connections | 10,000 and 10,001 connections; 256 and 257 from one address | The last of each pair refused during the handshake |
| U-9a | Handshakes | 64 and 65 at once; 8 and 9 from one address; two addresses in one IPv6 /64 and two in different /64s; done at 4.9 s and 5.1 s; development-mode first bytes at 4.9 s and 5.1 s | The 65th and 9th close; one /64 counts as one address; the late ones close |
| U-9b | Headers and calls | Headers of 8 KiB and 8 KiB + 1; 100 and 101 calls on one connection | The large headers refused before the message; the 101st call waits |
| U-9c | HTTP/2 control frames | 100 and 101 reset streams, 10 and 11 pings, 10 and 11 settings frames in one second | The connection closes at the 101st, 11th and 11th |
| U-9d | Lifetime | Idle for 4:59 and 5:01 minutes; open for 1 hour | Closed gracefully after 5 minutes idle and after 1 hour |
| U-10 | Limited mode | Cut off the node, and restart it while replicas recover. Use a cluster admin from the last copy, an unused recovery secret, a used one, and any other operation | `GetClusterStatus` and `RemoveNode` work with the first two; the recovery secret acts as `recovery:{node id}` in the audit and takes no allowance; the used secret gets `UNAUTHENTICATED`; everything else gets `UNAVAILABLE` with the second message of UX-001 |
| U-11 | Lease lost during a request | The lease ends after a write, `CreateCredential` and another administration change were sent: with the result back, without it; a read | The result, with the secret of the credential; `TIMEOUT` with `outcome_unknown`; `UNAVAILABLE` for the read |
| U-12 | Settings | An unknown key in the file; an unknown `ARTEMIS_` variable; each invalid value from each source, among them `artemis.replication.lease-reads` at `yes`; each secret | "Unknown setting" stops start-up; the variable is logged and start-up goes on; "Invalid setting value"; "Invalid secret" without the value |
| U-13 | No first credential | A new cluster without `artemis.security.initial-admin-secret`, then with it | Every request `UNAUTHENTICATED` and "No first credential"; then the first cluster admin |
| U-14 | Unexpected exception | A lower module throws | `INTERNAL` with the request id, and the log line |
| U-15 | Readiness | Each state of DES-001: not joined with each reason, recovering, no lease, shutting down, certificate expired, ready with offline shards | The status and body of UX-002 for each |
| U-16 | Development mode | The four rows of the table of DES-001; a plaintext client in normal mode; first bytes that are neither TLS nor HTTP/2 | One-node cluster with plaintext only; "Certificate setting missing"; TLS and plaintext on one port; "Certificate setting missing". The plaintext client is refused; the odd connection closes within 5 s. "Plaintext enabled" is logged in development mode, and authentication still applies |
| U-17 | Start-up | Each step of the start-up of DES-001 failing with its message of UX-002; a stop signal at each step | Each message stops start-up; a stop signal during start-up ends the process, and the next start recovers as after a crash |
| U-18 | Shutdown | `SIGTERM` under load; a second `SIGTERM`; a shutdown that passes 60 s | Readiness 503 at once; leaders handed over; requests finish within 30 s, or end as DES-002 says; a clean end recorded. The second signal or 60 s end the process at once |
| U-18a | Shutdown steps | A new call after `SIGTERM`; a handover that cannot finish in 10 s; requests still running at 30 s; a kill between the log sync and the record of a clean end | The call refused; shutdown goes on after 10 s; a sent write ends `TIMEOUT` with `outcome_unknown`, others `UNAVAILABLE`; the next start recovers as after a crash |
| U-19 | Warm-up | A node that starts; one whose warm-up takes longer than 10 s | 503 `warming up` until the warm-up is done, at most 10 s; then `recovering shards` until every replica's graph is open or the replica is reported offline; then 200 |
| U-20 | Memory against Java's limit | `artemis.storage.memory-mib` at the machine's memory, and above it; `JAVA_OPTS` with `-XX:MaxDirectMemorySize=1g` below the setting; no option at all, as with `java -jar`; the default start on a machine of 128 GiB; with the limit raised, requests that would pass 1 GiB of reservations | "Invalid setting value" for the first four, the last read as the heap's maximum; the start script holds `-XX:MaxDirectMemorySize=64t`; the default start goes on; reservations stay within 1 GiB (ADR-004) |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-008 AC1, AC2 | Each operation of UX-001 and UX-002 over gRPC, through each node of a three-node cluster | Each works through any node; the request id in the answer and in the log |
| F-2 | REQ-018 AC1 | Connect with TLS 1.2, TLS 1.3 and plaintext in normal mode | Only TLS 1.3 is accepted |
| F-3 | REQ-016 AC1 | Each operation without a credential, and with a wrong one | `UNAUTHENTICATED`; nothing executed |
| F-4 | REQ-009 AC1 | Stop a node under load with `SIGTERM` | No acknowledged write lost; the clean end recorded |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `api`, `query`, `metadata`, `security` on three nodes | Every operation of UX-001 and UX-002 with each kind of caller | The codes and answers of UX-001 and UX-002 |
| I-2 | `node` start-up with data | Start a node whose replicas need recovery | The client port opens in limited mode within 5 s; readiness 200 once every replica is recovered or offline |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Nothing about a collection leaks | Steps 2 to 7 for a caller without access to an existing collection, and for a missing name, also with the audit file unwritable | The same code, message and fields, which decide pass or fail. The time is measured with 100,000 comparisons of each class, interleaved in random order on one idle core, and reported against the 1% threshold that smari set for the method on 2026-12-18. It does not decide, because DES-001 expects a denial to take longer while it writes its audit event (DES-001 Open questions) |
| S-2 | Floods from one address | Many large slow bodies from one credential; 64 stalled handshakes from one address; idle and slow connections, rapid resets and pings from one address | A client from another address still gets through |
| S-3 | Secrets and request text | Run every case with marker secrets and marker bytes in headers and bodies | No log line, error, metric or audit event holds a secret, a header or a body |
| S-4 | Memory from a request | Lengths of bodies and headers at their limits and past them, with allocated bytes counted as in TST-013 S-3 | Valid ones accepted; others refused before the body is read |

## Performance

Budgets of DES-001 (proposed), at p95.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | `api`'s own work 2 ms; steps 1 to 7 with a valid key 20 µs | 100 searches and 5,000 puts per second | Within the budgets |
| P-2 | Start-up without data to ready in 5 s; client port open with data in 5 s | Reference machine | Within the budgets |
| P-3 | Shutdown at most 40 s, normally under 5 s | Under load | Within the budget |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O1 Start a one-node cluster | Start one node with no seeds, with certificates and in development mode | Ready and serving every operation; the plaintext warning in development mode |
| UC-2 | UX-002 O0 First credential | Start with `artemis.security.initial-admin-secret` | The first cluster admin works; requests before it were refused |

The flows across several nodes are in TST-014.

## Test data and environments

- Fakes of the lower modules and a settable clock; real gRPC with test certificates made for each run.
- Three nodes in one test process for F- and I- cases; the reference machine for the budgets.
- Test secrets made for the run; no real data.
