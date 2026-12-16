---
id: ADR-010
type: decision
title: Serve clients over gRPC only
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-007, REQ-008, REQ-018]
  decisions: [ADR-011, ADR-013, ADR-015]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

REQ-008 needs a network API with deadlines, typed errors and size limits, and leaves the protocol open. A request can carry 4,096 float32 components and a payload of 1 MiB.

## Decision

Clients use gRPC over HTTP/2 with Protocol Buffers messages. smari chose this on 2026-12-16.

- One `.proto` package, `artemis.v1`, defines every operation of UX-001 and UX-002. Field numbers are never reused.
- Vectors are `bytes` fields holding little-endian float32 values (ADR-004), so the server reads them without converting each number.
- A failed request returns a gRPC status and an `ErrorDetail` message with the `code`, `message`, `retryable`, `request_id` and extra fields of UX-001.
- The deadline is the gRPC deadline; `deadline_ms` in UX-001 describes it.
- Health and metrics stay on plain HTTP on their own port (REQ-015 AC5).

## Options considered

- **gRPC only** — chosen. Compact, with deadlines built in and generated clients for many languages.
- **HTTP with JSON only** — works from any tool. Rejected because a vector as text is several times larger and slower to read.
- **Both** — serves every user. Rejected for v1 because each operation, error and test would exist twice. JSON can be added later in front of the same operations.

## Consequences

- Browsers cannot call Artemis directly, and manual calls need a tool such as `grpcurl`.
- The library is `micronaut-grpc`, whose version 5 documentation exists. No source found confirms that it works in a native image, so the first API change must prove it.
- The generated clients are the client libraries of v1. Wrappers for single languages need their own CR.
