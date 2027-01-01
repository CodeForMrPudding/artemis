---
id: ADR-014
type: decision
title: Compute distances with the Java Vector API in a fixed shape
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-31
links:
  requirements: [REQ-004, REQ-005, REQ-021]
  decisions: [ADR-001, ADR-004, ADR-009, ADR-021]
  designs: [ARCH-001, DES-003, DES-004, DES-013]
  standards: []
  plans: []
  changes: [CR-002, CR-003, CR-004, CR-005, CR-008, CR-009, CR-011, CR-012, CR-014]
---

## Context

Distance calculation dominates search and index building. Java may not reorder float additions, so a plain loop that sums floats does not use vector instructions.

Exact searches must also return the same records in the same order on every node (REQ-004 AC6, AC10). Nodes may have processors of different widths.

Support was checked on 2026-12-16. The release notes of GraalVM for JDK 24 and 25 describe Vector API support in native images. The option is `-H:+VectorAPISupport`, which is off by default in 25.0, and it cannot be combined with shared arenas (ADR-004).

## Decision

Distance functions use the Java Vector API (`jdk.incubator.vector`), and every implementation adds in the same fixed shape.

- **Fixed shape:** components are summed in 32 separate lanes, then the lanes are added in a fixed order. Processors with 128, 256 and 512-bit registers therefore produce identical bits.
- **Fused multiply-add** multiplies and adds with one rounding. Only `l2` uses it, in every float32 version, so the bits stay the same. The computation in double precision does not. The other metrics multiply, round, then add.
- **Scalar version:** a plain Java version with the same 32 lanes is always present. It is the test reference and the fallback where the Vector API is missing.
- **Codes:** DES-004 also needs the dot product and the sum of differences of vectors with one byte for each component. Whole numbers give the same result in every order, so they need no fixed shape.
- **Extreme values:** when a float result overflows or falls too low to be precise, the score is computed again in double precision.
- **Vector lengths** for cosine are computed in double precision when a record is written.

## Options considered

- **Vector API** — chosen. It uses vector instructions from Java, on x86 and ARM.
- **Plain loops** — no incubating module. Rejected as the main version because the additions stay scalar; kept as the fallback.
- **C code called through the foreign function interface** — fastest. Rejected because every platform needs its own build.

- **Fused multiply-add for `l2`** — chosen (CR-012). A square too small for a normal float32 is then never stored, and storing it is what made such comparisons about 50 times slower.
- **Fused multiply-add for every metric** — not chosen. `dot` and `cosine` use a scaled query instead (DES-003), and `manhattan` multiplies nothing.

## Consequences

- The processor needs a fused multiply-add instruction. ARM processors of 64 bits have it; x86 processors must have FMA3. Without it Java computes the same bits in software. CR-012 measured the plain version hundreds of times slower.
- The module is still incubating, so its interface may change with a Java release. Only the math module may use it.
- With 32 lanes and 4,096 components, each lane adds 128 numbers. DES-003 must show that the rounding error stays under the 1e-5 of REQ-005 AC5, and tests check it.
- CR-003 measured a native image at 57 to 68% of the virtual machine for distances in cache, so production runs on the virtual machine (ADR-001).
