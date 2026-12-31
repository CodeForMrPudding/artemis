---
id: ADR-004
type: decision
title: Persist little-endian bytes and keep bulk data off the Java heap
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-22
links:
  requirements: [REQ-002, REQ-009, REQ-021]
  decisions: [ADR-001, ADR-003, ADR-009, ADR-010, ADR-011, ADR-014, ADR-020, ADR-021]
  designs: [ARCH-001, DES-001, DES-003, DES-005, DES-006, DES-010, DES-013, DES-004]
  standards: []
  plans: []
  changes: [CR-002, CR-003, CR-004, CR-005, CR-007, CR-013]
---

## Context

Files and snapshots move between nodes, so their byte order must not depend on the machine. smari asked on 2026-10-28 for a codec that is CPU-efficient, fully off-heap and in native byte order. Vectors are most of the data, and copying them through the Java heap would cost time and garbage collection.

A limit found on 2026-12-16 first shaped the second half of this decision. GraalVM 25.0 refuses to build a native image that uses both `Arena.ofShared` and the Vector API (GraalVM source, `SubstrateOptions.java`, issue GR-65162). ADR-014 needs the Vector API, so all shared memory came from `Arena.global` and was never given back.

Since CR-004, production runs on the virtual machine (ADR-001), where the two work together. CR-005 therefore decided again how memory is freed. A trial on 2026-12-22 measured the cost of a close (`tools/arena-trial/ArenaCloseTrial.java`, see Consequences).

## Decision

Every number Artemis writes to disk or sends between nodes is little-endian, named explicitly in code. smari chose this on 2026-12-16.

- **Off-heap:** the memtable, segments and codec work on `MemorySegment` from the Foreign Function and Memory API, never on `byte[]`.
- **Codec:** it encodes into memory the caller owns. Encoding allocates nothing for the vector, the key and the payload; only sorting the metadata may create short-lived objects (DES-013). DES-013 replaces the `byte[]` signatures of `RecordCodec`.
- **Lifetime:** files are read into this memory, not mapped (ADR-020). Artemis counts the readers of each file itself, and deletes a file after its last reader ends.
- **Two kinds of memory,** which smari chose on 2026-12-22 (CR-005):

| Memory | From | Freed |
|---|---|---|
| Each shard's search data: its live graph, codes, full vectors, keys, row entries, key and name tables and filter lists (ADR-021) | An arena of its own, from `Arena.ofShared`. A rebuild's new graph gets a new arena | When its count of users falls to zero: the shard has left the node, or a rebuild's old graph has no user left. DES-004 names every user and how a count is taken |
| Memtables and the block cache | Fixed blocks from `Arena.global` | Never while the node runs. The blocks are used again and again, so flushing and reading allocate nothing |

- **Closing an arena** happens on a background thread, never on a search or apply thread. A close that throws is logged and tried again; the memory counts as used until it closes. A read of a closed arena throws instead of returning bytes. Artemis treats that as a fault of its own: the request fails with an internal error, and the node logs it.
- **A reused cache block is guarded.** Before it rewrites a block, the cache claims it, and a claimed block cannot be held. A reader that has its hold reads the block's name again, file id and block number, and reads the bytes only when the name matches. A file id is random and 128 bits long, so two files never share one (DES-005).
- **A memtable piece names its memtable,** as a check for faults. The guard there is that a piece returns to the supply only after the last reader of its memtable (DES-005).
- **One limit of memory counts.** The start script sets `-XX:MaxDirectMemorySize=64t` (proposed), far above any machine, so Java never refuses memory that Artemis allows. `artemis.storage.memory-mib` is the limit, and Artemis keeps to it (DES-005).

## Options considered

- **Explicit little-endian** — chosen. It equals native order on x86 and ARM, so it costs nothing there and stays readable everywhere.
- **Native order** — the original request. Rejected by smari because a file from a machine with the other order would be misread.
- **Shared arenas for search data, reused blocks for the rest** — chosen in CR-005. Search data is large and freed rarely; the cache and memtables reuse blocks many times a second.
- **`Arena.global` for everything** — decided first, while a native image could not have shared arenas. Replaced in CR-005: memory never returns to the machine, and a fault in reuse could hand a reader another shard's bytes.
- **Shared arenas everywhere** — memory is released exactly when asked. Rejected: a close blocks its thread for about 4 ms, too much for blocks reused many times a second.
- **Shared arenas with scalar math** — rejected while a native image was the delivery form, because distance calculations would lose vector instructions (ADR-014). The virtual machine has no such limit.
- **Heap arrays** — simplest. Rejected because gigabytes of vectors on the heap make garbage collection pauses long.

## Consequences

- Java counts this memory against `MaxDirectMemorySize` (JDK source, `SegmentFactories.java`). Its default is the size of the heap, which would refuse a node its memory. The start script raises it, and DES-001 checks `artemis.storage.memory-mib` against the machine's memory.
- A shard that leaves the node, or a rebuild that ends, gives its memory back to the machine. The memory of memtables and of the block cache stays with the node.
- **A close costs searches little.** In the trial of 2026-12-22, on Windows 11 and an Intel i5-13600K, 5 threads searched one arena under the Z collector. Meanwhile another arena of 64 MiB, which no reader touched, was closed every 30 ms, far more often than Artemis closes one:
  - the closing thread waited about 4 ms, 5.6 to 6.2 ms at most;
  - searches of 64 rows took 14.7 µs at p50 either way. p99 rose from 17.7–18.1 µs to 20.9–21.4 µs, and p99.9 about doubled, from 62–90 µs to 122–130 µs.
  - The trial did not measure arenas of many GiB, or a node's full number of threads. TST-004 P-11 does, on Linux.
- The Vector API reads memory of a shared arena as it reads any other (ADR-014).
- Netty's limit of direct memory follows Java's, so it rises too. Network input stays bounded by its own limits: the reservations of the client port (DES-001) and the limits of each message and stream (DES-010).
- The native image is no longer built (ADR-001). Shared arenas would not work in it.
