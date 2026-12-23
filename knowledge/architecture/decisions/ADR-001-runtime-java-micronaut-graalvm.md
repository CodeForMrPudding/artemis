---
id: ADR-001
type: decision
title: Run on Java 25 and Micronaut 5, on the virtual machine of Oracle GraalVM
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-22
links:
  requirements: [REQ-021]
  decisions: [ADR-004, ADR-014, ADR-020]
  designs: [ARCH-001, DES-001, DES-003, DES-005, DES-011]
  standards: [STD-003]
  plans: []
  changes: [CR-002, CR-003, CR-004, CR-005, CR-006, CR-008, CR-010]
---

## Context

Artemis needs one language and runtime for storage, consensus, search and the network. The storage and node modules already use Java 25 with Micronaut 5.2, and the build is set up for a GraalVM native image. This record states that choice and its limits.

CR-003 measured the native image against the virtual machine on 2026-12-18. Distances in cache ran at 57 to 68%, and CRC32C at 8%. REQ-021 now asks for a search p99 of 2 ms, and CR-004 changes this record.

## Decision

All Artemis code is Java 25 on Micronaut 5. Production runs it on the Java virtual machine of Oracle GraalVM 25, the JDK that CR-003 measured.

- The virtual machine is the delivery form, with the generational Z collector. Its pauses are expected under 1 ms (proposed), and TST-014 measures them. No native image is built.
- Before a node reports ready, it runs the distance and checksum code until the compiler has optimized it (DES-001). The first searches are then not slow.
- Code uses compile-time injection and no runtime reflection, as Micronaut expects. It no longer needs to run as a native image.
- Every module may declare its settings as a configuration record (STD-003 rule 7) and use compile-time injection. Classes that hold logic take what they need in the constructor, so a test builds them without Micronaut.
- Production runs only on Linux; smari chose this on 2026-12-17. It covers x86-64 and ARM64 (proposed). Windows and macOS are for development. Java cannot sync a directory on Windows, so a power loss there may undo a rename (DES-005).

## Options considered

- **Java with Micronaut on the virtual machine** — chosen. Its compiler optimizes while running: distances in cache run up to 1.75 times faster than in the image, and CRC32C 12 times faster (CR-003).
- **Java with Micronaut and a native image** — the first choice: fast start and a small process. Rejected by CR-004: it misses the 70% speed rule of CR-003, and it has no Z collector.
- **Rust or C++** — no garbage collector and direct control of memory. Rejected because the existing code, tests and build are Java.

## Consequences

- Libraries no longer need to work in a native image.
- Large data lives outside the Java heap (ADR-004), so garbage collection pauses stay short.
- A node starts in seconds, not milliseconds, and its warm-up adds to that. A restart is rare, and REQ-011 AC4 allows 10 s for a shard to move.
- CRC32C keeps its fast path from the processor, so CR-003's question on the block checksum loses its reason.
- The build drops the native image options of `node` once this record is approved (CR-004).

## Open questions

- (smari) Confirm both processor types, x86-64 and ARM64 (proposed).
