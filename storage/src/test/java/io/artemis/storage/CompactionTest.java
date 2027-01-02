package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Merging segments and removing what is gone (TST-005 U-13, U-15, U-21, U-22, U-24, U-25, I-1, I-3). */
class CompactionTest {

    private static final long SECOND = 1_000_000_000L;

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(id / 5, "key-" + id, 7, seed));
    }

    private static LogEntry delete(int id) {
        return StoreFixture.delete(id / 5, "key-" + id);
    }

    private static List<LogEntry> puts(int from, int to, long seed) {
        List<LogEntry> all = new ArrayList<>();
        for (int id = from; id < to; id++) {
            all.add(put(id, seed));
        }
        return all;
    }

    private static List<String> segments(StoreFixture fixture) throws IOException {
        return fixture.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList();
    }

    private static Manifest manifest(StoreFixture fixture) throws IOException {
        return Manifest.decode(VersionedFile.read(fixture.disk, fixture.background, StoreFixture.MANIFEST,
                Manifest.KIND), StoreFixture.MANIFEST);
    }

    private static long mostRows(StoreFixture fixture) throws IOException {
        return manifest(fixture).segments().stream().mapToLong(Manifest.Segment::rows).max().orElse(0);
    }

    // ---- The rules ----

    /** A segment of 1,000 records of 100 bytes, of which so many bytes are waste. */
    private static CompactionRules.Facts facts(long number, long diskBytes, long wasted) {
        return new CompactionRules.Facts(number, diskBytes, 100_000, wasted, (100_000 - wasted) / 100);
    }

    private static CompactionRules.Job next(boolean reducing, CompactionRules.Facts... segments) {
        return CompactionRules.next(List.of(segments), reducing, false, bytes -> true);
    }

    private static void assertJob(CompactionRules.Reason reason, List<Long> segments, CompactionRules.Job job) {
        assertEquals(reason, job.reason());
        assertEquals(segments, job.segments());
    }

    @Test
    void aSegmentIsRewrittenAboveThirtyPercentAndDroppedWhenEmpty() {
        // TST-005 U-21, REQ-002 AC11
        assertNull(next(false));
        assertNull(next(false, facts(1, 1, 30_000), facts(2, 100, 0)));
        assertJob(CompactionRules.Reason.WASTE, List.of(1L),
                next(false, facts(1, 1, 30_001), facts(2, 100, 0)));
        assertJob(CompactionRules.Reason.WASTE, List.of(2L),
                next(false, facts(1, 1, 30_001), facts(2, 100, 40_000)));
        assertJob(CompactionRules.Reason.EMPTY, List.of(2L, 3L),
                next(false, facts(1, 1, 40_000), facts(2, 100, 100_000), facts(3, 1_000, 100_000)));
    }

    @Test
    void fourSegmentsWithinAFactorOfFourAreMerged() {
        // TST-005 U-21
        assertJob(CompactionRules.Reason.MERGE, List.of(4L, 2L, 3L, 1L),
                next(false, facts(1, 400, 0), facts(2, 200, 0), facts(3, 300, 0), facts(4, 100, 0)));
        assertNull(next(false, facts(1, 401, 0), facts(2, 200, 0), facts(3, 300, 0), facts(4, 100, 0)));
        assertNull(next(false, facts(1, 100, 0), facts(2, 100, 0), facts(3, 100, 0)));
        // The small one stays alone, and the other four fit each other.
        assertJob(CompactionRules.Reason.MERGE, List.of(2L, 3L, 4L, 5L),
                next(false, facts(1, 10, 0), facts(2, 100, 0), facts(3, 200, 0), facts(4, 300, 0), facts(5, 400, 0)));
    }

    @Test
    void aShardIsBroughtDownFromAboveFifteenPercentToTen() {
        // TST-005 U-21, REQ-002 AC11
        assertFalse(CompactionRules.isWasteful(List.of(facts(1, 1, 30_000), facts(2, 100, 0))));
        assertTrue(CompactionRules.isWasteful(List.of(facts(1, 1, 30_000), facts(2, 100, 1))));
        assertJob(CompactionRules.Reason.SHARD, List.of(2L),
                next(true, facts(1, 1, 10_000), facts(2, 100, 10_001)));
        assertNull(next(true, facts(1, 1, 10_000), facts(2, 100, 10_000)));
        assertNull(next(false, facts(1, 1, 10_000), facts(2, 100, 20_000)));
    }

    // ---- On a store ----

    @Test
    void fourFlushesBecomeOneSegment() throws Exception {
        // TST-005 U-21, U-15
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
            long before = manifest(fixture).number();
            fixture.clock().run();
            assertEquals(i < 3 ? before : before + 1, manifest(fixture).number());
        }
        Manifest manifest = manifest(fixture);
        assertEquals(1, manifest.segments().size());
        assertEquals(210, manifest.segments().getFirst().rows());
        assertEquals(List.of(Long.toString(manifest.segments().getFirst().number())), segments(fixture));
        assertEquals(fixture.store.position(), manifest.flushed());
        assertNull(fixture.difference());
        fixture.close();
        assertEquals(0, fixture.model().openFiles());
        fixture = fixture.on(fixture.model().afterPowerLoss(new java.util.BitSet())).start();
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void whatIsGoneLeavesTheDisk() throws Exception {
        // TST-005 U-21, REQ-002 AC11
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        fixture.write(true, puts(0, 200, 1));
        fixture.store.flush();
        fixture.clock().run();
        long full = fixture.store.segmentBytes();
        for (int id = 0; id < 55; id++) {
            fixture.write(delete(id));
        }
        fixture.store.flush();
        fixture.clock().run();
        assertEquals(200, manifest(fixture).segments().getFirst().rows(), "55 of 200 are less than 30%");
        for (int id = 55; id < 120; id++) {
            fixture.write(delete(id));
        }
        fixture.store.flush();
        fixture.clock().run();
        assertEquals(80, manifest(fixture).segments().getFirst().rows());
        assertTrue(fixture.store.segmentBytes() < full);
        assertNull(fixture.difference());
        for (int id = 120; id < 200; id++) {
            fixture.write(delete(id));
        }
        fixture.store.flush();
        fixture.clock().run();
        assertEquals(List.of(), segments(fixture));
        assertEquals(new ShardStore.Usage(0, 0), fixture.store.usage());
        fixture.close();
    }

    @Test
    void theDiskDecidesWhetherACompactionStarts() throws Exception {
        // TST-005 U-37, DES-005 Disk space
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        fixture.write(true, puts(0, 200, 1));
        fixture.store.flush();
        for (int id = 0; id < 120; id++) {
            fixture.write(delete(id));
        }
        fixture.space.room = 100; // Too little for the job, in whatever state the disk is.
        fixture.store.flush();
        fixture.clock().advance(601 * SECOND);
        assertEquals(200, mostRows(fixture));
        fixture.space.room = Long.MAX_VALUE;
        fixture.space.level = DiskState.Level.LOW;
        fixture.shared.spaceChanged();
        fixture.clock().run();
        assertEquals(80, mostRows(fixture));
        assertEquals(0, fixture.space.reserved());

        // At FULL nothing starts, also what needs no room. It starts when the state ends.
        for (int id = 120; id < 200; id++) {
            fixture.write(delete(id));
        }
        fixture.space.level = DiskState.Level.FULL;
        fixture.store.flush();
        fixture.clock().advance(601 * SECOND);
        assertEquals(1, segments(fixture).size());
        fixture.space.level = DiskState.Level.LOW;
        fixture.space.room = -1; // Others took it all, and this needs none.
        fixture.shared.spaceChanged();
        fixture.clock().run();
        assertEquals(List.of(), segments(fixture));
        fixture.space.room = Long.MAX_VALUE;

        // A job that fails gives its room back too.
        fixture.write(true, puts(0, 200, 1));
        fixture.store.flush();
        for (int id = 0; id < 120; id++) {
            fixture.write(delete(id));
        }
        fixture.store.flush();
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.CREATE);
        fixture.clock().run();
        assertEquals(200, mostRows(fixture));
        assertEquals(0, fixture.space.reserved());
        fixture.clock().advance(11 * SECOND);
        assertEquals(80, mostRows(fixture));
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void theWholeShardIsCheckedEveryTenMinutes() throws Exception {
        // TST-005 U-21, REQ-002 AC11
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        fixture.write(true, puts(0, 1_000, 1));
        fixture.store.flush();
        fixture.write(true, puts(1_000, 1_200, 1)); // Of another size, so nothing is merged.
        fixture.store.flush();
        for (int id = 0; id < 250; id++) { // A quarter of the first segment, and 21% of the shard.
            fixture.write(delete(id));
        }
        fixture.store.flush();
        fixture.clock().advance(599 * SECOND);
        assertEquals(1_000, mostRows(fixture));
        fixture.clock().advance(2 * SECOND);
        assertEquals(750, mostRows(fixture));
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void eventsBelowTheRangeLeaveTheDisk() throws Exception {
        // TST-005 U-21, U-16
        StoreFixture fixture = StoreFixture.inMemory(0).compacting().start();
        for (int i = 0; i < 100; i++) {
            fixture.write(StoreFixture.record(SegmentFixture.event(100 + i, "event-" + i, 20)));
        }
        fixture.store.flush();
        fixture.write(StoreFixture.raiseLow(160));
        fixture.clock().run();
        assertEquals(100, manifest(fixture).segments().getFirst().rows(), "a crash could bring the range back");
        fixture.store.flush();
        fixture.clock().run();
        assertEquals(40, manifest(fixture).segments().getFirst().rows());
        assertNull(fixture.difference());
        fixture.write(StoreFixture.raiseLow(300));
        fixture.store.flush();
        fixture.clock().run();
        assertEquals(List.of(), segments(fixture));
        assertNull(fixture.difference());
        fixture.close();
    }

    /** A view, and the map at its position. */
    private record Held(ShardView view, StoreFixture.Model model) {
    }

    @Test
    void theStoreEqualsAMapWhileEntriesComeDuringCompactions() throws Exception {
        // TST-005 U-13, U-15, U-24, U-25, I-3, REQ-001 AC10
        int compactions = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Random random = new Random(seed);
            StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
            List<Held> held = new ArrayList<>();
            for (int round = 0; round < 40; round++) {
                List<LogEntry> batch = new ArrayList<>();
                for (int i = random.nextInt(40); i >= 0; i--) {
                    batch.add(change(random));
                }
                fixture.write(false, batch);
                StoreFixture now = fixture;
                long number = manifest(fixture).number();
                Runnable end = StoreFixture.atEachStepOfAFlush(fixture.model(), () -> {
                    if (random.nextInt(3) == 0) {
                        now.write(random.nextBoolean(), List.of(change(random), change(random)));
                    }
                    if (random.nextInt(40) == 0) {
                        held.add(new Held(now.store.view(Long.MAX_VALUE), now.modelAt(now.store.position())));
                    }
                });
                if (random.nextInt(3) > 0) {
                    fixture.store.flush();
                    number++;
                }
                fixture.clock().run();
                end.run();
                compactions += (int) Math.max(0, manifest(fixture).number() - number);
                String what = "seed " + seed + ", round " + round;
                assertNull(fixture.difference(), what);
                for (Held one : held) {
                    assertNull(StoreFixture.difference(one.model(), one.view()), what);
                }
                while (held.size() > 3) {
                    held.removeFirst().view().close();
                }
                if (random.nextInt(10) == 0) {
                    held.forEach(one -> one.view().close());
                    held.clear();
                    fixture.close();
                    assertEquals(0, fixture.model().openFiles());
                    assertEquals(0, fixture.memory.usedBytes());
                    fixture = fixture.on(fixture.model().afterKill()).start();
                    assertNull(fixture.difference(), what + " after a start");
                }
            }
            held.forEach(one -> one.view().close());
            fixture.clock().run();
            assertEquals(manifest(fixture).segments().stream().map(s -> Long.toString(s.number())).sorted().toList(),
                    segments(fixture), "nothing is left over");
            fixture.close();
        }
        assertTrue(compactions > 100, compactions + " compactions");
    }

    @Test
    void aFlushMayEndWhileACompactionRuns() throws Exception {
        // TST-005 U-13, U-24, I-3
        for (int step = 0; step < 12; step++) {
            StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
            for (int i = 0; i < 4; i++) {
                fixture.write(true, puts(i * 50, i * 50 + 60, i));
                fixture.store.flush();
            }
            StoreFixture now = fixture;
            int[] left = {step};
            boolean[] flushed = {false};
            fixture.model().failNext(1, (op, path) -> {
                if (!flushed[0] && path.startsWith(StoreFixture.SEGMENTS.resolve("5")) && left[0]-- == 0) {
                    flushed[0] = true;
                    try {
                        now.write(true, List.of(put(1, 50), delete(60), put(500, 1)));
                        now.store.flush();
                        now.write(false, List.of(put(1, 51), delete(61), put(501, 1), delete(500)));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                return false;
            });
            fixture.clock().run();
            assertTrue(flushed[0]);
            assertEquals(List.of("5", "6"), segments(fixture));
            assertEquals(2, manifest(fixture).segments().size());
            assertNull(fixture.difference(), "step " + step);
            fixture.store.flush();
            assertNull(fixture.difference(), "step " + step);
            fixture.close();
            fixture = fixture.on(fixture.model().afterKill()).start();
            assertNull(fixture.difference(), "step " + step);
            fixture.close();
        }
    }

    @Test
    void aFailedFlushMayWaitWhileACompactionRuns() throws Exception {
        // TST-005 U-13, U-15, I-1, I-3
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        fixture.write(put(1, 50), delete(60));
        fixture.model().failNext(1, (op, path) -> path.startsWith(StoreFixture.SEGMENTS.resolve("5")));
        assertThrows(IOException.class, fixture.store::flush);
        fixture.write(put(2, 51), delete(61), put(1, 52)); // After the position of the flush that waits.
        fixture.clock().run();
        assertEquals(List.of("6"), segments(fixture), "four became one");
        assertEquals(240, manifest(fixture).flushed());
        assertNull(fixture.difference());
        fixture.clock().advance(10 * SECOND);
        assertEquals(242, manifest(fixture).flushed());
        assertNull(fixture.difference());
        fixture.store.flush();
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void theRangeMayRiseWhileACompactionRuns() throws Exception {
        // TST-005 U-16, U-24
        int all = 1;
        for (int step = 1; step <= all; step++) { // Also while the manifest is written, after the marks were collected.
            StoreFixture fixture = StoreFixture.inMemory(0).compacting().start();
            for (int i = 0; i < 80; i++) {
                fixture.write(StoreFixture.record(SegmentFixture.event(100 + i / 2, "event-" + i, 20)));
                if (i % 20 == 19) {
                    fixture.store.flush();
                }
            }
            int[] steps = {0};
            int at = step;
            Runnable end = StoreFixture.atEachStepOfAFlush(fixture.model(), () -> {
                if (++steps[0] == at) {
                    fixture.write(StoreFixture.raiseLow(125));
                }
            });
            fixture.clock().run();
            end.run();
            all = steps[0];
            assertEquals(80, mostRows(fixture), "the manifest does not know the new range");
            assertNull(fixture.difference(), "step " + step);
            fixture.close();
        }
        assertTrue(all > 10, all + " steps");
    }

    @Test
    void aCompactionKeepsNoMemoryOfMemtables() throws Exception {
        // TST-005 U-25, U-28
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        fixture.write(put(1, 9));
        int[] steps = {0};
        Runnable end = StoreFixture.atEachStepOfAFlush(fixture.model(), () -> {
            if (++steps[0] == 3) { // The job has begun, with a memtable that holds memory.
                assertTrue(fixture.memory.usedBytes() > 0);
                fixture.store.flush();
                assertEquals(0, fixture.memory.usedBytes());
            }
        });
        fixture.clock().run();
        end.run();
        assertTrue(steps[0] > 3);
        assertNull(fixture.difference());
        fixture.close();
    }

    /** The disks that a stop can leave: the process ended, or the power failed and nothing unsynced came through. */
    private static List<ModelDisk> afterStops(StoreFixture fixture) {
        return List.of(fixture.model().afterKill(), fixture.model().afterPowerLoss(new BitSet()));
    }

    @Test
    void memoryThatRunsOutAfterTheManifestOfACompactionEndsTheLog() throws Exception {
        // TST-005 U-13, I-1, C-11, REQ-009 AC2
        StoreFixture fixture = StoreFixture.inMemory(7).compacting()
                .with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_COMPACTION).start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        fixture.write(true, List.of(delete(2)));
        fixture.clock().run();
        long number = manifest(fixture).number();
        assertEquals(1, manifest(fixture).segments().size(), "the manifest is on disk, and readers do not know");
        assertFalse(fixture.store.isMovingMarks());
        assertNull(fixture.difference(), "reading goes on");
        StoreFixture now = fixture;
        assertThrows(LogFailed.class, () -> now.log.append(242, List.of(delete(3)), 241, true));
        assertThrows(LogFailed.class, fixture.store::flush);
        fixture.clock().advance(700 * SECOND);
        assertEquals(number, manifest(fixture).number(), "no other manifest follows");
        for (ModelDisk disk : afterStops(fixture)) {
            StoreFixture next = fixture.on(disk);
            next.settings = StoreSettings.DEFAULT;
            next.start();
            assertNull(next.difference());
            next.write(true, List.of(delete(4)));
            next.store.flush();
            assertNull(next.difference());
            next.close();
        }
        fixture.store.close();
        assertThrows(LogFailed.class, fixture.log::close);
        assertEquals(0, fixture.model().openFiles());
    }

    @Test
    void memoryThatRunsOutAfterTheManifestOfAFlushLosesNothing() throws Exception {
        // TST-005 U-13, I-1, I-3, C-9, REQ-009 AC2
        for (int step = 0; step < 12; step++) {
            StoreFixture before = StoreFixture.inMemory(7).compacting().start();
            for (int i = 0; i < 4; i++) {
                before.write(true, puts(i * 50, i * 50 + 60, i));
                before.store.flush();
            }
            StoreFixture fixture = before.on(before.model().afterKill())
                    .with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_FLUSH).start();
            int[] left = {step};
            boolean[] flushed = {false};
            fixture.model().failNext(1, (op, path) -> {
                if (!flushed[0] && path.startsWith(StoreFixture.SEGMENTS.resolve("5")) && left[0]-- == 0) {
                    flushed[0] = true;
                    try {
                        fixture.write(true, List.of(put(1, 50), delete(60), put(500, 1)));
                        assertThrows(LogFailed.class, fixture.store::flush);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                return false;
            });
            fixture.clock().run(); // The compaction goes on after that flush, and must not write its manifest.
            assertTrue(flushed[0]);
            fixture.clock().advance(700 * SECOND);
            assertEquals(243, manifest(fixture).flushed());
            assertEquals(5, manifest(fixture).segments().size());
            assertNull(fixture.difference(), "reading goes on");
            for (ModelDisk disk : afterStops(fixture)) {
                StoreFixture next = fixture.on(disk);
                next.settings = StoreSettings.DEFAULT;
                next.start();
                assertNull(next.difference(), "step " + step);
                next.close();
            }
            fixture.store.close();
            assertThrows(LogFailed.class, fixture.log::close);
            assertEquals(0, fixture.model().openFiles());
        }
    }

    @Test
    void anErrorBeforeTheManifestLeavesNoFiles() throws Exception {
        // TST-005 I-1, REQ-002 AC11: each try would leave a whole segment otherwise
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        int files = fixture.model().openFiles();
        int[] left = {0};
        int[] errors = {0};
        fixture.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.CREATE && path.getFileName().toString().startsWith("manifest") && left[0]-- > 0) {
                errors[0]++;
                throw new OutOfMemoryError("of the test");
            }
            return false;
        });
        left[0] = 3;
        fixture.clock().run();
        fixture.clock().advance(21 * SECOND);
        assertEquals(3, errors[0]);
        assertEquals(List.of("1", "2", "3", "4"), segments(fixture));
        assertEquals(files, fixture.model().openFiles());
        fixture.write(true, List.of(delete(2)));
        left[0] = 1;
        assertThrows(OutOfMemoryError.class, fixture.store::flush); // Without a segment, and the next with one:
        fixture.write(true, List.of(put(3, 9)));
        fixture.store.flush();
        fixture.write(true, List.of(put(4, 9)));
        left[0] = 1;
        assertThrows(OutOfMemoryError.class, fixture.store::flush);
        assertEquals(5, segments(fixture).size());
        fixture.clock().advance(11 * SECOND);
        assertEquals(segments(fixture), manifest(fixture).segments().stream().map(s -> Long.toString(s.number()))
                .sorted().toList());
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void anyFailureOfTheRenameKeepsTheFilesOfBothManifests() throws Exception {
        // TST-005 I-1, DES-005 Failure handling: an exception of any kind, before and after the rename
        for (ModelDisk.Op failing : List.of(ModelDisk.Op.RENAME, ModelDisk.Op.SYNC_DIRECTORY)) {
            for (boolean error : new boolean[]{true, false}) {
                StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
                for (int i = 0; i < 4; i++) {
                    fixture.write(true, puts(i * 50, i * 50 + 60, i));
                    fixture.store.flush();
                }
                fixture.model().failNext(1, (op, path) -> {
                    if (op == failing && (path.equals(StoreFixture.MANIFEST) || path.equals(StoreFixture.REPLICA))) {
                        if (error) {
                            throw new OutOfMemoryError("of the test");
                        }
                        throw new IllegalStateException("of the test");
                    }
                    return false;
                });
                fixture.clock().run();
                assertEquals(5, segments(fixture).size());
                assertThrows(LogFailed.class, fixture.log::checkNotFailed);
                assertNull(fixture.difference());
                for (ModelDisk disk : afterStops(fixture)) {
                    StoreFixture next = fixture.on(disk).start();
                    assertNull(next.difference(), failing + " " + error);
                    next.close();
                }
                fixture.store.close();
            }
        }
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void noWriterWaitsForMemoryAfterACompactionEndedTheLog() throws Exception {
        // TST-005 U-28, I-1, DES-005 Failure handling
        StoreFixture fixture = StoreFixture.inMemory(7).compacting()
                .with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_COMPACTION);
        fixture.memory = new MemtableMemory(Arena.ofAuto(), 4L << 20); // Two pieces.
        fixture.start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        fixture.clock().run();
        fixture.clock().mostPaused = SECOND;
        long first = fixture.store.position() + 1;
        List<AppliedEntry> many = StoreFixture.applied(first, puts(1_000, 60_000, 1));
        assertThrows(LogFailed.class, () -> fixture.store.apply(first, many));
        assertTrue(fixture.store.position() > first, "some found room");
        fixture.store.close();
    }

    @Test
    void anEntryThatWasAppliedInPartEndsTheLog() throws Exception {
        // TST-005 I-1, REQ-009 AC2: applied again, it would count the record it replaced twice
        StoreFixture fixture = StoreFixture.inMemory(7).compacting();
        boolean[] broken = {false};
        fixture.index = new ShardIndex() {
            @Override
            public void applied(long position, RecordView added, MemorySegment goneKey) {
                if (broken[0]) {
                    throw new InternalError("of the test"); // The test run itself would end with one for memory.
                }
            }
        };
        fixture.start();
        fixture.write(true, puts(0, 50, 1));
        fixture.store.flush();
        broken[0] = true;
        assertThrows(LogFailed.class, () -> fixture.write(true, List.of(delete(1))));
        broken[0] = false;
        assertEquals(50, fixture.store.position());
        assertNull(fixture.difference(), "readers do not see it");
        assertThrows(LogFailed.class, () -> fixture.store.apply(51, StoreFixture.applied(51, List.of(delete(1)))));
        for (ModelDisk disk : afterStops(fixture)) {
            StoreFixture next = fixture.on(disk).start();
            assertEquals(51, next.store.position());
            assertNull(next.difference());
            next.close();
        }
        fixture.store.close();
    }

    @Test
    void aFailedCompactionIsNotTriedAgainBefore10Seconds() throws Exception {
        // TST-005 U-21, I-1, DES-005 Failure handling
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        fixture.model().failNext(1, (op, path) -> path.startsWith(StoreFixture.SEGMENTS.resolve("5")));
        fixture.clock().run();
        fixture.clock().advance(5 * SECOND);
        fixture.write(true, List.of(delete(2)));
        fixture.store.flush(); // It asks for a compaction too.
        fixture.clock().advance(4 * SECOND);
        assertEquals(4, manifest(fixture).segments().size());
        fixture.clock().advance(2 * SECOND);
        assertEquals(1, manifest(fixture).segments().size());
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    @Timeout(60)
    void noMarkIsLostWhileAnotherThreadApplies() throws Exception {
        // TST-005 U-13, U-15, U-24
        try (BackgroundThreads threads = new BackgroundThreads(3)) {
            StoreFixture fixture = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), threads, 7);
            fixture.compacting();
            fixture.create();
            fixture.start();
            int keys = 5_000;
            fixture.write(true, puts(0, keys, 0));
            AtomicBoolean done = new AtomicBoolean();
            AtomicInteger views = new AtomicInteger();
            List<Future<?>> readers = new ArrayList<>();
            ExecutorService others = Executors.newFixedThreadPool(2);
            for (int i = 0; i < 2; i++) { // Every view shows each key once, whatever a compaction does meanwhile.
                readers.add(others.submit(() -> {
                    while (!done.get()) {
                        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
                            ShardView.Scan scan = view.scan();
                            Set<StoreFixture.Name> names = new HashSet<>();
                            for (RecordView record = scan.next(); record != null; record = scan.next()) {
                                assertTrue(names.add(StoreFixture.nameOf(record)), "a key came twice");
                            }
                            assertEquals(keys, names.size(), "at position " + view.position());
                            views.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            others.shutdown();
            for (int i = 1; i <= 60_000; i++) { // Each put replaces a row of a segment that is being moved or was.
                fixture.write(put(i % keys, i));
                if (i % 1_000 == 0) {
                    fixture.store.flush();
                }
                if (i % 20_000 == 0) {
                    assertNull(fixture.difference(), "after " + i);
                }
            }
            done.set(true);
            for (Future<?> reader : readers) {
                reader.get();
            }
            assertTrue(views.get() > 20, views + " views");
            assertTrue(manifest(fixture).number() > 80, "there were only " + manifest(fixture).number() + " changes");
            fixture.close();
        }
    }

    private static LogEntry change(Random random) {
        int id = random.nextInt(300);
        return random.nextInt(5) < 2 ? delete(id) : put(id, random.nextLong());
    }

    @Test
    void oldFilesStayUntilTheLastViewIsClosed() throws Exception {
        // TST-005 U-25, REQ-001 AC10
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        fixture.write(true, puts(0, 50, 1));
        fixture.store.flush();
        for (int id = 0; id < 30; id++) {
            fixture.write(delete(id));
        }
        StoreFixture.Model model = fixture.modelAt(50);
        long old = manifest(fixture).segments().getFirst().number();
        ShardView first = fixture.store.view(Long.MAX_VALUE);
        ShardView second = fixture.store.view(Long.MAX_VALUE);
        fixture.store.flush();
        fixture.clock().run();
        long now = manifest(fixture).segments().getFirst().number();
        assertNotEquals(old, now);
        assertEquals(List.of(Long.toString(old), Long.toString(now)), segments(fixture));
        first.close();
        fixture.clock().run();
        assertNull(StoreFixture.difference(fixture.modelAt(80), second));
        assertEquals(50, model.records.size());
        assertEquals(2, segments(fixture).size());
        second.close();
        fixture.clock().run();
        assertEquals(List.of(Long.toString(now)), segments(fixture));
        fixture.close();
    }

    // ---- Limits ----

    @Test
    void nothingGoesThroughTheCacheAndTheRateIsKept() throws Exception {
        // TST-005 U-22
        StoreFixture fixture = StoreFixture.inMemory(7);
        fixture.settings = fixture.settings.withCompaction(new CompactionQueue.Limits(1, 1_000_000, 600 * SECOND));
        fixture.start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 1_000, i * 1_000 + 1_000, i));
            fixture.store.flush();
        }
        long read = reads(fixture);
        long paused = fixture.clock().paused();
        long records = fixture.store.usage().bytes();
        fixture.clock().run();
        assertEquals(1, segments(fixture).size());
        assertTrue(reads(fixture) - read <= 2, "opening the new segment looks at its first and its last row");
        double seconds = (fixture.clock().paused() - paused) / 1e9;
        assertEquals(records / 1e6, seconds, records / 1e6 * 0.01);
        fixture.close();
    }

    private static long reads(StoreFixture fixture) {
        long all = 0;
        for (BlockFileType type : List.of(BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS)) {
            all += fixture.cache.hits(type) + fixture.cache.misses(type);
        }
        return all;
    }

    /** Keeps each task until the test runs it. */
    private static final class Tasks implements Background {

        final List<Runnable> ready = new ArrayList<>();
        long now = 1;

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void execute(Runnable task) {
            ready.add(task);
        }

        @Override
        public void promptly(Runnable task) {
            ready.add(task);
        }

        @Override
        public void schedule(Runnable task, long delayNanos) {
        }

        @Override
        public void pause(long nanos) {
            now += Math.max(0, nanos);
        }
    }

    @Test
    void oneShardHasOneJobAndTheNodeAQuarterOfItsCores() throws Exception {
        // TST-005 U-22
        assertEquals(Math.max(1, Runtime.getRuntime().availableProcessors() / 4),
                CompactionQueue.Limits.DEFAULT.threads());
        assertEquals(200L << 20, CompactionQueue.Limits.DEFAULT.bytesPerSecond());
        Tasks tasks = new Tasks();
        CompactionQueue queue = new CompactionQueue(tasks, new CompactionQueue.Limits(2, 1_000, 600 * SECOND));
        List<StoreFixture> fixtures = new ArrayList<>();
        List<Compactor> shards = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            StoreFixture fixture = StoreFixture.inMemory(7).start();
            fixtures.add(fixture);
            shards.add(new Compactor(fixture.store, fixture.shared));
        }
        queue.request(shards.get(0));
        queue.request(shards.get(0));
        assertEquals(1, tasks.ready.size(), "a shard that waits for its thread is not taken twice");
        shards.subList(1, 4).forEach(queue::request);
        assertEquals(2, tasks.ready.size(), "the others wait");
        tasks.ready.removeFirst().run();
        assertEquals(2, tasks.ready.size());
        // One that is stopped waits for nothing, also when its thread never came.
        shards.forEach(Compactor::stop);
        shards.forEach(queue::awaitEnd);
        while (!tasks.ready.isEmpty()) {
            tasks.ready.removeFirst().run();
        }
        queue.request(shards.get(3));
        assertEquals(0, tasks.ready.size());

        // Two jobs write 3,000 bytes together at 1,000 per second.
        long start = tasks.now;
        queue.pace(1_000);
        queue.pace(2_000);
        assertEquals(3 * SECOND, tasks.now - start);
        tasks.now += 10 * SECOND; // Time without a job is not saved up.
        queue.pace(1_000);
        assertEquals(14 * SECOND, tasks.now - start);
        for (StoreFixture fixture : fixtures) {
            fixture.close();
        }
    }

    // ---- Failures ----

    @Test
    void damageIsNotCopied() throws Exception {
        // TST-005 U-22, REQ-009 AC4
        for (BlockFileType type : List.of(BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS)) {
            StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
            for (int i = 0; i < 4; i++) {
                fixture.write(true, puts(i * 50, i * 50 + 50, i));
                fixture.store.flush();
            }
            List<String> before = segments(fixture);
            java.nio.file.Path file = StoreFixture.SEGMENTS.resolve(before.get(2)).resolve(type.fileName());
            fixture.model().failNext(2, (op, path) -> op == ModelDisk.Op.READ && path.equals(file)); // Twice is damage.
            long number = manifest(fixture).number();
            RecordingLogs.clear();
            fixture.clock().run();
            assertEquals(before, segments(fixture), type.toString());
            assertEquals(number, manifest(fixture).number());
            assertEquals(2, RecordingLogs.lines().size(), "one of the damage, and one of the end of compaction");
            assertTrue(RecordingLogs.lines().getFirst().message().contains(type.fileName()));
            assertEquals(file, fixture.logs.damages.getFirst().file(), "`replication` was told");
            assertEquals(1, fixture.logs.damages.size());
            fixture.write(true, puts(300, 350, 1));
            fixture.store.flush();
            fixture.clock().advance(700 * SECOND);
            assertEquals(5, segments(fixture).size(), "a damaged shard is not compacted again");
            fixture.close();
        }
    }

    @Test
    void aNewSegmentThatIsDamagedIsMergedAgain() throws Exception {
        // TST-005 C-18, REQ-009 AC9: the old segments are whole, so the replica is not damaged
        StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, puts(i * 50, i * 50 + 60, i));
            fixture.store.flush();
        }
        List<String> before = segments(fixture);
        java.nio.file.Path made = StoreFixture.SEGMENTS.resolve("5");
        boolean[] isDamaged = {false};
        fixture.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.SYNC_DIRECTORY && path.equals(StoreFixture.SEGMENTS) && !isDamaged[0]) {
                isDamaged[0] = true;
                fixture.model().damage(made.resolve("records"), 50);
            }
            return false;
        });
        fixture.clock().run();
        assertTrue(isDamaged[0]);
        assertEquals(before, segments(fixture));
        assertFalse(fixture.model().exists(made), "the damaged files are deleted");
        fixture.clock().advance(10 * SECOND);
        assertEquals(List.of("6"), segments(fixture), "it was tried again");
        assertEquals(List.of(), fixture.logs.damages);
        assertNull(fixture.difference());
        fixture.close();
    }

    @Test
    void aCompactionThatFailsIsTriedAgain() throws Exception {
        // TST-005 I-1, C-18, REQ-009 AC9
        Set<String> tried = new HashSet<>();
        for (int step = 0; ; step++) {
            StoreFixture fixture = StoreFixture.inMemory(7).compacting().start();
            for (int i = 0; i < 4; i++) {
                fixture.write(true, puts(i * 50, i * 50 + 60, i));
                fixture.store.flush();
            }
            List<String> before = segments(fixture);
            int[] left = {step};
            String[] failed = {null};
            fixture.model().failNext(1, (op, path) -> {
                if (path.startsWith(StoreFixture.SEGMENTS) || path.toString().contains("manifest")
                        || path.equals(StoreFixture.REPLICA)) {
                    if (left[0]-- == 0) {
                        failed[0] = op + " " + path;
                        return true;
                    }
                }
                return false;
            });
            fixture.clock().run();
            if (failed[0] == null) {
                break;
            }
            tried.add(failed[0].split(" ")[0]);
            // From the rename on, nobody knows which manifest is on disk.
            boolean unsure = failed[0].startsWith("RENAME " + StoreFixture.MANIFEST)
                    || failed[0].endsWith(" " + StoreFixture.REPLICA);
            if (unsure) {
                assertTrue(segments(fixture).containsAll(before), failed[0]);
                fixture.store.close();
                fixture = fixture.on(fixture.model().afterKill()).start();
            } else {
                fixture.clock().advance(11 * SECOND);
                assertEquals(1, manifest(fixture).segments().size(), failed[0]);
            }
            assertNull(fixture.difference(), failed[0]);
            fixture.close();
        }
        assertTrue(tried.size() >= 6, tried.toString());
    }

    @Test
    @Timeout(60)
    void aStoreThatClosesEndsItsCompaction() throws Exception {
        // TST-005 U-22, U-25
        try (BackgroundThreads threads = new BackgroundThreads(2)) {
            StoreFixture fixture = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), threads, 7);
            // At this rate the job would take several seconds.
            fixture.settings = fixture.settings.withCompaction(
                    new CompactionQueue.Limits(1, 1L << 20, 600 * SECOND));
            fixture.create();
            fixture.start();
            for (int i = 0; i < 4; i++) {
                fixture.write(true, puts(i * 20_000, i * 20_000 + 20_000, i));
                fixture.store.flush();
            }
            while (!segments(fixture).contains("5")) {
                Thread.onSpinWait();
            }
            fixture.close();
            assertEquals(List.of("1", "2", "3", "4"), segments(fixture), "the job has ended, and its files are gone");
            assertEquals(0, fixture.model().openFiles());
        }
    }

    @Test
    void marksKeepTheirRowsAndPositions() {
        // TST-005 U-15, U-24
        Random random = new Random(5);
        for (int round = 0; round < 200; round++) {
            TreeMap<Integer, Long> wanted = new TreeMap<>();
            RowMarks.Builder first = new RowMarks.Builder();
            RowMarks.Builder second = new RowMarks.Builder();
            for (int i = random.nextInt(60); i > 0; i--) {
                int row = random.nextInt(1 << 30);
                long position = 1 + random.nextInt(100);
                if (wanted.putIfAbsent(row, position) == null) {
                    (random.nextBoolean() ? first : second).add(row, position);
                }
            }
            RowMarks marks = first.build().and(second.build());
            TreeMap<Integer, Long> found = new TreeMap<>();
            marks.each(found::put);
            assertEquals(wanted, found);
            assertEquals(wanted.size(), marks.count());
            wanted.forEach((row, position) -> assertEquals(position, marks.gone(row)));
            assertEquals(wanted.containsKey(7) ? wanted.get(7) : 0, marks.gone(7));
            wanted.values().removeIf(position -> position <= 50);
            found.clear();
            marks.after(50).each(found::put);
            assertEquals(wanted, found);
        }
    }
}
