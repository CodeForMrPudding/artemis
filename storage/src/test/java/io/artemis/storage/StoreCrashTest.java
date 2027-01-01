package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The crash points of a flush (TST-005 C-8 to C-10, C-18, I-1, I-3, I-6), and mistakes that must be found. */
class StoreCrashTest {

    private static final long SEED = 20261231L;

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(id % 4, "key-" + id, 3, seed));
    }

    /** Puts, replacements and deletes around three flushes, with entries that no sync covered. */
    private static final StoreCrashRun.Program FLUSHES = session -> {
        session.start();
        session.write(true, put(1, 1), put(2, 2), put(3, 3));
        session.write(false, put(4, 4), put(1, 5));
        session.flush();
        session.write(false, put(2, 6), StoreFixture.delete(3, "key-3"), put(5, 7));
        session.flush();
        session.write(true, StoreFixture.delete(1, "key-1"), put(5, 8));
        session.write(false, StoreFixture.nothing(30));
        session.flush();
        session.write(false, put(6, 9));
    };

    /** A start between two flushes, a flush without a record, and new log files. */
    private static final StoreCrashRun.Program STARTS = session -> {
        session.start();
        session.write(false, put(1, 1), put(2, 2));
        session.flush();
        session.restart();
        session.write(true, StoreFixture.delete(1, "key-1"));
        session.flush();
        for (int i = 0; i < 4; i++) {
            session.write(i % 2 == 0, put(3 + i, i), StoreFixture.nothing(3_000));
        }
        session.restart();
        session.flush();
    };

    /** Replacements, deletes and new keys, among rows of older segments, of the flush, and of neither. */
    private static LogEntry change(int step, long seed) {
        int id = new int[]{6, 7, 2, 3, 10, 6, 10, 7, 1, 8, 9, 11}[step % 12];
        return step % 3 == 1 ? StoreFixture.delete(id % 4, "key-" + id) : put(id, seed + step);
    }

    /** An entry before every step of two flushes. */
    private static final StoreCrashRun.Program DURING = session -> {
        session.start();
        session.write(true, put(1, 1), put(2, 2), put(3, 3), put(4, 4), put(5, 5));
        session.flush();
        session.write(true, put(1, 6), put(6, 7), put(7, 8), put(8, 9), put(9, 10));
        session.flushWhile(25, step -> step == 12 ? StoreFixture.raiseLow(1) : change(step, 100));
        session.write(false, put(9, 18), put(11, 19));
        session.flushWhile(25, step -> step == 20 ? StoreFixture.raiseLow(2) : change(step + 3, 200));
        session.write(true, put(3, 23));
    };

    private static final StoreCrashRun.Program EVENTS = session -> {
        session.start();
        for (int i = 0; i < 6; i++) {
            session.write(false, StoreFixture.record(SegmentFixture.event(100 + i, "event-" + i, 20)));
            if (i == 2) {
                session.flush();
                session.write(true, StoreFixture.raiseLow(102));
            }
        }
        session.flush();
        session.write(false, StoreFixture.raiseLow(105));
    };

    /** Compactions for two reasons, with an entry before every step of them. */
    private static final StoreCrashRun.Program COMPACTIONS = session -> {
        session.unchecked(() -> {
            session.start();
            for (int i = 0; i < 4; i++) {
                session.write(true, put(3 * i, i), put(3 * i + 1, i), put(3 * i + 2, i));
                session.fixture.store.flush();
            }
            session.write(true, put(1, 9), StoreFixture.delete(2, "key-2")); // Marks that no manifest has yet.
        });
        session.compactWhile(25, step -> change(step, 100)); // Four become one.
        session.unchecked(() -> {
            session.write(false, StoreFixture.delete(1, "key-5"), StoreFixture.delete(0, "key-0"), put(3, 30));
            session.fixture.store.flush();
        });
        session.compactWhile(25, step -> change(step + 5, 200)); // Without what is gone.
        session.write(true, put(3, 31));
    };

    /** A flush that takes a higher number than the compaction and ends before it. */
    private static final StoreCrashRun.Program FLUSH_INSIDE = session -> {
        session.unchecked(() -> {
            session.start();
            for (int i = 0; i < 4; i++) {
                session.write(true, put(2 * i, i), put(2 * i + 1, i), put(i + 20, i));
                session.fixture.store.flush();
            }
        });
        boolean[] done = {false};
        session.fixture.model().failNext(1, (op, path) -> {
            if (!done[0] && op == ModelDisk.Op.SYNC && path.startsWith(StoreFixture.SEGMENTS.resolve("5"))) {
                done[0] = true;
                try {
                    session.write(true, put(1, 50), StoreFixture.delete(2, "key-2"), put(9, 1));
                    session.fixture.store.flush();
                    session.write(true, put(3, 51), StoreFixture.delete(1, "key-9"));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return false;
        });
        session.fixture.clock().run();
        session.write(true, put(4, 52));
        session.flush();
    };

    private static final MemtableMemory MEMORY = new MemtableMemory(java.lang.foreign.Arena.ofAuto(), 160L << 20);

    private static StoreFixture fixture(int dimension) throws IOException {
        StoreFixture fixture = StoreFixture.inMemory(dimension);
        fixture.memory = MEMORY;
        return fixture;
    }

    private static StoreCrashRun crashes(StoreCrashRun.Program program, int dimension) {
        return new StoreCrashRun(() -> fixture(dimension), program, SEED, 60);
    }

    @Test
    void aStopAtAnyStepLosesNoConfirmedEntryAndNoCount() throws Exception {
        // TST-005 C-1 to C-11, C-18 for the manifest, I-3 with flushes and compactions, REQ-009 AC1, AC2, AC5, REQ-001 AC10
        List<Callable<StoreCrashRun.Result>> runs = List.of(() -> crashes(FLUSHES, 3).run(),
                () -> crashes(STARTS, 3).run(), () -> crashes(EVENTS, 0).run(), () -> crashes(DURING, 3).run(),
                () -> new StoreCrashRun(() -> fixture(3).compacting(), COMPACTIONS, SEED, 60).run(),
                () -> new StoreCrashRun(() -> fixture(3).compacting(), FLUSH_INSIDE, SEED, 60).run());
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            for (Future<StoreCrashRun.Result> run : threads.invokeAll(runs)) {
                StoreCrashRun.Result result = run.get();
                assertNull(result.failure());
                System.out.println("store simulator: " + result.stops() + " stops, " + result.disks() + " disks");
                assertTrue(result.stops() > 50);
            }
        }
    }

    // ---- Mistakes ----

    private static String found(Callable<StoreFixture> fixtures, StoreCrashRun.Program program) throws Exception {
        return new StoreCrashRun(fixtures, program, SEED, 60).run().failure();
    }

    @Test
    void aManifestBeforeTheSyncOfTheLogIsFound() throws Exception {
        // TST-005 M-3
        String failure = found(() -> fixture(3).with(Mistake.MANIFEST_BEFORE_LOG_SYNC), FLUSHES);
        assertNotNull(failure);
        // The printed case fails again on its own.
        var parts = java.util.regex.Pattern.compile("replay\\((\\d+), \"([0-9a-f]*)\"").matcher(failure);
        assertTrue(parts.find(), failure);
        assertNotNull(new StoreCrashRun(() -> fixture(3).with(Mistake.MANIFEST_BEFORE_LOG_SYNC), FLUSHES, SEED, 60)
                .replay(Integer.parseInt(parts.group(1)), parts.group(2)));
    }

    @Test
    void oldFilesDeletedBeforeTheManifestAreFound() throws Exception {
        // TST-005 M-6
        assertNotNull(found(() -> fixture(3).compacting().with(Mistake.OLD_FILES_BEFORE_MANIFEST), COMPACTIONS));
    }

    @Test
    void aCompactionThatTakesTheAppliedPositionIsFound() throws Exception {
        // TST-005 M-10
        assertNotNull(found(() -> fixture(3).compacting().with(Mistake.COMPACTION_TAKES_APPLIED_POSITION),
                COMPACTIONS));
    }

    @Test
    void aManifestBeforeTheSyncOfItsSegmentIsFound() throws Exception {
        // TST-005 M-4
        assertNotNull(found(() -> fixture(3).segmentsThrough(StoreCrashTest::withoutSyncs), FLUSHES));
    }

    @Test
    void anEntryOutsideTheRangeThatCountsIsFound() throws Exception {
        // TST-005 M-9
        StoreCrashRun.Program program = session -> {
            session.start();
            session.write(true, put(1, 1), StoreFixture.record(SegmentFixture.put(9, "outside", 3, 1)));
        };
        assertNull(found(() -> ranged(StoreFixture.inMemory(3, 0, 5)), program));
        assertNotNull(found(() -> ranged(StoreFixture.inMemory(3, 0, 5)).with(Mistake.OUTSIDE_RANGE_COUNTS), program));
    }

    private static StoreFixture ranged(StoreFixture fixture) {
        fixture.memory = MEMORY;
        return fixture;
    }

    @Test
    void aRenameTooEarlyOrWithoutItsDirectoryIsFound() throws Exception {
        // TST-005 M-1, M-2 for the manifest
        for (Mistake mistake : new Mistake[]{Mistake.RENAME_BEFORE_SYNC, Mistake.NO_DIRECTORY_SYNC}) {
            assertNotNull(found(() -> fixture(3).with(mistake), FLUSHES), mistake::toString);
        }
    }

    private static Disk withoutSyncs(Disk disk) {
        return (Disk) proxy(Disk.class, disk);
    }

    private static Object proxy(Class<?> type, Object target) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            if (method.getName().startsWith("sync")) {
                return null;
            }
            try {
                Object result = method.invoke(target, arguments);
                return result instanceof Disk.File file ? proxy(Disk.File.class, file) : result;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    // ---- I-1, I-6 ----

    /** A path without the number of the segment, because each try of a flush takes a new one. */
    private static String role(java.nio.file.Path path) {
        if (!path.startsWith(StoreFixture.SEGMENTS)) {
            return path.toString();
        }
        int below = path.getNameCount() - StoreFixture.SEGMENTS.getNameCount();
        return below < 2 ? "segments, level " + below : path.getFileName().toString();
    }

    /** Three batches with a flush after each; the background tries again what failed. Null when the log ended. */
    private static IOException program(StoreFixture fixture, long[] durable, boolean[] flushing) throws IOException {
        fixture.start();
        for (int i = 0; i < 3; i++) {
            fixture.write(true, List.of(put(i, i), put(i + 1, i + 10), StoreFixture.delete(i - 1 & 3, "key-" + (i - 1))));
            durable[0] = fixture.entries.size();
            for (int attempt = 0; ; attempt++) {
                try {
                    flushing[0] = true;
                    fixture.store.flush();
                    break;
                } catch (LogFailed e) {
                    return e;
                } catch (IOException e) {
                    assertTrue(attempt < 4, e::toString);
                    fixture.clock().advance(10_000_000_000L);
                } finally {
                    flushing[0] = false;
                }
            }
            fixture.clock().run();
            assertNull(fixture.difference());
        }
        return null;
    }

    @Test
    void eachOperationOfAFlushFailsOnceAndThreeTimes() throws Exception {
        // TST-005 I-1, C-18, DES-005 Failure handling: a manifest nobody knows ends the log, the rest is tried again
        for (int times : new int[]{1, 3}) {
            int ended = 0;
            int n = 1;
            while (true) {
                StoreFixture fixture = fixture(3);
                int[] left = {n};
                ModelDisk.Op[] failed = {null};
                java.nio.file.Path[] where = {null};
                boolean[] flushing = {false};
                long[] durable = {0};
                fixture.model().failNext(times, (op, path) -> {
                    boolean ofFlush = path.startsWith(StoreFixture.SEGMENTS) || path.toString().contains("manifest")
                            || path.equals(StoreFixture.REPLICA) && op == ModelDisk.Op.SYNC_DIRECTORY;
                    if (fixture.entries.isEmpty() || !ofFlush || op == ModelDisk.Op.READ && !flushing[0]) {
                        return false;
                    }
                    if (failed[0] == null && --left[0] == 0) {
                        failed[0] = op;
                        where[0] = path;
                    }
                    return failed[0] == op && role(where[0]).equals(role(path));
                });
                IOException end = program(fixture, durable, flushing);
                String what = "operation " + n + ", " + failed[0] + " of " + where[0] + ", " + times + " times";
                if (failed[0] == null) {
                    break;
                }
                boolean unsure = failed[0] == ModelDisk.Op.RENAME && where[0].getFileName().toString().startsWith("manifest")
                        || failed[0] == ModelDisk.Op.SYNC_DIRECTORY && where[0].equals(StoreFixture.REPLICA);
                assertEquals(unsure, end != null, what);
                if (end != null) {
                    ended++;
                    assertThrows(LogFailed.class, fixture.store::flush, what);
                    assertThrows(LogFailed.class, fixture.log::sync, what);
                }
                fixture.store.close();
                try {
                    fixture.log.close();
                } catch (LogFailed e) {
                    assertNotNull(end, what);
                }
                for (ModelDisk disk : List.of(fixture.model().afterKill(), fixture.model().afterPowerLoss(new BitSet()))) {
                    StoreFixture after = fixture.on(disk).start();
                    assertTrue(after.store.position() >= durable[0], what);
                    assertNull(after.difference(), what);
                    after.close();
                }
                n++;
            }
            System.out.println("I-1: each of " + (n - 1) + " operations of flushes failed " + times + " times, "
                    + ended + " ended the log");
            assertTrue(n > 60 && ended > 0);
        }
    }

    @Test
    void aReadOfAnOldRecordIsTriedOnceMoreAndThenIsDamage() throws Exception {
        // TST-005 I-1, DES-005 Failure handling: the read of `apply`, once and three times
        for (int times : new int[]{1, 3}) {
            StoreFixture written = fixture(3).start();
            written.write(true, List.of(put(1, 1), put(2, 2)));
            written.store.flush();
            written.close();
            StoreFixture fixture = written.on(written.model().afterKill()).start();
            LogEntry replace = put(1, 3);
            fixture.entries.add(replace);
            fixture.log.append(3, List.of(replace), 2, true);
            List<AppliedEntry> applied = StoreFixture.applied(3, List.of(replace));
            int[] failed = {0};
            fixture.model().failNext(times, (op, path) -> op == ModelDisk.Op.READ
                    && path.startsWith(StoreFixture.SEGMENTS) && ++failed[0] > 0);
            if (times == 3) {
                assertThrows(Damaged.class, () -> fixture.store.apply(3, applied));
                assertEquals(2, fixture.store.position());
                assertEquals(2, fixture.store.usage().records());
            }
            assertEquals(3, fixture.store.apply(3, applied));
            assertEquals(times, failed[0]);
            assertNull(fixture.difference());
            fixture.close();
        }
    }

    @Test
    void aFailedSyncOfTheLogEndsTheFlush() throws Exception {
        // TST-005 C-20: LogFailed now and later, no manifest names what may be lost
        StoreFixture fixture = fixture(3);
        fixture.start();
        fixture.write(true, List.of(put(1, 1), put(2, 2)));
        fixture.store.flush();
        fixture.write(false, List.of(put(3, 3), put(1, 4)));
        byte[] manifest = fixture.model().content(StoreFixture.MANIFEST);
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC && path.startsWith(LogFixture.LOG));
        assertThrows(LogFailed.class, fixture.store::flush);
        assertThrows(LogFailed.class, fixture.store::flush);
        org.junit.jupiter.api.Assertions.assertArrayEquals(manifest, fixture.model().content(StoreFixture.MANIFEST));
        assertNull(fixture.difference(), "readers go on");
        fixture.store.close();
        for (BitSet kept : ModelDisk.combinations(fixture.model().openChoices(), 60, new java.util.Random(SEED))) {
            StoreFixture after = fixture.on(fixture.model().afterPowerLoss(kept)).start();
            assertTrue(after.store.position() >= 2);
            assertNull(after.difference());
            after.close();
        }
    }

    @Test
    void theDiskFillsUpAtEachStepOfAFlush() throws Exception {
        // TST-005 I-6: the space comes back, and the flush succeeds. Entries go on being applied
        List<LogEntry> entries = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            entries.add(put(i, i));
        }
        int full = 0;
        for (long room = 0; ; room += 300) {
            StoreFixture fixture = fixture(3);
            fixture.start();
            fixture.write(true, entries);
            fixture.model().capacity(fixture.model().used() + room);
            try {
                fixture.store.flush();
                break; // There was room for the segment and for the new manifest beside the old one.
            } catch (IOException e) {
                full++;
            }
            assertNull(fixture.difference());
            assertEquals(List.of(), fixture.disk.list(StoreFixture.SEGMENTS));
            fixture.model().capacity(Long.MAX_VALUE);
            assertEquals(100, fixture.store.flush());
            assertNull(fixture.difference());
            fixture.close();
        }
        System.out.println("I-6: the disk filled up at " + full + " places of a flush");
        assertTrue(full > 10);
    }

    @Test
    void aFlushThatFailsThreeTimesIsToldToTheWriter() throws Exception {
        // DES-005, Failure handling: nothing at first, and an IOException after three failures in a row
        StoreFixture fixture = fixture(0);
        fixture.logs.settings = LogSettings.DEFAULT;
        fixture.start();
        fixture.model().failNext(1_000, (op, path) -> op == ModelDisk.Op.CREATE_DIRECTORY);
        AppliedEntry event = AppliedEntry.record(1, SegmentFixture.event(1, "event", 1 << 20).entry());
        long position = 0;
        IOException error = null;
        while (error == null) {
            try {
                position = fixture.store.apply(position + 1, List.of(event));
                assertTrue(position <= 64, "two memtables hold no more");
            } catch (IOException e) {
                error = e;
            }
        }
        assertEquals(64, position);
        assertEquals(position, fixture.store.position());
        assertTrue(error.getMessage().contains("could not be flushed"), error::toString);
        assertEquals(20_000_000_000L, fixture.clock().paused(), "10 s between two tries");
        fixture.store.close();
        fixture.log.close();
    }
}
