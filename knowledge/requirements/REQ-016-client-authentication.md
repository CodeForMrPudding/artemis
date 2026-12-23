---
id: REQ-016
type: requirement
title: Client authentication
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-007, ADR-013, ADR-015, ADR-018]
  requirements: [REQ-008, REQ-012, REQ-017, REQ-018, REQ-020]
  designs: [ARCH-001, DES-001, DES-009, DES-011, DES-012, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-009, TST-011, TST-012, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-006, CR-010]
  code: [observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/TraceEndpoint.java]
  tests: [observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java]
acceptance:
  - AC1: Every client request, data and administration, is made under a valid credential, sent with the request or bound to its connection; a request without one is rejected with an authentication error and executes nothing
  - AC2: The operator can create and revoke credentials; a revoked credential is rejected within 10 s by every node, except as REQ-012 AC12 allows
  - AC3: No log, metric, audit event or error contains a credential's secret
  - AC4: Stored credentials cannot be turned back into the secret (stored as a one-way hash, proposed)
  - AC5: While a cluster has no credential, it creates the first one, holding cluster admin, from a secret the operator supplies in configuration (proposed); until then it refuses every request
  - AC6: Authentication applies in every mode, including development mode (REQ-018 AC1) and a one-node cluster (proposed)
  - AC7: An operator who can change a node's configuration and restart it can supply a recovery secret, from which the cluster creates a new credential holding cluster admin; each secret value creates one credential and counts as used from then on, existing credentials are unchanged, and the recovery is audited
  - AC8: A node that has been unable to confirm the current credentials and permissions for 10 s refuses requests as unavailable until it can, except as REQ-012 AC12 allows
  - AC9: While the cluster cannot create that credential because its own records have no majority, the recovery secret itself authorises cluster status and node removal on the node that has it configured, and the credential is created once the records have a majority again
---

## Why

A database reachable over a network must know who is calling before it does anything (spec.md section 6.12).

## What

Every client request is authenticated. The v1 mechanism (API keys, mutual TLS or tokens) is an architecture decision planned in CR-002 (ADR-013). AC3 to AC5, AC7 and AC9 assume credentials that carry a secret (proposed); if ADR-013 chooses client certificates instead, they change with it.

## Out of scope

- Single sign-on and external identity providers (OIDC) unless the mechanism decision picks them.
- Node-to-node authentication: REQ-018.

## Open questions

- (smari) Confirm storing only a one-way hash (AC4, proposed).
- (smari) Confirm the first-credential bootstrap (AC5, proposed) and that development mode keeps authentication (AC6, proposed).
- (smari) Do v1 credentials carry a secret, as AC3 to AC5, AC7 and AC9 assume (proposed)? ADR-013 decides the mechanism.
