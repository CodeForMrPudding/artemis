---
id: ADR-012
type: decision
title: Detect failures by heartbeats to the cluster records group
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-011, REQ-012, REQ-014]
  decisions: [ADR-007, ADR-011]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

A node that is unreachable for 30 s must be marked down, and its shards get new replicas within 1 minute (REQ-012 AC2). spec/08 leaves open whether nodes watch each other by gossip or report to the cluster records.

## Decision

Every node sends a heartbeat each second (proposed) to every voter of the cluster records group (ADR-007), and that group's leader decides who is down.

- The leader marks a node down after 30 s without a heartbeat and writes that to the cluster records.
- Every voter notes when it last heard from each node. A new leader continues from its own notes, so a change of leader does not restart the 30 s.
- A heartbeat carries the node's shard sizes and replica progress, which the rebalancer uses.
- Marking a node down never changes who may vote in a shard. Shard leaders fail over by their own Raft timeouts (ADR-006), well before 30 s.

## Options considered

- **Heartbeats to the voters** — chosen. One place decides, and the decision is written down.
- **Gossip in the style of SWIM** — load per node stays constant in large clusters. Rejected for v1 because nodes can disagree for a while, and the decision would still need the cluster records.
- **Raft traffic between shards as the signal** — no extra messages. Rejected because a node with no shards would be invisible.

## Consequences

- The voters handle one small message per node per second; 100 nodes make 100 per second.
- A node that reaches other nodes but not the voters is marked down. It stops serving after 10 s anyway (ADR-007).
- With no majority in the group, nobody is marked down until it returns. Status then shows what the asked node last knew.

## Open questions

- (smari) Confirm one heartbeat per second (proposed).
