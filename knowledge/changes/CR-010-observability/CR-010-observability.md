---
id: CR-010
type: change
title: Build metrics, logs, traces and health endpoints (PLAN-001 step 3)
status: draft
owner: smari
created: 2026-12-23
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: done
handoff:
links:
  requirements: [REQ-008, REQ-014, REQ-015, REQ-016, REQ-020, REQ-021]
  decisions: [ADR-001, ADR-010, ADR-015]
  designs: [ARCH-001, DES-001, DES-003, DES-011]
  ux: [UX-002]
  test_specs: [TST-003, TST-011]
  guides: []
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-008, CR-009]
  code: [math/build.gradle.kts, math/src/main/java/io/artemis/math/Kernels.java, node/build.gradle.kts, node/src/main/java/io/artemis/node/Application.java, node/src/main/java/io/artemis/node/ClusterConfiguration.java, node/src/main/java/io/artemis/node/NodeFactory.java, node/src/main/java/io/artemis/node/NodeReadiness.java, node/src/main/resources/logback.xml, observability/build.gradle.kts, observability/src/main/java/io/artemis/observability/Counter.java, observability/src/main/java/io/artemis/observability/EmptyErrorBody.java, observability/src/main/java/io/artemis/observability/Histogram.java, observability/src/main/java/io/artemis/observability/InvalidSettingException.java, observability/src/main/java/io/artemis/observability/LogAppender.java, observability/src/main/java/io/artemis/observability/LogLine.java, observability/src/main/java/io/artemis/observability/LogQueue.java, observability/src/main/java/io/artemis/observability/Logs.java, observability/src/main/java/io/artemis/observability/Meters.java, observability/src/main/java/io/artemis/observability/MetricCatalogue.java, observability/src/main/java/io/artemis/observability/MetricsPage.java, observability/src/main/java/io/artemis/observability/MetricsText.java, observability/src/main/java/io/artemis/observability/MonitoringConfiguration.java, observability/src/main/java/io/artemis/observability/MonitoringController.java, observability/src/main/java/io/artemis/observability/MonitoringServer.java, observability/src/main/java/io/artemis/observability/NodeIdentity.java, observability/src/main/java/io/artemis/observability/ObservabilityConfiguration.java, observability/src/main/java/io/artemis/observability/ObservabilityFactory.java, observability/src/main/java/io/artemis/observability/PortLimits.java, observability/src/main/java/io/artemis/observability/RareLog.java, observability/src/main/java/io/artemis/observability/Readiness.java, observability/src/main/java/io/artemis/observability/Registration.java, observability/src/main/java/io/artemis/observability/RequestContext.java, observability/src/main/java/io/artemis/observability/Span.java, observability/src/main/java/io/artemis/observability/SpanAttribute.java, observability/src/main/java/io/artemis/observability/SpanKind.java, observability/src/main/java/io/artemis/observability/SpanQueue.java, observability/src/main/java/io/artemis/observability/Spans.java, observability/src/main/java/io/artemis/observability/TraceEndpoint.java, observability/src/main/java/io/artemis/observability/Utf8Cut.java, settings.gradle.kts]
  tests: [math/src/test/java/io/artemis/math/KernelsMetricsTest.java, node/src/test/java/io/artemis/node/ApplicationTest.java, node/src/test/java/io/artemis/node/NodeForTest.java, node/src/test/java/io/artemis/node/NodeReadinessTest.java, node/src/test/java/io/artemis/node/NodeTest.java, node/src/test/resources/logback-test.xml, observability/src/test/java/io/artemis/observability/Bench.java, observability/src/test/java/io/artemis/observability/CapturedLogs.java, observability/src/test/java/io/artemis/observability/LogLineTest.java, observability/src/test/java/io/artemis/observability/LogQueueTest.java, observability/src/test/java/io/artemis/observability/MetersTest.java, observability/src/test/java/io/artemis/observability/MonitoringPortTest.java, observability/src/test/java/io/artemis/observability/PortBenchmark.java, observability/src/test/java/io/artemis/observability/PortClient.java, observability/src/test/java/io/artemis/observability/RareLogTest.java, observability/src/test/java/io/artemis/observability/RecordedSpans.java, observability/src/test/java/io/artemis/observability/RequestBenchmark.java, observability/src/test/java/io/artemis/observability/RequestContextTest.java, observability/src/test/java/io/artemis/observability/Scrape.java, observability/src/test/java/io/artemis/observability/SettingsTest.java, observability/src/test/java/io/artemis/observability/SpanQueueTest.java, observability/src/test/java/io/artemis/observability/SpansTest.java, observability/src/test/java/io/artemis/observability/TestLog.java, observability/src/test/resources/logback-test.xml]
---

## Request

smari, 2026-12-23: "yes start step 3, carry the CR-009 commit along", answering the proposal to start PLAN-001 step 3, `observability` (DES-011).

## Impact assessment

Step 3 builds DES-011, which is approved, in a new module `observability`, and implements the cases of TST-011 that this step can run. It connects `math` to it (CR-008, Carried to later steps). No requirement or design changes. If the code shows that DES-011 cannot work as written, the work stops and the change goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `observability` (new) | `Meters` with the closed catalogue, `RareLog`, the JSON log line with its queue and writer, `RequestContext`, `Spans` and their export, the monitoring port with its limits, `Readiness`, and the settings (DES-011) |
| `math` | Gives its kernel to `artemis_math_kernel` and its fallbacks to `artemis_math_fallbacks_total` |
| `node` | Its one HTTP server, on 8080 today, becomes the monitoring port. It takes on the duties DES-011 gives it for logs, start-up failures and shutdown (Duties of `node`). A `Readiness` answers 503 `warming up` until step 13 builds the real states |
| TST-011, TST-003 I-2 | Their cases of this step are implemented; `links.tests` gets the paths. TST-011's P-2 and U-18 are brought in line with DES-011 |
| PLAN-001 | Rows for the cases that move to later steps |
| DES-011, DES-003, and the requirements covered | `links.code` gets the code paths |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for each step. `observability` is not a protected area. DES-011 and TST-011 are approved, so this CR adds no design.

**What does not apply:** no product or pre-development stage. UX-002 already specifies the endpoints, settings and messages. GUIDE-002 already tells operators about the port. No regression case: this builds new code.

**Carried along:** the commit that closes CR-009, on smari's instruction.

## Dependencies

None unmerged: step 3 needs step 2, merged as pull request #11.

## What a probe found first

Micrometer 1.16.7, the version the build resolves, does four things that DES-011 or UX-002 do not allow. A throwaway probe on 2026-12-23 found each one, and a way that keeps the design:

| Micrometer does | The design says | So |
|---|---|---|
| Its summary type rounds a value below 1 up to 1, so 1 ms lands in the bucket of 600 s | Histograms in seconds from 25 µs (DES-011) | Histograms are Micrometer timers, which count nanoseconds. The probe's values fell in the right buckets, also at an edge |
| Adds a family `_max` for each histogram | The catalogue names no such family, and counts 24 series for a histogram | Only the `_max` families of the catalogue's histograms are left out before the text is written. The process meters stay whole, with the longest pause of the collector |
| Prints `NaN` for a gauge whose source throws | That series is left out | Left out, and logged with `RareLog` |
| Leaves out a family without samples | It appears with no values (UX-002) | `observability` writes its `HELP` and `TYPE` lines |

The probe measured about 10 ns for a counter, 38 ns for a timer and about 50 ms for a render of 35,000 series, one run each. They fit DES-011's budgets; P-1 and P-2 measure them properly.

## Implementation plan

Files are under `observability/src/main/java/io/artemis/observability/` unless named.

| Step | What changes | Test cases | How to verify locally |
|---|---|---|---|
| 1 | The module. `MetricCatalogue`: every family of DES-011 with its type, labels and fixed label values. `Meters`: counters, gauges and histograms by name; an unknown name or label value throws. `RareLog`. `MetricsText`: the Prometheus text 0.0.4, with the four rules above, and per-shard families left out above 5,000 replicas. Micrometer's own meters for the process: CPU, threads, memory and garbage collection with the pauses of the Z collector | U-1 to U-4, U-7a, U-18, S-4 (its series part); a scrape under the Z collector holds the process families | `gradlew.bat :observability:test` |
| 2 | The log line: a Logback encoder that writes DES-011's fields in order, escapes by RFC 8259, cuts at the limits and keeps no exception message. The queue of 8,192 lines and 16 MiB, its writer thread, the drops by reason, and the 2 s at the end | U-5, U-7, U-7b (logs), U-8, U-9 | as above |
| 3 | `RequestContext` on a `ScopedValue`, copied into the logging context; `Spans` on the OpenTelemetry SDK, with sampling once for each request, the context in gRPC metadata, and the export queue with its limits | U-6, U-10 to U-12, S-2 (its log part) | as above |
| 4 | The monitoring port on Micronaut's HTTP server: the three paths, 404, 405 and refused bodies, the connection limits, one render a second on a thread of its own. `Readiness` and its immutable answer. The settings and their rules | U-7b (readiness), U-13 to U-17, S-3 | as above |
| 5 | `math` binds its two numbers; `node` takes on its duties (below) | TST-003 I-2; U-9 and U-17 on a real node; `NodeTest`, on a free port | `gradlew.bat build`; start the node and read the three paths, a failed start and a shutdown; `gradlew.bat :math:performanceTest`, so TST-003 P-1 to P-3 still hold |
| 6 | Benchmarks, in `performanceTest`, each class in a fresh JVM as in CR-008 | P-1, P-2 | `gradlew.bat :observability:performanceTest`, within 3 GB and 6 cores. P-1 times each update and a log line on their own (2 µs for the line), and a made-up request: a context, the span decision, one counter, one gauge up and down, one histogram and one log line. It runs that request not sampled (5 µs), and sampled with its spans, without the export (100 µs). P-2 renders 37,000 series |

**Duties of `node`** in DES-011, and what this step does for each:

| Duty | At this step |
|---|---|
| Pass the node id for every log line | Passes `artemis.cluster.node-id`. Without it, `node-1`, because this step has no development mode to check. UX-002 gives that default only to a one-node cluster in development mode; step 13 keeps it there, and otherwise stops with "Node id missing" |
| The monitoring port is Micronaut's one HTTP server | `micronaut.server.port` takes its value from `artemis.monitoring.port`, 9090 by default. No second server, and nothing on 8080 |
| An invalid setting, or a port that cannot be bound, stops start-up | Stops with "Invalid setting value" for the settings of this module; step 13 adds the others |
| A start-up failure before `observability` is bound goes to standard error at once | Built in `Application.main` |
| The queue is written out on a failed start and at shutdown, within 2 s | Built, as one ordered sequence: the application context closes, then the queue is written out. No second hook runs beside Micronaut's own, so the last lines are not lost |
| `logback.xml` uses the encoder and queue; the console pattern stays only for tests | Built: the pattern moves to `logback-test.xml`. `replaceLogbackXml` in `node/build.gradle.kts` turns the file into generated code in optimized builds, so it is turned off unless a check shows that such a build still logs JSON through the queue |
| Implement `Readiness` | Answers `warming up` until step 13 |

**Rules that are easy to lose,** named so none is taken loosely:

- A label never holds text from a client. The catalogue fixes every label value, or says it is a node id or shard id.
- The `error` field holds classes and stacks, never a message, also for causes and suppressed exceptions.
- No caller ever waits for standard output, the trace endpoint or a render.
- `/health/live` and `/health/ready` never wait for `/metrics`.
- `GET` only: Micronaut answers `HEAD` for a `GET` route unless told not to, and `HEAD` must get 405.
- A client's `traceparent` is ignored; a peer's is read only when the caller says the call came from a member.

**Libraries,** all named by ADR-015 or DES-011, at the versions Micronaut's platform resolves: Micrometer with its Prometheus registry, the OpenTelemetry SDK with its OTLP exporter over HTTP, Logback, SLF4J, `grpc-api` for the metadata type, and Micronaut's Netty HTTP server. The exporter uses the JDK's HTTP client, as CR-003's trial did.

**Choices inside the design** (proposed), for the reviewers:

- `math` depends on `observability` and binds its two numbers to `Meters`. Its tests keep their recording log provider, chosen by the property `slf4j.provider` on `test`, `testWithoutVectorApi` and `performanceTest`, because Logback is now on their class path.
- The real states of readiness come at step 13. Until then `node` answers `warming up`, the first reason of UX-002, so nothing sends requests to a node that cannot serve them.
- Timers of the design's periods (once a minute, an hour, a day) take a clock, so tests set the time instead of waiting.
- **Label values that no design lists.** The `reason` of `artemis_peer_messages_refused_total` names the checks of DES-010 and DES-007: `wrong_cluster`, `not_member`, `old_start`, `bad_start`, `old_records`, `too_large`, `queue_full`, `wrong_sender`, `wrong_epoch`, `bad_message`. Its `kind` is the kind of connection. Steps 7 and 8 may change the list.
- **Log lines wait for the node id,** since every line must carry it. A start that fails writes them out without it.
- **A failing output:** the lines stay in the queue and are tried again each second, so drops keep the design's three reasons. Lines not written after the 2 s at the end count as `lines`.
- **After a failed write** the queue starts a new line and writes its batch again, since the output does not say how much it took. A torn line may stand before it, and a line may come twice. None is lost or joined to another.
- **Spans have fixed names, and attributes with fixed names** (`SpanKind`, `SpanAttribute`). An attribute's text is the caller's, so callers give only ids and codes. The reviews of steps 7 to 13 check it.
- **A trace endpoint with `@` after a `?` or `#`** is logged as `http://…`: that may be a password that holds one of the two. The value itself is a legal URL, so it is accepted.
- **The monitoring port ignores `Accept`,** since each path has one format (UX-002).
- **A client that sends two requests in one piece** gets up to 4 s for the second instead of 2 s. The limit on quiet connections bounds it.
- **The trace endpoint** without a path gets OTLP's standard path `/v1/traces`. A failed batch is not sent again; it is dropped and counted.
- **A request id** may use base32 letters of either case. DES-001 does not say which; step 13 decides.
- **Errors of the monitoring port** have no body. Micronaut's own page repeats the path that the client sent. A body gets 413, headers above the limit 431, and what is not HTTP 400.
- `Meters.render` is public, so the tests of other modules can read their metrics.

**Not run at this step:**

| Case | Why | Runs at |
|---|---|---|
| F-1 to F-3, I-1, I-3 | PLAN-001 moves them | 13 |
| U-6 and U-11, their part between nodes | They need calls between nodes and the two ports. Here: threads, and reading and writing the metadata | 7 and 13 |
| U-10, a client's `traceparent` with the sampled flag; U-11, keys from a client or a node that is no member | They need the ports. Here: `startRequest` takes no such value, and `readFromMember` is the only way in | 7 and 13 |
| U-14, the certificate that ends | Needs `security` and the timer of `node`. Here: each answer is served and logged once | 13 |
| U-15, the port opens before the node joins and closes last | Needs joining | 13 |
| U-18, values from real inserts and searches | Needs `index`, `replication` and `query`. Here: values the test publishes | 5, 8 and 12 |
| S-1 | Searches a full test run, which needs requests | 13 |
| S-2 and S-4, their part with requests and statements | Need `api` and `query` | 13 |
| P-1 under 100 searches per second | Needs searches. Here: each update and a made-up request | 13 |
| UC-1 | Needs requests | 13 |

**Carried to later steps:**

- **Step 5** (`index`): U-18 with real inserts, a full tail, index memory and vectors on disk.
- **Step 7** (`transport`): U-6 and U-11, the request id and `traceparent` on every call between nodes, read only from members. gRPC and Netty log through `java.util.logging` and SLF4J: this step decides how the first reaches the JSON log (Open questions).
- **Step 8** (`replication`): U-18 with held writes and reads without a lease.
- **Step 12** (`query`): U-18 with hedged searches.
- **Step 13** (`api` and the node): the real states of `Readiness`, the certificate timer, the port's order at start and shutdown, `Kernels.publish(Meters)`, called when `node` makes `Kernels`, so the two metrics of `math` have values; the node id's rule (`node-1` only for a one-node cluster in development mode, else "Node id missing"), F-1 to F-3, I-1, I-3, S-1, UC-1, P-1 under load, and the rest of U-6, U-10, U-11, U-14, U-15, S-2 and S-4.

**Traces to:** REQ-015 AC1 to AC6, REQ-008 AC2, REQ-014 AC7, REQ-016 AC3, REQ-020 AC2 and REQ-021 AC2, through DES-011.

**Risk and rollback.** `node` changes how it logs and which port it opens; nothing else runs in it yet. Rolling back reverts the commits of this branch: the module, `Kernels.publish` with its test and build file, and the changes to `node`.

## Open questions

- (smari) **TST-011 P-2 is out of date.** It asks for 27,000 series in 80 ms; DES-011 says 37,000 in 110 ms, since CR-004 added per-shard families. Its U-18 also names vectors on disk but leaves `artemis_index_vectors_on_disk` out of what it expects. Both documents are approved. Recommended: bring TST-011 in line with DES-011. smari agreed on 2026-12-23; TST-011 is changed, and smari approved it the same day.
- (smari) **PLAN-001's table of moved cases** lacks the rows of Carried to later steps, and TST-003 S-2's deadline at step 5 (CR-008). smari agreed on 2026-12-23; the rows are added, and smari approved PLAN-001 on 2026-12-23.

- (smari) **A scrape shows values that are one scrape old.** DES-011 answers `/metrics` with the last text and only then renders a new one. With a scrape every 15 s, monitoring sees values 15 s old. Rendering when a scrape finds the text older than 1 s, and answering when that is done, would give fresh values and still cost one render a second. It is built as designed. Recommended: change DES-011 in a small CR.
- (smari) **The span queue holds about 410 spans a second:** 2,048 every 5 s. At the default rate of 1% and about 6 spans for each request, a node drops spans above roughly 7,000 requests a second. The drops are counted and logged. Recommended: also send when the queue is half full, in the same CR.

- (smari) **A defect in `math`, from CR-008: a kernel can stay about 75 times slower for as long as the node runs.** Found on 2026-12-23, when TST-003 U-17 failed in a full build; it failed in 2 of 5.
  - **What happens.** `l2` takes about 4,000 ns and makes 37 KB of garbage for each comparison, against 54 ns and none. `manhattan` is alike, and `dot` was slow in one run. It had not recovered after 100,000 calls of 64 rows.
  - **Why.** The first-stage compiler of Java gives up on `Kernel256`'s methods: "out of virtual registers". They then seem to miss the profile that the optimizing compiler needs. Timing at start decides who is hit.
  - **A second way,** found later on the same day by the review of CR-011: the optimizing compiler can also compile a kernel badly when it has seen only short vectors. CR-011 holds the numbers, and what a fix needs.
  - **Evidence.** A probe in U-17's order was slow in 8 of 8 runs, and the 4 that recorded compiler failures all had them. With `-XX:-TieredCompilation`, 3 of 3 runs were fast, at 52 to 69 ns.
  - **Until it is fixed,** `gradlew.bat build` can fail in U-17. The test is right and stays as it is. This CR's change to `math` does not touch the kernels.
  - **Answered by smari on 2026-12-23:** "yes, fix the kernel defect in its own CR next". That is CR-011, before step 4.

- (smari) **TST-011 U-19** was added after review round 2, for tests of failures that had no case. smari approved TST-011 with it on 2026-12-23.
- (smari) **Lines of `java.util.logging`** go to standard error as plain text, not as JSON. The JDK and OpenTelemetry use it, and gRPC will from step 7. OpenTelemetry's exporter is silenced here, since "Traces dropped" says the same. Recommended: allow SLF4J's bridge `jul-to-slf4j` in ADR-015, in the small CR for DES-011.

DES-011 keeps its own questions: its proposed numbers and budgets, the client's `traceparent`, and a setting for the port's address.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: the plan left out Micrometer's meters for the process, and said only the catalogue's families are allowed | DES-011 Metrics | blocking | Fixed, not reviewed: in step 1; only `_max` families are left out |
| 1 | intake | requirement-fit | I1-2: duties DES-011 gives `node` were neither planned nor deferred | DES-011 Logs, Settings, Failure handling; ARCH-001 | blocking | Fixed, not reviewed: Duties of `node`, each with what this step does |
| 1 | intake | requirement-fit | I1-3 to I1-7: the server on 8080 today; what stands in for a request in P-1; nothing told later steps what they owe; `math`'s benchmarks not rerun; TST-011's own P-2 point dropped | DES-011; TST-011; TST-003; PLAN-001 | advisory | Fixed: one server on the monitoring port; a made-up request; Carried to later steps; the benchmarks rerun; both points measured |
| 2 | intake | requirement-fit | I2-1: `node-1` was called the default of any one-node cluster, and the node id required everywhere from step 13; UX-002 gives the default in development mode only | UX-002 Settings; DES-001 Development mode | blocking | Fixed, not reviewed: Duties of `node` and Carried to later steps |
| 2 | intake | requirement-fit | I2-2 to I2-6: `_max` of the process timers; the order of the shutdown; `replaceLogbackXml`; P-1's sampled and log-line budgets; vectors on disk not carried | DES-011; TST-011 | advisory | Fixed, not reviewed |
| 1 | development | reliability, requirement-fit | D1-1: a counter read from its owner froze after a garbage collection, since Micrometer holds the source weakly | DES-011 Metrics; TST-011 U-8, U-12, U-18 | blocking | Fixed, verified in round 2: `Meters` holds the source; a test forces a collection |
| 1 | development | requirement-fit | D1-2: the three paths answered 406 to `Accept: text/plain` and others | UX-002; DES-011 The monitoring port | blocking | Fixed, verified in round 2: the header is ignored; a test with seven values |
| 1 | development | security | D1-3: a password with `?` or `#` in the trace endpoint reached the log | DES-011 Traces; REQ-016 AC3 | blocking | Fixed, verified in round 2: only the scheme is shown. Such a value is not refused, because it can be a legal URL |
| 1 | development | requirement-fit | D1-4: `HTTP://` passed the rule and then failed in the exporter | TST-011 U-17 | blocking | Fixed, verified in round 2: the exporter gets the scheme in lower case |
| 1 | development | reliability | D1-5: an `Error` at start was not reported, and the process went on running | DES-011 Logs; REQ-015 AC2 | blocking | Fixed, verified in round 2: everything is caught, reported, and ends with status 1; a test on a real process |
| 1 | development | reliability | D1-6: a counter's source that throws failed the whole render; a failed start could be lost with a blocked output; a retry joined a torn line to the next; an `Error` ended the log writer; shared frames were kept and not counted; a stop signal during start lost lines | DES-011 Logs, Failure handling | advisory | Fixed, verified in round 2, each but the last two with a test |
| 1 | development | requirement-fit | D1-7: uncaught exceptions were plain text with their message; two messages named no fix; `java.util.logging` is not bridged | DES-011 Logs; UX-002 | advisory | The first two fixed; the bridge is a new library, so it is a question for smari |
| 1 | development | architecture-standards, requirement-fit | D1-8: the node id was not read through a settings record; tests without their case; this CR's links, rollback, claims on spans and on p95, and cases of U-10 and U-11 not listed; nothing told step 13 to call `Kernels.publish` | STD-003; AGENTS.md; TST-011 | advisory | Fixed, verified in round 2 |
| 1 | development | security | D1-9: the time of a second request sent in one piece with the first starts late | DES-011 Limits | advisory | Kept, and stated under Choices: bounded at 4 s |
| 1 | development | reliability | D1-10: texts in memory are counted by their UTF-8 length, and class names and `event` not at all | DES-011 Logs | advisory | Dismissed: counting by UTF-8 length is this CR's choice. Text outside Latin-1 takes up to about twice as much heap as it counts. Class names and events are constants that the lines share |
| 2 | development | all four, two reviewers | D2-1: round 1 verified, apart from tests without a case. Round 2 passed with no blocking findings | STD-003 | advisory | Fixed after the review: the tests cite their cases; TST-011 gets U-19 for failures inside `observability` |
| 2 | development | reliability | D2-2: an `Error` in the log writer could join a torn line to the next; one in the trace sender ended it; a blocked standard error could hold a failed start; lines logged while closing after a failure could be lost; each request to the port left a timer of 2 s | DES-011 Logs, Traces, The monitoring port | advisory | Fixed after the review; the first two with a test |
| 2 | development | requirement-fit | D2-3: the form of the node id was not checked; a host name with `_` in the trace endpoint was refused without saying why | UX-002 Settings; REQ-014 AC7 | advisory | Fixed after the review: both say the rule, each with a test |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| development | TST-011 with U-19, PLAN-001 with its new rows | smari | 2026-12-23 | in conversation: "I approve TST-011 and PLAN-001", answering the request that named both |

## Hand-off

To smari, 2026-12-23: round 2 of the intake review raised a blocking finding (I2-1). It and the five advisory findings are fixed, but no reviewer has read the fixes. AGENTS.md allows two rounds, so the work stopped here.

smari, 2026-12-23: "yes to both, start building the observability module". Development starts with the plan as it stands, without a third intake round. TST-011 and PLAN-001 are brought in line in this CR.

## Outcome

**Development,** on branch `cr-010-observability`, pull request #14. PLAN-001 step 3 is built.

| Path | What changed |
|---|---|
| `observability` (new) | Metrics: `Meters`, `Counter`, `Histogram`, `Registration`, `MetricCatalogue`, `MetricsText`, `RareLog`. Logs: `LogAppender`, `LogLine`, `LogQueue`, `Logs`, `Utf8Cut`. Traces: `RequestContext`, `Spans`, `Span`, `SpanKind`, `SpanAttribute`, `SpanQueue`, `TraceEndpoint`. The port: `MonitoringServer`, `MonitoringController`, `PortLimits`, `MetricsPage`, `EmptyErrorBody`, `Readiness`. Settings and wiring: `MonitoringConfiguration`, `ObservabilityConfiguration`, `InvalidSettingException`, `NodeIdentity`, `ObservabilityFactory` |
| `math` | `Kernels.publish(Meters)`; its test tasks choose `RecordingLogs` by the property `slf4j.provider` |
| `node` | `Application` starts and stops in the order of DES-011; `NodeReadiness`, `NodeFactory`; `logback.xml` names `LogAppender`; `replaceLogbackXml` is off |
| Links | Code and test paths on REQ-008, REQ-014, REQ-015, REQ-016, REQ-020, REQ-021, DES-001, DES-003, DES-011 and TST-003; they stay approved (AGENTS.md) |
| TST-011, PLAN-001 | Brought in line with DES-011, as smari agreed on 2026-12-23; smari approved both on 2026-12-23 |

**Faults that the tests found while building,** each fixed:

- Closing an old gauge removed a newer one of the same name, because Micrometer holds the two for equal. A replica that closes and opens again would have lost its metrics.
- The first request rendered the metrics on a server thread, so a stuck gauge could block the health probes. The first render now happens before the port opens.
- A client that reset its connection made Micronaut log an error with a stack. Any host that reaches the port could have flooded the log.

**Checks, 2026-12-23,** on an Intel i5-13600K under Windows 11.

- `gradlew.bat build --rerun-tasks` ran three times before the review. The first failed in a new test here, which took a garbage collection's metric family for growth; it is fixed. The second failed in TST-003 U-17, the defect under Open questions. The third passed.
- After the fixes of review round 1 it ran once more and passed: 168 tests, 70 in `observability` and 9 in `node`, none failing or skipped. Nine new or extended tests failed on the code before the fixes.
- After the fixes of round 2 it ran again: 169 of 170 tests passed, with all 71 of `observability` and all 10 of `node`. **The build failed,** in TST-003 U-17: the defect in `math`'s kernels again, this time under `cosine`, which uses the kernel of `dot`. So 2 of 5 full builds hit it. CR-011 is open for it.
- `gradlew.bat :observability:performanceTest`, each class in a fresh JVM:

| Case | Budget | Measured at p95 |
|---|---|---|
| P-1 counter update | 50 ns | 9 ns |
| P-1 gauge update | 50 ns | 6 ns |
| P-1 histogram update | 200 ns | 28 ns |
| P-1 log line on the caller | 2 µs | 302 ns |
| P-1 request, not sampled | 5 µs | 430 ns |
| P-1 request, sampled | 100 µs | 8.0 µs |
| P-2 `/metrics`, 36,566 series | 110 ms | 49 ms |
| P-2 `/health/ready` | 1 ms | 168 µs |

  For P-1, a sample is the mean of 64 calls, because one call is shorter than the clock can measure. The table shows the 95th percentile of the samples.

- `gradlew.bat :math:performanceTest` still meets every budget of TST-003.

**Merged and tested, 2026-12-23.** smari merged the branch as pull request #14. `gradlew.bat build --rerun-tasks` then passed on `main`: 170 tests, none failing or skipped. The CR is done; its `status` stays `draft` until smari approves it. CR-011 fixes the defect in `math`'s kernels.
