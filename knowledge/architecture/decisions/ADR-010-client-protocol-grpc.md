---
id: ADR-010
type: decision
title: Serve clients over gRPC only
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  ux: [UX-001, UX-002]
  requirements: [REQ-007, REQ-008, REQ-015, REQ-018]
  decisions: [ADR-004, ADR-011, ADR-013, ADR-015]
  designs: [ARCH-001, DES-001, DES-002, DES-009, DES-011, DES-012]
  standards: []
  plans: []
  changes: [CR-002, CR-003]
---

## Context

REQ-008 needs a network API with deadlines, typed errors and size limits, and leaves the protocol open. A request can carry 4,096 float32 components and a payload of 1 MiB.

## Decision

Clients use gRPC over HTTP/2 with Protocol Buffers messages. smari chose this on 2026-12-16.

- One `.proto` package, `artemis.v1`, defines every operation of UX-001 and UX-002. Field numbers are never reused.
- Vectors are `bytes` fields holding little-endian float32 values (ADR-004), so the server reads them without converting each number.
- A failed request returns a gRPC status and an `ErrorDetail` message with the `code`, `message`, `retryable`, `request_id` and extra fields of UX-001.
- **Transport:** TLS 1.3 from the JDK. Plaintext is accepted only in development mode (REQ-018 AC1). Changed certificate files are read again and used for new connections (REQ-018 AC4). The API key travels as ADR-013 says.
- **Deadline:** the request field `deadline_ms` sets it, and the server answers `TIMEOUT` with all its fields when it passes. A client sets the gRPC deadline at least 1 s later (proposed), so that answer arrives. With only a gRPC deadline, the server answers 100 ms before it (proposed).
- **Size limit:** the credential arrives before the message, so the server checks it and the limits first, in the order of UX-001. It then compares the length at the start of the message with 16 MiB before reading the rest. It answers `REQUEST_TOO_LARGE` itself, so the client gets an `ErrorDetail` and not the library's bare status.
- **Port:** `artemis.client.address` (UX-002).
- Health and metrics stay on plain HTTP on their own port (REQ-015 AC5).

## Options considered

- **gRPC only** — chosen. Compact, with deadlines built in and generated clients for many languages.
- **HTTP with JSON only** — works from any tool. Rejected because a vector as text is several times larger and slower to read.
- **Both** — serves every user. Rejected for v1 because each operation, error and test would exist twice. JSON can be added later in front of the same operations.

## Consequences

- Browsers cannot call Artemis directly, and manual calls need a tool such as `grpcurl`.
- The library is `micronaut-grpc`, whose version 5 documentation exists. No source found confirms that it works in a native image. The first API change must prove that, and that the server can answer an oversized message as described.
- gRPC client libraries refuse answers over 4 MiB unless told otherwise. GUIDE-001 tells developers to raise that to 64 MiB (REQ-008 AC7).
- When a connection breaks, no answer arrives and the client library reports its own error. GUIDE-001 tells developers to treat a write's outcome as unknown then.
- The generated clients are the client libraries of v1. Wrappers for single languages need their own CR.

## Open questions

- (smari) Confirm the 1 s and 100 ms deadline margins (proposed).
