package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

/**
 * Runs a program on a log, stops it before each step of the disk, builds the disks that a power loss could
 * leave, and opens the log on each (TST-005, The crash simulator).
 */
final class LogCrashRun {

    /** What the program does to the log. It keeps the run told of what it expects. */
    interface Program {
        void run(Session session) throws IOException;
    }

    /** A log as it should be: all entries it ever had, and how many of them a power loss must not take. */
    private record Expected(List<LogEntry> entries, int durable) {
    }

    /** The log of one run, and what must be found after a stop at this moment. */
    static final class Session {

        final LogFixture fixture;
        ShardLog log;
        private Expected now = new Expected(List.of(), 0);
        /** The log before a cut that is not done yet, or null. */
        private Expected uncut;
        private long committed;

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
            committed = Math.max(committed, first - 3);
            log.append(first, more, committed, syncNow);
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

        /** The segments have the entries up to here, and nobody needs them: their files go. */
        void flushedTo(long position) {
            fixture.flushed = position; // The manifest is on disk before the log hears of it.
            log.flushedTo(position);
            log.notNeededBefore(position + 1);
            fixture.clock().run();
        }

        void idle(long nanos) {
            fixture.clock().advance(nanos);
        }

        /** The last position that the log records as committed; a cut never goes before it. */
        long committed() {
            return committed;
        }

        long written() {
            return now.entries().size();
        }
    }

    /** Stands in {@link Failure#kept} for the end of the process alone, with a power loss in the next run. */
    private static final String KILL = "kill";

    /**
     * One failure, with all that is needed to run it again.
     *
     * @param kept what came through the power loss, or {@link #KILL}
     */
    record Failure(long seed, int stop, String kept, String what) {

        @Override
        public String toString() {
            return what + "; stop " + stop + ", kept " + kept;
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
            ModelDisk whole = disk.afterKill();
            Random random = new Random(seed * 31 + stop);
            int choices = disk.openChoices();
            for (BitSet kept : ModelDisk.combinations(choices, draws, random)) {
                String what = check(session, whole, disk.afterPowerLoss(kept), disks++ % 16 == 0);
                if (what != null) {
                    return new Result(stop, disks, new Failure(seed, stop,
                            java.util.HexFormat.of().formatHex(kept.toByteArray()), what));
                }
            }
            // The process alone ends, the log goes on, and then the power fails: the next run must sync the rest.
            String lost = afterKill(session);
            if (lost != null) {
                return new Result(stop, disks, new Failure(seed, stop, KILL, lost));
            }
            if (!disk.isStopped()) {
                return new Result(stop, disks, null);
            }
        }
    }

    /** Runs exactly one case again: null when nothing is wrong. */
    String replay(int stop, String kept) throws Exception {
        Session session = runTo(stop);
        if (kept.equals(KILL)) {
            return afterKill(session);
        }
        return check(session, session.fixture.model().afterKill(), session.fixture.model()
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

    /**
     * Opens the log on this disk. Null when it is one the program may have left behind.
     *
     * @param whole the disk with everything that was written, to see what is missing on {@code disk}
     */
    private static String check(Session session, ModelDisk whole, ModelDisk disk, boolean goOn) throws IOException {
        LogFixture after = session.fixture.on(disk);
        String wrong = compare(session, whole, after);
        if (wrong != null) {
            return wrong;
        }
        String missed = damageIsFound(session, after);
        if (missed != null) {
            return missed;
        }
        return goOn ? goesOn(after) : null;
    }

    private static String compare(Session session, ModelDisk whole, LogFixture after) throws IOException {
        try (ShardLog log = after.open()) {
            LogReport report = log.report();
            if (report.state() == LogReport.State.DAMAGED) {
                return "a crash was taken for damage: " + report.damage().getMessage();
            }
            long from = after.flushed + 1;
            List<LogEntry> found = LogFixture.readAll(log, from);
            if (after.flushed + found.size() != report.position()) {
                return "the report says " + report.position() + ", and " + found.size() + " entries from " + from
                        + " on are there";
            }
            String told = reportFits(whole, after.model(), report);
            if (told != null) {
                return told;
            }
            if (report.commit() > report.position()) {
                return "the commit position " + report.commit() + " is after the last entry";
            }
            String wrong = fits(session.now, report, (int) after.flushed, found);
            return wrong == null || session.uncut != null
                    && fits(session.uncut, report, (int) after.flushed, found) == null ? null : wrong;
        }
    }

    private static String fits(Expected expected, LogReport report, int flushed, List<LogEntry> found) {
        int last = (int) report.position();
        if (last < expected.durable()) {
            return expected.durable() + " entries were durable, " + last + " are there";
        }
        if (last > expected.entries().size()) {
            return expected.entries().size() + " entries were written, " + last + " are there";
        }
        long term = last == 0 ? 0 : expected.entries().get(last - 1).term();
        if (report.term() != term) {
            return "the last entry has term " + term + ", the report says " + report.term();
        }
        return LogFixture.difference(expected.entries().subList(flushed, last), found);
    }

    /**
     * Compares the state and the end that the report names with what is on disk. It knows every sector that
     * was written, so it sees which ones are missing, and needs no checksum to decide.
     */
    private static String reportFits(ModelDisk whole, ModelDisk left, LogReport report) throws IOException {
        long newest = left.list(LogFixture.LOG).stream().filter(name -> name.matches("[0-9]+"))
                .mapToLong(Long::parseLong).max().orElseThrow();
        Path path = LogFixture.LOG.resolve(Long.toString(newest));
        byte[] bytes = left.content(path);
        ByteBuffer written = ByteBuffer.wrap(whole.content(path)).order(ByteOrder.LITTLE_ENDIAN);
        TreeMap<Integer, Boolean> groups = new TreeMap<>(); // Whether each group is there with all its sectors.
        TreeMap<Integer, Integer> starts = new TreeMap<>();
        int firstBad = Integer.MAX_VALUE;
        boolean anyAfter = false;
        for (int at = LogFormat.PAGE; at < bytes.length - LogFormat.PAGE; at += LogFormat.SECTOR) {
            int group = written.getInt(at);
            if (group == 0) {
                continue;
            }
            boolean there = !LogFormat.isZero(MemorySegment.ofArray(bytes).asSlice(at, LogFormat.SECTOR));
            groups.merge(group, there, Boolean::logicalAnd);
            if (written.getInt(at + 4) == 0) {
                starts.put(group, at + LogFormat.TAG);
            }
        }
        for (var group : groups.entrySet()) {
            if (!group.getValue()) {
                firstBad = group.getKey();
                break;
            }
        }
        for (int at = LogFormat.PAGE; at < bytes.length - LogFormat.PAGE; at += LogFormat.SECTOR) {
            anyAfter |= written.getInt(at) >= firstBad
                    && !LogFormat.isZero(MemorySegment.ofArray(bytes).asSlice(at, LogFormat.SECTOR));
        }
        LogReport.State state = anyAfter ? LogReport.State.INTERRUPTED : LogReport.State.INTACT;
        long last;
        if (firstBad != Integer.MAX_VALUE) {
            last = written.getLong(starts.get(firstBad) + 8) - 1;
        } else if (groups.isEmpty()) {
            last = written.getLong(48) - 1;
        } else {
            int start = starts.lastEntry().getValue();
            last = written.getLong(start + 8) + written.getInt(start + 4) - 1;
        }
        return report.state() == state && report.position() == last ? null
                : "the disk holds a log that is " + state + " up to " + last + ", the report says " + report;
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

    /** The next run syncs what the killed one left unsynced, before it writes anything and while it goes on. */
    private static String afterKill(Session session) throws IOException {
        LogFixture after = session.fixture.on(session.fixture.model().afterKill());
        List<LogEntry> all;
        try (ShardLog log = after.start()) {
            all = LogFixture.readAll(log, after.flushed + 1);
            log.sync();
            try (ShardLog again = after.on(after.model().afterPowerLoss(new BitSet())).open()) {
                String lost = again.report().state() == LogReport.State.DAMAGED ? again.report().toString()
                        : LogFixture.difference(all, LogFixture.readAll(again, after.flushed + 1));
                if (lost != null) {
                    return "synced after a kill, and then the power failed: " + lost;
                }
            }
        }
        return goesOn(session.fixture.on(session.fixture.model().afterKill()));
    }

    /** The log takes entries again after the crash, and they are there after the next start. */
    private static String goesOn(LogFixture after) throws IOException {
        List<LogEntry> all;
        try (ShardLog log = after.start()) {
            all = new ArrayList<>(LogFixture.readAll(log, after.flushed + 1));
            List<LogEntry> more = LogFixture.entries(2, 700, 99);
            log.append(after.flushed + all.size() + 1L, more, 0, true);
            all.addAll(more);
        }
        LogFixture again = after.on(after.model().afterPowerLoss(new BitSet()));
        try (ShardLog log = again.open()) {
            if (log.report().state() != LogReport.State.INTACT) {
                return "after going on, the log is " + log.report();
            }
            String wrong = LogFixture.difference(all, LogFixture.readAll(log, again.flushed + 1));
            return wrong == null ? null : "after going on, " + wrong;
        }
    }
}
