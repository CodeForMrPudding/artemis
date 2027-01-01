package io.artemis.storage;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Writes, reads and openings of a shard with 768 dimensions, on a real disk (TST-005 P-1, P-2, P-5 to P-7). */
@Tag("performance")
class StoreBenchmark {

    private static final int DIMENSION = 768;
    private static final int SEGMENTS = 12;
    /** They fill a memtable nearly, so each flush gives one segment. */
    private static final int OF_SEGMENT = 15_000;
    private static final int BATCH = 50;
    private static final long SECOND = 1_000_000_000L;
    /** Reading it in {@code sum} keeps the compiler from leaving work out. */
    private static long seen;

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(orderOf(id), "key-" + id, DIMENSION, seed));
    }

    private static long orderOf(int id) {
        return id * 0x9E3779B97F4A7C15L;
    }

    private static StoreFixture fixture(Path directory, BackgroundThreads threads, BlockCache cache) {
        StoreFixture fixture = new StoreFixture(new SystemDisk(), threads, DIMENSION);
        fixture.directory = directory;
        fixture.logs.settings = LogSettings.DEFAULT;
        fixture.cache = cache;
        return fixture;
    }

    private static void begin(StoreFixture fixture) throws IOException {
        fixture.open();
        fixture.log.sync();
        fixture.log.startFileAt(fixture.replica.report().position() + 1);
        fixture.store.start();
    }

    /** Applies what the log has after the flushed position, a MiB at a time. Returns the last position. */
    private static long applyLog(ShardStore store, ShardLog log) throws IOException {
        while (true) {
            long first = store.position() + 1;
            List<LogEntry> some = log.read(first, 1 << 20);
            if (some.isEmpty()) {
                return first - 1;
            }
            store.apply(first, some.stream().map(StoreFixture::applied).toList());
        }
    }

    private static String micros(long[] nanos) {
        Arrays.sort(nanos);
        return String.format("%.1f us on average, %.1f at p50, %.1f at p95, %.1f at p99", average(nanos) / 1e3,
                at(nanos, 50) / 1e3, at(nanos, 95) / 1e3, at(nanos, 99) / 1e3);
    }

    private static double average(long[] nanos) {
        return Arrays.stream(nanos).average().orElseThrow();
    }

    private static long at(long[] sorted, int percent) {
        return sorted[sorted.length * percent / 100];
    }

    // ---- The log ----

    @Test
    void aGroupOfAMebibyteIsWrittenAndSynced(@TempDir Path directory) throws Exception {
        // TST-005 P-1, REQ-021 AC3: 5,000 puts per second come as 16 groups of 1 MiB
        try (BackgroundThreads threads = new BackgroundThreads(4); Arena cache = Arena.ofShared()) {
            StoreFixture fixture = fixture(directory, threads, new BlockCache(cache, threads, 16L << 20));
            fixture.create();
            begin(fixture);
            List<LogEntry> group = new ArrayList<>();
            long bytes = 0;
            while (bytes < 1 << 20) {
                LogEntry entry = put(group.size(), group.size());
                bytes += entry.body().byteSize();
                group.add(entry);
            }
            int groups = 500;
            long gap = group.size() * SECOND / 5_000;
            long[] nanos = new long[groups];
            long[] bare = new long[groups]; // What the disk needs for the same bytes, in turn with the log.
            try (FileChannel file = FileChannel.open(directory.resolve("bare"), StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE); Arena arena = Arena.ofConfined()) {
                ByteBuffer buffer = arena.allocate(1 << 20, 4_096).asByteBuffer();
                for (int i = 0; i < 64; i++) { // Each place was written before, as in a file of the log.
                    file.write(buffer.clear(), (long) i << 20);
                }
                file.force(true);
                long first = 1;
                long start = System.nanoTime();
                for (int i = 0; i < groups; i++) {
                    while (System.nanoTime() - start < i * gap) {
                        Thread.onSpinWait();
                    }
                    long before = System.nanoTime();
                    fixture.log.append(first, group, first - 1, true);
                    nanos[i] = System.nanoTime() - before;
                    first += group.size();
                    while (System.nanoTime() - start < i * gap + gap / 2) {
                        Thread.onSpinWait();
                    }
                    before = System.nanoTime();
                    file.write(buffer.clear(), (long) (i % 64) << 20);
                    file.force(false);
                    bare[i] = System.nanoTime() - before;
                }
                System.out.printf("P-1: %d groups of %d records, %d KiB each, %.0f puts per second: written and synced "
                                + "in %s%n", groups, group.size(), bytes >> 10,
                        groups * (double) group.size() * SECOND / (System.nanoTime() - start), micros(nanos));
            }
            System.out.println("P-1: the same bytes without the log, in turn: " + micros(bare));
            fixture.close();
            assertTrue(at(nanos, 95) <= 3_000_000, "p95, budget 3 ms");
        }
    }

    // ---- Applying and reading ----

    /** A shard with twelve segments of 15,000 records. */
    private static void load(StoreFixture fixture) throws IOException {
        fixture.create();
        begin(fixture);
        for (int id = 0; id < SEGMENTS * OF_SEGMENT; id += BATCH) {
            List<LogEntry> batch = new ArrayList<>();
            for (int i = id; i < id + BATCH; i++) {
                batch.add(put(i, i));
            }
            long first = fixture.store.position() + 1;
            fixture.log.append(first, batch, first - 1, false);
            fixture.store.apply(first, batch.stream().map(StoreFixture::applied).toList());
            if ((id + BATCH) % OF_SEGMENT == 0) {
                fixture.store.flush();
                fixture.log.notNeededBefore(first);
            }
        }
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            assertEquals(SEGMENTS, view.segments().size());
        }
        fixture.close();
    }

    private static void warm(StoreFixture fixture, boolean isAll) throws IOException {
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            for (ShardView.Rows rows : view.segments()) {
                for (BlockFileType type : isAll ? Segment.TYPES : List.of(BlockFileType.KEYS)) {
                    BlockReader reader = rows.reader(type);
                    for (int block = 0; block < reader.file().blocks(); block++) {
                        reader.release(reader.hold(block));
                    }
                }
            }
        }
    }

    /** Applies entries one at a time, or some together. Gives the time of each call, at most at the rate. */
    private static long[] apply(StoreFixture fixture, int count, int together, java.util.function.IntFunction<LogEntry> of)
            throws IOException {
        long[] nanos = new long[count / together];
        long start = System.nanoTime();
        for (int i = 0; i < nanos.length; i++) {
            List<LogEntry> entries = new ArrayList<>();
            for (int k = 0; k < together; k++) {
                entries.add(of.apply(i * together + k));
            }
            List<AppliedEntry> applied = entries.stream().map(StoreFixture::applied).toList();
            long first = fixture.store.position() + 1;
            fixture.log.append(first, entries, first - 1, false);
            while (System.nanoTime() - start < (long) i * together * SECOND / 5_000) {
                Thread.onSpinWait();
            }
            long before = System.nanoTime();
            fixture.store.apply(first, applied);
            nanos[i] = System.nanoTime() - before;
        }
        double perSecond = (double) count * SECOND / (System.nanoTime() - start);
        System.out.printf("P-2: %d puts at %.0f per second%n", count, perSecond);
        assertTrue(perSecond > 4_900, perSecond + " puts per second");
        return nanos;
    }

    private static long[] get(StoreFixture fixture, int count, java.util.function.IntUnaryOperator idOf) throws IOException {
        long[] nanos = new long[count];
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            for (int i = 0; i < count; i++) {
                int id = idOf.applyAsInt(i);
                java.lang.foreign.MemorySegment key = SegmentFixture.key("key-" + id);
                try (Arena arena = Arena.ofConfined()) {
                    long before = System.nanoTime();
                    RecordView found = view.get(orderOf(id), key, arena).orElseThrow();
                    nanos[i] = System.nanoTime() - before;
                    seen += found.entry().byteSize();
                }
            }
        }
        return nanos;
    }

    @Test
    void applyAndGetStayInTheirBudgets(@TempDir Path directory) throws Exception {
        // TST-005 P-2, P-5, REQ-021 AC3
        List<String> over = new ArrayList<>(); // All results are printed before one of them fails the test.
        try (BackgroundThreads threads = new BackgroundThreads(4)) {
            long start = System.nanoTime();
            try (Arena blocks = Arena.ofShared()) {
                load(fixture(directory, threads, new BlockCache(blocks, threads, 128L << 20)));
            }
            System.out.printf("P-2: %d segments with %d records were written in %.0f s%n", SEGMENTS,
                    SEGMENTS * OF_SEGMENT, (System.nanoTime() - start) / 1e9);
            int all = SEGMENTS * OF_SEGMENT;
            try (Arena blocks = Arena.ofShared()) { // `keys` and some thousand other blocks.
                StoreFixture fixture = fixture(directory, threads, new BlockCache(blocks, threads, 512L << 20));
                begin(fixture);
                warm(fixture, false);
                apply(fixture, 10_000, 1, i -> put(all + i, i)); // For the compiler.
                long[] fresh = apply(fixture, 50_000, 1, i -> put(all + 10_000 + i, i));
                System.out.printf("P-2: apply of a new key, `keys` in the cache, with %d segments at the end: %s%n",
                        segments(fixture), micros(fresh));
                within(over, at(fresh, 95), 20_000, "apply of a new key at p95, budget 20 us");
                Random random = new Random(5);
                int[] some = random.ints(2_000, 0, all).toArray();
                get(fixture, 20_000, i -> some[i % some.length]);
                long misses = misses(fixture);
                long[] cached = get(fixture, 100_000, i -> some[i * 7 % some.length]);
                System.out.println("P-5: get from the cache: " + micros(cached) + ", " + (misses(fixture) - misses)
                        + " blocks from the disk");
                within(over, at(cached, 95), 50_000, "get from the cache at p95, budget 50 us");
                fixture.close();
            }
            try (Arena blocks = Arena.ofShared()) { // Nearly nothing stays in the cache.
                StoreFixture fixture = fixture(directory, threads, new BlockCache(blocks, threads, 8L << 20));
                begin(fixture);
                applyLog(fixture.store, fixture.log);
                fixture.store.flush();
                Random random = new Random(6);
                get(fixture, 5_000, i -> random.nextInt(all));
                long misses = misses(fixture);
                long[] cold = get(fixture, 20_000, i -> random.nextInt(all));
                System.out.printf("P-5: get past the cache: %s, %.1f blocks from the disk each%n", micros(cold),
                        (misses(fixture) - misses) / (double) cold.length);
                within(over, at(cold, 95), 1_000_000, "get past the cache at p95, budget 1 ms");
                misses = misses(fixture);
                int together = 10;
                long[] replaced = apply(fixture, 50_000, together, i -> put(random.nextInt(all), -i));
                System.out.printf("P-2: apply of replacements, %d at a time, `keys` from the disk, with %d segments "
                                + "at the end: %.1f us each on average, %.1f blocks from the disk each%n", together,
                        segments(fixture),
                        average(replaced) / 1e3 / together, (misses(fixture) - misses) / 50_000.0);
                within(over, average(replaced) / together, 150_000, "apply of a replacement on average, budget 150 us");
                fixture.close();
            }
        }
        assertEquals(List.of(), over);
    }

    private static void within(List<String> over, double nanos, long budget, String what) {
        if (nanos > budget) {
            over.add(String.format("%.1f us for %s", nanos / 1e3, what));
        }
    }

    private static int segments(StoreFixture fixture) throws IOException {
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            return view.segments().size();
        }
    }

    private static long misses(StoreFixture fixture) {
        return Segment.TYPES.stream().mapToLong(fixture.cache::misses).sum();
    }

    @Test
    void aCachedBlockIsFoundAndHeldQuickly(@TempDir Path directory) throws Exception {
        // TST-005 P-5
        try (BackgroundThreads threads = new BackgroundThreads(1); Arena blocks = Arena.ofShared()) {
            StoreFixture fixture = fixture(directory, threads, new BlockCache(blocks, threads, 256L << 20));
            fixture.create();
            begin(fixture);
            List<LogEntry> entries = new ArrayList<>();
            for (int i = 0; i < 20_000; i++) {
                entries.add(put(i, i));
            }
            fixture.store.apply(1, entries.stream().map(StoreFixture::applied).toList());
            fixture.store.flush();
            warm(fixture, true);
            try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
                ShardView.Rows rows = view.segments().getFirst();
                BlockReader reader = rows.reader(BlockFileType.VECTORS);
                int count = reader.file().blocks();
                int[] order = new Random(7).ints(1 << 16, 0, count).toArray();
                double best = Double.MAX_VALUE;
                double sum = 0;
                int rounds = 50;
                for (int round = -50; round < rounds; round++) {
                    long before = System.nanoTime();
                    for (int block : order) {
                        int place = reader.hold(block);
                        seen += place;
                        reader.release(place);
                    }
                    double each = (System.nanoTime() - before) / (double) order.length;
                    if (round >= 0) {
                        sum += each;
                        best = Math.min(best, each);
                    }
                }
                System.out.printf("P-5: finding, holding and releasing one of %d cached blocks: %.1f ns on average, "
                        + "%.1f in the best round%n", count, sum / rounds, best);
                assertTrue(sum / rounds <= 50, "budget 50 ns");
            }
            fixture.close();
        }
    }

    // ---- Opening ----

    /** A replica whose log has this many bytes of entries that no segment has. Returns the last position. */
    private static long fillLog(ShardLog log, long bytes) throws IOException {
        long first = 1;
        for (long written = 0; written < bytes; ) {
            List<LogEntry> batch = new ArrayList<>();
            for (int i = 0; i < 300; i++) {
                LogEntry entry = put((int) first + i, first + i);
                written += entry.body().byteSize();
                batch.add(entry);
            }
            log.append(first, batch, first - 1, false);
            first += batch.size();
        }
        log.sync();
        return first - 1;
    }

    @Test
    void aShardOpensAlsoWithALongLog(@TempDir Path above) throws Exception {
        // TST-005 P-6, P-7, REQ-009 AC6
        try (BackgroundThreads threads = new BackgroundThreads(4)) {
            for (int mebibytes : new int[]{200, 1_024}) {
                Path directory = Files.createDirectory(above.resolve("of-" + mebibytes));
                long last;
                try (Arena blocks = Arena.ofShared()) {
                    StoreFixture fixture = fixture(directory, threads, new BlockCache(blocks, threads, 16L << 20));
                    fixture.create();
                    begin(fixture);
                    last = fillLog(fixture.log, (long) mebibytes << 20);
                    fixture.close();
                }
                try (Arena blocks = Arena.ofShared()) {
                    StoreFixture fixture = fixture(directory, threads, new BlockCache(blocks, threads, 128L << 20));
                    long start = System.nanoTime();
                    begin(fixture);
                    long position = applyLog(fixture.store, fixture.log);
                    double seconds = (System.nanoTime() - start) / 1e9;
                    System.out.printf("P-%d: a shard with %d MiB of unflushed log, %d entries, was open after %.1f s%n",
                            mebibytes == 200 ? 6 : 7, mebibytes, last, seconds);
                    assertEquals(last, position);
                    assertEquals(last, fixture.store.usage().records());
                    assertTrue(seconds <= (mebibytes == 200 ? 10 : 60));
                    fixture.close();
                }
            }
        }
    }

    @Test
    void aNodeOpensAllItsShardsInTime(@TempDir Path above) throws Exception {
        // TST-005 P-7, REQ-009 AC6: 16 shards whose memtables were full, one after the other
        int shards = 16;
        long each = 60L << 20;
        long[] last = new long[shards];
        MemoryShares memory = new MemoryShares(1L << 30, 64L << 20, 128L << 20);
        for (boolean isFilled : new boolean[]{false, true}) {
            try (BackgroundThreads threads = new BackgroundThreads(4); Arena arena = Arena.ofShared()) {
                NodeFixture node = new NodeFixture(new SystemDisk(), threads);
                node.data = above.resolve("data");
                node.memory = memory;
                node.settings = Storage.Settings.DEFAULT;
                long start = System.nanoTime();
                node.storage = Storage.open(node.disk, threads, node.data, memory, arena, node.policy, node.settings,
                        NodeFixture.onFailure((id, cause) -> {
                        }), StorageMetrics.NONE);
                long records = 0;
                for (int shard = 0; shard < shards; shard++) {
                    ReplicaId id = new ReplicaId(shard, 1);
                    if (!isFilled) {
                        node.storage.createReplica(id, 77, DIMENSION, 0, -1, new byte[]{1});
                    }
                    Replica replica = node.storage.openReplica(id, false, ShardIndex.NONE);
                    replica.log().sync();
                    replica.log().startFileAt(replica.report().position() + 1);
                    if (isFilled) {
                        replica.store().start();
                        assertEquals(last[shard], applyLog(replica.store(), replica.log()));
                        records += replica.store().usage().records();
                    } else {
                        last[shard] = fillLog(replica.log(), each);
                    }
                }
                double seconds = (System.nanoTime() - start) / 1e9;
                if (isFilled) {
                    System.out.printf("P-7: %d shards with %d MiB of unflushed log each, %d records, were open after "
                            + "%.1f s%n", shards, each >> 20, records, seconds);
                    assertEquals(Arrays.stream(last).sum(), records);
                    assertTrue(seconds <= 60);
                }
                node.storage.close();
            }
        }
    }
}
