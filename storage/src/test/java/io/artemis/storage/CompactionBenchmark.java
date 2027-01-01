package io.artemis.storage;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Space that comes back, and writes that go on meanwhile, on a real disk with a shard of 1 GiB (TST-005 F-4, P-3). */
@Tag("performance")
class CompactionBenchmark {

    private static final int DIMENSION = 768;
    private static final int BATCH = 50;
    private static final int RECORDS = 330_000;
    private static final long SECOND = 1_000_000_000L;
    /** The check of the whole shard is due every 10 minutes. Here it comes sooner, and the result adds the rest. */
    private static final long CHECK = 2 * SECOND;

    /** Writes without keeping what was written. */
    private static void write(StoreFixture fixture, List<LogEntry> entries) throws IOException {
        long first = fixture.store.position() + 1;
        fixture.log.append(first, entries, first - 1, false);
        fixture.store.apply(first, entries.stream().map(StoreFixture::applied).toList());
        if (first % 10_000 < BATCH) {
            fixture.log.notNeededBefore(first);
        }
    }

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(orderOf(id), "key-" + id, DIMENSION, seed));
    }

    private static long orderOf(int id) {
        return id * 0x9E3779B97F4A7C15L;
    }

    private static void load(StoreFixture fixture) throws IOException {
        for (int id = 0; id < RECORDS; id += BATCH) {
            List<LogEntry> batch = new ArrayList<>();
            for (int i = id; i < id + BATCH; i++) {
                batch.add(put(i, i));
            }
            write(fixture, batch);
        }
        fixture.store.flush();
    }

    private static StoreFixture open(Path directory, BackgroundThreads threads, Arena cache) throws IOException {
        StoreFixture fixture = new StoreFixture(new SystemDisk(), threads, DIMENSION);
        fixture.directory = java.nio.file.Files.createDirectory(directory.resolve("replica"));
        fixture.logs.settings = LogSettings.DEFAULT;
        fixture.cache = new BlockCache(cache, threads, 128L << 20);
        CompactionQueue.Limits usual = CompactionQueue.Limits.DEFAULT;
        fixture.settings = fixture.settings.withCompaction(
                new CompactionQueue.Limits(usual.threads(), usual.bytesPerSecond(), CHECK));
        fixture.create();
        fixture.open();
        fixture.log.sync();
        fixture.log.startFileAt(1);
        fixture.store.start();
        return fixture;
    }

    /** Waits until the size on disk has not changed for two checks. Gives the seconds until its last change. */
    private static double settle(StoreFixture fixture) throws InterruptedException {
        long start = System.nanoTime();
        long changed = start;
        long before = fixture.store.diskBytes();
        while (System.nanoTime() - changed < 3 * CHECK) {
            Thread.sleep(20);
            long now = fixture.store.diskBytes();
            if (now != before) {
                before = now;
                changed = System.nanoTime();
            }
        }
        return (changed - start) / 1e9;
    }

    private void deleteHalf(StoreFixture fixture, String name, IntPredicate gone) throws Exception {
        settle(fixture);
        long full = fixture.store.diskBytes();
        List<LogEntry> batch = new ArrayList<>();
        for (int id = 0; id < RECORDS; id++) {
            if (gone.test(id)) {
                batch.add(StoreFixture.delete(orderOf(id), "key-" + id));
            }
            if (batch.size() == 500 || id == RECORDS - 1 && !batch.isEmpty()) {
                write(fixture, batch);
                batch = new ArrayList<>();
            }
        }
        fixture.store.flush();
        double seconds = settle(fixture);
        long left = fixture.store.diskBytes();
        System.out.printf("F-4 %s: %d MiB became %d MiB, %.0f%% less, after %.1f s. With the check every 10 minutes at "
                + "most 600 s more%n", name, full >> 20, left >> 20, 100.0 * (full - left) / full, seconds);
        assertEquals(RECORDS / 2, fixture.store.usage().records());
        assertTrue(left <= full * 0.6);
    }

    @Test
    void halfOfAShardIsDeletedEvenly(@TempDir Path directory) throws Exception {
        // TST-005 F-4, P-3, REQ-002 AC11
        try (BackgroundThreads threads = new BackgroundThreads(4); Arena cache = Arena.ofShared()) {
            StoreFixture fixture = open(directory, threads, cache);
            load(fixture);
            steadyPuts(fixture);
            deleteHalf(fixture, "spread evenly", id -> id % 2 == 0);
            fixture.close();
        }
    }

    @Test
    void halfOfAShardIsDeletedFromSomeSegments(@TempDir Path directory) throws Exception {
        // TST-005 F-4, REQ-002 AC11
        try (BackgroundThreads threads = new BackgroundThreads(4); Arena cache = Arena.ofShared()) {
            StoreFixture fixture = open(directory, threads, cache);
            load(fixture);
            deleteHalf(fixture, "from some segments", id -> id < RECORDS / 2);
            fixture.close();
        }
    }

    /** Replaces records at 5,000 in a second, one at a time, while flushes and compactions run. */
    private void steadyPuts(StoreFixture fixture) throws Exception {
        int puts = 100_000;
        long changes = manifestNumber(fixture);
        List<String> segments = segments(fixture);
        long[] nanos = new long[puts];
        long first = 0;
        List<List<AppliedEntry>> applied = List.of();
        long start = System.nanoTime();
        for (int i = 0; i < puts; i++) {
            if (i % 10 == 0) { // The log gets ten at a time, as from the queue of writes.
                List<LogEntry> batch = new ArrayList<>();
                for (int k = i; k < i + 10; k++) {
                    batch.add(put((int) (k * 7_919L % RECORDS), -k));
                }
                while (System.nanoTime() - start < i * 200_000L) {
                    Thread.onSpinWait();
                }
                first = fixture.store.position() + 1;
                fixture.log.append(first, batch, first - 1, false);
                applied = batch.stream().map(entry -> List.of(StoreFixture.applied(entry))).toList();
            }
            long before = System.nanoTime();
            fixture.store.apply(first + i % 10, applied.get(i % 10));
            nanos[i] = System.nanoTime() - before;
        }
        changes = manifestNumber(fixture) - changes;
        assertFalse(new java.util.HashSet<>(segments(fixture)).containsAll(segments), "no compaction ran");
        Arrays.sort(nanos);
        // Each flush or compaction holds up one put or few, so the slowest puts are their pauses and more.
        long pause = nanos[puts - 1 - (int) (changes / 100)];
        System.out.printf("P-3: %d puts in %.1f s with %d flushes and compactions; apply p50 %d us, p99 %d us, "
                        + "p99.99 %d us, most %.2f ms%n", puts, (System.nanoTime() - start) / 1e9, changes,
                nanos[puts / 2] / 1_000, nanos[puts * 99 / 100] / 1_000, nanos[(int) (puts * 0.9999)] / 1_000,
                nanos[puts - 1] / 1e6);
        assertTrue(pause <= 5_000_000, "a pause of " + pause / 1e6 + " ms, budget 5 ms");
    }

    private static List<String> segments(StoreFixture fixture) throws IOException {
        return fixture.disk.list(fixture.directory.resolve("segments"));
    }

    @Test
    void aFullMemtableIsFlushedInTwoSeconds(@TempDir Path directory) throws Exception {
        // TST-005 P-3: 15,400 records take nearly the 64 MiB of a memtable
        try (BackgroundThreads threads = new BackgroundThreads(4); Arena cache = Arena.ofShared()) {
            StoreFixture fixture = open(directory, threads, cache);
            long[] nanos = new long[5];
            long most = 0;
            for (int round = 0; round < nanos.length; round++) {
                for (int id = 0; id < 15_400; id += BATCH) {
                    List<LogEntry> batch = new ArrayList<>();
                    for (int i = id; i < id + BATCH; i++) {
                        batch.add(put(i + round * 15_400, i));
                    }
                    write(fixture, batch);
                }
                most = Math.max(most, fixture.store.memtableBytes());
                long start = System.nanoTime();
                fixture.store.flush();
                nanos[round] = System.nanoTime() - start;
            }
            Arrays.sort(nanos);
            System.out.printf("P-3: a memtable of %d MiB was flushed in %.0f ms at the median, %.0f ms at most%n",
                    most >> 20, nanos[2] / 1e6, nanos[4] / 1e6);
            assertEquals(64 << 20, most, 2 << 20);
            assertTrue(nanos[4] <= 2 * SECOND);
            fixture.close();
        }
    }

    private static long manifestNumber(StoreFixture fixture) throws IOException {
        return Manifest.decode(VersionedFile.read(fixture.disk, fixture.background,
                fixture.directory.resolve("manifest"), Manifest.KIND), fixture.directory).number();
    }
}
