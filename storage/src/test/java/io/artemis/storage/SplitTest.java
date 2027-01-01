package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Splits of a shard (TST-005 U-19, C-12 to C-14, M-7, and the parts of U-27, I-1 and I-3 for them). */
class SplitTest {

    private static final long SEED = 20261231L;
    private static final long MIDDLE = 50;
    private static final int THREADS = 4;

    /** Keys with the orders 0 to 99, so half of them lie on each side of {@link #MIDDLE}. */
    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(id % 100, "key-" + id, 3, seed));
    }

    private static LogEntry delete(int id) {
        return StoreFixture.delete(id % 100, "key-" + id);
    }

    /** Some entries in three segments and a memtable, with rows that are gone. */
    private static StoreFixture written() throws IOException {
        StoreFixture fixture = StoreFixture.inMemory(3).start();
        write(fixture);
        return fixture;
    }

    private static void write(StoreFixture fixture) throws IOException {
        for (int round = 0; round < 3; round++) {
            List<LogEntry> entries = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                entries.add(put(i * 7 + round, round * 100 + i));
            }
            entries.add(delete(round * 7));
            fixture.write(true, entries);
            fixture.store.flush();
        }
        fixture.write(true, List.of(put(7, 900), put(91, 901), delete(14), delete(8), put(50, 902), put(49, 903)));
    }

    private static StoreFixture half(StoreFixture fixture) {
        return fixture.secondHalf(MIDDLE, -1L, fixture.store.position());
    }

    // ---- Both halves ----

    @Test
    void eachHalfKeepsItsRecordsAndCounts() throws Exception {
        // TST-005 U-19, REQ-002 AC3, REQ-010 AC3
        StoreFixture lower = written();
        ShardStore.Usage all = lower.store.usage();
        ShardView before = lower.store.view(Long.MAX_VALUE);
        lower.write(true, List.of(StoreFixture.split(MIDDLE)));
        long position = lower.store.position();
        assertEquals(position, lower.store.flushedPosition());
        assertNull(lower.difference());

        StoreFixture upper = half(lower);
        assertEquals(ReplicaReport.State.INTACT, lower.second.report().state());
        assertEquals(position, lower.second.report().position());
        assertArrayEquals(new byte[]{2}, lower.second.log().readState());
        upper.goOnWith(lower.second);
        assertEquals(position, upper.store.position());
        assertNull(upper.difference());
        assertEquals(all, new ShardStore.Usage(lower.store.usage().records() + upper.store.usage().records(),
                lower.store.usage().bytes() + upper.store.usage().bytes()));
        assertTrue(lower.store.usage().records() > 30 && upper.store.usage().records() > 30);

        // A view from before shows the whole shard.
        StoreFixture whole = lower.on(new ModelDisk());
        whole.high = -1L;
        assertNull(StoreFixture.difference(whole.modelAt(position - 1), before));
        before.close();

        // Each half takes writes of its own, also for records in files that both have.
        for (StoreFixture half : List.of(lower, upper)) {
            half.write(true, List.of(put(21, 1), delete(28), put(63, 2), delete(70), put(7, 3), put(98, 4)));
            assertNull(half.difference());
            half.store.flush();
            assertNull(half.difference());
            half.close();
        }
        for (StoreFixture half : List.of(lower, upper)) {
            StoreFixture after = half.on(lower.model().afterPowerLoss(new BitSet())).start();
            assertNull(after.difference());
            after.close();
        }
        assertEquals(0, lower.model().openFiles());
    }

    @Test
    void oneHalfDeletesItsFilesAndTheOtherReadsThem() throws Exception {
        // TST-005 U-19: the rows of the other half are waste, and compaction takes them away
        for (boolean lowerStays : new boolean[]{true, false}) {
            StoreFixture lower = StoreFixture.inMemory(3).compacting();
            lower.start();
            write(lower);
            lower.write(true, List.of(StoreFixture.split(MIDDLE)));
            StoreFixture upper = half(lower);
            upper.goOnWith(lower.second);
            StoreFixture stays = lowerStays ? lower : upper;
            StoreFixture goes = lowerStays ? upper : lower;
            List<String> before = lower.disk.list(goes.directory.resolve("segments"));
            stays.store.close(); // So only the other one is compacted.
            lower.clock().run();
            List<String> now = lower.disk.list(goes.directory.resolve("segments"));
            assertTrue(now.stream().noneMatch(before::contains), before + " became " + now);
            assertEquals(goes.store.usage().bytes(), rawBytes(goes), "nothing of the other half is left");
            assertNull(goes.difference());
            stays.log.close();
            stays.start();
            assertNull(stays.difference());
            lower.clock().run();
            assertNull(stays.difference());
            assertNull(goes.difference());
            lower.close();
            upper.close();
        }
    }

    /** The bytes of all rows, whether they count or not. */
    private static long rawBytes(StoreFixture fixture) throws IOException {
        long bytes = 0;
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            for (StoreParts.Part part : view.parts().segments) {
                bytes += new SegmentReader(part.segment(), Long.MAX_VALUE).sizeOfRows(0, part.segment().rows());
            }
        }
        return bytes;
    }

    @Test
    void bothHalvesShareOneCopyOfABlock() throws Exception {
        // TST-005 U-27: both halves after a split
        StoreFixture lower = written();
        lower.store.flush();
        lower.write(true, List.of(StoreFixture.split(MIDDLE)));
        StoreFixture upper = half(lower);
        upper.goOnWith(lower.second);
        assertNull(lower.difference());
        long misses = lower.cache.misses(BlockFileType.RECORDS);
        long used = lower.cache.usedBytes();
        assertNull(upper.difference()); // Each file here has one block, with rows of both halves.
        assertEquals(misses, lower.cache.misses(BlockFileType.RECORDS));
        assertEquals(used, lower.cache.usedBytes());
        lower.close();
        assertNull(upper.difference());
        assertEquals(misses, upper.cache.misses(BlockFileType.RECORDS), "the blocks stay while one half uses them");
        upper.close();
    }

    @Test
    void aSplitWhileACompactionRunsKeepsBothRanges() throws Exception {
        // TST-005 U-19, I-3: the compaction read the old range, and ends after the split
        StoreFixture lower = StoreFixture.inMemory(3).compacting();
        lower.start();
        for (int round = 0; round < 4; round++) {
            List<LogEntry> entries = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                entries.add(put(i * 7 + round, round * 100 + i));
            }
            lower.write(true, entries);
            lower.store.flush();
        }
        boolean[] done = {false};
        boolean[] looked = {false, false}; // Whether it looks now, and whether the new segment was seen.
        lower.model().failNext(1, (op, path) -> {
            if (done[0] && !looked[0]) {
                looked[0] = true; // Its own reads come here too.
                looked[1] |= endsBelowTheMiddle(lower);
                looked[0] = false;
            }
            if (!done[0] && op == ModelDisk.Op.SYNC && path.startsWith(StoreFixture.SEGMENTS.resolve("5"))) {
                done[0] = true;
                try {
                    lower.write(true, List.of(delete(7), put(14, 5), delete(63), StoreFixture.split(MIDDLE),
                            put(21, 6), delete(28), put(77, 7)));
                    assertNull(lower.difference());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return false;
        });
        lower.clock().run();
        assertTrue(done[0] && looked[1]);
        assertNull(lower.difference());
        assertFalse(lower.disk.list(StoreFixture.SEGMENTS).contains("1"), "the compaction took effect");
        StoreFixture upper = lower.secondHalf(MIDDLE, -1L, lower.second.store().position());
        upper.goOnWith(lower.second);
        assertNull(upper.difference());
        upper.close();
        lower.close();
        StoreFixture after = lower.on(lower.model().afterPowerLoss(new BitSet())).start();
        assertNull(after.difference());
        after.close();
    }

    /** Checks the range of segment 5, if the store has it. The next split and the next compaction count by it. */
    private static boolean endsBelowTheMiddle(StoreFixture lower) {
        try (ShardView view = lower.store.view(Long.MAX_VALUE)) {
            for (StoreParts.Part part : view.parts().segments) {
                if (part.number() == 5) {
                    long end = new SegmentReader(part.segment(), Long.MAX_VALUE).firstFrom(MIDDLE);
                    assertTrue(end < part.segment().rows());
                    assertEquals(end, part.endRow());
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void wrongSplitsAreRefused() throws Exception {
        // TST-005 U-19, DES-005 Split: each half has a range, and the position is the next one
        StoreFixture fixture = StoreFixture.inMemory(3, 10, 90).start();
        fixture.write(true, List.of(put(20, 1), put(80, 2)));
        SecondReplica second = new SecondReplica(8, 1, new byte[0], new byte[0], ShardIndex.NONE);
        AppliedEntry entry = AppliedEntry.nothing(1, 8);
        for (long from : new long[]{0, 10, 91, -1}) {
            assertThrows(IllegalArgumentException.class, () -> fixture.store.split(3, entry, from, second), "" + from);
        }
        assertThrows(IllegalArgumentException.class, () -> fixture.store.split(2, entry, 50, second));
        assertThrows(IllegalArgumentException.class, () -> fixture.store.split(4, entry, 50, second));
        assertNull(fixture.difference());
        assertFalse(fixture.disk.exists(StoreFixture.SECOND_REPLICA));
        fixture.close();
    }

    @Test
    void theLogIsOnDiskBeforeTheManifestOfASplit() throws Exception {
        // DES-005 Flush step 3, REQ-009 AC2: the caller did not sync the entry, and the flush had nothing to do
        StoreFixture lower = StoreFixture.inMemory(3);
        lower.logs.policy = SyncPolicy.every(java.time.Duration.ofMillis(900));
        lower.start();
        lower.write(true, List.of(put(1, 1), put(60, 2)));
        lower.store.flush();
        lower.write(false, List.of(StoreFixture.split(MIDDLE)));
        StoreFixture after = lower.on(lower.model().afterPowerLoss(new BitSet())).start();
        assertEquals(3, after.store.position());
        assertNull(after.difference());
        after.close();
    }

    @Test
    void readersSeeEachRecordInItsHalfWhileAShardIsSplit() throws Exception {
        // TST-005 U-24, REQ-010 AC3: entry p writes key p mod 500 with the value p, in both halves after the split
        int keys = 500;
        long from = Long.MIN_VALUE;
        long reads = 0;
        for (int round = 0; round < 6; round++) {
            long split = 3_000 + round * 307;
            AtomicLong read = new AtomicLong();
            AtomicBoolean done = new AtomicBoolean();
            AtomicReference<Throwable> wrong = new AtomicReference<>();
            AtomicReference<ShardStore> second = new AtomicReference<>();
            try (BackgroundThreads background = new BackgroundThreads(2)) {
                StoreFixture lower = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), background, 3)
                        .compacting();
                lower.create();
                lower.start();
                List<Thread> readers = new ArrayList<>();
                for (int n = 0; n < 4; n++) {
                    Random random = new Random(SEED + n);
                    readers.add(Thread.ofPlatform().start(() -> {
                        try {
                            while (!done.get()) {
                                ShardStore upper = random.nextBoolean() ? second.get() : null;
                                try (ShardView view = (upper != null ? upper : lower.store)
                                        .view(java.time.Duration.ofSeconds(30))) {
                                    for (int i = 0; i < 40; i++) {
                                        check(view, upper != null, split, from, random.nextInt(keys), keys);
                                        read.incrementAndGet();
                                    }
                                }
                            }
                        } catch (Throwable e) {
                            wrong.compareAndSet(null, e);
                        }
                    }));
                }
                StoreFixture upper = null;
                while (lower.store.position() < 2 * split && wrong.get() == null) {
                    long position = lower.store.position();
                    List<LogEntry> batch = new ArrayList<>();
                    for (long p = position + 1; p <= position + 7; p++) {
                        batch.add(p == split ? StoreFixture.split(from) : StoreFixture.record(SegmentFixture.put(
                                (p % keys) * 0x9E3779B97F4A7C15L, "key-" + p % keys, 3, p)));
                    }
                    lower.write(false, batch);
                    if (upper != null) {
                        upper.write(false, batch);
                    } else if (lower.second != null) {
                        upper = lower.secondHalf(from, -1L, split);
                        upper.goOnWith(lower.second);
                        if (lower.entries.size() > split) {
                            upper.write(false, List.copyOf(lower.entries.subList((int) split, lower.entries.size())));
                        }
                        second.set(upper.store);
                    }
                    if (position % 50 < 7) {
                        (upper != null && position % 100 < 50 ? upper : lower).store.flush();
                    }
                }
                done.set(true);
                for (Thread reader : readers) {
                    reader.join();
                }
                if (wrong.get() != null) {
                    throw new AssertionError("round " + round, wrong.get());
                }
                assertNull(lower.difference());
                assertNull(upper.difference());
                lower.close();
                upper.close();
            }
            reads += read.get();
        }
        System.out.println("U-24: " + reads + " records read while six shards were split");
        assertTrue(reads > 10_000);
    }

    private static void check(ShardView view, boolean isUpper, long split, long from, long id, int keys)
            throws IOException {
        long order = id * 0x9E3779B97F4A7C15L;
        long newest = view.position() - Math.floorMod(view.position() - id, keys);
        if (newest == split) {
            newest -= keys; // That entry was the split.
        }
        boolean goesUp = Long.compareUnsigned(order, from) >= 0;
        boolean isHere = newest > 0 && (isUpper ? goesUp : !goesUp || view.position() < split);
        var found = view.get(order, SegmentFixture.key("key-" + id), (size, alignment) ->
                MemorySegment.ofArray(new long[(int) size / 8 + 1]).asSlice(0, size));
        assertEquals(isHere, found.isPresent(), () -> "key " + id + " at " + view.position() + ", split " + split);
        if (isHere) {
            RecordView wanted = SegmentFixture.put(order, "key-" + id, 3, newest);
            for (int c = 0; c < 3; c++) {
                assertEquals(wanted.component(c), found.get().component(c));
            }
        }
    }

    // ---- The point ----

    private static long bytesFrom(StoreFixture.Model model, long from) {
        return model.records.entrySet().stream().filter(r -> Long.compareUnsigned(r.getKey().order(), from) >= 0)
                .mapToLong(r -> r.getValue().size()).sum();
    }

    @Test
    void theSplitPointHalvesTheBytes() throws Exception {
        // TST-005 U-19: against every possible point of a plain map, for spread, close and very uneven orders
        Random random = new Random(SEED);
        for (int n = 0; n < 60; n++) {
            long low = n % 3 == 0 ? 0 : random.nextLong() >>> random.nextInt(64);
            long high = n % 3 == 0 ? -1L : low + (random.nextLong() >>> 1 + random.nextInt(60));
            StoreFixture fixture = StoreFixture.inMemory(3, low, high).start();
            for (int i = random.nextInt(60); i >= 0; i--) {
                long order = switch (n % 4) {
                    case 0 -> random.nextLong();
                    case 1 -> low + random.nextInt(5);
                    case 2 -> high - random.nextInt(3);
                    default -> low + (random.nextLong() >>> 1 + random.nextInt(63));
                };
                fixture.write(false, List.of(StoreFixture.record(SegmentFixture.put(order, "key-" + random.nextInt(40),
                        3, random.nextLong()))));
                if (i % 20 == 7) {
                    fixture.store.flush();
                }
            }
            StoreFixture.Model model = fixture.modelAt(fixture.store.position());
            long total = model.bytes();
            TreeMap<Long, Long> byOrder = new TreeMap<>(Long::compareUnsigned);
            model.records.forEach((name, record) -> byOrder.merge(name.order(), record.size(), Long::sum));
            OptionalLong point = fixture.store.splitPoint();
            long largest = byOrder.values().stream().mapToLong(size -> size).max().orElse(0);
            assertEquals(total > 0 && 2 * largest <= total, point.isPresent(), "case " + n + ", " + byOrder);
            if (point.isPresent()) {
                long from = point.getAsLong();
                assertTrue(Long.compareUnsigned(from, low) > 0 && Long.compareUnsigned(from, high) <= 0);
                long best = Long.MAX_VALUE;
                for (long order : byOrder.keySet()) {
                    best = Math.min(best, Math.abs(2 * bytesFrom(model, order) - total));
                }
                assertEquals(best, Math.abs(2 * bytesFrom(model, from) - total), "case " + n);
            }
            fixture.close();
        }
    }

    @Test
    void oneLargeKeyHasNoSplitPoint() throws Exception {
        // TST-005 U-19, DES-005 Operations
        StoreFixture fixture = StoreFixture.inMemory(0).start();
        assertEquals(OptionalLong.empty(), fixture.store.splitPoint());
        fixture.write(StoreFixture.record(SegmentFixture.event(5, "large", 5_000)));
        assertEquals(OptionalLong.empty(), fixture.store.splitPoint());
        for (int i = 0; i < 10; i++) {
            fixture.write(StoreFixture.record(SegmentFixture.event(i, "small", 100)));
        }
        assertEquals(OptionalLong.empty(), fixture.store.splitPoint());
        fixture.close();
    }

    // ---- Crashes ----

    /** One run of the program up to a stop, and what may not be lost. */
    private static final class Run {
        StoreFixture lower;
        StoreFixture upper;
        long split = Long.MAX_VALUE;
        long lowerDurable;
        long upperDurable;

        void write(boolean first, LogEntry... entries) throws IOException {
            StoreFixture half = first ? lower : upper;
            half.write(true, List.of(entries));
            if (first) {
                lowerDurable = half.entries.size();
            } else {
                upperDurable = half.entries.size();
            }
        }
    }

    private static Run runTo(int stop, Mistake mistake) throws IOException {
        StoreFixture fixture = StoreFixture.inMemory(3);
        if (mistake != null) {
            fixture.with(mistake);
        }
        fixture.memory = MEMORY;
        fixture.start();
        fixture.write(true, List.of(put(1, 1), put(2, 2), put(60, 3), put(70, 4), put(49, 5), put(50, 6)));
        fixture.store.flush();
        fixture.write(true, List.of(put(3, 7), put(80, 8)));
        fixture.store.flush();
        Run run = new Run();
        run.lower = fixture;
        run.lowerDurable = 8;
        fixture.model().stopBefore(fixture.model().steps().size() + stop);
        try {
            run.write(true, delete(2), put(60, 9), put(81, 10));
            run.split = 12;
            run.write(true, StoreFixture.split(MIDDLE), put(4, 11));
            run.upperDurable = 12;
            run.upper = fixture.secondHalf(MIDDLE, -1L, 12);
            run.upper.goOnWith(fixture.second);
            run.write(false, delete(70), put(99, 12));
            run.write(true, put(1, 13), delete(49));
            run.upper.store.flush();
            fixture.store.flush();
            run.write(false, put(98, 14));
        } catch (ModelDisk.Stopped e) {
            // The program ends here.
        } catch (IOException | RuntimeException e) {
            if (!fixture.model().isStopped()) {
                throw e;
            }
        }
        fixture.store.close();
        if (fixture.second != null) {
            fixture.second.store().close();
        }
        return run;
    }

    private static final MemtableMemory MEMORY = new MemtableMemory(java.lang.foreign.Arena.ofAuto(), 160L << 20);

    /** Null when both halves are right on this disk. */
    private static String check(Run run, ModelDisk disk) throws IOException {
        StoreFixture lower = run.lower.on(disk);
        lower.high = -1L;
        lower.cache = SegmentFixture.cache(lower.background, 16);
        lower.start();
        long position = lower.store.position();
        if (position < run.lowerDurable) {
            return run.lowerDurable + " entries were durable in the first shard, " + position + " are there";
        }
        lower.entries.subList((int) position, lower.entries.size()).clear();
        String wrong = lower.difference();
        if (wrong != null) {
            return "first shard: " + wrong;
        }
        boolean there = disk.exists(StoreFixture.SECOND_REPLICA);
        if (position < run.split) {
            lower.close();
            return there ? "the entry of the split is gone, and its second replica is there" : null;
        }
        if (!there) {
            return "the second replica is missing";
        }
        if (disk.exists(StoreFixture.SECOND_REPLICA.resolveSibling("1.tmp"))) {
            return "the unfinished directory is still there";
        }
        StoreFixture upper = (run.upper != null ? run.upper : run.lower).on(disk);
        StoreFixture second = lower.secondHalf(MIDDLE, -1L, run.split);
        second.entries.clear();
        second.entries.addAll(upper.entries);
        if (run.upper == null) {
            second.entries.subList((int) run.split, second.entries.size()).clear();
        }
        if (lower.second != null) {
            second.goOnWith(lower.second);
        } else {
            second.start();
        }
        if (second.store.position() < run.upperDurable) {
            return run.upperDurable + " entries were durable in the second shard, " + second.store.position() + " are there";
        }
        second.entries.subList((int) second.store.position(), second.entries.size()).clear();
        wrong = second.difference();
        if (wrong != null) {
            return "second shard: " + wrong;
        }
        // Both go on, and hold what they got.
        for (StoreFixture half : List.of(lower, second)) {
            half.write(true, List.of(put(1, 50), put(51, 51), delete(60), delete(3)));
            half.store.flush();
            half.close();
        }
        for (StoreFixture half : List.of(lower, second)) {
            StoreFixture again = half.on(disk.afterPowerLoss(new BitSet())).start();
            wrong = again.store.position() == half.entries.size() ? again.difference() : "entries are missing";
            again.close();
            if (wrong != null) {
                return "after going on: " + wrong;
            }
        }
        return null;
    }

    /** Tries every stop, on four threads, and gives a failure or null. */
    private static String crash(Mistake mistake, long[] counts) throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(THREADS)) {
            List<Callable<String>> parts = new ArrayList<>();
            List<long[]> each = new ArrayList<>();
            for (int first = 1; first <= THREADS; first++) {
                int from = first;
                long[] own = new long[2];
                each.add(own);
                parts.add(() -> crash(mistake, from, own));
            }
            String failure = null;
            for (Future<String> part : threads.invokeAll(parts)) {
                failure = failure == null ? part.get() : failure;
            }
            counts[0] = each.stream().mapToLong(own -> own[0]).max().orElseThrow();
            counts[1] = each.stream().mapToLong(own -> own[1]).sum();
            return failure;
        }
    }

    private static String crash(Mistake mistake, int first, long[] counts) throws IOException {
        for (int stop = first; ; stop += THREADS) {
            Run run = runTo(stop, mistake);
            ModelDisk disk = run.lower.model();
            List<ModelDisk> disks = new ArrayList<>();
            Random random = new Random(SEED + stop);
            for (BitSet kept : ModelDisk.combinations(disk.openChoices(), 60, random)) {
                disks.add(disk.afterPowerLoss(kept));
            }
            disks.add(disk.afterKill());
            for (ModelDisk left : disks) {
                counts[1]++;
                String wrong;
                try {
                    wrong = check(run, left);
                } catch (AssertionError e) {
                    wrong = e.toString();
                }
                if (wrong != null) {
                    return "stop " + stop + ", disk " + disks.indexOf(left) + " of seed " + SEED + ": " + wrong;
                }
            }
            counts[0] = stop;
            if (!disk.isStopped()) {
                return null;
            }
        }
    }

    @Test
    void aStopAtAnyStepOfASplitLeavesBothShardsOrOne() throws Exception {
        // TST-005 C-12 to C-14, REQ-009 AC1, AC2, REQ-010 AC3
        long[] counts = new long[2];
        assertNull(crash(null, counts));
        System.out.println("split simulator: " + counts[0] + " stops, " + counts[1] + " disks");
        assertTrue(counts[0] > 80);
    }

    @Test
    void aDirectoryRenamedBeforeItsSyncIsFound() throws Exception {
        // TST-005 M-7
        assertNotNull(crash(Mistake.SPLIT_RENAMED_BEFORE_SYNC, new long[2]));
    }

    // ---- Failures ----

    @Test
    void eachOperationOfASplitFailsOnce() throws Exception {
        // TST-005 I-1, DES-005 Failure handling: what nothing depends on is tried again, an unknown name ends the log
        for (int times : new int[]{1, 3}) {
            eachFails(times);
        }
    }

    private static void eachFails(int times) throws IOException {
        int ended = 0;
        int operations = 0;
        for (int n = 1; ; n++) {
            StoreFixture lower = written();
            lower.store.flush();
            LogEntry entry = StoreFixture.split(MIDDLE);
            long position = lower.entries.size() + 1L;
            lower.entries.add(entry);
            lower.log.append(position, List.of(entry), position - 1, true);
            lower.log.sync();
            boolean[] on = {true};
            ModelDisk.Step[] failed = lower.failAt(n, times, on);
            boolean over = false;
            for (int attempt = 0; lower.store.position() < position && !over; attempt++) {
                try {
                    lower.applyAll(position, List.of(entry));
                } catch (LogFailed e) {
                    over = true;
                } catch (IOException e) {
                    assertTrue(attempt < times, e::toString);
                    assertNull(lower.difference(), "the entry had no effect");
                }
            }
            on[0] = false;
            if (failed[0] == null) {
                operations = n - 1;
                lower.close();
                break;
            }
            String what = "operation " + n + ", " + failed[0];
            if (over) {
                ended++;
                assertThrows(LogFailed.class, lower.log::sync, what);
                assertNull(lower.difference(), what);
                lower.store.close();
                assertThrows(LogFailed.class, lower.log::close, what);
            } else {
                assertNull(lower.difference(), what);
                lower.close();
                if (lower.second != null) {
                    lower.second.store().close();
                    lower.second.log().close();
                }
            }
            assertEquals(0, lower.model().openFiles(), what);
            for (ModelDisk disk : List.of(lower.model().afterKill(), lower.model().afterPowerLoss(new BitSet()))) {
                StoreFixture after = lower.on(disk);
                after.high = -1L;
                after.start();
                assertEquals(position, after.store.position(), what);
                assertNull(after.difference(), what);
                StoreFixture upper = half(after);
                if (after.second != null) {
                    upper.goOnWith(after.second);
                } else {
                    upper.start();
                }
                assertNull(upper.difference(), what);
                after.close();
                upper.close();
            }
        }
        System.out.println("I-1: each of " + operations + " operations of a split failed " + times + " times, " + ended + " ended the log");
        assertTrue(operations > 50 && ended >= 4, operations + ", " + ended);
    }

    @Test
    void memoryThatRunsOutAfterTheManifestEndsTheLog() throws Exception {
        // DES-005 Failure handling: readers would stay behind the manifest. A start goes on from it
        StoreFixture lower = written();
        lower.with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_SPLIT);
        lower.close();
        lower.start();
        long position = lower.entries.size() + 1L;
        assertThrows(LogFailed.class, () -> lower.write(true, List.of(StoreFixture.split(MIDDLE))));
        assertNull(lower.second);
        assertThrows(LogFailed.class, () -> lower.applyAll(position, List.of(StoreFixture.split(MIDDLE))));
        assertThrows(LogFailed.class, lower.log::sync);
        lower.store.close();
        assertThrows(LogFailed.class, lower.log::close);
        StoreFixture after = lower.on(lower.model().afterPowerLoss(new BitSet()));
        after.settings = StoreFixture.inMemory(3).settings;
        after.start();
        assertEquals(position, after.store.position());
        assertNull(after.difference());
        StoreFixture upper = half(after);
        upper.start();
        assertNull(upper.difference());
        after.close();
        upper.close();
    }

    @Test
    void aSecondReplicaThatIsThereStaysAsItIs() throws Exception {
        // DES-005 Split: the first replica was filled again, and applies the split once more
        StoreFixture lower = written();
        SentSnapshot old = SentSnapshot.of(lower, 1 << 20);
        LogEntry split = StoreFixture.split(MIDDLE);
        lower.write(true, List.of(split));
        StoreFixture upper = half(lower);
        upper.goOnWith(lower.second);
        upper.write(true, List.of(put(51, 77), delete(70)));
        List<LogEntry> since = List.copyOf(lower.entries);
        // The leader sends what it had before the split, and then the log.
        Replica empty = lower.replica.clear(77, 3, 0, -1L);
        lower.entries.clear();
        lower.high = -1L;
        lower.goOnWith(empty);
        SnapshotTarget target = old.write(lower.store, 1 << 20);
        lower.entries.addAll(old.entries());
        lower.goOnWith(target.finish());
        lower.second = lower.replica;
        lower.write(true, since.subList(old.entries().size(), since.size()));
        assertNull(lower.second, "its directory was there");
        assertNull(lower.difference());
        assertNull(upper.difference());
        upper.write(true, List.of(put(52, 78)));
        assertNull(upper.difference());
        lower.close();
        upper.close();
    }

    @Test
    void theIndexOfEachHalfHearsOfItsOwnStore() throws Exception {
        // TST-005 U-19, DES-005 Operations: the second replica is opened and not started
        List<String> told = new ArrayList<>();
        StoreFixture lower = StoreFixture.inMemory(3);
        lower.index = index("lower", told);
        lower.secondIndex = index("upper", told);
        lower.start();
        lower.write(true, List.of(put(1, 1), put(60, 2), StoreFixture.split(MIDDLE)));
        assertEquals(List.of("lower opened", "lower 1", "lower 2"), told, "the second one is not started");
        told.clear();
        StoreFixture upper = half(lower);
        upper.goOnWith(lower.second);
        upper.write(true, List.of(put(60, 3), put(1, 4)));
        lower.write(true, List.of(put(60, 3), put(1, 4)));
        upper.close();
        lower.close();
        assertEquals(List.of("upper opened", "upper 4", "lower 5", "upper closed", "lower closed"), told);
    }

    private static ShardIndex index(String name, List<String> told) {
        return new ShardIndex() {
            @Override
            public void opened(ShardView view) {
                told.add(name + " opened");
                view.close();
            }

            @Override
            public void applied(long position, RecordView added, MemorySegment goneKey) {
                told.add(name + " " + position);
            }

            @Override
            public void closed() {
                told.add(name + " closed");
            }
        };
    }
}
