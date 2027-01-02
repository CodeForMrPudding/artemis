package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import static io.artemis.storage.NodeFixture.DATA;
import static io.artemis.storage.NodeFixture.FIRST;
import static io.artemis.storage.NodeFixture.SECOND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005: the data directory of a node, on the disk of the simulator. */
class StorageTest {

    private static final long SECOND_NANOS = 1_000_000_000L;
    private static final Path TRASH = DATA.resolve("trash");

    private static boolean below(Path path, Path directory) {
        return path.startsWith(directory);
    }

    // ---- Replicas ----

    @Test
    void aReplicaIsMadeCompleteUsedAndDeleted() throws Exception {
        // TST-005 U-31, REQ-009 AC2
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        assertEquals(Set.of(FIRST, SECOND), Set.copyOf(node.storage.replicas()));
        Path directory = NodeFixture.directory(FIRST);
        assertEquals(Set.of("state", "manifest", "log", "segments"), Set.copyOf(node.model().list(directory)));
        assertEquals(List.of("1"), node.model().list(directory.resolve("log")));
        // Nothing more is synced, and it is there after a power loss.
        NodeFixture after = NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open();
        assertEquals(Set.of(FIRST, SECOND), Set.copyOf(after.storage.replicas()));
        Replica replica = after.start(FIRST);
        assertArrayEquals(NodeFixture.stateOf(FIRST), replica.log().readState());
        for (int i = 1; i <= 20; i++) {
            NodeFixture.write(replica, i);
        }
        replica.store().flush();
        NodeFixture.check(replica, 20);

        assertThrows(FileAlreadyExistsException.class, () -> after.create(FIRST));
        assertThrows(IllegalStateException.class, () -> after.openReplica(FIRST), "it is open");
        assertThrows(IllegalStateException.class, () -> after.storage.deleteReplica(FIRST), "it is open");
        replica.log().close();
        assertThrows(IllegalStateException.class, () -> after.storage.deleteReplica(FIRST), "its store is open");
        replica.store().close();
        Replica again = after.start(FIRST);
        NodeFixture.check(again, 20);
        NodeFixture.close(again);

        after.storage.deleteReplica(FIRST);
        assertEquals(List.of(SECOND), after.storage.replicas());
        assertEquals(List.of(SECOND), NodeFixture.on(after.model().afterPowerLoss(new BitSet())).open().storage
                .replicas(), "gone for good");
        assertFalse(after.model().list(TRASH).isEmpty(), "deleted in the background");
        after.clock().run();
        assertEquals(List.of(), after.model().list(TRASH));
        assertEquals(ReplicaReport.State.MISSING, after.openReplica(FIRST).report().state());
        after.storage.deleteReplica(FIRST); // Once more changes nothing.
        after.storage.close();
        assertEquals(0, after.model().openFiles());
        assertThrows(IllegalStateException.class, after.storage::replicas);
    }

    @Test
    void everyIdIsFoundAgain() throws Exception {
        // TST-005 U-31, DES-009 Terms: the cluster records are shard 0
        ReplicaId records = new ReplicaId(0, 0);
        ReplicaId last = new ReplicaId(Long.MAX_VALUE, Long.MAX_VALUE);
        NodeFixture node = NodeFixture.inMemory().open().create(records, last);
        NodeFixture.write(node.start(records), 1);
        node.storage.close();
        ModelDisk disk = node.model();
        Path shards = DATA.resolve("shards");
        disk.with(shards.resolve("0").resolve("3.tmp")).with(shards.resolve("00").resolve("1"))
                .with(shards.resolve("9223372036854775808").resolve("1")).with(shards.resolve("-1").resolve("1"));
        NodeFixture after = NodeFixture.on(disk).open();
        assertEquals(Set.of(records, last), Set.copyOf(after.storage.replicas()));
        assertEquals(List.of("0"), disk.list(shards.resolve("0")), "the temporary directory is gone");
        NodeFixture.check(after.start(records), 1);
        after.storage.close();
        VersionedFile.replace(disk, NodeFixture.directory(records).resolve("manifest"),
                new VersionedFile.Kind(Manifest.KIND.name(), 9, 1 << 20), new byte[]{1}, Set.of());
        assertThrows(UnknownFormat.class, () -> NodeFixture.on(disk).open());
    }

    @Test
    void aReplicaThatIsReadIsNotDeleted() throws Exception {
        // TST-005 C-19, DES-005 Views: a view keeps its files, also after the store was closed
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        Replica replica = node.start(FIRST);
        for (int i = 1; i <= 20; i++) {
            NodeFixture.write(replica, i);
        }
        replica.store().flush();
        ShardView view = replica.store().view(Long.MAX_VALUE);
        NodeFixture.close(replica);
        IOException error = assertThrows(IOException.class, () -> node.storage.deleteReplica(FIRST));
        assertTrue(error.getMessage().startsWith("a view or a snapshot still reads"), error::toString);
        assertEquals(List.of(FIRST), node.storage.replicas());
        StoreFixture.Model model = new StoreFixture.Model(0, -1);
        for (long i = 1; i <= 20; i++) {
            model.apply(NodeFixture.record(i));
        }
        assertEquals(null, StoreFixture.difference(model, view));
        view.close();
        node.storage.deleteReplica(FIRST);
        assertEquals(List.of(), node.storage.replicas());
        node.storage.close();
    }

    @Test
    void wrongCallsAreRefused() throws Exception {
        // DES-005, Operations of `Storage`; STD-003 rule 3
        NodeFixture node = NodeFixture.inMemory().open();
        assertThrows(IllegalArgumentException.class, () -> new ReplicaId(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaId(1, -1));
        assertThrows(IllegalArgumentException.class,
                () -> node.storage.createReplica(FIRST, 1, 5, -1, 1, new byte[0]), "as unsigned numbers");
        for (org.junit.jupiter.api.function.Executable call : List.<org.junit.jupiter.api.function.Executable>of(
                () -> node.storage.createReplica(null, 1, 5, 0, 1, new byte[0]),
                () -> node.storage.openReplica(null, false, ShardIndex.NONE), () -> node.storage.deleteReplica(null))) {
            assertEquals("id", assertThrows(NullPointerException.class, call).getMessage());
        }
        assertEquals("state", assertThrows(NullPointerException.class,
                () -> node.storage.createReplica(FIRST, 1, 5, 0, 1, null)).getMessage());
        assertEquals(List.of(), node.storage.replicas());
        node.storage.close();
        node.storage.close();
        assertThrows(IllegalStateException.class, () -> node.create(FIRST));
        assertThrows(IllegalStateException.class, () -> node.openReplica(FIRST));
        assertThrows(IllegalStateException.class, () -> node.storage.deleteReplica(FIRST));
    }

    @Test
    void closingTheStorageClosesWhatIsOpen() throws Exception {
        // REQ-009 AC1: under an interval the last entries are synced then
        NodeFixture node = NodeFixture.inMemory();
        node.policy = SyncPolicy.every(java.time.Duration.ofSeconds(1));
        node.open().create(FIRST, SECOND);
        Replica one = node.start(FIRST);
        Replica other = node.start(SECOND);
        one.log().append(1, List.of(NodeFixture.record(1)), 0, false);
        other.log().append(1, List.of(NodeFixture.record(1)), 0, false);
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC && below(path, NodeFixture.directory(FIRST)));
        assertThrows(LogFailed.class, node.storage::close);
        assertEquals(0, node.model().openFiles());
        assertThrows(IllegalStateException.class, () -> other.store().view(0));
        assertThrows(IllegalStateException.class, () -> other.log().writeState(new byte[1]), "nobody has the lock");
        NodeFixture after = NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open();
        NodeFixture.check(after.start(SECOND), 1);
        NodeFixture again = new NodeFixture(node.disk, new ManualBackground()).open(); // The lock is free again.
        again.storage.close();
    }

    @Test
    void nothingReplacesAReplicaAfterTheStorageIsClosed() throws Exception {
        // TST-005 U-36: another process may use the directory then
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        Replica whole = node.start(FIRST);
        NodeFixture other = NodeFixture.inMemory().open().create(FIRST);
        Replica leader = other.start(FIRST);
        NodeFixture.write(leader, 1);
        SentSnapshot sent;
        try (Snapshot snapshot = leader.store().openSnapshot()) {
            sent = SentSnapshot.of(snapshot, 1 << 16, List.of());
        }
        SnapshotTarget target = sent.write(whole.store(), 1 << 16);
        NodeFixture.close(node.start(SECOND));
        node.model().remove(NodeFixture.directory(SECOND).resolve("manifest"));
        Replica damaged = node.openReplica(SECOND);
        assertEquals(null, damaged.store());
        node.storage.close();
        int steps = node.model().steps().size();
        assertThrows(IllegalStateException.class, () -> damaged.clear(77, NodeFixture.DIMENSION, 0, -1));
        assertThrows(IllegalStateException.class, () -> whole.clear(77, NodeFixture.DIMENSION, 0, -1));
        assertThrows(IllegalStateException.class, () -> whole.store().split(2, AppliedEntry.nothing(1, 10), 5,
                new SecondReplica(9, 1, new byte[]{2}, new byte[0], ShardIndex.NONE)));
        assertThrows(IllegalStateException.class, target::finish);
        target.close(); // It leaves what arrived to the next start.
        assertEquals(steps, node.model().steps().size(), "nothing was written");
        assertEquals(0, node.model().openFiles());
    }

    @Test
    void closingWaitsForAReplicaThatIsBeingOpened() throws Exception {
        // TST-005 U-36: after `close` another process may use the directory, so nothing may be open then
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        Replica replica = closingDuring(node, ModelDisk.Op.READ, () -> node.openReplica(FIRST));
        assertTrue(replica.log().isClosed());
        assertEquals(0, node.model().openFiles());
    }

    @Test
    void closingWaitsForAReplicaThatIsBeingCleared() throws Exception {
        // TST-005 U-36: a damaged one has no store, so only its log and the new one know of it
        for (boolean isDamaged : new boolean[]{true, false}) {
            NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
            if (isDamaged) {
                node.model().remove(NodeFixture.directory(FIRST).resolve("manifest"));
            }
            Replica replica = node.openReplica(FIRST);
            assertEquals(isDamaged, replica.store() == null);
            Replica cleared = closingDuring(node, ModelDisk.Op.CREATE,
                    () -> replica.clear(77, NodeFixture.DIMENSION, 0, -1));
            assertTrue(cleared.log().isClosed());
            assertEquals(0, node.model().openFiles());
            NodeFixture after = NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open();
            NodeFixture.check(after.start(FIRST), 0);
        }
    }

    @Test
    void closingWaitsForASnapshotThatTakesEffectAndForASplit() throws Exception {
        // TST-005 U-36
        NodeFixture leader = NodeFixture.inMemory().open().create(FIRST);
        Replica full = leader.start(FIRST);
        NodeFixture.write(full, 1);
        SentSnapshot sent;
        try (Snapshot snapshot = full.store().openSnapshot()) {
            sent = SentSnapshot.of(snapshot, 1 << 16, List.of());
        }
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        SnapshotTarget target = sent.write(node.start(FIRST).store(), 1 << 16);
        Replica filled = closingDuring(node, ModelDisk.Op.RENAME, target::finish);
        assertTrue(filled.log().isClosed());
        assertEquals(0, node.model().openFiles());
        NodeFixture.check(NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open().start(FIRST), 1);

        full.log().append(2, List.of(StoreFixture.split(5)), 1, true);
        Replica second = closingDuring(leader, ModelDisk.Op.CREATE, () -> full.store().split(2,
                AppliedEntry.nothing(1, 10), 5, new SecondReplica(SECOND.shard(), SECOND.replica(), new byte[]{2},
                        new byte[0], ShardIndex.NONE)));
        assertTrue(second.log().isClosed());
        assertEquals(0, leader.model().openFiles());
        NodeFixture after = NodeFixture.on(leader.model().afterPowerLoss(new BitSet())).open();
        assertEquals(2, after.start(FIRST).store().position());
        assertEquals(2, after.start(SECOND).store().position());
    }

    @Test
    @Timeout(60)
    void closingWaitsForAReplicaThatIsBeingStarted() throws Exception {
        // TST-005 U-36: a start deletes files, and another process may use the directory after `close`
        ModelDisk disk = NodeFixture.emptyDisk();
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        List<String> told = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        ShardIndex index = new ShardIndex() { // It is called while the store holds no lock.
            @Override
            public void opened(ShardView view) {
                view.close();
                reached.countDown();
                try {
                    goOn.await();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                told.add("opened");
            }

            @Override
            public void closed() {
                told.add("closed");
            }
        };
        NodeFixture node = NodeFixture.on(disk).open().create(FIRST);
        Replica replica = node.storage.openReplica(FIRST, false, index);
        replica.log().sync();
        replica.log().startFileAt(1);
        List<Throwable> errors = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        Thread starting = Thread.ofPlatform().start(() -> {
            try {
                replica.store().start();
            } catch (IOException | RuntimeException e) {
                errors.add(e);
            }
        });
        reached.await();
        Thread closing = Thread.ofPlatform().start(() -> {
            try {
                node.storage.close();
            } catch (IOException | RuntimeException e) {
                errors.add(e);
            }
        });
        closing.join(300);
        assertTrue(closing.isAlive(), "it did not wait for the start");
        goOn.countDown();
        starting.join();
        closing.join();
        assertEquals(List.of(), errors);
        assertFalse(replica.store().isOpen());
        assertEquals(0, disk.openFiles());
        assertEquals(List.of("opened", "closed"), told);
        assertEquals(0, node.storage.check().replicas(), "nobody checks it after that");
        assertThrows(IllegalStateException.class, () -> replica.store().start());
    }

    @Test
    void anOpeningThatRunsOutOfMemoryLeavesNothingOpen() throws Exception {
        // TST-005 U-36, REQ-009 AC9: the store was made already, and it holds the segments
        for (boolean isDamaged : new boolean[]{false, true}) {
            NodeFixture before = NodeFixture.inMemory().open().create(FIRST);
            Replica replica = before.start(FIRST);
            NodeFixture.write(replica, 1);
            replica.store().flush();
            before.storage.close();
            NodeFixture node = NodeFixture.on(before.model());
            node.with(Mistake.NO_MEMORY_AFTER_OPENING_STORE);
            node.open();
            int open = node.model().openFiles();
            if (isDamaged) { // Its log is, so no store is made, and the segments are let go once.
                Path log = NodeFixture.directory(FIRST).resolve("log");
                for (String name : node.model().list(log)) {
                    node.model().remove(log.resolve(name));
                }
                assertEquals(ReplicaReport.State.DAMAGED, node.openReplica(FIRST).report().state());
            } else {
                assertThrows(OutOfMemoryError.class, () -> node.openReplica(FIRST));
            }
            node.clock().run();
            assertEquals(open, node.model().openFiles());
            node.storage.close();
            assertEquals(0, node.model().openFiles());
            if (!isDamaged) {
                NodeFixture.check(NodeFixture.on(node.model()).open().start(FIRST), 1);
            }
        }
    }

    @Test
    void aStoreThatCannotLeaveTheListCountsAsClosed() throws Exception {
        // TST-005 U-36: without memory for a shorter list the replica can still be closed, opened and deleted
        NodeFixture node = NodeFixture.inMemory();
        node.with(Mistake.NO_MEMORY_WHILE_CLOSING_STORE);
        node.open().create(FIRST, SECOND);
        for (int i = 1; i <= 3; i++) {
            Replica replica = node.start(FIRST);
            NodeFixture.write(replica, i);
            replica.store().flush();
            NodeFixture.close(replica);
        }
        NodeFixture.check(node.start(FIRST), 3);
        NodeFixture.close(node.open.get(FIRST));
        node.storage.deleteReplica(FIRST);
        NodeFixture.write(node.start(SECOND), 1);
        node.clock().advance(3_600 * SECOND_NANOS);
        node.storage.close();
        assertEquals(0, node.model().openFiles());
    }

    /** Runs a call, and closes the storage from another thread at its first operation of this kind. */
    private static Replica closingDuring(NodeFixture node, ModelDisk.Op when, java.util.concurrent.Callable<Replica> call)
            throws Exception {
        Thread[] closing = {null};
        node.model().failNext(1, (op, path) -> {
            if (closing[0] == null && op == when && path.startsWith(DATA.resolve("shards"))) {
                closing[0] = Thread.ofPlatform().start(() -> {
                    try {
                        node.storage.close();
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            return false;
        });
        Replica replica = call.call();
        closing[0].join();
        return replica;
    }

    // ---- The start ----

    @Test
    void onlyOneStorageUsesADirectory() throws Exception {
        // TST-005 U-36
        NodeFixture node = NodeFixture.inMemory().open();
        List<Path> files = node.model().files();
        DataDirectoryInUse error = assertThrows(DataDirectoryInUse.class,
                () -> new NodeFixture(node.disk, new ManualBackground()).open());
        assertEquals("Data directory " + DATA + " is used by another process. Stop that process, or set "
                + "artemis.storage.data-dir to another directory, then restart.", error.getMessage());
        assertEquals(files, node.model().files());
        node.storage.close();
        new NodeFixture(node.disk, new ManualBackground()).open().storage.close();
    }

    @Test
    void aFileSystemWithoutHardLinksIsRefused() throws Exception {
        // TST-005 U-36
        ModelDisk disk = NodeFixture.emptyDisk();
        disk.failNext(2, (op, path) -> op == ModelDisk.Op.LINK); // An ordinary file can be made.
        HardLinksMissing error = assertThrows(HardLinksMissing.class, () -> NodeFixture.on(disk).open());
        assertEquals("The file system of " + DATA + " does not support hard links, which Artemis needs. Use one that does, "
                + "such as ext4, XFS or NTFS, then restart.", error.getMessage());
        assertFalse(disk.exists(DATA.resolve("shards")));
        NodeFixture.on(disk).open().storage.close(); // The lock was given back.
        assertEquals(Set.of("LOCK", "shards", "trash"), Set.copyOf(disk.list(DATA)));
        disk.link(DATA.resolve("LOCK"), DATA.resolve("LOCK.link")); // As a crash in the middle leaves it.
        NodeFixture.on(disk).open().storage.close();
        assertEquals(Set.of("LOCK", "shards", "trash"), Set.copyOf(disk.list(DATA)));
    }

    @Test
    void aBrokenDiskIsNotTakenForOneWithoutHardLinks() throws Exception {
        // UX-002, No hard links: the operator would move the data for nothing
        ModelDisk disk = NodeFixture.emptyDisk();
        disk.failNext(2, (op, path) -> path.endsWith("LOCK.link"));
        IOException error = assertThrows(IOException.class, () -> NodeFixture.on(disk).open());
        assertFalse(error instanceof HardLinksMissing, error::toString);
        disk.failNext(1, (op, path) -> op == ModelDisk.Op.LINK); // Once only, so there are hard links.
        NodeFixture.on(disk).open().storage.close();
    }

    @Test
    void aDirectoryAboveThatMayNotBeReadStopsNoLaterStart() throws Exception {
        // DES-005, Files: the sync of its name is not possible then, and the directory was there before
        ModelDisk model = NodeFixture.emptyDisk();
        boolean[] isDenied = {true};
        Disk disk = new OpenFiles(model, 100) {
            @Override
            public void syncDirectory(Path directory) throws IOException {
                if (directory.equals(DATA.getParent())) {
                    IOException cause = isDenied[0] ? new java.nio.file.AccessDeniedException(directory.toString())
                            : new IOException("too many open files");
                    throw new NotOpened("the directory could not be opened", cause);
                }
                super.syncDirectory(directory);
            }
        };
        for (int i = 1; i <= 2; i++) { // The second start must not take what the first one made for an old one.
            assertThrows(NotOpened.class, () -> new NodeFixture(disk, new ManualBackground()).open(), "it is new");
            assertFalse(model.exists(DATA));
        }
        model.createDirectory(DATA);
        new NodeFixture(disk, new ManualBackground()).open().storage.close();
        isDenied[0] = false;
        assertThrows(NotOpened.class, () -> new NodeFixture(disk, new ManualBackground()).open(), "another reason");
    }

    @Test
    void anUnknownVersionStopsTheStartAndNothingIsDeleted() throws Exception {
        // TST-005 U-35: in each kind of file, beside files that a start would delete
        for (String name : new String[]{"manifest", "state", "log/1", "segments/1/keys", "segments/1/records",
                "segments/1/vectors"}) {
            NodeFixture node = NodeFixture.inMemory().open().create(SECOND, FIRST);
            Replica replica = node.start(FIRST);
            NodeFixture.write(replica, 1);
            replica.store().flush();
            node.storage.close();
            ModelDisk disk = node.model();
            Path file = NodeFixture.directory(FIRST).resolve(name);
            if (name.contains("/")) {
                disk.put(file, withVersionNine(disk.content(file), name.startsWith("log") ? LogFormat.PAGE
                        : BlockFormat.HEADER));
            } else {
                long format = name.equals("state") ? ShardLog.STATE.name() : Manifest.KIND.name();
                VersionedFile.replace(disk, file, new VersionedFile.Kind(format, 9, 1 << 20), new byte[]{1}, Set.of());
            }
            disk.with(TRASH.resolve("4")).with(DATA.resolve("shards").resolve("9").resolve("1.tmp"));
            List<Path> files = disk.files();
            UnknownFormat error = assertThrows(UnknownFormat.class, () -> NodeFixture.on(disk).open());
            assertEquals(file + " has format version 9, but this node knows only 1. Start the version of Artemis that "
                    + "wrote it. No data was changed.", error.getMessage());
            assertEquals(files, disk.files());
            assertTrue(disk.exists(TRASH.resolve("4")));
            assertTrue(disk.exists(DATA.resolve("shards").resolve("9").resolve("1.tmp")));
        }
    }

    /** The same file with another version and a checksum that fits it. */
    private static byte[] withVersionNine(byte[] file, int header) {
        MemorySegment bytes = MemorySegment.ofArray(file).asSlice(0, header);
        bytes.set(RecordCodec.U32, 8, 9);
        bytes.set(RecordCodec.U32, 12, new Checksum().add(bytes.asSlice(0, 12)).add(bytes.asSlice(16)).value());
        return file;
    }

    @Test
    void aDamagedReplicaDoesNotStopTheStart() throws Exception {
        // REQ-009 AC3: only the opening of that replica reports it, and nothing of it is deleted
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        node.storage.close();
        ModelDisk disk = node.model();
        disk.put(NodeFixture.directory(FIRST).resolve("manifest"), new byte[]{1, 2, 3});
        List<Path> files = disk.files();
        NodeFixture after = NodeFixture.on(disk).open();
        ReplicaReport report = after.openReplica(FIRST).report();
        assertEquals(ReplicaReport.State.DAMAGED, report.state());
        assertEquals(ReplicaReport.Part.MANIFEST, report.part());
        assertEquals(NodeFixture.directory(FIRST).resolve("manifest"), report.damage().file());
        assertEquals(files, disk.files());
        NodeFixture.check(after.start(SECOND), 0);
    }

    @Test
    void whatACrashLeftIsDeletedAtTheStart() throws Exception {
        // TST-005 U-34: temporary directories, directories of shards without a replica, and the trash
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        node.storage.close();
        ModelDisk disk = node.model();
        Path shards = DATA.resolve("shards");
        disk.with(shards.resolve("7").resolve("4.tmp").resolve("log")).with(shards.resolve("9").resolve("1.tmp"))
                .with(shards.resolve("10")).with(shards.resolve("lost+found")).with(TRASH.resolve("12").resolve("log"));
        disk.put(shards.resolve("7").resolve("4.tmp").resolve("state"), new byte[10]);
        disk.put(TRASH.resolve("12").resolve("log").resolve("1"), new byte[10]);
        disk.put(TRASH.resolve("3"), new byte[10]);
        NodeFixture after = NodeFixture.on(disk).open();
        assertEquals(List.of("3"), disk.list(shards.resolve("7")));
        assertEquals(Set.of("7", "lost+found"), Set.copyOf(disk.list(shards)));
        assertEquals(List.of(FIRST), after.storage.replicas());
        after.storage.deleteReplica(FIRST); // Gets a name that is free.
        assertEquals(Set.of("3", "12", "13"), Set.copyOf(disk.list(TRASH)));
        after.clock().run();
        assertEquals(List.of(), disk.list(TRASH));
        after.storage.close();
    }

    // ---- Crashes ----

    /** Each disk that a stop may leave, opened again. */
    private interface After {
        void check(NodeFixture node, String what) throws IOException;
    }

    private interface Change {
        void run(NodeFixture node) throws IOException;
    }

    /** Stops before each step of a change. @return how many steps it has */
    private static int stopAtEachStep(ModelDisk before, Change change, After after) throws IOException {
        int disks = 0;
        for (int stop = 1; ; stop++) {
            NodeFixture node = NodeFixture.on(before.afterKill()).open();
            node.model().stopBefore(node.model().steps().size() + stop);
            boolean done = false;
            try {
                change.run(node);
                done = true;
            } catch (ModelDisk.Stopped e) {
                // The program ends here.
            }
            String what = "stop " + stop;
            after.check(NodeFixture.on(node.model().afterKill()).open(), what + ", killed");
            for (BitSet kept : ModelDisk.combinations(node.model().openChoices(), 256, new Random(stop))) {
                after.check(NodeFixture.on(node.model().afterPowerLoss(kept)).open(), what + ", kept " + kept);
                disks++;
            }
            if (done) {
                System.out.println("node simulator: " + (stop - 1) + " stops, " + disks + " disks");
                return stop - 1;
            }
        }
    }

    @Test
    void aStopWhileAReplicaIsMadeLeavesItCompleteOrAbsent() throws Exception {
        // TST-005 C-16, REQ-009 AC2
        NodeFixture node = NodeFixture.inMemory().open().create(SECOND);
        node.storage.close();
        int[] found = new int[2];
        int steps = stopAtEachStep(node.model(), n -> n.create(FIRST), (after, what) -> {
            boolean isThere = after.storage.replicas().contains(FIRST);
            found[isThere ? 1 : 0]++;
            if (isThere) {
                Replica replica = after.openReplica(FIRST);
                assertEquals(ReplicaReport.State.INTACT, replica.report().state(), what);
                assertArrayEquals(NodeFixture.stateOf(FIRST), replica.log().readState(), what);
                NodeFixture.begin(replica);
                NodeFixture.write(replica, 1);
                NodeFixture.check(replica, 1);
            } else {
                assertEquals(ReplicaReport.State.MISSING, after.openReplica(FIRST).report().state(), what);
                after.create(FIRST); // The same call again.
            }
            assertTrue(after.storage.replicas().containsAll(List.of(FIRST, SECOND)), what);
        });
        assertTrue(steps > 15 && found[0] > 0 && found[1] > 0);
    }

    @Test
    void aStopWhileAReplicaIsDeletedLeavesItCompleteOrGone() throws Exception {
        // TST-005 C-19, REQ-009 AC2
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        Replica replica = node.start(FIRST);
        for (int i = 1; i <= 30; i++) {
            NodeFixture.write(replica, i);
        }
        replica.store().flush();
        node.storage.close();
        int[] found = new int[2];
        boolean[] returned = {false};
        int steps = stopAtEachStep(node.model(), n -> {
            returned[0] = false;
            n.storage.deleteReplica(FIRST);
            returned[0] = true;
            n.clock().run();
        }, (after, what) -> {
            boolean isThere = after.storage.replicas().contains(FIRST);
            found[isThere ? 1 : 0]++;
            assertFalse(isThere && returned[0], what + ": it came back");
            if (isThere) {
                NodeFixture.check(after.start(FIRST), 30);
            }
            assertTrue(after.storage.replicas().contains(SECOND), what);
            after.clock().run();
            assertEquals(List.of(), after.model().list(TRASH), what);
            NodeFixture last = NodeFixture.on(after.model().afterPowerLoss(new BitSet())).open();
            assertEquals(isThere, last.storage.replicas().contains(FIRST), what + ", and a power loss after that");
            if (isThere) {
                NodeFixture.check(last.start(FIRST), 30);
            }
        });
        assertTrue(steps > 10 && found[0] > 0 && found[1] > 0);
    }

    @Test
    void aKillAndThenAPowerLossLoseNoConfirmedWrite() throws Exception {
        // TST-005 C-16, UC-1, REQ-009 AC1, AC2: what the killed run had not synced counts as soon as the next run
        // confirms something that builds on it
        ModelDisk before = NodeFixture.emptyDisk();
        NodeFixture.on(before).open().storage.close();
        int disks = 0;
        int goneOn = 0;
        boolean done = false;
        int stop = 1;
        for (; !done; stop++) {
            NodeFixture node = NodeFixture.on(before.afterKill()).open();
            node.model().stopBefore(node.model().steps().size() + stop);
            long confirmed = 0;
            try {
                node.create(FIRST);
                Replica replica = node.start(FIRST);
                for (int i = 1; i <= 12; i++) {
                    NodeFixture.write(replica, i);
                    confirmed = i;
                    if (i % 4 == 0) {
                        replica.store().flush();
                        replica.log().notNeededBefore(i + 1);
                        node.clock().run();
                    }
                }
                done = true;
            } catch (ModelDisk.Stopped | LogFailed e) {
                // The process is killed here.
            }
            NodeFixture second = NodeFixture.on(node.model().afterKill()).open();
            if (!second.storage.replicas().contains(FIRST)) {
                assertEquals(0, confirmed);
                continue;
            }
            goneOn++;
            Replica replica = second.start(FIRST);
            long position = replica.store().position() + 1;
            assertTrue(position > confirmed);
            NodeFixture.write(replica, position); // Confirmed, so everything before it is too.
            second.clock().run();
            for (BitSet kept : ModelDisk.combinations(second.model().openChoices(), 32, new Random(stop))) {
                String what = "killed at stop " + stop + " with " + confirmed + " confirmed, " + position
                        + " confirmed by the next run, kept " + kept;
                NodeFixture third = NodeFixture.on(second.model().afterPowerLoss(kept)).open();
                assertTrue(third.storage.replicas().contains(FIRST), what + ": the replica is gone");
                Replica last = third.openReplica(FIRST);
                assertEquals(ReplicaReport.State.INTACT, last.report().state(), what + ": " + last.report());
                NodeFixture.begin(last);
                NodeFixture.check(last, position);
                disks++;
            }
        }
        System.out.println("node simulator, killed and then a power loss: " + (stop - 2) + " stops, " + goneOn
                + " with the replica, " + disks + " disks");
        assertTrue(goneOn > 50);
    }

    @Test
    void aKillDuringASplitAndThenAPowerLossKeepTheSecondHalf() throws Exception {
        // TST-005 C-12, REQ-009 AC1: the next run uses the second half before the first one applied the split again
        NodeFixture before = NodeFixture.inMemory().open().create(FIRST);
        Replica whole = before.start(FIRST);
        for (int i = 1; i <= 9; i++) {
            NodeFixture.write(whole, i);
        }
        whole.store().flush();
        before.storage.close();
        int used = 0;
        boolean done = false;
        int stop = 1;
        for (; !done; stop++) {
            NodeFixture node = NodeFixture.on(before.model().afterKill()).open();
            Replica first = node.start(FIRST);
            first.log().append(10, List.of(StoreFixture.split(5)), 9, true);
            node.model().stopBefore(node.model().steps().size() + stop);
            try {
                first.store().split(10, AppliedEntry.nothing(1, 10), 5, new SecondReplica(SECOND.shard(),
                        SECOND.replica(), new byte[]{2}, new byte[0], ShardIndex.NONE));
                done = true;
            } catch (ModelDisk.Stopped | LogFailed e) {
                // The process is killed here.
            }
            NodeFixture next = NodeFixture.on(node.model().afterKill()).open();
            if (!next.storage.replicas().contains(SECOND)) {
                continue;
            }
            used++;
            Replica second = next.start(SECOND);
            long position = second.store().position() + 1;
            LogEntry more = StoreFixture.record(SegmentFixture.put(7, "more", NodeFixture.DIMENSION, 1));
            second.log().append(position, List.of(more), position - 1, true);
            NodeFixture last = NodeFixture.on(next.model().afterPowerLoss(new BitSet())).open();
            assertTrue(last.storage.replicas().contains(SECOND), "stop " + stop + ": the second half is gone");
            assertEquals(position, last.start(SECOND).store().position(), "stop " + stop);
        }
        assertTrue(used > 3, used + " stops left a second half");
    }

    @Test
    void twoReplicasOfANewShardAreMadeAtOnce() throws Exception {
        // TST-005 U-31: another call makes the directory of the shard first
        NodeFixture node = NodeFixture.inMemory().open();
        ReplicaId other = new ReplicaId(FIRST.shard(), 4);
        boolean[] did = {false};
        node.model().failNext(1, (op, path) -> {
            if (!did[0] && op == ModelDisk.Op.CREATE_DIRECTORY && path.equals(NodeFixture.directory(FIRST).getParent())) {
                did[0] = true;
                try {
                    node.create(other);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return false;
        });
        node.create(FIRST);
        assertTrue(did[0]);
        assertEquals(Set.of(FIRST, other), Set.copyOf(node.storage.replicas()));
        node.storage.close();
    }

    @Test
    void aReplicaDeletedWhileTheTrashIsEmptiedIsWholeOrGone() throws Exception {
        // TST-005 C-19: its move is not synced yet when the trash is read
        ModelDisk disk = NodeFixture.emptyDisk();
        boolean[] moves = {false};
        NodeFixture node = new NodeFixture(new OpenFiles(disk, 100) {
            @Override
            public List<String> list(Path directory) throws IOException {
                if (moves[0] && directory.equals(TRASH)) {
                    moves[0] = false;
                    disk.rename(NodeFixture.directory(FIRST), TRASH.resolve("99")); // Another thread, just before.
                }
                return super.list(directory);
            }
        }, new ManualBackground()).open().create(FIRST, SECOND);
        NodeFixture.write(node.start(FIRST), 1);
        NodeFixture.close(node.open.get(FIRST));
        node.storage.deleteReplica(SECOND);
        moves[0] = true;
        node.clock().run();
        assertFalse(moves[0]);
        int whole = 0;
        for (BitSet kept : ModelDisk.combinations(disk.openChoices(), 256, new java.util.Random(1))) {
            NodeFixture after = NodeFixture.on(disk.afterPowerLoss(kept)).open();
            if (after.storage.replicas().contains(FIRST)) {
                NodeFixture.check(after.start(FIRST), 1);
                whole++;
            }
        }
        System.out.println("C-19: the replica was whole on " + whole + " disks, and gone on the others");
    }

    // ---- A disk that fails or is full ----

    @Test
    void whatCannotBeDeletedIsTriedEachMinute() throws Exception {
        // TST-005 C-19, DES-005 Failure handling
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        boolean[] stuck = {true};
        node.model().failNext(1_000, (op, path) -> stuck[0] && op == ModelDisk.Op.DELETE
                && path.getFileName().toString().equals("manifest"));
        node.storage.deleteReplica(FIRST);
        node.clock().run();
        assertEquals(List.of("1"), node.model().list(TRASH));
        assertEquals(List.of("manifest"), node.model().list(TRASH.resolve("1")), "the rest gave its space back");
        node.clock().advance(59 * SECOND_NANOS);
        NodeFixture after = NodeFixture.on(node.model().afterKill()).open(); // The next start.
        after.clock().run();
        assertEquals(List.of(), after.model().list(TRASH));
        assertEquals(List.of(SECOND), after.storage.replicas());
        stuck[0] = false;
        assertEquals(List.of("1"), node.model().list(TRASH));
        node.clock().advance(2 * SECOND_NANOS);
        assertEquals(List.of(), node.model().list(TRASH));

        // A file inside a replica that goes on: an old segment.
        Replica replica = node.start(SECOND);
        NodeFixture.write(replica, 1);
        boolean[] of = {true};
        node.model().failNext(1, (op, path) -> of[0] && op == ModelDisk.Op.RENAME && path.getFileName().toString()
                .equals("manifest.tmp"));
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.CREATE && path.getFileName().toString()
                .equals("manifest.tmp"));
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.DELETE && path.getFileName().toString()
                .equals("keys"));
        assertThrows(IOException.class, () -> replica.store().flush());
        assertEquals(1, node.model().list(TRASH).size());
        assertEquals(List.of(), node.model().list(NodeFixture.directory(SECOND).resolve("segments")));
        node.clock().advance(61 * SECOND_NANOS);
        assertEquals(List.of(), node.model().list(TRASH));
        NodeFixture.check(replica, 1);
        node.storage.close();
    }

    /**
     * Lets the n-th operation fail, and the next ones of its kind on the same name. Returns whether one did.
     *
     * @param on nothing fails while this is false
     */
    private static boolean[] failAt(ModelDisk disk, int n, int times, boolean[] on) {
        boolean[] did = {false};
        ModelDisk.Step[] first = {null};
        int[] left = {n};
        disk.failNext(times, (op, path) -> {
            if (!on[0]) {
                return false;
            }
            if (first[0] != null) {
                return op == first[0].op() && path.getFileName().equals(first[0].path().getFileName());
            }
            if (--left[0] == 0) {
                first[0] = new ModelDisk.Step(op, path);
                did[0] = true;
            }
            return did[0];
        });
        return did;
    }

    @Test
    void eachOperationOfMakingAndDeletingFails() throws Exception {
        // TST-005 I-1: once, and three times in a row
        for (int times : new int[]{1, 3}) {
            int failed = 0;
            for (int n = 1; ; n++) {
                NodeFixture node = NodeFixture.inMemory().open().create(SECOND);
                boolean[] on = {true};
                boolean[] did = failAt(node.model(), n, times, on);
                String what = "operation " + n + " failed " + times + " times";
                untilDone(() -> {
                    try {
                        node.create(FIRST);
                    } catch (FileAlreadyExistsException e) {
                        throw e;
                    } catch (IOException e) {
                        assertTrue(times > 1 || !node.storage.replicas().contains(FIRST), what + ": it was not taken back");
                        throw e;
                    }
                }, FileAlreadyExistsException.class, what);
                assertEquals(Set.of(FIRST, SECOND), Set.copyOf(node.storage.replicas()), what);
                assertTrue(times > 1 || NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open().storage
                        .replicas().contains(FIRST), what + ": it does not survive a power loss");
                Replica replica = openPatiently(node, what);
                on[0] = false; // Other tests let the operations of its use fail.
                NodeFixture.begin(replica);
                NodeFixture.write(replica, 1);
                NodeFixture.check(replica, 1);
                NodeFixture.close(replica);
                on[0] = true;
                untilDone(() -> node.storage.deleteReplica(FIRST), null, what);
                assertEquals(List.of(SECOND), node.storage.replicas(), what);
                assertEquals(List.of(SECOND), NodeFixture.on(node.model().afterPowerLoss(new BitSet())).open().storage
                        .replicas(), what);
                node.clock().advance(200 * SECOND_NANOS);
                assertEquals(List.of(), node.model().list(TRASH), what);
                node.storage.close();
                assertEquals(0, node.model().openFiles(), what);
                failed += did[0] ? 1 : 0;
                if (!did[0]) {
                    break;
                }
            }
            System.out.println("I-1: each of " + failed + " operations of making, opening and deleting a replica failed "
                    + times + " times");
            assertTrue(failed > 40, failed + " operations");
        }
    }

    /** A disk on which a start finds replicas with data, an unfinished one, and something in the trash. */
    private static ModelDisk diskOfAKilledRun() throws IOException {
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST, SECOND);
        Replica replica = node.start(FIRST);
        NodeFixture.write(replica, 1);
        replica.store().flush();
        NodeFixture.write(replica, 2);
        ModelDisk disk = node.model();
        for (Path directory : List.of(DATA.resolve("shards").resolve("7").resolve("9.tmp"), TRASH.resolve("4"))) {
            disk.createDirectory(directory);
            disk.create(directory.resolve("file")).close();
            disk.syncDirectory(directory);
            disk.syncDirectory(directory.getParent());
        }
        disk.createDirectory(DATA.resolve("shards").resolve("12")); // A shard whose replica was never made.
        disk.link(DATA.resolve("LOCK"), DATA.resolve("LOCK.link"));
        return disk.afterKill();
    }

    /** That this run, or the next one, has every confirmed write and nothing that is left over. */
    private static void checkStarted(NodeFixture node, String what) throws IOException {
        assertEquals(Set.of(FIRST, SECOND), Set.copyOf(node.storage.replicas()), what);
        NodeFixture.check(node.start(FIRST), 2);
        NodeFixture.check(node.start(SECOND), 0);
        node.clock().advance(200 * SECOND_NANOS);
        assertEquals(List.of(), node.model().list(TRASH), what);
        node.storage.close();
        assertEquals(0, node.model().openFiles(), what);
    }

    @Test
    void eachOperationOfAStartFails() throws Exception {
        // TST-005 I-1, U-34 to U-36: once, and three times in a row
        for (int times : new int[]{1, 3}) {
            int stopped = 0;
            int n = 1;
            for (boolean isDone = false; !isDone; n++) {
                NodeFixture node = NodeFixture.on(diskOfAKilledRun());
                boolean[] on = {true};
                boolean[] did = failAt(node.model(), n, times, on);
                String what = "operation " + n + " of a start failed " + times + " times";
                boolean started = false;
                try {
                    node.open();
                    started = true;
                    node.clock().run(); // The trash is emptied in the background.
                } catch (IOException e) {
                    assertFalse(e instanceof UnknownFormat || e instanceof HardLinksMissing && times == 1,
                            () -> what + ": " + e);
                    assertEquals(0, node.model().openFiles(), what);
                    stopped++;
                }
                on[0] = false;
                isDone = !did[0];
                ModelDisk left = node.model().afterPowerLoss(new BitSet());
                checkStarted(started ? node : NodeFixture.on(node.model()).open(), what); // The lock is free.
                checkStarted(NodeFixture.on(left).open(), what + ", and a power loss");
            }
            System.out.println("I-1: each of " + (n - 2) + " operations of a start failed " + times + " times, " + stopped
                    + " stopped it");
            assertTrue(n > 40 && stopped > 10, n + " operations, " + stopped + " stopped the start");
        }
    }

    @Test
    void theDiskIsFullAtAStart() throws Exception {
        // TST-005 I-6, U-37: a start needs hardly any room, and a full disk must not keep the operator out
        for (long room = 0; room <= 4_096; room += 512) {
            for (boolean isNew : new boolean[]{true, false}) {
                NodeFixture node = NodeFixture.on(isNew ? NodeFixture.emptyDisk() : diskOfAKilledRun());
                node.model().capacity(node.model().used() + room);
                String what = (isNew ? "a new node, " : "an old node, ") + room + " bytes free";
                node.open(); // It writes nothing but names.
                node.model().capacity(Long.MAX_VALUE);
                if (isNew) {
                    node.create(FIRST, SECOND);
                    Replica replica = node.start(FIRST);
                    NodeFixture.write(replica, 1);
                    NodeFixture.write(replica, 2);
                    NodeFixture.close(replica);
                }
                checkStarted(node, what);
            }
        }
        System.out.println("I-6: 18 starts on a disk with at most 4 KiB free");
    }

    private static void untilDone(StoreFixture.Work work, Class<? extends IOException> alsoDone, String what)
            throws IOException {
        for (int i = 0; i < 5; i++) {
            try {
                work.run();
                return;
            } catch (IOException e) {
                if (alsoDone != null && alsoDone.isInstance(e)) {
                    return;
                }
            }
        }
        throw new AssertionError(what + ": it never worked again");
    }

    private static Replica openPatiently(NodeFixture node, String what) throws IOException {
        Replica[] opened = {null};
        untilDone(() -> {
            opened[0] = node.openReplica(FIRST);
            if (opened[0].store() == null) {
                opened[0].log().close();
                throw opened[0].report().damage(); // Three failed reads are damage. DES-007 would fill it again.
            }
        }, null, what);
        return opened[0];
    }

    @Test
    void aNewReplicaThatCannotBeTakenBackIsNotUsed() throws Exception {
        // TST-005 I-1, REQ-009 AC2: nobody knows whether its name survives a power loss
        Path directory = NodeFixture.directory(FIRST);
        boolean[] on = {true};
        NodeFixture node = NodeFixture.inMemory().open();
        node.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC_DIRECTORY && path.equals(directory.getParent()));
        node.model().failNext(100, (op, path) -> on[0] && op == ModelDisk.Op.RENAME && path.startsWith(TRASH));
        assertThrows(IOException.class, () -> node.create(FIRST));
        assertTrue(node.model().exists(directory));
        assertEquals(List.of(), node.storage.replicas());
        assertThrows(IOException.class, () -> node.openReplica(FIRST));
        assertThrows(IOException.class, () -> node.storage.deleteReplica(FIRST));
        on[0] = false;
        assertEquals(ReplicaReport.State.MISSING, node.openReplica(FIRST).report().state());
        NodeFixture.check(node.create(FIRST).start(FIRST), 0);

        // One that got no name, and whose files can neither be deleted nor moved.
        boolean[] stuck = {true};
        node.model().failNext(100, (op, path) -> stuck[0] && (op == ModelDisk.Op.RENAME || op == ModelDisk.Op.DELETE));
        assertThrows(IOException.class, () -> node.create(SECOND));
        assertEquals(List.of(FIRST), node.storage.replicas());
        stuck[0] = false;
        NodeFixture.check(node.create(SECOND).start(SECOND), 0);
        node.storage.close();
    }

    @Test
    void theDiskFillsUpWhileAReplicaIsMade() throws Exception {
        // TST-005 I-6
        int full = 0;
        for (long room = 0; ; room += 512) {
            NodeFixture node = NodeFixture.inMemory().open().create(SECOND);
            ModelDisk disk = node.model();
            disk.capacity(disk.used() + room);
            String what = room + " bytes were free";
            try {
                node.create(FIRST);
                System.out.println("I-6: " + full + " sizes of free space were too small for a new replica");
                assertTrue(full > 30);
                return;
            } catch (IOException e) {
                full++;
                assertEquals(List.of(SECOND), node.storage.replicas(), what);
            }
            disk.capacity(Long.MAX_VALUE);
            node.create(FIRST);
            NodeFixture.check(node.start(FIRST), 0);
        }
    }

    // ---- Disk space ----

    @Test
    void theStateOfTheDiskStopsAppendsSnapshotsAndCompaction() throws Exception {
        // TST-005 U-37, DES-005 Disk space: read each second
        NodeFixture node = NodeFixture.inMemory();
        node.settings = new Storage.Settings(LogFixture.SMALL,
                StoreSettings.DEFAULT.withCompaction(new CompactionQueue.Limits(1, 1L << 50, 600 * SECOND_NANOS)));
        long gib = 1L << 30;
        ModelDisk disk = node.model();
        disk.capacity(200 * gib);
        node.open().create(FIRST, SECOND);
        Replica replica = node.start(FIRST);
        NodeFixture.write(replica, 1);
        Replica records = node.storage.openReplica(SECOND, true, ShardIndex.NONE); // May use the last part.
        NodeFixture.begin(records);
        node.clock().advance(3 * SECOND_NANOS); // The log prepares its next file and writes a closing group.
        assertEquals(new DiskState(DiskState.Level.OK, disk.capacity() - disk.used()), node.storage.diskState());

        setFree(node, gib);
        assertEquals(new DiskState(DiskState.Level.FULL, gib), node.storage.diskState());
        assertThrows(DiskFull.class, () -> NodeFixture.write(replica, 2));
        replica.log().writeState(new byte[]{1}); // DES-007 must still be able to write its mark.
        replica.store().flush(); // Flushes go on, because they let log files be deleted.
        assertEquals(1, replica.store().flushedPosition());
        for (int i = 1; i <= 4; i++) { // Four segments of one size, which would be merged.
            NodeFixture.write(records, i);
            records.store().flush();
        }
        Path segments = NodeFixture.directory(SECOND).resolve("segments");
        node.clock().advance(1_300 * SECOND_NANOS);
        assertEquals(4, disk.list(segments).size(), "no compaction starts");

        setFree(node, 11 * gib);
        assertEquals(DiskState.Level.LOW, node.storage.diskState().level());
        NodeFixture.write(replica, 2); // Followers and deletes go on. Leaders refuse puts themselves (DES-007).
        try (Snapshot snapshot = replica.store().openSnapshot()) { // One that only the disk speaks against.
            assertThrows(DiskFull.class, () -> replica.store().receiveSnapshot(snapshot.manifest()));
        }
        assertEquals(1, disk.list(segments).size(), "the change of the level started what fits");
        NodeFixture.check(replica, 2);
        NodeFixture.check(records, 4);
        node.storage.close();
    }

    private static void setFree(NodeFixture node, long bytes) {
        ModelDisk disk = node.model();
        disk.free(bytes);
        node.clock().advance(SECOND_NANOS);
    }
}
