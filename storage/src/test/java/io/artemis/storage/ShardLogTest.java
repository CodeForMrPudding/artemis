package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Writing, syncing, cutting, keeping and reading a log (TST-005 U-1 to U-3, U-8 to U-12a, U-27a, I-1, I-6). */
class ShardLogTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long MILLI = 1_000_000L;

    private static List<String> files(LogFixture fixture) throws IOException {
        return fixture.disk.list(LogFixture.LOG).stream().sorted(java.util.Comparator.comparing(String::length)
                .thenComparing(java.util.Comparator.naturalOrder())).toList();
    }

    private static long sizeOf(LogFixture fixture, long number) {
        return fixture.model().content(LogFixture.LOG.resolve(Long.toString(number))).length;
    }

    /** What a power loss now would leave for sure. */
    private static long durable(LogFixture fixture) throws IOException {
        return fixture.on(fixture.model().afterPowerLoss(new BitSet())).report().position();
    }

    // ---- U-1, U-2 ----

    @Test
    void syncGivesAPositionOnlyOnceTheDiskHasIt() throws Exception {
        // TST-005 U-1, REQ-009 AC9
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        assertEquals(0, log.sync());
        assertEquals(1, log.append(1, LogFixture.entries(1, 10, 1), 0, false));
        assertEquals(4, log.append(2, LogFixture.entries(3, 200, 2), 1, false));
        assertEquals(0, durable(fixture));
        assertEquals(4, log.sync());
        assertEquals(4, durable(fixture));
        long syncs = fixture.syncs.get();
        assertEquals(4, log.sync());
        assertEquals(syncs, fixture.syncs.get(), "nothing new, so no sync");
        assertEquals(5, log.append(5, LogFixture.entries(1, 10, 3), 4, true));
        assertEquals(5, durable(fixture));
    }

    @Test
    void wrongUseThrowsUncheckedExceptions() throws Exception {
        // TST-005 U-1
        LogFixture fixture = LogFixture.inMemory();
        List<LogEntry> one = LogFixture.entries(1, 10, 1);
        ShardLog log = fixture.open();
        assertThrows(IllegalStateException.class, () -> log.append(1, one, 0, true));
        log.startFileAt(1);
        assertThrows(IllegalArgumentException.class, () -> log.append(2, one, 0, true));
        assertThrows(IllegalArgumentException.class, () -> log.append(0, one, 0, true));
        assertThrows(IllegalArgumentException.class, () -> log.append(1, List.of(), 0, true));
        assertThrows(IllegalArgumentException.class, () -> log.append(1, one, -1, true));
        assertThrows(IllegalArgumentException.class,
                () -> log.append(1, LogFixture.entries(3, 1 << 20, 1), 0, true), "3 MiB of bodies and their headers");
        assertThrows(IllegalArgumentException.class, () -> log.startFileAt(2));
        assertThrows(IllegalArgumentException.class, () -> log.read(2, 1));
        assertThrows(IllegalArgumentException.class, () -> log.read(0, 1));
        assertThrows(IllegalArgumentException.class, () -> log.read(1, 0));
        assertEquals(1, log.append(1, one, 0, true), "none of these harmed the log");
        log.close();
        log.close();
        assertThrows(IllegalStateException.class, () -> log.append(2, one, 0, true));
        assertThrows(IllegalStateException.class, log::sync);
        assertThrows(IllegalStateException.class, () -> log.read(1, 1));
        assertThrows(IllegalStateException.class, () -> log.startFileAt(2));
        assertThrows(IllegalStateException.class, log::readState);
        log.writeState(new byte[]{7}); // DES-005, Operations: this one still works.
    }

    @Test
    void entriesThatMustBeSyncedAtOnceAreSyncedUnderBothPolicies() throws Exception {
        // TST-005 U-2, REQ-009 AC5, AC9
        for (LogFixture fixture : List.of(LogFixture.inMemory(), LogFixture.inMemory().every(1_000))) {
            ShardLog log = fixture.start();
            log.append(1, LogFixture.entries(2, 100, 1), 0, true);
            assertEquals(2, durable(fixture));
            log.append(3, LogFixture.entries(1, 100, 1), 0, false);
            assertEquals(2, durable(fixture));
        }
    }

    @Test
    void aWriteIsConfirmedPerWriteOnlyAfterASyncThatCoversIt() throws Exception {
        // TST-005 U-2, REQ-009 AC1, AC5: `replication` calls sync before each confirmation
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        for (int i = 1; i <= 20; i++) {
            long position = log.append(i, LogFixture.entries(1, 700, i), 0, false);
            assertTrue(log.sync() >= position);
            assertEquals(position, durable(fixture));
            fixture.clock().run();
        }
    }

    // ---- U-3 ----

    @Test
    void backgroundSyncsStartHalfAnIntervalAfterTheLastOneBegan() throws Exception {
        // TST-005 U-3, REQ-009 AC5
        for (int interval : new int[]{1, 10, 1_000}) {
            LogFixture fixture = LogFixture.inMemory().every(interval);
            ShardLog log = fixture.start();
            log.sync();
            long began = fixture.clock().nanoTime();
            log.append(1, LogFixture.entries(1, 10, 1), 0, false);
            fixture.clock().advance(began + interval * MILLI / 2 - 1 - fixture.clock().nanoTime());
            assertEquals(0, durable(fixture), interval + " ms");
            fixture.clock().advance(1);
            assertEquals(1, durable(fixture), interval + " ms");
        }
    }

    @Test
    void aCutOfUnsyncedEntriesLeavesNoSyncToWaitFor() throws Exception {
        // TST-005 U-3, U-12: under an interval; without entries to sync, nothing may be planned again and again
        LogFixture fixture = LogFixture.inMemory().every(10);
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, true);
        log.append(2, LogFixture.entries(2, 10, 2), 0, false);
        log.startFileAt(2);
        long syncs = fixture.syncs.get();
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10),
                () -> fixture.clock().advance(SECOND));
        assertEquals(syncs, fixture.syncs.get());
        log.append(2, LogFixture.entries(1, 10, 3), 0, false);
        fixture.clock().advance(10 * MILLI);
        assertEquals(2, durable(fixture));
        // What lies before the cut and is not synced still waits for its sync.
        log.append(3, LogFixture.entries(2, 10, 4), 0, false);
        log.startFileAt(4);
        fixture.clock().advance(10 * MILLI);
        assertEquals(4, durable(fixture), "on disk the cut waits for the next append");
    }

    @Test
    void appendWaitsWhileAWriteWaitedLongerThanTheInterval() throws Exception {
        // TST-005 U-3, REQ-009 AC7: the sync in the background is held back
        LogFixture fixture = LogFixture.inMemory(LogSettings.DEFAULT).every(10); // One file takes all of it.
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, false);
        fixture.clock().passTime(10 * MILLI);
        log.append(2, LogFixture.entries(1, 10, 2), 0, false);
        assertEquals(0, durable(fixture), "exactly one interval is allowed");
        fixture.clock().passTime(1);
        log.append(3, LogFixture.entries(1, 10, 3), 0, false);
        assertEquals(3, durable(fixture), "append returned only after a sync");
    }

    @Test
    void aPowerLossTakesAtMostOneIntervalOfConfirmedWrites() throws Exception {
        // TST-005 U-3, REQ-009 AC7: random times, with background work that comes late or never
        Random random = new Random(20261231L);
        LogFixture fixture = LogFixture.inMemory().every(10);
        ShardLog log = fixture.start();
        List<Long> confirmed = new ArrayList<>();
        for (int i = 1; i <= 400; i++) {
            log.append(i, LogFixture.entries(1, random.nextInt(900), i), 0, false);
            confirmed.add(fixture.clock().nanoTime());
            long durable = durable(fixture);
            long now = fixture.clock().nanoTime();
            if (durable < i) {
                assertTrue(now - confirmed.get((int) durable) <= 10 * MILLI, "write " + (durable + 1) + " is too old");
            }
            if (random.nextInt(4) == 0) {
                fixture.clock().advance(random.nextInt(3) * MILLI);
            } else {
                fixture.clock().passTime(random.nextInt(4) * MILLI);
            }
        }
    }

    @Test
    void theEndOfTheProcessTakesNothingUnderInterval() throws Exception {
        // TST-005 U-3, REQ-009 AC9. SystemDiskTest ends a real process
        LogFixture fixture = LogFixture.inMemory().every(1_000);
        ShardLog log = fixture.start();
        List<LogEntry> entries = LogFixture.entries(5, 900, 1);
        for (int i = 0; i < 5; i++) {
            log.append(i + 1, List.of(entries.get(i)), 0, false);
        }
        ShardLog after = fixture.on(fixture.model().afterKill()).open();
        assertEquals(5, after.report().position());
        assertNull(LogFixture.difference(entries, LogFixture.readAll(after, 1)));
    }

    @Test
    void closingSyncsWhatWasWritten() throws Exception {
        // DES-007 step 2: at a clean stop the log is synced
        LogFixture fixture = LogFixture.inMemory().every(1_000);
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, false);
        log.close();
        assertEquals(1, durable(fixture));
    }

    // ---- U-8, U-9 ----

    @Test
    void filesDoubleFrom256KiBTo64MiB() throws Exception {
        // TST-005 U-8: with the sizes of DES-005
        LogFixture fixture = LogFixture.inMemory(LogSettings.DEFAULT);
        assertEquals(256 << 10, sizeOf(fixture, 1));
        fixture.memory = new LogMemory(Arena.ofAuto(), 0);
        ShardLog log = fixture.start();
        List<LogEntry> large = LogFixture.entries(1, 2_900_000, 1);
        long position = 1;
        for (; position <= 3; position++) {
            log.append(position, LogFixture.entries(1, 100_000, position), 0, false);
        }
        assertEquals(256 << 10, sizeOf(fixture, 2));
        assertEquals(512 << 10, sizeOf(fixture, 3));
        for (; files(fixture).stream().noneMatch(name -> name.equals("9")); position++) {
            log.append(position, large, position, false);
            log.sync();
        }
        // The first group of 2.9 MiB skips to a file of twice its size.
        assertEquals(8 << 20, sizeOf(fixture, 4));
        assertEquals(16 << 20, sizeOf(fixture, 5));
        assertEquals(32 << 20, sizeOf(fixture, 6));
        assertEquals(64 << 20, sizeOf(fixture, 7));
        assertEquals(64 << 20, sizeOf(fixture, 8));
        log.startSmallFile();
        assertEquals(256 << 10, sizeOf(fixture, 10), "the first flush after a quiet time");
        log.startSmallFile();
        assertFalse(files(fixture).contains("11"), "it is small already");
        log.append(position, LogFixture.entries(1, 10, 1), 0, true);
        log.close();
        fixture.start().append(position + 1, LogFixture.entries(1, 10, 1), 0, true);
        assertEquals(256 << 10, sizeOf(fixture, 11), "a start");
    }

    @Test
    void theNextFileIsReadyOnceHalfOfTheCurrentOneIsUsed() throws Exception {
        // TST-005 U-9: file 2 has 16 KiB, so it is half used after its first page and one group
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, true);
        fixture.clock().run();
        assertEquals(List.of("2"), files(fixture));
        log.append(2, LogFixture.entries(1, 10, 1), 0, true);
        assertEquals(List.of("2"), files(fixture), "not on the thread that writes");
        fixture.clock().run();
        assertEquals(List.of("2", "3.tmp"), files(fixture));
        Path next = LogFixture.LOG.resolve("3.tmp");
        assertArrayEquals(new byte[32 << 10], fixture.model().content(next));
        assertEquals(new ModelDisk.Step(ModelDisk.Op.SYNC, next), fixture.model().steps().getLast());
        int steps = fixture.model().steps().size();
        log.append(3, LogFixture.entries(1, 10, 1), 0, true);
        assertEquals(List.of("2", "3"), files(fixture));
        assertTrue(fixture.model().steps().subList(steps, fixture.model().steps().size()).stream()
                .noneMatch(step -> step.op() == ModelDisk.Op.CREATE), "the prepared file was used");
    }

    // ---- U-10 ----

    /** The groups of the newest file: type, first, synced and commit position. */
    private static List<List<Long>> groups(LogFixture fixture, long file) {
        ByteBuffer bytes = ByteBuffer.wrap(fixture.model().content(LogFixture.LOG.resolve(Long.toString(file))))
                .order(ByteOrder.LITTLE_ENDIAN);
        List<List<Long>> groups = new ArrayList<>();
        for (int at = LogFormat.PAGE; at < bytes.capacity() - LogFormat.PAGE; at += LogFormat.PAGE) {
            if (bytes.getInt(at) != 0 && bytes.getInt(at + 4) == 0) {
                groups.add(List.of((long) bytes.getInt(at + 8), bytes.getLong(at + 16), bytes.getLong(at + 24),
                        bytes.getLong(at + 32)));
            }
        }
        return groups;
    }

    @Test
    void oneClosingGroupIsWrittenWhenNothingIsAppendedForASecond() throws Exception {
        // TST-005 U-10
        LogFixture fixture = LogFixture.inMemory(new LogSettings(256 << 10, 1 << 20, SECOND, 1 << 30, 8 << 20,
                60 * SECOND, Set.of())).every(10);
        ShardLog log = fixture.start();
        for (int i = 1; i <= 5; i++) {
            log.append(i, LogFixture.entries(1, 10, i), i - 1, false);
            fixture.clock().advance(900 * MILLI);
        }
        assertEquals(5, groups(fixture, 2).size(), "none while entries keep coming");
        fixture.clock().advance(100 * MILLI);
        assertEquals(6, groups(fixture, 2).size());
        assertEquals(List.of(2L, 6L, 5L, 4L), groups(fixture, 2).getLast());
        fixture.clock().advance(10 * SECOND);
        assertEquals(6, groups(fixture, 2).size(), "written once");
        assertEquals(0, fixture.model().openChoices(), "and synced");
        log.append(6, LogFixture.entries(1, 10, 6), 5, false);
        fixture.clock().advance(2 * SECOND);
        assertEquals(List.of(2L, 7L, 6L, 5L), groups(fixture, 2).getLast());
        assertEquals(new LogReport(LogReport.State.INTACT, 6, 1, 5, null), fixture.report());
    }

    // ---- U-11 ----

    private static LogFixture withKeep(long keepBytes) throws IOException {
        return LogFixture.inMemory(new LogSettings(16 << 10, 16 << 10, SECOND, keepBytes, 0, 60 * SECOND, Set.of()));
    }

    @Test
    void aFileGoesOnlyWhenItIsFlushedAndNotNeeded() throws Exception {
        // TST-005 U-11: two entries for each file from file 2 on
        LogFixture fixture = withKeep(1 << 30);
        ShardLog log = fixture.start();
        for (int i = 1; i <= 9; i++) {
            log.append(i, LogFixture.entries(1, 10, i), i, true);
        }
        fixture.clock().run();
        // File 1 holds no entry any more, so it needs nothing to go.
        assertEquals(List.of("2", "3", "4", "5", "6"), complete(fixture));
        log.flushedTo(5);
        fixture.clock().run();
        assertEquals(List.of("2", "3", "4", "5", "6"), complete(fixture), "`replication` may need them");
        log.notNeededBefore(4);
        fixture.clock().run();
        assertEquals(List.of("3", "4", "5", "6"), complete(fixture), "entry 4 is in file 3");
        log.notNeededBefore(100);
        fixture.clock().run();
        assertEquals(List.of("4", "5", "6"), complete(fixture), "entry 6 is in file 4 and not flushed");
        NoLongerKept gone = assertThrows(NoLongerKept.class, () -> log.read(4, 1));
        assertEquals("log entry 4 is no longer kept, the first one kept is 5", gone.getMessage());
        assertEquals(5, log.read(5, 1 << 20).size());
        log.flushedTo(9);
        fixture.clock().run();
        assertEquals(List.of("6"), complete(fixture), "the newest is never deleted");
    }

    private static List<String> complete(LogFixture fixture) throws IOException {
        return files(fixture).stream().filter(name -> !name.endsWith(".tmp")).toList();
    }

    @Test
    void aboveTheLimitFilesGoOnceTheyAreFlushed() throws Exception {
        // TST-005 U-11, ADR-016: 48 KiB are three files
        LogFixture fixture = withKeep(48 << 10);
        ShardLog log = fixture.start();
        for (int i = 1; i <= 11; i++) {
            log.append(i, LogFixture.entries(1, 10, i), i, true);
        }
        log.flushedTo(4);
        fixture.clock().run();
        assertEquals(List.of("4", "5", "6", "7"), complete(fixture), "over the limit, but not flushed");
        log.flushedTo(11);
        fixture.clock().run();
        assertEquals(List.of("5", "6", "7"), complete(fixture), "at the limit");
    }

    @Test
    void aFileThatCannotBeDeletedIsTriedAgain() throws Exception {
        // TST-005 I-1: DES-005 names one minute. Unlike other files it stays in place, where it is still read
        LogFixture fixture = withKeep(1 << 30);
        ShardLog log = fixture.start();
        for (int i = 1; i <= 5; i++) {
            log.append(i, LogFixture.entries(1, 10, i), i, true);
        }
        log.flushedTo(5);
        log.notNeededBefore(6);
        boolean[] fails = {true};
        fixture.model().failNext(1_000, (op, path) -> fails[0] && op == ModelDisk.Op.DELETE);
        fixture.clock().run();
        assertEquals(List.of("1", "2", "3", "4"), complete(fixture));
        assertEquals(5, log.read(1, 1 << 20).size(), "what was not deleted is still read");
        fixture.clock().advance(60 * SECOND);
        assertEquals(List.of("1", "2", "3", "4"), complete(fixture));
        fails[0] = false;
        fixture.clock().advance(60 * SECOND - 1);
        assertEquals(4, complete(fixture).size());
        fixture.clock().advance(1);
        assertEquals(1, complete(fixture).size());
    }

    // ---- U-12 ----

    @Test
    void readGivesEntriesWithTheirTermsAsManyAsAsked() throws Exception {
        // TST-005 U-12: from files, and the same from memory
        for (long memory : new long[]{0, 1 << 20}) {
            LogFixture fixture = LogFixture.inMemory();
            fixture.memory = new LogMemory(Arena.ofAuto(), memory);
            ShardLog log = fixture.start();
            List<LogEntry> all = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                List<LogEntry> group = List.of(LogFixture.entry(i, 1_000, 10 + i), LogFixture.entry(i, 500, 20 + i));
                log.append(all.size() + 1L, group, 0, true);
                all.addAll(group);
            }
            for (int first = 1; first <= 17; first++) {
                assertNull(LogFixture.difference(all.subList(first - 1, 16), log.read(first, 1 << 20)));
            }
            assertNull(LogFixture.difference(all.subList(2, 3), log.read(3, 1)), "at least one");
            assertNull(LogFixture.difference(all.subList(2, 4), log.read(3, 1_500)));
            assertNull(LogFixture.difference(all.subList(2, 4), log.read(3, 2_499)));
            assertNull(LogFixture.difference(all.subList(2, 5), log.read(3, 2_500)));
            assertEquals(memory == 0 ? 0 : 20, fixture.hits.sum());
            assertEquals(memory == 0 ? 20 : 0, fixture.misses.sum());
        }
    }

    @Test
    void aDamagedEntryIsNeverRead() throws Exception {
        // TST-005 U-12, REQ-009 AC3, AC8
        LogFixture fixture = LogFixture.inMemory();
        fixture.memory = new LogMemory(Arena.ofAuto(), 0);
        ShardLog log = fixture.start();
        for (int i = 1; i <= 4; i++) {
            log.append(i, LogFixture.entries(1, 100, i), 0, true);
        }
        Path path = LogFixture.LOG.resolve("3");
        byte[] bytes = fixture.model().content(path);
        bytes[LogFormat.PAGE + 100] ^= 4;
        fixture.model().put(path, bytes);
        Damaged damage = assertThrows(Damaged.class, () -> log.read(3, 1));
        assertEquals(path, damage.file());
        assertEquals(LogFormat.PAGE, damage.offset());
        assertEquals(1, log.read(2, 1).size(), "others are still read");
    }

    @Test
    void aCutStartsANewFileAndHidesWhatItReplaced() throws Exception {
        // TST-005 U-12
        for (long memory : new long[]{0, 1 << 20}) {
            LogFixture fixture = LogFixture.inMemory();
            fixture.memory = new LogMemory(Arena.ofAuto(), memory);
            ShardLog log = fixture.start();
            List<LogEntry> all = new ArrayList<>(LogFixture.entries(9, 900, 1));
            for (int i = 0; i < 9; i++) {
                log.append(i + 1, List.of(all.get(i)), 2, true);
            }
            byte[] before = fixture.model().content(LogFixture.LOG.resolve("3"));
            assertThrows(IllegalArgumentException.class, () -> log.startFileAt(2), "entry 2 is committed");
            log.startFileAt(4);
            assertNull(LogFixture.difference(all.subList(0, 3), LogFixture.readAll(log, 1)));
            assertThrows(IllegalArgumentException.class, () -> log.append(10, all.subList(0, 1), 2, true));
            assertEquals(9, fixture.report().position(), "on disk the cut waits for the next append");
            LogEntry other = LogFixture.entry(5, 40, 99);
            log.append(4, List.of(other), 2, true);
            List<LogEntry> expected = new ArrayList<>(all.subList(0, 3));
            expected.add(other);
            assertNull(LogFixture.difference(expected, LogFixture.readAll(log, 1)));
            byte[] after = fixture.model().content(LogFixture.LOG.resolve("3"));
            assertArrayEquals(java.util.Arrays.copyOf(before, before.length - LogFormat.PAGE),
                    java.util.Arrays.copyOf(after, after.length - LogFormat.PAGE), "nothing is overwritten");
            LogFixture again = fixture.on(fixture.model().afterPowerLoss(new BitSet()));
            again.memory = fixture.memory;
            ShardLog reopened = again.start();
            assertEquals(new LogReport(LogReport.State.INTACT, 4, 5, 2, null), reopened.report());
            assertNull(LogFixture.difference(expected, LogFixture.readAll(reopened, 1)));
            // A cut that leaves nothing of a term takes the term before it into the new file.
            reopened.startFileAt(4);
            reopened.append(4, List.of(LogFixture.entry(6, 1, 1)), 2, true);
            long newest = Long.parseLong(complete(again).getLast());
            assertEquals(1, ByteBuffer.wrap(again.model().content(LogFixture.LOG.resolve(Long.toString(newest))))
                    .order(ByteOrder.LITTLE_ENDIAN).getLong(56));
        }
    }

    @Test
    void everyStartUsesANewFile() throws Exception {
        // TST-005 U-12, U-12b: made with the first append, so a start without writes costs nothing
        LogFixture fixture = LogFixture.inMemory();
        for (int start = 0; start < 3; start++) {
            fixture.start().close();
            assertEquals(List.of("1"), files(fixture));
        }
        for (int start = 1; start <= 3; start++) {
            try (ShardLog log = fixture.start()) {
                log.append(start, LogFixture.entries(1, 10, start), 0, true);
            }
            assertTrue(files(fixture).contains(Integer.toString(start + 1)));
        }
    }

    // ---- U-12a ----

    @Test
    @Timeout(120)
    void readersSeeWholeGroupsWhileTheLogIsWritten() throws Exception {
        // TST-005 U-12a: real threads, small files, deletions, cuts of the last entries, and the interval policy
        // Once every read goes to files, and once most find the last 192 KiB in memory.
        for (long memory : new long[]{0, 256 << 10}) {
            try (BackgroundThreads threads = new BackgroundThreads(2)) {
                LogFixture made = LogFixture.inMemory(new LogSettings(16 << 10, 64 << 10, 50 * MILLI, 128 << 10,
                        256 << 10, SECOND, Set.of()));
                LogFixture fixture = new LogFixture(made.disk, threads).every(1);
                fixture.settings = made.settings;
                fixture.memory = new LogMemory(Arena.ofAuto(), memory);
                ShardLog log = fixture.start();
                AtomicBoolean done = new AtomicBoolean();
                AtomicReference<Throwable> wrong = new AtomicReference<>();
                java.util.concurrent.atomic.AtomicLong last = new java.util.concurrent.atomic.AtomicLong();
                // The term of an entry counts the cuts before it was written; cutAt[t] is where cut t was made.
                java.util.concurrent.atomic.AtomicLongArray cutAt = new java.util.concurrent.atomic.AtomicLongArray(100_000);
                java.util.concurrent.atomic.AtomicInteger cutsDone = new java.util.concurrent.atomic.AtomicInteger();
                java.util.concurrent.atomic.LongAdder read = new java.util.concurrent.atomic.LongAdder();
                List<Thread> readers = new ArrayList<>();
                for (int r = 0; r < 4; r++) {
                    Random random = new Random(r);
                    readers.add(Thread.ofPlatform().start(() -> {
                        while (!done.get() && wrong.get() == null) {
                            int cutsSeen = cutsDone.get();
                            long end = last.get();
                            long first = Math.max(1, end - random.nextInt(300));
                            try {
                                List<LogEntry> entries = first > end ? List.of() : log.read(first, 1 + random.nextInt(40_000));
                                for (int i = 0; i < entries.size(); i++) {
                                    check(entries.get(i), first + i);
                                    for (long t = i == 0 ? Long.MAX_VALUE : entries.get(i - 1).term() + 1;
                                            t <= entries.get(i).term(); t++) {
                                        assertTrue(cutAt.get((int) t) > first + i - 1, "a cut entry before a new one");
                                    }
                                }
                                read.add(entries.size());
                            } catch (IllegalArgumentException e) {
                                // Allowed when a cut came between choosing the position and reading it.
                                if (cutsDone.get() == cutsSeen) {
                                    wrong.compareAndSet(null, e);
                                }
                            } catch (NoLongerKept e) {
                                // Allowed: the file was deleted.
                            } catch (Throwable e) {
                                wrong.compareAndSet(null, e);
                            }
                        }
                    }));
                }
                Random random = new Random(20261231L);
                long position = 0;
                long until = System.nanoTime() + 4 * SECOND;
                int cuts = 0;
                while (System.nanoTime() < until && wrong.get() == null) {
                    if (position > 20 && random.nextInt(200) == 0) {
                        long cut = position - random.nextInt(5);
                        last.set(cut - 1);
                        cutAt.set(++cuts, cut);
                        cutsDone.set(cuts);
                        log.startFileAt(cut);
                        position = cut - 1;
                    }
                    List<LogEntry> group = new ArrayList<>();
                    for (int i = 0, n = 1 + random.nextInt(5); i < n; i++) {
                        group.add(known(cuts, position + 1 + i, random.nextInt(2_000)));
                    }
                    position = log.append(position + 1, group, Math.max(0, position - 10), random.nextInt(20) == 0);
                    last.set(position);
                    log.flushedTo(Math.max(0, position - 40));
                    log.notNeededBefore(Math.max(0, position - 100));
                }
                done.set(true);
                for (Thread reader : readers) {
                    reader.join();
                }
                if (wrong.get() != null) {
                    throw new AssertionError("a reader failed", wrong.get());
                }
                log.close();
                System.out.println("U-12a: " + position + " entries, " + cuts + " cuts, " + read.sum()
                        + " entries read, " + fixture.hits.sum() + " hits, " + fixture.misses.sum() + " misses");
                assertTrue(position > 1_000 && read.sum() > 1_000 && cuts > 0);
                // Without memory, only an entry without a body can be kept.
                assertTrue(memory == 0 ? fixture.hits.sum() < 100 : fixture.hits.sum() > 1_000);
                assertTrue(fixture.misses.sum() > 1_000);
            }
        }
    }

    @Test
    @Timeout(60)
    void aCutAndAnAppendDuringAReadFromMemoryShowNoPartOfAGroup() throws Exception {
        // TST-005 U-12a: the read has its end, and before it reaches the entries, a longer group replaces them
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(10, 10, 1), 0, true);
        List<LogEntry> group = LogFixture.entries(5, 10, 2);
        java.lang.reflect.Field field = ShardLog.class.getDeclaredField("lastEntries");
        field.setAccessible(true);
        AtomicReference<List<LogEntry>> found = new AtomicReference<>();
        Thread reader;
        synchronized (field.get(log)) { // Its methods are synchronized, so the reader stops at them.
            reader = Thread.ofPlatform().start(() -> {
                try {
                    found.set(log.read(8, Long.MAX_VALUE));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            while (reader.getState() != Thread.State.BLOCKED) {
                Thread.onSpinWait();
            }
            log.startFileAt(8);
            log.append(8, group, 7, true);
        }
        reader.join();
        assertNull(LogFixture.difference(group, found.get()));
        log.close();
    }

    @Test
    @Timeout(60)
    void aCutFindsTheRightFileWhileTheOldestIsDeleted() throws Exception {
        // TST-005 U-12, U-12a: many tries, because nothing can stop the cut between two looks at the files
        AtomicReference<ManualBackground> clock = new AtomicReference<>();
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        AtomicBoolean done = new AtomicBoolean();
        Thread deleter = Thread.ofPlatform().daemon().start(() -> {
            while (!done.get()) {
                ManualBackground now = clock.get();
                if (now != null) {
                    try {
                        now.run();
                    } catch (Throwable e) {
                        wrong.set(e);
                    } finally {
                        clock.set(null);
                    }
                }
            }
        });
        List<LogEntry> entries = LogFixture.entries(1, 9_000, 1);
        for (int round = 0; round < 100_000 && wrong.get() == null; round++) {
            LogFixture fixture = LogFixture.inMemory();
            ShardLog log = fixture.start();
            for (int i = 1; i <= 3; i++) {
                log.append(i, entries, 0, false);
            }
            fixture.clock().run();
            log.notNeededBefore(3);
            log.flushedTo(2); // The first two entries fill a file, so it goes, and the third starts the next one.
            clock.set(fixture.clock());
            for (int i = 0; i < round % 40; i++) { // Moves the cut along the deletion.
                Thread.onSpinWait();
            }
            try {
                log.startFileAt(3);
            } catch (Throwable e) {
                wrong.set(e);
            }
            while (clock.get() != null) {
                Thread.onSpinWait();
            }
            log.close();
        }
        done.set(true);
        deleter.join();
        assertNull(wrong.get(), () -> "a cut failed: " + wrong.get());
    }

    /** An entry whose bytes follow from its position and its size, whoever wrote it. */
    private static LogEntry known(long position, int size) {
        return known(1, position, size);
    }

    private static LogEntry known(long term, long position, int size) {
        byte[] body = new byte[size];
        for (int i = 0; i < size; i++) {
            body[i] = (byte) (position * 31 + i);
        }
        return new LogEntry(term, size, java.lang.foreign.MemorySegment.ofArray(body));
    }

    private static void check(LogEntry entry, long position) {
        assertEquals(entry.type(), entry.body().byteSize());
        assertEquals(-1, entry.body().mismatch(known(position, entry.type()).body()));
    }

    // ---- U-27a ----

    @Test
    void theLastEntriesAreReadFromMemory() throws Exception {
        // TST-005 U-27a, U-28, REQ-015 AC1: 192 KiB for each log, so two pieces and up to 1,024 entries
        LogFixture fixture = LogFixture.inMemory(new LogSettings(1 << 20, 1 << 20, SECOND, 1 << 30, 192 << 10,
                60 * SECOND, Set.of()));
        ShardLog log = fixture.start();
        for (int i = 1; i <= 300; i++) {
            log.append(i, List.of(known(i, 1_000)), 0, false);
        }
        check(log.read(300, 1).getFirst(), 300);
        check(log.read(200, 1).getFirst(), 200);
        assertEquals(2, fixture.hits.sum());
        assertEquals(0, fixture.misses.sum());
        check(log.read(100, 1).getFirst(), 100);
        assertEquals(1, fixture.misses.sum());
        assertEquals(128 << 10, fixture.memory.usedBytes());
        log.close();
        assertEquals(0, fixture.memory.usedBytes());
    }

    @Test
    void smallEntriesCountWithWhatTheyTakeOnTheHeap() {
        // TST-005 U-28 for the log: entries without a body need no piece, and there is a limit all the same
        for (int size : new int[]{0, 30}) {
            LogMemory memory = new LogMemory(Arena.ofAuto(), 16L * LogMemory.PIECE);
            LogTail tail = new LogTail(memory, 1 << 20);
            for (int i = 1; i <= 300_000; i++) {
                tail.add(i, known(i, size));
            }
            int first = 1;
            while (tail.read(first, first, 1) == null) {
                first++;
            }
            int kept = 300_001 - first;
            assertTrue(kept * (long) LogTail.ENTRY + memory.usedBytes() <= 1 << 20, kept + " entries");
            assertTrue(kept > 10_000, kept + " entries");
            check(tail.read(300_000, 300_000, 1).getFirst(), 300_000);
            tail.close();
            assertEquals(0, memory.usedBytes());
        }
    }

    @Test
    void logsShareTheSupplyOfTheNode() throws Exception {
        // TST-005 U-28 for the log: a log that gets no piece drops its own oldest entries
        LogMemory memory = new LogMemory(Arena.ofAuto(), 3L * LogMemory.PIECE);
        LogTail first = new LogTail(memory, 1 << 20);
        LogTail second = new LogTail(memory, 1 << 20);
        for (int i = 1; i <= 120; i++) {
            first.add(i, known(i, 1_000));
        }
        assertEquals(2L * LogMemory.PIECE, memory.usedBytes());
        for (int i = 1; i <= 200; i++) {
            second.add(i, known(i, 1_000));
        }
        assertEquals(3L * LogMemory.PIECE, memory.usedBytes());
        assertNull(second.read(1, 200, 1));
        check(second.read(200, 200, 1).getFirst(), 200);
        check(first.read(1, 120, 1).getFirst(), 1);
        second.add(201, known(201, 2 * LogMemory.PIECE));
        assertNull(second.read(201, 201, 1), "it has no room, so nothing is kept");
        second.add(202, known(202, 10));
        check(second.read(202, 202, 1).getFirst(), 202);
        first.close();
        second.close();
        assertEquals(0, memory.usedBytes());
    }

    // ---- I-1, I-6 ----

    @Test
    void aReadThatFailsOnceIsRepairedAndTwiceIsDamage() throws Exception {
        // TST-005 I-1
        LogFixture fixture = LogFixture.inMemory();
        fixture.memory = new LogMemory(Arena.ofAuto(), 0);
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, true);
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.READ);
        assertEquals(1, log.read(1, 1).size());
        assertEquals(100 * MILLI, fixture.clock().paused());
        fixture.model().failNext(2, (op, path) -> op == ModelDisk.Op.READ);
        assertThrows(Damaged.class, () -> log.read(1, 1));
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.OPEN);
        IOException error = assertThrows(IOException.class, () -> log.read(1, 1));
        assertFalse(error instanceof Damaged, "a file that cannot be opened is not damage");
        assertEquals(1, log.read(1, 1).size());
    }

    @Test
    void aFullDiskRefusesAppendsAndHarmsNothing() throws Exception {
        // TST-005 I-6, U-37 for the log: the state FULL, and a disk that is full before the state says so
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 10, 1), 0, true);
        fixture.full.set(true);
        assertThrows(DiskFull.class, () -> log.append(2, LogFixture.entries(1, 10, 2), 0, true));
        fixture.full.set(false);
        log.append(2, LogFixture.entries(1, 10, 2), 0, true);
        for (long room : new long[]{0, 1, 10_000, (32 << 10) - 1}) {
            fixture.model().capacity(fixture.model().used() + room);
            assertThrows(DiskFull.class, () -> log.append(3, LogFixture.entries(1, 10, 3), 0, true));
            fixture.clock().run();
        }
        fixture.model().capacity(Long.MAX_VALUE);
        assertEquals(3, log.append(3, LogFixture.entries(1, 10, 3), 0, true));
        assertEquals(new LogReport(LogReport.State.INTACT, 3, 1, 0, null), fixture.report());

        LogFixture records = LogFixture.inMemory();
        records.full.set(true);
        ShardLog cluster = ShardLog.open(records.shared(), LogFixture.REPLICA, LogFixture.ID,
                new LogScan.Manifest(1, 1, 0), () -> 1, true);
        cluster.startFileAt(1);
        assertEquals(1, cluster.append(1, LogFixture.entries(1, 10, 1), 0, true), "the cluster records may go on");
    }
}
