---
id: ADR-016
type: decision
title: Use each shard's Raft log as its write-ahead log
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-009, REQ-011, REQ-012]
  decisions: [ADR-002, ADR-003, ADR-005, ADR-006, ADR-007]
  designs: [ARCH-001, DES-005, DES-007, DES-008]
  standards: []
  plans: []
  changes: [CR-002, CR-013]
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
- **Interrupted or damaged:** log files are filled with zeros in advance, and every 512-byte sector starts with a tag. Groups at the end that lack whole sectors, and that no recorded position names as synced, were interrupted and are cut off. Any other bad entry is damage (REQ-009 AC3, AC4).
- **Synced position:** each group also records up to which position the log was synced before, and an idle log gets a short closing record with it. Entries missing at or below a recorded position are damage.
- **Terms, votes, membership, splits and returned allowances** are always synced at once, whatever the policy. Other parts of the cluster act on them, so a power loss must not undo them.
- **Keeping the log:** a log file is deleted once segments contain all its entries and every replica has them. Once the kept files pass 1 GiB (proposed), the oldest are deleted as soon as segments contain their entries. A replica that still needs them gets a snapshot.

**Replicas that may have lost data.** A replica is incomplete when it may have lost part of its own log. Causes are damage, a missing directory, a failed sync, or a restart that does not prove its log is whole. DES-007 gives the steps, and these statements must always hold:

1. **No loss:** an acknowledged write is never lost in the failures that REQ-009 and REQ-011 cover. The only exception is the last sync interval under the interval policy (REQ-009 AC7).
2. **No false count:** an incomplete replica does not count for a majority, in elections, for writes or for reads. Its vote counts only in an election in which every current replica votes and compares logs. This ends only when it holds every write that may have been acknowledged, apart from those statement 1 allows to be lost.
3. **It is remembered:** being incomplete is written to disk and synced before anything is dropped or replaced. It survives any number of restarts and outweighs every other evidence.
4. **Trust needs proof:** the sync policy used before the restart decides, not the one set after it. If interval sync was used, the log counts as whole only after a clean shutdown, or when the operating system has not restarted since. If only per-write sync was used, a restart alone never makes the log incomplete.
5. **Recovery ends:** the shard accepts writes again without an operator, once all its current replicas reach each other and fewer than a majority of them are damaged. A power loss is not damage. This includes shards with one or two replicas, and a replica that returns while another already leads.
6. **Everywhere the same:** the statements hold during membership changes, for both halves of a split, and for the cluster records group (ADR-007).

**Accepted assumptions.** smari accepted these on 2026-12-16, as exceptions to statements 1 and 3:

- A disk keeps what it has confirmed as synced. If a majority of replicas lose such data without a trace, the last writes are lost unnoticed.
  - Damage on another replica adds up with such a loss. The lost data may also be a change of replicas or a split (DES-007). smari accepted both on 2026-12-17.
- The disk of a replica fails so badly that the mark cannot be written, and no other node can be told. If that disk later works again without a restart of the operating system, the replica is trusted. GUIDE-002 tells operators to replace such a disk.

**Check.** A small program tries every order of crashes, restarts, power losses, damage and lost messages for one to three replicas, within stated limits, and random orders for five. This includes changes of the replicas. DES-007 goes to review only after its steps pass. smari chose this on 2026-12-16.

## Options considered

- **A second sync after each group, before the answer** — a lost last group would usually be noticed. smari did not choose it (2026-12-16), because every write would need two syncs.
- **One log per shard for both uses** — chosen. One sync per write, and damage affects one shard.
- **Separate Raft and storage logs** — clear separation. Rejected because each write is stored and synced twice.
- **One log per node shared by all shards** — fewer syncs with many busy shards. Rejected for v1 because damage would touch every shard and deleting old entries is harder. Measurements may reopen this.

## Consequences

- The storage engine no longer takes single puts. It takes log entries with their position, so applying one twice changes nothing.
- When statement 5 does not apply, the shard waits for the missing replicas or for a forced removal. A single replica whose files are damaged stays offline (REQ-009 AC4).
- Cutting an interrupted group always makes the replica incomplete, because a confirmed group that the disk lost looks the same. It then catches up from the others.
- With one replica down and one being rebuilt, a shard of three waits for the one that is down, or for a forced removal (REQ-012 AC10). That is the price of never losing an acknowledged write.
- That same proof decides whether removing a node can lose a write (REQ-012 AC9, AC10).

## Open questions

- (smari) Confirm the 1 GiB limit for keeping the log (proposed).
