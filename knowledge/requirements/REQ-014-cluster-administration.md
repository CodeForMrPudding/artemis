---
id: REQ-014
type: requirement
title: Cluster administration
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-007, ADR-012]
  requirements: [REQ-001, REQ-008, REQ-009, REQ-011, REQ-012, REQ-015, REQ-017]
  designs: [ARCH-001, DES-001, DES-008, DES-009, DES-010, DES-011, DES-012, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-008, TST-009, TST-010, TST-011, TST-012, TST-014]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-005, CR-006, CR-010, CR-013]
  code: [node/src/main/java/io/artemis/node/Application.java, node/src/main/resources/application.yml, storage/src/main/java/io/artemis/storage/StorageConfiguration.java, node/build.gradle.kts, observability/src/main/java/io/artemis/observability/MonitoringConfiguration.java, observability/src/main/java/io/artemis/observability/ObservabilityConfiguration.java, observability/src/main/java/io/artemis/observability/InvalidSettingException.java, node/src/main/java/io/artemis/node/ClusterConfiguration.java]
  tests: [node/src/test/java/io/artemis/node/NodeTest.java, observability/src/test/java/io/artemis/observability/SettingsTest.java, node/src/test/java/io/artemis/node/ApplicationTest.java, storage/src/test/java/io/artemis/storage/StorageConfigurationTest.java]
acceptance:
  - AC1: A single node started with no peers forms a one-node cluster that serves every operation, with one replica per shard (REQ-011 AC8)
  - AC2: A new cluster forms from 2 or more nodes (proposed) each started with the addresses of the others
  - AC3: A node started with the address of any existing node joins the cluster without other nodes restarting
  - AC4: 'Cluster status lists every member with its state (proposed names: joining, up, down, leaving), its shard replica count and its data size'
  - AC5: The operator can decommission a node and see its progress as replicas still to move
  - AC6: Administration operations that change something, and those that read cluster status, credentials, limits or the audit log, need cluster admin, except that admin on a collection also allows granting and revoking permissions on that collection (proposed); data operations need read or write (REQ-017)
  - AC7: Every node reads its settings from its configuration file and environment; an unrecognised setting under `artemis.` in the file, or an invalid value from either source, stops start-up with the setting's name in the error, and an unrecognised `ARTEMIS_` environment variable is logged (proposed)
  - AC8: Cluster status also gives the number of shards with fewer replicas than configured, the number that cannot accept writes because no majority of their replicas is up and undamaged, and the number with a replica offline because it is damaged (REQ-009 AC4)
  - AC9: For each shard counted in AC8, cluster status names the shard, its collection and the nodes that hold its replicas, for up to 1000 shards, and says when there are more (proposed)
---

## Why

Operators need to form a cluster, grow or shrink it and see its health without editing internals (spec.md section 6.1, cluster admin endpoints).

## What

Artemis offers administration operations for cluster formation, membership, status and decommissioning, separate from data operations.

## Out of scope

- A graphical console.
- Rolling upgrades between versions (not requested yet).

## Open questions

- (smari) Confirm forming a cluster from 2 nodes (AC2, proposed). It works, but losing either node stops every request except status and node removal until the node returns or is removed; 3 nodes are needed to keep working through a loss.
- (smari) Confirm that status names the shards in trouble and their collections, up to 1000 of them (AC9, proposed).
- (smari) Confirm the node state names (AC4, proposed), collection admins granting permissions on their collection (AC6, proposed) and strict configuration checking (AC7, proposed).
