package io.artemis.storage;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The crash points of the log (TST-005 C-1 to C-7, C-20) and the mistakes the simulator must find. */
class LogCrashTest {

    private static final long SEED = 20261231L;

    /** The others need a store; {@link StoreCrashTest} finds them. */
    private static final List<Mistake> OF_THE_LOG = List.of(Mistake.RENAME_BEFORE_SYNC, Mistake.NO_DIRECTORY_SYNC,
            Mistake.LAST_PAGE_NOT_SYNCED, Mistake.CHANGED_BYTE_IS_INTERRUPTION);

    /** Small groups, new files, an idle time, and a second start, as `replication` uses them per write. */
    private static final LogCrashRun.Program PER_WRITE = session -> {
        session.start();
        for (int i = 0; i < 4; i++) {
            session.append(1 + i % 3, 300 + 200 * i, true);
            session.idle(1_000);
        }
        session.idle(1_100_000_000L);
        session.append(2, 100, true);
        session.log.close();
        session.start();
        for (int i = 0; i < 3; i++) {
            session.append(1, 900, true);
        }
    };

    /** Several groups between two syncs, so that later groups can arrive before earlier ones. */
    private static final LogCrashRun.Program GROUPED = session -> {
        session.start();
        for (int i = 0; i < 9; i++) {
            session.append(1, 50 + 400 * (i % 3), false);
            if (i % 3 == 2) {
                session.sync();
            }
            session.idle(1_000);
        }
    };

    /** Cuts of entries that are durable and of ones that are not. */
    private static final LogCrashRun.Program CUTS = session -> {
        session.start();
        session.append(4, 200, true);
        session.append(2, 200, false);
        session.cutAt(5);
        session.append(List.of(LogFixture.entry(2, 250, 77)), true);
        session.append(1, 400, true);
        session.cutAt(4);
        session.append(List.of(LogFixture.entry(3, 260, 78), LogFixture.entry(3, 10, 79)), true);
    };

    /**
     * A cut that leaves an older file without entries, and then deletions. The oldest file is then not the one
     * with the lowest position.
     */
    private static final LogCrashRun.Program CUT_AND_DELETE = session -> {
        session.start();
        session.append(2, 3_000, true);
        session.append(2, 3_000, true);
        session.append(2, 9_000, true);
        session.cutAt(4);
        session.append(List.of(LogFixture.entry(2, 3_000, 77), LogFixture.entry(2, 9_000, 78)), true);
        session.flushedTo(1);
        session.flushedTo(3);
        session.cutAt(5);
        session.append(List.of(LogFixture.entry(3, 9_000, 79), LogFixture.entry(3, 9_000, 80)), true);
        session.append(1, 9_000, true);
        session.flushedTo(6);
    };

    private static final Map<String, LogCrashRun.Program> PROGRAMS = programs();

    private static Map<String, LogCrashRun.Program> programs() {
        Map<String, LogCrashRun.Program> programs = new LinkedHashMap<>();
        programs.put("per-write", PER_WRITE);
        programs.put("grouped", GROUPED);
        programs.put("cuts", CUTS);
        programs.put("cut-and-delete", CUT_AND_DELETE);
        for (int n = 0; n < 12; n++) {
            programs.put("random-" + n, random(SEED + n));
        }
        return programs;
    }

    /** Appends, syncs, idle times, cuts, deletions and starts, drawn from a seed. */
    private static LogCrashRun.Program random(long seed) {
        return session -> {
            Random random = new Random(seed);
            session.start();
            for (int i = 0; i < 14; i++) {
                int what = random.nextInt(13);
                if (what < 7) {
                    session.append(1 + random.nextInt(4), random.nextInt(3_000), random.nextBoolean());
                } else if (what == 7) {
                    session.sync();
                } else if (what == 8) {
                    session.idle(random.nextInt(2) * 1_100_000_000L + 1);
                } else if (what == 9) {
                    session.log.close();
                    session.closed();
                    session.start();
                } else if (what < 12 && session.written() > session.committed() + 1) {
                    session.cutAt(session.committed() + 1 + random.nextInt((int) (session.written() - session.committed())));
                    session.append(List.of(LogFixture.entry(2 + i, random.nextInt(3_000), i)), true);
                } else if (session.committed() > session.fixture.flushed) {
                    session.sync(); // The manifest names a position only once the log is synced up to it.
                    session.flushedTo(session.committed());
                }
            }
        };
    }

    private static LogFixture fixture(String name) throws IOException {
        for (Mistake mistake : OF_THE_LOG) {
            if (mistake.name().equals(name)) {
                return LogFixture.inMemory().with(mistake);
            }
        }
        return LogFixture.inMemory();
    }

    private static LogCrashRun run(String name) {
        return new LogCrashRun(() -> fixture(name), PROGRAMS.getOrDefault(name, PER_WRITE), SEED);
    }

    /** The one command that runs a failed case again. */
    private static String replay(String name, LogCrashRun.Failure failure) {
        return failure + "; run again: ARTEMIS_CRASH=" + name + ":" + failure.stop() + ":" + failure.kept()
                + " ./gradlew :storage:test --tests '*LogCrashTest.replay' --rerun";
    }

    @Test
    void replay() throws Exception {
        // TST-005, The crash simulator: nothing to do unless ARTEMIS_CRASH names a case
        String wanted = System.getenv("ARTEMIS_CRASH");
        if (wanted != null) {
            String[] parts = wanted.split(":", -1);
            assertNull(run(parts[0]).replay(Integer.parseInt(parts[1]), parts[2]));
        }
    }

    @TestFactory
    Stream<DynamicTest> everyStopKeepsWhatWasConfirmed() throws Exception {
        // TST-005 C-1 to C-7, REQ-009 AC1, AC2, AC9, REQ-001 AC10: the programs share no state, so four run at a time
        List<Callable<LogCrashRun.Result>> tasks = PROGRAMS.keySet().stream()
                .map(name -> (Callable<LogCrashRun.Result>) () -> run(name).run()).toList();
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            List<Future<LogCrashRun.Result>> results = threads.invokeAll(tasks);
            Iterator<String> names = PROGRAMS.keySet().iterator();
            return results.stream().map(result -> {
                String name = names.next();
                return DynamicTest.dynamicTest(name, () -> {
                    LogCrashRun.Result found = result.get();
                    System.out.println("crash simulator, " + name + ": " + found.stops() + " stops, " + found.disks()
                            + " disks, seed " + SEED);
                    assertNull(found.failure(), () -> replay(name, found.failure()));
                    assertTrue(found.stops() > 20 && found.disks() > found.stops(), found::toString);
                });
            }).toList().stream();
        }
    }

    @TestFactory
    Stream<DynamicTest> theSimulatorFindsEveryMistake() {
        // TST-005 M-1, M-2, M-5, M-8: a failure must be found, and the replay must find it again
        return OF_THE_LOG.stream().map(mistake -> DynamicTest.dynamicTest(mistake.name(), () -> find(mistake)));
    }

    private static void find(Mistake mistake) throws Exception {
        LogCrashRun run = run(mistake.name());
        LogCrashRun.Result result = run.run();
        assertNotNull(result.failure(), "the simulator missed " + mistake);
        System.out.println(mistake + ": " + replay(mistake.name(), result.failure()));
        assertNotNull(run.replay(result.failure().stop(), result.failure().kept()));
    }

    // ---- The single crash points ----

    /** Runs to just before the n-th step that fits, and gives the disk that is left. */
    private static LogFixture stopBefore(ModelDisk.Op op, String name, int nth, boolean keepAll) throws Exception {
        LogFixture whole = LogFixture.inMemory();
        int from = whole.model().steps().size();
        twoFiles(whole);
        List<ModelDisk.Step> steps = whole.model().steps();
        int stop = -1;
        for (int i = from, seen = 0; i < steps.size() && stop < 0; i++) {
            if (steps.get(i).op() == op && steps.get(i).path().getFileName().toString().equals(name) && ++seen == nth) {
                stop = i + 1;
            }
        }
        assertTrue(stop > 0, "no such step: " + op + " " + name);
        LogFixture run = LogFixture.inMemory();
        run.model().stopBefore(stop);
        assertThrows(ModelDisk.Stopped.class, () -> twoFiles(run));
        return run.on(keepAll ? run.model().afterKill() : run.model().afterPowerLoss(new BitSet()));
    }

    /** A start in file 2, which takes two groups; the third goes to file 3. */
    private static void twoFiles(LogFixture fixture) throws IOException {
        ShardLog log = fixture.start();
        for (int i = 1; i <= 3; i++) {
            log.append(i, LogFixture.entries(1, 500, i), 0, true);
        }
    }

    @Test
    void aGroupThatIsNotSyncedIsInterruptedOrAbsent() throws Exception {
        // TST-005 C-1, REQ-009 AC2: two sectors of the second group, and each of them alone
        LogFixture run = LogFixture.inMemory();
        ShardLog log = run.start();
        log.append(1, LogFixture.entries(1, 500, 1), 0, true);
        log.append(2, LogFixture.entries(1, 500, 2), 0, false);
        assertEquals(2, run.model().openChoices());
        LogReport.State[] expected = {LogReport.State.INTACT, LogReport.State.INTERRUPTED,
                LogReport.State.INTERRUPTED, LogReport.State.INTACT};
        for (int kept = 0; kept < 4; kept++) {
            LogReport report = run.on(run.model().afterPowerLoss(BitSet.valueOf(new long[]{kept}))).report();
            assertEquals(expected[kept], report.state(), "kept " + kept);
            assertEquals(kept == 3 ? 2 : 1, report.position());
        }
    }

    @Test
    void aStopBeforeTheRenameLeavesTheOldFileOnly() throws Exception {
        // TST-005 C-2
        LogFixture left = stopBefore(ModelDisk.Op.RENAME, "3", 1, true);
        assertEquals(List.of("1", "2", "3.tmp"), left.model().list(LogFixture.LOG).stream().sorted().toList());
        assertEquals(new LogReport(LogReport.State.INTACT, 2, 1, 0, null), left.report());
        left.start().append(3, LogFixture.entries(1, 10, 9), 0, true);
        assertEquals(List.of("1", "2", "3"), left.model().list(LogFixture.LOG).stream().sorted().toList());
    }

    @Test
    void aStopBeforeTheDirectorySyncLeavesAUsableLog() throws Exception {
        // TST-005 C-3: with and without the new name. The third directory sync is the one after file 3
        for (boolean keepAll : new boolean[]{true, false}) {
            LogFixture left = stopBefore(ModelDisk.Op.SYNC_DIRECTORY, "log", 3, keepAll);
            assertEquals(keepAll, left.model().exists(LogFixture.LOG.resolve("3")));
            assertEquals(new LogReport(LogReport.State.INTACT, 2, 1, 0, null), left.report());
        }
    }

    @Test
    void aStopBeforeTheOldFileNamesTheNewOneUsesBoth() throws Exception {
        // TST-005 C-4: the last page of file 2 holds zeros, or the number. A file keeps the name it was opened with
        LogFixture zeros = stopBefore(ModelDisk.Op.SYNC, "2.tmp", 6, false);
        LogFixture number = stopBefore(ModelDisk.Op.SYNC, "2.tmp", 6, true);
        byte[] page = zeros.model().content(LogFixture.LOG.resolve("2"));
        assertEquals(0, page[page.length - LogFormat.PAGE]);
        page = number.model().content(LogFixture.LOG.resolve("2"));
        assertEquals(3, page[page.length - LogFormat.PAGE]);
        for (LogFixture left : List.of(zeros, number)) {
            assertEquals(new LogReport(LogReport.State.INTACT, 2, 1, 0, null), left.report());
            assertTrue(left.model().exists(LogFixture.LOG.resolve("3")));
        }
    }

    @Test
    void aStopBeforeTheFirstGroupOfANewFileEndsAfterTheLastConfirmedOne() throws Exception {
        // TST-005 C-5: writes to file 3 after its rename start with its first group
        LogFixture left = stopBefore(ModelDisk.Op.WRITE, "3.tmp", 3, true);
        assertEquals(new LogReport(LogReport.State.INTACT, 2, 1, 0, null), left.report());
        assertTrue(left.model().exists(LogFixture.LOG.resolve("3")));
    }

    @Test
    void deletedFilesNeverLeaveAGap() throws Exception {
        // TST-005 C-7, REQ-009 AC2: every stop while files 2 to 4 are deleted; file 1 went when file 2 replaced it
        for (int stop = 1; ; stop++) {
            LogFixture run = LogFixture.inMemory();
            ShardLog log = run.start();
            for (int i = 1; i <= 24; i++) {
                log.append(i, LogFixture.entries(1, 3_000, i), i, true);
            }
            run.clock().run();
            int before = run.model().steps().size();
            run.model().stopBefore(before + stop);
            run.flushed = 24;
            log.flushedTo(24);
            log.notNeededBefore(25);
            try {
                run.clock().run();
            } catch (ModelDisk.Stopped e) {
                // The disk is looked at below.
            }
            for (BitSet kept : ModelDisk.combinations(run.model().openChoices(), 100, new Random(stop))) {
                LogReport report = run.on(run.model().afterPowerLoss(kept)).report();
                assertEquals(new LogReport(LogReport.State.INTACT, 24, 1, 24, null), report, "stop " + stop + " " + kept);
            }
            if (!run.model().isStopped()) {
                assertEquals(1, run.model().list(LogFixture.LOG).stream().filter(n -> !n.endsWith(".tmp")).count());
                assertTrue(stop > 5, "files were deleted in " + stop + " steps");
                return;
            }
        }
    }

    @Test
    void aStartGoesOnWhenTheOldestFileBeginsAfterTheEnd() throws Exception {
        // TST-005 C-6, C-7: file 2 from 1, file 3 from 5, and file 4 cuts back to 2; then file 2 goes and a stop comes
        LogFixture run = LogFixture.inMemory();
        ShardLog log = run.start();
        log.append(1, LogFixture.entries(4, 2_000, 1), 0, true);
        log.append(5, LogFixture.entries(3, 9_000, 2), 0, true); // Does not fit in file 2.
        run.clock().run();
        log.startFileAt(2);
        log.append(2, List.of(LogFixture.entry(2, 100, 3)), 1, true);
        run.flushed = 1;
        log.flushedTo(1);
        log.notNeededBefore(2);
        int before = run.model().steps().size();
        run.model().stopBefore(before + 3); // After the deletion of file 2 and the sync of the directory.
        assertThrows(ModelDisk.Stopped.class, () -> run.clock().run());
        LogFixture after = run.on(run.model().afterPowerLoss(new BitSet()));
        assertEquals(List.of("3", "4"), after.disk.list(LogFixture.LOG).stream().filter(n -> !n.endsWith(".tmp"))
                .sorted().toList());
        assertEquals(new LogReport(LogReport.State.INTACT, 2, 2, 1, null), after.report());
        ShardLog again = after.start();
        assertEquals(3, again.append(3, LogFixture.entries(1, 10, 4), 2, true));
        assertEquals("log entry 1 is no longer kept, the first one kept is 2",
                assertThrows(NoLongerKept.class, () -> again.read(1, 1)).getMessage());
    }

    @Test
    void filesBeforeTheFirstNamedOneAreIgnoredAndDeleted() throws Exception {
        // TST-005 C-7, U-34
        LogFixture run = LogFixture.inMemory();
        twoFiles(run);
        LogFixture after = run.on(run.model().afterKill());
        after.firstLogFile = 3;
        after.flushed = 2;
        ShardLog log = after.start();
        assertEquals(3, log.report().position());
        assertTrue(after.model().exists(LogFixture.LOG.resolve("1")));
        log.deleteLeftovers();
        assertEquals(List.of("3"), after.model().list(LogFixture.LOG).stream().filter(n -> !n.endsWith(".tmp")).toList());
    }

    @Test
    void aFailedSyncEndsTheLogAndIsNotTriedAgain() throws Exception {
        // TST-005 C-20, REQ-009 AC1
        LogFixture run = LogFixture.inMemory();
        ShardLog log = run.start();
        log.append(1, LogFixture.entries(1, 100, 1), 0, true);
        log.append(2, LogFixture.entries(1, 100, 2), 0, false);
        run.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC);
        assertThrows(LogFailed.class, log::sync);
        int steps = run.model().steps().size();
        assertThrows(LogFailed.class, log::sync);
        assertThrows(LogFailed.class, () -> log.append(3, LogFixture.entries(1, 100, 3), 0, true));
        assertThrows(LogFailed.class, () -> log.read(1, 100));
        assertThrows(LogFailed.class, () -> log.startFileAt(3));
        assertThrows(LogFailed.class, log::readState);
        assertThrows(LogFailed.class, () -> log.writeState(new byte[1]));
        run.clock().advance(5_000_000_000L);
        assertThrows(LogFailed.class, log::close);
        log.close();
        assertEquals(steps, run.model().steps().size(), "something was written or synced after the failure");
        assertEquals(1, run.on(run.model().afterPowerLoss(new BitSet())).report().position());
    }
}
