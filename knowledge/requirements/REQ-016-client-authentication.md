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
  - AC3: No log, metric, audit event or error contains a credential's secret; failed authentications are audited as REQ-020 AC1 defines
  - AC4: Stored credentials cannot be turned back into the secret (stored as a one-way hash, proposed)
  - AC5: A new cluster creates its first credential, with cluster administration permission, from a secret the operator supplies in configuration at first start (proposed); a cluster started without one refuses every request until it is set
  - AC6: Authentication applies in every mode, including development mode (REQ-018 AC1) and a one-node cluster (proposed)
---

## Why

A database reachable over a network must know who is calling before it does anything (spec.md section 6.12).

## What

Every client request is authenticated. The v1 mechanism (API keys, mutual TLS or tokens) is an architecture decision planned in CR-002.

## Out of scope

- Single sign-on and external identity providers (OIDC) unless the mechanism decision picks them.
- Node-to-node authentication: REQ-018.

## Open questions

- (smari) Confirm the first-credential bootstrap (AC5) and that development mode keeps authentication (AC6).
