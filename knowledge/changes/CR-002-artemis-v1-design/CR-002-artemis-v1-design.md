---
id: CR-002
type: change
title: Design Artemis in the knowledge base, for v1 and later features
status: draft
owner: smari
created: 2026-12-15
requested_by: smari
pipeline: PIPE-001
entry_stage: product
entry_step:
stage: intake
handoff:
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022, REQ-023, REQ-024, REQ-025, REQ-026, REQ-027]
  decisions: []
  designs: [PRD-001]
  ux: [UX-001, UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: []
  code: []
  tests: []
---

## Request

smari, 2026-12-15: "Apply it [the knowledge loop] to build Artemis. We will fully design it first for future features as well as the code we have now."

Learning mode is retired (CR-001), so the design covers every component at full depth, including the storage internals that were learner-owned.

Source material, all at commit `deee400`:

- `spec.md`: goals, non-goals, data model, query model, the 12 modules and their interactions, open questions.
- `spec/01` to `spec/12`: per-module purpose, responsibilities, dependencies, open questions.
- `.learning/journal.md`: codec requirements smari added on 2026-10-28 (CPU-efficient, fully off-heap, native endianness); the pending recommendation of explicit little-endian and encoding into caller-owned off-heap memory; the proposed log-structured storage substrate (components C1 to C7); collection configuration and payload deferred in code; native image needing Visual Studio Build Tools on Windows.
- Existing code in `storage/` and `node/`.

## Impact assessment

Everything is new; the knowledge base holds only CR-001's policy and standards.

**Product stage (this CR, now):**

| Item | What changes |
|---|---|
| PRD-001 | New. Product concept from `spec.md` sections 1 to 4: users, data model, capability map with milestones, principles, non-goals, what exists today |
| REQ-001 to REQ-021 | New. v1 behavior from `spec.md` goals and module responsibilities |
| REQ-022 | New. Record payload, v1 (`spec.md` section 3); deferred in code today |
| REQ-023 to REQ-027 | New. Later features: encryption at rest, multi-tenancy, cross-region replication, custom metrics, embedding provider hook |
| UX-001 | New. Query language and client API: grammar, structured requests, states, error catalogue |
| UX-002 | New. Cluster operation: node configuration, administration operations, monitoring endpoints, states, operator messages |
| Existing code | Traced, not changed: `Key`, `Vector`, `VectorRecord`, `StorageEngine` (REQ-002, REQ-003); `RecordCodec`, `CorruptRecordException`, `StorageConfiguration` (REQ-009); `node` application and `application.yml` (REQ-014) |
| `spec.md`, `spec/` | Not changed here. Superseded by PRD-001 and the REQs now, and by ARCH-001, the ADRs and the DES items at pre-development; a later CR removes them |

**Entry stage:** product, PIPE-001, because the change defines product behavior (requirements and interfaces) where none is recorded yet.

**Proposed values.** Many acceptance criteria carry numbers marked "(proposed)": limits, timeouts and performance targets `spec.md` does not give. Each is listed under its item's Open questions for smari to confirm or change at approval.

**Pre-development stage (planned, written after product approval):**

| Planned item | Content | Recommendation to decide at pre-development |
|---|---|---|
| ARCH-001 | Architecture from `spec.md` sections 5 to 7: modules, boundaries, interactions, request paths, deployment | — |
| ADR-001 | Runtime: Java 25, Micronaut 5, GraalVM native image | Record as built |
| ADR-002 | Engines built in this repository, no embedded vector-search or storage engine | Record from `spec.md` section 1 |
| ADR-003 | Storage substrate | Log-structured: write-ahead log, memtable, immutable segments, manifest, compaction (journal proposal) |
| ADR-004 | Persisted byte order and memory | Explicit little-endian; off-heap through the Foreign Function and Memory API (journal recommendation; smari asked for native endianness) |
| ADR-005 | Replication: one Raft group per shard (Multi-Raft) | Record from `spec.md` section 6.7 |
| ADR-006 | Raft implementation | Written here, consistent with ADR-002 (spec/07 lists it open) |
| ADR-007 | Metadata service on its own Raft group | Record from `spec.md` section 6.9 |
| ADR-008 | v1 partitioning | Hash of key; similarity-aware partitioning later (spec/06) |
| ADR-009 | v1 approximate index | HNSW with exact search as the fallback and correctness baseline (spec/04) |
| ADR-010 | Client wire protocol | Open: gRPC, HTTP+JSON or both (REQ-008 open question) |
| ADR-011 | Inter-node transport and serialization | Open (spec/10) |
| ADR-012 | Membership and failure detection | Open: SWIM-style gossip or heartbeats through the metadata service (spec/08) |
| ADR-013 | Client authentication mechanism | Open: API keys, mutual TLS or tokens (REQ-016) |
| ADR-014 | Vector kernels | Open: Java Vector API (incubator) or scalar code the compiler vectorizes; native image support decides |
| ADR-015 | Observability libraries | Open: Micrometer and OpenTelemetry, or others (REQ-015) |
| DES-001 to DES-012 | One design per module of `spec.md` section 6, each with interfaces, data model, failure handling, performance budgets | — |
| DES-013 | Record binary format and codec (`RecordCodec`), from the journal's codec requirements | — |
| TST-001 onward | One test specification per feature and per module with logic | — |
| GUIDE-001 | Client developer guide, from UX-001 | — |
| GUIDE-002 | Operator guide and runbooks, from UX-002 | — |
| PLAN-001 | Delivery order inside v1 (PRD-001 open question) | — |
| Implementation plan | In this CR, ordered by PLAN-001 | — |

**Development:** each module is built through its own CR after this design is approved, entering at development and following PLAN-001.

## Dependencies

CR-001 (adopt the knowledge loop) must merge first: this CR uses its templates, pipelines, standards and validator. The branch `cr-002-artemis-v1-design` starts from `cr-001-adopt-knowledge-loop` and is rebased onto `master` once CR-001 merges.

## Implementation plan

Written at pre-development.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
