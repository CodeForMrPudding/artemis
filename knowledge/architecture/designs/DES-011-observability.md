---
id: DES-011
type: design
title: Metrics, logs, traces and health endpoints
status: approved
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-008, REQ-009, REQ-013, REQ-014, REQ-015, REQ-016, REQ-020, REQ-021]
  decisions: [ADR-001, ADR-010, ADR-015, ADR-017, ADR-022]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-012]
  ux: [UX-001, UX-002]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-011]
  changes: [CR-002, CR-004, CR-006, CR-008, CR-010, CR-012]
  code: [node/src/main/resources/logback.xml, observability/src/main/java/io/artemis/observability/Counter.java, observability/src/main/java/io/artemis/observability/EmptyErrorBody.java, observability/src/main/java/io/artemis/observability/Histogram.java, observability/src/main/java/io/artemis/observability/InvalidSettingException.java, observability/src/main/java/io/artemis/observability/LogAppender.java, observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/LogQueue.java, observability/src/main/java/io/artemis/observability/Logs.java, observability/src/main/java/io/artemis/observability/Meters.java, observability/src/main/java/io/artemis/observability/MetricCatalogue.java, observability/src/main/java/io/artemis/observability/MetricsPage.java, observability/src/main/java/io/artemis/observability/MetricsText.java, observability/src/main/java/io/artemis/observability/MonitoringConfiguration.java, observability/src/main/java/io/artemis/observability/MonitoringController.java, observability/src/main/java/io/artemis/observability/MonitoringServer.java, observability/src/main/java/io/artemis/observability/NodeIdentity.java, observability/src/main/java/io/artemis/observability/ObservabilityConfiguration.java, observability/src/main/java/io/artemis/observability/ObservabilityFactory.java, observability/src/main/java/io/artemis/observability/PortLimits.java, observability/src/main/java/io/artemis/observability/RareLog.java, observability/src/main/java/io/artemis/observability/Readiness.java, observability/src/main/java/io/artemis/observability/Registration.java, observability/src/main/java/io/artemis/observability/RequestContext.java, observability/src/main/java/io/artemis/observability/Span.java, observability/src/main/java/io/artemis/observability/SpanAttribute.java, observability/src/main/java/io/artemis/observability/SpanKind.java, observability/src/main/java/io/artemis/observability/SpanQueue.java, observability/src/main/java/io/artemis/observability/Spans.java, observability/src/main/java/io/artemis/observability/TraceEndpoint.java, observability/src/main/java/io/artemis/observability/Utf8Cut.java, node/src/main/java/io/artemis/node/Application.java, node/src/main/java/io/artemis/node/NodeFactory.java, node/src/main/java/io/artemis/node/NodeReadiness.java, node/src/main/java/io/artemis/node/ClusterConfiguration.java]
  tests: [observability/src/test/java/io/artemis/observability/Bench.java, observability/src/test/java/io/artemis/observability/CapturedLogs.java, observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/LogQueueTest.java, observability/src/test/java/io/artemis/observability/MetersTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java, observability/src/test/java/io/artemis/observability/PortBenchmark.java, observability/src/test/java/io/artemis/observability/PortClient.java, observability/src/test/java/io/artemis/observability/RareLogTest.java, observability/src/test/java/io/artemis/observability/RecordedSpans.java, observability/src/test/java/io/artemis/observability/RequestBenchmark.java, observability/src/test/java/io/artemis/observability/RequestContextTest.java, observability/src/test/java/io/artemis/observability/Scrape.java, observability/src/test/java/io/artemis/observability/SettingsTest.java, observability/src/test/java/io/artemis/observability/SpanQueueTest.java, observability/src/test/java/io/artemis/observability/SpansTest.java, observability/src/test/java/io/artemis/observability/TestLog.java, node/src/test/java/io/artemis/node/ApplicationTest.java, node/src/test/java/io/artemis/node/NodeForTest.java, node/src/test/java/io/artemis/node/NodeReadinessTest.java, node/src/test/java/io/artemis/node/NodeTest.java]
---

## Purpose

The `observability` module gives every other module one way to count, time, log and trace. It serves the monitoring port with liveness, readiness and metrics. It is the only module that uses Micrometer, OpenTelemetry and Logback directly (ADR-015).

| Criteria | Part of this design |
|---|---|
| REQ-015 AC1 | Metrics |
| REQ-015 AC2; REQ-008 AC2 | Logs |
| REQ-015 AC3 | Traces |
| REQ-015 AC4, AC6 | The monitoring port: liveness and readiness |
| REQ-015 AC5 | The monitoring port; Security |
| REQ-016 AC3; REQ-020 AC2 | Security: what never appears |
| REQ-014 AC7 | Settings |
| REQ-009, REQ-013 AC3, REQ-021 AC2 | Metrics: sync times, apply lag, search times |

DES-001 decides the states of readiness and when the node is ready. This design serves them.

## Design

### Parts

```mermaid
flowchart LR
    M[Every module] -- "Meters, Spans, SLF4J" --> O[observability]
    N[node] -- "implements Readiness" --> O
    O --> P["/metrics: Micrometer, Prometheus registry"]
    O --> L["stdout: one JSON line per event"]
    O --> T["OTLP: OpenTelemetry"]
    O --> H["/health/live, /health/ready"]
```

| Interface | Job |
|---|---|
| `Meters` | Gives a counter, a gauge or a histogram for a name of the catalogue below, with its labels. Modules never name a metric that the catalogue lacks; a name or label value outside it throws `IllegalArgumentException` (STD-003 rule 3) |
| `Spans` | Starts and ends spans, and writes or reads the trace context in gRPC metadata |
| `RequestContext` | Holds request id and trace context, and carries them when work moves to another thread |
| `RareLog` | Logs one kind of event at most once in a period, with the number of events it held back |
| `Readiness` | Declared here, implemented by `node` (ARCH-001): ready, or the reason it is not, and the offline shards |

Modules log through SLF4J, a facade, so Logback stays inside `observability`. `node` binds the interfaces at start-up.

### Settings

| Setting (UX-002) | Rule |
|---|---|
| `artemis.monitoring.port` | 1 to 65,535. A port that cannot be bound stops start-up with "Invalid setting value" (DES-001) |
| `artemis.observability.trace-sample-rate` | 0 to 1 |
| `artemis.observability.trace-endpoint` | Empty, or an `http` or `https` URL |

Log levels use Micronaut's `logger.levels`, which `node` does not check (UX-002). The default level is `INFO`.

### The monitoring port

Micronaut's HTTP server listens on `artemis.monitoring.port` and serves three paths. Every other path gets 404, and every method but `GET` gets 405. The client port is gRPC and does not use this server (ADR-010).

| Path | Answer (UX-002) |
|---|---|
| `/health/live` | 200 with `{"status":"live"}` while the process runs |
| `/health/ready` | 200 with `{"status":"ready","offline_shards":[…]}`, or 503 with `{"status":"not ready","reason":"…"}`. The reasons are those of DES-001 and UX-002 |
| `/metrics` | Prometheus text format 0.0.4 |

- **Readiness** reads one immutable answer, which `node` replaces when its state changes. The request therefore never waits for a lock or a remote call. `offline_shards` lists shard ids only (REQ-015 AC5).
- **Health first:** `/health/live` and `/health/ready` answer on the server's own threads from that answer. `/metrics` renders on one thread of its own, one render at a time, so a slow render never delays a probe.
- **Liveness** answers 200 whenever the server can answer. A node that is stuck in some other way stays live; readiness and the metrics show it.
- **Limits** (proposed): 64 connections at a time and 8 from one address, 8 KiB of headers and no body. A request must arrive within 2 s, and a connection idle for 2 s closes. Micronaut and Netty do not count connections by address, so `observability` adds a connection handler for these limits. One host therefore cannot hold every connection, but eight can; GUIDE-002 tells operators to let only their monitoring reach the port.
- **Scrapes:** `/metrics` is rendered at most once per second. A scrape gets the last text at once, and starts a new render when that text is older than 1 s.
- **Address:** the server listens on every interface at the port. UX-002 has no setting for the address (see Open questions).
- The port opens before the node joins, as DES-001 says, and closes last at shutdown.

### Metrics

Names follow Prometheus: the prefix `artemis_`, units in the name, `_total` for counters. A gauge reads a value that its owner publishes in a volatile field or an atomic; it never reads a file or takes a lock. Free disk space, for example, is the value that `storage` measures for DES-005. Label values come only from fixed lists in the code, or are node ids or shard ids. A label never holds a collection name, a key, a credential id, an address or any text from a client.

**The catalogue.** REQ-015 AC1 lists the first seven families; the others serve the designs named.

| Metric | Type | Labels | Meaning | For |
|---|---|---|---|---|
| `artemis_requests_total` | counter | `operation`, `code` | Requests ended, by operation of UX-001 and UX-002 and by their code; `OK` on success | REQ-015 AC1: count, errors by code |
| `artemis_request_duration_seconds` | histogram | `operation` | Time from arrival to answer | REQ-015 AC1: latency |
| `artemis_requests_in_flight` | gauge | — | Requests under way (DES-001 limit) | REQ-008 AC8 |
| `artemis_replicas` | gauge | `role`, `state` | Replicas on this node; role `leader`, `follower` or `learner`. State: `opening` until the replica is open, then its mark of DES-007, `whole`, `unproven`, `new` or `damaged`; `offline` once it is reported offline (REQ-009 AC4) | REQ-015 AC1: shard count, Raft leaders |
| `artemis_replica_bytes` | gauge | `shard` | Bytes on disk of the replica | REQ-015 AC1: shard size |
| `artemis_replica_rows` | gauge | `shard` | Visible records of the replica | REQ-015 AC1: shard size |
| `artemis_replication_lag_entries` | gauge | `shard` | On a leader: entries between its last one and its slowest follower | REQ-015 AC1: lag |
| `artemis_replication_apply_lag_seconds` | gauge | `shard` | On any replica: age of the oldest committed entry not yet applied | REQ-015 AC1: lag; REQ-013 AC3 |
| `artemis_rebalance_moves` | gauge | `kind` | On the node that leads the cluster records: plans under way, by their kind of DES-008: `replace`, `move`, `add`, `remove`, `continue`, `split`. Handovers of leaders are not plans and are not counted | REQ-015 AC1: rebalancing |
| `artemis_index_jobs_waiting` | gauge | — | Rebuilds that wait for memory or threads (DES-004) | REQ-015 AC1: build queue |
| `artemis_index_tail_rows` | gauge | `shard` | Rows that count but are not yet in the graph (ADR-022) | REQ-015 AC1: build queue |
| `artemis_index_memory_bytes` | gauge | `shard` | Memory of the shard's live graph (ADR-021) | ARCH-001 Failure handling |
| `artemis_index_vectors_on_disk` | gauge | `shard` | 1 when the shard's full vectors are not in memory, else 0 (ADR-021) | ARCH-001 Failure handling |
| `artemis_writes_held_seconds` | histogram | — | Time a write waited at the tail limit (ADR-022) | REQ-021 AC6, AC7 |
| `artemis_reads_without_lease_total` | counter | — | Reads and searches on a leader that used a read index because no lease held (ADR-023) | ARCH-001 Failure handling |
| `artemis_search_hedges_total` | counter | — | Parts of strong searches sent to a follower after the hedge delay (DES-002) | REQ-021 AC2 |
| `artemis_cache_requests_total` | counter | `cache`, `file`, `result` | Lookups in the block cache by type of file, and in the last log entries (`cache="log"`, `file="log"`); result `hit` or `miss` (DES-005) | REQ-015 AC1: hit rates |
| `artemis_cache_bytes` | gauge | `cache` | Bytes held by each cache | DES-005 |
| `artemis_memory_bytes` | gauge | `pool` | Storage memory by its parts of DES-005: `memtables`, `log`, `index`, `block_cache`; and `heap` and `log_queue` | DES-005 |
| `artemis_disk_free_bytes` | gauge | — | Free space on the data directory's disk | DES-005 |
| `artemis_disk_state` | gauge | `state` | 1 for the current state: `ok`, `low` or `full` (DES-005) | DES-005 |
| `artemis_log_sync_duration_seconds` | histogram | — | Time of one sync of a shard's log | REQ-009 |
| `artemis_shard_search_duration_seconds` | histogram | — | Time of one search on one replica (DES-004) | ARCH-001 budget |
| `artemis_lease_valid` | gauge | — | 1 while the node holds its serving lease (DES-009) | REQ-015 AC6 |
| `artemis_node_ready` | gauge | — | 1 while readiness answers 200 | REQ-015 AC4 |
| `artemis_cluster_shards` | gauge | `state` | On the node that leads the cluster records: shards `healthy`, `under_replicated`, `unavailable`, `damaged` | UX-002 O4 |
| `artemis_cluster_members` | gauge | `state` | On the same node: members by their state of DES-008 and UX-002, `joining`, `up`, `down`, `leaving` | UX-002 O4 |
| `artemis_peer_messages_refused_total` | counter | `kind`, `reason` | Messages between nodes refused or dropped by a check (DES-007, DES-010) | DES-007, DES-010 |
| `artemis_peer_connections` | gauge | `kind` | Connections to other nodes by kind: `control`, `entries`, `requests`, `bulk` (DES-010) | DES-010 |
| `artemis_client_connections` | gauge | — | Open client connections (DES-001) | DES-001 |
| `artemis_audit_events_waiting` | gauge | — | Events in the local file that the audit shard does not hold yet (REQ-020 AC9) | REQ-020 |
| `artemis_audit_events_counted_total` | counter | `reason` | Failures counted instead of written: `combined` (REQ-020 AC4), `storage_unavailable` (AC6), `file_unwritable` (AC10) | REQ-020 |
| `artemis_certificate_expiry_timestamp_seconds` | gauge | — | When the node's certificate ends, in Unix seconds (DES-012) | DES-012 |
| `artemis_math_kernel` | gauge | `width` | 1 for the implementation in use: `512`, `256`, `128` or `plain` (DES-003) | DES-003 |
| `artemis_math_fallbacks_total` | counter | — | Scores computed in float64 instead of float32 (DES-003) | DES-003 |
| `artemis_log_lines_dropped_total` | counter | `level`, `reason` | Log lines dropped; reason `pressure`, `lines` or `bytes` (Logs) | This design |
| `artemis_trace_spans_dropped_total` | counter | — | Spans dropped because the queue was full or the endpoint failed | This design |

Micrometer's own meters for the process add CPU, threads, memory and garbage collection, with the pauses of the Z collector.

**Histograms** have fixed buckets in seconds: 0.000025, 0.00005, 0.0001, 0.00025, 0.0005, 0.001, 0.0015, 0.002, 0.003, 0.004, 0.006, 0.01, 0.02, 0.05, 0.1, 0.5, 1, 5, 30, 60 and 600 (proposed). They fit the 2 ms and 4 ms of REQ-021 AC2 and AC7, and the longest deadline of DES-001.

**How many series.** UX-001 and UX-002 have about 30 operations and 35 error codes. Each operation ends with only some codes, so `artemis_requests_total` stays well below 30 × 36. With 30 histograms of 24 series and the other families, a node has about 2,100 series without `shard`. The families with `shard` add seven series for each replica, and no design limits replicas per node. Above 5,000 replicas on a node (proposed), they are left out, and the node logs that once a day (proposed). The totals without `shard` remain, so a node has at most about 37,000 series.

**Cluster families** appear only on the node that leads the cluster records, so a sum over the nodes counts each shard once. Monitoring should take the maximum over all nodes, which GUIDE-002 says.

### Logs

Every event is one line of JSON on standard output. The service manager or container runtime collects it; Artemis writes no log files and rotates nothing.

| Field | Content | Always |
|---|---|---|
| `time` | UTC, RFC 3339 with milliseconds | Yes |
| `level` | `ERROR`, `WARN`, `INFO`, `DEBUG` or `TRACE` | Yes |
| `node` | Node id | Yes. Only a start-up failure before the settings are read lacks it |
| `module` | `storage`, `math`, …, or `library` for code outside `io.artemis` | Yes |
| `logger` | Name of the logger | Yes |
| `event` | The event of UX-002 "Log messages", such as `Node ready` | When the line is one of them |
| `message` | The text | Yes |
| `request_id` | Request id of DES-001 | Within a request |
| `trace_id`, `span_id` | Of a sampled request | When sampled |
| `fields` | An object of named values, such as `shard`, `file`, `offset`, `count` | When there are any |
| `error` | Class and stack of the exception, and of each cause and suppressed exception; never their messages | When there is one |
| `thread` | Thread name | Yes |

- **Encoding:** the encoder of `observability` writes the fields in this order. It escapes text by RFC 8259, so a line never breaks. A message is cut at 8 KiB, a stack at 64 KiB and `fields` at 4 KiB (proposed), with `…` and the number of bytes left out. A line is therefore at most about 80 KiB.
- **Never blocked:** lines go through a queue to a writer thread. The queue holds at most 8,192 lines and 16 MiB (proposed), counted in the Java heap as the pool `log_queue`. When it is 80% full (proposed), `DEBUG` and `TRACE` lines are dropped, with the reason `pressure`; when either limit is reached, every line is dropped, with the reason `lines` or `bytes`.
- **Work on the caller:** the calling thread formats the message and fields, cut to their limits, and keeps the frames of a stack. The writer thread turns everything into JSON. For the limit of 16 MiB, a frame counts as 100 bytes (proposed). A slow disk or pipe never stops a request or a replica.
- **Before the end:** on a start-up failure and at shutdown, the queue is written out, waiting at most 2 s (proposed). Until `observability` is bound, `node` passes start-up failures to its encoder, which writes them at once to standard error. The message the operator needs is therefore never lost.
- **Floods:** messages that can repeat use `RareLog`, with the periods each design gives, such as once a minute in DES-010. Failed logins and denials go to the audit log, not to this log (REQ-020).
- **`logback.xml`** of `node` changes to this encoder and queue. Its pattern for the console stays only for tests.

### Request id and context

`api` makes the request id (DES-001) and starts a `RequestContext`. It is bound to the thread with a `ScopedValue` and copied into the logging context, so every line of the request carries it.

- When work moves to another thread, such as a search on each shard (DES-002), `RequestContext.run` takes the context along.
- Between nodes, the request id travels in the gRPC metadata key `artemis-request-id`, and the trace context in `traceparent` (W3C Trace Context). Both travel for every request, sampled or not, so logs on other nodes carry the request id.
- A receiving node accepts these keys only on the node port, from members (DES-010). A value of the wrong form or length is dropped, and the call goes on without it. On the client port, a client's `traceparent` is ignored (proposed). A client therefore cannot force every request to be traced.

### Traces

OpenTelemetry records spans and sends them by OTLP over HTTP to `artemis.observability.trace-endpoint` (ADR-015). With the endpoint empty, no span is recorded.

**Sampling:** the receiving node decides once per request, at the rate `artemis.observability.trace-sample-rate`. The decision travels in `traceparent`, and other nodes follow it. A request that is not sampled creates no span objects.

| Span | Node | Attributes |
|---|---|---|
| `api.<operation>` | Receiving | Request id, collection id, result code |
| `query.plan` | Receiving | Statement kind, number of shards |
| `query.shard` | Receiving, one for each attempt on a shard | Shard id, epoch, node asked, attempt, outcome |
| `replication.search`, `replication.read`, `replication.write` | Replica | Shard id, epoch, read index or log position |
| `replication.commit` | Leader | Shard id, entries, time to a majority |
| `index.search` | Replica | Segments, comparisons, mode |

Together they cover the receiving node, planning and each shard contacted, across nodes (REQ-015 AC3).

**Export:** spans wait in a queue of 2,048 and go out in batches every 5 s, each with a timeout of 10 s (all proposed). A full queue or a failed export drops spans, counts them, and logs it at most once a minute (proposed). An `https` endpoint is checked against the runtime's default trust store. An `http` endpoint sends ids without encryption, so start-up logs a warning for it. The endpoint is logged without any user name, password or query.

### Readiness

`node` implements `Readiness` from the states of DES-001. It replaces the answer when the state changes, and `artemis_node_ready` follows it. A change between ready and not ready is logged once, with the reason.

One state depends only on the clock: `certificate expired`. Each time `security` loads a certificate, `node` sets a timer for its end, which replaces the answer then (DES-012).

## Constraints

- ADR-015: Micrometer with the Prometheus registry, OpenTelemetry, Logback with JSON; only this module uses them.
- ADR-001: the virtual machine.
- ARCH-001: every module may use `observability`, which uses no other module.
- UX-002: settings, endpoints, states and log messages.
- STD-003 for code.

## Security

- **The monitoring port** has no credential and no TLS (REQ-015 AC5; UX-002). It shows node ids, shard ids, counts and times. ARCH-001 and GUIDE-002 tell operators to keep it off public networks.
- **What never appears:** collection names in metrics. Nor, anywhere, keys, vectors, metadata values, payloads, filter values or statement text (REQ-015 AC5). Nor secrets, hashes, salts or private keys (REQ-016 AC3; REQ-020 AC2). Logs and traces name a collection by its id (ADR-015).
- **Messages of exceptions** may quote what was read: a library such as a parser may, and STD-003 rule 3 asks for the value in a message. The `error` field therefore keeps only classes and stacks. A log call names what matters in its own text and `fields`, which follow the rule above.
- **Request text:** no handler logs headers or bodies (DES-001, DES-012). An error from parsing names the position, not the text around it.
- **Cost of the port:** its limits and the cached `/metrics` keep a flood of scrapes from costing more than one render each second.
- **Traces** leave the node only to the endpoint the operator sets.
- Access checks and audit happen in `api` and `metadata`; this module records no audit event.

## Failure handling

| Failure | What the module does | What the operator sees |
|---|---|---|
| The monitoring port cannot be bound | Start-up stops | "Invalid setting value" naming the port (DES-001) |
| Standard output is slow or blocked | Lines wait in the queue, then are dropped | `artemis_log_lines_dropped_total` rises |
| The trace endpoint fails or is slow | Spans are dropped after the queue fills | `artemis_trace_spans_dropped_total`; a log line once a minute |
| A gauge's source throws | That series is left out of this render | Logged with `RareLog`, once an hour (proposed) |
| More replicas than the limit of series | Per-shard series left out | Logged once a day; totals remain |
| The process ends | The log queue is written out for at most 2 s | The last lines, also of a failed start |

Nothing in this module retries a request or holds a lock across I/O. Metrics and logs are lost when the process dies; the audit log, not this module, keeps what must not be lost (REQ-020).

## Performance

Budgets on the reference machine (proposed):

| What | Budget |
|---|---|
| A counter or gauge update | 50 ns |
| A histogram update | 200 ns |
| All observability work of a request that is not sampled | 5 µs |
| The same, sampled | 100 µs, not counting the export |
| A log line on the calling thread, without a stack | 2 µs |
| Rendering `/metrics` with 37,000 series, the most there can be | 110 ms, at most once per second |
| `/health/ready` | 1 ms |

5 µs is 0.25% of the 2 ms that REQ-021 AC2 allows a search.

## Testing

| What | Criteria | How |
|---|---|---|
| Families | REQ-015 AC1 | Scrape after puts, searches, a split, a move, a build and cache use. Each family of the catalogue appears with values that the test caused |
| Log lines | REQ-015 AC2; REQ-008 AC2 | Every line parses as JSON with the fields of the table; the lines of one request carry its id on every node it touched; long messages, stacks and fields are cut. A failed start prints its message, also before `observability` is bound |
| Traces | REQ-015 AC3 | A sampled search over three nodes gives the spans of the table under one trace; at rate 0 none, at 1 all; a client's `traceparent` changes nothing |
| Liveness and readiness | REQ-015 AC4, AC6 | Each state of DES-001 gives its status and reason, also while the cluster records have no majority. A certificate that ends while the node runs turns readiness to 503 at that moment |
| Context from peers | ADR-015 | A request id or `traceparent` of the wrong form or length is dropped |
| Nothing secret or private | REQ-015 AC5; REQ-016 AC3; REQ-020 AC2 | Search the scrapes, logs and spans of a full test run for every collection name, key, vector value, metadata value, payload and secret used. A library exception whose message holds a key: the key is not logged |
| Never blocked | Reliability lens | Block standard output: requests and replicas go on, the queue stays within 16 MiB, and the dropped lines are counted by reason. Stop the trace endpoint: the same for spans. A slow gauge does not delay `/health/live` |
| Limits of the port | Security lens | 1,000 scrapes in one second cost one render; the 65th connection, and the 9th from one address, are refused; a body is refused; an idle connection closes |
| Series | REQ-015 AC1 | 5,000 replicas on one node: the render stays within its budget. 5,001: per-shard series left out and logged once |
| Settings | REQ-014 AC7 | Each rule of Settings, on both sides; an `http` endpoint logs "Trace endpoint not encrypted"; a port in use stops start-up with "Invalid setting value" |
| A gauge that throws | Reliability lens | Its series is left out, the others render, and the log line appears once an hour |
| Exception messages | REQ-015 AC5; REQ-016 AC3 | An exception of `io.artemis` with a value in its message, wrapping a library exception with a key in its message: neither message is logged |
| Budgets | REQ-021 AC2 | The table above on the reference machine |

## Open questions

- (smari) Confirm that a client's `traceparent` is ignored on the client port (proposed). Using it would let a client link its own traces with ours, and force sampling.
- (smari) Confirm the numbers (proposed): the limits of the monitoring port and the histogram buckets. Also 5,000 replicas before per-shard series stop, and the log queue of 8,192 lines, 16 MiB and 80%. Also the cuts at 8, 64 and 4 KiB, and the 2 s to write the queue out.
- (smari) Confirm the numbers of traces and rare logs (proposed): 2,048 spans, batches every 5 s with a timeout of 10 s, and logs once a minute, once an hour and once a day.
- (smari) The monitoring port listens on every interface. Should UX-002 get a setting for its address, such as `artemis.monitoring.address`? It is not proposed here.
- (smari) Confirm the performance budgets (proposed).
