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

Raft must persist each entry before it counts. The storage engine must persist each write before the memtable can be trusted.

Two logs would write and sync everything twice. `spec.md` section 6.5 and spec/05 leave open whether one log serves both.

The interval sync policy (REQ-009 AC5) breaks a basic assumption of Raft. After a power loss a replica may have forgotten entries it confirmed. Its vote could then elect a leader that lacks an acknowledged write (REQ-011 AC2).

A replica rebuilt after damage has the same problem under any policy.

## Decision

Each shard replica has one log on disk, which is both its Raft log and its write-ahead log.

- **Writing:** entries are appended with a length and a CRC32C checksum, and writes that arrive together share one sync. The leader syncs and sends to followers at the same time.
- **Only committed entries are applied.** The memtable and the segments never contain an entry that is not committed. The log also records the latest commit position the replica knows; it may lag behind.
- **Recovery:** the engine loads the manifest, then applies the log from there up to the recorded commit position. Later entries stay in the log until the leader confirms or replaces them.
- **Torn or damaged:** each group of entries written together also records the position up to which the log was synced before. An idle log gets a short closing record with that position. A bad entry above the last recorded position was never confirmed, or was the very last one, and is cut off. Any other bad entry is damage (REQ-009 AC3, AC4).
- **Terms, votes and membership** are always synced at once, whatever the policy.
- **Keeping the log:** a log file is deleted once segments contain all its entries and every replica has them. Once the kept files pass 1 GiB (proposed), the oldest are deleted as soon as segments contain their entries. A replica that still needs them gets a snapshot.

**Incomplete replicas.** A replica is incomplete when it may have lost, dropped or replaced part of its own log. These rules hold under every sync policy. Two normal events do not count: a leader replacing entries that were never committed, and deleting log files whose entries are in segments.

1. **When:** after damage, when its directory is missing, while it is rebuilt, or after a restart without proof of a complete log.
2. **Mark:** the replica writes an "incomplete" mark to disk and syncs it before it drops or replaces anything. The mark overrides every proof and survives any number of restarts.
3. **Limits:** an incomplete replica does not vote, cannot be elected and does not count for a majority. It says so in every message, and the leader forgets what that replica confirmed before.
4. **Rebuild:** it copies only from the shard's leader.
5. **Counting again:** the leader commits a new entry of its own term after the replica has returned, without counting it. Once the replica holds that entry and all before it, it counts again and removes the mark.
6. **When the others cannot elect a leader without it:** it may vote once every other current replica has answered and none of them is incomplete. It votes only for the most complete of them, in a term higher than any of them has seen. It counts again once it holds that leader's whole log as it was at the election.
7. **When all are incomplete after a power loss:** once every current replica has answered, and each is incomplete only because of an unproven restart, the most complete one becomes leader. This can lose writes of the last sync interval, which REQ-009 AC7 allows. A shard with a single replica continues in the same way.

Rule 5 is safe because the leader then holds every acknowledged write, and the replica copies all of them. Rule 6 is safe because every acknowledged write is on at least one of the other replicas. Without rule 6, a shard with two replicas could never recover from damage to one.

**Proof of a complete log.** A restart is proven by a clean shutdown. It is also proven when the operating system has not restarted since, because a killed process loses nothing that the system had already accepted. After a run with per-write sync, any restart is proven.

The replica stores the sync policy of each run, the identity of the operating system start, and a clean-shutdown mark. It removes the clean-shutdown mark and syncs that before it appends anything. Without proof, it writes the incomplete mark before it replaces the stored identity.

## Options considered

- **One log per shard for both uses** — chosen. One sync per write, and damage affects one shard.
- **Separate Raft and storage logs** — clear separation. Rejected because each write is stored and synced twice.
- **One log per node shared by all shards** — fewer syncs with many busy shards. Rejected for v1 because damage would touch every shard and deleting old entries is harder. Measurements may reopen this.

## Consequences

- The storage engine no longer takes single puts. It takes log entries with their position, so applying one twice changes nothing.
- In every other case an incomplete replica waits for the missing ones, or for a forced removal. A single replica whose files are damaged stays offline (REQ-009 AC4).
- DES-007 applies these rules during membership changes, when "current replicas" means those of the old and the new set.
- Damage to the very last group of entries, in the moment before the closing record is written, looks like a torn write. Another replica still has those entries.
- With one replica down and one being rebuilt, a shard of three waits for the one that is down, or for a forced removal (REQ-012 AC10). That is the price of never losing an acknowledged write.
- That same proof decides whether removing a node can lose a write (REQ-012 AC9, AC10).

## Open questions

- (smari) Confirm the 1 GiB limit for keeping the log (proposed). It matches the recovery budget of REQ-009 AC6.
