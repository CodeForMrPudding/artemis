package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A disk that fails, or fills up, at each operation of a program that uses everything a log does (TST-005 I-1, I-6). */
class LogFaultTest {

    private static final long MINUTE = 60_000_000_000L;

    private interface Action {
        void run() throws IOException;
    }

    /** What a call threw, in the order of the program. */
    private enum Seen { NOTHING, TRY_AGAIN, DAMAGED, DISK_FULL, LOG_FAILED }

    /** The operation that failed first, and whether the file was still being made, so nothing depended on it. */
    private record Failed(ModelDisk.Op op, Path path, boolean beingMade) {

        boolean isState() {
            return path.getFileName().toString().startsWith("state");
        }
    }

    /** One run of the program. Each action that says "try again" is tried again, up to four times. */
    private static final class Run {
        final LogFixture fixture;
        final List<LogEntry> entries = new ArrayList<>();
        final List<Seen> seen = new ArrayList<>();
        ShardLog log;
        long durable;
        boolean ended;
        Runnable afterError = () -> { };

        Run() throws IOException {
            fixture = LogFixture.inMemory();
            fixture.memory = new LogMemory(Arena.ofAuto(), 0); // Every read goes to a file.
        }

        private void step(Action action) throws IOException {
            for (int attempt = 1; !ended; attempt++) {
                try {
                    action.run();
                    return;
                } catch (LogFailed e) {
                    seen.add(Seen.LOG_FAILED);
                    ended = true;
                } catch (DiskFull e) {
                    seen.add(Seen.DISK_FULL);
                } catch (Damaged e) {
                    seen.add(Seen.DAMAGED);
                } catch (IOException e) {
                    seen.add(Seen.TRY_AGAIN);
                }
                assertTrue(attempt < 5, "the program does not go on: " + seen);
                afterError.run();
            }
        }

        private void open() throws IOException {
            step(() -> {
                ShardLog opened = fixture.open();
                if (opened.report().damage() != null) {
                    opened.close();
                    throw opened.report().damage();
                }
                log = opened;
            });
            step(() -> log.startFileAt(entries.size() + 1L));
        }

        private void append(int count, int size, boolean syncNow) throws IOException {
            List<LogEntry> more = LogFixture.entries(count, size, entries.size() + 1L);
            step(() -> log.append(entries.size() + 1L, more, Math.max(0, entries.size() - 4), syncNow));
            if (!ended) {
                entries.addAll(more);
                durable = syncNow ? entries.size() : durable;
            }
        }

        private void sync() throws IOException {
            step(() -> durable = Math.max(durable, log.sync()));
        }

        private void readAll() throws IOException {
            step(() -> assertNull(LogFixture.difference(entries.subList((int) fixture.flushed, entries.size()),
                    LogFixture.readAll(log, fixture.flushed + 1))));
        }

        private void close() throws IOException {
            step(() -> log.close());
        }

        void program() throws IOException {
            open();
            append(1, 500, true);
            append(2, 700, false);
            sync();
            step(() -> log.writeState(new byte[]{1, 2, 3}));
            append(1, 9_000, true);
            append(1, 3_000, false);
            readAll();
            int cut = entries.size();
            step(() -> log.startFileAt(cut)); // Reads the term of the entry before it.
            if (!ended) {
                entries.removeLast();
                durable = Math.min(durable, entries.size());
            }
            append(1, 2_000, true);
            fixture.clock().advance(2_000_000_000L); // A closing group.
            append(2, 9_000, true);
            fixture.clock().run(); // The next file is prepared.
            if (!ended) {
                fixture.flushed = 3;
                log.flushedTo(3);
                log.notNeededBefore(4);
                fixture.clock().run();
            }
            sync(); // Reports what failed in the background.
            close();
            open();
            append(1, 100, true); // Deletes the prepared file of the run before, and syncs the whole log.
            step(() -> assertArrayEquals(new byte[]{1, 2, 3}, log.readState()));
            readAll();
            fixture.clock().advance(5 * MINUTE);
            append(1, 200, true);
            readAll();
        }

        /** Whatever failed: what was confirmed survives a power loss, and nothing looks like damage. */
        void check(String what) throws IOException {
            LogFixture after = fixture.on(fixture.model().afterPowerLoss(new BitSet()));
            try (ShardLog left = after.open()) {
                assertTrue(left.report().state() != LogReport.State.DAMAGED, () -> what + ": " + left.report());
                assertTrue(left.report().position() >= durable, () -> what + ": " + durable + " durable, " + left.report());
            }
            if (log != null) {
                log.close();
            }
            assertEquals(0, fixture.model().openFiles(), what + ": files were left open");
        }
    }

    /** Whether the file was only made so far: it has no sync yet, so no log depends on it. */
    private static boolean isBeingMade(ModelDisk disk, ModelDisk.Op failing, Path path) {
        boolean made = path.getFileName().toString().endsWith(".tmp");
        if (failing == ModelDisk.Op.CREATE) {
            return made;
        }
        List<ModelDisk.Step> steps = disk.steps(); // The last one is the one that fails now.
        for (ModelDisk.Step step : steps.subList(0, steps.size() - 1)) {
            if (step.path().equals(path) && step.op() == ModelDisk.Op.CREATE) {
                made = true;
            } else if (step.path().equals(path) && step.op() == ModelDisk.Op.SYNC) {
                made = false;
            }
        }
        return made;
    }

    /** Runs the program while its n-th operation, and those after it of the same kind on the same file, fail. */
    private static Failed runWithFault(int n, int times, Map<ModelDisk.Op, Integer> counts) throws IOException {
        Run run = new Run();
        ModelDisk disk = run.fixture.model();
        int[] left = {n};
        Failed[] failed = {null};
        disk.failNext(times, (op, path) -> {
            if (failed[0] != null) {
                return op == failed[0].op() && path.equals(failed[0].path());
            }
            if (--left[0] > 0) {
                return false;
            }
            failed[0] = new Failed(op, path, op != ModelDisk.Op.READ && op != ModelDisk.Op.OPEN
                    && isBeingMade(disk, op, path));
            return true;
        });
        run.program();
        if (failed[0] == null) {
            assertEquals(List.of(), run.seen);
            return null;
        }
        String what = "operation " + n + ", " + failed[0] + ", " + times + " times, seen " + run.seen;
        List<Seen> expected = switch (failed[0].op()) {
            // One failed read is repaired without a word; two are damage, and the third is repaired again.
            case READ -> times == 1 ? List.of() : List.of(Seen.DAMAGED);
            // Nothing is wrong with the data, so the same call works later.
            case OPEN -> java.util.Collections.nCopies(times, Seen.TRY_AGAIN);
            default -> failed[0].beingMade() && !failed[0].isState() || failed[0].op() == ModelDisk.Op.DELETE
                    ? null : List.of(Seen.LOG_FAILED);
        };
        if (expected != null) {
            assertEquals(expected, run.seen, what);
        } else {
            // Seen by the caller that needs the file, or by nobody when it was work in the background.
            assertTrue(run.seen.size() <= times && run.seen.stream().allMatch(s -> s == Seen.TRY_AGAIN), what);
            if (times == 1 && failed[0].op() == ModelDisk.Op.DELETE && !failed[0].path().toString().endsWith(".tmp")) {
                assertEquals(List.of(), run.seen, what);
            }
        }
        run.check(what);
        counts.merge(failed[0].op(), 1, Integer::sum);
        return failed[0];
    }

    @Test
    void eachOperationFailsOnceAndThreeTimes() throws Exception {
        // TST-005 I-1, C-20, REQ-009 AC1, AC3
        for (int times : new int[]{1, 3}) {
            Map<ModelDisk.Op, Integer> counts = new EnumMap<>(ModelDisk.Op.class);
            int n = 1;
            while (runWithFault(n, times, counts) != null) {
                n++;
            }
            System.out.println("I-1: each of " + (n - 1) + " operations failed " + times + " times: " + counts);
            for (ModelDisk.Op op : ModelDisk.Op.values()) {
                assertTrue(op == ModelDisk.Op.CREATE_DIRECTORY || counts.getOrDefault(op, 0) > 0, op + " never failed");
            }
        }
    }

    @Test
    void theDiskFillsUpAtEachStepAndSpaceReturns() throws Exception {
        // TST-005 I-6
        int full = 0;
        int ended = 0;
        for (int n = 1; ; n++) {
            Run run = new Run();
            ModelDisk disk = run.fixture.model();
            int[] left = {n};
            boolean[] state = {false};
            disk.failNext(1, (op, path) -> {
                if (op != ModelDisk.Op.READ && op != ModelDisk.Op.OPEN && --left[0] == 0) {
                    disk.capacity(disk.used());
                    state[0] = path.getFileName().toString().startsWith("state");
                }
                return false;
            });
            run.afterError = () -> disk.capacity(Long.MAX_VALUE);
            run.program();
            String what = "full from step " + n + ", seen " + run.seen;
            if (state[0] && run.ended) {
                // DES-005, Operations: `writeState` knows no other error.
                assertEquals(List.of(Seen.LOG_FAILED), run.seen, what);
                ended++;
            } else {
                assertTrue(run.seen.isEmpty() || run.seen.equals(List.of(Seen.DISK_FULL))
                        || run.seen.equals(List.of(Seen.LOG_FAILED)) && run.fixture.model().steps().stream()
                        .anyMatch(s -> s.path().getFileName().toString().startsWith("state")), what);
                full += run.seen.contains(Seen.DISK_FULL) ? 1 : 0;
            }
            run.check(what);
            if (left[0] > 0) {
                System.out.println("I-6: the disk filled up at each of " + (n - 1) + " steps; " + full
                        + " gave DiskFull, " + ended + " ended the log in writeState");
                assertTrue(full > 5);
                return;
            }
        }
    }

    @Test
    void aFileThatIsDeletedDuringTheFirstSyncIsLeftOut() throws Exception {
        // TST-005 U-12a, DES-005 Failure handling: the first sync after a start covers every file
        LogFixture before = LogFixture.inMemory();
        try (ShardLog log = before.start()) {
            for (int i = 1; i <= 9; i++) {
                log.append(i, LogFixture.entries(1, 9_000, i), i, true);
            }
        }
        for (int n = 1; n <= 4; n++) {
            LogFixture fixture = before.on(before.model().afterKill());
            fixture.flushed = 9;
            ShardLog log = fixture.open();
            log.startFileAt(10);
            int[] left = {n};
            fixture.model().failNext(1, (op, path) -> {
                if (op == ModelDisk.Op.OPEN && --left[0] == 0) {
                    log.flushedTo(9);
                    log.notNeededBefore(10);
                    fixture.clock().run();
                }
                return false;
            });
            assertEquals(9, log.sync());
            assertTrue(left[0] <= 0);
            assertEquals(10, log.append(10, LogFixture.entries(1, 10, 1), 9, true));
            log.close();
        }
    }

    @Test
    void oneRetryIsPlannedHoweverOftenDeletionFailsAndNoneRunsAfterClose() throws Exception {
        // TST-005 I-1: DES-005 names one try a minute
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        for (int i = 1; i <= 3; i++) {
            log.append(i, LogFixture.entries(1, 9_000, i), i, true);
        }
        fixture.clock().run();
        int[] tries = {0};
        fixture.model().failNext(1_000, (op, path) -> {
            boolean fails = op == ModelDisk.Op.DELETE && !path.toString().endsWith(".tmp");
            tries[0] += fails ? 1 : 0;
            return fails;
        });
        log.notNeededBefore(4);
        for (int i = 0; i < 10; i++) {
            log.flushedTo(2);
            fixture.clock().run();
        }
        assertEquals(10, tries[0]);
        fixture.clock().advance(5 * MINUTE);
        assertEquals(15, tries[0]);
        log.flushedTo(3);
        log.close();
        fixture.clock().advance(5 * MINUTE);
        assertEquals(15, tries[0]);
    }

    @Test
    void aMissingLogDirectoryIsDamage() throws Exception {
        // TST-005 U-6: every file is missing
        LogFixture fixture = new LogFixture(new ModelDisk().with(LogFixture.REPLICA), new ManualBackground());
        LogReport report = fixture.report();
        assertEquals(LogReport.State.DAMAGED, report.state());
        assertEquals(LogFixture.LOG, report.damage().file());
        assertNotNull(report.damage().getMessage());
        assertThrows(LogFailed.class, () -> fixture.open().startFileAt(1));
    }
}
