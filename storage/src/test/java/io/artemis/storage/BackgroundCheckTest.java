package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;

import org.slf4j.event.Level;

import static io.artemis.storage.NodeFixture.FIRST;
import static io.artemis.storage.NodeFixture.SECOND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005 U-30, F-2, F-3, S-5: damage on a disk is found, told and never read. */
class BackgroundCheckTest {

    private static final long SECOND_NANOS = 1_000_000_000L;
    private static final long HOUR = 3_600 * SECOND_NANOS;
    private static final String MARKER = "MARKER";

    /** Each file again after an hour, at 100,000 bytes per second. */
    private static final BackgroundCheck.Limits HOURLY = new BackgroundCheck.Limits(100_000, HOUR);

    private static Storage.Settings settings(BackgroundCheck.Limits check, CompactionQueue.Limits compaction) {
        StoreSettings usual = StoreSettings.DEFAULT;
        return new Storage.Settings(LogFixture.SMALL, new StoreSettings(1_000 * HOUR, usual.quietNanos(),
                usual.flushAfterLogBytes(), usual.retryNanos(), usual.memoryNanos(), usual.failuresTold(),
                usual.oldViewNanos(), usual.lookupNanos(), usual.segmentDisk(), compaction, check, Set.of()));
    }

    private static NodeFixture node(Disk disk) {
        NodeFixture node = new NodeFixture(disk, new ManualBackground());
        node.settings = settings(HOURLY, CompactionQueue.Limits.NONE);
        return node;
    }

    /** A replica with two segments, several log files that are still needed, and entries in memory. */
    private static Replica fill(NodeFixture node, ReplicaId id) throws IOException {
        Replica replica = node.create(id).start(id);
        for (int i = 1; i <= 60; i++) {
            NodeFixture.write(replica, i);
            if (i == 20 || i == 40) {
                replica.store().flush();
            }
        }
        node.clock().run(); // Log files that are not needed any more go.
        return replica;
    }

    /** One read of the disk. */
    private record Read(long at, Path path, long offset, long length) {
    }

    /** The same disk, which notes each read with its time. */
    private static Disk noting(ModelDisk disk, ManualBackground clock, List<Read> reads) {
        return (Disk) Proxy.newProxyInstance(Disk.class.getClassLoader(), new Class<?>[]{Disk.class},
                (proxy, method, arguments) -> {
                    Object result = Gate.call(method, disk, arguments);
                    if (!(result instanceof Disk.File file)) {
                        return result;
                    }
                    Path path = (Path) arguments[0];
                    return Proxy.newProxyInstance(Disk.class.getClassLoader(), new Class<?>[]{Disk.File.class},
                            (p, m, a) -> {
                                if (m.getName().equals("read")) {
                                    reads.add(new Read(clock.nanoTime(), path, (long) a[1],
                                            ((MemorySegment) a[0]).byteSize()));
                                }
                                return Gate.call(m, file, a);
                            });
                });
    }

    @Test
    void theRateAndTheTimeAreThoseOfTheDesign() {
        // TST-005 U-30
        assertEquals(new BackgroundCheck.Limits(20 << 20, 7 * 24 * HOUR), StoreSettings.DEFAULT.check());
    }

    @Test
    void nothingIsPlannedAfterTheEnd() {
        // TST-005 U-30
        ManualBackground clock = new ManualBackground();
        BackgroundCheck check = new BackgroundCheck(clock, HOURLY);
        check.start();
        clock.advance(5 * 60 * SECOND_NANOS);
        assertEquals(1, clock.planned());
        check.end();
        clock.advance(5 * 60 * SECOND_NANOS);
        assertEquals(0, clock.planned());
    }

    @Test
    @Timeout(60)
    void aLogFileThatIsDeletedMeanwhileIsNoDamage() throws Exception {
        // TST-005 U-30: it goes between the look at the list and the opening
        ManualBackground clock = new ManualBackground();
        ManualBackground other = new ManualBackground();
        Thread[] checker = {null};
        Background both = (Background) java.lang.reflect.Proxy.newProxyInstance(Background.class.getClassLoader(),
                new Class<?>[]{Background.class}, (proxy, method, arguments) -> Gate.call(method,
                        method.getName().equals("execute") && Thread.currentThread() != checker[0] ? other : clock,
                        arguments));
        Gate gate = new Gate((method, path) -> method.equals("open")
                && path.getParent().getFileName().toString().equals("log"));
        NodeFixture node = new NodeFixture(gate.in(NodeFixture.emptyDisk()), both);
        node.settings = settings(HOURLY, CompactionQueue.Limits.NONE);
        Replica replica = node.open().create(FIRST).start(FIRST);
        for (int i = 1; i <= 60; i++) {
            NodeFixture.write(replica, i);
            other.run();
        }
        Path log = NodeFixture.directory(FIRST).resolve("log");
        int before = node.disk.list(log).size();
        gate.arm();
        checker[0] = Thread.ofPlatform().start(() -> clock.advance(2 * 60 * SECOND_NANOS));
        gate.reached.await();
        replica.store().flush();
        replica.log().notNeededBefore(61);
        other.run();
        assertTrue(node.disk.list(log).size() < before, "no file was deleted");
        gate.goOn.countDown();
        checker[0].join();
        assertEquals(List.of(), node.damages);
        assertEquals(1, node.storage.check().replicas());
        node.storage.close();
    }

    @Test
    void everyFileIsReadOnceInEachRoundAndNotFaster() throws Exception {
        // TST-005 U-30: past the cache, and at no more than the rate
        ManualBackground clock = new ManualBackground();
        List<Read> reads = new ArrayList<>();
        ModelDisk disk = NodeFixture.emptyDisk();
        NodeFixture node = new NodeFixture(noting(disk, clock, reads), clock);
        node.settings = settings(HOURLY, CompactionQueue.Limits.NONE);
        node.open();
        fill(node, FIRST);
        fill(node, SECOND);
        long start = clock.nanoTime();
        for (int round = 0; round < 3; round++) {
            reads.clear();
            clock.advance(59 * 60 * SECOND_NANOS);
            Map<Path, Long> bytes = new TreeMap<>();
            long last = start;
            long before = 0;
            for (Read read : reads) {
                assertTrue(read.at() - last >= (before - 24) * 1e9 / HOURLY.bytesPerSecond() - 1
                        || read.at() == last, "round " + round + ": " + read + " came too early");
                before = read.at() == last ? before + read.length() : read.length();
                last = read.at();
                bytes.merge(read.path(), read.length(), Long::sum);
            }
            Set<Path> files = new HashSet<>(disk.files());
            files.removeIf(path -> path.toString().contains("LOCK") || path.toString().endsWith(".tmp"));
            assertTrue(files.size() > 20, files.toString());
            for (Path file : files) {
                long read = bytes.getOrDefault(file, 0L);
                int size = disk.content(file).length;
                boolean isLog = file.getParent().getFileName().toString().equals("log");
                // `state` and the manifest begin with a header that is read once more, and a log file ends in zeros.
                assertTrue(isLog ? read >= LogFormat.PAGE && read <= 2L * size : read >= size && read <= size + 24L,
                        "round " + round + ": " + read + " bytes of " + file + " were read, and it has " + size);
            }
            long all = bytes.values().stream().mapToLong(Long::longValue).sum();
            long lastPiece = 1 << 17;
            assertTrue((reads.getLast().at() - reads.getFirst().at()) * (double) HOURLY.bytesPerSecond() / 1e9
                    >= all - lastPiece, "round " + round + ": " + all + " bytes came too early");
            assertTrue(reads.getLast().at() - start < 2 * 60 * SECOND_NANOS, "a round takes less than two minutes");
            clock.advance(60 * SECOND_NANOS);
            start += HOUR;
        }
        assertEquals(List.of(), node.damages);
        node.storage.close();
        assertEquals(0, disk.openFiles());
        reads.clear();
        clock.advance(3 * HOUR);
        assertEquals(0, reads.size(), "nothing is read after the end");
    }

    @Test
    void everyReplicaHasItsTurnWhenTheTimeIsTooShort() throws Exception {
        // TST-005 U-30: a node with more data than it can read in the period leaves no replica out
        ManualBackground clock = new ManualBackground();
        List<Read> reads = new ArrayList<>();
        NodeFixture node = new NodeFixture(noting(NodeFixture.emptyDisk(), clock, reads), clock);
        node.settings = settings(new BackgroundCheck.Limits(HOURLY.bytesPerSecond(), SECOND_NANOS),
                CompactionQueue.Limits.NONE);
        node.open();
        List<ReplicaId> all = List.of(FIRST, SECOND, new ReplicaId(11, 2));
        for (ReplicaId id : all) {
            fill(node, id);
        }
        reads.clear();
        clock.advance(HOUR);
        List<Long> rounds = all.stream().map(id -> reads.stream()
                .filter(read -> read.path().equals(NodeFixture.directory(id).resolve("manifest")) && read.offset() == 0)
                .count()).toList();
        long least = rounds.stream().mapToLong(Long::longValue).min().orElseThrow();
        long most = rounds.stream().mapToLong(Long::longValue).max().orElseThrow();
        assertTrue(least >= 10 && most - least <= 2, rounds.toString());
        node.storage.close();
    }

    @Test
    void damageThatNoRequestReadsIsFoundInOneRound() throws Exception {
        // TST-005 U-30, REQ-009 AC3: in every file, at several places
        NodeFixture before = node(NodeFixture.emptyDisk()).open();
        fill(before, FIRST);
        List<Path> files = before.model().files().stream().filter(path -> path.startsWith(NodeFixture.directory(FIRST))
                && !path.toString().endsWith(".tmp")).toList();
        int cases = 0;
        int inLogs = 0;
        for (Path file : files) {
            boolean isLog = file.getParent().getFileName().toString().equals("log");
            int size = before.model().content(file).length;
            for (int part = 0; part < 8; part++) {
                NodeFixture node = node(NodeFixture.emptyDisk()).open(); // The same bytes each time but for file ids.
                fill(node, FIRST);
                fill(node, SECOND);
                long misses = misses(node);
                byte[] bytes = node.model().content(file);
                int at = part == 7 ? size - 1 : size / 7 * part;
                if (isLog && isUnused(bytes, at)) {
                    continue;
                }
                node.model().damage(file, at);
                RecordingLogs.clear();
                node.clock().advance(3 * 60 * SECOND_NANOS);
                String what = file + ", byte " + at + " of " + size;
                assertEquals(1, node.damages.size(), what);
                assertEquals(file, node.damages.getFirst().file(), what);
                assertEquals(misses, misses(node), "it goes past the cache");
                String line = lineOfDamage();
                assertTrue(line.startsWith("Shard 7, replica 3: ") && line.contains(file.toString())
                        && line.contains("at byte " + node.damages.getFirst().offset()), line);
                node.clock().advance(2 * HOUR);
                assertEquals(1, node.damages.size(), what + ": it is told once");
                node.storage.close();
                assertEquals(0, node.model().openFiles(), what);
                cases++;
                inLogs += isLog ? 1 : 0;
            }
        }
        System.out.println("U-30: " + cases + " changed bytes in " + files.size() + " files were found, " + inLogs
                + " of them in log files");
        assertTrue(cases > 60 && inLogs > 10, cases + " cases, " + inLogs + " in logs");
    }

    private static long misses(NodeFixture node) {
        long sum = 0;
        for (BlockFileType type : Segment.TYPES) {
            sum += node.storage.cache().misses(type);
        }
        return sum;
    }

    /** Whether nothing was written here: a page of zeros, or the rest of the first page. */
    private static boolean isUnused(byte[] bytes, int at) {
        int page = at / LogFormat.PAGE * LogFormat.PAGE;
        for (int i = page == 0 ? at : page; i < page + LogFormat.PAGE; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static String lineOfDamage() {
        List<String> lines = RecordingLogs.lines().stream().filter(line -> line.level() == Level.ERROR)
                .map(RecordingLogs.Line::message).toList();
        assertEquals(1, lines.size(), lines.toString());
        return lines.getFirst();
    }

    @Test
    void aFileThatIsGoneOrCutIsDamage() throws Exception {
        // TST-005 U-30
        for (String name : List.of("manifest", "state", "log")) {
            for (boolean isCut : new boolean[]{true, false}) {
                NodeFixture node = node(NodeFixture.emptyDisk()).open();
                fill(node, FIRST);
                Path file = NodeFixture.directory(FIRST).resolve(name);
                if (name.equals("log")) {
                    file = file.resolve(node.model().list(file).stream().filter(LogFormat::isNumber).sorted().findFirst()
                            .orElseThrow());
                }
                byte[] bytes = node.model().content(file);
                node.model().remove(file);
                if (isCut) {
                    node.model().put(file, java.util.Arrays.copyOf(bytes, 10));
                }
                node.clock().advance(3 * 60 * SECOND_NANOS);
                assertEquals(1, node.damages.size(), file.toString());
                assertEquals(file, node.damages.getFirst().file());
                node.storage.close();
            }
        }
    }

    @Test
    void aManifestThatTheDiskDidNotKeepIsDamage() throws Exception {
        // TST-005 U-30: an older one is intact, and the next start would go back to it
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = node.create(FIRST).start(FIRST);
        Path file = NodeFixture.directory(FIRST).resolve("manifest");
        byte[] old = node.model().content(file);
        NodeFixture.write(replica, 1);
        replica.store().flush();
        node.model().put(file, old);
        node.clock().advance(3 * 60 * SECOND_NANOS);
        assertEquals(file, node.damages.getFirst().file());
        node.storage.close();
    }

    @Test
    void aReplicaThatCannotBeReadIsTriedAgainAndStopsNoOther() throws Exception {
        // TST-005 U-30, I-2: a file that cannot be opened is not damaged
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        fill(node, FIRST);
        Replica other = fill(node, SECOND);
        boolean[] isShort = {true};
        int[] refused = {0};
        node.model().failNext(1_000, (op, path) -> {
            boolean fails = isShort[0] && op == ModelDisk.Op.OPEN && path.startsWith(NodeFixture.directory(FIRST))
                    && path.getParent().getFileName().toString().equals("log");
            refused[0] += fails ? 1 : 0;
            return fails;
        });
        Path file = NodeFixture.directory(SECOND).resolve("state");
        node.model().put(file, new byte[]{1});
        node.clock().advance(3 * 60 * SECOND_NANOS);
        assertEquals(1, refused[0]);
        assertEquals(file, node.damages.getFirst().file(), "the other one was checked");
        NodeFixture.close(other);
        node.clock().advance(600 * SECOND_NANOS);
        assertEquals(2, refused[0], "again after 10 minutes");
        isShort[0] = false;
        Path log = NodeFixture.directory(FIRST).resolve("log");
        String last = node.model().list(log).stream().filter(LogFormat::isNumber)
                .max(java.util.Comparator.comparingLong(Long::parseLong)).orElseThrow();
        node.model().damage(log.resolve(last), LogFormat.PAGE + 20);
        node.clock().advance(700 * SECOND_NANOS);
        assertEquals(2, node.damages.size());
        assertEquals(log.resolve(last), node.damages.getLast().file());
        node.storage.close();
    }

    @Test
    void aReplicaThatWasFilledAgainIsCheckedAgain() throws Exception {
        // TST-005 U-30, DES-007: damage of the new one is told too
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = fill(node, FIRST);
        Path state = NodeFixture.directory(FIRST).resolve("state");
        for (int i = 1; i <= 3; i++) {
            node.model().put(state, new byte[]{1});
            node.clock().advance(3 * 60 * SECOND_NANOS);
            assertEquals(i, node.damages.size());
            replica = replica.clear(77, NodeFixture.DIMENSION, 0, -1);
            NodeFixture.begin(replica);
            replica.log().writeState(new byte[]{5});
            NodeFixture.write(replica, 1);
            node.clock().advance(2 * HOUR);
            assertEquals(i, node.damages.size(), "the new one is whole");
        }
        node.storage.close();
    }

    @Test
    void aCompactionAndANewManifestDuringTheCheckAreNoDamage() throws Exception {
        // TST-005 U-30: files come and go while it reads
        for (int seconds = 60; seconds < 75; seconds++) {
            NodeFixture node = node(NodeFixture.emptyDisk());
            node.settings = settings(new BackgroundCheck.Limits(5_000, HOUR),
                    new CompactionQueue.Limits(1, 1L << 50, 1_000 * HOUR));
            node.open();
            Replica replica = fill(node, FIRST);
            node.clock().advance(seconds * SECOND_NANOS);
            Path segments = NodeFixture.directory(FIRST).resolve("segments");
            int before = node.model().list(segments).size();
            assertEquals(2, before);
            for (int i = 61; i <= 100; i++) {
                NodeFixture.write(replica, i);
                if (i % 20 == 0) {
                    replica.store().flush();
                    replica.log().notNeededBefore(i);
                }
            }
            node.clock().advance(600 * SECOND_NANOS);
            assertEquals(1, node.model().list(segments).size(), "they were merged, and no check holds the old ones");
            assertEquals(List.of(), node.damages);
            NodeFixture.check(replica, 100);
            node.storage.close();
            assertEquals(0, node.model().openFiles());
        }
    }

    @Test
    @Timeout(60)
    void closingAReplicaWaitsForThePieceThatIsRead() throws Exception {
        // TST-005 U-30: the caller may delete the files after `close`
        for (boolean isCleared : new boolean[]{false, true}) {
            ManualBackground clock = new ManualBackground();
            ModelDisk disk = NodeFixture.emptyDisk();
            Gate gate = new Gate((method, path) -> method.equals("read") && path.endsWith("vectors")
                    && clock.isRunning());
            NodeFixture node = new NodeFixture(gate.in(disk), clock);
            node.settings = settings(HOURLY, CompactionQueue.Limits.NONE);
            node.open();
            Replica replica = fill(node, FIRST);
            assertEquals(1, node.storage.check().replicas());
            gate.arm();
            Thread checker = Thread.ofPlatform().start(() -> clock.advance(2 * 60 * SECOND_NANOS));
            gate.reached.await();
            List<String> errors = java.util.Collections.synchronizedList(new ArrayList<>());
            Thread closer = Thread.ofPlatform().start(() -> {
                try {
                    if (isCleared) {
                        replica.clear(77, NodeFixture.DIMENSION, 0, -1);
                    } else {
                        NodeFixture.close(replica);
                    }
                } catch (IOException | RuntimeException e) {
                    errors.add(e.toString());
                }
            });
            closer.join(300);
            assertTrue(closer.isAlive(), "it did not wait for the read");
            gate.goOn.countDown();
            closer.join();
            checker.join();
            assertEquals(List.of(), errors);
            assertEquals(0, node.storage.check().replicas());
            clock.advance(2 * HOUR);
            assertEquals(List.of(), node.damages);
            node.storage.close();
            assertEquals(0, disk.openFiles());
        }
    }

    @Test
    @Timeout(60)
    void writesGoOnWhileStateIsRead() throws Exception {
        // TST-005 U-30: `state` may have 64 MiB, and no sync of the log waits for its check
        ManualBackground clock = new ManualBackground();
        Gate gate = new Gate((method, path) -> method.equals("read") && path.endsWith("state"));
        NodeFixture node = new NodeFixture(gate.in(NodeFixture.emptyDisk()), clock);
        node.settings = settings(HOURLY, CompactionQueue.Limits.NONE);
        Replica replica = fill(node.open(), FIRST);
        gate.arm();
        Thread checker = Thread.ofPlatform().start(() -> clock.advance(2 * 60 * SECOND_NANOS));
        gate.reached.await();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
        Thread writer = Thread.ofPlatform().start(() -> {
            try {
                replica.log().writeState(new byte[]{7});
            } catch (IOException | RuntimeException e) {
                errors.add(e);
            }
        });
        writer.join(300);
        assertTrue(writer.isAlive(), "on Windows it cannot replace the file now");
        Thread syncing = Thread.ofPlatform().start(() -> { // A lock that it waits for would end no timeout.
            try {
                NodeFixture.write(replica, 61);
                replica.log().sync();
            } catch (IOException | RuntimeException e) {
                errors.add(e);
            }
        });
        syncing.join(10_000);
        boolean isWaiting = syncing.isAlive();
        gate.goOn.countDown();
        checker.join();
        writer.join();
        syncing.join();
        assertFalse(isWaiting, "a sync waits neither for the check nor for that write");
        assertEquals(List.of(), errors);
        assertArrayEquals(new byte[]{7}, replica.log().readState());
        assertEquals(List.of(), node.damages);
        node.storage.close();
    }

    @Test
    void eachBlockOfALargeFileIsRead() throws Exception {
        // TST-005 U-30: a file of several pieces, with damage in its first, a middle and its last block
        for (int part = 0; part <= 2; part++) {
            NodeFixture node = node(NodeFixture.emptyDisk()).open();
            Replica replica = node.create(FIRST).start(FIRST);
            for (int i = 1; i <= 40; i++) {
                List<LogEntry> one = List.of(StoreFixture.record(secret(i, 4_000)));
                replica.log().append(i, one, i - 1, false);
                replica.store().apply(i, StoreFixture.applied(i, one));
            }
            replica.store().flush();
            Path segments = NodeFixture.directory(FIRST).resolve("segments");
            Path file = segments.resolve(node.model().list(segments).getFirst()).resolve("records");
            int blocks = (node.model().content(file).length - BlockFormat.HEADER) / BlockFormat.BLOCK;
            assertTrue(blocks > 2 * BackgroundCheck.PIECE / BlockFormat.BLOCK, blocks + " blocks");
            node.model().damage(file, BlockFormat.HEADER + (long) blocks * part / 2 * BlockFormat.BLOCK);
            node.clock().advance(10 * 60 * SECOND_NANOS);
            assertEquals(1, node.damages.size(), "part " + part);
            assertEquals(file, node.damages.getFirst().file());
            node.storage.close();
        }
    }

    @Test
    void damageInTheClosingGroupIsFound() throws Exception {
        // TST-005 U-30: the next start would take the log for damaged. Also when the group is of the run before
        for (boolean isOfRunBefore : new boolean[]{false, true}) {
            NodeFixture node = node(NodeFixture.emptyDisk()).open();
            fill(node, FIRST);
            node.clock().advance(5 * SECOND_NANOS); // Now it is there.
            Path last = newestLogFile(node);
            byte[] bytes = node.model().content(last);
            int page = bytes.length - LogFormat.PAGE;
            while (isUnused(bytes, page)) {
                page -= LogFormat.PAGE;
            }
            if (isOfRunBefore) {
                node.storage.close();
                Replica again = node.open().openReplica(FIRST);
                again.log().sync();
                again.store().start(); // A follower that gets no entry starts no file.
                assertEquals(last, newestLogFile(node));
            }
            node.model().damage(last, page + 20);
            node.clock().advance(3 * 60 * SECOND_NANOS);
            assertEquals(1, node.damages.size(), "of the run before: " + isOfRunBefore);
            assertEquals(last, node.damages.getFirst().file());
            assertEquals(page, node.damages.getFirst().offset());
            node.storage.close();
        }
    }

    private static Path newestLogFile(NodeFixture node) throws IOException {
        Path log = NodeFixture.directory(FIRST).resolve("log");
        return log.resolve(node.model().list(log).stream().filter(LogFormat::isNumber)
                .max(java.util.Comparator.comparingLong(Long::parseLong)).orElseThrow());
    }

    @Test
    void aNewSegmentThatIsDamagedIsWrittenAgain() throws Exception {
        // TST-005 U-30, DES-005 Failure handling: the memtable still has its records, so the replica is whole
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = node.create(FIRST).start(FIRST);
        NodeFixture.write(replica, 1);
        Path segments = NodeFixture.directory(FIRST).resolve("segments");
        boolean[] isDamaged = {false};
        node.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.SYNC_DIRECTORY && path.equals(segments) && !isDamaged[0]) {
                isDamaged[0] = true;
                node.model().damage(segments.resolve("1").resolve("records"), 50);
            }
            return false;
        });
        IOException e = assertThrows(IOException.class, () -> replica.store().flush());
        assertFalse(e instanceof Damaged, e.toString());
        assertTrue(isDamaged[0]);
        assertEquals(1, replica.store().flush());
        node.clock().advance(3 * 60 * SECOND_NANOS);
        assertEquals(List.of(), node.damages);
        NodeFixture.check(replica, 1);
        node.storage.close();
    }

    @Test
    void aClearThatFailedIsNoDamage() throws Exception {
        // TST-005 U-30, C-20: nobody knows which manifest is there, and the log failed for that
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = fill(node, FIRST);
        boolean[] isRenamed = {false};
        node.model().failNext(1, (op, path) -> {
            isRenamed[0] |= op == ModelDisk.Op.RENAME && path.getFileName().toString().startsWith("manifest");
            return isRenamed[0] && op == ModelDisk.Op.SYNC_DIRECTORY;
        });
        assertThrows(LogFailed.class, () -> replica.clear(77, NodeFixture.DIMENSION, 0, -1));
        node.clock().advance(3 * 60 * SECOND_NANOS);
        assertEquals(List.of(FIRST), node.told);
        assertEquals(List.of(), node.damages);
        assertThrows(LogFailed.class, node.storage::close);
    }

    // ---- Damage that a reader meets ----

    private static RecordView secret(int i) {
        return secret(i, 200);
    }

    private static RecordView secret(int i, int times) {
        VectorRecord record = new VectorRecord(Key.of(MARKER + "-key-" + i), Vector.of(new float[]{i, 1, 2, 3, 4}),
                Map.of(MARKER + "-name", MARKER + "-value"),
                Optional.of(Payload.of((MARKER + "-payload-" + i).repeat(times).getBytes(StandardCharsets.UTF_8))));
        MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(RecordCodec.sizeOf(record))]);
        RecordCodec.encodePut(record, i, entry, 0);
        try {
            return RecordCodec.open(entry, 0, entry.byteSize());
        } catch (CorruptRecordException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void noReadReturnsADamagedRecordAndNoLineShowsClientData() throws Exception {
        // TST-005 F-2, F-3, S-5, REQ-009 AC3, AC4, AC8, REQ-015 AC5
        int records = 60;
        int damaged = 0;
        int right = 0;
        for (BlockFileType type : Segment.TYPES) {
            for (int part = 0; part < 12; part++) {
                NodeFixture node = node(NodeFixture.emptyDisk()).open();
                Replica replica = node.create(FIRST).start(FIRST);
                for (int i = 1; i <= records; i++) {
                    List<LogEntry> one = List.of(StoreFixture.record(secret(i)));
                    replica.log().append(i, one, i - 1, true);
                    replica.store().apply(i, StoreFixture.applied(i, one));
                }
                replica.store().flush();
                NodeFixture.close(replica);
                Replica again = node.start(FIRST); // Nothing but the ends of `keys` is in the cache.
                Path segments = NodeFixture.directory(FIRST).resolve("segments");
                Path file = segments.resolve(node.model().list(segments).getFirst()).resolve(type.fileName());
                int size = node.model().content(file).length - 64; // Without the list of checksums at the end.
                node.model().damage(file, BlockFormat.HEADER + (size - BlockFormat.HEADER) / 12 * part);
                RecordingLogs.clear();
                int met = 0;
                try (ShardView view = again.store().view(Long.MAX_VALUE); Arena arena = Arena.ofConfined()) {
                    for (int i = 1; i <= records; i++) {
                        RecordView wanted = secret(i);
                        try {
                            RecordView found = view.get(i, wanted.key(), arena).orElseThrow();
                            assertTrue(SegmentFixture.same(wanted, found), "record " + i);
                            right++;
                        } catch (Damaged e) {
                            assertEquals(file, e.file());
                            assertFalse(e.getMessage().contains(MARKER));
                            met++;
                        }
                    }
                    if (met > 0) {
                        assertThrows(Damaged.class, () -> {
                            ShardView.Scan scan = view.scan();
                            for (RecordView found = scan.next(); found != null; found = scan.next()) {
                                assertTrue(SegmentFixture.same(secret((int) found.order()), found));
                            }
                        });
                    }
                }
                node.clock().run();
                // `keys` is small here, and a block of it may be in the cache since the start.
                assertTrue(met > 0 || type == BlockFileType.KEYS, file + ", part " + part);
                if (met > 0) {
                    damaged += met;
                    assertEquals(1, node.damages.size(), "told once, whoever met it");
                    String line = lineOfDamage();
                    assertTrue(line.contains("Shard 7") && line.contains(file.toString())
                            && line.contains("at byte " + node.damages.getFirst().offset()), line);
                }
                node.clock().advance(3 * 60 * SECOND_NANOS);
                assertEquals(1, node.damages.size(), "the check finds it at the latest: " + file);
                for (RecordingLogs.Line line : RecordingLogs.lines()) {
                    assertFalse(line.message().contains(MARKER), line.message());
                }
                node.storage.close();
            }
        }
        System.out.println("F-2: " + damaged + " reads met damage, and " + right + " gave the right record");
        assertTrue(damaged > 500 && right > 100, damaged + " damaged, " + right + " right");
    }

    @Test
    void damageInTheLogIsToldToo() throws Exception {
        // TST-005 F-3, REQ-009 AC3: a follower asks for old entries, or `replication` reads its state
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = fill(node, FIRST);
        NodeFixture.close(replica);
        Replica again = node.openReplica(FIRST); // Its last entries are not in memory.
        Path log = NodeFixture.directory(FIRST).resolve("log");
        String first = node.model().list(log).stream().filter(LogFormat::isNumber)
                .min(java.util.Comparator.comparingLong(Long::parseLong)).orElseThrow();
        node.model().damage(log.resolve(first), LogFormat.PAGE + 20);
        Path state = NodeFixture.directory(FIRST).resolve("state");
        node.model().put(state, new byte[]{1});
        RecordingLogs.clear();
        assertThrows(Damaged.class, () -> again.log().read(1, 1_000));
        assertThrows(Damaged.class, () -> again.log().readState());
        node.clock().run();
        assertEquals(1, node.damages.size());
        assertEquals(log.resolve(first), node.damages.getFirst().file());
        assertTrue(lineOfDamage().contains(log.resolve(first).toString()));
        node.clock().passTime(60 * SECOND_NANOS);
        RecordingLogs.clear();
        assertThrows(Damaged.class, () -> again.log().readState());
        assertTrue(lineOfDamage().endsWith("(and 1 more since the last line)"), lineOfDamage());
        node.storage.close();
    }

    @Test
    void aCutAndASplitTellOfDamageToo() throws Exception {
        // TST-005 F-3, REQ-009 AC3: whoever meets it
        NodeFixture node = node(NodeFixture.emptyDisk()).open();
        Replica replica = fill(node, FIRST);
        Path log = NodeFixture.directory(FIRST).resolve("log");
        replica.log().append(61, List.of(NodeFixture.record(61), NodeFixture.record(62)), 60, true);
        Path last = log.resolve(node.model().list(log).stream().filter(LogFormat::isNumber)
                .max(java.util.Comparator.comparingLong(Long::parseLong)).orElseThrow());
        byte[] bytes = node.model().content(last);
        int page = bytes.length - LogFormat.PAGE;
        while (isUnused(bytes, page)) {
            page -= LogFormat.PAGE;
        }
        node.model().damage(last, page + 20);
        RecordingLogs.clear();
        assertThrows(Damaged.class, () -> replica.log().startFileAt(62));
        node.clock().run();
        assertEquals(1, node.damages.size());
        assertEquals(last, node.damages.getFirst().file());
        assertTrue(lineOfDamage().contains(last.toString()));
        node.storage.close();

        NodeFixture other = node(NodeFixture.emptyDisk()).open();
        Replica split = fill(other, FIRST);
        Path segments = NodeFixture.directory(FIRST).resolve("segments");
        Path file = segments.resolve("1").resolve("records");
        other.model().damage(file, 50); // Its header, which only an opening reads.
        split.log().append(61, List.of(StoreFixture.split(5)), 60, true);
        RecordingLogs.clear();
        Damaged met = assertThrows(Damaged.class, () -> split.store().split(61, AppliedEntry.nothing(1, 10), 5,
                new SecondReplica(SECOND.shard(), SECOND.replica(), new byte[]{2}, new byte[0], ShardIndex.NONE)));
        assertEquals(file, met.file());
        other.clock().run();
        assertEquals(1, other.damages.size());
        assertEquals(file, other.damages.getFirst().file());
        assertTrue(lineOfDamage().contains(file.toString()));
        other.storage.close();
        assertEquals(0, other.model().openFiles());
    }
}
