package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;

/**
 * Runs a program on a whole replica, stops it before each step of the disk, and opens the replica on each disk
 * that a power loss could leave. Records and counts must equal those of a plain map that got the same entries
 * (TST-005, The crash simulator, I-3).
 */
final class StoreCrashRun {

    interface Program {
        void run(Session session) throws IOException;
    }

    /** One run, and what a stop at this moment may not take. */
    static final class Session {

        StoreFixture fixture;
        private long durable;
        private boolean checked = true;

        private Session(StoreFixture fixture) {
            this.fixture = fixture;
        }

        void start() throws IOException {
            fixture.start();
        }

        void write(boolean syncNow, LogEntry... entries) throws IOException {
            fixture.write(syncNow, List.of(entries));
            if (syncNow) {
                durable = fixture.entries.size();
            }
        }

        void flush() throws IOException {
            long flushed = fixture.store.flush();
            durable = Math.max(durable, flushed); // The log was synced up to there.
            fixture.log.notNeededBefore(flushed + 1);
            fixture.clock().run();
        }

        /** What another program covers already: a stop in here is not checked. */
        void unchecked(StoreFixture.Work work) throws IOException {
            checked = false;
            work.run();
            checked = true;
        }

        /** The work in the background, with an entry before each step it takes on the disk. */
        void compactWhile(int leastSteps, java.util.function.IntFunction<LogEntry> during) throws IOException {
            whileSteps(leastSteps, during, fixture.clock()::run);
        }

        /** A flush, with the entry for step n applied before the n-th step it takes on the disk, from 0. */
        void flushWhile(int leastSteps, java.util.function.IntFunction<LogEntry> during) throws IOException {
            whileSteps(leastSteps, during, this::flush);
        }

        private void whileSteps(int leastSteps, java.util.function.IntFunction<LogEntry> during,
                                StoreFixture.Work work) throws IOException {
            int[] steps = {0};
            Runnable end = StoreFixture.atEachStepOfAFlush(fixture.model(), () -> {
                int step = steps[0]++;
                write(step % 2 == 0, during.apply(step));
            });
            work.run();
            end.run();
            if (steps[0] < leastSteps) {
                throw new IllegalStateException("the work took only " + steps[0] + " steps");
            }
        }

        /** Fills the replica by a snapshot of one that has these entries, which begin with those here. */
        void receive(SentSnapshot sent) throws IOException {
            SnapshotTarget target = sent.write(fixture.store, 700);
            fixture.entries.clear();
            fixture.entries.addAll(sent.entries());
            Replica filled = target.finish();
            durable = fixture.entries.size();
            fixture.goOnWith(filled);
        }

        /** Empties the replica. What was there may be found until this returns, and not after. */
        void clear() throws IOException {
            durable = 0;
            Replica cleared = fixture.replica.clear(77, fixture.dimension, fixture.low, fixture.high);
            fixture.entries.clear();
            fixture.goOnWith(cleared);
        }

        void restart() throws IOException {
            fixture.close();
            durable = fixture.entries.size();
            fixture.start();
        }
    }

    record Result(int stops, long disks, String failure) {
    }

    private final Callable<StoreFixture> fixtures;
    private final Program program;
    private final long seed;
    private final int draws;

    StoreCrashRun(Callable<StoreFixture> fixtures, Program program, long seed, int draws) {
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
            if (!session.checked && disk.isStopped()) {
                continue;
            }
            Random random = new Random(seed * 31 + stop);
            for (BitSet kept : ModelDisk.combinations(disk.openChoices(), draws, random)) {
                String what = check(session, disk.afterPowerLoss(kept), disks++ % 8 == 0);
                if (what != null) {
                    return new Result(stop, disks, what + "; replay(" + stop + ", \""
                            + HexFormat.of().formatHex(kept.toByteArray()) + "\") with seed " + seed);
                }
            }
            String killed = check(session, disk.afterKill(), true);
            if (killed != null) {
                return new Result(stop, disks, killed + "; after a kill at stop " + stop + " with seed " + seed);
            }
            String lost = killedThenPowerLoss(session, disk.afterKill());
            if (lost != null) {
                return new Result(stop, disks, lost + "; after a kill at stop " + stop + ", a confirmed write and a "
                        + "power loss, with seed " + seed);
            }
            if (!disk.isStopped()) {
                return new Result(stop, disks, null);
            }
        }
    }

    /** Runs exactly one case again: null when nothing is wrong. */
    String replay(int stop, String kept) throws Exception {
        Session session = runTo(stop);
        return check(session, session.fixture.model().afterPowerLoss(BitSet.valueOf(HexFormat.of().parseHex(kept))), true);
    }

    private Session runTo(int stop) throws Exception {
        StoreFixture fixture = fixtures.call();
        fixture.model().stopBefore(fixture.model().steps().size() + stop);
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
        if (fixture.store != null) {
            fixture.store.close(); // Its memory goes back to the supply. This writes nothing.
        }
        return session;
    }

    private static String check(Session session, ModelDisk disk, boolean goOn) throws IOException {
        try {
            return tryDisk(session, disk, goOn);
        } catch (AssertionError e) {
            return e.toString(); // A start that did not find an intact replica.
        }
    }

    private static String tryDisk(Session session, ModelDisk disk, boolean goOn) throws IOException {
        StoreFixture after = session.fixture.on(disk);
        try (Arena blocks = Arena.ofShared()) {
            after.cache = new BlockCache(blocks, after.background, 8L * BlockFormat.BLOCK);
            String wrong = compare(session, after);
            if (after.store != null) {
                after.store.close();
            }
            if (wrong != null || !goOn) {
                return wrong;
            }
            after.log.close();
        }
        StoreFixture again = session.fixture.on(after.model().afterPowerLoss(new BitSet()));
        again.entries.clear();
        again.entries.addAll(after.entries);
        try (Arena blocks = Arena.ofShared()) {
            again.cache = new BlockCache(blocks, again.background, 8L * BlockFormat.BLOCK);
            again.start();
            String wrong = again.store.position() == again.entries.size() ? again.difference() : "entries are missing";
            again.close();
            return wrong == null ? null : "after going on: " + wrong;
        }
    }

    private static String compare(Session session, StoreFixture after) throws IOException {
        Replica found = after.open();
        ReplicaReport report = found.report();
        if (report.state() == ReplicaReport.State.DAMAGED || report.state() == ReplicaReport.State.MISSING) {
            return "a crash was taken for damage: " + report;
        }
        if (report.position() < session.durable) {
            return session.durable + " entries were durable, " + report.position() + " are there";
        }
        after.store.close();
        after.log.close();
        long before = after.model().steps().size();
        after.start();
        if (after.store.position() > after.entries.size()) {
            return "there are more entries than were written";
        }
        after.entries.subList((int) after.store.position(), after.entries.size()).clear();
        String wrong = after.difference();
        if (wrong != null) {
            return wrong;
        }
        String left = leftovers(after);
        if (left != null) {
            return left;
        }
        // It goes on: entries, a flush, and everything again.
        writeMore(after, before);
        after.store.flush();
        return after.difference();
    }

    private static void writeMore(StoreFixture after, long seed) throws IOException {
        if (after.dimension == 0) {
            after.write(true, List.of(StoreFixture.record(SegmentFixture.event(200, "more", 10)),
                    StoreFixture.raiseLow(103)));
        } else {
            after.write(true, List.of(StoreFixture.record(SegmentFixture.put(3, "more", after.dimension, seed)),
                    StoreFixture.delete(1, "key-1")));
        }
    }

    /**
     * The next run finds everything that the killed one wrote, and confirms more. Nothing of it may be lost then,
     * although the killed one may have left a name unsynced. There is no flush, because it would sync them.
     */
    private static String killedThenPowerLoss(Session session, ModelDisk disk) throws IOException {
        StoreFixture after = session.fixture.on(disk);
        try (Arena blocks = Arena.ofShared()) {
            after.cache = new BlockCache(blocks, after.background, 8L * BlockFormat.BLOCK);
            after.start();
            after.entries.subList((int) after.store.position(), after.entries.size()).clear();
            writeMore(after, 1);
            after.store.close();
        }
        StoreFixture again = session.fixture.on(after.model().afterPowerLoss(new BitSet()));
        again.entries.clear();
        again.entries.addAll(after.entries);
        try (Arena blocks = Arena.ofShared()) {
            again.cache = new BlockCache(blocks, again.background, 8L * BlockFormat.BLOCK);
            again.start();
            String wrong = again.store.position() == again.entries.size() ? again.difference()
                    : again.entries.size() + " entries were confirmed, " + again.store.position() + " are there";
            again.close();
            return wrong;
        } catch (AssertionError e) {
            return e.toString(); // The start found damage.
        }
    }

    private static String leftovers(StoreFixture after) throws IOException {
        Manifest manifest = Manifest.decode(VersionedFile.read(after.disk, after.background, StoreFixture.MANIFEST,
                Manifest.KIND), StoreFixture.MANIFEST);
        List<String> named = manifest.segments().stream().map(s -> Long.toString(s.number())).sorted().toList();
        List<String> there = after.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList();
        if (after.disk.exists(StoreFixture.REPLICA.resolve("incoming"))) {
            return "a part of a snapshot is left";
        }
        return named.equals(there) && !after.disk.exists(StoreFixture.REPLICA.resolve("manifest.tmp")) ? null
                : "the manifest names " + named + ", and " + there + " are there";
    }
}
