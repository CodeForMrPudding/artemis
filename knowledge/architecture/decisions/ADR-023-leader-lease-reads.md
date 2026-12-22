---
id: ADR-023
type: decision
title: Serve strong reads and searches from the shard leader under a lease
status: draft
owner: smari
created: 2026-12-21
decided:
links:
  requirements: [REQ-011, REQ-013, REQ-021]
  decisions: [ADR-005, ADR-006, ADR-007, ADR-021]
  designs: [ARCH-001, DES-002, DES-007, DES-008, DES-004]
  standards: []
  plans: []
  changes: [CR-004]
---

## Context

Searches are strong by default (REQ-013 AC2), and REQ-021 AC2 asks for a p99 of 2 ms inside the receiving node. ADR-005 serves strong reads with a read index: the leader confirms with a majority that it still leads. That is a round trip to another node for each batch of searches, on top of the hop to the shard.

ADR-021 also gives the leader the freshest graph, so the leader is the cheapest place to search. Without a decision, every strong search pays the confirmation, and its p99 carries the slowest of those round trips.

## Decision

A shard's leader holds a lease, and answers key reads and strong searches under it without asking a majority.

- **The lease.** Each heartbeat that a majority answers extends it. It runs from when the leader sent that heartbeat, for 90% of the shortest election timeout (proposed).
- **No vote inside a lease.** A replica that heard from its leader less than the shortest election timeout ago neither votes for another nor starts an election. Followers count from when the heartbeat arrived, which is after it was sent.
- **Handover** is the one exception, because its target starts an election at once (DES-007). The old leader stops answering under its lease before it tells the target to start.
- **Clocks.** The lease uses a clock that is never set. The leader also compares the clock of the day, as ADR-007 does; when the two disagree, for example after the machine was suspended, the lease has ended.
- **View first.** The leader takes its view, then checks its lease. A pause between the two therefore cannot serve old data.
- **A new leader** answers under its lease only after it has applied the first entry of its own term. Until then, and whenever the lease has ended, it uses the read index of ADR-005.
- **Followers** still answer strong searches with a read index. `query` sends a search there when a leader is slow (DES-002).

## Options considered

- **Leader lease** — chosen. A strong read costs nothing beyond the hop to the leader. Raft's author describes it (Ongaro, 2014, section 6.4.1), and other Raft databases use it.
- **A read index for every batch (ADR-005 as it was)** — needs no assumption about clocks. Rejected as the default: a round trip to a majority for each batch, which REQ-021 AC2 cannot afford at p99.
- **Searches on any replica, which follows the leader's commit position** — spreads load. Rejected: a follower cannot know it is current without asking the leader, so it is no faster than a read index.

## Consequences

- Strong reads and searches now depend on clocks running at nearly the same rate. The 10% margin covers drift; a clock that stands still is caught by comparing the clock of the day.
- Leaders answer most searches, so placement spreads leaders evenly over the nodes (DES-008).
- An election waits for any lease to run out, as it already waits for the shortest election timeout.
- The deterministic tests of ADR-006 gain cases for clocks: drift up to the margin, a suspended machine, and a handover during a read (TST-007).

## Open questions

- (smari) Confirm the lease at 90% of the shortest election timeout (proposed).
