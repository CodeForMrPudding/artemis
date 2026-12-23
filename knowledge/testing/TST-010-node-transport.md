---
id: TST-010
type: test-spec
title: Messages between nodes — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-008, REQ-011, REQ-012, REQ-014, REQ-018, REQ-021]
  designs: [DES-010]
  ux: [UX-002]
  changes: [CR-002, CR-004, CR-006]
  tests: []
---

## Scope

The `transport` module of DES-010: the four connections to each peer, identity and membership checks, messages and their sizes, deadlines and retries, bulk data, queues, the readiness table and the context keys of DES-011. The wire protocol between nodes is a protected area (AGENTS.md), so every check on bytes from the network has a case.

What a message means belongs to its module; TST-007, TST-008 and TST-009 test that.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-008 AC4 | U-6, S-3 |
| REQ-008 AC5 | U-7, U-8 |
| REQ-008 AC7 | U-6 |
| REQ-008 AC8 | U-8 |
| REQ-011 AC4 | U-2, U-9, I-1, I-2, P-2 |
| REQ-012 AC4 | U-10 |
| REQ-012 AC5 | U-10, P-4 |
| REQ-012 AC11 | U-4a |
| REQ-014 AC1 | U-3 |
| REQ-014 AC2 | U-3, F-2 |
| REQ-014 AC3 | U-3, F-2 |
| REQ-018 AC3 | U-1, S-1, F-1 |
| REQ-018 AC4 | U-11 |
| REQ-018 AC6 | U-1, U-3d |
| REQ-018 AC7 | U-3, U-4, U-4b, F-1 |
| REQ-021 AC3 | P-3 |
| REQ-021 AC2 | U-16 |
| REQ-021 AC10 | P-5 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | Identity | Certificates of another authority, with another node id, without the name `urn:artemis:node:<id>`, and expired | Each refused during the handshake; "Peer refused" of UX-002 at most once a minute for each address |
| U-2 | Connections | Control, Entries, Requests and Bulk to one peer | Four separate connections; heartbeats never wait behind entries or bulk data |
| U-3 | Strangers | A node without identity: `Hello` with its node id, then only the four calls it may make; a call before `Hello`; a stranger's call of another type: Raft, Requests or Entries | The four calls work; the early call is refused; refused |
| U-3a | Limits before `Hello`, at the limit and past it | A `Hello` of 4,096 and 4,097 bytes; TLS and `Hello` done at 4.9 s and 5.1 s; a second stream before acceptance; 8 and 9 connections for one member; 16 and 17 from other addresses, 2 and 3 from one; 16 and 17 handshakes at once | The first of each pair works; the second is refused or closed; members still connect while strangers fill their slots |
| U-3b | Calls of strangers | 4 and 5 connections without identity; a second call on one; a call asking for a deadline over 10 s | The 5th refused; the second call waits; the deadline is 10 s |
| U-3c | Calls of members | 16 and 17 calls on Requests, 4 and 5 on Bulk; 256 from all members, with searches filling 224; 1 GiB of messages not handled | The 17th and 5th wait; `cluster` and `metadata` calls still go through the 32 kept for them; further calls wait and bulk data is not read |
| U-3d | `Hello` that names another node | A member's and a stranger's certificate for node A with a `Hello` naming B; after an accepted `Hello`, a message that names another node | Refused; nothing accepted on that connection; the later message refused |
| U-4 | Membership | A removed node; a node of another cluster; an old start number; an equal start number; start numbers of 2⁶² and 2⁶² + 1; a higher start number; a member removed while connected | `NotMember` with the records epoch and whether it was removed; `WrongCluster`, and the connection closes; `OldStart`; the equal one accepted; accepted and `BadStart`; learnt, and older connections of that member closed with what waits on them dropped; its connections closed |
| U-4a | Records epoch | An older epoch; a newer one that the sender's records prove; a forged newer one; epochs of 2⁶² and 2⁶² + 1; many newer epochs from one sender; newer epochs from one sender 59.9 s and 60 s after the last fetch | `OldRecords` with the newer epoch; handled, and believed after the records are fetched and checked; handled, but nothing changes until checked; accepted and refused; one fetch at a time for each sender and one a minute; the first does not fetch, the second does |
| U-4b | Nodes whose copy is not confirmed | A node with an unconfirmed copy; a node that has just joined; Raft messages for a group it does not hold, from a member its `Join` answer did not name, and a removal step from a node that is not a member | Only Raft messages of its own groups and `StartQuestion`, and removal steps from members; Raft messages only from the members its `Join` answer named; each refused |
| U-5 | Restarted node | Messages that arrive late on the connection from before a restart (DES-007 step 4) | Dropped |
| U-6 | Sizes | One message just over each limit of DES-010; counts that do not fit the bytes left; a message that cannot be decoded | `Refused`, logged with type and sender, counted in a metric; `IOException` (STD-003 rule 4) |
| U-7 | Deadlines | A call with less than 10 ms left; a deadline that passes after sending; calls with 10 ms and 9 ms left | `DeadlinePassed` and not sent; `AnswerLost`, and the call cancelled on both sides; the first sent, the second fails with `DeadlinePassed` |
| U-8 | Retries | A repeatable and a non-repeatable call after `NotSent` and after `AnswerLost`, near the deadline; a call answered `Overloaded` | Only repeatable calls are repeated, at most twice after 10 ms and 100 ms, only after those two outcomes, never after the deadline. `Overloaded` is never repeated and goes to the caller, which answers `OVERLOADED` (REQ-008 AC8) |
| U-9 | Queues | Fill each queue of DES-010: 64 MiB of entries to one node; 4 MiB of Control to one node; 16 open calls to one node; 8 MiB not yet handled for one group, on Entries, Bulk and Control | No more entries sent to that node until it drains; a newer heartbeat of a group replaces an older one, other messages wait; the 17th call waits until its deadline; Entries and Bulk stop reading that stream only, Control drops and counts the message of that group while others go on. The limits that answer the client at once are those of DES-001 and DES-002 |
| U-10 | Bulk data | Several moves at once at the rate the operator set; a stream that stops; a piece whose checksum fails; a piece over 1 MiB; a piece of exactly 1 MiB; a stream silent for 29.9 s and for 30 s | The rate holds within 10% over a minute; a stopped stream closes after 30 s and the move starts again; the failed piece ends the transfer; the large piece is refused before memory is taken; accepted; the first stays open, the second closes |
| U-11 | Certificate change | Replace the files during load; change the authority; files that cannot be loaded; an authority added to the file; connections open for 50 to 70 minutes | New connections use the new files; no request fails; a bulk stream is not cut. A new authority closes all connections. Files that cannot be loaded: the current certificate stays; adding an authority closes none; each connection is renewed in that window, the new one opened before the old one is asked to stop taking calls |
| U-12 | Renewal | Messages on Control and Entries while a connection is renewed | Their order is kept |
| U-13 | Readiness table | Changes, removed replicas and a change of leader | Every node ends with the leader's table; a new leader's table is fetched whole |
| U-14 | Context keys | `artemis-request-id` and `traceparent` of the right form, too long, and of a wrong form | Accepted; or dropped while the call goes on |
| U-15 | Breaks | Break each connection; a peer that stops answering pings; repeated failures to open again; pings; answers to a ping after 1.9 s and 2 s; connections open 9.9 s and 10 s before they break | Waiting calls fail with `AnswerLost`, calls made while closed with `NotSent`; closed after 2 s without pings; reopened after 100 ms, doubling to 5 s with up to 20% random, from 100 ms again only after 10 s open; a ping each second; closed at 2 s only; the delay starts again from 100 ms only after 10 s open |
| U-16 | Graph messages | Link batches on the Entries stream; a `rowNames` answer of 100,000 short keys, and of long keys that reach 64 MiB; a graph file in pieces; a search message naming several shards | Each carried as DES-010 says; the long `rowNames` answer stops at 64 MiB and the follower asks for the rest; one answer per search message |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-018 AC3, AC7 | Start a node with a certificate of another authority, then one of the right authority that is not a member | The first cannot connect; the second can only ask to join |
| F-2 | REQ-014 AC2, AC3 | Start three nodes with each other's addresses, then a fourth with one address | One cluster of four; no node restarts |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `transport` and `replication` under load | A follower that stops reading entries, one group whose handler stalls on Control, and a snapshot at full rate | Heartbeats of the other groups stay within 50 ms |
| I-2 | Members under a flood | Strangers fill all their slots and stall their handshakes | A member that lost its connection opens it again after the delay of U-15, without waiting for a stranger's slot |
| I-3 | ~~`transport` in a native image~~ | Retired by CR-004. ADR-001 dropped the native image | — |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Encryption | Capture traffic between two nodes; a peer offering TLS 1.2, or an ALPN other than `h2`; a certificate with the wrong host name | Only TLS 1.3, no plaintext; the first two refused; host names not checked |
| S-2 | Speaking for another | A message naming a replica of another node | Refused (DES-007) |
| S-3 | Memory from strangers and members | A message of exactly 65 MiB and of 65 MiB + 1, refused from its length before the rest is read; a stranger sends 64 MiB on `Join` and opens many connections; Protocol Buffers nested 100 and 101 levels; each size field at its limit and past it; allocated bytes counted as in TST-013 S-3 | The node stays within the memory DES-010 states; the valid messages are accepted, the others refused before memory is taken from their sizes |
| S-4 | Data in logs, errors and metrics | Refused messages with marker bytes in their content | Logs, errors and metric labels name node ids, addresses and message types, never content |

## Performance

Budgets of DES-010 (proposed), on the reference cluster.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | A call that does nothing: 200 µs at p95; checks for each message: 2 µs | Steady calls | Within the budgets |
| P-2 | Heartbeat delay 50 ms at p99, also with a follower that stopped reading; heartbeats of 10,000 groups in one message of about 400 KiB each 200 ms | 10,000 groups to one node | Within the budgets |
| P-3 | Entries for 5,000 puts per second: 16 MiB per second to each follower, under 5% of a core | REQ-021 AC3 load | Within the budget |
| P-4 | A snapshot at 50 MiB per second: under 10% of a core on each side | One move | Within the budget |
| P-5 | A search message between two zones and its answer of k = 10: 2.0 ms at p99 (proposed) | The cloud reference cluster over three zones (TST-014 P-14) | Within the budget |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O13 Rotate certificates | Replace certificate files on each node in turn under load | No request fails; "Certificate reloaded" with its expiry |

## Test data and environments

- Test certificate authorities and node certificates made for each run: valid, expired, of another authority, without the node name.
- Nodes in one test process with real gRPC and TLS, and the reference cluster for the budgets.
- No real data and no secrets.
