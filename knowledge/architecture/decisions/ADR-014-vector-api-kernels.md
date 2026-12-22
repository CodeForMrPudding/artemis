---
id: ADR-014
type: decision
title: Compute distances with the Java Vector API in a fixed shape
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-004, REQ-005, REQ-021]
  decisions: [ADR-001, ADR-004, ADR-009, ADR-021]
  designs: [ARCH-001, DES-003, DES-004, DES-013]
  standards: []
  plans: []
  changes: [CR-002, CR-003, CR-004]
---

## Context

Distance calculation dominates search and index building. Java may not reorder float additions, so a plain loop that sums floats does not use vector instructions.

Exact searches must also return the same records in the same order on every node (REQ-004 AC6, AC10). Nodes may have processors of different widths.

Support was checked on 2026-12-16. The release notes of GraalVM for JDK 24 and 25 describe Vector API support in native images. The option is `-H:+VectorAPISupport`, which is off by default in 25.0, and it cannot be combined with shared arenas (ADR-004).

## Decision

Distance functions use the Java Vector API (`jdk.incubator.vector`), and every implementation adds in the same fixed shape.

- **Fixed shape:** components are summed in 32 separate lanes, then the lanes are added in a fixed order. Processors with 128, 256 and 512-bit registers therefore produce identical bits. No fused multiply-add is used.
- **Scalar version:** a plain Java version with the same 32 lanes is always present. It is the test reference and the fallback where the Vector API is missing.
- **Codes:** DES-004 also needs the dot product and the sum of differences of vectors with one byte for each component. Whole numbers give the same result in every order, so they need no fixed shape.
- **Extreme values:** when a float result overflows or falls too low to be precise, the score is computed again in double precision.
- **Vector lengths** for cosine are computed in double precision when a record is written.

## Options considered

- **Vector API** — chosen. It uses vector instructions from Java, on x86 and ARM.
- **Plain loops** — no incubating module. Rejected as the main version because the additions stay scalar; kept as the fallback.
- **C code called through the foreign function interface** — fastest. Rejected because every platform needs its own build.

## Consequences

- The module is still incubating, so its interface may change with a Java release. Only the math module may use it.
- With 32 lanes and 4,096 components, each lane adds 128 numbers. DES-003 must show that the rounding error stays under the 1e-5 of REQ-005 AC5, and tests check it.
- The speed in a native image is not measured yet. The first change to the math module measures it on the virtual machine and in a native image. A poor result reopens this decision and ADR-004.
