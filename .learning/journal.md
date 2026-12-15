# Learning journal: Artemis (distributed vector database)

The learner reads this file. Never put rubrics, unrevealed edge cases or solutions in it.

## Learner
- Background: understands concurrency conceptually but has never written concurrent code. Surface-level Micronaut (@Inject, a few HTTP annotations), still shaky. Wants to learn Micronaut properly over the project.
- Preferences: Java 25 + Micronaut + GraalVM native image. Starting with the Storage Engine (spec/05-storage-engine.md).
  Explain framework concepts and syntax inline while delivering S0 (not just as an optional rundown).
  Teach concurrency prerequisites from the ground up (java.util.concurrent, volatile, JMM) before C2/C5/C6.

## Plan: Storage Engine (module 05)
Proposed substrate: log-structured (WAL + in-memory memtable + immutable on-disk segments + compaction).
Chosen because it gives cheap sequential writes for Raft log application and makes snapshots easy, since
segments are immutable. The learner can redirect this.

| Component | Tier | Logic written by | Prerequisites | Status |
|---|---|---|---|---|
| S0 Project setup (Gradle 9.6, Micronaut 5.2, GraalVM native, JUnit 5) | Scaffold | Claude | – | done 2026-10-02: `./gradlew build` green (3 tests). Native image pending: needs VS Build Tools (C++ workload) |
| S1 Data model: `Key`, `Vector`, `VectorRecord`, `CloseableIterator`, `StorageEngine` interface | Scaffold | Claude | – | done 2026-10-02 (17 tests green). Collection config + payload deferred until a module needs them |
| S2 Binary record codec (record ⇄ bytes), promoted to Core by learner | Core | tbd | binary encoding and endianness, fixed vs variable-length fields, UTF-8 chars vs bytes, ByteBuffer, float bits, defensive parsing | locked 2026-10-02 |
| S3 Test harness + crash simulator (kill mid-write, truncate/corrupt files) | Scaffold | Claude | – | todo |
| C1 Write-ahead log: append, framing, fsync policy, recovery replay | Core | tbd | durability and fsync, OS page cache, torn writes, checksums, group commit | todo |
| C2 Memtable: concurrent sorted in-memory store, deletes, visibility | Core | tbd | skip lists, sequence numbers, tombstones, memory visibility in the JMM | todo |
| C3 Segment files: flush memtable to an immutable sorted file, lookup in it | Core | tbd | sorted string tables, sparse indexes, atomic file publish (temp + fsync + rename) | todo |
| C4 Manifest: which files are live, switched atomically, recovered after a crash | Core | tbd | atomic metadata update, reference counting | todo |
| C5 Read path: point get + full scan across memtable and segments | Core | tbd | k-way merge, newest-wins, tombstone shadowing | todo |
| C6 Compaction: merge segments while reads continue | Core | tbd | merge iterators, safe tombstone drop, file lifetime | todo |
| C7 Snapshots + applied index (for Raft) | Core | tbd | point-in-time consistency, idempotent apply, hard links | todo |
| S4 Micronaut wiring, config (`application.yml`), metrics/logging | Scaffold | Claude | – | todo |

## Concepts covered
- 2026-10-01 Gradle multi-module build, Micronaut plugins (library vs application vs aot), compile-time DI and annotation processing, `@ConfigurationProperties` + `@Bindable`, `@MicronautTest` / `@Inject` / `@Property`, GraalVM native image and why reflection-free DI matters for it. Explained inline with S0. Check question: answered correctly (closed-world assumption vs reflection); added that the workaround is reachability metadata (reflect-config.json).
- 2026-10-02 Beans and dependency injection: container-managed objects; how-to-build (generated $Definition), scope (@Singleton/@Prototype/@RequestScope), lifecycle (@PostConstruct/@PreDestroy); @Factory/@Bean for third-party types; @Replaces for test fakes. Check question (singleton vs prototype sharing): answered correctly.
- 2026-10-02 [s2 prereq 1/6] Binary encoding and endianness: bytes and hex, primitive sizes, BE vs LE byte order, no self-describing order so mismatches are silent; analogy: US vs EU date order and ISO 8601. Check question (1000 = 0x000003E8 in BE/LE, misread value): misread value correct (0xE8030000); BE/LE labels swapped in part 1, corrected with "the name says which end comes first". Needed a second pass on naming only.
- 2026-10-02 [s2 prereq 2/6] Fixed vs variable-length fields: delimiters vs length prefixes, count + elements for collections; analogy: shipping manifest with crate lengths. Check question (encode ["hi","dog"] with 1-byte count and lengths, name a limit): answered correctly (02 02 68 69 03 64 6F 67; max 255 words). Added: each word is also capped at 255 bytes.
- 2026-10-03 [s2 prereq 3/6] UTF-8, characters vs bytes: code points, variable-length UTF-8 (1–4 bytes), Java's length() counts UTF-16 units vs encoded byte length, always pass StandardCharsets.UTF_8, invalid sequences silently become U+FFFD; analogy: Morse code letters vs transmission time. Check question ("naïve €5" length vs bytes; prefix written from length()): asked, awaiting answer.
- 2026-10-28 [s2 prereq 4/6, reworked from ByteBuffer to FFM] Off-heap memory: Arena (confined/shared/auto), MemorySegment (bounds + lifetime checked, absolute offsets), ValueLayout (native order by default, withOrder, alignment and *_UNALIGNED), bulk MemorySegment.copy, asByteBuffer for FileChannel; example: fixed 20-byte GPS sample struct. Check question (aligned layout at offset 4; using a segment after its arena closes): asked, awaiting answer. Concept 3 check question also still open.
- 2026-10-02 S0 rundown: build flow (wrapper → settings → plugins → annotation processing), ApplicationContext startup (environment + property sources, bean definition index, eager server start, lazy beans), config precedence, environments (`test`), running and testing commands. Check question: asked, awaiting answer.

## Gates
### s2-codec: Binary record codec
- Stub files: storage/src/main/java/io/artemis/storage/RecordCodec.java (frame: CorruptRecordException.java, RecordCodecTest.java @Disabled)
- Rundown of what a codec is and why it's Core given 2026-10-02.
- Prerequisites: learner marked all 6 as new (2026-10-02). Teaching in order; 4/6 taught (4 reworked to FFM/MemorySegment).
- 2026-10-28 Learner added requirements: CPU-efficient, fully off-heap, native endianness. Claude recommended: explicit little-endian instead of native (format is persisted and shipped between nodes; LE == native on x86/ARM so no cost), and encoding into caller-owned off-heap memory (encodedSize / encode(record, MemorySegment, offset) / decode(MemorySegment, offset, length)). Awaiting learner's decision; learner edits the locked signatures.
- 2026-10-26 Learner asked for the codec's purpose and requirements. Explained: sole object⇄bytes boundary used by WAL, segments, Raft/snapshots; contract = self-contained byte[], exact round-trip, CorruptRecordException on invalid input; framing, op type and durability belong to C1/C3.
- Attempts: none yet

## Next up
- Gate s2-codec: teach the prerequisites the learner doesn't know, then the assessment. Then S3, then gate C1 (WAL).
- Learner: install VS Build Tools (Desktop development with C++) so `./gradlew :node:nativeCompile` works; open a new terminal so JAVA_HOME is picked up.
