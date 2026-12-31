package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

/**
 * Runs a program on a log, stops it before each step of the disk, builds the disks that a power loss could
 * leave, and opens the log on each (TST-005, The crash simulator).
 */
final class LogCrashRun {

    /** What the program does to the log. It keeps the run told of what it expects. */
    interface Program {
        void run(Session session) throws IOException;
    }

    /** A log as it should be: its entries, and how many of them a power loss must not take. */
    private record Expected(List<LogEntry> entries, int durable) {
    }

    /** The log of one run, and what must be found after a stop at this moment. */
    static final class Session {

        final LogFixture fixture;
        ShardLog log;
        private Expected now = new Expected(List.of(), 0);
        /** The log before a cut that is not done yet, or null. */
        private Expected uncut;

        private Session(LogFixture fixture) {
            this.fixture = fixture;
        }

        void start() throws IOException {
            log = fixture.start();
        }

        /** Appends entries, and counts them as durable when the log says so. */
        void append(int count, int size, boolean syncNow) throws IOException {
            List<LogEntry> more = LogFixture.entries(count, size, now.entries().size() + 1L);
            append(more, syncNow);
        }

        void append(List<LogEntry> more, boolean syncNow) throws IOException {
            List<LogEntry> all = new ArrayList<>(now.entries());
            all.addAll(more);
            long first = now.entries().size() + 1L;
            now = new Expected(all, now.durable());
            log.append(first, more, Math.max(0, first - 3), syncNow);
            uncut = null;
            if (syncNow) {
                now = new Expected(all, all.size());
            }
        }

        void sync() throws IOException {
            long durable = log.sync();
            now = new Expected(now.entries(), (int) Math.max(now.durable(), durable));
        }

        /** A close syncs what was written. */
        void closed() {
            now = new Expected(now.entries(), now.entries().size());
        }

        void cutAt(long position) throws IOException {
            log.startFileAt(position);
            uncut = now;
            now = new Expected(now.entries().subList(0, (int) position - 1),
                    (int) Math.min(now.durable(), position - 1));
        }

        void idle(long nanos) {
            fixture.clock().advance(nanos);
        }

        int durable() {
            return now.durable();
        }
    }

    /** One failure, with all that is needed to run it again. */
    record Failure(long seed, int stop, BitSet kept, String what) {

        @Override
        public String toString() {
            return what + "; run again with LogCrashRun.replay(program, " + seed + "L, " + stop + ", \""
                    + java.util.HexFormat.of().formatHex(kept.toByteArray()) + "\")";
        }
    }

    /** What a run covered. */
    record Result(int stops, long disks, Failure failure) {
    }

    private static final int DRAWS = 1_000;

    private final java.util.concurrent.Callable<LogFixture> fixtures;
    private final Program program;
    private final long seed;
    private final int draws;

    LogCrashRun(java.util.concurrent.Callable<LogFixture> fixtures, Program program, long seed) {
        this(fixtures, program, seed, DRAWS);
    }

    LogCrashRun(java.util.concurrent.Callable<LogFixture> fixtures, Program program, long seed, int draws) {
        this.fixtures = fixtures;
        this.program = program;
        this.seed = seed;
        this.draws = draws;
    }

    /** Tries every stop, and ends at the first failure. */
    Result run() throws Exception {
        long disks = 0;
        for (int stop = 1; ; stop++) {
            Session session = runTo(stop);
            ModelDisk disk = session.fixture.model();
            Random random = new Random(seed * 31 + stop);
            int choices = disk.openChoices();
            for (BitSet kept : ModelDisk.combinations(choices, draws, random)) {
                String what = check(session, disk.afterPowerLoss(kept), disks++ % 16 == 0);
                if (what != null) {
                    return new Result(stop, disks, new Failure(seed, stop, kept, what));
                }
            }
            if (!disk.isStopped()) {
                return new Result(stop, disks, null);
            }
        }
    }

    /** Runs exactly one case again: null when nothing is wrong. */
    String replay(int stop, String kept) throws Exception {
        Session session = runTo(stop);
        return check(session, session.fixture.model()
                .afterPowerLoss(BitSet.valueOf(java.util.HexFormat.of().parseHex(kept))), true);
    }

    private Session runTo(int stop) throws Exception {
        LogFixture fixture = fixtures.call();
        int before = fixture.model().steps().size();
        fixture.model().stopBefore(before + stop);
        Session session = new Session(fixture);
        try {
            program.run(session);
        } catch (ModelDisk.Stopped e) {
            // The program ends here.
        } catch (IOException | RuntimeException e) {
            if (!fixture.model().isStopped()) {
                throw e;
            }
        }
        return session;
    }

    /** Opens the log on this disk. Null when it is one the program may have left behind. */
    private static String check(Session session, ModelDisk disk, boolean goOn) throws IOException {
        LogFixture after = session.fixture.on(disk);
        String wrong = compare(session, after);
        if (wrong != null) {
            return wrong;
        }
        String missed = damageIsFound(session, after);
        if (missed != null) {
            return missed;
        }
        return goOn ? goesOn(after) : null;
    }

    private static String compare(Session session, LogFixture after) throws IOException {
        try (ShardLog log = after.open()) {
            LogReport report = log.report();
            if (report.state() == LogReport.State.DAMAGED) {
                return "a crash was taken for damage: " + report.damage().getMessage();
            }
            List<LogEntry> found = LogFixture.readAll(log, 1);
            if (found.size() != report.position()) {
                return "the report says " + report.position() + ", and " + found.size() + " entries are there";
            }
            if (report.commit() > report.position()) {
                return "the commit position " + report.commit() + " is after the last entry";
            }
            String wrong = fits(session.now, found);
            return wrong == null || session.uncut != null && fits(session.uncut, found) == null ? null : wrong;
        }
    }

    private static String fits(Expected expected, List<LogEntry> found) {
        if (found.size() < expected.durable()) {
            return expected.durable() + " entries were durable, " + found.size() + " are there";
        }
        if (found.size() > expected.entries().size()) {
            return expected.entries().size() + " entries were written, " + found.size() + " are there";
        }
        return LogFixture.difference(expected.entries().subList(0, found.size()), found);
    }

    /**
     * Damage after the crash must still be seen (REQ-009 AC3): the newest file is gone, or a byte of a durable
     * group in it changed. Only the pages that name a file, and its checksums, can tell.
     */
    private static String damageIsFound(Session session, LogFixture after) throws IOException {
        if (session.uncut != null) {
            return null;
        }
        ModelDisk disk = after.model();
        long newest = disk.list(LogFixture.LOG).stream().filter(name -> name.matches("[0-9]+"))
                .mapToLong(Long::parseLong).max().orElseThrow();
        Path path = LogFixture.LOG.resolve(Long.toString(newest));
        byte[] bytes = disk.content(path);
        long first = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(48);
        if (first > session.now.durable()) {
            return null; // Nothing durable is in it, so its loss takes nothing.
        }
        byte[] changed = bytes.clone();
        changed[LogFormat.PAGE + LogFormat.TAG + LogFormat.GROUP_HEADER + LogFormat.ENTRY_HEADER] ^= 1;
        disk.put(path, changed);
        if (after.report().state() != LogReport.State.DAMAGED) {
            return "a changed byte of a durable entry was not found";
        }
        disk.remove(path);
        if (after.report().state() != LogReport.State.DAMAGED) {
            return "file " + newest + " with durable entries is gone, and nothing says so";
        }
        disk.put(path, bytes);
        return null;
    }

    /** The log takes entries again after the crash, and they are there after the next start. */
    private static String goesOn(LogFixture after) throws IOException {
        List<LogEntry> all;
        try (ShardLog log = after.start()) {
            all = new ArrayList<>(LogFixture.readAll(log, 1));
            List<LogEntry> more = LogFixture.entries(2, 700, 99);
            log.append(all.size() + 1L, more, 0, true);
            all.addAll(more);
        }
        LogFixture again = after.on(after.model().afterPowerLoss(new BitSet()));
        try (ShardLog log = again.open()) {
            if (log.report().state() != LogReport.State.INTACT) {
                return "after going on, the log is " + log.report();
            }
            String wrong = LogFixture.difference(all, LogFixture.readAll(log, 1));
            return wrong == null ? null : "after going on, " + wrong;
        }
    }
}
