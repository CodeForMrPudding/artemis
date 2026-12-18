---
id: CR-003
type: change
title: Prove in a native image what PLAN-001 step 0 asks
status: draft
owner: smari
created: 2026-12-18
requested_by: smari
pipeline: PIPE-002
entry_stage: development
entry_step:
stage: intake
handoff:
links:
  requirements: []
  decisions: [ADR-004, ADR-010, ADR-014, ADR-015]
  designs: [DES-005, DES-010]
  ux: []
  test_specs: []
  guides: []
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002]
  code: []
  tests: []
---

## Request

smari, 2026-12-18, after merging CR-002: "Merged continue". The next step of the approved plan is PLAN-001 step 0: proofs in a native image, before any module depends on them.

## Impact assessment

| Item | What changes |
|---|---|
| PLAN-001 step 0 | Carried out: four proofs, with their results recorded in this CR |
| ADR-014 | Proved or reopened: the Vector API in a native image, and its speed against the Java virtual machine |
| ADR-015 | Proved or reopened: Micrometer with the Prometheus registry, OpenTelemetry with OTLP over HTTP, and Logback with a JSON encoder, in a native image |
| ADR-010, DES-010 | Proved or reopened: micronaut-grpc in a native image, and whether the server refuses an oversized message from its length before reading the rest |
| DES-005, ADR-004 | Measured: CRC32C speed for a block of 64 KiB in a native image, against the 21 GB/s of the virtual machine |
| `node/build.gradle.kts` | The native image drops `-H:+SharedArenaSupport` and turns on the Vector API, as ADR-004 and ADR-014 decide. No code uses shared arenas today |
| `settings.gradle.kts`, `tools/native-trial/` | A trial program, which traces to this CR (AGENTS.md) |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for every step. The change touches no requirement and no design: it builds a trial and applies two build options that ADR-004 and ADR-014 already decided.

**What does not apply:** no requirement, UX or test specification changes. Step 0 has no test specification; its trial checks its own results and exits with a failure code when one fails. No protected area is touched, because the trial is not product code.

**What the results can change:** a proof that fails reopens the decision named in PLAN-001 before the step that needs it. That would be a new CR at pre-development; this CR only records the result.

## Dependencies

None. CR-002 merged into `master` on 2026-12-18, and this branch starts from it.

## Implementation plan

1. **Build options of `node`.** Remove `-H:+SharedArenaSupport`; add `-H:+VectorAPISupport` and `--add-modules=jdk.incubator.vector` (ADR-004, ADR-014). Verify: `gradlew.bat build`, and `gradlew.bat :node:nativeCompile` still builds and starts.
2. **The trial.** A Gradle project `tools/native-trial`, a Micronaut application with four modes. Each prints its numbers and exits with 0 only when its checks pass.

   | Mode | What it does | Passes when |
   |---|---|---|
   | `vector` | The distance kernels of `tools/math-trial`: every register width against the plain version, then the speed of one comparison at 768 dimensions | Same bits as the plain version; the speed is printed beside the virtual machine's |
   | `crc` | CRC32C of 64 KiB blocks, repeated | The checksum equals a known value; the speed is printed |
   | `observability` | A Prometheus scrape with a counter and a histogram; one span sent by OTLP over HTTP to a receiver inside the trial; one log line through a JSON encoder | The scrape holds the metrics, the receiver gets the span, the line parses as JSON |
   | `grpc` | A micronaut-grpc server with a limit of 16 MiB on received messages. A raw HTTP/2 client sends the header of a message that claims 17 MiB, then stops sending | The server answers `RESOURCE_EXHAUSTED` before the body arrives, and the handler never runs |

3. **Run** each mode on the Java virtual machine and in a native image, one at a time, within 3 GB of memory and 6 cores. A native build that needs more stops, and smari is asked first.
4. **Record** the results under Outcome, with what each means for its decision.

Production runs on Linux (ADR-001), and this machine is Windows without WSL. The proofs here show that the libraries work in a native image, and give speeds relative to the virtual machine on the same machine. Linux numbers come with the first CI, or a Linux machine (see Open questions).

## Open questions

- (smari) The proofs run on Windows. Is that enough for step 0, with the Linux numbers measured when CI or a Linux machine exists (proposed)?

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
