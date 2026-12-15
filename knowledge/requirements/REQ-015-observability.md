---
id: REQ-015
type: requirement
title: Observability
status: draft
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: []
  requirements: [REQ-008, REQ-014, REQ-020]
  designs: [PRD-001]
  ux: [UX-002]
  test_specs: []
  guides: []
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002]
  code: [node/src/main/resources/logback.xml]
  tests: []
acceptance:
  - AC1: Each node exposes metrics in Prometheus text format (proposed) covering request count and latency by operation, errors by code, shard count and size, Raft leaders and replication lag, rebalancing moves in progress, and index build queue depth, and cache hit rates
  - AC2: Logs are structured, one JSON event per line (proposed), with time, level, node, module and the request id when there is one
  - AC3: A sampled request's trace covers the receiving node, query planning and each shard contacted, across nodes; the sampling rate is configurable
  - AC4: A liveness endpoint reports whether the process runs; a readiness endpoint reports whether the node has joined and recovered its shards, and is not ready during recovery
---

## Why

Operators diagnose latency and failures from metrics, logs and traces, and orchestrators such as Kubernetes need health signals (spec.md section 6.11).

## What

Every node emits metrics, structured logs and traces, and exposes liveness and readiness.

## Out of scope

- Dashboards and alerting rules (external tooling consumes what Artemis exposes).
