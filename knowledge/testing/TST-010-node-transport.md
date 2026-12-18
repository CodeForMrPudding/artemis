---
id: TST-010
type: test-spec
title: Messages between nodes — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-008, REQ-011, REQ-012, REQ-014, REQ-018, REQ-021]
  designs: [DES-010]
  ux: [UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The `transport` module of DES-010: the four connections to each peer, identity and membership checks, messages and their sizes, deadlines and retries, bulk data, queues, the readiness table and the context keys of DES-011. The wire protocol between nodes is a protected area (AGENTS.md), so every check on bytes from the network has a case.

What a message means belongs to its module; TST-007, TST-008 and TST-009 test that.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-008 AC4 | U-6, S-3 |
| REQ-008 AC5 | U-7, U-8 |
| REQ-008 AC7 | U-6 |
| REQ-008 AC8 | U-8, U-9 |
| REQ-011 AC4 | U-9, I-1, I-2, P-2 |
| REQ-012 AC4 | U-10 |
| REQ-012 AC5 | U-10, P-4 |
| REQ-012 AC11 | U-4 |
| REQ-014 AC1 | U-3 |
| REQ-014 AC2 | U-3 |
| REQ-014 AC3 | U-3 |
| REQ-018 AC3 | U-1, S-1 |
| REQ-018 AC4 | U-11 |
| REQ-018 AC6 | U-1 |
| REQ-018 AC7 | U-3, U-4 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Identity | Certificates of another authority, with another node id, without the name `urn:artemis:node:<id>`, and expired | Each refused during the handshake; "Peer refused" of UX-002 at most once a minute for each address |
| U-2 | Connections | Control, Entries, Requests and Bulk to one peer | Four separate connections; heartbeats never wait behind entries or bulk data |
| U-3 | Strangers | A node without identity: `Hello` with its node id, then only the four calls it may make. A call before `Hello`, a first message over 4 KiB, a `Hello` after 5 s, many connections at once | The four calls work; everything else is refused or closed |
| U-4 | Membership | A removed node, a node of another cluster, an old start number, a start number far too high, a member removed while connected | `NotMember`, `WrongCluster`, `OldStart`, refused; the removed member loses its connections |
| U-5 | Restarted node | Messages that arrive late on the connection from before a restart (DES-007 step 4) | Dropped |
| U-6 | Sizes | One message just over each limit of DES-010; counts that do not fit the bytes left | `Refused`, logged with type and sender, counted in a metric |
| U-7 | Deadlines | A call with less than 10 ms left; a deadline that passes after sending | `DeadlinePassed` and not sent; `AnswerLost`, and the call cancelled on both sides |
| U-8 | Retries | A repeatable and a non-repeatable call after `NotSent` and after `AnswerLost`, near the deadline | Only repeatable calls are repeated, only after those two outcomes, never after the deadline |
| U-9 | Queues and limits | Fill each queue; 16 open calls to one node; 256 from all members with 32 kept for `cluster` | The outcomes of Queues and Failure handling; a call waits until its deadline instead of failing at once |
| U-10 | Bulk data | Several moves at once at the rate the operator set; a stream that stops | The rate holds within 10% over a minute; a stopped stream closes after 30 s and the move starts again |
| U-11 | Certificate change | Replace the files during load; change the authority; files that cannot be loaded | New connections use the new files; no request fails; a bulk stream is not cut. A new authority closes all connections. Files that cannot be loaded: the current certificate stays |
| U-12 | Renewal | Messages on Control and Entries while a connection is renewed | Their order is kept |
| U-13 | Readiness table | Changes, removed replicas and a change of leader | Every node ends with the leader's table; a new leader's table is fetched whole |
| U-14 | Context keys | `artemis-request-id` and `traceparent` of the right form, too long, and of a wrong form | Accepted; or dropped while the call goes on |
| U-15 | Breaks | Break each connection; a peer that stops answering pings | Waiting calls fail with `AnswerLost`, calls made while closed with `NotSent`; closed after 2 s without pings |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-018 AC3, AC7 | Start a node with a certificate of another authority, then one of the right authority that is not a member | The first cannot connect; the second can only ask to join |
| F-2 | REQ-014 AC2, AC3 | Start three nodes with each other's addresses, then a fourth with one address | One cluster of four; no node restarts |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `transport` and `replication` under load | A follower that stops reading entries, one group whose handler stalls on Control, and a snapshot at full rate | Heartbeats of the other groups stay within 50 ms |
| I-2 | Members under a flood | Strangers fill all their slots and stall their handshakes | A member that lost its connection opens it again at once |
| I-3 | `transport` in a native image | U-1 to U-15 | The same results |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Encryption | Capture traffic between two nodes | Only TLS 1.3; no plaintext |
| S-2 | Speaking for another | A message naming a replica of another node | Refused (DES-007) |
| S-3 | Memory from strangers and members | A stranger sends 64 MiB on `Join` and opens many connections; Protocol Buffers nested 100 and 101 levels; each size field at its limit and past it; allocated bytes counted as in TST-013 S-3 | The node stays within the memory DES-010 states; the valid messages are accepted, the others refused before memory is taken from their sizes |
| S-4 | Data in logs | Refused messages with marker bytes in their content | Logs name node ids, addresses and message types, never content |

## Performance

Budgets of DES-010 (proposed), on the reference cluster.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | A call that does nothing: 200 µs at p95; checks for each message: 2 µs | Steady calls | Within the budgets |
| P-2 | Heartbeat delay 50 ms at p99, also with a follower that stopped reading | 10,000 groups to one node | Within the budget |
| P-3 | Entries for 5,000 puts per second: 16 MiB per second to each follower, under 5% of a core | REQ-021 AC3 load | Within the budget |
| P-4 | A snapshot at 50 MiB per second: under 10% of a core on each side | One move | Within the budget, also in a native image |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O13 Rotate certificates | Replace certificate files on each node in turn under load | No request fails; "Certificate reloaded" with its expiry |

## Test data and environments

- Test certificate authorities and node certificates made for each run: valid, expired, of another authority, without the node name.
- Nodes in one test process with real gRPC and TLS, and the reference cluster for the budgets.
- No real data and no secrets.
