---
id: ADR-018
type: decision
title: Store audit events in an internal replicated shard
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-016, REQ-017, REQ-020]
  decisions: [ADR-005, ADR-007]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Administration changes, failed logins and permission denials must all be recorded and kept 90 days (REQ-020 AC1, AC3). No planned decision said where. Anyone who can reach the client port can cause failed logins, so these events must not fill the cluster records, which every node holds in memory.

## Decision

Audit events live in an internal shard of their own, replicated by Raft like any other, that no client operation can write to or drop.

- **Administration changes:** the event is part of the same log entry as the change in the cluster records (ADR-007). A change is therefore never made without its event. A background task then copies it to the audit shard.
- **Denials and failed logins:** the node writes the event to a local file and syncs it, then sends it to the audit shard, normally within 1 s (proposed).
- **Event ids** are unique, so copying one twice stores it once.
- **Events are ordered by time** and removed only by age.
- **Reading** needs a majority of the audit shard; without one, `ReadAuditLog` answers `UNAVAILABLE`.

## Options considered

- **Internal shard** — chosen. It reuses replication and storage, and events survive a lost node.
- **In the cluster records** — no extra parts. Rejected because an attacker could grow the records on every node.
- **A file on each node** — simplest. Rejected because events are lost with the node, and reading them means asking every node.

## Consequences

- Denials in the local file of a node that never returns are lost. Administration changes are not.
- A flood of failed logins costs disk writes. DES-012 limits attempts per client address before the credential is checked.
- The audit shard is ordered by time, not by hash (ADR-008), and it never splits.

## Open questions

- (smari) Confirm the 1 s target for copying events (proposed), and that losing the last denials of a node that never returns is acceptable for REQ-020 AC1.
