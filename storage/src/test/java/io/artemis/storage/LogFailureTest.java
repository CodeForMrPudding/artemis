package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;

import static io.artemis.storage.NodeFixture.FIRST;
import static io.artemis.storage.NodeFixture.SECOND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005 C-18, C-20, C-20b: what follows when a log fails: the notice, and the mark in {@code state}. */
class LogFailureTest {

    private static final long SECOND_NANOS = 1_000_000_000L;
    private static final byte[] MARK = {9, 9, 9};
    private static final Path STATE = NodeFixture.directory(FIRST).resolve("state");

    // ---- writeState ----

    private static byte[] stateAfter(ModelDisk disk) throws IOException {
        NodeFixture after = NodeFixture.on(disk).open();
        try {
            return after.openReplica(FIRST).log().readState();
        } finally {
            after.storage.close();
        }
    }

    /** A replica whose log failed, and that nobody was told of yet. */
    private static Replica failed(NodeFixture node) throws IOException {
        node.open().create(FIRST);
        Replica replica = node.start(FIRST);
        NodeFixture.write(replica, 1);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC);
        assertThrows(LogFailed.class, () -> NodeFixture.write(replica, 2));
        return replica;
    }

    @Test
    void theMarkIsWrittenAfterTheLogFailed() throws Exception {
        // C-20, REQ-009 AC1, AC4: before and after `close`, and the log stays ended
        for (boolean closed : new boolean[]{false, true}) {
            NodeFixture node = NodeFixture.inMemory();
            Replica replica = failed(node);
            if (closed) {
                assertThrows(LogFailed.class, replica.log()::close);
                replica.log().close(); // Once more changes nothing.
            }
            replica.log().writeState(MARK);
            assertArrayEquals(MARK, stateAfter(node.model().afterPowerLoss(new BitSet())));
            assertThrows(LogFailed.class, replica.log()::readState);
            assertThrows(LogFailed.class, replica.log()::sync);
            assertThrows(LogFailed.class, () -> replica.log().append(3, List.of(NodeFixture.record(3)), 0, true));
            assertThrows(LogFailed.class, () -> replica.log().read(1, 1));
            assertThrows(LogFailed.class, () -> replica.log().startFileAt(1));
            replica.log().writeState(new byte[]{8});
            assertArrayEquals(new byte[]{8}, stateAfter(node.model().afterPowerLoss(new BitSet())));
        }
    }

    @Test
    void aCloseThatCannotOpenAFileLosesNothing() throws Exception {
        // C-20a, REQ-009 AC1: its sync has to open the files of an earlier run first
        NodeFixture node = NodeFixture.inMemory();
        node.policy = SyncPolicy.every(java.time.Duration.ofSeconds(1));
        node.open().create(FIRST);
        Replica first = node.start(FIRST);
        NodeFixture.write(first, 1);
        first.log().sync();
        NodeFixture.write(first, 2);
        NodeFixture after = NodeFixture.on(node.model().afterKill()).open();
        Replica replica = after.openReplica(FIRST);
        replica.store().close();
        after.model().failNext(1, (op, path) -> op == ModelDisk.Op.OPEN && inLog(path));
        IOException error = assertThrows(IOException.class, replica.log()::close);
        assertFalse(error instanceof LogFailed, error::toString);
        replica.log().close();
        after.clock().run();
        assertEquals(List.of(), after.told, "nothing is wrong with the log");
        for (BitSet kept : ModelDisk.combinations(after.model().openChoices(), 256, new Random(1))) {
            NodeFixture later = NodeFixture.on(after.model().afterPowerLoss(kept)).open();
            Replica again = later.openReplica(FIRST);
            assertTrue(again.report().position() >= 1, "kept " + kept + ": " + again.report());
            NodeFixture.begin(again);
            NodeFixture.check(again, again.store().position());
        }
    }

    @Test
    void theFirstSyncOfAStartCoversTheNamesOfTheReplica() throws Exception {
        // I-1, REQ-009 AC1: when it fails, nobody knows what a power loss would leave, so the log ends
        Path replica = NodeFixture.directory(FIRST);
        for (Path directory : List.of(replica.resolve("log"), replica, replica.getParent())) {
            NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
            Replica opened = node.openReplica(FIRST);
            node.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC_DIRECTORY && path.equals(directory));
            assertThrows(LogFailed.class, opened.log()::sync, directory::toString);
            assertThrows(LogFailed.class, opened.store()::start, directory::toString);
            node.clock().run();
            assertEquals(List.of(FIRST), node.told);
        }
        // A caller that forgets the sync gets it with `start`, before anything is deleted.
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        int before = node.model().steps().size();
        node.openReplica(FIRST).store().start();
        List<ModelDisk.Step> steps = node.model().steps().subList(before, node.model().steps().size());
        for (Path directory : List.of(replica.resolve("log"), replica, replica.getParent())) {
            assertTrue(steps.contains(new ModelDisk.Step(ModelDisk.Op.SYNC_DIRECTORY, directory)), steps::toString);
        }
        // The same for one that only appends: the leftover file goes after the names are safe.
        node = NodeFixture.inMemory().open().create(FIRST);
        Path leftover = replica.resolve("log").resolve("9.tmp");
        node.model().put(leftover, new byte[10]);
        before = node.model().steps().size();
        Replica opened = node.openReplica(FIRST);
        opened.log().startFileAt(1);
        opened.log().append(1, List.of(NodeFixture.record(1)), 0, true);
        steps = node.model().steps().subList(before, node.model().steps().size());
        int deleted = steps.indexOf(new ModelDisk.Step(ModelDisk.Op.DELETE, leftover));
        int synced = steps.indexOf(new ModelDisk.Step(ModelDisk.Op.SYNC_DIRECTORY, replica));
        assertTrue(synced >= 0 && synced < deleted, steps::toString);
    }

    @Test
    void aMarkThatCouldNotBeWrittenIsWrittenByALaterCall() throws Exception {
        // C-18, C-20: each step of the write fails, on a log that failed before and on a healthy one
        for (boolean healthy : new boolean[]{true, false}) {
            for (ModelDisk.Op op : new ModelDisk.Op[]{ModelDisk.Op.CREATE, ModelDisk.Op.WRITE, ModelDisk.Op.SYNC,
                    ModelDisk.Op.RENAME, ModelDisk.Op.OPEN, ModelDisk.Op.SYNC_DIRECTORY}) {
                NodeFixture node = NodeFixture.inMemory();
                Replica replica;
                if (healthy) {
                    node.open().create(FIRST);
                    replica = node.start(FIRST);
                    NodeFixture.write(replica, 1);
                } else {
                    replica = failed(node);
                }
                String what = op + " failed, the log was " + (healthy ? "healthy" : "ended");
                node.model().failNext(1, (failing, path) -> failing == op);
                IOException error = assertThrows(IOException.class, () -> replica.log().writeState(MARK), what);
                boolean nothingWritten = op == ModelDisk.Op.CREATE;
                assertEquals(!nothingWritten, error instanceof LogFailed, what);
                for (BitSet kept : ModelDisk.combinations(node.model().openChoices(), 64, new Random(1))) {
                    byte[] state = stateAfter(node.model().afterPowerLoss(kept));
                    assertTrue(java.util.Arrays.equals(state, NodeFixture.stateOf(FIRST))
                            || !nothingWritten && java.util.Arrays.equals(state, MARK), what + ", kept " + kept);
                }
                if (healthy && nothingWritten) {
                    replica.log().sync(); // The log is as it was.
                } else {
                    assertThrows(LogFailed.class, replica.log()::sync, what);
                }
                replica.log().writeState(MARK);
                assertArrayEquals(MARK, stateAfter(node.model().afterPowerLoss(new BitSet())), what);
                node.clock().run();
                assertEquals(healthy && nothingWritten ? List.of() : List.of(FIRST), node.told, what);
            }
        }
    }

    @Test
    void onlyTheNewestLogWritesTheState() throws Exception {
        // DES-005, Operations: two writers would use one temporary file
        NodeFixture node = NodeFixture.inMemory();
        Replica old = failed(node);
        old.store().close();
        assertThrows(LogFailed.class, old.log()::close);
        old.log().writeState(MARK);
        Replica opened = node.openReplica(FIRST);
        assertThrows(IllegalStateException.class, () -> old.log().writeState(new byte[]{1}));
        opened.log().writeState(new byte[]{2});
        Replica cleared = opened.clear(77, NodeFixture.DIMENSION, 0, -1);
        assertThrows(IllegalStateException.class, () -> opened.log().writeState(new byte[]{1}));
        assertThrows(IllegalStateException.class, () -> old.log().writeState(new byte[]{1}));
        cleared.log().writeState(new byte[]{3});
        assertArrayEquals(new byte[]{3}, cleared.log().readState());

        // A `clear` that fails leaves the old one in charge.
        NodeFixture.begin(cleared);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.CREATE && path.endsWith("manifest.tmp"));
        assertThrows(IOException.class, () -> cleared.clear(77, NodeFixture.DIMENSION, 0, -1));
        cleared.log().writeState(new byte[]{4});
        NodeFixture.write(cleared, 1);
        assertArrayEquals(new byte[]{4}, cleared.log().readState());
    }

    // ---- The notice ----

    @Test
    void nothingIsDeletedBeforeTheFirstSync() throws Exception {
        // REQ-009 AC2, DES-005 Keeping the log: also what `replication` asks for before it
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        Replica replica = node.start(FIRST);
        for (int i = 1; i <= 20; i++) {
            NodeFixture.write(replica, i);
        }
        replica.store().flush(); // No log file is deleted, because nobody said that it is not needed.
        NodeFixture after = NodeFixture.on(node.model().afterKill()).open();
        Replica opened = after.openReplica(FIRST);
        Path log = NodeFixture.directory(FIRST).resolve("log");
        int files = after.model().list(log).size();
        assertTrue(files > 3);
        opened.log().notNeededBefore(21);
        after.clock().run();
        assertEquals(files, after.model().list(log).size());
        opened.log().sync();
        after.clock().run();
        assertEquals(1, after.model().list(log).stream().filter(LogFormat::isNumber).count());
    }

    @Test
    void nobodyIsToldOfALogThatWasReplacedMeanwhile() throws Exception {
        // C-20b, `ReplicaListener`: the notice would seem to mean the new log
        NodeFixture node = NodeFixture.inMemory();
        Replica old = failed(node);
        Replica cleared = old.clear(77, NodeFixture.DIMENSION, 0, -1);
        node.clock().advance(5 * SECOND_NANOS);
        assertEquals(List.of(), node.told);
        NodeFixture.begin(cleared);
        NodeFixture.write(cleared, 1);
    }

    /** Something that makes a log fail. */
    private record Case(String name, SyncPolicy policy, BiPredicate<ModelDisk.Op, Path> fails, Use use) {
    }

    private interface Use {
        void run(NodeFixture node, Replica replica) throws IOException;
    }

    private static final String CLOSING_GROUP = "a closing group";

    private static boolean inLog(Path path) {
        return path.startsWith(NodeFixture.directory(FIRST).resolve("log"));
    }

    private static void writeMany(Replica replica, int count) throws IOException {
        List<LogEntry> entries = new ArrayList<>();
        long first = replica.store().position() + 1;
        for (int i = 0; i < count; i++) {
            entries.add(NodeFixture.record(first + i));
        }
        replica.log().append(first, entries, first - 1, false);
        replica.store().apply(first, StoreFixture.applied(first, entries));
    }

    private static List<Case> cases() {
        SyncPolicy perWrite = SyncPolicy.perWrite();
        SyncPolicy interval = SyncPolicy.every(java.time.Duration.ofMillis(10));
        Use write = (node, replica) -> writeMany(replica, 1);
        boolean[] deleted = {false};
        return List.of(
                new Case("a sync under interval", interval, (op, path) -> op == ModelDisk.Op.SYNC && inLog(path), write),
                new Case(CLOSING_GROUP, perWrite, (op, path) -> op == ModelDisk.Op.WRITE && inLog(path),
                        (node, replica) -> NodeFixture.write(replica, 2)),
                new Case("the sync after a deletion", perWrite,
                        (op, path) -> {
                            deleted[0] |= op == ModelDisk.Op.DELETE && inLog(path) && !path.toString().endsWith(".tmp");
                            return deleted[0] && op == ModelDisk.Op.SYNC_DIRECTORY && inLog(path);
                        }, (node, replica) -> {
                            for (int i = 0; i < 20; i++) {
                                writeMany(replica, 20);
                            }
                            replica.log().sync();
                            replica.log().notNeededBefore(replica.store().flush() + 1);
                        }),
                new Case("the sync of a flush in the background", perWrite,
                        (op, path) -> op == ModelDisk.Op.SYNC && inLog(path), (node, replica) -> {
                            writeMany(replica, 1);
                            node.clock().passTime(700 * SECOND_NANOS);
                        }),
                new Case("the manifest of a flush in the background", perWrite,
                        (op, path) -> op == ModelDisk.Op.RENAME && path.endsWith("manifest"),
                        (node, replica) -> node.clock().passTime(700 * SECOND_NANOS)),
                new Case("a new file", perWrite, (op, path) -> op == ModelDisk.Op.RENAME && inLog(path),
                        (node, replica) -> assertThrows(LogFailed.class, () -> {
                            for (int i = 0; i < 100; i++) {
                                writeMany(replica, 20);
                            }
                        })),
                new Case("a sync in a call", perWrite, (op, path) -> op == ModelDisk.Op.SYNC && inLog(path),
                        (node, replica) -> {
                            writeMany(replica, 1);
                            assertThrows(LogFailed.class, replica.log()::sync);
                        }),
                new Case("the sync of close", perWrite, (op, path) -> op == ModelDisk.Op.SYNC && inLog(path),
                        (node, replica) -> {
                            writeMany(replica, 1);
                            replica.store().close();
                            assertThrows(LogFailed.class, replica.log()::close);
                        }));
    }

    @Test
    void replicationIsToldOnceOfEachLogThatFailed() throws Exception {
        // C-20b, REQ-009 AC4: whoever met the failure, without any call after it
        for (Case one : cases()) {
            NodeFixture node = NodeFixture.inMemory();
            node.policy = one.policy();
            node.open().create(FIRST, SECOND);
            Replica replica = node.start(FIRST);
            Replica other = node.start(SECOND);
            NodeFixture.write(replica, 1);
            node.clock().advance(5 * SECOND_NANOS);
            boolean isClosing = one.name().equals(CLOSING_GROUP); // Only its write comes this late.
            long from = isClosing ? node.clock().nanoTime() + LogFixture.SMALL.closingNanos() : 0;
            boolean[] on = {true};
            node.model().failNext(1, (op, path) -> on[0] && node.clock().nanoTime() >= from
                    && one.fails().test(op, path));
            try {
                one.use().run(node, replica);
            } catch (LogFailed e) {
                // A caller may meet it too.
            }
            assertEquals(List.of(), node.told, one.name() + ": not on the thread of the caller");
            node.clock().advance(5 * SECOND_NANOS);
            assertEquals(List.of(FIRST), node.told, one.name());
            on[0] = false;
            assertThrows(LogFailed.class, replica.log()::sync, one.name());
            assertThrows(LogFailed.class, () -> replica.log().append(1, List.of(NodeFixture.record(1)), 0, true),
                    one.name() + ", again");
            node.clock().advance(100 * SECOND_NANOS);
            assertEquals(List.of(FIRST), node.told, one.name() + ": once");
            replica.log().writeState(MARK);
            assertArrayEquals(MARK, stateAfter(node.model().afterPowerLoss(new BitSet())), one.name());
            NodeFixture.write(other, 1); // The other shard goes on.
            other.log().sync();
        }
    }

    @Test
    void theSecondReplicaOfASplitAndAClearedOneAreWatchedToo() throws Exception {
        // C-20b
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        Replica first = node.start(FIRST);
        NodeFixture.write(first, 1);
        NodeFixture.write(first, 2);
        LogEntry split = StoreFixture.split(5);
        first.log().append(3, List.of(split), 2, true);
        Replica second = first.store().split(3, AppliedEntry.nothing(1, 10), 5,
                new SecondReplica(SECOND.shard(), SECOND.replica(), new byte[]{2}, new byte[0], ShardIndex.NONE));
        assertThrows(IllegalStateException.class, () -> node.openReplica(SECOND), "it is open already");
        NodeFixture.begin(second);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME && path.startsWith(NodeFixture.directory(SECOND)));
        assertThrows(LogFailed.class, () -> second.log().append(4, List.of(NodeFixture.record(4)), 3, true));
        node.clock().run();
        assertEquals(List.of(SECOND), node.told);

        // It starts over, and fails again. Each log is told of once.
        Replica cleared = second.clear(77, NodeFixture.DIMENSION, 5, -1);
        NodeFixture.begin(cleared);
        node.clock().run();
        assertEquals(List.of(SECOND), node.told);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME && path.startsWith(NodeFixture.directory(SECOND)));
        assertThrows(LogFailed.class, () -> cleared.log().append(1, List.of(NodeFixture.record(5)), 0, true));
        node.clock().run();
        assertEquals(List.of(SECOND, SECOND), node.told);

        // A snapshot takes its place, and the next failure is told too.
        SentSnapshot sent;
        try (Snapshot snapshot = first.store().openSnapshot()) {
            sent = SentSnapshot.of(snapshot, 1 << 16, List.of());
        }
        Replica other = first.clear(77, NodeFixture.DIMENSION, 0, 4);
        NodeFixture.begin(other);
        Replica filled;
        try (SnapshotTarget target = sent.write(other.store(), 1 << 16)) {
            filled = target.finish();
        }
        NodeFixture.begin(filled);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME && path.startsWith(NodeFixture.directory(FIRST)));
        assertThrows(LogFailed.class, () -> filled.log().append(4, List.of(NodeFixture.record(4)), 3, true));
        node.clock().run();
        assertEquals(List.of(SECOND, SECOND, FIRST), node.told);
        assertThrows(LogFailed.class, node.storage::close);
    }

    /** A machine that gives no thread for a notice while the flag is set. */
    private static Background withoutThreads(ManualBackground clock, boolean[] noThread) {
        return new Background() {
            @Override
            public long nanoTime() {
                return clock.nanoTime();
            }

            @Override
            public void execute(Runnable task) {
                clock.execute(task);
            }

            @Override
            public void schedule(Runnable task, long delayNanos) {
                clock.schedule(task, delayNanos);
            }

            @Override
            public void promptly(Runnable task) {
                if (noThread[0]) {
                    throw new OutOfMemoryError("unable to create native thread");
                }
                clock.execute(task);
            }

            @Override
            public void pause(long nanos) {
                clock.pause(nanos);
            }
        };
    }

    @Test
    void aNoticeThatGotNoThreadComesWithinASecond() throws Exception {
        // C-20b: the machine has no memory for a thread when the log fails; a listener that fails stops no other
        ManualBackground clock = new ManualBackground();
        boolean[] noThread = {true};
        Background poor = withoutThreads(clock, noThread);
        NodeFixture node = new NodeFixture(NodeFixture.emptyDisk(), poor);
        List<ReplicaId> told = new ArrayList<>();
        Storage storage = Storage.open(node.disk, poor, node.data, node.memory, java.lang.foreign.Arena.ofAuto(),
                node.policy, node.settings, NodeFixture.onFailure((id, cause) -> {
                    told.add(id);
                    throw new IllegalStateException("a listener that fails");
                }), StorageMetrics.NONE);
        node.storage = storage;
        node.create(FIRST, SECOND);
        for (ReplicaId id : List.of(FIRST, SECOND)) {
            Replica replica = node.start(id);
            node.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME);
            assertThrows(LogFailed.class, () -> NodeFixture.write(replica, 1));
        }
        clock.run();
        assertEquals(List.of(), told);
        noThread[0] = false;
        clock.advance(SECOND_NANOS);
        assertEquals(java.util.Set.of(FIRST, SECOND), java.util.Set.copyOf(told));
        assertEquals(2, told.size());
        clock.advance(5 * SECOND_NANOS);
        assertEquals(2, told.size());
    }

    @Test
    void aNoticeOfDamageThatGotNoThreadComesWithinASecond() throws Exception {
        // TST-005 F-3, C-20b
        ManualBackground clock = new ManualBackground();
        boolean[] noThread = {true};
        NodeFixture node = new NodeFixture(NodeFixture.emptyDisk(), withoutThreads(clock, noThread)).open();
        Replica replica = node.create(FIRST).start(FIRST);
        node.model().put(NodeFixture.directory(FIRST).resolve("state"), new byte[]{1});
        assertThrows(Damaged.class, () -> replica.log().readState());
        clock.run();
        assertEquals(0, node.damages.size());
        noThread[0] = false;
        clock.advance(SECOND_NANOS);
        assertEquals(1, node.damages.size());
        clock.advance(5 * SECOND_NANOS);
        assertEquals(1, node.damages.size());
        node.storage.close();
    }

    @Test
    @Timeout(60)
    void theNoticeDoesNotWaitForABusyThread() throws Exception {
        // C-20b, DES-005 Operations: without delay, although every thread of the background works
        CountDownLatch goOn = new CountDownLatch(1);
        CountDownLatch told = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        BackgroundThreads threads = new BackgroundThreads(1);
        NodeFixture node = new NodeFixture(NodeFixture.emptyDisk(), threads);
        Replica[] replica = {null};
        node.storage = Storage.open(node.disk, threads, node.data, node.memory, java.lang.foreign.Arena.ofAuto(),
                node.policy, node.settings, NodeFixture.onFailure((id, cause) -> {
                    thread.set(Thread.currentThread().getName());
                    try { // What `replication` does (DES-007, step 3 of the recovery).
                        replica[0].log().writeState(MARK);
                        replica[0].store().close();
                        replica[0].log().close();
                    } catch (IOException e) {
                        error.set(e);
                    }
                    told.countDown();
                }), StorageMetrics.NONE);
        node.create(FIRST);
        replica[0] = node.start(FIRST);
        threads.execute(() -> {
            try {
                goOn.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.RENAME);
        assertThrows(LogFailed.class, () -> NodeFixture.write(replica[0], 1));
        assertTrue(told.await(20, TimeUnit.SECONDS));
        assertNotEquals(Thread.currentThread().getName(), thread.get());
        assertTrue(error.get() instanceof LogFailed, "the first close says it too: " + error.get());
        goOn.countDown();
        Replica again = node.openReplica(FIRST);
        assertArrayEquals(MARK, again.log().readState());
        node.storage.close();
    }
}
