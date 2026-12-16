---
id: ADR-016
type: decision
title: Use each shard's Raft log as its write-ahead log
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-009, REQ-011, REQ-012]
  decisions: [ADR-002, ADR-003, ADR-005, ADR-006]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Raft must persist each entry before it counts. The storage engine must persist each write before the memtable can be trusted. Two logs would write and sync everything twice. `spec.md` section 6.5 and spec/05 leave open whether one log serves both.

The interval sync policy (REQ-009 AC5) breaks a basic assumption of Raft. After a power loss a replica may have forgotten entries it confirmed. Its vote could then elect a leader that lacks an acknowledged write (REQ-011 AC2). A replica rebuilt after damage has the same problem under any policy.

## Decision

Each shard replica has one log on disk, which is both its Raft log and its write-ahead log.

- **Writing:** entries are appended with a length and a CRC32C checksum, and writes that arrive together share one sync. The leader syncs and sends to followers at the same time.
- **Only committed entries are applied.** The memtable and the segments never contain an entry that is not committed. The log also records the latest commit position the replica knows; it may lag behind.
- **Recovery:** the engine loads the manifest, then applies the log from there up to the recorded commit position. Later entries stay in the log until the leader confirms or replaces them.
- **Damage:** an incomplete entry at the end of the log is cut off. Damage anywhere else is reported (REQ-009 AC3, AC4).
- **Terms, votes and membership** are always synced at once, whatever the policy.
- **Keeping the log:** a log file is deleted once segments contain all its entries and every replica has them. Beyond 1 GiB (proposed) it is deleted anyway, and a replica that still needs it gets a snapshot.
- **After a possible loss:** a replica may have lost, discarded or replaced part of its own log. It then does not vote, cannot be elected, and does not count for a majority. This covers damage, a rebuild and a missing directory under any policy, and an unproven restart under the interval policy.
- **Exception when all others answer:** it may vote for the most complete of the other current replicas, once every one of them has answered and none of them has lost anything. Every acknowledged write is on at least one of those, so nothing is lost. Without this, a shard with two replicas could not recover from damage to one.
- **Counting again:** it counts once it holds everything that a leader, chosen without its vote, had committed when the replica returned. A rebuild copies only from that leader.

**Proof of a complete log.** A restart is proven by a clean shutdown, or by the same operating system start as before. A killed process loses nothing that the operating system had already accepted. The replica stores the identity of the operating system start, and a clean-shutdown mark. It removes the mark and syncs that before it appends anything.

## Options considered

- **One log per shard for both uses** — chosen. One sync per write, and damage affects one shard.
- **Separate Raft and storage logs** — clear separation. Rejected because each write is stored and synced twice.
- **One log per node shared by all shards** — fewer syncs with many busy shards. Rejected for v1 because damage would touch every shard and deleting old entries is harder. Measurements may reopen this.

## Consequences

- The storage engine no longer takes single puts. It takes log entries with their position, so applying one twice changes nothing.
- When every replica of a shard lost power under the interval policy, none may vote by the rule above. DES-007 must specify how the group continues from the most complete one, once all current replicas are back.
- With one replica down and one being rebuilt, a shard of three waits for the one that is down, or for a forced removal (REQ-012 AC10). That is the price of never losing an acknowledged write.
- That same proof decides whether removing a node can lose a write (REQ-012 AC9, AC10).

## Open questions

- (smari) Confirm the 1 GiB limit for keeping the log (proposed). It matches the recovery budget of REQ-009 AC6.
