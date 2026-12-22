---
id: ADR-021
type: decision
title: Keep one live graph per shard in memory, built by the leader
status: approved
owner: smari
created: 2026-12-21
decided: 2026-12-22
links:
  test_specs: [TST-004]
  ux: [UX-001]
  requirements: [REQ-004, REQ-005, REQ-006, REQ-009, REQ-013, REQ-021, REQ-023]
  decisions: [ADR-003, ADR-004, ADR-005, ADR-009, ADR-014, ADR-017, ADR-020, ADR-022, ADR-023]
  designs: [ARCH-001, DES-004, DES-005, DES-007, DES-010, DES-006, DES-008]
  standards: []
  plans: [PLAN-001]
  changes: [CR-004, CR-005]
---

## Context

REQ-021 asks for a search p99 of 2 ms inside the node at recall@10 of 0.95 (AC1, AC2). It also asks for more searches and faster loading per processor core than the compared systems (AC5, AC6). smari set these targets on 2026-12-18, and gave the design a free hand on 2026-12-21 (CR-004).

ADR-009 gives each segment its own graph. A shard of 3 GiB then has about 10 graphs, each walked with the full `ef`, which DES-004 puts at 10 ms. Every replica also builds its own graphs, so each record costs three builds, and vectors come through the block cache (ADR-020).

Without a decision, a search walks ten graphs where one would do, and loading spends two thirds of its building on copies.

## Decision

Each shard replica keeps one HNSW graph over all its records in off-heap memory, changed in place. The shard's leader builds it, and followers copy the leader's changes.

- **Rows.** Each put that a shard applies becomes a row of its graph. Each replica numbers its rows in its own order.
- **Naming a row between replicas.** A row is named by its key and the stretch of log positions where it is known to count. A follower maps a leader's row to its own row of the same key whose stretch overlaps it, both judged as of the position the name was sent with (DES-004).
- **Memory for each row of 768 dimensions:** the full vector, 3,072 bytes; its code, 776 bytes (ADR-009); links, 132 bytes with `m` = 16. Add a row entry of 24 bytes, 16 bytes in each of two tables that find rows by key, and the key. That is about 4 KiB.
- **Walk on codes, score on full vectors.** The walk compares codes. Every score that leaves the shard comes from the full vectors, as before (REQ-005 AC5).
- **Deletes and replacements** mark the old row gone, at the position of the change. A walk passes through gone rows but never returns them.
- **Rebuild.** When gone rows pass 20% of the graph (proposed), the leader builds a new graph from the live rows in the background. Changes that arrive meanwhile go to both graphs, and the new one then takes over. The old graph stays while views older than the rebuild still search it.
- **Readers take no lock.** A writer fills a link list, then publishes its count with release ordering; a reader reads the count with acquire ordering (ADR-004). A short lock on each row orders writers.
- **Followers copy the links.** The leader sends its link changes to each follower in numbered batches, at least once a second (proposed). A follower applies them in order, once its own log has applied those rows; on a gap it asks again. After 3 failures in a row (proposed), a follower may insert its rows itself.
- **Rebuilt graphs** travel to followers as a file (DES-007). ADR-022 says how rows not yet covered are searched.
- **Checkpoints.** Each replica writes its graph to a checkpoint file every 10 minutes (proposed), in blocks with checksums (DES-005). After a restart it makes its rows from the records in storage, and takes their links from the checkpoint by key.
- **Without a checkpoint,** a follower asks the leader for its graph file, and a leader builds from the records. Searches stay correct meanwhile, and slower (ADR-022).
- **Memory.** Codes, links, row entries, the key table and the filter lists must fit in the node's memory for the index. Full vectors stay in memory when they fit too.
- **When full vectors do not fit,** they are read through the block cache (ADR-020). That shard's searches then fall outside the targets of REQ-021, and the node reports it.
- **When even the codes do not fit,** puts to the shard stop as for a full disk (DES-005). Placement prefers nodes with room (DES-008).
- **Files and messages** of the graph hold keys and nearly the vectors. They travel only over mutual TLS (ADR-011). Encryption at rest, when it comes, covers checkpoints as it covers segments (REQ-023).

**Kept from ADR-009**, which this record replaces once smari approves it:

- The graph is HNSW, for the collection's default metric.
- Exact mode, and metrics other than the default, compare the full vector of every visible record (REQ-005 AC6).
- Filters: each shard lists its rows by metadata field and value, now in memory. Few matches are scanned exactly; otherwise the walk continues until it has enough matching candidates (REQ-006 AC6, DES-004).
- The settings `m` and `ef_construction` with their ranges and defaults, and effort 1 to 10 for the number of candidates (UX-001).

## Options considered

- **One live graph per shard, built by the leader** — chosen. A search walks one graph per shard, and each record is built once.
- **A graph per segment (ADR-009)** — no changes in place and no locks. Rejected: about 10 walks per shard, and compaction rebuilds graphs.
- **A live graph per shard, built by every replica** — no link batches between nodes. Rejected: building three times costs two thirds of the cores that loading uses, and AC6 measures loading per core.
- **An index read from disk for each search, as in DiskANN** — far less memory. Rejected: each search waits for disk reads, which does not fit 2 ms at p99.
- **Codes of one bit for each component** — eight times smaller than one byte. Not chosen yet: recall on the Cohere sets is unmeasured. PLAN-001 measures it, and a later CR may add it.

## Consequences

- Memory sets how much a node holds for search: about 44 GB for 11 million rows of 768 dimensions, inside the 128 GiB of the reference cluster (REQ-021).
- Compaction no longer builds graphs, so the build hook of `storage` goes away (DES-005).
- The link batches are a new message between nodes. They are a protected area, and a follower checks every row number and count before use (DES-007, DES-010).
- A graph is derived data. Losing it costs time, never records: it is rebuilt from the records.
- Two replicas may briefly hold graphs that differ by one batch, so an approximate search may differ slightly between them, as before (ADR-009).
- Splits share the parent's graph. In each half the other half's rows do not count, so each half rebuilds (DES-006).

## Open questions

- (smari) Confirm the 20% rebuild limit, link batches at least once a second, and checkpoints every 10 minutes (proposed).
