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
stage: development
handoff:
links:
  requirements: []
  decisions: [ADR-001, ADR-004, ADR-010, ADR-014, ADR-015, ADR-020]
  designs: [DES-005, DES-010]
  ux: []
  test_specs: []
  guides: []
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-002, CR-004]
  code: [node/build.gradle.kts, settings.gradle.kts, tools/native-trial/build.gradle.kts, tools/native-trial/src/main/java/io/artemis/trial/NativeTrial.java, tools/native-trial/src/main/java/io/artemis/trial/VectorMode.java, tools/native-trial/src/main/java/io/artemis/trial/CrcMode.java, tools/native-trial/src/main/java/io/artemis/trial/Xxh64.java, tools/native-trial/src/main/java/io/artemis/trial/ObservabilityMode.java, tools/native-trial/src/main/java/io/artemis/trial/Json.java, tools/native-trial/src/main/java/io/artemis/trial/GrpcMode.java, tools/native-trial/src/main/java/io/artemis/trial/TrialService.java, tools/native-trial/src/main/resources/logback.xml, tools/native-trial/src/main/resources/META-INF/native-image/io.artemis/native-trial/reachability-metadata.json]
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
| DES-005, ADR-020, ADR-004 | Measured: CRC32C speed for a block of 64 KiB, and the cost of finding and holding a block in a cache of the DES-005 form, in a native image against the virtual machine |
| `node/build.gradle.kts` | The native image drops `-H:+SharedArenaSupport` and turns on the Vector API, as ADR-004 and ADR-014 decide. No code uses shared arenas today |
| `settings.gradle.kts`, `tools/native-trial/` | A trial program, which traces to this CR (AGENTS.md) |

**Entry stage:** development, under PIPE-002, as PLAN-001 says for every step. The change touches no requirement and no design: it builds a trial and applies two build options that ADR-004 and ADR-014 already decided.

**What does not apply:** no requirement, UX or test specification changes. Step 0 has no test specification; its trial checks its own results and exits with a failure code when one fails. No protected area is touched, because the trial is not product code.

**What the results can change:** a proof that fails reopens the decision named in PLAN-001 before the step that needs it. That would be a new CR at pre-development; this CR only records the result.

## Decisions

Made by smari on 2026-12-18, in conversation, on the hand-off after intake round 2.

| Question | Decision |
|---|---|
| Memory for native-image builds | Up to 6 GB in all and 6 cores for each build, with nothing else running. Every run of a trial mode stays within 3 GB |
| Proof on Windows only | Enough for step 0; Linux numbers come with CI or a Linux machine |
| Speed rule | At least 70% of the virtual machine's speed in the image, for each of the three speeds |
| The Vector API in cache, below 70% (Outcome, decision 2) | Not accepted. smari set a new goal the same day: Artemis is to be the fastest vector database. CR-004 decides whether production runs the virtual machine or a native image |

## Dependencies

None. CR-002 merged into `master` on 2026-12-18, and this branch starts from it.

## Implementation plan

1. **Build options of `node`.** Remove `-H:+SharedArenaSupport`; add `-H:+VectorAPISupport` and `--add-modules=jdk.incubator.vector` (ADR-004, ADR-014). Verify: `gradlew.bat build` passes, and the image of `gradlew.bat :node:nativeCompile` starts and logs Micronaut's line `Startup completed`. Then it is stopped with Ctrl+C in its console and ends without an error.
2. **The trial.** A Gradle project `tools/native-trial`, a Micronaut application with four modes. Each prints its numbers and exits with 0 only when its checks pass.

   | Mode | What it does | Passes when |
   |---|---|---|
   | `vector` | The distance kernels of `tools/math-trial`: every register width against the plain version, then the speed of one comparison at 768 dimensions | Same bits as the plain version; the speed is printed beside the virtual machine's |
   | `crc` | CRC32C of 64 KiB blocks, repeated; then many threads read blocks through a small cache of the DES-005 form: off-heap blocks from `Arena.global`, a checksum checked on each miss, held while read, a clock pointer that frees blocks not held | Every checksum equals a known value; every read gives the right bytes; no held block is ever freed. The speed of a checksum and of finding and holding a cached block are printed |
   | `observability` | A Prometheus scrape with a counter and a histogram; one span sent by OTLP over HTTP to a receiver inside the trial; one log line through a JSON encoder | The scrape holds the metrics, the receiver gets the span, the line parses as JSON |
   | `grpc` | A micronaut-grpc server with a limit of 16 MiB on received messages, as ADR-010 and the 16 MiB rows of DES-010 set it. The proof covers the library's refusal by length; the answer `REQUEST_TOO_LARGE` of ADR-010 is built in PLAN-001 step 7. A raw HTTP/2 client sends only the 5-byte header of a message that claims 17 MiB and a few bytes of it, and keeps the stream open | The server answers `RESOURCE_EXHAUSTED` while the stream is still open, the handler never runs, and the server's heap and direct memory grow by less than 4 MiB |

3. **Run** each mode on the Java virtual machine and in a native image, one at a time, within 3 GB of memory and 6 cores in all:
   - an image build: one Gradle process without a daemon, `-Dorg.gradle.jvmargs=-Xmx768m` and `--max-workers=1`, and the builder with `-J-Xmx4g` and `--parallelism=6`: at most 6 GB and 6 cores in all (smari, 2026-12-18);
   - each run: `-Xmx1g` on the virtual machine or in the image, and a cache of 64 MiB: within 3 GB.

   A build that needs more stops, and smari is asked first.
4. **Speed rule.** Three speeds are compared, each in the image against the same code on the virtual machine of the same machine: a 768-dimension comparison with the Vector API, CRC32C of a 64 KiB block, and finding and holding a cached block. At least 70% of the virtual machine's speed passes (proposed). A slower one is recorded as a failure of that proof, and goes to smari with the decision it reopens.
5. **Record** the results under Outcome, with what each means for its decision.

Production runs on Linux (ADR-001), and this machine is Windows without WSL. The proofs here show that the libraries work in a native image, and give speeds relative to the virtual machine on the same machine. Linux numbers come with the first CI, or a Linux machine (see Open questions).

## Open questions

- (smari) CRC32C in the native image (Outcome, decision 1): keep CRC32C at about 2 GB/s, or change the block checksum of DES-005 to XXH64 in a new CR at pre-development (recommended)? Linux numbers may still change the figures.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: PLAN-001 step 0 asks for the block cache in a native image too; the CR planned only CRC32C | PLAN-001 step 0; ADR-020; DES-005 | blocking | Fixed, not yet reviewed: the `crc` mode reads through a cache of the DES-005 form |
| 1 | intake | requirement-fit | I1-2: the speed proofs had no rule that could fail | PLAN-001 step 0; ADR-014 | blocking | Fixed, not yet reviewed: 70% of the virtual machine (proposed), asked of smari |
| 2 | intake | requirement-fit | I2-1: the memory of the plan exceeds 3 GB in all: daemon, image builder and off-heap cache together | heavy local runs; PLAN-001 | blocking | smari decided on 2026-12-18: native builds may use up to 6 GB and 6 cores |
| 2 | intake | requirement-fit | I2-2 to I2-5: a threshold for the server's memory; the limit and the error that step 7 builds; how the node is stopped; which speeds the rule compares | review report, round 2 | advisory | Fixed |
| 1 | intake | requirement-fit | I1-3 to I1-6: links to ADR-001 and ADR-020; what the gRPC client sends; how the limits are enforced; what "starts" means | review report, round 1 | advisory | Fixed, not yet reviewed |
| 1 | development | requirement-fit, architecture-standards, security, reliability | D1-1 to D1-7: the gRPC memory check could not fail; the cache check had no negative control; the comment of `Json`; the OTLP check ignored the span name; the Outcome overstated its ratios and did not isolate why CRC32C is slow; the build limits could not be overridden; `links.code` was incomplete | review report, development round 1 | advisory | Fixed: memory is reported, not checked; a cache that ignores holds must be caught; CRC32C is measured on a heap array too; ratios are per paired run; `-PnativeBuildMemory` and `-PnativeBuildThreads` |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

**2026-12-18, to smari, after intake round 2.** Round 2 raised one blocking finding, I2-1: the plan's memory does not add up to 3 GB in all. The Gradle daemon and the image builder are separate processes, the builder needs memory beyond its heap, and the cache of the `crc` mode is off-heap. A native image of a Micronaut application with gRPC usually needs more than 3 GB to build, so this is the case of the rule "ask before more". The advisories of round 2 are fixed.

Asked of smari:

1. **Memory for native-image builds.** Allow each native-image build up to 6 GB in all and 6 cores, with the Gradle daemon stopped before it and nothing else running (recommended)? Every run of a trial mode stays within 3 GB, with the cache of the `crc` mode at 64 MiB. The machine has 32 GB.
2. **Windows only.** Is a proof on this Windows machine enough for step 0, with Linux numbers when CI or a Linux machine exists (recommended)?
3. **Speed rule.** At least 70% of the virtual machine's speed in the image for each of the three speeds (recommended)?

smari accepted all three recommendations the same day. That settles I2-1, so the intake passes and the CR moves to development.

## Outcome

Measured on 2026-12-18 on smari's Windows machine: Intel i5-13600K, 20 threads, 32 GB, Oracle GraalVM 25.0.4. Other programs ran at the same time, so absolute times vary by up to a factor of two between periods. Each ratio below compares the virtual machine and the image in one pair of runs taken back to back; a range spans several pairs. `tools/native-trial` holds the trial; run it as its source says.

**Step 1, the build of `node`.** `gradlew.bat build` passes. The image builds with shared arenas off and the Vector API on, starts in 72 ms and logs `Startup completed`. A stop with Ctrl+C could not be sent from another process on Windows, so a clean stop is not verified here; TST-001 U-18 tests shutdown in PLAN-001 step 13.

**Step 2, the proofs:**

| Proof | Virtual machine | Native image | Image ÷ virtual machine | Result |
|---|---|---|---|---|
| Vector API: same bits in every width (3,000 pairs, 10 dimensions) | 0 differ | 0 differ | — | Pass |
| Vector API, 768 dimensions, 64 rows in cache | 37 to 42 ns | 62 to 67 ns | 57 to 68% | **Fail**, below 70% |
| Vector API, 768 dimensions, 100,000 rows from memory | 120 to 125 ns | 137 to 144 ns | 87 to 88% | Pass |
| Plain version, from memory, for comparison | 400 to 407 ns | 494 to 503 ns | 81% | — |
| CRC32C of a 64 KiB block in a direct buffer, checked against a plain version | 25.7 to 39.3 GB/s | 2.0 to 2.7 GB/s | 5 to 8% | **Fail** |
| CRC32C of a 64 KiB block in a heap array | 26.2 GB/s | 2.1 GB/s | 8% | **Fail** |
| Block cache of the DES-005 form: 1.2 million reads on 6 threads | 0 wrong bytes, 0 bad checksums | 0 wrong bytes, 0 bad checksums | — | Pass |
| Negative control: the same cache, but it frees held blocks | Caught, 9,993 wrong bytes | Caught, 7,483 wrong bytes | — | Pass |
| Finding and holding a cached block, on a quiet machine | 14.8 ns | 15.1 ns | 98% | Pass |
| Micrometer with Prometheus; OpenTelemetry over OTLP with the JDK sender; Logback with JSON | All three work | All three work | — | Pass |
| micronaut-grpc refuses a message that claims 17 MiB from its header, with the stream open | grpc-status 8; handler not called | grpc-status 8; handler not called | — | Pass |
| The configured limit is 16 MiB, not the library's 4 MiB: a claim of 15 MiB waits for its body | Yes | Yes | — | Pass |

**What else the trial found:**

- **The gRPC proof rests on the status sent while the stream is open,** with the handler never called. The heap grew 1.4 MB on the virtual machine and 2.6 MB in the image, below the plan's 4 MiB. The review found that measure too coarse to fail, so the trial reports it and does not decide by it.
- **CRC32C has no fast path in the native image,** whatever holds the block. A heap array is as slow there as a direct buffer, 2.1 GB/s, so the buffer is not the cause. Building for the `haswell` processor target, with SSE4.2 and carry-less multiplication, changed nothing: 2.6 GB/s. `java.util.zip.CRC32` is as slow there, 2.2 GB/s. XXH64 written in plain Java runs at 11.7 to 13.0 GB/s on the virtual machine and 9.5 to 10.6 GB/s in the image, 81% in a quiet pair, with its known answer checked.
- **The Micronaut GraalVM plugin turns shared arenas on by itself.** `node` and the trial turn them off with `-H:-SharedArenaSupport` after it; otherwise the image does not build with the Vector API (ADR-004).
- **grpc-netty needs reflection metadata for `LongAdder`** in a native image, or the gRPC server does not start. The trial carries it in `reachability-metadata.json`; the module of PLAN-001 step 7 needs the same.
- **GraalVM warns** that `-H:+VectorAPISupport` and `-H:-SharedArenaSupport` will need `-H:+UnlockExperimentalVMOptions` in a later version.
- **Build resources:** a native build peaked at 4.0 to 4.9 GB with 6 threads, within the 6 GB allowed. CPU load reached 6.7, because the builder's garbage collection runs beside its 6 threads.
- Linux numbers are still to come, with CI or a Linux machine (Decisions).

**Decisions the failures reopen** (PLAN-001 step 0), for smari:

1. **CRC32C in the native image** (DES-005, ADR-020, ADR-004). Every block read on a cache miss, every compaction and every snapshot checks a checksum. At 2 GB/s that costs about 30 µs for each 64 KiB block, and a compaction at 200 MiB/s about a tenth of a core. Ways forward: keep CRC32C and accept the cost; change the block checksum of DES-005 to one that is fast in plain Java, such as XXH64; or run the virtual machine in production instead of a native image (ADR-001).
2. **The Vector API in cache** (ADR-014). From memory, where searches spend their time (DES-004), the image reaches 87%. Only the in-cache figure falls under 70%. smari did not accept it, and moved the choice between the virtual machine and a native image to CR-004 (Decisions).

Each would be decided in a new CR at pre-development, before PLAN-001 step 1 (the record format) and step 4 (storage) depend on it.
