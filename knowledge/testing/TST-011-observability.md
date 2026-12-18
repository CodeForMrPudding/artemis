---
id: TST-011
type: test-spec
title: Metrics, logs, traces and health endpoints — test specification
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-008, REQ-014, REQ-015, REQ-016, REQ-020, REQ-021]
  designs: [DES-011]
  ux: [UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The `observability` module of DES-011: the metric catalogue and `Meters`, the JSON log line, its queue and writer, request id and trace context, traces and their export, the monitoring port with liveness, readiness and metrics, and its settings. The states of readiness are decided in DES-001 and tested in TST-001 U-15; here they are served.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-008 AC2 | U-6, F-2 |
| REQ-014 AC7 | U-17 |
| REQ-015 AC1 | U-1, U-2, U-3, F-1 |
| REQ-015 AC2 | U-5, U-6, F-2 |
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
| U-1 | `Meters` | Every metric of the catalogue of DES-011 created with its labels; a name the catalogue lacks; a label value outside its fixed list | Each appears with its type and labels; the unknown name and the bad label are refused as programming errors |
| U-2 | Gauges | Gauges whose owner publishes a value; a gauge whose source throws | The render reads the published value and never blocks; the failing series is left out, the others render, and `RareLog` logs once an hour |
| U-3 | Series | 5,000 replicas on a node, then 5,001 | Per-shard series for 5,000; then left out, the totals kept, and "Shard metrics left out" logged once a day |
| U-4 | Histograms | Values at and between each bucket edge of DES-011 | Counted in the right buckets |
| U-5 | The log line | Lines of each level, with and without request, trace, fields and exception; a message of 8 KiB and more, a stack of 64 KiB and more, fields of 4 KiB and more; text with newlines, quotes and control characters | One line of valid JSON each, with the fields in the order of DES-011; cut with `…` and the number of bytes left out |
| U-6 | Request context | A request whose work moves to other threads and other nodes | Every line of the request carries its request id, on every node it touched |
| U-7 | The `error` field | An exception of `io.artemis` with a value in its message, wrapping a library exception with a key in its message, with a suppressed exception | Classes and stacks of all three; no message |
| U-8 | The log queue | Fill it by lines and by bytes, with frames counted as 100 bytes; reach 80% | At 80%, `DEBUG` and `TRACE` dropped with reason `pressure`; at a limit, every line dropped with reason `lines` or `bytes`; counted in `artemis_log_lines_dropped_total`; "Log lines dropped" at most once a minute |
| U-9 | Before the end | A start-up failure before `observability` is bound; a start-up failure after; a shutdown with lines waiting | The first written at once to standard error; the queue written out within 2 s in the others |
| U-10 | Sampling | Rates 0, 0.01 and 1; a client `traceparent` with the sampled flag | None, about 1%, and all requests traced; the client's flag changes nothing |
| U-11 | Context between nodes | `artemis-request-id` and `traceparent` sent on every call; values of a wrong form or length from a peer | Both travel for sampled and unsampled requests; wrong values dropped while the call goes on |
| U-12 | Export | The endpoint down, slow, and back; a full queue; an `http` endpoint; an endpoint with a user name, password and query | Spans dropped and counted; "Traces dropped" at most once a minute; "Trace endpoint not encrypted" at start; the endpoint logged without user name, password or query |
| U-13 | Liveness | The server answering; a stuck replica | 200 with `{"status":"live"}` in both cases |
| U-14 | Readiness | Each answer `node` publishes; a certificate whose end passes while running | The status and body of UX-002; `artemis_node_ready` follows; the change logged once; 503 `certificate expired` at the moment the certificate ends |
| U-15 | The monitoring port | `/health/live`, `/health/ready` and `/metrics`; another path; a `POST`; a body | The answers of UX-002; 404; 405; the body refused |
| U-16 | Limits of the port | 64 connections and one more; 8 from one address and one more; a request that takes over 2 s to arrive; a connection idle for 2 s; 1,000 scrapes in one second; a slow render | Refused or closed as DES-011 says; one render each second; probes answered during a slow render |
| U-17 | Settings | Each rule of DES-011 on both sides: ports 0, 1, 65,535 and 65,536; rates −0.1, 0, 1 and 1.1; endpoints empty, `http`, `https` and another scheme; a port in use | Valid values accepted; others stop start-up with "Invalid setting value" |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-015 AC1 | Puts, searches, a split, a move, a build and cache use on three nodes, then a scrape of each | Every family of the catalogue appears with values that the test caused; cluster families only on the node that leads the cluster records |
| F-2 | REQ-015 AC2; REQ-008 AC2 | A request that fails on another node | Its lines on both nodes carry its request id, time, level, node and module |
| F-3 | REQ-015 AC3 | A sampled search over three nodes, with an OTLP collector | The spans of the table of DES-011 under one trace, covering the receiving node, planning and each shard contacted |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Every module and `observability` | Block standard output during load | Requests and replicas go on; the queue stays within 16 MiB; dropped lines counted by reason |
| I-2 | `observability` in a native image | U-1 to U-17 and F-1 to F-3, including the connection handler of the port | The same results (ADR-015) |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Nothing secret or private | Scrapes, logs and spans of a full test run, searched for every collection name, key, vector value, metadata value, payload, filter value, statement text and secret used | Collection names only as ids, in logs and spans; nothing else found |
| S-2 | Headers and bodies | Requests with marker secrets in headers and bodies | No log line holds them |
| S-3 | A flood of scrapes | 1,000 scrapes in one second from many addresses | One render each second; probes still answered |

## Performance

Budgets of DES-011 (proposed).

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Counter or gauge update 50 ns; histogram update 200 ns; a request not sampled 5 µs; sampled 100 µs; a log line without a stack 2 µs on the caller | 100 searches per second (REQ-021 AC2) | Within the budgets |
| P-2 | Rendering `/metrics` with 27,000 series in 80 ms; `/health/ready` in 1 ms | 5,000 replicas on a node | Within the budgets |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O12 Monitor and trace | Scrape metrics; find a slow request by its request id in the logs and its trace | The metrics, the log lines and the trace of that request |

## Test data and environments

- An OTLP collector in the test, and a slow and a failing one.
- Three nodes in one test process; the native image build.
- Marker strings for collection names, keys, values and secrets, made for the run; no real data.
