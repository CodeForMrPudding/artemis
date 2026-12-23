---
id: ADR-023
type: decision
title: Serve strong reads and searches from the shard leader under a lease
status: proposed
owner: smari
created: 2026-12-21
decided: 2026-12-22
links:
  requirements: [REQ-011, REQ-013, REQ-021]
  decisions: [ADR-005, ADR-006, ADR-007, ADR-021, ADR-022]
  designs: [ARCH-001, DES-002, DES-007, DES-008, DES-004]
  standards: []
  plans: []
  changes: [CR-004, CR-006]
---

## Context

Searches are strong by default (REQ-013 AC2), and REQ-021 AC2 asks for a p99 of 2 ms inside the receiving node. ADR-005 serves strong reads with a read index: the leader confirms with a majority that it still leads. That is a round trip to another node for each batch of searches, on top of the hop to the shard.

ADR-021 also gives the leader the freshest graph, so the leader is the cheapest place to search. Without a decision, every strong search pays the confirmation, and its p99 carries the slowest of those round trips.

## Decision

A shard's leader holds a read lease, and answers key reads and strong searches under it without asking a majority. The read lease is not the serving lease of ADR-007, which decides whether a node may serve at all.

- **The lease.** Each heartbeat that a majority answers extends it. It runs from when the leader sent that heartbeat, for 90% of the shortest election timeout (proposed).
- **One timeout for all.** The shortest election timeout, the low end of ADR-006's range of 1 to 2 s, becomes one setting for the whole cluster. A node whose value differs refuses to start.
- **No vote inside a lease.** A replica that heard from its leader less than the shortest election timeout ago neither votes for another nor starts an election. Followers count from when the heartbeat arrived, which is after it was sent.
- **After a start.** A replica that starts, or becomes a voter, may have answered a heartbeat it no longer remembers. It therefore neither votes nor starts an election for the shortest election timeout.
- **Handover** is the one exception, because its target starts an election at once (DES-007). The old leader stops answering under its lease before it tells the target to start.
- **Clocks.** The lease uses a clock that is never set. The leader also compares the clock of the day, as ADR-007 does. When the two have moved apart by more than 100 ms (proposed), for example after the machine was suspended, the lease has ended.
- **View first.** The view is the leader's applied state. A leader applies an entry before it acknowledges it (DES-007), so the view holds every acknowledged write. The leader takes its view, then checks its lease; a pause between the two cannot serve old data.
- **A new leader** answers no read until it has applied the first entry of its own term (DES-007). From then on it answers under its lease, or with the read index of ADR-005 whenever it has no lease.
- **Only where the clocks can be trusted (CR-006).** A lease is safe only if the leader's clocks count the time the machine was paused. On a virtual machine the provider may pause it, and both clocks may stand still meanwhile; whether they do is unsettled for current hypervisors. smari chose on 2026-12-22 that safety comes first:
  - the setting `artemis.replication.lease-reads` is `auto` by default, `on` or `off`;
  - `auto` uses leases on a physical machine and the read index on a virtual one. A node that cannot tell counts as virtual;
  - `on` is for an operator who knows the machines' clocks keep counting across a pause (GUIDE-002).
- **A read index that hides behind the search.** Without a lease, the leader notes its commit position and takes its view, then searches while a round of heartbeats, started at once, confirms it with a majority. It answers only once the confirmation succeeds (DES-007). The round trip then costs only the part longer than the search.
- **The serving lease follows the same rule.** A node without read leases also cannot trust the serving lease of ADR-007, so it confirms its copy of the cluster records for each request, in shared rounds (DES-009).
- **Followers** still answer strong searches with a read index. `query` sends a search there when a leader is slow (DES-002). The follower's read index also asks the leader, so this helps when the leader's search is slow, not when the leader is cut off. A leader that is cut off gives `UNAVAILABLE` until a new leader is elected (REQ-011 AC4).

## Options considered

- **Leader lease** — chosen. A strong read costs nothing beyond the hop to the leader. Raft's author describes it (Ongaro, 2014, section 6.4.1), and other Raft databases use it.
- **A read index for every batch (ADR-005 as it was)** — needs no assumption about clocks. Rejected as the default on trusted clocks: a round trip to a majority for each batch, which REQ-021 AC2 cannot afford at p99. On virtual machines it is the default since CR-006, run alongside the search.
- **Leases everywhere, with a warning for providers that pause machines** — fastest. Rejected in CR-006: an operator who misses the warning gets a stale answer after a pause, which PRD-001 principle 3 rules out.
- **A signal from the hypervisor that the machine was paused** — newer Linux kernels can expose one (`vmclock`). Kept for later: it is not on every machine yet.
- **Searches on any replica, which follows the leader's commit position** — spreads load. Rejected: a follower cannot know it is current without asking the leader, so it is no faster than a read index.

## Consequences

- Strong reads and searches under a lease depend on clocks running at nearly the same rate. The 10% margin covers drift; one clock that stands still is caught by comparing the clock of the day. Both standing still is not caught, which is why virtual machines use the read index by default.
- On a virtual machine a strong search costs the longer of the search and one round trip to a majority, two at most when the shard is busiest (DES-007). Within one zone that round trip is shorter than the search; across zones it is longer (ARCH-001).
- Leaders answer most searches, so placement spreads leaders evenly over the nodes (DES-008).
- An election waits for any lease to run out, as it already waits for the shortest election timeout.
- The deterministic tests of ADR-006 gain cases for clocks: drift up to the margin, a suspended machine, and a handover during a read (TST-007).

## Open questions

- (smari) Confirm the lease at 90% of the shortest election timeout, and 100 ms between the clocks (proposed).
- How a node tells a virtual machine from a physical one is in DES-007.
