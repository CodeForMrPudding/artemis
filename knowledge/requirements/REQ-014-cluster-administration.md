---
id: REQ-014
type: requirement
title: Cluster administration
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-001, REQ-008, REQ-009, REQ-012, REQ-015, REQ-017]
  designs: [PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: [node/src/main/java/io/artemis/node/Application.java, node/src/main/resources/application.yml, storage/src/main/java/io/artemis/storage/StorageConfiguration.java]
  tests: [node/src/test/java/io/artemis/node/NodeTest.java]
acceptance:
  - AC1: A single node started with no peers forms a one-node cluster that serves every operation (proposed)
  - AC2: A new cluster forms from 3 or more nodes (proposed) each started with the addresses of the others
  - AC3: A node started with the address of any existing node joins the cluster without other nodes restarting
  - AC4: 'Cluster status lists every node with its state (proposed names: joining, up, down, leaving), its shard replica count and data size, plus the number of shards below their replication factor'
  - AC5: The operator can decommission a node and see its progress as replicas still to move
  - AC6: Administration operations (creating and dropping collections, membership, credentials, permissions, limits, audit) need administration permission; data operations need read or write permission (REQ-017)
  - AC7: Every node reads its settings from its configuration file and environment, and an unrecognised setting under `artemis.` or an invalid value stops start-up with the setting's name in the error (proposed)
---

## Why

Operators need to form a cluster, grow or shrink it and see its health without editing internals (spec.md section 6.1, cluster admin endpoints).

## What

Artemis offers administration operations for cluster formation, membership, status and decommissioning, separate from data operations.

## Out of scope

- A graphical console.
- Rolling upgrades between versions (not requested yet).

## Open questions

- (smari) Confirm the single-node cluster (AC1), the node state names (AC4) and strict configuration checking (AC7).
- (smari) Is a cluster of 2 nodes allowed? With 3 replicas by default it cannot place every replica.
