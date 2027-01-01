package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Snapshots and {@code clear} (TST-005 U-20, U-32, C-15, C-17, S-2, S-3, and the parts of I-1 and I-6 for them). */
class SnapshotTest {

    private static final long SEED = 20261231L;
    private static final ReplicaId FOLLOWER = new ReplicaId(7, 4);
    private static final MemtableMemory MEMORY = new MemtableMemory(Arena.ofAuto(), 160L << 20);

    private static LogEntry put(int id, long seed) {
        return StoreFixture.record(SegmentFixture.put(id % 10, "key-" + id, 3, seed));
    }

    private static LogEntry delete(int id) {
        return StoreFixture.delete(id % 10, "key-" + id);
    }

    /** The first entries of both, then two flushes of the leader and some entries that only it has. */
    private static final List<LogEntry> COMMON = List.of(put(1, 1), put(2, 2), put(3, 3), delete(2), put(4, 4));

    private static StoreFixture leader() throws IOException {
        StoreFixture leader = StoreFixture.inMemory(3);
        leader.memory = MEMORY;
        leader.start();
        leader.write(true, COMMON);
        leader.store.flush();
        leader.write(true, List.of(put(1, 5), put(15, 6), delete(3), put(26, 7), put(6, 8)));
        leader.store.flush();
        leader.write(true, List.of(put(7, 9), delete(15)));
        return leader;
    }

    private static StoreFixture follower() throws IOException {
        StoreFixture follower = new StoreFixture(new ModelDisk().with(StoreFixture.REPLICA), new ManualBackground(), 3);
        follower.memory = MEMORY;
        follower.id = FOLLOWER;
        follower.create();
        return follower;
    }

    private static SentSnapshot sent() throws IOException {
        StoreFixture leader = leader();
        SentSnapshot sent = SentSnapshot.of(leader, 1 << 20);
        leader.close();
        return sent;
    }

    private static boolean nothingArrived(StoreFixture fixture) throws IOException {
        return !fixture.disk.exists(StoreFixture.REPLICA.resolve("incoming"));
    }

    // ---- Copies ----

    @Test
    void aCopyHasTheSameRecordsAndCounts() throws Exception {
        // TST-005 U-20, REQ-011 AC9, REQ-012 AC7: an empty replica, and one that is behind
        StoreFixture leader = leader();
        long position = leader.store.position();
        for (boolean behind : new boolean[]{false, true}) {
            for (int piece : new int[]{100, 4_096, 65_537, 1 << 20}) {
                SentSnapshot sent = SentSnapshot.of(leader, piece);
                StoreFixture follower = follower().start();
                if (behind) {
                    follower.write(true, COMMON);
                    follower.store.flush();
                }
                ShardView before = follower.store.view(Long.MAX_VALUE);
                StoreFixture.Model shown = follower.modelAt(follower.store.position());
                ShardStore old = follower.store;
                ShardLog oldLog = follower.log;
                SnapshotTarget target = sent.write(follower.store, piece);
                assertNull(follower.difference(), "nothing changes while it arrives");
                Replica filled = target.finish();
                follower.entries.clear();
                follower.entries.addAll(leader.entries);
                assertEquals(position, filled.store().position());
                assertEquals(1, filled.report().term());
                follower.goOnWith(filled);
                assertNull(follower.difference());
                assertEquals(leader.store.usage(), follower.store.usage());
                assertEquals(leader.store.segmentBytes(), follower.store.segmentBytes());
                assertTrue(nothingArrived(follower));
                assertArrayEquals(new byte[]{1}, follower.log.readState(), "`state` stays");
                assertThrows(IllegalStateException.class, old::flush);
                assertThrows(IllegalStateException.class, oldLog::sync);
                assertThrows(IllegalStateException.class, target::finish);
                target.close();

                // A view from before still shows the old records, and its files go when it closes.
                follower.clock().run();
                assertNull(StoreFixture.difference(shown, before));
                before.close();
                follower.clock().run();
                assertEquals(segmentsOf(follower), follower.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());

                follower.write(true, List.of(put(1, 70), put(9, 71)));
                follower.store.flush();
                follower.close();
                StoreFixture after = follower.on(follower.model().afterPowerLoss(new BitSet())).start();
                assertNull(after.difference());
                after.close();
                assertEquals(0, follower.model().openFiles());
            }
        }
        leader.close();
    }

    private static List<String> segmentsOf(StoreFixture fixture) {
        try (ShardView view = fixture.store.view(Long.MAX_VALUE)) {
            return view.parts().segments.stream().map(part -> Long.toString(part.number())).sorted().toList();
        }
    }

    @Test
    void aSnapshotKeepsItsFilesWhileTheShardGoesOn() throws Exception {
        // TST-005 U-20, DES-005 Snapshots
        StoreFixture leader = StoreFixture.inMemory(3).compacting();
        leader.start();
        for (int i = 0; i < 3; i++) {
            leader.write(true, List.of(put(i, i), put(10 + i, i), put(20 + i, i)));
            leader.store.flush();
        }
        Snapshot snapshot = leader.store.openSnapshot();
        List<LogEntry> entries = List.copyOf(leader.entries);
        for (int i = 0; i < 3; i++) {
            leader.write(true, List.of(put(i, 50 + i), delete(10 + i)));
            leader.store.flush();
        }
        leader.clock().run(); // A compaction takes the old segments away.
        assertFalse(segmentsOf(leader).contains("1"));
        assertTrue(leader.disk.list(StoreFixture.SEGMENTS).contains("1"), "the snapshot needs it");
        SentSnapshot sent = SentSnapshot.of(snapshot, 999, entries);
        snapshot.close();
        snapshot.close();
        leader.clock().run();
        assertEquals(segmentsOf(leader), leader.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());
        assertThrows(IllegalStateException.class, () -> snapshot.read(snapshot.files().getFirst(), 0,
                MemorySegment.ofArray(new byte[1])));
        StoreFixture follower = follower().start();
        follower.entries.addAll(entries);
        follower.goOnWith(sent.write(follower.store, 5_000).finish());
        assertNull(follower.difference());
        follower.close();
        leader.close();
    }

    @Test
    void damageOfTheSenderIsNotSent() throws Exception {
        // DES-005 Operations: only blocks whose checksum was verified
        StoreFixture written = leader();
        written.store.flush();
        written.close();
        for (BlockFileType type : Segment.TYPES) {
            Path path = StoreFixture.SEGMENTS.resolve("2").resolve(type.fileName());
            for (int at : new int[]{100, BlockFormat.HEADER + 9}) { // In the header, and in the first block.
                StoreFixture leader = written.on(written.model().afterKill()).start();
                Snapshot snapshot = leader.store.openSnapshot();
                byte[] bytes = leader.model().content(path);
                bytes[at] ^= 4;
                overwrite(leader.model(), path, bytes);
                SnapshotFile file = snapshot.files().stream().filter(f -> f.segment() == 2 && f.type() == type).findFirst()
                        .orElseThrow();
                assertThrows(Damaged.class, () -> readWhole(snapshot, file), type + " at " + at);
                snapshot.close();
                leader.store.close();
                leader.log.close();
            }
        }
    }

    private static void overwrite(ModelDisk disk, Path path, byte[] bytes) throws IOException {
        try (Disk.File file = disk.open(path); Arena arena = Arena.ofConfined()) {
            file.write(arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes), 0);
        }
    }

    private static void readWhole(Snapshot snapshot, SnapshotFile file) throws IOException {
        byte[] bytes = new byte[Math.toIntExact(file.size())];
        assertEquals(bytes.length, snapshot.read(file, 0, MemorySegment.ofArray(bytes)));
    }

    @Test
    void aTransferThatBreaksOffLeavesNothing() throws Exception {
        // TST-005 U-20: at each piece
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        follower.write(true, COMMON);
        int pieces = sent.pieces(2_000);
        assertTrue(pieces > 20);
        for (int most = 0; most <= pieces; most++) {
            SnapshotTarget target = sent.write(follower.store, 2_000, most);
            assertThrows(IllegalStateException.class, () -> follower.store.receiveSnapshot(sent.manifest()));
            if (most < pieces && most % 3 == 0) {
                assertThrows(CorruptRecordException.class, target::finish, "after " + most + " pieces");
            }
            target.close();
            assertThrows(IllegalStateException.class, () -> target.write(sent.files().keySet().iterator().next(), 0,
                    MemorySegment.ofArray(new byte[1])));
            assertTrue(nothingArrived(follower));
            assertNull(follower.difference());
            assertEquals(0, follower.disk.list(StoreFixture.SEGMENTS).size());
        }
        follower.write(true, List.of(put(9, 9)));
        follower.store.flush();
        assertNull(follower.difference());
        follower.close();
        StoreFixture after = follower.on(follower.model().afterPowerLoss(new BitSet())).start();
        assertNull(after.difference());
        after.close();
    }

    @Test
    void aSnapshotNeedsSpace() throws Exception {
        // TST-005 U-20, S-3, DES-005 Disk space
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        follower.space.level = DiskState.Level.LOW;
        assertThrows(DiskFull.class, () -> follower.store.receiveSnapshot(sent.manifest()));
        follower.space.level = DiskState.Level.OK;
        long size = sent.files().keySet().stream().mapToLong(SnapshotFile::size).sum();
        follower.model().capacity(follower.model().used() + size);
        assertThrows(DiskFull.class, () -> follower.store.receiveSnapshot(sent.manifest()));
        assertTrue(nothingArrived(follower));

        // The space goes away while it arrives.
        follower.model().capacity(Long.MAX_VALUE);
        int full = 0;
        for (long room = 0; ; room += 3_000) {
            SnapshotTarget target = follower.store.receiveSnapshot(sent.manifest());
            follower.model().capacity(follower.model().used() + room);
            try {
                for (Map.Entry<SnapshotFile, byte[]> file : sent.files().entrySet()) {
                    target.write(file.getKey(), 0, MemorySegment.ofArray(file.getValue()));
                }
                follower.goOnWith(target.finish());
                break;
            } catch (DiskFull e) {
                full++;
            }
            target.close();
            follower.model().capacity(Long.MAX_VALUE);
            assertTrue(nothingArrived(follower));
            assertNull(follower.difference());
        }
        assertTrue(full > 5);
        follower.model().capacity(Long.MAX_VALUE);
        follower.entries.addAll(sent.entries());
        assertNull(follower.difference());
        follower.close();
    }

    // ---- Untrusted bytes ----

    private static Manifest decoded(SentSnapshot sent) throws IOException {
        return Manifest.decode(sent.manifest(), Path.of("manifest"));
    }

    private static SentSnapshot with(SentSnapshot sent, UnaryOperator<Manifest> change) throws IOException {
        return new SentSnapshot(change.apply(decoded(sent)).encode(), sent.files(), sent.entries());
    }

    private static Manifest with(Manifest m, List<Manifest.Segment> segments, long records, long bytes) {
        return new Manifest(m.number(), m.id(), m.collection(), m.dimension(), m.low(), m.high(), m.flushed(), m.term(),
                records, bytes, m.state(), segments, m.nextSegment(), m.firstLogFile());
    }

    private static Manifest with(Manifest m, ReplicaId id, long collection, int dimension, long low, long high,
                                 long flushed) {
        return new Manifest(m.number(), id, collection, dimension, low, high, flushed, m.term(), m.records(), m.bytes(),
                m.state(), m.segments(), m.nextSegment(), m.firstLogFile());
    }

    @Test
    void aManifestThatDoesNotFitIsRefused() throws Exception {
        // TST-005 S-2
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        follower.write(true, COMMON);
        Map<String, UnaryOperator<Manifest>> changes = new LinkedHashMap<>();
        changes.put("shard", m -> with(m, new ReplicaId(8, 3), 77, 3, m.low(), m.high(), m.flushed()));
        changes.put("collection", m -> with(m, m.id(), 78, 3, m.low(), m.high(), m.flushed()));
        changes.put("dimension", m -> with(m, m.id(), 77, 4, m.low(), m.high(), m.flushed()));
        changes.put("range", m -> with(m, m.id(), 77, 3, 10, 9, m.flushed()));
        for (long[] end : new long[][]{{Long.MAX_VALUE, 1}, {(1L << 62) + 1, 1}, {12, Long.MAX_VALUE}, {12, 0}, {0, 3}}) {
            changes.put("position and term " + end[0] + ", " + end[1], m -> new Manifest(m.number(), m.id(), 77, 3,
                    m.low(), m.high(), end[0], end[1], m.records(), m.bytes(), m.state(), m.segments(),
                    m.nextSegment(), m.firstLogFile()));
        }
        changes.put("position", m -> with(m, m.id(), 77, 3, m.low(), m.high(), COMMON.size() - 1));
        for (BlockFileType type : List.of(BlockFileType.KEYS, BlockFileType.VECTORS)) {
            changes.put("size of " + type, m -> changeFile(m, type, f -> new Manifest.File(type, f.size() + 16,
                    f.checksum())));
        }
        changes.put("type", m -> changeFile(m, BlockFileType.RECORDS, f -> new Manifest.File(BlockFileType.CHECKPOINT,
                f.size(), f.checksum())));
        changes.put("number of files", m -> with(m, List.of(new Manifest.Segment(1, m.segments().getFirst().rows(),
                m.segments().getFirst().files().subList(0, 2), m.segments().getFirst().gone())), 1, 1));
        for (Map.Entry<String, UnaryOperator<Manifest>> change : changes.entrySet()) {
            byte[] manifest = with(sent, change.getValue()).manifest();
            assertThrows(CorruptRecordException.class, () -> follower.store.receiveSnapshot(manifest), change.getKey());
            assertTrue(nothingArrived(follower), change.getKey());
        }

        // The limits, in bytes that no honest node writes. Nothing large is allocated for a number that is wrong.
        Map<String, Consumer<ByteBuffer>> numbers = new LinkedHashMap<>();
        numbers.put("segments", b -> b.putInt(36, 1_001));
        numbers.put("all segments", b -> b.putInt(36, Integer.MAX_VALUE));
        int firstSegment = 13 * Long.BYTES + Integer.BYTES;
        numbers.put("rows", b -> b.putLong(firstSegment + 8, (1L << 28) + 1));
        numbers.put("rows that are not there", b -> b.putLong(firstSegment + 8, 1L << 28));
        numbers.put("files", b -> b.putInt(firstSegment + 16, 65));
        numbers.put("state", b -> b.putInt(firstSegment - 4, (64 << 20) + 1));
        numbers.put("state that is not there", b -> b.putInt(firstSegment - 4, 64 << 20));
        var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        for (Map.Entry<String, Consumer<ByteBuffer>> number : numbers.entrySet()) {
            byte[] manifest = sent.manifest().clone();
            number.getValue().accept(ByteBuffer.wrap(manifest).order(ByteOrder.LITTLE_ENDIAN));
            long before = threads.getCurrentThreadAllocatedBytes();
            assertThrows(CorruptRecordException.class, () -> follower.store.receiveSnapshot(manifest), number.getKey());
            assertTrue(threads.getCurrentThreadAllocatedBytes() - before < 1 << 20, number.getKey());
        }
        for (int length = 0; length < sent.manifest().length; length += 7) {
            byte[] cut = Arrays.copyOf(sent.manifest(), length);
            assertThrows(CorruptRecordException.class, () -> follower.store.receiveSnapshot(cut), "length " + length);
        }
        assertNull(follower.difference());
        follower.goOnWith(filledBy(follower, sent));
        assertNull(follower.difference());
        follower.close();
    }

    private static Replica filledBy(StoreFixture follower, SentSnapshot sent) throws IOException {
        Replica filled = sent.write(follower.store, 1 << 20).finish();
        follower.entries.clear();
        follower.entries.addAll(sent.entries());
        return filled;
    }

    private static Manifest changeFile(Manifest m, BlockFileType type, UnaryOperator<Manifest.File> change) {
        Manifest.Segment first = m.segments().getFirst();
        List<Manifest.Segment> segments = new ArrayList<>(m.segments());
        segments.set(0, new Manifest.Segment(first.number(), first.rows(),
                first.files().stream().map(f -> f.type() == type ? change.apply(f) : f).toList(), first.gone()));
        return with(m, segments, m.records(), m.bytes());
    }

    /** Refused at the end, without a trace, and the replica goes on. */
    private static void assertRefused(StoreFixture follower, SentSnapshot sent, String what) throws IOException {
        SnapshotTarget target = sent.write(follower.store, 1 << 20);
        assertThrows(CorruptRecordException.class, target::finish, what);
        target.close();
        assertTrue(nothingArrived(follower), what);
        assertNull(follower.difference(), what);
        assertEquals(List.of(), follower.disk.list(StoreFixture.SEGMENTS), what);
    }

    @Test
    void aChangedByteOfAFileIsFound() throws Exception {
        // TST-005 S-2: the checksum of every block, and everything around them
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        follower.write(true, COMMON);
        int changed = 0;
        for (SnapshotFile file : sent.files().keySet()) {
            for (int at = 0; at < file.size(); at += at < 64 || at >= BlockFormat.HEADER ? 5 : 401) {
                Map<SnapshotFile, byte[]> files = new LinkedHashMap<>(sent.files());
                byte[] bytes = files.get(file).clone();
                bytes[at] ^= (byte) (1 << at % 8);
                files.put(file, bytes);
                assertRefused(follower, new SentSnapshot(sent.manifest(), files, sent.entries()), file + " at " + at);
                changed++;
            }
        }
        System.out.println("S-2: " + changed + " changed bytes, each found");
        assertTrue(changed > 200);
        follower.close();
    }

    /** The same snapshot with other content in one file of its second segment, and checksums that fit it. */
    private static SentSnapshot rewritten(SentSnapshot sent, BlockFileType type, Consumer<ByteBuffer> change)
            throws IOException {
        Manifest manifest = decoded(sent);
        Manifest.Segment second = manifest.segments().get(1);
        SnapshotFile old = sent.files().keySet().stream().filter(f -> f.segment() == second.number() && f.type() == type)
                .findFirst().orElseThrow();
        byte[] file = sent.files().get(old);
        long content = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getLong(40);
        ByteBuffer bytes = ByteBuffer.allocateDirect((int) content).order(ByteOrder.LITTLE_ENDIAN);
        bytes.put(0, file, BlockFormat.HEADER, (int) content);
        change.accept(bytes);
        ModelDisk disk = SegmentFixture.disk();
        Path path = SegmentFixture.DIRECTORY.resolve(type.fileName());
        try (BlockFileWriter writer = new BlockFileWriter(disk, path, type, FileId.random())) {
            writer.append(MemorySegment.ofBuffer(bytes));
            writer.finish();
        }
        byte[] made = disk.content(path);
        int checksum = ByteBuffer.wrap(made).order(ByteOrder.LITTLE_ENDIAN).getInt(12);
        List<Manifest.Segment> segments = new ArrayList<>(manifest.segments());
        segments.set(1, new Manifest.Segment(second.number(), second.rows(), second.files().stream()
                .map(f -> f.type() == type ? new Manifest.File(type, made.length, checksum) : f).toList(), second.gone()));
        Map<SnapshotFile, byte[]> files = new LinkedHashMap<>();
        sent.files().forEach((name, bytesOf) -> files.put(name == old
                ? new SnapshotFile(old.segment(), type, made.length, checksum) : name, name == old ? made : bytesOf));
        return new SentSnapshot(with(manifest, segments, manifest.records(), manifest.bytes()).encode(), files,
                sent.entries());
    }

    private static void swap(ByteBuffer bytes, int a, int b) {
        long first = bytes.getLong(a);
        bytes.putLong(a, bytes.getLong(b));
        bytes.putLong(b, first);
    }

    @Test
    void aRowThatBreaksARuleIsFound() throws Exception {
        // TST-005 S-2: order and key, starts, records and counts, all with checksums that are right
        StoreFixture leader = StoreFixture.inMemory(3).start();
        leader.write(true, COMMON);
        leader.store.flush();
        leader.write(true, List.of(put(5, 20), put(15, 21), put(25, 22), put(7, 23))); // Three with one order.
        SentSnapshot sent = SentSnapshot.of(leader, 1 << 20);
        leader.close();
        StoreFixture follower = follower().start();
        follower.write(true, COMMON);
        int rows = 4;
        int starts = rows * Long.BYTES;
        long second = ByteBuffer.wrap(sent.files().entrySet().stream()
                .filter(f -> f.getKey().segment() == 2 && f.getKey().type() == BlockFileType.KEYS).findFirst().orElseThrow()
                .getValue()).order(ByteOrder.LITTLE_ENDIAN).getLong(BlockFormat.HEADER + starts + 8);
        int keyAt = RecordCodec.HEADER_SIZE;
        Map<String, SentSnapshot> wrong = new LinkedHashMap<>();
        wrong.put("order in keys", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(0, 4)));
        wrong.put("order in keys after", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(24, 8)));
        wrong.put("start outside", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(starts + 8, 1L << 40)));
        wrong.put("negative start", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(starts + 8, -8)));
        wrong.put("start inside another row", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(starts + 8, second + 8)));
        wrong.put("starts exchanged", rewritten(sent, BlockFileType.KEYS, b -> swap(b, starts, starts + 8)));
        wrong.put("first start", rewritten(sent, BlockFileType.KEYS, b -> b.putLong(starts, 8)));
        wrong.put("a key after a greater one", rewritten(sent, BlockFileType.RECORDS,
                b -> b.put((int) second + keyAt + 4, (byte) '9')));
        wrong.put("the same key twice", rewritten(sent, BlockFileType.RECORDS, b -> {
            for (int i = 0; i < 6; i++) { // key-25 becomes key-15, which the row before it has.
                b.put((int) second + keyAt + i, "key-15".getBytes(java.nio.charset.StandardCharsets.US_ASCII)[i]);
            }
        }));
        wrong.put("another order in a record", rewritten(sent, BlockFileType.RECORDS,
                b -> b.putLong((int) second + RecordCodec.OFFSET_ORDER, 6)));
        wrong.put("a delete", rewritten(sent, BlockFileType.RECORDS,
                b -> b.put((int) second + RecordCodec.OFFSET_KIND, (byte) RecordCodec.KIND_DELETE)));
        wrong.put("a key that is no text", rewritten(sent, BlockFileType.RECORDS,
                b -> b.put((int) second + keyAt, (byte) 0xFF)));
        wrong.put("bytes after the last row", rewrittenLonger(sent));
        wrong.put("a vector", rewritten(sent, BlockFileType.VECTORS, b -> b.putFloat(4, Float.NaN)));
        wrong.put("a magnitude", rewritten(sent, BlockFileType.VECTORS,
                b -> b.putDouble(b.capacity() - 8, b.getDouble(b.capacity() - 8) * 2)));
        wrong.put("records", with(sent, m -> with(m, m.segments(), m.records() - 1, m.bytes())));
        wrong.put("bytes", with(sent, m -> with(m, m.segments(), m.records(), m.bytes() + 8)));
        wrong.put("a row that is gone", with(sent, m -> {
            List<Manifest.Segment> segments = new ArrayList<>(m.segments());
            Manifest.Segment last = segments.removeLast();
            segments.add(new Manifest.Segment(last.number(), last.rows(), last.files(), new long[]{1}));
            return with(m, segments, m.records(), m.bytes());
        }));
        for (Map.Entry<String, SentSnapshot> one : wrong.entrySet()) {
            assertRefused(follower, one.getValue(), one.getKey());
        }
        // Rewriting alone changes nothing that counts.
        follower.goOnWith(filledBy(follower, rewritten(sent, BlockFileType.RECORDS, b -> {
        })));
        assertNull(follower.difference());
        follower.close();
    }

    /** The records of the second segment with 8 more bytes at the end. */
    private static SentSnapshot rewrittenLonger(SentSnapshot sent) throws IOException {
        Manifest manifest = decoded(sent);
        SnapshotFile old = sent.files().keySet().stream()
                .filter(f -> f.segment() == 2 && f.type() == BlockFileType.RECORDS).findFirst().orElseThrow();
        byte[] file = sent.files().get(old);
        int content = (int) ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getLong(40);
        ModelDisk disk = SegmentFixture.disk();
        Path path = SegmentFixture.DIRECTORY.resolve("records");
        try (BlockFileWriter writer = new BlockFileWriter(disk, path, BlockFileType.RECORDS, FileId.random())) {
            writer.append(MemorySegment.ofArray(file).asSlice(BlockFormat.HEADER, content));
            writer.append(MemorySegment.ofArray(new byte[8]));
            writer.finish();
        }
        byte[] made = disk.content(path);
        int checksum = ByteBuffer.wrap(made).order(ByteOrder.LITTLE_ENDIAN).getInt(12);
        Manifest.Segment second = manifest.segments().get(1);
        Manifest.Segment changed = new Manifest.Segment(second.number(), second.rows(), second.files().stream()
                .map(f -> f.type() == BlockFileType.RECORDS ? new Manifest.File(f.type(), made.length, checksum) : f)
                .toList(), second.gone());
        Map<SnapshotFile, byte[]> files = new LinkedHashMap<>(sent.files());
        files.remove(old);
        files.put(new SnapshotFile(2, BlockFileType.RECORDS, made.length, checksum), made);
        return new SentSnapshot(with(manifest, List.of(manifest.segments().getFirst(), changed), manifest.records(),
                manifest.bytes()).encode(), files, sent.entries());
    }

    @Test
    void aFileWithTheIdOfAnotherOneIsRefused() throws Exception {
        // DES-005 Security: it would share the blocks of the other file in the cache
        StoreFixture leader = leader();
        SentSnapshot sent = SentSnapshot.of(leader, 1 << 20);
        StoreFixture follower = follower();
        follower.cache = leader.cache; // As when both were on one node.
        follower.start();
        SnapshotFile first = sent.files().keySet().iterator().next();
        byte[] changed = sent.files().get(first).clone();
        ModelDisk disk = SegmentFixture.disk();
        Path path = SegmentFixture.DIRECTORY.resolve("keys");
        ByteBuffer header = ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN);
        int content = (int) header.getLong(40);
        try (BlockFileWriter writer = new BlockFileWriter(disk, path, BlockFileType.KEYS,
                new FileId(header.getLong(24), header.getLong(32)))) {
            header.putLong(BlockFormat.HEADER, 0);
            writer.append(MemorySegment.ofArray(changed).asSlice(BlockFormat.HEADER, content));
            writer.finish();
        }
        byte[] made = disk.content(path);
        int checksum = ByteBuffer.wrap(made).order(ByteOrder.LITTLE_ENDIAN).getInt(12);
        Map<SnapshotFile, byte[]> files = new LinkedHashMap<>(sent.files());
        files.remove(first);
        files.put(new SnapshotFile(first.segment(), first.type(), made.length, checksum), made);
        SentSnapshot bad = new SentSnapshot(with(sent, m -> changeFile(m, BlockFileType.KEYS,
                f -> new Manifest.File(f.type(), f.size(), checksum))).manifest(), files, sent.entries());
        assertRefused(follower, bad, "an id twice");
        assertNull(leader.difference());
        follower.goOnWith(filledBy(follower, sent)); // The same file under the same id is fine.
        assertNull(follower.difference());
        assertNull(leader.difference());
        follower.close();
        leader.close();
    }

    @Test
    void wrongPiecesAreRefused() throws Exception {
        // TST-005 S-3
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        SnapshotTarget target = sent.write(follower.store, 1 << 20);
        SnapshotFile file = sent.files().keySet().iterator().next();
        MemorySegment eight = MemorySegment.ofArray(new byte[8]);
        for (long at : new long[]{-1, file.size() - 7, file.size(), Long.MAX_VALUE, Long.MIN_VALUE}) {
            assertThrows(CorruptRecordException.class, () -> target.write(file, at, eight), "at " + at);
        }
        for (SnapshotFile other : List.of(new SnapshotFile(99, file.type(), file.size(), file.checksum()),
                new SnapshotFile(file.segment(), BlockFileType.CHECKPOINT, file.size(), file.checksum()),
                new SnapshotFile(file.segment(), file.type(), file.size() + 8, file.checksum()),
                new SnapshotFile(file.segment(), file.type(), file.size(), file.checksum() + 1))) {
            assertThrows(CorruptRecordException.class, () -> target.write(other, 0, eight), other::toString);
        }
        // A piece that comes twice, also with something else in between, and out of order.
        for (SnapshotFile again : new ArrayList<>(sent.files().keySet()).reversed()) {
            target.write(again, 16, MemorySegment.ofArray(sent.files().get(again)).asSlice(16, 100));
        }
        List<Path> names = follower.model().files().stream().filter(p -> p.toString().contains("incoming")).toList();
        assertEquals(sent.files().size(), names.size());
        assertTrue(names.stream().allMatch(p -> p.toString().replace('\\', '/')
                .matches("shards/7/3/incoming/[1-9][0-9]*/(keys|records|vectors)")), names::toString);
        follower.goOnWith(target.finish());
        follower.entries.addAll(sent.entries());
        assertNull(follower.difference());
        follower.close();
    }

    @Test
    void aPieceThatDidNotReachTheDiskIsNotForgotten() throws Exception {
        // DES-005 Snapshots step 3, TST-005 I-1: the caller goes on after the error, and finishes
        SentSnapshot sent = sent();
        for (ModelDisk.Op wrong : List.of(ModelDisk.Op.CREATE, ModelDisk.Op.WRITE, ModelDisk.Op.SYNC)) {
            for (int times : new int[]{1, 3}) {
                aPieceFails(sent, wrong, times);
            }
        }
    }

    private static void aPieceFails(SentSnapshot sent, ModelDisk.Op wrong, int times) throws IOException {
        StoreFixture follower = follower().start();
        SnapshotTarget target = follower.store.receiveSnapshot(sent.manifest());
        int errors = 0;
        follower.model().failNext(times, (op, path) -> op == wrong && path.toString().contains("incoming"));
        for (Map.Entry<SnapshotFile, byte[]> file : sent.files().entrySet()) {
            try {
                target.write(file.getKey(), 0, MemorySegment.ofArray(file.getValue()));
            } catch (IOException e) {
                errors++;
            }
        }
        for (Map.Entry<SnapshotFile, byte[]> file : sent.files().entrySet()) { // Everything once more.
            target.write(file.getKey(), 0, MemorySegment.ofArray(file.getValue()));
        }
        assertEquals(times, errors, wrong::toString);
        assertThrows(IOException.class, target::finish, wrong::toString);
        target.close();
        assertNull(follower.difference());
        follower.goOnWith(filledBy(follower, sent));
        assertNull(follower.difference());
        follower.close();
    }

    // ---- Starting over ----

    @Test
    void clearLeavesAnEmptyReplicaWhateverIsDamaged() throws Exception {
        // TST-005 U-32
        for (String damaged : new String[]{"nothing", "manifest", "manifest and no segments", "log", "segment", "closed"}) {
            StoreFixture written = leader();
            for (int i = 0; i < 4; i++) { // New log files that name later manifests.
                written.store.flush();
                written.write(true, List.of(StoreFixture.nothing(60_000), put(i, i)));
            }
            written.store.flush();
            written.close();
            ModelDisk disk = written.model().afterKill();
            long named = manifestNamedByLog(disk, LogFixture.ID);
            assertTrue(named > 2, "named " + named);
            long highestSegment = disk.list(StoreFixture.SEGMENTS).stream().mapToLong(Long::parseLong).max().orElseThrow();
            long highestLog = disk.list(LogFixture.LOG).stream().filter(LogFormat::isNumber).mapToLong(Long::parseLong)
                    .max().orElseThrow();
            Path path = switch (damaged) {
                case "log" -> LogFormat.file(LogFixture.LOG, highestLog);
                case "segment" -> StoreFixture.SEGMENTS.resolve("2").resolve("keys");
                default -> StoreFixture.MANIFEST;
            };
            if (!damaged.equals("nothing") && !damaged.equals("closed")) {
                byte[] bytes = disk.content(path);
                bytes[100] ^= 1;
                disk.put(path, bytes);
            }
            if (damaged.endsWith("no segments")) {
                disk.files().stream().filter(p -> p.startsWith(StoreFixture.SEGMENTS)).forEach(disk::remove);
                disk.list(StoreFixture.SEGMENTS).forEach(name -> disk.remove(StoreFixture.SEGMENTS.resolve(name)));
                disk.remove(StoreFixture.SEGMENTS);
                highestSegment = 0;
            }
            StoreFixture fixture = written.on(disk);
            fixture.open();
            assertEquals(damaged.equals("nothing") || damaged.equals("closed"),
                    fixture.replica.report().state() == ReplicaReport.State.INTACT, damaged);
            if (damaged.equals("closed")) {
                fixture.close();
            }
            for (int times = 0; times < 2; times++) {
                Replica before = fixture.replica;
                long manifestBefore = damaged.startsWith("manifest") && times == 0 ? named : manifest(disk).number();
                fixture.entries.clear();
                fixture.goOnWith(before.clear(77, 3, 0, -1L));
                assertEquals(0, fixture.store.position());
                assertEquals(new ShardStore.Usage(0, 0), fixture.store.usage());
                assertArrayEquals(new byte[]{1}, fixture.log.readState(), damaged);
                fixture.clock().run();
                assertEquals(List.of(), disk.list(StoreFixture.SEGMENTS), damaged);
                assertTrue(manifest(disk).number() > manifestBefore, damaged);
                assertTrue(manifest(disk).nextSegment() > highestSegment, damaged);
                fixture.write(true, List.of(put(1, 40), put(2, 41)));
                fixture.store.flush();
                assertNull(fixture.difference());
                long segment = disk.list(StoreFixture.SEGMENTS).stream().mapToLong(Long::parseLong).max().orElseThrow();
                long log = disk.list(LogFixture.LOG).stream().filter(LogFormat::isNumber).mapToLong(Long::parseLong)
                        .min().orElseThrow();
                assertTrue(segment > highestSegment && log > highestLog && manifest(disk).number() > manifestBefore,
                        damaged);
                highestSegment = segment;
                highestLog = log;
                assertThrows(IllegalStateException.class, () -> before.clear(77, 3, 0, -1L), "it was replaced");
            }
            fixture.close();
            assertEquals(0, disk.openFiles(), damaged);
            StoreFixture after = fixture.on(disk.afterPowerLoss(new BitSet())).start();
            assertNull(after.difference());
            after.close();
        }
    }

    @Test
    void aTransferIntoAClosedStoreDoesNotTouchTheNextOne() throws Exception {
        // TST-005 U-20, U-32: the replica is emptied, or closed and opened again, while a snapshot arrives
        SentSnapshot sent = sent();
        for (boolean clears : new boolean[]{true, false}) {
            StoreFixture follower = follower().start();
            SnapshotTarget old = sent.write(follower.store, 1 << 20);
            if (clears) {
                follower.goOnWith(follower.replica.clear(77, 3, 0, -1L));
            } else {
                follower.close();
                follower.start();
            }
            SnapshotTarget next = sent.write(follower.store, 1 << 20);
            SnapshotFile file = sent.files().keySet().iterator().next();
            assertThrows(IllegalStateException.class, () -> old.write(file, 0, MemorySegment.ofArray(new byte[8])));
            assertThrows(IllegalStateException.class, old::finish);
            old.close();
            Replica filled = next.finish();
            follower.entries.addAll(sent.entries());
            follower.goOnWith(filled);
            assertNull(follower.difference());
            follower.close();
            assertEquals(0, follower.model().openFiles());
        }
    }

    @Test
    void viewsKeepTheirFilesThroughEveryChange() throws Exception {
        // TST-005 U-32, U-24: one view holds segments that a compaction replaced, one those of the store before the last
        StoreFixture fixture = StoreFixture.inMemory(3).compacting();
        fixture.start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, List.of(put(i, i), put(10 + i, i)));
            fixture.store.flush();
        }
        List<String> first = segmentsOf(fixture);
        ShardView beforeCompaction = fixture.store.view(Long.MAX_VALUE);
        fixture.clock().run();
        List<String> second = segmentsOf(fixture);
        assertFalse(second.contains(first.getFirst()), "no compaction ran");
        ShardView beforeClear = fixture.store.view(Long.MAX_VALUE);
        StoreFixture.Model shown = fixture.modelAt(fixture.store.position());
        for (int times = 0; times < 3; times++) {
            fixture.entries.clear();
            fixture.goOnWith(fixture.replica.clear(77, 3, 0, -1L));
            fixture.clock().run();
            List<String> there = fixture.disk.list(StoreFixture.SEGMENTS);
            assertTrue(there.containsAll(first) && there.containsAll(second), times + ": " + there);
            for (String number : there) {
                assertEquals(3, fixture.disk.list(StoreFixture.SEGMENTS.resolve(number)).size());
            }
        }
        assertNull(StoreFixture.difference(shown, beforeCompaction));
        beforeCompaction.close();
        fixture.clock().run();
        assertEquals(second, fixture.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());
        assertNull(StoreFixture.difference(shown, beforeClear));
        beforeClear.close();
        fixture.clock().run();
        assertEquals(List.of(), fixture.disk.list(StoreFixture.SEGMENTS));
        fixture.close();
    }

    @Test
    void memoryThatRunsOutAfterTheManifestLeavesTheNewState() throws Exception {
        // DES-005 Snapshots step 5: the manifest counts, so its files stay, and the next start does what is left
        SentSnapshot sent = sent();
        for (boolean clears : new boolean[]{true, false}) {
            StoreFixture fixture = follower();
            fixture.with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_REPLACEMENT);
            fixture.logs.with(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_REPLACEMENT);
            fixture.start();
            fixture.write(true, COMMON);
            fixture.store.flush();
            ShardStore old = fixture.store;
            ShardLog oldLog = fixture.log;
            Replica next = clears ? fixture.replica.clear(77, 3, 0, -1L) : sent.write(old, 1 << 20).finish();
            assertThrows(IllegalStateException.class, old::flush);
            assertThrows(IllegalStateException.class, oldLog::sync);
            fixture.entries.clear();
            fixture.entries.addAll(clears ? List.of() : sent.entries());
            for (ModelDisk disk : List.of(fixture.model().afterKill(), fixture.model().afterPowerLoss(new BitSet()))) {
                StoreFixture after = fixture.on(disk).start();
                assertNull(after.difference());
                assertEquals(segmentsOf(after), after.disk.list(StoreFixture.SEGMENTS).stream().sorted().toList());
                after.close();
            }
            fixture.goOnWith(next);
            assertNull(fixture.difference());
            fixture.write(true, List.of(put(9, 9)));
            assertNull(fixture.difference());
            fixture.close();
        }
    }

    /** The highest number of a manifest in the first page of a log file. */
    private static long manifestNamedByLog(ModelDisk disk, ReplicaId id) throws IOException {
        long highest = 0;
        for (String name : disk.list(LogFixture.LOG)) {
            if (LogFormat.isNumber(name)) {
                try (LogFileReader reader = new LogFileReader(disk, new ManualBackground(), LogFixture.LOG.resolve(name),
                        id, Long.parseLong(name), LogFormat.PAGE)) {
                    highest = Math.max(highest, reader.firstPage().manifest());
                }
            }
        }
        return highest;
    }

    private static Manifest manifest(ModelDisk disk) throws IOException {
        return Manifest.decode(VersionedFile.read(disk, new ManualBackground(), StoreFixture.MANIFEST, Manifest.KIND),
                StoreFixture.MANIFEST);
    }

    @Test
    void aReplicaWhoseLogFailedIsClearedAndFilledAgain() throws Exception {
        // TST-005 U-32, DES-007 Recovery steps: the way back for a replica that stopped
        SentSnapshot sent = sent();
        for (boolean clearFirst : new boolean[]{true, false}) {
            StoreFixture follower = follower().start();
            follower.write(true, COMMON);
            follower.model().failNext(1, (op, path) -> op == ModelDisk.Op.SYNC && path.startsWith(LogFixture.LOG));
            assertThrows(LogFailed.class, () -> follower.write(true, List.of(put(9, 9))));
            if (clearFirst) {
                follower.entries.clear();
                follower.goOnWith(follower.replica.clear(77, 3, 0, -1L));
            }
            follower.goOnWith(filledBy(follower, sent));
            assertNull(follower.difference());
            follower.write(true, List.of(put(9, 10)));
            follower.close();
            StoreFixture after = follower.on(follower.model().afterPowerLoss(new BitSet())).start();
            assertNull(after.difference());
            after.close();
        }
    }

    @Test
    void aCompactionThatRunsDoesNotReachTheNewStore() throws Exception {
        // DES-005 Manifest: the background work of the replica stops before the change
        StoreFixture fixture = StoreFixture.inMemory(3).compacting();
        fixture.start();
        for (int i = 0; i < 4; i++) {
            fixture.write(true, List.of(put(i, i), put(10 + i, i)));
            fixture.store.flush();
        }
        boolean[] done = {false};
        Replica[] cleared = {null};
        Thread[] clearing = {null};
        fixture.model().failNext(1, (op, path) -> {
            if (!done[0] && op == ModelDisk.Op.SYNC_DIRECTORY && path.startsWith(StoreFixture.SEGMENTS.resolve("5"))) {
                done[0] = true;
                clearing[0] = Thread.ofPlatform().start(() -> {
                    try {
                        cleared[0] = fixture.replica.clear(77, 3, 0, -1L);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            }
            return false;
        });
        fixture.clock().run();
        clearing[0].join(20_000);
        assertNotNull(cleared[0]);
        fixture.entries.clear();
        fixture.goOnWith(cleared[0]);
        fixture.clock().run();
        assertEquals(List.of(), fixture.disk.list(StoreFixture.SEGMENTS));
        fixture.write(true, List.of(put(1, 1)));
        fixture.store.flush();
        assertNull(fixture.difference());
        fixture.close();
        StoreFixture after = fixture.on(fixture.model().afterPowerLoss(new BitSet())).start();
        assertNull(after.difference());
        after.close();
    }

    // ---- Crashes ----

    private static StoreFixture small(StoreFixture fixture) {
        fixture.memory = MEMORY;
        return fixture;
    }

    @Test
    void aStopAtAnyStepLeavesTheOldStateOrTheNewOne() throws Exception {
        // TST-005 C-15, C-17, REQ-009 AC1, AC2
        SentSnapshot sent = sent();
        StoreCrashRun.Program behind = session -> {
            session.start();
            session.unchecked(() -> {
                session.write(true, COMMON.toArray(LogEntry[]::new));
                session.fixture.store.flush();
            });
            session.receive(sent);
            session.write(true, put(1, 60));
            session.flush();
        };
        StoreCrashRun.Program damaged = session -> {
            session.start();
            session.unchecked(() -> session.write(false, COMMON.toArray(LogEntry[]::new)));
            session.clear();
            session.receive(sent);
            session.write(false, put(1, 60), delete(6));
        };
        StoreCrashRun.Program twice = session -> {
            session.start();
            session.unchecked(() -> {
                session.write(true, COMMON.toArray(LogEntry[]::new));
                session.fixture.store.flush();
                session.write(true, put(3, 30));
            });
            session.clear();
            session.write(true, put(2, 31), put(5, 32));
            session.flush();
            session.clear();
            session.write(true, put(6, 33));
        };
        List<Callable<StoreCrashRun.Result>> runs = List.of(
                () -> new StoreCrashRun(() -> small(StoreFixture.inMemory(3)), behind, SEED, 60).run(),
                () -> new StoreCrashRun(() -> small(StoreFixture.inMemory(3)), damaged, SEED, 60).run(),
                () -> new StoreCrashRun(() -> small(StoreFixture.inMemory(3)), twice, SEED, 60).run());
        try (ExecutorService threads = Executors.newFixedThreadPool(3)) {
            for (Future<StoreCrashRun.Result> run : threads.invokeAll(runs)) {
                StoreCrashRun.Result result = run.get();
                assertNull(result.failure());
                System.out.println("snapshot simulator: " + result.stops() + " stops, " + result.disks() + " disks");
                assertTrue(result.stops() > 60);
            }
        }
    }

    @Test
    void aLogFileOfAManifestThatNeverCameIsGoneBeforeItsNumberComes() throws Exception {
        // TST-005 C-15, DES-005 Opening a shard step 5: flushes without an append reach the number of that manifest
        SentSnapshot sent = sent();
        StoreFixture follower = follower().start();
        follower.write(true, COMMON);
        SnapshotTarget target = sent.write(follower.store, 1 << 20);
        ModelDisk[] left = {null};
        follower.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.CREATE && path.getFileName().toString().equals("manifest.tmp")) {
                left[0] = follower.model().afterKill();
            }
            return false;
        });
        target.finish();
        StoreFixture after = follower.on(left[0]);
        long files = after.disk.list(LogFixture.LOG).stream().filter(LogFormat::isNumber).count();
        after.open();
        assertEquals(ReplicaReport.State.INTACT, after.replica.report().state());
        after.log.sync();
        after.log.startFileAt(COMMON.size() + 1);
        after.store.start();
        assertEquals(files - 1, after.disk.list(LogFixture.LOG).stream().filter(LogFormat::isNumber).count());
        for (int i = 0; i < COMMON.size(); i++) {
            after.store.apply(i + 1, StoreFixture.applied(i + 1, List.of(COMMON.get(i))));
            after.store.flush();
        }
        after.close();
        StoreFixture again = after.on(after.model().afterPowerLoss(new BitSet())).start();
        assertEquals(COMMON.size(), again.store.position());
        assertNull(again.difference());
        again.close();
    }

    // ---- Failures ----

    private interface Change {
        Replica make(StoreFixture fixture) throws IOException;
    }

    @Test
    void eachOperationOfAChangeFails() throws Exception {
        // TST-005 I-1: the old state goes on, or the log has ended and the next start finds one of both
        SentSnapshot sent = sent();
        for (int times : new int[]{1, 3}) {
            eachFails(times, "a snapshot", sent.entries(), fixture -> {
                try (SnapshotTarget target = sent.write(fixture.store, 3_000)) {
                    return target.finish();
                }
            });
            eachFails(times, "clear", List.of(), fixture -> fixture.replica.clear(77, 3, 0, -1L));
        }
    }

    @Test
    void eachOperationOfSendingFails() throws Exception {
        // TST-005 I-1: the flush of `openSnapshot` and every read, once and three times in a row
        for (int times : new int[]{1, 3}) {
            int ended = 0;
            for (int n = 1; ; n++) {
                StoreFixture leader = leader();
                boolean[] on = {true};
                ModelDisk.Step[] failed = leader.failAt(n, times, on);
                SentSnapshot sent = null;
                boolean over = false;
                for (int attempt = 0; sent == null && !over; attempt++) {
                    try {
                        sent = SentSnapshot.of(leader, 3_000);
                    } catch (LogFailed e) {
                        over = true;
                    } catch (IOException e) {
                        assertTrue(attempt < times, e::toString);
                    }
                }
                on[0] = false;
                String what = "operation " + n + ", " + failed[0];
                assertNull(leader.difference(), what);
                if (over) {
                    ended++;
                    leader.store.close();
                    assertThrows(LogFailed.class, leader.log::close, what);
                } else {
                    StoreFixture follower = follower().start();
                    follower.goOnWith(filledBy(follower, sent));
                    assertNull(follower.difference(), what);
                    follower.close();
                    leader.close();
                }
                assertEquals(0, leader.model().openFiles(), what);
                if (failed[0] == null) {
                    System.out.println("I-1: each of " + (n - 1) + " operations of sending failed " + times + " times, "
                            + ended + " ended the log");
                    assertTrue(n > 20 && ended > 0);
                    break;
                }
            }
        }
    }

    private static void eachFails(int times, String name, List<LogEntry> entries, Change change) throws IOException {
        int ended = 0;
        for (int n = 1; ; n++) {
            StoreFixture fixture = follower().start();
            fixture.write(true, COMMON);
            fixture.store.flush();
            fixture.write(true, List.of(put(1, 5)));
            boolean[] on = {true};
            ModelDisk.Step[] failed = fixture.failAt(n, times, on);
            Replica changed = null;
            boolean over = false;
            for (int attempt = 0; changed == null && !over; attempt++) {
                try {
                    changed = change.make(fixture);
                } catch (LogFailed e) {
                    over = true;
                } catch (IOException e) {
                    assertTrue(attempt < times, e::toString);
                    assertNull(fixture.difference(), "nothing has changed");
                    ModelDisk now = fixture.model().afterKill();
                    assertTrue(manifestNamedByLog(now, FOLLOWER) <= manifest(now).number(),
                            "a log file would count once the manifest has its number");
                    assertEquals(6, LogFixture.readAll(fixture.log, 1).size());
                }
            }
            on[0] = false; // No operation after the change fails.
            String what = name + ", operation " + n + ", " + failed[0];
            List<LogEntry> old = List.copyOf(fixture.entries);
            if (over) {
                ended++;
                assertThrows(LogFailed.class, fixture.log::sync, what);
                assertNull(fixture.difference(), what);
                fixture.store.close();
                assertThrows(LogFailed.class, fixture.log::close, what);
            } else {
                fixture.entries.clear();
                fixture.entries.addAll(entries);
                fixture.goOnWith(changed);
                assertNull(fixture.difference(), what);
                fixture.write(true, List.of(put(8, 80)));
                fixture.store.flush();
                fixture.close();
            }
            assertEquals(0, fixture.model().openFiles(), what);
            for (ModelDisk disk : List.of(fixture.model().afterKill(), fixture.model().afterPowerLoss(new BitSet()))) {
                StoreFixture after = fixture.on(disk);
                after.open();
                long position = after.replica.report().position();
                assertNotNull(after.store, () -> what + after.replica.report());
                after.store.close();
                after.log.close();
                if (over) {
                    assertTrue(position == old.size() || position == entries.size(), what);
                    after.entries.clear();
                    after.entries.addAll(position == old.size() ? old : entries);
                } else {
                    assertEquals(after.entries.size(), position, what);
                }
                after.start();
                assertNull(after.difference(), what);
                after.close();
            }
            if (failed[0] == null) {
                System.out.println("I-1: each of " + (n - 1) + " operations of " + name + " failed " + times + " times, " + ended
                        + " ended the log");
                assertTrue(n > 15 && ended > 1);
                return;
            }
        }
    }
}
