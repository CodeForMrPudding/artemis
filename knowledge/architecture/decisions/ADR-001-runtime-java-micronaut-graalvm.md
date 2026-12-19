---
id: ADR-001
type: decision
title: Run on Java 25, Micronaut 5 and GraalVM native image
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-021]
  decisions: [ADR-004, ADR-014, ADR-020]
  designs: [ARCH-001, DES-001, DES-003, DES-005, DES-011]
  standards: [STD-003]
  plans: []
  changes: [CR-002, CR-003, CR-004]
---

## Context

Artemis needs one language and runtime for storage, consensus, search and the network. The storage and node modules already use Java 25 with Micronaut 5.2, and the build is set up for a GraalVM native image. This record states that choice and its limits.

## Decision

All Artemis code is Java 25 on Micronaut 5, and it must run both on the Java virtual machine and as a GraalVM native image.

- The native image is the delivery form. Development and tests run on the virtual machine.
- No code depends on runtime reflection, runtime class generation or runtime compilation, because a native image has none of them by default.
- Every module may declare its settings as a configuration record (STD-003 rule 7) and use compile-time injection. Classes that hold logic take what they need in the constructor, so a test builds them without Micronaut.
- Production runs only on Linux; smari chose this on 2026-12-17. It covers x86-64 and ARM64 (proposed). Windows and macOS are for development. Java cannot sync a directory on Windows, so a power loss there may undo a rename (DES-005).

## Options considered

- **Java with Micronaut and a native image** — chosen. Dependency injection works at compile time, which a native image needs. The existing build already targets it.
- **Java on the virtual machine only** — simpler, and its compiler optimizes while running. Rejected because the existing project targets a native image; it stays the fallback if a native image cannot meet REQ-021.
- **Rust or C++** — no garbage collector and direct control of memory. Rejected because the existing code, tests and build are Java.

## Consequences

- Every library must work in a native image; each ADR that adds one says how that is checked.
- Large data lives outside the Java heap (ADR-004), so garbage collection pauses stay short.
- A native image on Windows needs Visual Studio Build Tools, which are not installed yet. Until they are, the native image is untested on this machine.

## Open questions

- (smari) Confirm both processor types, x86-64 and ARM64 (proposed).
