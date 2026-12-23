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
stage: intake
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
  code: []
  tests: []
---

## Request

smari, 2026-12-23: "yes start step 3, carry the CR-009 commit along", answering the proposal to start PLAN-001 step 3, `observability` (DES-011).

## Impact assessment

Step 3 builds DES-011, which is approved, in a new module `observability`, and implements the cases of TST-011 that this step can run. It connects `math` to it (CR-008, Carried to later steps). No requirement or design changes. If the code shows that DES-011 cannot work as written, the work stops and the change goes back to pre-development (PIPE-002).

| Item | What changes |
|---|---|
| `observability` (new) | `Meters` with the closed catalogue, `RareLog`, the JSON log line with its queue and writer, `RequestContext`, `Spans` and their export, the monitoring port with its limits, `Readiness`, and the settings (DES-011) |
| `math` | Gives its kernel to `artemis_math_kernel` and its fallbacks to `artemis_math_fallbacks_total` |
| `node` | `logback.xml` uses the new encoder and queue; the monitoring port opens on `artemis.monitoring.port`; a `Readiness` that answers 503 `warming up` until step 13 builds the real states |
| TST-011, TST-003 I-2 | Their cases of this step are implemented; `links.tests` gets the paths |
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
| Adds a family `_max` for each histogram | Only the families of the catalogue | Left out before the text is written |
| Prints `NaN` for a gauge whose source throws | That series is left out | Left out, and logged with `RareLog` |
| Leaves out a family without samples | It appears with no values (UX-002) | `observability` writes its `HELP` and `TYPE` lines |

The probe measured about 10 ns for a counter, 38 ns for a timer and about 50 ms for a render of 35,000 series, one run each. They fit DES-011's budgets; P-1 and P-2 measure them properly.

## Implementation plan

Files are under `observability/src/main/java/io/artemis/observability/` unless named.

| Step | What changes | Test cases | How to verify locally |
|---|---|---|---|
| 1 | The module. `MetricCatalogue`: every family of DES-011 with its type, labels and fixed label values. `Meters`: counters, gauges and histograms by name; an unknown name or label value throws. `RareLog`. `MetricsText`: the Prometheus text 0.0.4, with the four rules above, and per-shard families left out above 5,000 replicas | U-1 to U-4, U-7a, U-18, S-4 (its series part) | `gradlew.bat :observability:test` |
| 2 | The log line: a Logback encoder that writes DES-011's fields in order, escapes by RFC 8259, cuts at the limits and keeps no exception message. The queue of 8,192 lines and 16 MiB, its writer thread, the drops by reason, and the 2 s at the end | U-5, U-7, U-7b (logs), U-8, U-9 | as above |
| 3 | `RequestContext` on a `ScopedValue`, copied into the logging context; `Spans` on the OpenTelemetry SDK, with sampling once for each request, the context in gRPC metadata, and the export queue with its limits | U-6, U-10 to U-12, S-2 (its log part) | as above |
| 4 | The monitoring port on Micronaut's HTTP server: the three paths, 404, 405 and refused bodies, the connection limits, one render a second on a thread of its own. `Readiness` and its immutable answer. The settings and their rules | U-7b (readiness), U-13 to U-17, S-3 | as above |
| 5 | `math` and `node` use the module | TST-003 I-2; `NodeTest` | `gradlew.bat build`, then start the node and read the three paths |
| 6 | Benchmarks, in `performanceTest`, each class in a fresh JVM as in CR-008 | P-1, P-2 | `gradlew.bat :observability:performanceTest`, within 3 GB and 6 cores |

**Rules that are easy to lose,** named so none is taken loosely:

- A label never holds text from a client. The catalogue fixes every label value, or says it is a node id or shard id.
- The `error` field holds classes and stacks, never a message, also for causes and suppressed exceptions.
- No caller ever waits for standard output, the trace endpoint or a render.
- `/health/live` and `/health/ready` never wait for `/metrics`.
- `GET` only: Micronaut answers `HEAD` for a `GET` route unless told not to, and `HEAD` must get 405.
- A client's `traceparent` is ignored; a peer's is read only when the caller says the call came from a member.

**Libraries,** all named by ADR-015 or DES-011, at the versions Micronaut's platform resolves: Micrometer with its Prometheus registry, the OpenTelemetry SDK with its OTLP exporter over HTTP, Logback, SLF4J, `grpc-api` for the metadata type, and Micronaut's Netty HTTP server. The exporter uses the JDK's HTTP client, as CR-003's trial did.

**Choices inside the design** (proposed), for the reviewers:

- `math` depends on `observability` and binds its two numbers to `Meters`. Its tests keep their recording log provider, chosen by the property `slf4j.provider`, because Logback is now on their class path.
- The real states of readiness come at step 13. Until then `node` answers `warming up`, the first reason of UX-002, so nothing sends requests to a node that cannot serve them.
- Timers of the design's periods (once a minute, an hour, a day) take a clock, so tests set the time instead of waiting.

**Not run at this step:**

| Case | Why | Runs at |
|---|---|---|
| F-1 to F-3, I-1, I-3 | PLAN-001 moves them | 13 |
| U-6 and U-11, their part between nodes | They need calls between nodes and the two ports. Here: threads, and reading and writing the metadata | 7 and 13 |
| U-14, the certificate that ends | Needs `security` and the timer of `node`. Here: each answer is served and logged once | 13 |
| U-15, the port opens before the node joins and closes last | Needs joining | 13 |
| U-18, values from real inserts and searches | Needs `index`, `replication` and `query`. Here: values the test publishes | 5, 8 and 12 |
| S-1, S-2 and S-4, their part with requests and statements | Need `api` and `query` | 13 |
| UC-1 | Needs requests | 13 |

**Traces to:** REQ-015 AC1 to AC6, REQ-008 AC2, REQ-014 AC7, REQ-016 AC3, REQ-020 AC2 and REQ-021 AC2, through DES-011.

**Risk and rollback.** `node` changes how it logs and which port it opens; nothing else runs in it yet. Rolling back removes the module and restores the two files of `node`.

## Open questions

- (smari) **TST-011 P-2 is out of date.** It asks for 27,000 series in 80 ms; DES-011 says 37,000 in 110 ms, since CR-004 added per-shard families. Its U-18 also names vectors on disk but leaves `artemis_index_vectors_on_disk` out of what it expects. Both documents are approved. Recommended: bring TST-011 in line with DES-011. Until then the benchmark uses DES-011's larger number.
- (smari) **PLAN-001's table of moved cases** lacks the rows above, and TST-003 S-2's deadline at step 5 (CR-008). Recommended: add them together in one small change with the TST-011 fix.

DES-011 keeps its own questions: its proposed numbers and budgets, the client's `traceparent`, and a setting for the port's address.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
