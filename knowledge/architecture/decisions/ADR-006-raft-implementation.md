---
id: ADR-006
type: decision
title: Write Raft as a deterministic core tested by simulation
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-011, REQ-012, REQ-013]
  decisions: [ADR-002, ADR-005, ADR-012, ADR-016, ADR-023]
  designs: [ARCH-001, DES-006, DES-007, DES-008, DES-009, DES-010]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

smari chose on 2026-12-16 to write Raft in this repository (ADR-002). Its failures appear only in rare orders of messages, crashes and delays, which ordinary tests do not reach.

## Decision

Raft is a state machine with no threads, clock, disk or network. It takes one input at a time and returns what to persist, send and apply.

- **Features in v1:** leader election with a pre-vote, log replication, snapshots, leader transfer and read index. Replicas may be learners, which have no vote. Membership changes use joint consensus.
- **Moving a replica:** the new replica joins as a learner, catches up, then replaces the old one in a single joint change. The number of voting replicas never drops (REQ-012 AC3). A copying replica never delays a write (REQ-011 AC9).
- **Stepping down:** a leader needs a majority of all current replicas, and incomplete ones do not count towards it (ADR-016). A leader without that majority for one election timeout stops leading. With two replicas of which one is incomplete, the leader therefore stops, and DES-007 says how the next election succeeds.
- **Timing:** heartbeats every 200 ms and an election after 1 to 2 s without one (proposed). This leaves room inside the 10 s of REQ-011 AC4.
- **Simulation:** a test harness runs whole groups on one thread with a seeded random source. It drops, delays and reorders messages, crashes replicas and loses unsynced writes, then checks Raft's safety rules. A failure repeats from its seed.

## Options considered

- **Deterministic core** — chosen. Millions of fault schedules run in a normal build.
- **One thread per group with blocking calls** — easier to read. Rejected because it does not scale to many shards per node and its failures cannot be repeated.
- **Single-server membership changes instead of joint consensus** — less code. Rejected because replacing a replica passes through an even number of voters, which needs a larger majority during the move.

## Consequences

- Votes and confirmations are sent only after what they promise is persisted. A leader may send entries while it syncs them itself (ADR-016). The interface says which messages must wait.
- Removing a node whose group has lost its majority is outside Raft, whether it needs confirmation or not (REQ-012 AC9, AC10). DES-007 and DES-008 specify it, and it always raises the shard's epoch (ADR-005).
- No code uses the Raft module before its simulation passes. The rules for replicas that lost data are checked earlier, at design time (ADR-016).

## Open questions

- (smari) Confirm the 200 ms heartbeat and the 1 to 2 s election timeout (proposed).
