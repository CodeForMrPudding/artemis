---
id: REQ-008
type: requirement
title: Client API
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-010, ADR-015]
  requirements: [REQ-001, REQ-007, REQ-014, REQ-015, REQ-016, REQ-019]
  designs: [ARCH-001, DES-001, DES-002, DES-004, DES-010, DES-011, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-004, TST-010, TST-011, TST-014]
  guides: [GUIDE-001]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-010]
  code: [observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/RequestContext.java, observability/src/main/java/io/artemis/observability/Spans.java]
  tests: [observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/RequestContextTest.java]
acceptance:
  - AC1: A client can perform every data operation (put, read, delete, search) and every collection operation (REQ-001) over the network, through any instance that serves the client API
  - AC2: Every response carries a request id, and the node's logs for that request carry the same id (REQ-015)
  - AC3: Every error response has a stable machine-readable code from the catalogues in UX-001 and UX-002, a human-readable message, and a flag saying whether retrying can succeed
  - AC4: A request body over 16 MiB (proposed) is rejected with request-too-large and executes nothing
  - AC5: A client can set a deadline per request; a request that passes its deadline fails with a timeout error, and the error says whether a write's outcome is unknown
  - AC6: A client that sends no deadline gets the server default of 30 s (proposed)
  - AC7: A request whose response would exceed 64 MiB (proposed) fails with response-too-large naming the limit, and the client can lower k or leave out vectors and payloads
  - AC8: An instance too loaded to take a request rejects it at once with a retryable overloaded error instead of queuing it without bound
---

## Why

Applications reach Artemis over the network. They need one consistent way to call every operation, read errors and decide whether to retry (spec.md section 6.1).

## What

Artemis exposes a client API for data and collection operations. Any instance that serves the client API can serve any request; where those instances run is decided in ARCH-001. The wire protocol is an architecture decision (planned in CR-002).

## Out of scope

- Client libraries for specific languages.
- The wire protocol itself: gRPC, HTTP+JSON or both is decided at pre-development.

## Open questions

- (smari) Confirm the 16 MiB request limit (AC4), the 30 s default deadline (AC6) and the 64 MiB response limit (AC7), all proposed.
- (smari) Is an HTTP+JSON surface wanted for v1 alongside, or instead of, gRPC? spec/01 lists it as open.
