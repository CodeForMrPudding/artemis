package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Applying entries, views and flushes of one shard (TST-005 U-13 to U-18, U-23 to U-28, I-2, I-8). */
class ShardStoreTest {

    private static final long SECOND = 1_000_000_000L;

    /** Five keys share each order, and some orders are above 2^63. */
    private static long orderOf(int id) {
        return (id / 5) * 0x9E3779B97F4A7C15L;
    }

    private static LogEntry random(Random random, int ids, int dimension) {
        int id = random.nextInt(ids);
        return switch (random.nextInt(10)) {
            case 0 -> StoreFixture.nothing(20);
            case 1, 2, 3 -> StoreFixture.delete(orderOf(id), "key-" + id);
            default -> StoreFixture.record(SegmentFixture.put(orderOf(id), "key-" + id, dimension, random.nextLong()));
        };
    }

    @Test
    void theStoreEqualsAMapThroughFlushesAndStarts() throws Exception {
        // TST-005 U-13, U-15, U-23, REQ-002 AC1 to AC3, REQ-003 AC1, AC2, REQ-001 AC10; compaction is part 4
        for (long seed = 1; seed <= 6; seed++) {
            Random random = new Random(seed);
            StoreFixture fixture = StoreFixture.inMemory(7).start();
            for (int round = 0; round < 60; round++) {
                List<LogEntry> batch = new ArrayList<>();
                for (int i = random.nextInt(30); i >= 0; i--) {
                    batch.add(random(random, 400, 7));
                }
                fixture.write(random.nextBoolean(), batch);
                if (random.nextInt(6) == 0) {
                    assertEquals(fixture.store.position(), fixture.store.flush());
                }
                fixture.clock().run();
                String what = "seed " + seed + ", round " + round;
                assertNull(fixture.difference(), what);
                if (random.nextInt(12) == 0) {
                    fixture.close();
                    assertEquals(0, fixture.model().openFiles());
                    assertEquals(0, fixture.memory.usedBytes());
                    fixture = fixture.on(fixture.model().afterKill()).start();
                    assertNull(fixture.difference(), what + " after a start");
                }
            }
            StoreFixture.Model model = fixture.modelAt(fixture.store.position());
            try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
                for (int id = 0; id < 420; id++) {
                    RecordView wanted = model.records.get(new StoreFixture.Name(orderOf(id), "key-" + id));
                    MemorySegment key = SegmentFixture.key("key-" + id);
                    Optional<RecordView> found = view.get(orderOf(id), key, Arena.ofAuto());
                    assertEquals(wanted == null, found.isEmpty());
                    assertTrue(wanted == null || SegmentFixture.same(wanted, found.get()));
                    assertEquals(wanted == null ? 0 : wanted.size(), fixture.store.storedSize(orderOf(id), key));
                }
            }
            for (long[] range : new long[][]{{0, -1}, {0, Long.MAX_VALUE}, {Long.MIN_VALUE, -1}, {5, 4}}) {
                long records = 0;
                long bytes = 0;
                for (var entry : model.records.entrySet()) {
                    if (Long.compareUnsigned(entry.getKey().order(), range[0]) >= 0
                            && Long.compareUnsigned(entry.getKey().order(), range[1]) <= 0) {
                        records++;
                        bytes += entry.getValue().size();
                    }
                }
                assertEquals(new ShardStore.Usage(records, bytes), fixture.store.usage(range[0], range[1]));
            }
            fixture.close();
        }
    }

    @Test
    void entriesAppliedTwiceChangeNothing() throws Exception {
        // TST-005 U-14, REQ-002 AC9
        StoreFixture fixture = StoreFixture.inMemory(3).start();
        Random random = new Random(3);
        List<LogEntry> batch = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            batch.add(random(random, 20, 3));
        }
        fixture.write(false, batch);
        ShardStore.Usage usage = fixture.store.usage();
        for (int first : new int[]{1, 20, 50}) {
            assertEquals(50, fixture.store.apply(first, batch.subList(first - 1, 50).stream()
                    .map(StoreFixture::applied).toList()));
            assertEquals(usage, fixture.store.usage());
            assertNull(fixture.difference());
        }
        assertThrows(IllegalArgumentException.class,
                () -> fixture.store.apply(52, List.of(AppliedEntry.nothing(1, 1))));
        fixture.close();
    }

    @Test
    void entriesOutsideTheRangeHaveNoEffect() throws Exception {
        // TST-005 U-16; before and after a split comes with part 4
        StoreFixture fixture = StoreFixture.inMemory(3, 100, -50L).start();
        for (long order : new long[]{0, 99, 100, 5_000, -50L, -49L, -1L}) {
            fixture.write(StoreFixture.record(SegmentFixture.put(order, "a", 3, order)),
                    StoreFixture.delete(order == 5_000 ? order : order + 1, "a"));
        }
        assertNull(fixture.difference());
        assertEquals(3, fixture.store.usage().records() + 1, "100 and -50, and 5,000 was deleted");
        fixture.store.flush();
        assertNull(fixture.difference());
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            assertTrue(view.get(99, SegmentFixture.key("a"), Arena.ofAuto()).isEmpty());
            assertTrue(view.get(100, SegmentFixture.key("a"), Arena.ofAuto()).isPresent());
        }
        // Applied twice: the same positions again, and the same entries under new positions.
        ShardStore.Usage usage = fixture.store.usage();
        List<LogEntry> all = List.copyOf(fixture.entries);
        fixture.store.apply(1, StoreFixture.applied(1, all));
        assertEquals(usage, fixture.store.usage());
        fixture.write(false, all);
        assertEquals(usage, fixture.store.usage());
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void entriesThatDoNotFitTheShardAreRefused() throws Exception {
        // TST-005 U-17, TST-013 I-2, REQ-002 AC1
        StoreFixture records = StoreFixture.inMemory(5).start();
        StoreFixture events = StoreFixture.inMemory(0).start();
        RecordView put = SegmentFixture.put(1, "a", 5, 1);
        RecordView event = SegmentFixture.event(1, "a", 10);
        MemorySegment delete = StoreFixture.delete(1, "a").body();
        records.store.check(put.entry());
        records.store.check(delete);
        events.store.check(event.entry());
        assertThrows(CorruptRecordException.class, () -> records.store.check(event.entry()));
        assertThrows(CorruptRecordException.class, () -> events.store.check(put.entry()));
        assertThrows(CorruptRecordException.class, () -> events.store.check(delete));
        assertThrows(CorruptRecordException.class,
                () -> records.store.check(SegmentFixture.put(1, "a", 6, 1).entry()));
        byte[] changed = put.entry().toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
        changed[1] = 9;
        assertThrows(CorruptRecordException.class, () -> records.store.check(MemorySegment.ofArray(changed)));
        records.close();
        events.close();
    }

    @Test
    void oldEventsDisappearFromViewsAndCounts() throws Exception {
        // TST-005 U-18, REQ-020 AC3
        for (boolean flushes : new boolean[]{true, false}) { // In segments, and all in memory.
            StoreFixture fixture = StoreFixture.inMemory(0).start();
            for (int i = 0; i < 100; i++) {
                fixture.write(StoreFixture.record(SegmentFixture.event(1_000 + i / 3, "event-" + i, i)));
                if (flushes && (i == 30 || i == 60)) {
                    fixture.store.flush();
                }
            }
            for (long low : new long[]{900, 1_005, 1_005, 1_002, 1_015, 1_030}) {
                try (ShardView before = fixture.store.view(Long.MAX_VALUE)) {
                    StoreFixture.Model then = fixture.modelAt(before.position());
                    fixture.write(StoreFixture.raiseLow(low));
                    assertNull(fixture.difference(), "low " + low);
                    assertNull(StoreFixture.difference(then, before), "an older view still shows them");
                }
            }
            assertEquals(10, fixture.store.usage().records(), "events 90 to 99");
            fixture.write(StoreFixture.record(SegmentFixture.event(1_029, "late", 5)));
            assertEquals(10, fixture.store.usage().records());
            fixture.store.flush();
            fixture.close();
            StoreFixture again = fixture.on(fixture.model().afterKill()).start();
            assertNull(again.difference());
            again.close();
        }
    }

    @Test
    void recordsComeBackBitForBitAndAreReplacedWhole() throws Exception {
        // TST-013 F-1, F-2, REQ-002 AC1, AC2, REQ-003 AC1, REQ-022 AC1
        StoreFixture fixture = StoreFixture.inMemory(4).start();
        VectorRecord first = new VectorRecord(Key.of("k"), Vector.of(1, -0f, Float.MIN_VALUE, 3.5f),
                Map.of("a", "1", "b", "é"), Optional.of(Payload.of(new byte[]{0, 1, -1})));
        VectorRecord second = new VectorRecord(Key.of("k"), Vector.of(4, 3, 2, 1), Map.of("c", "2"), Optional.empty());
        for (VectorRecord record : List.of(first, second)) {
            MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(RecordCodec.sizeOf(record))]);
            RecordCodec.encodePut(record, 42, entry, 0);
            fixture.write(StoreFixture.record(RecordCodec.open(entry, 0, entry.byteSize())));
            for (int i = 0; i < 2; i++) { // From memory, and then from a segment.
                try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
                    assertEquals(record, view.get(42, SegmentFixture.key("k"), Arena.ofAuto()).orElseThrow().toRecord());
                }
                fixture.store.flush();
            }
        }
        fixture.close();
    }

    // ---- Views, U-24 to U-26 ----

    @Test
    void anOpenViewKeepsItsPositionAndItsFiles() throws Exception {
        // TST-005 U-24, U-25, REQ-013 AC2, REQ-004 AC7
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        Random random = new Random(8);
        List<ShardView> views = new ArrayList<>();
        for (int round = 0; round < 40; round++) {
            views.add(fixture.store.view(Long.MAX_VALUE));
            List<LogEntry> batch = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                batch.add(random(random, 100, 5));
            }
            fixture.write(false, batch);
            if (round % 5 == 4) {
                fixture.store.flush();
            }
        }
        for (ShardView view : views) {
            assertNull(StoreFixture.difference(fixture.modelAt(view.position()), view));
        }
        assertTrue(fixture.memory.usedBytes() >= 8L * MemtableMemory.PIECE, "the views keep the old memtables");
        views.forEach(ShardView::close);
        assertEquals(0, fixture.memory.usedBytes(), "the newest memtable is empty");
        assertThrows(IllegalStateException.class, () -> views.getFirst().scan());
        ShardView last = fixture.store.view(Long.MAX_VALUE);
        fixture.close();
        assertNull(StoreFixture.difference(fixture.modelAt(last.position()), last));
        assertTrue(fixture.model().openFiles() > 0);
        last.close();
        assertEquals(0, fixture.model().openFiles());
    }

    @Test
    void aViewThatIsOldIsNamedOnce() throws Exception {
        // TST-005 U-25
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        RecordingLogs.clear();
        try (ShardView old = fixture.store.view(Long.MAX_VALUE)) {
            fixture.clock().advance(50 * SECOND);
            try (ShardView young = fixture.store.view(Long.MAX_VALUE)) {
                fixture.clock().advance(9 * SECOND);
                assertEquals(0, warnings());
                fixture.clock().advance(2 * SECOND);
                assertEquals(1, warnings());
                assertEquals(old.position(), young.position());
            }
            fixture.clock().advance(300 * SECOND);
            assertEquals(1, warnings());
        }
        fixture.close();
    }

    private static long warnings() {
        return RecordingLogs.lines().stream().filter(line -> line.toString().contains("is open for more than 60 s")).count();
    }

    @Test
    @Timeout(120)
    void readersNeverSeeAPartOfARecordWhileEntriesAreApplied() throws Exception {
        // TST-005 U-24, U-26 on x86 (CR-014 runs it on ARM): each record repeats its position in every part
        try (BackgroundThreads background = new BackgroundThreads(2)) {
            StoreFixture fixture = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), background, 8);
            fixture.create();
            fixture.start();
            AtomicBoolean done = new AtomicBoolean();
            AtomicReference<Throwable> wrong = new AtomicReference<>();
            AtomicLong reads = new AtomicLong();
            int keys = 2_000;
            List<Thread> readers = new ArrayList<>();
            for (int n = 0; n < 15; n++) {
                Random random = new Random(n);
                readers.add(Thread.ofPlatform().start(() -> {
                    try {
                        while (!done.get()) {
                            try (ShardView view = fixture.store.view(java.time.Duration.ofSeconds(30))) {
                                for (int i = 0; i < 50; i++) {
                                    long id = random.nextInt(keys);
                                    // Position p writes key p mod keys, so the newest one is known.
                                    long newest = view.position() - Math.floorMod(view.position() - id, keys);
                                    var found = view.get(id * 0x9E3779B97F4A7C15L, SegmentFixture.key("k" + id),
                                            (size, alignment) -> MemorySegment.ofArray(new long[(int) size / 8 + 1])
                                                    .asSlice(0, size));
                                    if (newest <= 0) {
                                        assertTrue(found.isEmpty());
                                        continue;
                                    }
                                    RecordView record = found.orElseThrow();
                                    for (int c = 0; c < 8; c++) {
                                        assertEquals((float) newest, record.component(c));
                                    }
                                    assertEquals(newest, record.payload().get(RecordCodec.I64, 0));
                                    reads.incrementAndGet();
                                }
                            }
                        }
                    } catch (Throwable e) {
                        wrong.compareAndSet(null, e);
                    }
                }));
            }
            AtomicLong scans = new AtomicLong();
            readers.add(Thread.ofPlatform().start(() -> { // The 16th reads whole views.
                try {
                    while (!done.get()) {
                        try (ShardView view = fixture.store.view(java.time.Duration.ofSeconds(30))) {
                            ShardView.Scan scan = view.scan();
                            long records = 0;
                            for (RecordView record = scan.next(); record != null; record = scan.next()) {
                                long at = record.payload().get(RecordCodec.I64, 0);
                                assertTrue(at <= view.position() && at > view.position() - keys);
                                assertEquals((float) at, record.component(7));
                                records++;
                            }
                            assertEquals(Math.min(keys, view.position()), records);
                            scans.incrementAndGet();
                        }
                    }
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            }));
            AtomicLong flushes = new AtomicLong();
            readers.add(Thread.ofPlatform().start(() -> { // Flushes run while entries are applied.
                try {
                    while (!done.get()) {
                        if (fixture.store.position() - fixture.store.flushedPosition() >= 40_000) {
                            fixture.store.flush();
                            flushes.incrementAndGet();
                        } else {
                            Thread.sleep(1);
                        }
                    }
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            }));
            long position = 0;
            while (position < 10_000_000 && wrong.get() == null) {
                List<AppliedEntry> batch = new ArrayList<>();
                for (int i = 1; i <= 200; i++) {
                    batch.add(AppliedEntry.record(1, repeating(position + i, (position + i) % keys)));
                }
                position = fixture.store.apply(position + 1, batch);
            }
            done.set(true);
            for (Thread reader : readers) {
                reader.join();
            }
            if (wrong.get() != null) {
                throw new AssertionError(wrong.get());
            }
            System.out.println("U-26: " + position + " entries applied while " + reads + " records and " + scans
                    + " whole views were read, with " + flushes + " flushes beside them");
            assertEquals(keys, fixture.store.usage().records());
            assertTrue(reads.get() > 10_000 && scans.get() > 100);
            fixture.close();
        }
    }

    private static MemorySegment repeating(long position, long id) {
        float[] vector = new float[8];
        java.util.Arrays.fill(vector, position);
        byte[] payload = new byte[8];
        MemorySegment.ofArray(payload).set(RecordCodec.I64, 0, position);
        VectorRecord record = new VectorRecord(Key.of("k" + id), Vector.of(vector), Map.of(),
                Optional.of(Payload.of(payload)));
        MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(RecordCodec.sizeOf(record))]);
        RecordCodec.encodePut(record, id * 0x9E3779B97F4A7C15L, entry, 0);
        return entry;
    }

    // ---- Flushes, U-23, U-28 ----

    @Test
    void aMemtableIsFlushedTenMinutesAfterItsFirstEntry() throws Exception {
        // TST-005 U-23, U-8: and the log starts small again, because no memtable was full
        StoreFixture fixture = StoreFixture.inMemory(5);
        fixture.logs.settings = new LogSettings(16 << 10, 64 << 10, SECOND, 1L << 30, 0, 60 * SECOND, java.util.Set.of());
        fixture.start();
        for (int i = 0; i < 300; i++) {
            fixture.write(StoreFixture.record(SegmentFixture.put(i, "a", 5, i)), StoreFixture.nothing(400));
            fixture.clock().run();
        }
        fixture.clock().advance(599 * SECOND);
        assertEquals(0, fixture.store.flushedPosition());
        fixture.clock().advance(2 * SECOND);
        assertEquals(600, fixture.store.flushedPosition());
        assertNull(fixture.difference());
        fixture.log.notNeededBefore(601);
        fixture.write(StoreFixture.nothing(10));
        fixture.clock().advance(2 * SECOND);
        long bytes = 0;
        for (var path : fixture.model().files()) {
            if (path.startsWith(LogFixture.LOG) && LogFormat.isNumber(path.getFileName().toString())) {
                bytes += fixture.model().content(path).length;
            }
        }
        assertEquals(16 << 10, bytes, "one small file is left, beside the one that is prepared");
        fixture.clock().advance(5_000 * SECOND);
        assertEquals(601, fixture.store.flushedPosition());
        fixture.close();
    }

    @Test
    void aFullMemtableAndAFullLogAreFlushed() throws Exception {
        // TST-005 U-23, U-28: 64 MiB of memtable, and 64 MiB of entries that are no records
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.logs.settings = LogSettings.DEFAULT;
        fixture.start();
        LogEntry nothing = StoreFixture.nothing(1 << 20);
        for (int i = 1; i <= 64; i++) {
            fixture.write(nothing);
        }
        fixture.clock().run();
        assertEquals(0, fixture.store.flushedPosition());
        fixture.write(nothing);
        fixture.clock().run();
        assertEquals(64, fixture.store.flushedPosition());
        long position = 65;
        long most = 0;
        List<AppliedEntry> events = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            events.add(AppliedEntry.record(1, SegmentFixture.event(i, "event", 1 << 20).entry()));
        }
        for (AppliedEntry event : events) { // Nobody runs the background, so the writer has to flush itself.
            position = fixture.store.apply(position + 1, List.of(event));
            most = Math.max(most, fixture.memory.usedBytes());
        }
        assertEquals(100, fixture.store.usage().records());
        assertEquals(128L << 20, most, "two memtables of 64 MiB");
        assertTrue(fixture.store.flushedPosition() > 65);
        fixture.close();
    }

    @Test
    void theLargestMemtableIsFlushedWhenTheSupplyIsShort() throws Exception {
        // TST-005 U-23, U-28
        StoreFixture first = StoreFixture.inMemory(0);
        first.memory = new MemtableMemory(Arena.ofAuto(), 16L << 20); // 8 pieces for both shards
        first.start();
        StoreFixture second = StoreFixture.inMemory(0);
        second.memory = first.memory;
        second.open();
        ShardStore other = Replica.open(second.logs.shared(), first.shared, StoreFixture.REPLICA, LogFixture.ID, false,
                ShardIndex.NONE).store();
        other.start();
        AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "e", 1_100_000 - 200_000).entry());
        first.store.apply(1, List.of(large));
        for (int i = 1; i <= 5; i++) {
            other.apply(i, List.of(AppliedEntry.record(1, SegmentFixture.event(i, "e", 1 << 20).entry())));
        }
        assertEquals(0, other.flushedPosition() + first.store.flushedPosition());
        other.apply(6, List.of(AppliedEntry.record(1, SegmentFixture.event(6, "e", 1 << 20).entry())));
        first.clock().run();
        assertEquals(6, other.flushedPosition(), "the larger one");
        assertEquals(0, first.store.flushedPosition());
        for (int i = 7; i <= 40; i++) { // The background does not run: the writer waits for the flush it makes.
            other.apply(i, List.of(AppliedEntry.record(1, SegmentFixture.event(i, "e", 1 << 20).entry())));
            assertTrue(first.memory.usedBytes() <= 16L << 20);
        }
        assertEquals(40, other.usage().records());
        other.close();
        first.close();
    }

    @Test
    @Timeout(60)
    void aWriterWaitsTenSecondsForMemoryAndNoLonger() throws Exception {
        // TST-005 U-28, REQ-002 AC1, DES-005 Records in memory: others hold all of it, and no flush can free any.
        // Each entry has its own 10 s, and those before the one that gets none stay applied.
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20);
        fixture.start();
        Memtable other = new Memtable(fixture.memory);
        assertEquals(Memtable.Room.YES, other.room(100));
        RecordView small = SegmentFixture.event(1, "a", 10);
        RecordView large = SegmentFixture.event(2, "b", 1 << 20);
        fixture.entries.addAll(List.of(StoreFixture.raiseLow(0), StoreFixture.record(small),
                StoreFixture.record(large), StoreFixture.record(SegmentFixture.event(3, "c", 1 << 20))));
        fixture.log.append(1, fixture.entries, 0, true);
        fixture.applyAll(1, fixture.entries.subList(0, 2));
        ShardView reader = fixture.store.view(Long.MAX_VALUE); // Keeps the memtable, so its flush frees nothing.
        fixture.clock().mostPaused = 60 * SECOND;
        RecordingLogs.clear();
        for (int again = 1; again <= 2; again++) {
            IOException error = assertThrows(IOException.class, () -> fixture.applyAll(1, fixture.entries));
            assertTrue(error.getMessage().contains("no memory"), error::toString);
            assertEquals(again * 10 * SECOND, fixture.clock().paused(), "10 s, and neither less nor more");
            assertEquals(3, fixture.store.position(), "the entries before it stay applied");
            assertEquals(new ShardStore.Usage(2, small.size() + large.size()), fixture.store.usage());
        }
        assertEquals(2, RecordingLogs.lines().stream().filter(line -> line.message().contains("got no memory")).count());
        other.release();
        reader.close();
        fixture.applyAll(1, fixture.entries);
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    @Timeout(60)
    void aWriterWaitsTheSameTimeWhenTheMachineHasNoMemory() throws Exception {
        // TST-005 U-28: the budget has room, but the machine gives nothing for a piece
        StoreFixture fixture = StoreFixture.inMemory(5);
        fixture.memory = new MemtableMemory(MemtableTest.withoutMemory(), 64L << 20);
        fixture.start();
        fixture.entries.addAll(List.of(StoreFixture.raiseLow(0), StoreFixture.record(SegmentFixture.put(1, "a", 5, 1))));
        fixture.log.append(1, fixture.entries, 0, true);
        fixture.clock().mostPaused = 60 * SECOND;
        IOException error = assertThrows(IOException.class, () -> fixture.applyAll(1, fixture.entries));
        assertTrue(error.getMessage().contains("no memory"), error::toString);
        assertEquals(10 * SECOND, fixture.clock().paused());
        assertEquals(1, fixture.store.position(), "the entry before it stays applied");
        fixture.close();
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void theFlushOfAnotherThreadDoesNotKeepAWriterLongerThanTenSeconds() throws Exception {
        // TST-005 U-28: the background flushes the only memtable, and the disk hangs meanwhile
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20);
        fixture.start();
        AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
        fixture.store.apply(1, List.of(large, large));
        CountDownLatch hangs = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        Thread flusher = Thread.ofPlatform().daemon().unstarted(() -> {
            try {
                fixture.store.flush();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        // The disk of the simulator has one lock, so the thread hangs in the state that the manifest asks for.
        fixture.store.apply(3, List.of(AppliedEntry.nothing(1, 10).withState(() -> {
            hangs.countDown();
            try {
                goOn.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return new byte[0];
        })));
        flusher.start();
        hangs.await();
        fixture.clock().mostPaused = 11 * SECOND;
        IOException error = assertThrows(IOException.class, () -> fixture.store.apply(4, List.of(large)));
        assertTrue(error.getMessage().contains("no memory"), error::toString);
        assertEquals(10 * SECOND, fixture.clock().paused());
        assertEquals(3, fixture.store.position());
        goOn.countDown();
        flusher.join();
        assertEquals(4, fixture.store.apply(4, List.of(large)));
        fixture.store.close();
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aFullMemtableIsWaitedForHoweverLongItsFlushTakes() throws Exception {
        // TST-005 U-28: 30 s, once for a flush of another thread and once for one that `apply` runs itself
        for (boolean ofAnother : new boolean[]{true, false}) {
            StoreFixture fixture = StoreFixture.inMemory(0);
            fixture.memory = new MemtableMemory(Arena.ofAuto(), 160L << 20);
            fixture.start();
            AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
            CountDownLatch flushing = new CountDownLatch(1);
            CountDownLatch goOn = new CountDownLatch(1);
            int[] asked = {0};
            fixture.store.apply(1, List.of(AppliedEntry.nothing(1, 10).withState(() -> {
                if (asked[0]++ == 0) {
                    flushing.countDown();
                    if (ofAnother) {
                        awaitQuietly(goOn);
                    } else {
                        fixture.clock().passTime(30 * SECOND);
                    }
                }
                return new byte[0];
            })));
            fixture.clock().mostPaused = 0;
            long position = 1;
            // The first memtable is full, and the second one nearly. Nothing was flushed, because no thread runs.
            while (fixture.clock().waiting() == 0 || fixture.store.memtableBytes() < 120L << 20) {
                position = fixture.store.apply(position + 1, List.of(large));
            }
            assertEquals(0, asked[0]);
            Thread flusher = Thread.ofPlatform().daemon().unstarted(fixture.clock()::run);
            long first = position + 1;
            AtomicReference<Throwable> failed = new AtomicReference<>();
            Thread writer = Thread.ofPlatform().daemon().unstarted(() -> {
                try {
                    for (long next = first; next < first + 10; next++) {
                        fixture.store.apply(next, List.of(large));
                    }
                } catch (Throwable e) {
                    failed.set(e);
                }
            });
            if (ofAnother) {
                flusher.start();
                flushing.await();
            }
            writer.start();
            if (ofAnother) {
                while (writer.getState() != Thread.State.WAITING) {
                    Thread.sleep(1);
                }
                fixture.clock().passTime(30 * SECOND);
                assertTrue(fixture.store.position() < first + 9);
                goOn.countDown();
                flusher.join();
            }
            writer.join();
            assertNull(failed.get());
            assertEquals(first + 9, fixture.store.position());
            assertTrue(asked[0] >= 1, "the slow flush ran; the background may have begun another one since");
            fixture.store.close();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aFlushThatFailedIsTriedAgainWhoeverStartedIt() throws Exception {
        // DES-005, Failure handling: after 10 s, also when no entry follows
        for (boolean ofManifest : new boolean[]{false, true}) {
            StoreFixture fixture = StoreFixture.inMemory(5).start();
            fixture.write(true, List.of(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1))));
            fixture.model().failNext(2, (op, path) -> op == (ofManifest ? ModelDisk.Op.CREATE
                    : ModelDisk.Op.CREATE_DIRECTORY) && path.toString().contains(ofManifest ? "manifest" : "segments"));
            assertThrows(IOException.class, fixture.store::flush);
            fixture.clock().advance(9 * SECOND);
            assertEquals(0, fixture.store.flushedPosition());
            fixture.clock().advance(2 * SECOND); // Fails again, and plans the next try.
            assertEquals(0, fixture.store.flushedPosition());
            fixture.clock().advance(10 * SECOND);
            assertEquals(1, fixture.store.flushedPosition());
            assertNull(fixture.difference());
            fixture.close();
        }
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aWriterDoesNotWaitForAFlushThatCannotCome() throws Exception {
        // TST-005 C-18, U-28: nobody knows the manifest, and the memtable that waits for it holds the supply
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20);
        fixture.start();
        AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
        fixture.store.apply(1, List.of(large));
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME && path.equals(StoreFixture.MANIFEST));
        assertThrows(LogFailed.class, fixture.store::flush);
        assertEquals(2, fixture.store.apply(2, List.of(large)), "the last piece");
        fixture.clock().mostPaused = 20 * SECOND;
        assertThrows(LogFailed.class, () -> fixture.store.apply(3, List.of(large)));
        assertEquals(2, fixture.store.position());
        assertEquals(0, fixture.clock().paused(), "at once");
        fixture.store.close();
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aFailedFlushIsLeftAloneForTenSecondsAlsoWithoutMemory() throws Exception {
        // DES-005, Failure handling; TST-005 I-1, U-28: the supply is used up, and no segment can be written
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20);
        fixture.start();
        AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
        fixture.store.apply(1, List.of(large, large));
        List<Long> tries = new ArrayList<>();
        boolean[] broken = {true};
        fixture.model().failNext(1_000, (op, path) -> {
            if (!broken[0] || op != ModelDisk.Op.CREATE_DIRECTORY || !path.startsWith(StoreFixture.SEGMENTS)) {
                return false;
            }
            tries.add(fixture.clock().nanoTime());
            return true;
        });
        fixture.clock().mostPaused = 60 * SECOND;
        long before = fixture.clock().nanoTime();
        for (int again = 1; again <= 3; again++) { // Each gives up after 10 s, and the last at once.
            IOException error = assertThrows(IOException.class, () -> fixture.store.apply(3, List.of(large)));
            assertTrue(error.getMessage().contains(again < 3 ? "no memory" : "could not be flushed"), error::toString);
            assertEquals(Math.min(again, 2) * 10, fixture.clock().paused() / SECOND);
            assertEquals(again, tries.size());
        }
        assertEquals(before, tries.getFirst());
        assertTrue(tries.get(1) - tries.get(0) >= 10 * SECOND, tries::toString);
        assertTrue(tries.get(2) - tries.get(1) >= 10 * SECOND, tries::toString);
        assertTrue(tries.get(2) - before < 21 * SECOND, tries::toString);
        fixture.clock().run(); // The tries that the background planned come too early now.
        fixture.shared.waitForMemory(SECOND);
        assertEquals(3, tries.size());
        broken[0] = false;
        fixture.clock().advance(10 * SECOND);
        assertEquals(2, fixture.store.flushedPosition());
        assertEquals(3, fixture.store.apply(3, List.of(large)));
        fixture.store.close();
    }

    @Test
    void aFlushThatRanOutOfMemoryIsTriedAgain() throws Exception {
        // DES-005, Failure handling: an Error, in the files of the segment and in those of the manifest
        for (String where : new String[]{"records", "manifest"}) {
            StoreFixture fixture = StoreFixture.inMemory(5).start();
            fixture.write(true, List.of(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1))));
            boolean[] thrown = {false};
            fixture.model().failNext(1, (op, path) -> {
                if (!thrown[0] && op == ModelDisk.Op.WRITE && path.getFileName().toString().startsWith(where)) {
                    thrown[0] = true;
                    throw new OutOfMemoryError("of the test");
                }
                return false;
            });
            assertThrows(OutOfMemoryError.class, fixture.store::flush, where);
            assertEquals(0, fixture.model().list(StoreFixture.SEGMENTS).size(), "no manifest names it: " + where);
            assertEquals(0, fixture.store.flushedPosition());
            fixture.clock().advance(10 * SECOND);
            assertEquals(1, fixture.store.flushedPosition(), where);
            assertNull(fixture.difference());
            fixture.close();
        }
    }

    @Test
    void aLogThatEndedIsReportedOnce() throws Exception {
        // DES-005, Failure handling: entries still go into memory, and nobody tries to flush them
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        fixture.write(true, List.of(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1))));
        fixture.log.fail(new IOException("a sync"));
        assertThrows(LogFailed.class, fixture.store::flush);
        fixture.store.apply(2, List.of(StoreFixture.applied(StoreFixture.record(SegmentFixture.put(1, "b", 5, 1)))));
        RecordingLogs.clear();
        fixture.clock().advance(1_800 * SECOND);
        assertEquals(List.of(), RecordingLogs.lines().stream().filter(l -> l.message().contains("flush")).toList());
        fixture.store.close();
    }

    @Test
    void nothingIsWrittenForALogThatEnded() throws Exception {
        // DES-005, Failure handling: the log failed in a sync of its own, and a flush could only fail later
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20);
        fixture.start();
        AppliedEntry large = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
        fixture.store.apply(1, List.of(large, large));
        fixture.log.fail(new IOException("a sync"));
        int steps = fixture.model().steps().size();
        fixture.clock().mostPaused = SECOND;
        assertThrows(LogFailed.class, () -> fixture.store.apply(3, List.of(large)));
        fixture.shared.waitForMemory(SECOND);
        fixture.clock().run();
        assertEquals(steps, fixture.model().steps().size());
        fixture.store.close();
    }

    @Test
    void aShardWithNothingToFlushDoesNotEndTheRelief() throws Exception {
        // DES-005, Records in memory: it holds a piece, because an entry failed after room was made for it.
        // Both hold one, and of equal ones the older store is tried first.
        ModelDisk disk = new ModelDisk().with(StoreFixture.REPLICA).with(java.nio.file.Path.of("shards", "8", "3"));
        StoreFixture empty = new StoreFixture(disk, new ManualBackground(), 5);
        empty.create();
        empty.start();
        empty.write(true, List.of(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1))));
        empty.store.flush();
        disk.failNext(100, (op, path) -> op == ModelDisk.Op.READ && path.startsWith(StoreFixture.SEGMENTS));
        assertThrows(IOException.class, () -> empty.store.apply(2,
                List.of(StoreFixture.applied(StoreFixture.record(SegmentFixture.put(1, "a", 5, 2))))));
        assertEquals(1, empty.store.position());
        assertTrue(empty.store.memtableBytes() > 0);
        assertEquals(ShardStore.Freed.NOTHING, empty.store.flushForMemory(true));
        StoreFixture other = new StoreFixture(disk, empty.background, 0);
        other.directory = java.nio.file.Path.of("shards", "8", "3");
        other.create();
        ShardStore store = Replica.open(other.logs.shared(), empty.shared, other.directory, LogFixture.ID, false,
                ShardIndex.NONE).store();
        store.start();
        store.apply(1, List.of(AppliedEntry.record(1, SegmentFixture.event(1, "e", 100).entry())));
        empty.shared.waitForMemory(SECOND);
        assertEquals(1, store.flushedPosition());
        store.close();
        empty.close();
    }

    @Test
    void aShardThatCannotFlushDoesNotStopTheRelief() throws Exception {
        // DES-005, Records in memory: the next largest one makes room
        ModelDisk disk = new ModelDisk().with(StoreFixture.REPLICA).with(java.nio.file.Path.of("shards", "8", "3"));
        StoreFixture broken = new StoreFixture(disk, new ManualBackground(), 0);
        broken.memory = new MemtableMemory(Arena.ofAuto(), 16L << 20);
        broken.create();
        broken.start();
        StoreFixture other = new StoreFixture(disk, broken.background, 0);
        other.directory = java.nio.file.Path.of("shards", "8", "3");
        other.create();
        ShardStore small = Replica.open(other.logs.shared(), broken.shared, other.directory, LogFixture.ID, false,
                ShardIndex.NONE).store();
        small.start();
        disk.failNext(1_000, (op, path) -> op == ModelDisk.Op.CREATE_DIRECTORY && path.startsWith(StoreFixture.SEGMENTS));
        small.apply(1, List.of(AppliedEntry.record(1, SegmentFixture.event(1, "e", 1 << 20).entry())));
        for (int i = 1; i <= 6; i++) {
            broken.store.apply(i, List.of(AppliedEntry.record(1, SegmentFixture.event(i, "e", 1 << 20).entry())));
        }
        broken.clock().run();
        assertEquals(0, broken.store.flushedPosition());
        assertEquals(1, small.flushedPosition());
        small.close();
        broken.store.close();
    }

    @Test
    void viewsStayRightWhileEntriesComeDuringAFlush() throws Exception {
        // TST-005 U-24, DES-005 Flush step 5: random entries and a view before each step of each flush
        for (long seed = 1; seed <= 20; seed++) {
            Random random = new Random(seed);
            StoreFixture fixture = StoreFixture.inMemory(3).start();
            List<ShardView> views = new ArrayList<>();
            int[] during = {0, 0};
            for (int round = 0; round < 6; round++) {
                for (int i = 0; i < 40; i++) {
                    fixture.write(small(random, during));
                }
                Runnable end = StoreFixture.atEachStepOfAFlush(fixture.model(), () -> {
                    views.add(fixture.store.view(Long.MAX_VALUE));
                    for (int i = random.nextInt(4); i > 0; i--) {
                        fixture.write(small(random, during));
                        during[1]++;
                    }
                });
                fixture.store.flush();
                end.run();
                assertNull(fixture.difference(), "seed " + seed + ", round " + round);
            }
            assertTrue(during[1] > 60, during[1] + " entries during flushes");
            for (ShardView view : views) {
                assertNull(StoreFixture.difference(fixture.modelAt(view.position()), view), "seed " + seed);
                view.close();
            }
            fixture.close();
            StoreFixture again = fixture.on(fixture.model().afterKill()).start();
            assertNull(again.difference());
            again.close();
        }
    }

    /** Few keys, so that most entries meet an older record. The low end rises slowly. */
    private static LogEntry small(Random random, int[] low) {
        int id = random.nextInt(60);
        return switch (random.nextInt(20)) {
            case 0 -> StoreFixture.raiseLow(low[0] += random.nextInt(3));
            case 1, 2, 3, 4, 5 -> StoreFixture.delete(id, "key-" + id);
            default -> StoreFixture.record(SegmentFixture.put(id, "key-" + id, 3, random.nextLong()));
        };
    }

    @Test
    void aScanLeavesOutNoRecordAfterAFailedRead() throws Exception {
        // DES-005 Views, REQ-004 AC7: each key once, also when a read failed and the caller asks again
        StoreFixture written = StoreFixture.inMemory(4_096).start();
        for (int i = 0; i < 40; i++) {
            written.write(StoreFixture.record(SegmentFixture.put(i, "a", 4_096, i)));
        }
        written.store.flush();
        written.close();
        StoreFixture fixture = written.on(written.model().afterKill()).start();
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            ShardView.Scan scan = view.scan();
            fixture.model().failNext(6, (op, path) -> op == ModelDisk.Op.READ && path.endsWith("vectors"));
            int errors = 0;
            long expected = 0;
            while (true) {
                RecordView record;
                try {
                    record = scan.next();
                } catch (Damaged e) {
                    errors++;
                    continue;
                }
                if (record == null) {
                    break;
                }
                assertEquals(expected++, record.order());
            }
            assertEquals(40, expected);
            assertEquals(3, errors);
        }
        fixture.close();
    }

    @Test
    void recordsReplacedDuringAFlushAreGoneInTheNewSegment() throws Exception {
        // TST-005 U-24, DES-005 Flush step 5: the changes come between the segment and its manifest
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        for (int i = 0; i < 40; i++) {
            fixture.write(StoreFixture.record(SegmentFixture.put(i % 7, "key-" + i, 5, i)));
        }
        fixture.store.flush();
        for (int i = 40; i < 80; i++) {
            fixture.write(StoreFixture.record(SegmentFixture.put(i % 7, "key-" + i, 5, i)));
        }
        int[] syncs = {0};
        List<LogEntry> during = List.of(StoreFixture.delete(3 % 7, "key-3"), StoreFixture.delete(45 % 7, "key-45"),
                StoreFixture.record(SegmentFixture.put(50 % 7, "key-50", 5, 999)),
                StoreFixture.record(SegmentFixture.put(50 % 7, "key-50", 5, 1_000)),
                StoreFixture.record(SegmentFixture.put(6, "new", 5, 1)), StoreFixture.delete(6, "new"));
        ShardStore store = fixture.store;
        fixture.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.SYNC && path.toString().contains("segments") && syncs[0]++ == 0) {
                Thread applier = Thread.ofPlatform().start(() -> {
                    try {
                        store.apply(81, StoreFixture.applied(81, during));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
                // The simulated disk is held here, so only what is in memory or in the cache can be applied.
                try {
                    applier.join(20_000);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            return false;
        });
        assertEquals(80, store.flush());
        fixture.entries.addAll(during);
        assertEquals(86, store.position());
        assertNull(fixture.difference());
        // The manifest is that of position 80: after a crash, all six entries have their effect again.
        StoreFixture after = fixture.on(fixture.model().afterKill());
        after.entries.subList(80, 86).clear();
        after.start();
        assertEquals(80, after.store.position());
        assertNull(after.difference());
        after.write(false, during);
        assertNull(after.difference());
        after.close();
        store.flush();
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void aBackgroundThatIsBehindDoesNotCollectBatches() throws Exception {
        // DES-005, Memory: nothing grows with the entries that were applied
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        fixture.write(StoreFixture.record(SegmentFixture.put(1, "first", 5, 1)));
        fixture.store.flush();
        fixture.clock().run();
        long position = 1;
        for (int n = 0; n <= 50; n++) {
            List<AppliedEntry> batch = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                batch.add(AppliedEntry.record(1, SegmentFixture.put(i, "key", 5, n).entry()));
            }
            position = fixture.store.apply(position + 1, batch);
            assertEquals(8, fixture.clock().waiting(), "helpers of all batches together");
            if (n == 49) {
                fixture.clock().run(); // They come back for the last batch.
                assertEquals(0, fixture.clock().waiting());
            }
        }
        assertEquals(21, fixture.store.usage().records());
        fixture.close();
    }

    // ---- I-2, I-8 ----

    @Test
    void anEntryThatCannotReadItsOldRecordChangesNothing() throws Exception {
        // TST-005 I-2: too many open files
        StoreFixture start = StoreFixture.inMemory(5).start();
        start.write(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1)));
        start.store.flush();
        start.close();
        ModelDisk disk = start.model().afterKill();
        OpenFiles files = new OpenFiles(disk, 8);
        StoreFixture fixture = new StoreFixture(files, new ManualBackground(), 5);
        fixture.entries.addAll(start.entries);
        fixture.start();
        LogEntry replace = StoreFixture.record(SegmentFixture.put(1, "a", 5, 2));
        fixture.entries.add(replace);
        fixture.log.append(2, List.of(replace), 1, true);
        List<Disk.File> others = new ArrayList<>();
        while (true) { // Others take every place, so the files of the segment are closed.
            try {
                others.add(files.openToWrite(StoreFixture.MANIFEST));
            } catch (NotOpened e) {
                break;
            }
        }
        IOException error = assertThrows(IOException.class,
                () -> fixture.store.apply(2, List.of(StoreFixture.applied(replace))));
        assertFalse(error instanceof Damaged, error::toString);
        assertEquals(1, fixture.store.position());
        assertEquals(1, fixture.store.usage().records());
        for (Disk.File other : others) {
            other.close();
        }
        assertEquals(2, fixture.store.apply(2, List.of(StoreFixture.applied(replace))));
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void anEntryThatFindsNoFreeBlockChangesNothing() throws Exception {
        // TST-005 I-2: memory short. Others hold every block of the cache until the deadline
        try (BackgroundThreads background = new BackgroundThreads(1)) { // A clock that moves.
            StoreFixture fixture = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), background, 4_096);
            fixture.create();
            fixture.cache = SegmentFixture.cache(fixture.background, 4);
            fixture.start();
            for (int i = 0; i < 40; i++) {
                fixture.write(StoreFixture.record(SegmentFixture.put(i, "a", 4_096, i)));
            }
            fixture.store.flush();
            LogEntry replace = StoreFixture.record(SegmentFixture.put(1, "a", 4_096, 99));
            fixture.entries.add(replace);
            fixture.log.append(41, List.of(replace), 40, true);
            List<AppliedEntry> applied = List.of(StoreFixture.applied(replace));
            try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
                BlockReader vectors = view.segments().getFirst().reader(BlockFileType.VECTORS);
                int[] held = new int[4];
                for (int block = 0; block < 4; block++) {
                    held[block] = vectors.hold(block);
                }
                assertThrows(Overloaded.class, () -> fixture.store.apply(41, applied));
                assertEquals(40, fixture.store.position());
                assertEquals(40, fixture.store.usage().records());
                for (int block = 0; block < 4; block++) {
                    vectors.release(held[block]);
                }
            }
            assertEquals(41, fixture.store.apply(41, applied));
            assertNull(fixture.difference());
            fixture.close();
        }
    }

    @Test
    void theIndexHearsOfEvents() throws Exception {
        // TST-005 I-8: each new event, and none that leaves by age
        List<String> heard = new ArrayList<>();
        StoreFixture fixture = StoreFixture.inMemory(0);
        fixture.index = new ShardIndex() {
            @Override
            public void opened(ShardView view) {
                view.close();
            }

            @Override
            public void applied(long position, RecordView added, MemorySegment goneKey) {
                assertEquals(position - 1, fixture.store.position());
                heard.add(position + " " + StoreFixture.nameOf(added) + " " + goneKey);
            }

            @Override
            public void closed() {
            }
        };
        fixture.start();
        fixture.write(StoreFixture.record(SegmentFixture.event(5, "a", 10)),
                StoreFixture.record(SegmentFixture.event(6, "b", 10)), StoreFixture.raiseLow(6),
                StoreFixture.record(SegmentFixture.event(5, "late", 10)));
        assertEquals(List.of("1 Name[order=5, key=a] null", "2 Name[order=6, key=b] null"), heard);
        fixture.close();
    }

    @Test
    void theIndexHearsOfEachEntryBeforeReadersSeeIt() throws Exception {
        // TST-005 I-8; checkpoints come with the module that writes them
        List<String> heard = new ArrayList<>();
        StoreFixture fixture = StoreFixture.inMemory(5);
        fixture.index = new ShardIndex() {
            @Override
            public void opened(ShardView view) {
                heard.add("opened " + view.position());
                view.close();
            }

            @Override
            public void applied(long position, RecordView added, MemorySegment goneKey) {
                assertEquals(position - 1, fixture.store.position());
                assertEquals("applier", Thread.currentThread().getName());
                heard.add(position + (added == null ? "" : " added " + StoreFixture.nameOf(added).key())
                        + (goneKey == null ? "" : " gone " + goneKey.byteSize()));
                throw new IllegalStateException("an error of the index");
            }

            @Override
            public void closed() {
                heard.add("closed");
            }
        };
        fixture.start();
        Thread.currentThread().setName("applier");
        fixture.write(StoreFixture.record(SegmentFixture.put(1, "a", 5, 1)),
                StoreFixture.record(SegmentFixture.put(1, "a", 5, 2)), StoreFixture.delete(1, "b"),
                StoreFixture.nothing(1), StoreFixture.delete(1, "a"));
        assertNull(fixture.difference());
        fixture.close();
        assertEquals(List.of("opened 0", "1 added a", "2 added a gone 1", "5 gone 1", "closed"), heard);
    }
}
