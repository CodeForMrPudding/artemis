---
id: ADR-004
type: decision
title: Persist little-endian bytes and keep bulk data off the Java heap
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-002, REQ-009, REQ-021]
  decisions: [ADR-001, ADR-003, ADR-009, ADR-010, ADR-011, ADR-014, ADR-020, ADR-021]
  designs: [ARCH-001, DES-001, DES-003, DES-005, DES-006, DES-010, DES-013]
  standards: []
  plans: []
  changes: [CR-002, CR-003, CR-004, CR-005]
---

## Context

Files and snapshots move between nodes, so their byte order must not depend on the machine. smari asked on 2026-10-28 for a codec that is CPU-efficient, fully off-heap and in native byte order. Vectors are most of the data, and copying them through the Java heap would cost time and garbage collection.

A limit found on 2026-12-16 shapes the second half of this decision. GraalVM 25.0 refuses to build a native image that uses both `Arena.ofShared` and the Vector API (GraalVM source, `SubstrateOptions.java`, issue GR-65162). ADR-014 needs the Vector API, and `node/build.gradle.kts` turns shared arenas on today.

## Decision

Every number Artemis writes to disk or sends between nodes is little-endian, named explicitly in code. smari chose this on 2026-12-16.

- **Off-heap:** the memtable, segments and codec work on `MemorySegment` from the Foreign Function and Memory API, never on `byte[]`.
- **Codec:** it encodes into memory the caller owns. Encoding allocates nothing for the vector, the key and the payload; only sorting the metadata may create short-lived objects (DES-013). DES-013 replaces the `byte[]` signatures of `RecordCodec`.
- **No shared arenas:** memory used by several threads comes from `Arena.global` and is never given back while the node runs. The build option `-H:+SharedArenaSupport` is removed.
- **Lifetime:** files are read into this memory, not mapped (ADR-020). Artemis counts the readers of each file itself, and deletes a file after its last reader ends.
- **Reuse:** memtables use a fixed set of memory blocks again and again, so flushing allocates nothing. Their total has one limit for the whole node (DES-005).

## Options considered

- **Explicit little-endian** — chosen. It equals native order on x86 and ARM, so it costs nothing there and stays readable everywhere.
- **Native order** — the original request. Rejected by smari because a file from a machine with the other order would be misread.
- **Shared arenas with scalar math** — memory is released exactly when asked. Rejected because distance calculations would lose vector instructions (ADR-014).
- **Heap arrays** — simplest. Rejected because gigabytes of vectors on the heap make garbage collection pauses long.

## Consequences

- Java counts this memory against `MaxDirectMemorySize`, also in a native image (JDK source, `SegmentFactories.java`). The build sets that limit high, and Artemis keeps its own limit (DES-005).
- A later GraalVM version may lift the limit; `Arena.ofShared` can then return without changing any file format.
