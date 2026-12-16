---
id: ADR-015
type: decision
title: Use Micrometer for metrics and OpenTelemetry for traces
status: draft
owner: smari
created: 2026-12-16
decided:
links:
  requirements: [REQ-008, REQ-015]
  decisions: [ADR-010]
  designs: [ARCH-001]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Each node exposes metrics in Prometheus format, structured logs and sampled traces that cross nodes (REQ-015 AC1 to AC3). spec/11 leaves the libraries open.

## Decision

Metrics use Micrometer with its Prometheus registry, traces use OpenTelemetry, and logs use Logback with JSON output.

- **Traces** are sent by OTLP, the OpenTelemetry protocol, to the address in a new setting, `artemis.observability.trace-endpoint` (proposed). When it is empty, no trace leaves the node.
- **Trace context** travels in the metadata of gRPC calls between nodes. The request id travels with it and is in every log line for the request.
- **Readiness:** a node that was ready and then cannot confirm the cluster records for 10 s reports not ready, because it refuses client requests (REQ-016 AC8). REQ-015 AC4 covers only start-up and needs this added.
- **Names in metrics:** shard ids only, never collection names (REQ-015 AC5). Traces and logs name the collection id, not its name.

## Options considered

- **Micrometer with OpenTelemetry traces** — chosen. Micronaut has modules for both.
- **OpenTelemetry for metrics too** — one library. Rejected because Micronaut's own metrics use Micrometer, so both would be present anyway.
- **The Prometheus client library alone** — smallest. Rejected because it has no traces.

## Consequences

- Only the observability module uses these libraries directly. Other modules use its interfaces.
- Load balancers stop sending requests to a node that would refuse them. In a full outage every node is not ready, so operators must reach a node directly to repair the cluster; GUIDE-002 says so.

## Open questions

- (smari) Confirm the setting name `artemis.observability.trace-endpoint` (proposed). UX-002 needs it added.
- (smari) Accept that a running node turns not ready when it cannot confirm the cluster records? REQ-015 AC4 and UX-002 would change. The alternative keeps it ready while it refuses every request.
