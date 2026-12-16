---
id: ADR-004
type: decision
title: Persist little-endian bytes and keep bulk data off the Java heap
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-002, REQ-009, REQ-021]
  decisions: [ADR-003, ADR-011, ADR-014]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Files and snapshots move between nodes, so their byte order must not depend on the machine. smari asked on 2026-10-28 for a codec that is CPU-efficient, fully off-heap and in native byte order. Vectors are most of the data, and copying them through the Java heap would cost time and garbage collection.

A limit found on 2026-12-16 shapes the second half of this decision. GraalVM 25.0 refuses to build a native image that uses both `Arena.ofShared` and the Vector API (GraalVM source, `SubstrateOptions.java`, issue GR-65162). ADR-014 needs the Vector API, and `node/build.gradle.kts` turns shared arenas on today.

## Decision

Every number Artemis writes to disk or sends between nodes is little-endian, named explicitly in code. smari chose this on 2026-12-16.

- **Off-heap:** the memtable, segments and codec work on `MemorySegment` from the Foreign Function and Memory API, never on `byte[]`.
- **Codec:** it encodes into memory the caller owns, so encoding allocates nothing. DES-013 replaces the `byte[]` signatures of `RecordCodec`.
- **No shared arenas:** memory used by several threads comes from `Arena.ofAuto` or `Arena.global`. The build option `-H:+SharedArenaSupport` is removed.
- **Lifetime:** Artemis counts the readers of each mapped file itself. A file is deleted after its last reader ends.

## Options considered

- **Explicit little-endian** — chosen. It equals native order on x86 and ARM, so it costs nothing there and stays readable everywhere.
- **Native order** — the original request. Rejected by smari because a file from a machine with the other order would be misread.
- **Shared arenas with scalar math** — memory is released exactly when asked. Rejected because distance calculations would lose vector instructions (ADR-014).
- **Heap arrays** — simplest. Rejected because gigabytes of vectors on the heap make garbage collection pauses long.

## Consequences

- `Arena.ofAuto` releases memory only when the garbage collector finds it unreachable. Disk space of a deleted but still mapped file is freed only then, and Windows refuses to delete such a file before.
- The storage design must therefore bound that delay to meet REQ-002 AC11: it retries deletions and asks for a collection when too much space waits.
- A later GraalVM version may lift the limit; `Arena.ofShared` can then return without changing any file format.
