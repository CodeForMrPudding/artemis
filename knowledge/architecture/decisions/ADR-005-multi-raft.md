---
id: ADR-005
type: decision
title: Replicate each shard with its own Raft group
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-010, REQ-011, REQ-012, REQ-013]
  decisions: [ADR-006, ADR-007, ADR-008, ADR-016, ADR-018]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Acknowledged writes must survive the loss of a node (REQ-011 AC3), and key reads must reflect every acknowledged write (REQ-013 AC1). Shards split, merge and move on their own (REQ-010, REQ-012). `spec.md` section 6.7 names one Raft group per shard.

## Decision

Each shard is one Raft group, and a node runs many groups side by side.

- **Writes** go to the shard's leader, which acknowledges after a majority of the current replicas holds them durably (REQ-011 AC2).
- **Key reads and strong searches** use a read index. The leader confirms with a majority that it still leads, and a replica answers once it has applied everything up to that point.
- **Bounded searches** run on any replica that asked the leader for a confirmed read index less than 1 s ago and has applied it. The replica counts from when it sent the question, so no clocks are compared.
- **Apply** is deterministic: the same log gives the same records on every replica. Segments, compaction and indexes are local and may differ.
- **Splits and merges** are entries in the shard's log, so every replica changes at the same point.
- **Epoch:** each shard has a number that rises with every split, merge, replica change or forced removal. A request or message with an older epoch is refused.

Groups share threads and connections. Heartbeats between two nodes travel together in one message.

## Options considered

- **One Raft group per shard** — chosen. Shards fail, move and scale independently.
- **One Raft group for all data** — simplest. Rejected because every write would pass one leader, which breaks REQ-010.
- **Leader copying without consensus** — less traffic. Rejected because a cut-off leader could acknowledge writes that are then lost.

## Consequences

- No write spans two shards atomically, and no requirement asks for it.
- A strong search costs one extra round trip between nodes, shared by the searches that arrive together.
- The epoch is what keeps a returning node from serving a shard it no longer owns (REQ-012 AC11, AC14).
