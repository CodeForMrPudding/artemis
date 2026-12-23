---
id: TST-011
type: test-spec
title: Metrics, logs, traces and health endpoints — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-008, REQ-009, REQ-013, REQ-014, REQ-015, REQ-016, REQ-020, REQ-021]
  designs: [DES-011]
  ux: [UX-002]
  changes: [CR-002, CR-004, CR-010]
  tests: [observability/src/test/java/io/artemis/observability/Bench.java, observability/src/test/java/io/artemis/observability/CapturedLogs.java, observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/LogQueueTest.java, observability/src/test/java/io/artemis/observability/MetersTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java, observability/src/test/java/io/artemis/observability/PortBenchmark.java, observability/src/test/java/io/artemis/observability/PortClient.java, observability/src/test/java/io/artemis/observability/RareLogTest.java, observability/src/test/java/io/artemis/observability/RecordedSpans.java, observability/src/test/java/io/artemis/observability/RequestBenchmark.java, observability/src/test/java/io/artemis/observability/RequestContextTest.java, observability/src/test/java/io/artemis/observability/Scrape.java, observability/src/test/java/io/artemis/observability/SettingsTest.java, observability/src/test/java/io/artemis/observability/SpanQueueTest.java, observability/src/test/java/io/artemis/observability/SpansTest.java, observability/src/test/java/io/artemis/observability/TestLog.java, node/src/test/java/io/artemis/node/ApplicationTest.java, node/src/test/java/io/artemis/node/NodeForTest.java, node/src/test/java/io/artemis/node/NodeReadinessTest.java, node/src/test/java/io/artemis/node/NodeTest.java]
---

## Scope

The `observability` module of DES-011: the metric catalogue and `Meters`, the JSON log line, its queue and writer, request id and trace context, traces and their export, the monitoring port with liveness, readiness and metrics, and its settings. The states of readiness are decided in DES-001 and tested in TST-001 U-15; here they are served.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-008 AC2 | U-6, F-2 |
| REQ-009 AC9 | F-1, for `artemis_log_sync_duration_seconds` |
| REQ-013 AC3 | F-1, for `artemis_replication_apply_lag_seconds` |
| REQ-014 AC7 | U-17 |
| REQ-015 AC1 | U-1, U-2, U-3, F-1, U-18, U-19 |
| REQ-015 AC2 | U-5, U-6, U-19, F-2 |
| REQ-015 AC3 | U-10, U-11, F-3 |
| REQ-015 AC4 | U-13, U-14 |
| REQ-015 AC5 | U-15, S-1 |
| REQ-015 AC6 | U-14 |
| REQ-016 AC3 | S-1, S-2 |
| REQ-020 AC2 | S-1 |
| REQ-021 AC2 | P-1 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `Meters` | Every metric of the catalogue of DES-011 created with its labels; a name the catalogue lacks; a label value outside its fixed list | Each appears with its type and labels; the unknown name and the bad label throw `IllegalArgumentException` (STD-003 rule 3) |
| U-2 | Gauges | Gauges whose owner publishes a value; a gauge whose source throws | The render reads the published value and never blocks; the failing series is left out, the others render, and `RareLog` logs once an hour |
| U-3 | Series | 5,000 replicas on a node, then 5,001 | Per-shard series for 5,000; then left out, the totals kept, and "Shard metrics left out" logged once a day |
| U-4 | Histograms | Values at and between each bucket edge of DES-011 | Counted in the right buckets |
| U-5 | The log line | Lines of each level, with and without request, trace, fields and exception; messages, stacks and fields one byte under, at and one byte over 8 KiB, 64 KiB and 4 KiB; text with newlines, quotes, control characters and an unpaired surrogate; code outside `io.artemis`; a line before the settings are read | One line of valid JSON each, with the fields in the order of DES-011; cut only past the limit, with `…` and the number of bytes left out; bad text escaped, and the writer thread goes on; `module` is `library`; `node` missing only on that first line. The default level is `INFO` |
| U-6 | Request context | A request whose work moves to other threads and other nodes; 100 requests at once on shared pools | Every line carries its own request id, on every node it touched; no id appears on another request's lines |
| U-7 | The `error` field | An exception of `io.artemis` with a value in its message, wrapping a library exception with a key in its message, with a suppressed exception | Classes and stacks of all three; no message |
| U-7a | Concurrency of metrics | 16 threads update counters and histograms 10 million times while renders run | Totals exact after the threads end; no render blocks or shows a torn value |
| U-7b | Concurrency of readiness and logs | `node` replaces the readiness answer while probes run; 16 threads log at once into the queue | Each probe gets the old or the new answer, never a mix, never waits; line counts and drop counts exact |
| U-8 | The log queue | 8,192 and 8,193 lines waiting; bytes one under and one over 16 MiB, with frames counted as 100 bytes; reach 80% | At 80%, `DEBUG` and `TRACE` dropped with reason `pressure`; at a limit, every line dropped with reason `lines` or `bytes`; counted in `artemis_log_lines_dropped_total`; "Log lines dropped" at most once a minute |
| U-9 | Before the end | A start-up failure before `observability` is bound; a start-up failure after; a shutdown with lines waiting; a shutdown with standard output blocked | The first written at once to standard error; the queue written out within 2 s; with output blocked the process still ends after about 2 s, and the lines not written are counted |
| U-10 | Sampling | Rates 0, 0.01 and 1; an empty endpoint; a client `traceparent` with the sampled flag; requests that are not sampled | None, about 1%, and all requests traced; no span recorded with an empty endpoint; the client's flag changes nothing; no span objects for requests not sampled |
| U-11 | Context between nodes | `artemis-request-id` and `traceparent` sent on every call; values of a wrong form or length from a peer; both keys sent by a client on the client port, and by a node that is not a member | Both travel for sampled and unsampled requests; wrong values dropped while the call goes on; the client's and the stranger's values ignored |
| U-12 | Export | The endpoint down, slow, never answering, and back; 2,048 and 2,049 spans waiting; an `http` endpoint; an `https` endpoint with a certificate the default trust store does not accept; an endpoint with a user name, password and query | Batches every 5 s, each given up after 10 s; the 2,049th span dropped and counted; "Traces dropped" at most once a minute; "Trace endpoint not encrypted" at start; the untrusted endpoint refused, spans dropped and counted; the endpoint logged without user name, password or query |
| U-13 | Liveness | The server answering; a stuck replica | 200 with `{"status":"live"}` in both cases |
| U-14 | Readiness | Each answer `node` publishes; a certificate whose end passes while running, by the timer and after the day clock is stepped past it | The status and body of UX-002; `artemis_node_ready` follows; the change logged once; 503 `certificate expired` at the moment the certificate ends, also after the step |
| U-15 | The monitoring port | `/health/live`, `/health/ready` and `/metrics`; another path; a `POST`; a body; start-up and shutdown | The answers of UX-002; 404; 405; the body refused; the port open before the node joins and closed last |
| U-16 | Limits of the port | 64 connections and a 65th; 8 from one address and a 9th; headers of 8 KiB and 8 KiB + 1; a request complete at 1.9 s and at 2.1 s; a connection idle for 1.9 s and 2.1 s; 1,000 scrapes in one second; a slow render | The 65th and 9th connections closed at once; the large headers refused; the late request and the idle connection closed; a render counter rises once each second; probes answered during a slow render |
| U-17 | Settings | Each rule of DES-011 on both sides: ports 0, 1, 65,535, 65,536 and `abc`; rates −0.1, 0, 1, 1.1 and `abc`; endpoints empty, `http`, `https` and another scheme; a port in use | Valid values accepted; others stop start-up with "Invalid setting value" |
| U-18 | Metrics of CR-004 | Inserts, a full tail, held writes, index memory and vectors on disk, reads without a lease, hedged searches | `artemis_index_tail_rows`, `artemis_index_memory_bytes`, `artemis_index_vectors_on_disk`, `artemis_writes_held_seconds`, `artemis_reads_without_lease_total` and `artemis_search_hedges_total` equal the true values; histograms use the buckets of DES-011, from 25 µs |
| U-19 | Failures inside `observability` | A garbage collection between registering a source and reading it; a counter whose source throws; an output that fails after half a write; an error, such as no memory, in the log writer and in the trace sender; an error at start; a thread that ends with an exception; a client that breaks its connection; `Accept` headers of every kind | Each source is still read; the counter keeps its last value; the next line is whole; both threads go on, and what they lost is counted; the start ends with status 1 and its reason; the exception is a line of JSON without its message; nothing is logged; the format of UX-002 |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-015 AC1 | On three nodes: a known number of puts, reads and searches; a split; a move; a build; cache use; a refused peer message; a damaged replica; a down node; a low disk; a combined audit event; an expiring certificate; a fallback of `math`; then a scrape of each | `artemis_requests_total` equals the requests sent for each operation and code; every family of the catalogue has the values the test caused, with the labels of each state; sync times, apply lag and shard search times are recorded; cluster families only on the node that leads the cluster records |
| F-2 | REQ-015 AC2; REQ-008 AC2 | A request that fails on another node | Its lines on both nodes carry its request id, time, level, node and module |
| F-3 | REQ-015 AC3 | A sampled search, put and key read over three nodes, with an OTLP collector | The spans of the table of DES-011 under one trace for each, with their attributes: request id, collection id, result code, shard id, epoch, attempt; covering the receiving node, planning and each shard contacted |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Every module and `observability` | Block standard output during load | Requests and replicas go on; the queue stays within 16 MiB; dropped lines counted by reason |
| I-2 | ~~`observability` in a native image~~ | Retired by CR-004. ADR-001 dropped the native image | — |
| I-3 | Traces under load | Load at sample rate 1 against an endpoint that is down, and against one that never answers | Requests keep the budgets of P-1; at most 2,048 spans wait; memory stays flat; spans dropped and counted |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Nothing secret or private | Scrapes, logs and spans of a full test run, searched for every collection name, key, vector value, metadata value, payload, filter value, statement text and secret used | Collection names only as ids, in logs and spans; nothing else found |
| S-2 | Headers, bodies and parse errors | Requests with marker secrets in headers and bodies; failed logins; a statement with a syntax error | No log line holds them; failed logins go to the audit log, not this log; the error names the position, not the text |
| S-3 | A flood of scrapes | 1,000 scrapes in one second from many addresses | One render each second; probes still answered |
| S-4 | Series from client input | 10,000 requests with distinct unknown operations, collection names, error texts and monitoring paths | The number of series and the size of `/metrics` do not change; none of the names appears |

## Performance

Budgets of DES-011 (proposed).

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Counter or gauge update 50 ns; histogram update 200 ns; a request not sampled 5 µs; sampled 100 µs; a log line without a stack 2 µs on the caller | 100 searches per second (REQ-021 AC2) | Within the budgets |
| P-2 | Rendering `/metrics` with 37,000 series in 110 ms; `/health/ready` in 1 ms | 5,000 replicas on a node | Within the budgets |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O12 Monitor and trace | Scrape metrics; find a slow request by its request id in the logs and its trace | The metrics, the log lines and the trace of that request |

## Test data and environments

- An OTLP collector in the test, and a slow and a failing one.
- Three nodes in one test process.
- Marker strings for collection names, keys, values and secrets, made for the run; no real data.
