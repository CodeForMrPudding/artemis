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
  designs: [ARCH-001, DES-007]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Acknowledged writes must survive the loss of a node (REQ-011 AC3), and key reads must reflect every acknowledged write (REQ-013 AC1). Shards split, merge and move on their own (REQ-010, REQ-012). `spec.md` section 6.7 names one Raft group per shard.

## Decision

Each shard is one Raft group, and a node runs many groups side by side.

- **Writes** go to the shard's leader, which acknowledges after a majority of the current replicas holds them durably (REQ-011 AC2).
- **Key reads and strong searches** use a read index: the leader confirms with a majority that it still leads. The leader answers key reads itself. Any replica may answer a search, once it has applied everything up to that point.
- **Bounded searches** run on any replica that asked the leader for a confirmed read index less than 1 s ago and has applied it. The replica counts from when it sent the question, so no clocks are compared.
- **Apply** is deterministic: the same log gives the same records on every replica. Segments, compaction and indexes are local and may differ.
- **Split:** one entry in the shard's log. Every replica creates the second group at that point, from the segments it already has. The leader of the old group also leads the new one from its start, so no election delays requests (REQ-010 AC3).
- **Merge:** first the replicas of both shards are placed on the same nodes. Then one shard stops taking writes at a fixed entry, and the other takes over its range. DES-006 and DES-007 specify both.
- **Epoch:** each shard has a number that rises with every split, merge, replica change or forced removal. A request or message with an older epoch is refused.
- **Right to serve:** a replica serves its shard only while its node holds the serving lease (ADR-007). The cluster records must also list that replica at its current epoch. A forced removal takes effect after one lease period, so replicas given up have stopped by then.
- **Leader without a lease:** it hands leadership to another replica. If that does not succeed within one election timeout, it stops leading (ADR-006).

Groups share threads and connections. Heartbeats between two nodes travel together in one message.

## Options considered

- **One Raft group per shard** — chosen. Shards fail, move and scale independently.
- **One Raft group for all data** — simplest. Rejected because every write would pass one leader, which breaks REQ-010.
- **Leader copying without consensus** — less traffic. Rejected because a cut-off leader could acknowledge writes that are then lost.

## Consequences

- No write spans two shards atomically, and no requirement asks for it.
- A strong search costs one extra round trip between nodes, shared by the searches that arrive together.
- The epoch and the right to serve keep a returning node from serving a shard it no longer owns (REQ-012 AC11, AC14). ADR-007 covers removed nodes that return together, and the one gap that remains.
