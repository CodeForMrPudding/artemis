---
id: REQ-016
type: requirement
title: Client authentication
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-008, REQ-017, REQ-018, REQ-020]
  designs: [PRD-001]
  ux: [UX-001, UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: Every client request, data and administration, carries a credential; a request without a valid credential is rejected with an authentication error and executes nothing
  - AC2: The operator can create and revoke credentials; a revoked credential is rejected by every node within 10 s (proposed)
  - AC3: Every failed authentication is written to the audit log (REQ-020); no log, metric or error contains the credential's secret
  - AC4: Stored credentials cannot be turned back into the secret (stored as a one-way hash, proposed)
---

## Why

A database reachable over a network must know who is calling before it does anything (spec.md section 6.12).

## What

Every client request is authenticated. The v1 mechanism (API keys, mutual TLS or tokens) is an architecture decision planned in CR-002.

## Out of scope

- Single sign-on and external identity providers (OIDC) unless the mechanism decision picks them.
- Node-to-node authentication: REQ-018.
