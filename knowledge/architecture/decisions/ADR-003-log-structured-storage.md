---
id: ADR-003
type: decision
title: Store each shard in a log-structured engine
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-002, REQ-003, REQ-009, REQ-010, REQ-012, REQ-021]
  decisions: [ADR-002, ADR-004, ADR-008, ADR-009, ADR-016, ADR-017, ADR-020, ADR-021]
  designs: [ARCH-001, DES-005, DES-007, DES-013]
  standards: []
  plans: []
  changes: [CR-002, CR-004]
---

## Context

A shard leader must sustain 5,000 puts per second of 768-dimension vectors (REQ-021 AC3), about 15 MiB per second. It must survive a crash at any point (REQ-009) and reclaim space from deleted records (REQ-002 AC11). It must also hand a snapshot to a new replica while it serves requests (REQ-012 AC7).

## Decision

Each shard replica stores its data in its own log-structured engine. Writes go to the log and a memtable. The memtable is flushed to immutable segments, which background compaction merges.

- **Log:** the shard's Raft log is the write-ahead log (ADR-016).
- **Memtable:** an ordered in-memory table of recent writes, flushed at 64 MiB (proposed).
- **Segment:** a set of immutable files. It holds the records in order, the vectors together in one aligned block, and later the search index (ADR-009). A segment is written to temporary files, synced, and published by the manifest.
- **Manifest:** the list of live segments and the last log entry they contain, which is always a committed one (ADR-016). It changes by writing a new file, syncing it and renaming it over the old one.
- **Compaction:** merges segments of similar size. It also rewrites a segment in which over 30% of the bytes belong to deleted or replaced records (proposed). DES-005 adds a limit for the whole shard, because REQ-002 AC11 needs one. `storage` declares a hook that `index` implements, so a new segment gets its graph without `storage` depending on `index`. Readers keep the segments they started with until they finish.
- **Snapshot:** the manifest plus its segments, with the graphs and filter lists that exist at that time. Segments never change, so a snapshot copies no data on the sending node.

Every file starts with a format name and a version, and every block carries a CRC32C checksum. A block is checked every time it is read from disk, and by a slow background pass. Files are read into a cache and never mapped (ADR-020). A read that fails is therefore a damage error for that shard, never a crash of the node.

## Options considered

- **Log-structured** — chosen. Writes are sequential, snapshots are cheap, and an index can be built for each immutable segment.
- **B-tree updated in place** — faster single reads. Rejected because it writes each change twice for crash safety, and a consistent snapshot needs extra machinery.
- **Fixed-width vector file with a key index** — the simplest layout for vectors. Rejected because metadata and payloads vary in size, and updates in place raise the same crash-safety problem.

## Consequences

- A read may look in several segments. The sorted key hashes of each segment keep that cheap (DES-005).
- Compaction rewrites data and rebuilds indexes, so it competes with requests; it runs at a limited rate.
- Compacting one shard needs free disk space up to that shard's size, at most about 8 GiB with the split threshold of REQ-010 AC3.

## Open questions

- (smari) Confirm the 64 MiB memtable and the 30% compaction trigger (both proposed). Both are constants in the code that measurements may change, not operator settings.
