# Module: Observability

Status: **Not yet designed** (stub)

## Purpose
Cross-cutting metrics, structured logging, and distributed tracing across
all modules, plus health/readiness signals used by the Cluster Manager and
external orchestration (e.g. Kubernetes probes).

## Responsibilities
- Metrics: expose per-module counters/histograms (query latency by type,
  shard sizes, Raft leader/replication lag, rebalancer activity, index
  build queue depth, cache hit rates) in a standard format (e.g.
  Prometheus-compatible).
- Structured logging: consistent log schema across modules, correlation
  IDs that tie a client request through gateway → query processor →
  shard(s).
- Distributed tracing: span propagation across RPC boundaries for a single
  query's fan-out/fan-in path, to diagnose latency outliers.
- Health/readiness endpoints per node, consumed by the Cluster Manager for
  failure detection and by external orchestrators for lifecycle management.

## Out of Scope
- Alerting/dashboards themselves (external tooling consumes what this
  module exposes).

## Dependencies
- Every other module emits into this one; it has no outbound dependency on
  them beyond reading their instrumentation.

## Open Questions
- Metrics/tracing library and format standardization (OpenTelemetry?).
- Sampling strategy for tracing under high query volume.
- What counts as "ready" vs. "live" for a node (affects Cluster Manager
  failure detection sensitivity).

## TODO
- [ ] Define metrics taxonomy per module.
- [ ] Define logging schema and correlation ID propagation.
- [ ] Define tracing span boundaries for a query's lifecycle.
- [ ] Define health/readiness semantics.
