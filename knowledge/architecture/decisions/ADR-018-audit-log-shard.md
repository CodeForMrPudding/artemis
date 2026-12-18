---
id: ADR-018
type: decision
title: Store audit events in an internal replicated shard
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-010, REQ-016, REQ-017, REQ-020]
  decisions: [ADR-005, ADR-007, ADR-008]
  designs: [ARCH-001, DES-001, DES-005, DES-007, DES-009, DES-013]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Administration changes, failed logins and permission denials must all be recorded and kept 90 days (REQ-020 AC1, AC3). No planned decision said where.

Anyone who can reach the client port can cause failed logins without limit. These events must not fill the cluster records or the disks.

## Decision

Audit events live in an internal shard of their own, replicated by Raft like any other. No client operation can write to it or drop it.

- **Administration changes:** the event is part of the same log entry as the change in the cluster records (ADR-007). A change is therefore never made without its event. A removal without a majority writes its event as the first entry of the new records epoch (ADR-007).
- **Copying them:** a background task copies these events to the audit shard, and the cluster records drop them once it has confirmed. `ReadAuditLog` also returns those not copied yet. At 10,000 waiting events (proposed) further changes are refused as `UNAVAILABLE` (REQ-020 AC9). Revoking a credential, recovery and node removal still work, because they repair or protect the cluster.
- **Refused and failed administration requests** change nothing. They are recorded like denials, within the same limits (REQ-020 AC4).
- **Denials and failed logins:** the node appends the event to a local file before it answers. Events that arrive together share one sync. The event is then sent to the audit shard, within 1 s (proposed) while that shard is available.
- **Floods (REQ-020 AC4):** a node records the first 100 such events of each minute one by one (proposed). Further ones are combined by client address and operation into at most 100 events with a count (proposed), and one more event counts the rest. smari chose combining on 2026-12-16.
- **Local file:** at most 256 MiB (proposed). When it is full because the audit shard is unavailable, the node counts further denials and failed logins in one event per operation.
- **Event ids** are unique, so copying one twice stores it once.
- **Growth:** when the audit shard reaches the split threshold (REQ-010 AC3), a new one starts for later events. The old one then takes only events that arrive late.
- **Order:** events are stored by time and removed only by age. `storage` gets a second record type for them (DES-005).
- **Reading** needs a majority of the audit shard; without one, `ReadAuditLog` answers `UNAVAILABLE`.

## Options considered

- **Internal shard** — chosen. It reuses replication and storage, and events survive a lost node.
- **In the cluster records** — no extra parts. Rejected because an attacker could grow the records on every node.
- **A file on each node** — simplest. Rejected because events are lost with the node, and reading them means asking every node.

## Consequences

- Events in the local file of a node that never returns are lost, and so are the counts of a failing node's current minute (REQ-020 AC8). smari accepted the loss of a node's last events on 2026-12-16. Administration changes are never lost.
- A flood adds at most 201 events per minute and node. Over 90 days that is about 26 million events, or 5 GB at an estimated 200 bytes each. With 3 replicas, a flood on every node therefore costs each node about 15 GB.
- The audit shard is ordered by time, not by hash (ADR-008).

## Open questions

- (smari) Confirm the 1 s target, the two limits of 100 events, the 256 MiB file and the 10,000 waiting events (all proposed).
