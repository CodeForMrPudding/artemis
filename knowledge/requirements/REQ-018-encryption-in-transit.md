---
id: REQ-018
type: requirement
title: Encryption in transit
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-010, ADR-011, ADR-013]
  requirements: [REQ-015, REQ-016, REQ-023]
  designs: [ARCH-001, DES-001, DES-007, DES-009, DES-010, DES-012, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-007, TST-009, TST-010, TST-012, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: 'Client connections use TLS 1.3 (proposed); a plaintext client connection is refused unless the operator enables development mode (proposed), which is defined as exactly this: plaintext client connections allowed'
  - AC2: A node in development mode logs a warning at start-up saying so
  - AC3: Node-to-node traffic is encrypted and mutually authenticated; a node whose certificate is not signed by the cluster's certificate authority (proposed) cannot join or send any request
  - AC4: Certificates can be replaced on each node without restarting the cluster (proposed)
  - AC5: A node without its own certificate, private key and certificate authority refuses to start and names the missing setting, except a one-node cluster in development mode, which needs none and cannot be joined until they are set (proposed)
  - AC6: A connection from a node that claims another node id than its certificate names is refused
  - AC7: A node that is not a current member of the cluster is refused everything except what it needs to form or join a cluster
---

## Why

Vectors and metadata can reveal private data. They must not cross a network in the clear, and a stranger must not join the cluster (spec.md sections 6.10 and 6.12).

## What

All client and node-to-node traffic is encrypted, and nodes authenticate each other.

## Out of scope

- Encryption at rest: REQ-023.

## Open questions

- (smari) Confirm TLS 1.3 only and development mode (AC1, proposed).
- (smari) Confirm one certificate authority per cluster (AC3, proposed; spec/10 says "mutual TLS or equivalent") and replacing certificates without a restart (AC4, proposed; spec/12 leaves rotation open).
- (smari) Confirm that a node refuses to start without certificates, except a one-node development cluster (AC5, proposed).
- (smari) The health and metrics port (REQ-015 AC5) is not a client connection, so AC1 does not cover it. Should it support TLS?
