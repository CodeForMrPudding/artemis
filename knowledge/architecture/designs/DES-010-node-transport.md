---
id: DES-010
type: design
title: Messages between nodes
status: approved
owner: smari
created: 2026-12-17
links:
  ux: [UX-002]
  requirements: [REQ-008, REQ-011, REQ-012, REQ-014, REQ-018, REQ-021]
  decisions: [ADR-004, ADR-006, ADR-011, ADR-012, ADR-017, ADR-021, ADR-022]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-011, DES-012, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-010]
  changes: [CR-002, CR-003, CR-004, CR-006]
  code: []
  tests: []
---

## Purpose

The `transport` module carries every message between nodes. It sets up mutual TLS, checks who sends, keeps heartbeats apart from bulk data, applies deadlines and retries, and refuses oversized or stale messages. What a message means belongs to the module that sends it.

| Criteria | Part of this design |
|---|---|
| REQ-018 AC3, AC4, AC6, AC7 | Identity, Membership checks |
| REQ-012 AC4, AC5 | Bulk data |
| REQ-012 AC11 | Membership checks: the records epoch |
| REQ-011 AC4 | Connections: heartbeats never wait behind data |
| REQ-008 AC4, AC5, AC7, AC8 | Messages, Sizes, Deadlines and retries |
| REQ-014 AC1 to AC3 | Identity: `Hello` of nodes without identity |

ADR-011 decides the method: gRPC with Protocol Buffers on the node port, with mutual TLS 1.3 and separate connections.

## Design

### Parts

```mermaid
flowchart LR
    R[replication] --> T[Transport]
    M[metadata] --> T
    Q[query] --> T
    C[cluster] --> T
    T --> P[Peer: four connections]
    P -- mutual TLS --> O[Other node]
    T -. MemberCheck .-> M
    T -. certificates .-> S[security]
```

`replication`, `metadata`, `cluster` and `query` use `transport` (ARCH-001). `transport` uses only `security`, and `metadata` answers its interface, so there is no cycle.

| Part | Job |
|---|---|
| `Transport` | Sends and receives for the other modules. One for each node |
| `Peer` | The connections to one other node, and its queues |
| `MemberCheck` | Declared here and implemented by `metadata` (ARCH-001): is a node a current member, with which start number, and what is the records epoch |

### Connections

Each node opens its own connections to each other member; answers come back on them. A pair of nodes therefore has eight connections, four in each direction.

| Connection | Streams and calls | Order |
|---|---|---|
| **Control** | One stream: group heartbeats, votes, read positions, questions for terms and loss numbers, lease questions and node heartbeats | Keeps order |
| **Entries** | One stream: log entries and their answers | Keeps order |
| **Requests** | One call for each request of `query`, `cluster` or `metadata` | None |
| **Bulk** | One stream for each snapshot | Keeps order |

- **Why four:** HTTP/2 shares one window for flow control among all streams of a connection. A follower whose disk stalls stops reading entries, and that window fills. Heartbeats therefore travel on a connection of their own, which nothing large shares (REQ-011 AC4). ADR-011 names three connections; this design splits the first in two.
- **Pings:** each connection sends a ping every second, and closes when no answer comes within 2 s (proposed). Raft does not wait for that, because it elects by its own timeouts (ADR-006).
- **Opening again:** after 100 ms, doubling up to 5 s, with a random part of up to 20% (proposed). The delay starts again from 100 ms only after a connection was accepted and stayed open for 10 s.

### Identity

1. The node's certificate must be signed by the cluster authority (`artemis.tls.ca`). That file may hold several authorities, so the authority can be changed without a gap. TLS 1.3 only, with the ALPN value `h2`.
2. The certificate names the node in a Subject Alternative Name of the form `urn:artemis:node:<node id>` (proposed). Both sides check it.
3. The side that opens the connection knows which member it wants, and refuses a certificate that names another one. Host names are not checked, because addresses change and node ids do not.
4. The first message on every connection is `Hello`. Nothing else is accepted before the receiver has accepted it.

**Before `Hello`.** The TLS handshake and the `Hello` must both be done within 5 s of the connection (proposed); otherwise it closes. A `Hello` has at most 4 KiB, and the connection allows one stream until it is accepted. Connections from the addresses of current members are counted apart from all others:

| Without an accepted `Hello` (proposed) | From addresses of current members | From other addresses |
|---|---|---|
| Connections | 8 for each member | 16 together, 2 for each address |
| TLS handshakes at once | 16 together | 16 together |

Strangers who fill their slots therefore never stop a member from connecting again. Until a smaller limit before reading is proved (see Sizes), these connections can make a node hold at most 1 GiB for 5 s.

| `Hello` of | Fields | The receiver checks |
|---|---|---|
| A member | Cluster id, node id, member number, start number, records epoch | All checks of the next section |
| A node without identity | Node id only | That the node id equals the certificate. Such a connection allows only the four calls below |

The receiver refuses a `Hello` whose node id differs from the certificate (REQ-018 AC6). Each connection keeps its accepted `Hello`, and every message on it is checked against it.

Changed certificate files are read again and used for new connections (REQ-018 AC4). Old connections are renewed after 50 to 70 minutes, chosen at random (proposed). The node first opens the new connection and asks the old one to stop taking calls. It closes the old one when its calls and streams have ended. A changed authority file closes the connections whose peer is no longer signed by one of its authorities. Adding an authority therefore closes none.

### Membership checks

Every message from a member passes these checks before the receiving module sees it:

| Check | Refused with |
|---|---|
| Cluster id is this cluster's | `WrongCluster`, and the connection closes |
| The node is a current member in the receiver's copy (`MemberCheck`) | `NotMember`, with the records epoch and whether the node was removed |
| Start number is not lower than the highest the receiver knows for that member, and at most 2^62 | `OldStart`, or `BadStart` above 2^62. A higher one is learnt, and the receiver closes every older connection of that member and drops what still waits on them (DES-007 step 4) |
| Records epoch: an older one | `OldRecords`, with the newer epoch. The sender learns it (DES-009) |
| Records epoch: a newer one | The receiver handles the message. It believes the newer epoch only after it has fetched those records from the sender and checked them (DES-009). Epochs above 2^62 are refused |

The checks run when a connection opens, and again for each message on it, because the receiver's copy changes. A member that a change removes has its connections closed at once.

**Calls for nodes that are not members** (ADR-011, DES-009):

| Call | Purpose |
|---|---|
| `WhichCluster` | A starting node asks for a cluster |
| `CompareSeeds` | Forming a cluster |
| `StartQuestion` | The question of a starting node |
| `Join` | Joining |

A node whose copy is not confirmed accepts only Raft messages of its own groups and `StartQuestion`. From current members it also accepts the steps of a removal (DES-009). A node that has just joined has no copy yet. Until it has one, it accepts Raft messages for its own groups only from the members that the answer to its `Join` named. It checks their cluster id and certificate.

### Messages

Every message is a Protocol Buffers message of the package `artemis.node.v1`. Field numbers are never used twice. Vectors and records are `bytes` in the form of DES-013. A header in every message carries the records epoch.

| Message | Connection | Sent by, to | Repeated by transport | Largest size (proposed) |
|---|---|---|---|---|
| Group heartbeats, votes, read positions, terms, loss numbers, mark removal (DES-007) | Control | `replication` | No; Raft repeats | 1 MiB |
| Answer of a voter to node heartbeats: when it last heard from each node, and its clock of the day (ADR-012; DES-009) | Control | each voter, to the leader of the records group | No | 1 MiB |
| Node heartbeat: shard sizes, progress, the tail of each graph, free index memory, disk state, clock of the day, and the lease question (ADR-012; DES-004, DES-005, DES-009) | Control | each node, to every voter of the records group | No | 1 MiB |
| Answer of the leader: lease, cluster time, and the changes of the readiness table since the version the node has | Control | the leader of the records group | No | 1 MiB |
| Log entries and their answers | Entries | `replication` | No; Raft repeats | 4 MiB |
| Link batches of a shard's graph (DES-004, DES-007) | Entries | the shard's leader, to each follower | No; a follower that sees a gap asks for `batchesFrom` | 2 MiB |
| Write, read, or search on one or more shards of the receiving node | Requests | `query`, to a node | Reads and searches yes; writes no, because `query` handles them by the errors of DES-007 | 17 MiB in, 64 MiB out (REQ-008 AC4, AC7) |
| Readiness table, whole | Requests | any node, to the leader | Yes | 16 MiB |
| Records, whole: for a takeover, or to check a newer records epoch (DES-009) | Bulk, as a snapshot, outside the rate of bulk data | a member, to a member that asks | No; asked again | 64 MiB. At most one fetch at a time from each sender, and one a minute for a newer epoch (proposed) |
| Change of the records, and the operations of `cluster` (DES-009, DES-008) | Requests | any node, to the leader | No | 1 MiB |
| State of a replica, for a removal (DES-008) | Requests | the coordinator, to replicas | Yes | 64 KiB |
| Damage report (DES-007 step 3) | Requests | any node, to every node | Yes | 4 KiB |
| Removal steps: ask, promise, withdraw, take over (DES-009). The records themselves come by the row above | Requests | the asking node | Ask yes, the others no | 16 MiB |
| Change of replicas, handing over, split, continue (DES-007) | Requests | `cluster`, to a replica | Yes; each is safe to repeat | 64 KiB |
| Start question, seeds, join | Requests | a starting node | Yes | 64 KiB |
| Vectors and payloads of a search's final hits (`fetch`, DES-002) | Requests | `query`, to the replica that found them | No; the view may be gone | 64 MiB |
| `batchesFrom`: kept link batches from a sequence number (DES-007) | Requests | a follower, to the shard's leader | Yes | 64 KiB in, 64 MiB out |
| `rowNames`: keys and positions of a leader's rows (DES-007) | Requests | a follower, to the shard's leader | Yes | 1 KiB in, 64 MiB out: up to 100,000 keys, fewer when they are long; the follower asks for the rest |
| Graph file: header with its row count and size, then pieces (DES-007) | Bulk | the shard's leader, to a follower | No; the follower asks again | As a snapshot; the receiver checks the size against the row count before it takes memory (DES-004) |
| Snapshot: manifest, then pieces | Bulk | the leader of a shard, to a new replica | No; the receiver starts again (DES-005) | 64 MiB for the manifest; a piece is 1 MiB with 16 bytes before it: offset, length and CRC32C checksum |

**The readiness table** gives each node, for every replica, its size, its progress, the tail of its graph, and whether it leads its shard (ADR-012, ADR-022). The leader of the records group builds it from the node heartbeats. Its version is the leader's term and a counter that rises with each change. The leader sends each node only what changed since that node's version, and a removed replica is sent as removed. A node whose version has another term, or is too far behind, fetches the whole table. `metadata` owns the table; this design only carries it. `query` uses it to prefer ready replicas, and `cluster` for status without a majority (DES-008).

A piece of a snapshot whose checksum fails ends the transfer, and the receiver starts again (DES-005).

### Sizes

- **The whole node:** gRPC refuses any message over 65 MiB from its length, before it reads the rest. That is the largest message of the table, with room for its envelope.
- **Each message:** its own largest size is compared with the length that gRPC reports before the message is parsed. Inside a message, every count of a repeated field is compared with the bytes that are left before it is read.
- **Memory:** gRPC holds a message in memory until it is complete, so the number of open calls is limited. A connection of a node without identity allows 1 call at a time, and the node keeps at most 4 such connections (proposed). Strangers can therefore make a node hold at most 260 MiB. Their calls get a deadline of 10 s from the receiver, whatever the caller asks (proposed).
- **Members** may open 16 calls at a time on Requests and 4 on Bulk (proposed). On Requests and Bulk, a node accepts at most 256 open calls from all members together (proposed). It keeps 32 of them for calls of `cluster` and `metadata`, so these never wait behind searches. It holds at most 1 GiB of received messages not handled yet (proposed). Further calls wait, and further bulk data is not read. The streams of Control and Entries do not count against these limits, and Control is never held up by them. Members are trusted (ADR-011), and these limits keep a mistake from using all memory.
- Whether gRPC can refuse a smaller message for each call before reading it is checked by the first change to this module. If it can, the limits above shrink.

### Deadlines and retries

- A call carries the request id and the trace context of DES-011 in the gRPC metadata keys `artemis-request-id` and `traceparent`. The receiver accepts a request id of 26 base32 characters and a `traceparent` of the W3C form, 55 characters; another value is dropped and the call goes on.
- A call carries a deadline. It is the caller's deadline less 5 ms for the way back (proposed). A call with less than 10 ms left is not sent and fails with `DeadlinePassed`.
- `transport` tells the caller which of two things happened. `NotSent`: no connection existed, so nothing left the node. `AnswerLost`: the call was sent, and the connection broke or the deadline passed before an answer came.
- Only calls marked "repeated" in the table are sent again, and only after `NotSent` or `AnswerLost`. They are sent at most twice more, after 10 ms and 100 ms (proposed). A call to a node with no open connection fails with `NotSent` at once, so the caller can try another node.
- An answer `Overloaded` is never repeated by `transport`. The calling module decides whether to try another node.
- Stream messages have no deadline. The modules that send them repeat what matters.

### Bulk data

- Each node has one budget for all bulk data it sends: `artemis.rebalance.max-rate-mib-per-s` (REQ-012 AC4). `transport` holds every bulk stream of the node to it together, with no coordination between nodes. `cluster` passes the value when the node starts.
- HTTP/2 flow control stops a sender when the receiver does not read, for example because its disk is slow. The receiver gives 4 MiB of window to each bulk stream (proposed).
- A bulk stream that sends nothing for 30 s is closed (proposed), and the move starts again.

### Queues

| Queue | Limit (proposed) | When full |
|---|---|---|
| Entries to one node | 64 MiB | `replication` sends that node no more entries until it drains |
| Control to one node | 4 MiB | A newer heartbeat of a group replaces an older one that waits. Other messages wait |
| Requests to one node | 16 open calls | The call waits for a free one, until its deadline |
| What a receiver has not handled yet, for each group | 8 MiB | On Entries and Bulk, the receiver stops reading that stream, and only that connection slows. On Control it never stops: a message for a group whose queue is full is dropped and counted. Raft repeats it, and the messages of the other groups go on |

When a connection closes, the messages that wait for it are dropped. The modules repeat what they need on the next connection, so nothing old arrives late.

### Threads

The gRPC library of Micronaut runs on Netty. Each received message goes into the bounded queue of its group, and virtual threads handle those queues in order. A slow handler therefore fills only its own queue.

## Constraints

- ADR-011 and ADR-004 decide the structure; this design splits the first connection of ADR-011 in two.
- ARCH-001: `metadata` and `cluster` use `transport` too.
- DES-007, DES-008 and DES-009 define what the messages of `replication`, `cluster` and `metadata` mean.
- STD-003 for code. The settings are those of UX-002 under `artemis.cluster` and `artemis.tls`; `transport` gets them from `security` and `node`.

## Security

- **Encryption and identity:** every byte between nodes travels over mutual TLS 1.3 (REQ-018 AC3). A connection without a certificate of the cluster authority is refused during the handshake. The node logs the message "Peer refused" of UX-002 at most once a minute for each address (proposed).
- **Who may say what:** the checks above run for every message. A sender may speak only for itself: the replica in a message must belong to the node of the connection (DES-007).
- **Untrusted sizes:** see Sizes. Protocol Buffers messages are read with a limit on nesting of 100 (proposed).
- **Trust:** a current member is trusted with everything inside the rules of DES-007 and DES-009. A stolen certificate is therefore as strong as a node. The remedy is removal and a new cluster authority (ARCH-001). Changing the authority closes all connections, so a stolen certificate keeps none.
- **Logs** name node ids, addresses and message types, never content.

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| Connection breaks | Waiting calls fail, waiting stream messages are dropped, and the peer opens it again | `AnswerLost`, or `NotSent` for calls made while it is closed; the caller tries again or elsewhere |
| Peer does not answer pings | Connection closed after 2 s | As above |
| Deadline passes | The call is cancelled on both sides | `AnswerLost` when it was sent; `DeadlinePassed` when it was not sent |
| Message too large or malformed | Refused; logged with type and sender; counted in a metric | `Refused` |
| Sender not a member, old start, wrong cluster | Refused | `NotMember`, `OldStart`, `WrongCluster` |
| A member is removed while connected | Its connections close | `NotMember` on its next call |
| Certificate cannot be loaded again | The node keeps its current one (UX-002) | Nothing |
| A queue is full | See Queues | Nothing, or a call that waits |
| A bulk stream stops | Closed after 30 s; the move starts again | Nothing |

The names are expected outcomes, so they are checked exceptions, as in DES-007. A message that cannot be decoded gives an `IOException` (STD-003 rule 4).

## Performance

All budgets are proposed, on the reference cluster of REQ-021.

| What | Budget |
|---|---|
| A call that does nothing, round trip | 200 µs at p95, 300 µs at p99 |
| A search message to one node and its answer of k = 10 hits, the search itself not counted | 0.4 ms at p99 (ARCH-001) |
| The same between two zones of the cloud reference cluster | 2.0 ms at p99 (ARCH-001, proposed) |
| Link batches for 5,000 inserts per second | About 10 MiB per second to each follower (estimate) |
| Log entries for 5,000 puts per second of 3 KiB | 16 MiB per second to each follower, under 5% of a core |
| Heartbeats of 10,000 groups to one node | One message of about 400 KiB every 200 ms |
| Heartbeat delay, also with a follower that stopped reading | 50 ms at p99 |
| A snapshot at 50 MiB per second | Under 10% of a core on each side |
| Checks for each message | 2 µs |

## Testing

| What | Criteria | How |
|---|---|---|
| Identity | REQ-018 AC3, AC6 | Certificates of another authority, with another node id, without the name, expired: each refused, with the log message once a minute |
| Members under a flood | REQ-011 AC4 | Strangers fill all their slots and stall their handshakes; a member that lost its connection opens it again at once |
| Strangers | REQ-018 AC7; REQ-014 AC1 to AC3 | A node without identity: `Hello` with its node id, then only the four calls. A call before `Hello`, a first message over 4 KiB, a `Hello` after 5 s, and many connections at once: refused or closed |
| Membership | REQ-018 AC7; REQ-012 AC11 | A removed node and a node of another cluster: refused; a member removed while connected loses its connections |
| Restarted node | DES-007 step 4 | Messages that arrive late on the connection before a restart are dropped; a start number far too high is refused |
| Certificate change | REQ-018 AC4 | Replace the files during load; new connections use them; no request fails; a bulk stream is not cut. Change the authority: all connections close |
| Heartbeats under load | REQ-011 AC4 | A follower that stops reading entries, one group whose handler stalls on Control, and a snapshot at full rate: heartbeats of the other groups stay within 50 ms |
| Readiness table | ADR-012; ADR-022 | Changes, removed replicas and a change of leader: every node ends with the leader's table |
| Renewal | REQ-018 AC4 | Messages of Control and Entries keep their order across a renewed connection |
| Sizes | REQ-008 AC4, AC7; ARCH-001 Security | One message just over each limit; counts that do not fit; a stranger that sends 64 MiB on `Join` and opens many connections: the node stays within the stated memory |
| Breaks and queues | REQ-011 AC4 | Break each connection, stop answering pings, fill each queue: the outcomes of Failure handling |
| Retries | REQ-008 AC5, AC8 | Only repeatable calls are repeated, only after `NotSent` or `AnswerLost`, and none after the deadline |
| Rate of bulk data | REQ-012 AC4, AC5 | The rate holds within 10% over a minute, with several moves at once |
| Budgets | REQ-021 | Benchmarks on the reference cluster (TST-014) |

## Open questions

- (smari) Confirm how a certificate names its node: a Subject Alternative Name `urn:artemis:node:<node id>` (proposed).
- (smari) Confirm the times (proposed): pings each second with 2 s to answer, new connections after 100 ms up to 5 s, and renewal after 50 to 70 minutes.
- (smari) Confirm also (proposed): bulk streams closed after 30 s, 10 s before the delay starts again, and a log line at most once a minute.
- (smari) Confirm the sizes (proposed): the largest size of each message, 4 MiB of window for bulk streams, and a nesting of 100.
- (smari) Confirm the limits on calls and queues (proposed): 1 call and 4 connections for strangers, with 10 s for their calls; 16 and 4 calls for members, 256 and 1 GiB for the node; and the queue sizes.
- (smari) Confirm the limits before `Hello` (proposed): 4 KiB within 5 s, 16 connections and 2 for each address, 16 handshakes at once, and fetches of records once a minute.
- (smari) Confirm the deadlines and retries (proposed): 5 ms for the way back, 10 ms as the least, two repeats after 10 ms and 100 ms, and the performance budgets.
