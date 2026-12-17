---
id: DES-010
type: design
title: Messages between nodes
status: draft
owner: smari
created: 2026-12-17
links:
  ux: [UX-002]
  requirements: [REQ-008, REQ-011, REQ-012, REQ-018, REQ-021]
  decisions: [ADR-004, ADR-006, ADR-011, ADR-012]
  designs: [ARCH-001, DES-004, DES-005, DES-007, DES-008, DES-009, DES-013]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

The `transport` module carries every message between nodes. It sets up mutual TLS, checks who sends, keeps heartbeats ahead of bulk data, applies deadlines and retries, and refuses oversized or stale messages. What a message means belongs to the module that sends it.

| Criteria | Part of this design |
|---|---|
| REQ-018 AC3, AC4, AC6, AC7 | Identity, Membership checks |
| REQ-012 AC4, AC5 | Bulk data |
| REQ-012 AC11 | Membership checks: the records epoch |
| REQ-011 AC4 | Connections: heartbeats never wait behind data |
| REQ-008 AC5 | Deadlines and retries |

ADR-011 decides the method: gRPC with Protocol Buffers on the node port, with mutual TLS 1.3 and separate connections.

## Design

### Parts

```mermaid
flowchart LR
    R[replication] --> T[Transport]
    M[metadata] --> T
    Q[query] --> T
    C[cluster] --> T
    T --> P[Peer: three connections]
    P -- mutual TLS --> O[Other node]
    T -. MemberCheck .-> M
    T -. certificates .-> S[security]
```

| Part | Job |
|---|---|
| `Transport` | Sends and receives for the other modules. One for each node |
| `Peer` | The connections to one other node, and its queues |
| `MemberCheck` | Declared here and implemented by `metadata` (ARCH-001): is a node a current member, and with which start number |

### Connections

Each node opens its own connections to each other member; answers come back on them. A pair of nodes therefore has six connections, three in each direction.

| Connection | Streams and calls | Order |
|---|---|---|
| **Control** | Stream `Beat`: heartbeats of all groups, votes, read positions, lease questions, node heartbeats (ADR-012), questions for terms (DES-007 step 6). Stream `Append`: log entries | Each stream keeps the order of its messages |
| **Requests** | One call for each request of `query`, `cluster` or `metadata` | None |
| **Bulk** | One stream for each snapshot or move | Keeps order |

- HTTP/2 interleaves frames of at most 16 KiB from all streams of a connection. A heartbeat therefore never waits for a whole batch of entries, and never for any snapshot, which has its own connection (REQ-011 AC4).
- Each connection sends a ping every second and closes when no answer comes within 2 s (proposed). A connection to a dead peer is closed within 3 s. Raft does not wait for that, because it elects by its own timeouts (ADR-006).
- A broken connection is opened again after 100 ms, doubling up to 5 s, with a random part of up to 20% (proposed).

### Identity

1. The node's certificate must be signed by the cluster authority (`artemis.tls.ca`). TLS 1.3 only, with the ALPN value `h2`.
2. The certificate names the node in a Subject Alternative Name of the form `urn:artemis:node:<node id>` (proposed). Both sides check it.
3. The side that opens the connection knows which member it wants, and refuses a certificate that names another one. Host names are not checked, because addresses change and node ids do not.
4. The first message on every connection is `Hello`: cluster id, node id, member number, start number and records epoch. The receiver refuses a `Hello` whose node id differs from the certificate (REQ-018 AC6).

Changed certificate files are read again. New connections use them; existing ones keep theirs until they close, at most 1 hour later (proposed), when they are opened again (REQ-018 AC4).

### Membership checks

Every message passes these checks before the receiving module sees it:

| Check | Refused with |
|---|---|
| Cluster id is this cluster's | `WrongCluster`, and the connection closes |
| The node is a current member in the receiver's copy (`MemberCheck`) | `NotMember`, with the records epoch and whether the node was removed. A node that is not a member may only use the calls of the table below |
| Start number is the highest the receiver knows for that member | `OldStart`. The receiver closes every older connection of that member and drops what still waits on them (DES-007 step 4) |
| Records epoch: an older one | `OldRecords`, with the newer epoch. The sender learns it (DES-009) |
| Records epoch: a newer one | The receiver handles the message, and learns the epoch as DES-009 says |

The check is done when a connection opens, and again for each message on it, because the receiver's copy changes. A member that a change removes has its connections closed at once.

**Calls for nodes that are not members** (ADR-011, DES-009):

| Call | Purpose |
|---|---|
| `WhichCluster` | A starting node asks for a cluster |
| `CompareSeeds` | Forming a cluster |
| `StartQuestion` | The question of a starting node |
| `Join` | Joining |

A node whose copy is not confirmed accepts only Raft messages of its own groups, `StartQuestion`, and the steps of a removal from current members (DES-009).

### Messages

Every message is a Protocol Buffers message of the package `artemis.node.v1`. Field numbers are never used twice. Vectors and records are `bytes` in the form of DES-013. A header in every message carries the records epoch.

| Message | Connection | Sent by, to | Repeated by transport | Largest size (proposed) |
|---|---|---|---|---|
| Group heartbeats, votes, read positions, terms, loss numbers, mark removal (DES-007) | Control, `Beat` | `replication` | No; Raft repeats | 1 MiB |
| Log entries and their answers | Control, `Append` | `replication` | No; Raft repeats | 4 MiB |
| Node heartbeat: shard sizes, progress, rows without a graph, disk state, clock of the day (ADR-012; DES-004, DES-005, DES-009) | Control, `Beat` | each node, to the voters of the records group | No | 1 MiB |
| Lease question and answer (DES-009) | Control, `Beat` | each node, to the leader of the records group | No | 4 KiB |
| Write, read, search on a shard | Requests | `query`, to a replica | Reads and searches yes. Writes no; `query` handles them by the errors of DES-007 | 17 MiB in, 64 MiB out (REQ-008 AC4, AC7) |
| Change of the records (DES-009) | Requests | any node, to the leader | No | 1 MiB |
| Damage report (DES-007 step 3) | Requests | any node, to every node | Yes | 4 KiB |
| Removal steps: ask, promise, withdraw, take over (DES-009) | Requests | the asking node | Ask yes, the others no | 16 MiB |
| Change of replicas, handing over, split, continue (DES-007) | Requests | `cluster`, to a replica | Yes; each is safe to repeat | 64 KiB |
| Start question, seeds, join | Requests | a starting node | Yes | 64 KiB |
| Snapshot: manifest, then pieces | Bulk | the leader of a shard, to a new replica | No; the receiver starts again (DES-005) | 64 MiB for the manifest, 1 MiB and 16 bytes for a piece |

**Sizes are checked before parsing.** gRPC reads the length of a message first, and refuses one over 64 MiB before it reads the rest. Each call then compares that length with its own largest size before the message is parsed. Inside a message, every count of a repeated field is compared with the bytes that are left before it is read.

A member can therefore make a node hold up to 64 MiB for one message. Members are trusted (ADR-011), and the limit of open calls bounds the total. Whether gRPC can also apply a smaller limit for each call before reading is checked by the first change to this module.

### Deadlines and retries

- A call carries a deadline. It is the caller's deadline less 5 ms for the way back (proposed). A call with less than 10 ms left is not sent and fails with `DeadlinePassed`.
- Only calls marked "repeated" in the table are sent again: after 10 ms, doubling up to 1 s, with a random part of 20% (proposed), until the deadline. The calling module decides whether to try another node.
- Stream messages have no deadline. The modules that send them repeat what matters.

### Bulk data

- A sender sends no faster than the rate `cluster` gives it, from `artemis.rebalance.max-rate-mib-per-s` divided over its moves (DES-008; REQ-012 AC4).
- HTTP/2 flow control stops a sender when the receiver does not read, for example because its disk is slow. The receiver gives 4 MiB of window to each bulk stream (proposed).
- A bulk stream that sends nothing for 30 s is closed (proposed), and the move starts again.

### Queues

Each `Peer` has a queue for each stream. When the queue of `Append` to one node holds 64 MiB (proposed), `replication` sends that node no more entries until it drains. Heartbeats go on.

A node that receives faster than it handles reads more slowly, and HTTP/2 slows the sender. Requests use the limit of DES-001: a node that is too busy answers `Overloaded` at once (REQ-008 AC8). A connection allows 100 open calls at once (proposed). One member can therefore hold at most 6.4 GiB of a node's memory in the worst case, and normally far less.

### Threads

The gRPC library of Micronaut runs on Netty. Messages are handed to virtual threads at once, so no slow handler blocks a connection. The handlers of `replication` take messages of one group in order.

## Constraints

- ADR-011 and ADR-004 decide the structure.
- DES-007 and DES-009 define what the messages of `replication` and `metadata` mean.
- STD-003 for code. The settings are those of UX-002 under `artemis.cluster` and `artemis.tls`; `transport` gets them from `security` and `node`.

## Security

- **Encryption and identity:** every byte between nodes travels over mutual TLS 1.3 (REQ-018 AC3). A connection without a certificate of the cluster authority is refused during the handshake, and the node logs the message "Peer refused" of UX-002.
- **Who may say what:** the checks above run for every message. A sender may speak only for itself: the replica in a message must belong to the node of the connection (DES-007).
- **Untrusted sizes:** see Messages. Protocol Buffers messages are read with a limit on nesting of 100 (proposed).
- **Trust:** a current member is trusted with everything inside the rules of DES-007 and DES-009. A stolen certificate is therefore as strong as a node. The remedy is removal and a new cluster authority (ARCH-001).
- **Logs** name node ids, addresses and message types, never content.

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| Connection breaks | Waiting calls fail; the peer opens it again | `Unreachable`; the caller tries again or elsewhere |
| Peer does not answer pings | Connection closed after 2 s | As above |
| Deadline passes | The call is cancelled on both sides | `DeadlinePassed` |
| Message too large or malformed | Refused; logged with type and sender; counted in a metric | `Refused` |
| Sender not a member, old start, wrong cluster | Refused | `NotMember`, `OldStart`, `WrongCluster` |
| Certificate cannot be loaded again | The node keeps its current one (UX-002) | Nothing |
| Peer's queue is full | Entries wait in `replication` | Nothing; that follower falls behind |

The names are checked exceptions, as in DES-007, except for message decoding, which gives an `IOException` (STD-003 rule 4).

## Performance

All budgets are proposed, on the reference cluster of REQ-021.

| What | Budget |
|---|---|
| A call that does nothing, round trip | 200 µs at p95 |
| Log entries for 5,000 puts per second of 3 KiB | 16 MiB per second to each follower, under 5% of a core |
| Heartbeats of 10,000 groups to one node | One message of about 400 KiB every 200 ms |
| A snapshot at 50 MiB per second | Under 10% of a core on each side |
| Checks for each message | 2 µs |

## Testing

| What | Criteria | How |
|---|---|---|
| Identity | REQ-018 AC3, AC6 | Certificates of another authority, with another node id, without the name, expired: each refused, with the log message |
| Membership | REQ-018 AC7; REQ-012 AC11 | A removed node, a stranger and a node of another cluster: only the four calls work |
| Restarted node | DES-007 step 4 | Messages that arrive late on the connection before a restart are dropped |
| Certificate change | REQ-018 AC4 | Replace the files during load; new connections use them; no request fails |
| Heartbeats under load | REQ-011 AC4 | A snapshot at full rate and a stream of large entries: heartbeats stay within 50 ms |
| Sizes | ARCH-001 Security | One message just over each limit, and counts that do not fit: refused before memory is taken |
| Retries | REQ-008 AC5 | Only repeatable calls are repeated, and none after the deadline |
| Rate of bulk data | REQ-012 AC4, AC5 | The rate holds within 10% over a minute |
| Budgets | REQ-021 | Benchmarks on the reference cluster, and in a native image |

## Open questions

- (smari) Confirm how a certificate names its node: a Subject Alternative Name `urn:artemis:node:<node id>` (proposed).
- (smari) Confirm the times (proposed): pings each second with 2 s to answer, new connections after 100 ms up to 5 s, connections renewed after 1 hour, bulk streams closed after 30 s.
- (smari) Confirm the sizes (proposed): the largest size of each message, 4 MiB of window for bulk streams, 64 MiB of queued entries, nesting of 100, and 100 open calls on a connection.
- (smari) Confirm the deadlines and retries (proposed): 5 ms for the way back, 10 ms as the least, 10 ms doubling up to 1 s, and the performance budgets.
