---
id: REQ-008
type: requirement
title: Client API
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-007, REQ-014, REQ-015, REQ-016, REQ-019]
  designs: [PRD-001]
  ux: [UX-001]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: A client can perform every data operation (put, read, delete, search) and every collection operation (REQ-001) over the network through any node
  - AC2: Every response carries a request id, and the node's logs for that request carry the same id (REQ-015)
  - AC3: Every error response has a stable machine-readable code from the catalogue in UX-001, a human-readable message, and a flag saying whether retrying can succeed
  - AC4: A request body over 16 MiB (proposed) is rejected with request-too-large and executes nothing
  - AC5: A client can set a deadline per request; a request that passes its deadline fails with a timeout error, and the error says whether a write's outcome is unknown
  - AC6: A client that sends no deadline gets the server default of 30 s (proposed)
---

## Why

Applications reach Artemis over the network. They need one consistent way to call every operation, read errors and decide whether to retry (spec.md section 6.1).

## What

Each node exposes a client API for data and collection operations. Any node can serve any request. The wire protocol is an architecture decision (planned in CR-002).

## Out of scope

- Client libraries for specific languages.
- The wire protocol itself: gRPC, HTTP+JSON or both is decided at pre-development.

## Open questions

- (smari) Confirm the 16 MiB request limit and 30 s default deadline.
- (smari) Is an HTTP+JSON surface wanted for v1 alongside, or instead of, gRPC? spec/01 lists it as open.
