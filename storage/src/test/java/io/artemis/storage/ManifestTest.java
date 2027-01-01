package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The manifest, and what opening a replica finds (TST-005 U-7, U-12b, U-33 to U-35, S-1). */
class ManifestTest {

    private static final Path PATH = StoreFixture.MANIFEST;

    private static Manifest.Segment segment(long number, long rows) {
        return new Manifest.Segment(number, rows, List.of(new Manifest.File(BlockFileType.KEYS, 131_072, 1),
                new Manifest.File(BlockFileType.RECORDS, 131_072, -2)), new long[Manifest.Segment.words(rows)]);
    }

    private static Manifest manifest(List<Manifest.Segment> segments, byte[] state) {
        return new Manifest(7, LogFixture.ID, 77, 5, 1, -3, 100, 4, segments.size(), 5_000, state, segments, 2_000, 3);
    }

    @Test
    void aManifestComesBackAsWritten() throws Exception {
        // TST-005 U-33
        for (int count : new int[]{0, 1, 3, 1_000}) {
            List<Manifest.Segment> segments = new ArrayList<>();
            for (int i = 1; i <= count; i++) {
                segments.add(segment(i, 60 + i));
                segments.getLast().gone()[0] = i;
            }
            Manifest written = manifest(segments, new byte[]{1, 2, 3});
            byte[] bytes = written.encode();
            Manifest read = Manifest.decode(bytes, PATH);
            assertArrayEquals(bytes, read.encode());
            assertEquals(written.id(), read.id());
            assertEquals(count, read.segments().size());
            assertArrayEquals(new byte[]{1, 2, 3}, read.state());
            assertEquals(List.of(7L, 77L, 1L, -3L, 100L, 4L, 5_000L, 2_000L, 3L), List.of(read.number(), read.collection(),
                    read.low(), read.high(), read.flushed(), read.term(), read.bytes(), read.nextSegment(),
                    read.firstLogFile()));
        }
    }

    @Test
    void aManifestOverALimitIsNotWritten() {
        // DES-005, Manifest: it could not be read again
        List<Manifest.Segment> many = new ArrayList<>();
        for (int i = 1; i <= 1_001; i++) {
            many.add(segment(i, 1));
        }
        assertThrows(IOException.class, () -> manifest(many, new byte[0]).encode());
        assertThrows(IOException.class, () -> manifest(List.of(), new byte[(64 << 20) + 1]).encode());
        Manifest.Segment large = new Manifest.Segment(1, (1L << 28) + 1, List.of(), new long[0]);
        assertThrows(IOException.class, () -> manifest(List.of(large), new byte[0]).encode());
    }

    @Test
    void eachBrokenRuleIsDamage() throws Exception {
        // TST-005 U-7, S-1: the numbers come from another node and have a right checksum
        byte[] good = manifest(List.of(segment(1, 65), segment(2, 3)), new byte[]{9}).encode();
        Manifest.decode(good, PATH);
        int first = good.length - 1 - (24 + 32 + 8) - (24 + 32 + 16);
        assertEquals(108, first, "the segments follow the numbers of fixed size");
        record Change(String what, int at, int size, long value) {
        }
        List<Change> changes = List.of(new Change("number", 0, 8, 0), new Change("shard", 8, 8, -1),
                new Change("replica", 16, 8, -1), new Change("dimension", 32, 4, 4_097),
                new Change("dimension below 0", 32, 4, -1), new Change("segments", 36, 4, 1_001),
                new Change("one segment more", 36, 4, 3), new Change("one segment less", 36, 4, 1),
                new Change("segments below 0", 36, 4, -1), new Change("flushed", 56, 8, -1),
                new Change("term", 64, 8, -1), new Change("records", 72, 8, 69), new Change("bytes", 80, 8, -1),
                new Change("next segment", 88, 8, 2), new Change("log file", 96, 8, 0),
                new Change("state", 104, 4, 2), new Change("state below 0", 104, 4, -1),
                new Change("largest state", 104, 4, Integer.MAX_VALUE), new Change("segment 0", first, 8, 0),
                new Change("largest segment", first, 8, Long.MAX_VALUE),
                new Change("segment twice", first + 72, 8, 1), new Change("no rows", first + 8, 8, 0),
                new Change("rows", first + 8, 8, 1L << 40), new Change("rows of all", first + 8, 8, 1L << 28),
                new Change("files", first + 16, 4, 65), new Change("no files", first + 16, 4, 0),
                new Change("filler", first + 20, 4, 1), new Change("size of a file", first + 24, 8, 10),
                new Change("largest file", first + 24, 8, Long.MAX_VALUE), new Change("type", first + 32, 4, 200),
                new Change("type twice", first + 48, 4, BlockFileType.KEYS.number),
                new Change("bit after the last row", first + 64, 8, 2));
        for (Change change : changes) {
            ByteBuffer bytes = ByteBuffer.wrap(good.clone()).order(ByteOrder.LITTLE_ENDIAN);
            if (change.size() == 8) {
                bytes.putLong(change.at(), change.value());
            } else {
                bytes.putInt(change.at(), (int) change.value());
            }
            assertThrows(Damaged.class, () -> Manifest.decode(bytes.array(), PATH), change.what());
        }
        for (int length = 0; length < good.length; length++) {
            byte[] cut = Arrays.copyOf(good, length);
            assertThrows(Damaged.class, () -> Manifest.decode(cut, PATH));
        }
    }

    @Test
    void randomBytesGiveAManifestOrDamage() {
        // TST-005 S-1: no other error, and no memory for a claim of a size
        Random random = new Random(5);
        var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        int read = 0;
        long most = 0;
        for (int n = 0; n < 300_000; n++) {
            byte[] bytes = new byte[random.nextInt(600)];
            if (n % 2 == 0) {
                random.nextBytes(bytes);
            } else {
                try {
                    bytes = manifest(List.of(segment(1, 65), segment(2, 3)), new byte[]{9}).encode();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
                for (int i = 1 + random.nextInt(3); i > 0; i--) {
                    bytes[random.nextInt(bytes.length)] = (byte) (random.nextBoolean() ? random.nextInt() : 0);
                }
            }
            long before = threads.getCurrentThreadAllocatedBytes();
            try {
                Manifest.decode(bytes, PATH);
                read++;
            } catch (Damaged expected) {
                // Most of them.
            }
            if (n > 1_000) {
                most = Math.max(most, threads.getCurrentThreadAllocatedBytes() - before);
            }
        }
        assertTrue(read > 1_000);
        assertTrue(most < 1 << 20, most + " bytes");
    }

    // ---- Opening a replica ----

    private static StoreFixture flushed() throws Exception {
        StoreFixture fixture = StoreFixture.inMemory(5).start();
        for (int i = 0; i < 20; i++) {
            fixture.write(true, List.of(StoreFixture.record(SegmentFixture.put(i, "key", 5, i))));
            if (i == 14) {
                fixture.store.flush();
            }
        }
        fixture.close();
        return fixture;
    }

    @Test
    void openingSaysWhatIsDamaged() throws Exception {
        // TST-005 U-7, U-12b, REQ-009 AC2, AC3: nothing on disk changes, and state can still be written
        StoreFixture written = flushed();
        int withoutAFile = 0;
        for (Path path : written.model().files()) {
            byte[] bytes = written.model().content(path);
            boolean isState = path.getFileName().toString().equals("state");
            for (int n = 0; n < 40; n++) {
                ModelDisk disk = written.model().afterKill();
                byte[] changed = bytes.clone();
                if (n == 0) {
                    disk.remove(path);
                } else {
                    // Every file starts with its name, and the damage walks through its first bytes.
                    changed[n * 3 % Math.min(60, changed.length)] ^= (byte) (1 << n % 8);
                    disk.put(path, changed);
                }
                StoreFixture fixture = written.on(disk);
                int steps = disk.steps().size();
                ReplicaReport report = fixture.open().report();
                assertTrue(disk.steps().subList(steps, disk.steps().size()).stream().allMatch(step ->
                        step.op() == ModelDisk.Op.OPEN || step.op() == ModelDisk.Op.READ), "opening only reads");
                if (isState) {
                    assertEquals(ReplicaReport.State.INTACT, report.state());
                    fixture.close();
                    continue;
                }
                if (n == 0 && report.state() == ReplicaReport.State.INTACT) {
                    // The oldest log file may be deleted when all its entries are in segments. Nothing is lost.
                    withoutAFile++;
                    assertEquals(20, report.position());
                    fixture.close();
                    StoreFixture after = written.on(disk).start();
                    assertNull(after.difference());
                    after.close();
                    continue;
                }
                assertEquals(ReplicaReport.State.DAMAGED, report.state(), path + ", " + n);
                assertNotNull(report.damage());
                assertEquals(path.equals(PATH) ? ReplicaReport.Part.MANIFEST : path.startsWith(StoreFixture.SEGMENTS)
                        ? ReplicaReport.Part.SEGMENTS : ReplicaReport.Part.LOG, report.part());
                assertNull(fixture.store);
                assertNull(fixture.replica.state());
                fixture.log.writeState(new byte[]{5});
                assertArrayEquals(new byte[]{5}, fixture.log.readState());
                fixture.log.close();
                assertEquals(0, disk.openFiles(), path + ", " + n);
            }
        }
        assertEquals(1, withoutAFile, "file 1 of the log, and no other");
    }

    @Test
    void aReplicaThatIsNotThereAndAFileOfAnotherAreTold() throws Exception {
        // TST-005 U-12b
        StoreFixture none = new StoreFixture(new ModelDisk(), new ManualBackground(), 5);
        assertEquals(ReplicaReport.State.MISSING, none.open().report().state());
        assertNull(none.log);
        StoreFixture written = flushed();
        StoreFixture other = flushed();
        // A whole and intact segment under the right name, with the same records, but other files.
        ModelDisk disk = written.model().afterKill();
        for (Path path : other.model().files()) {
            if (path.startsWith(StoreFixture.SEGMENTS)) {
                disk.put(path, other.model().content(path));
            }
        }
        ReplicaReport report = written.on(disk).open().report();
        assertEquals(ReplicaReport.Part.SEGMENTS, report.part());
        // The manifest of another replica, which is intact too.
        Manifest own = Manifest.decode(VersionedFile.read(written.disk, written.background, PATH, Manifest.KIND), PATH);
        ModelDisk moved = written.model().afterKill();
        VersionedFile.replace(moved, PATH, Manifest.KIND, new Manifest(own.number(), new ReplicaId(7, 4),
                own.collection(), own.dimension(), own.low(), own.high(), own.flushed(), own.term(), own.records(),
                own.bytes(), own.state(), own.segments(), own.nextSegment(), own.firstLogFile()).encode(),
                java.util.Set.of());
        assertEquals(ReplicaReport.Part.MANIFEST, written.on(moved).open().report().part());
    }

    @Test
    void aLeftoverThatCannotBeDeletedIsNotInTheWay() throws Exception {
        // DES-005, Failure handling: it stays until the next start, and no new segment takes its number
        StoreFixture written = flushed();
        ModelDisk disk = written.model().afterKill();
        Path left = StoreFixture.SEGMENTS.resolve("2");
        disk.createDirectory(left);
        disk.put(left.resolve("keys"), new byte[]{1});
        disk.failNext(1, (op, path) -> op == ModelDisk.Op.DELETE && path.startsWith(left));
        StoreFixture fixture = written.on(disk).start();
        assertTrue(disk.exists(left.resolve("keys")));
        fixture.store.flush();
        assertNull(fixture.difference());
        assertEquals(List.of("1", "2", "3"), disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());
        fixture.close();
        StoreFixture again = written.on(disk.afterKill()).start();
        assertEquals(List.of("1", "3"), again.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());
        assertNull(again.difference());
        again.close();
    }

    @Test
    void everyFlippedBitAndCutOfAManifestIsDamage() throws Exception {
        // TST-005 U-7, REQ-009 AC3
        StoreFixture written = flushed();
        byte[] bytes = written.model().content(PATH);
        assertTrue(bytes.length < 400, "a small one");
        for (int n = 0; n <= 8 * bytes.length + bytes.length; n++) {
            byte[] changed = bytes.clone();
            if (n < 8 * bytes.length) {
                changed[n / 8] ^= (byte) (1 << n % 8);
            } else {
                int length = n - 8 * bytes.length;
                changed = Arrays.copyOf(bytes, length < bytes.length ? length : length + 1);
            }
            ModelDisk disk = written.model().afterKill();
            disk.put(PATH, changed);
            StoreFixture fixture = written.on(disk);
            ReplicaReport report = fixture.open().report();
            assertEquals(ReplicaReport.Part.MANIFEST, report.part(), "change " + n);
            assertEquals(PATH, report.damage().file());
        }
    }

    @Test
    void theLargestManifestIsAcceptedAndOneMoreIsRefused() throws Exception {
        // TST-005 S-1: the content is as long as it claims, so only the limits can refuse it
        long[] gone = new long[Manifest.Segment.words(Manifest.MOST_ROWS - 65)];
        Manifest.Segment most = new Manifest.Segment(1, Manifest.MOST_ROWS - 65, segment(1, 1).files(), gone);
        byte[] rows = manifest(List.of(most, segment(2, 65)), new byte[0]).encode();
        assertEquals(Manifest.MOST_ROWS, Manifest.decode(rows, PATH).segments().stream()
                .mapToLong(Manifest.Segment::rows).sum());
        int second = rows.length - 16 - 32 - 24;
        ByteBuffer.wrap(rows).order(ByteOrder.LITTLE_ENDIAN).putLong(second + 8, 66); // It has bits for 128 rows.
        assertRefusedWithoutMemory(rows, "rows in all");

        byte[] state = manifest(List.of(), new byte[Manifest.MOST_STATE]).encode();
        assertEquals(Manifest.MOST_STATE, Manifest.decode(state, PATH).state().length);
        byte[] longer = Arrays.copyOf(state, state.length + 1);
        ByteBuffer.wrap(longer).order(ByteOrder.LITTLE_ENDIAN).putInt(104, Manifest.MOST_STATE + 1);
        assertRefusedWithoutMemory(longer, "size of the state");

        List<Manifest.Segment> many = new ArrayList<>();
        for (int i = 1; i <= 1_001; i++) {
            many.add(segment(i, 1));
        }
        byte[] segments = manifest(many.subList(0, 1_000), new byte[0]).encode();
        assertEquals(1_000, Manifest.decode(segments, PATH).segments().size());
        byte[] more = Arrays.copyOf(segments, segments.length + 64);
        System.arraycopy(segments, segments.length - 64, more, segments.length, 64);
        ByteBuffer.wrap(more).order(ByteOrder.LITTLE_ENDIAN).putInt(36, 1_001).putLong(segments.length, 1_001);
        assertRefusedWithoutMemory(more, "number of segments");

        byte[] dimension = manifest(List.of(), new byte[0]).encode();
        ByteBuffer.wrap(dimension).order(ByteOrder.LITTLE_ENDIAN).putInt(32, 4_096);
        assertEquals(4_096, Manifest.decode(dimension, PATH).dimension());
    }

    private static void assertRefusedWithoutMemory(byte[] content, String what) {
        var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        Damaged error = assertThrows(Damaged.class, () -> Manifest.decode(content, PATH));
        assertTrue(error.getMessage().contains(what), error::toString);
        assertTrue(threads.getCurrentThreadAllocatedBytes() - before < (33 << 20), "at most the bits before it");
    }

    @Test
    void anOpeningThatFailsSyncsNothing() throws Exception {
        // TST-005 C-20c, REQ-009 AC2: a segment cannot be read once the log is open. The next start syncs the log.
        StoreFixture written = StoreFixture.inMemory(0).start();
        List<LogEntry> events = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) { // Several blocks of `keys`, and the range begins inside one.
            events.add(StoreFixture.record(SegmentFixture.event(i, "event", 1)));
        }
        for (int i = 0; i < events.size(); i += 1_000) {
            written.write(true, events.subList(i, i + 1_000));
        }
        written.store.flush();
        written.write(true, List.of(StoreFixture.raiseLow(10_000)));
        written.store.flush();
        written.close();
        ModelDisk disk = written.model().afterKill();
        boolean[] logIsOpen = {false};
        disk.failNext(100, (op, path) -> {
            logIsOpen[0] |= path.startsWith(LogFixture.LOG);
            return logIsOpen[0] && op == ModelDisk.Op.READ && path.startsWith(StoreFixture.SEGMENTS);
        });
        int steps = disk.steps().size();
        StoreFixture failed = written.on(disk);
        assertEquals(ReplicaReport.State.DAMAGED, failed.open().report().state());
        assertEquals(ReplicaReport.Part.SEGMENTS, failed.replica.report().part());
        assertEquals(steps, disk.steps().size(), "nothing was written or synced");
        assertEquals(0, disk.openFiles());
        ModelDisk later = disk.afterKill();
        written.on(later).start().close();
        List<ModelDisk.Step> first = later.steps();
        List<String> logs = disk.list(LogFixture.LOG).stream().filter(LogFormat::isNumber).toList();
        for (String log : logs) {
            assertTrue(first.contains(new ModelDisk.Step(ModelDisk.Op.SYNC, LogFixture.LOG.resolve(log))), log);
        }
    }

    @Test
    void anUnknownVersionIsNotDamage() throws Exception {
        // TST-005 U-35: an older node must not take a newer format for damage
        StoreFixture written = flushed();
        ModelDisk disk = written.model().afterKill();
        VersionedFile.replace(disk, PATH, new VersionedFile.Kind(Manifest.KIND.name(), 2, 1 << 20), new byte[]{1},
                java.util.Set.of());
        assertThrows(UnknownFormat.class, () -> written.on(disk).open());
        assertEquals(0, disk.openFiles());
    }

    @Test
    void aFlushOverALimitKeepsTheRecordsInMemory() throws Exception {
        // DES-005, Manifest: 1,000 segments; the flush fails, and the manifest on disk stays as it is
        StoreFixture fixture = StoreFixture.inMemory(5);
        List<Manifest.Segment> many = new ArrayList<>();
        fixture.start();
        LogEntry put = StoreFixture.record(SegmentFixture.put(1, "key", 5, 1));
        for (int i = 0; i < 1_000; i++) {
            fixture.write(put);
            fixture.store.flush();
        }
        byte[] manifest = fixture.model().content(PATH);
        fixture.write(put);
        assertThrows(IOException.class, fixture.store::flush);
        assertNull(fixture.difference());
        assertArrayEquals(manifest, fixture.model().content(PATH));
        assertEquals(1_000, fixture.disk.list(StoreFixture.SEGMENTS).size());
        fixture.close();
        StoreFixture again = fixture.on(fixture.model().afterKill()).start();
        assertNull(again.difference());
        again.close();
    }
}
