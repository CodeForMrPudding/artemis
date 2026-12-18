---
id: ADR-002
type: decision
title: Build storage, consensus and search in this repository
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-004, REQ-009, REQ-011]
  decisions: [ADR-003, ADR-006, ADR-007, ADR-008, ADR-009, ADR-016]
  designs: [ARCH-001, DES-012]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

`spec.md` section 1 rules out an embedded vector-search engine. It leaves open whether the storage engine (spec/05) and the Raft implementation (spec/07) are also written here. Durability (REQ-009) and replication (REQ-011) depend on how those two fit together.

## Decision

The storage engine, the Raft implementation, the similarity metrics and the search index are written in this repository. smari chose this on 2026-12-16.

Libraries are allowed for everything else: Micronaut, Netty, gRPC, Protocol Buffers, Micrometer, OpenTelemetry, Logback, and the cryptography in the JDK. Artemis never implements its own cryptography.

## Options considered

- **Write both here** — chosen. One log can serve Raft and crash recovery (ADR-016), and behavior is known end to end.
- **Own storage with a Raft library such as Apache Ratis** — less consensus risk. Rejected because the library brings its own log and snapshot format, which the storage engine would have to imitate.
- **RocksDB for storage and a Raft library** — the fastest way to a working cluster. Rejected because it adds native code to the image and replaces the storage code that exists.

## Consequences

- Consensus errors lose data silently, so the Raft code is tested in a deterministic simulator before anything uses it (ADR-006).
- The storage engine needs a crash simulator that kills writes midway and damages files (CR-002).
- More work falls on this project than with libraries; PLAN-001 orders it.
