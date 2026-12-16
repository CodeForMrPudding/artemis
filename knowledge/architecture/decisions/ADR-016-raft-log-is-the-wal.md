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
  decisions: [ADR-003, ADR-005, ADR-006]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Raft must persist each entry before it counts, and the storage engine must persist each write before the memtable can be trusted. Two logs would write and sync everything twice. `spec.md` section 6.5 and spec/05 leave open whether one log serves both.

The interval sync policy (REQ-009 AC5) breaks a basic assumption of Raft. After a power loss a replica may have forgotten entries it confirmed, and its vote could then elect a leader that lacks an acknowledged write (REQ-011 AC2).

## Decision

Each shard replica has one log on disk, which is both its Raft log and its write-ahead log.

- **Writing:** entries are appended with a length and a CRC32C checksum, and writes that arrive together share one sync. The leader syncs and sends to followers at the same time.
- **Recovery:** the engine loads the manifest, then applies the log from the last entry the segments contain. Recovery stops at the first incomplete entry at the end of the log; damage anywhere else is reported as damage (REQ-009 AC3, AC4).
- **Terms, votes and membership** are always synced at once, whatever the policy.
- **Keeping the log:** a log file is deleted once segments contain all its entries and every replica has them. Beyond 1 GiB (proposed) it is deleted anyway, and a replica that still needs it gets a snapshot.
- **After a possible loss:** under the interval policy a replica that restarts without proof of a complete log does not vote or count for a majority. It counts again when it holds everything the leader had committed when it returned.

The proof is a clean shutdown, or the same operating system start as before: a killed process loses nothing that the operating system had already accepted.

## Options considered

- **One log per shard for both uses** — chosen. One sync per write, and damage affects one shard.
- **Separate Raft and storage logs** — clear separation. Rejected because each write is stored and synced twice.
- **One log per node shared by all shards** — fewer syncs with many busy shards. Rejected for v1 because damage would touch every shard and deleting old entries is harder. Measurements may reopen this.

## Consequences

- The storage engine no longer takes single puts. It takes log entries with their position, so applying one twice changes nothing.
- When every replica of a shard lost power under the interval policy, none may vote by the rule above. DES-007 must specify how the group continues from the most complete one, once all current replicas are back.
- That same proof decides whether removing a node can lose a write (REQ-012 AC9, AC10).

## Open questions

- (smari) Confirm the 1 GiB limit for keeping the log (proposed). It matches the recovery budget of REQ-009 AC6.
