---
id: ADR-011
type: decision
title: Use gRPC with separate connections between nodes
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  ux: [UX-002]
  requirements: [REQ-011, REQ-012, REQ-015, REQ-018]
  decisions: [ADR-004, ADR-007, ADR-010, ADR-012]
  designs: [ARCH-001, DES-002, DES-004, DES-007, DES-008, DES-009, DES-010, DES-012, DES-013]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Nodes exchange Raft messages, search requests, cluster records and whole snapshots. A snapshot of 8 GiB must not delay a heartbeat, or a healthy leader would be replaced. All of it must be encrypted and mutually authenticated (REQ-018 AC3).

## Decision

Nodes talk over gRPC with Protocol Buffers, on their own port with mutual TLS 1.3.

- **Own port:** `artemis.cluster.address` (UX-002). Node-to-node services never listen on the client port.
- **Separate connections** between each pair of nodes: one for Raft and cluster messages, one for requests, and one for snapshots and moves. DES-010 gives log entries a fourth, so that a slow follower cannot hold up heartbeats.
- **Bulk data** travels as streams of chunks of at most 1 MiB (proposed), each with a CRC32C checksum. The sender limits its rate (REQ-012 AC4).
- **Every call** has a deadline and states whether it may be repeated. Only repeatable calls are retried.
- **Identity:** the certificate must be signed by the cluster authority and name the node id, which must equal `artemis.cluster.node-id`. smari chose this on 2026-12-16. A message that claims another node id is refused.
- **Membership:** every service checks that the caller is a current member in the receiver's copy of the cluster records. A caller that is not a member may only ask whether a cluster exists, ask the question of a starting node, compare seeds, and ask to join (ADR-007). Every answer and refusal carries the records epoch and says whether the caller was removed. A node whose copy is not confirmed accepts only Raft messages of its own groups and the question of a starting node. From current members it also accepts the steps of a removal without a majority (DES-009). It hands out no cluster records or shard data. Cluster status and node removal (REQ-012 AC12) come from operators over the client port, not from nodes.
- **Development mode:** a one-node cluster without certificates opens no port for nodes, and its id defaults to `node-1` (REQ-018 AC5).
- **Certificates:** changed files are read again and used for new connections (REQ-018 AC4).
- **Message size:** every message type has a largest size, checked before memory is allocated. DES-010 sets them.
- **Member number:** joining gives a node a number that is never used again, and stored data carries it. A removed node that returns with its old data is therefore recognised and refused (REQ-012 AC11).

## Options considered

- **gRPC** — chosen. It is already in the project for clients (ADR-010), and it has streams, flow control and deadlines.
- **Own binary protocol on Netty** — least overhead. Rejected because framing and flow control are easy to get wrong, and parsing network bytes is a protected area.
- **One connection for everything** — simplest. Rejected because bulk data would hold up heartbeats.

## Consequences

- Protocol Buffers copy vector bytes once on receipt. If measurement shows this matters, a later decision can change the bulk stream alone.
- Operators must issue one certificate per node, with the node id in it. GUIDE-002 says how.
- A removed node may join again once its data is cleared, so a stolen certificate can still join as a new member. Joining is audited. The remedy is to replace the cluster authority, and GUIDE-002 says so.
- gRPC with mutual TLS in a native image is proved together with ADR-010.

## Open questions

- (smari) Confirm the 1 MiB chunk size (proposed).
