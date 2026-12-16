---
id: ADR-011
type: decision
title: Use gRPC with separate connections between nodes
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-011, REQ-012, REQ-015, REQ-018]
  decisions: [ADR-004, ADR-010, ADR-012]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Nodes exchange Raft messages, search requests, cluster records and whole snapshots. A snapshot of 8 GiB must not delay a heartbeat, or a healthy leader would be replaced. All of it must be encrypted and mutually authenticated (REQ-018 AC3).

## Decision

Nodes talk over gRPC with Protocol Buffers, on their own port with mutual TLS 1.3.

- **Own port:** node-to-node services never listen on the client port.
- **Separate connections** between each pair of nodes: one for Raft and cluster messages, one for requests, and one for snapshots and moves.
- **Bulk data** travels as streams of chunks of at most 1 MiB (proposed), each with a CRC32C checksum. The sender limits its rate (REQ-012 AC4).
- **Every call** has a deadline and states whether it may be repeated. Only repeatable calls are retried.
- **Identity:** the certificate must be signed by the cluster authority and name the node id; a message that claims another node id is refused.

## Options considered

- **gRPC** — chosen. It is already in the project for clients (ADR-010), and it has streams, flow control and deadlines.
- **Own binary protocol on Netty** — least overhead. Rejected because framing and flow control are easy to get wrong, and parsing network bytes is a protected area.
- **One connection for everything** — simplest. Rejected because bulk data would hold up heartbeats.

## Consequences

- Protocol Buffers copy vector bytes once on receipt. If measurement shows this matters, a later decision can change the bulk stream alone.
- Operators must issue one certificate per node, with the node id in it. GUIDE-002 says how.

## Open questions

- (smari) Confirm the 1 MiB chunk size (proposed).
- (smari) The certificate names the node id, so the operator chooses a node's id before its first start, through a setting that UX-002 does not list yet. Accept this, or let any certificate of the cluster authority act for any node?
