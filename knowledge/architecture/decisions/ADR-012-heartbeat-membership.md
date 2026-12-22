---
id: ADR-012
type: decision
title: Detect failures by heartbeats to the cluster records group
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-22
links:
  ux: [UX-002]
  requirements: [REQ-011, REQ-012, REQ-014]
  decisions: [ADR-006, ADR-007, ADR-011, ADR-017, ADR-019, ADR-022]
  designs: [ARCH-001, DES-008, DES-009, DES-010]
  standards: []
  plans: []
  changes: [CR-002, CR-004]
---

## Context

A node that is unreachable for 30 s must be marked down, and its shards get new replicas within 1 minute (REQ-012 AC2). spec/08 leaves open whether nodes watch each other by gossip or report to the cluster records.

## Decision

Every node sends a heartbeat each second (proposed) to every voter of the cluster records group (ADR-007). That group's leader decides who is down and writes it to the cluster records.

- Every voter notes when it last heard from each node, and reports that in its answers to the leader. The leader marks a node down only when a majority of the voters have not heard from it for 30 s. A change of leader therefore neither restarts the 30 s nor acts on the notes of one cut-off voter.
- A heartbeat from a node marked down brings it back as `joining` (UX-002).
- A heartbeat carries the node's shard sizes, replica progress and the tail of each graph and the node's free index memory. The rebalancer uses them, and each node receives what changed with its lease answer, so that searches can prefer ready replicas (ADR-022, DES-010).
- A voter starts its notes about other nodes when its own copy is confirmed (DES-008).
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
