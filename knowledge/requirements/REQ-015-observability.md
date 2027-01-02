---
id: REQ-015
type: requirement
title: Observability
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-010, ADR-011, ADR-015, ADR-017, ADR-020, ADR-022]
  requirements: [REQ-008, REQ-009, REQ-014, REQ-018, REQ-020]
  designs: [ARCH-001, DES-001, DES-004, DES-005, DES-006, DES-008, DES-009, DES-011, PRD-001]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005, TST-008, TST-009, TST-011, TST-014]
  guides: [GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-006, CR-010, CR-013]
  code: [node/src/main/resources/logback.xml, observability/src/main/java/io/artemis/observability/Meters.java, observability/src/main/java/io/artemis/observability/MetricCatalogue.java, observability/src/main/java/io/artemis/observability/MetricsText.java, observability/src/main/java/io/artemis/observability/MetricsPage.java, observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/LogQueue.java, observability/src/main/java/io/artemis/observability/RequestContext.java, observability/src/main/java/io/artemis/observability/Spans.java, observability/src/main/java/io/artemis/observability/SpanQueue.java, observability/src/main/java/io/artemis/observability/MonitoringController.java, observability/src/main/java/io/artemis/observability/MonitoringServer.java, observability/src/main/java/io/artemis/observability/PortLimits.java, observability/src/main/java/io/artemis/observability/Readiness.java, node/src/main/java/io/artemis/node/Application.java, node/src/main/java/io/artemis/node/NodeReadiness.java, storage/src/main/java/io/artemis/storage/LogTail.java, storage/src/main/java/io/artemis/storage/BlockCache.java, storage/src/main/java/io/artemis/storage/BlockReader.java, storage/src/main/java/io/artemis/storage/Overloaded.java, storage/src/main/java/io/artemis/storage/StorageMetrics.java, storage/src/main/java/io/artemis/storage/BackgroundCheck.java]
  tests: [observability/src/test/java/io/artemis/observability/MetersTest.java, observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/LogQueueTest.java, observability/src/test/java/io/artemis/observability/RequestContextTest.java, observability/src/test/java/io/artemis/observability/SpansTest.java, observability/src/test/java/io/artemis/observability/SpanQueueTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java, node/src/test/java/io/artemis/node/ApplicationTest.java, node/src/test/java/io/artemis/node/NodeReadinessTest.java, storage/src/test/java/io/artemis/storage/ShardLogTest.java, storage/src/test/java/io/artemis/storage/BlockCacheTest.java, storage/src/test/java/io/artemis/storage/SplitTest.java, storage/src/test/java/io/artemis/storage/StorageMetricsTest.java, storage/src/test/java/io/artemis/storage/BackgroundCheckTest.java]
acceptance:
  - AC1: Each node exposes metrics in Prometheus text format (proposed) covering request count and latency by operation, errors by code, shard count and size, Raft leaders and replication lag, rebalancing moves in progress, index build queue depth and cache hit rates
  - AC2: Logs are structured, one JSON event per line (proposed), with time, level, node, module and the request id when there is one
  - AC3: A sampled request's trace covers the receiving node, query planning and each shard contacted, across nodes; the sampling rate is configurable
  - AC4: A liveness endpoint reports whether the process runs; a readiness endpoint reports ready once the node has joined and each of its shards is either recovered or reported offline (REQ-009 AC4), and not ready before that
  - AC5: The health and metrics endpoints listen on their own port, need no credential, and expose no collection names, keys, vectors, metadata or payloads
  - AC6: The readiness endpoint reports not ready while the node refuses client requests because it cannot confirm the cluster's records (REQ-016 AC8)
---

## Why

Operators diagnose latency and failures from metrics, logs and traces, and orchestrators such as Kubernetes need health signals (spec.md section 6.11).

## What

Every node emits metrics, structured logs and traces, and exposes liveness and readiness.

## Out of scope

- Dashboards and alerting rules (external tooling consumes what Artemis exposes).

## Open questions

- (smari) Confirm Prometheus text format for metrics (AC1, proposed) and one JSON event per line for logs (AC2, proposed).
