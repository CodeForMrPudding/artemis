---
id: REQ-018
type: requirement
title: Encryption in transit
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-016]
  designs: [PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
acceptance:
  - AC1: 'Client connections use TLS 1.3 (proposed); a plaintext client connection is refused unless the operator enables development mode (proposed), which is defined as exactly this: plaintext client connections allowed'
  - AC2: A node in development mode logs a warning at start-up saying so
  - AC3: Node-to-node traffic is encrypted and mutually authenticated; a node whose certificate is not signed by the cluster's certificate authority cannot join or send any request
  - AC4: Certificates can be replaced on each node without restarting the cluster (proposed)
---

## Why

Vectors and metadata can reveal private data. They must not cross a network in the clear, and a stranger must not join the cluster (spec.md sections 6.10 and 6.12).

## What

All client and node-to-node traffic is encrypted, and nodes authenticate each other.

## Out of scope

- Encryption at rest: REQ-023.

## Open questions

- (smari) Confirm TLS 1.3 only, development mode, and certificate replacement without restart (spec/12 leaves rotation open).
