package io.artemis.storage;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How long entries wait for the split of a shard of 8 GiB, on a real disk (TST-005 P-4). */
@Tag("performance")
class SplitBenchmark {

    private static final int DIMENSION = 768;
    private static final int BATCH = 50;
    private static final long THRESHOLD = 8L << 30;
    private static final int SPLITS = 100;

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(orderOf(id), "key-" + id, DIMENSION, seed));
    }

    private static long orderOf(int id) {
        return id * 0x9E3779B97F4A7C15L;
    }

    private static void write(StoreFixture fixture, List<LogEntry> entries, boolean sync) throws IOException {
        long first = fixture.store.position() + 1;
        fixture.log.append(first, entries, first - 1, sync);
        fixture.store.apply(first, entries.stream().map(StoreFixture::applied).toList());
        if (first % 10_000 < BATCH) {
            fixture.log.notNeededBefore(first);
        }
    }

    /** One supply for all, as on a node. Closed stores stay reachable until their next planned look at the clock. */
    private static final MemtableMemory MEMTABLES = new MemtableMemory(Arena.ofAuto(), 160L << 20);
    private static final LogMemory TAILS = new LogMemory(Arena.ofAuto(), 16L << 20);

    private static StoreFixture fixture(Path directory, BackgroundThreads threads, BlockCache cache) {
        StoreFixture fixture = new StoreFixture(new SystemDisk(), threads, DIMENSION);
        fixture.directory = directory;
        fixture.logs.settings = LogSettings.DEFAULT;
        fixture.cache = cache;
        fixture.memory = MEMTABLES;
        fixture.logs.memory = TAILS;
        return fixture;
    }

    /** Opens it, and applies what the log has after the flushed position. */
    private static void begin(StoreFixture fixture) throws IOException {
        fixture.open();
        fixture.log.sync();
        long last = fixture.replica.report().position();
        fixture.log.startFileAt(last + 1);
        fixture.store.start();
        if (fixture.store.position() < last) {
            long first = fixture.store.position() + 1;
            List<LogEntry> kept = LogFixture.readAll(fixture.log, first);
            fixture.store.apply(first, kept.stream().map(StoreFixture::applied).toList());
        }
    }

    /** A shard with the size at which it is split. One of 20 records was replaced since. */
    private static int load(Path directory, BackgroundThreads threads, BlockCache cache) throws IOException {
        StoreFixture fixture = fixture(directory, threads, cache);
        fixture.create();
        begin(fixture);
        int id = 0;
        while (fixture.store.usage().bytes() < THRESHOLD) {
            List<LogEntry> batch = new ArrayList<>();
            for (int i = id; i < id + BATCH; i++) {
                batch.add(i % 20 == 19 ? put(i / 2, -i) : put(i, i));
            }
            write(fixture, batch, false);
            id += BATCH;
        }
        fixture.store.flush();
        fixture.close();
        return id;
    }

    /** The same replica once more, with names of its own for the segments. */
    private static void copy(Path from, Path to) throws IOException {
        try (var paths = Files.walk(from)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path name = to.resolve(from.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(name);
                } else if (path.startsWith(from.resolve("segments"))) {
                    Files.createLink(name, path);
                } else {
                    Files.copy(path, name);
                }
            }
        }
    }

    @Test
    void aSplitHoldsEntriesUpForAMoment(@TempDir Path above) throws Exception {
        // TST-005 P-4, REQ-010 AC3
        try (BackgroundThreads threads = new BackgroundThreads(4); Arena memory = Arena.ofShared()) {
            Path full = above.resolve("full").resolve("1");
            Files.createDirectories(full);
            long start = System.nanoTime();
            int ids = load(full, threads, new BlockCache(memory, threads, 128L << 20));
            System.out.printf("P-4: a shard of 8 GiB with %d entries was written in %.0f s%n", ids,
                    (System.nanoTime() - start) / 1e9);
            long[] nanos = new long[SPLITS];
            long[] cold = new long[SPLITS];
            long from = 0;
            for (int n = 0; n < SPLITS; n++) {
                Path first = above.resolve("split-" + n).resolve("1");
                copy(full, first);
                try (Arena blocks = Arena.ofShared()) { // Nothing is in the cache, as after a start.
                    StoreFixture fixture = fixture(first, threads, new BlockCache(blocks, threads, 128L << 20));
                    begin(fixture);
                    List<LogEntry> more = new ArrayList<>();
                    for (int i = 0; i < 500; i++) {
                        more.add(put(i * 31 + n, n));
                    }
                    write(fixture, more, false);
                    if (n == 0) { // The others find nothing in the cache, as a follower that is told the point.
                        from = fixture.store.splitPoint().orElseThrow();
                    }
                    long records = fixture.store.usage().records();
                    fixture.store.flush(); // As `replication` does when the entry enters the log.
                    write(fixture, more.subList(0, 50), false); // Those come until it is applied.
                    LogEntry split = StoreFixture.split(from);
                    long position = fixture.store.position() + 1;
                    fixture.log.append(position, List.of(split), position - 1, true);
                    long before = System.nanoTime();
                    Replica second = fixture.store.split(position, StoreFixture.applied(split), from,
                            new SecondReplica(100 + n, 1, new byte[]{1}, new byte[]{2}, ShardIndex.NONE));
                    nanos[n] = System.nanoTime() - before;
                    second.log().sync();
                    second.log().startFileAt(position + 1);
                    second.store().start();
                    cold[n] = System.nanoTime() - before;
                    assertEquals(records, fixture.store.usage().records() + second.store().usage().records());
                    long half = second.store().usage().bytes();
                    assertEquals(THRESHOLD / 2, half, THRESHOLD / 100);
                    second.store().close();
                    second.log().close();
                    fixture.close();
                }
                Trash trash = new Trash(new SystemDisk(), new ManualBackground(), above.resolve("trash"));
                trash.deleteTree(first.getParent());
                trash.deleteTree(above.resolve(Long.toString(100 + n)));
            }
            Arrays.sort(nanos);
            Arrays.sort(cold);
            System.out.printf("P-4: %d splits held entries up for %.0f ms at p50, %.0f ms at p99, %.0f ms at most; "
                            + "the second shard was ready after %.0f ms at p99%n", SPLITS, nanos[SPLITS / 2] / 1e6,
                    nanos[SPLITS * 99 / 100 - 1] / 1e6, nanos[SPLITS - 1] / 1e6, cold[SPLITS * 99 / 100 - 1] / 1e6);
            assertTrue(nanos[SPLITS * 99 / 100 - 1] <= 500_000_000L);
        }
    }
}
