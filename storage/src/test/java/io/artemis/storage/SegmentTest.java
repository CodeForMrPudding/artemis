package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Block files and segments (TST-005 U-13a, and U-7, U-35, S-1 and I-1 for their files). */
class SegmentTest {

    private static final BlockFileType[] TYPES = {BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS};

    private static Path path(BlockFileType type) {
        return SegmentFixture.DIRECTORY.resolve(type.fileName());
    }

    private static Segment open(Disk disk, Background background, BlockCache cache, int dimension) throws IOException {
        return Segment.open(disk, background, cache, SegmentFixture.DIRECTORY, dimension, Long.MAX_VALUE);
    }

    // ---- U-13a ----

    @Test
    void everyRowComesBackAndNoVectorCrossesABlock() throws Exception {
        // TST-005 U-13a, REQ-002 AC1, REQ-003 AC1: also with the largest and smallest dimensions
        int[][] sizes = {{768, 300}, {3_277, 40}, {4_096, 20}, {1, 1_000}, {3, 1_000}, {768, 1}, {768, 0}};
        int[] vectorsPerBlock = {21, 4, 4, 16_384, 5_461, 21, 21};
        for (int i = 0; i < sizes.length; i++) {
            int dimension = sizes[i][0];
            List<RecordView> records = SegmentFixture.puts(sizes[i][1], dimension, i);
            ModelDisk disk = SegmentFixture.disk();
            SegmentFixture.write(disk, dimension, records);
            assertEquals(vectorsPerBlock[i], SegmentLayout.vectorsPerBlock(dimension));
            ManualBackground background = new ManualBackground();
            Segment segment = open(disk, background, SegmentFixture.cache(background, 40), dimension);
            assertEquals(records.size(), segment.rows());
            SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
            byte[] vectors = disk.content(path(BlockFileType.VECTORS));
            for (int row = 0; row < records.size(); row++) {
                RecordView record = records.get(row);
                long at = SegmentLayout.vectorAt(dimension, row);
                assertEquals(at / BlockFormat.BLOCK, (at + 4L * dimension - 1) / BlockFormat.BLOCK);
                assertEquals(-1, record.vector().mismatch(MemorySegment.ofArray(vectors)
                        .asSlice(BlockFormat.HEADER + at, 4L * dimension)));
                assertEquals(row, reader.find(record.order(), record.key()));
                assertEquals(record.order(), reader.order(row));
                assertEquals(record.magnitude(), reader.magnitude(row));
                assertEquals(record.size(), reader.size(row));
                assertTrue(SegmentFixture.same(record, reader.read(row, Arena.ofAuto())));
                assertEquals(-1, reader.find(record.order() + 1, record.key()));
                assertEquals(-1, reader.find(record.order(), SegmentFixture.key("key")));
                assertEquals(-1, reader.find(record.order(), SegmentFixture.key("zzz")));
            }
            assertEquals(-1, reader.find(0, SegmentFixture.key("a")));
            segment.release();
            assertEquals(0, disk.openFiles());
        }
    }

    @Test
    void rowsAreRightWhenTheirNumbersDidNotFitInMemory() throws Exception {
        // TST-005 U-13a: row r has the same number in every file, on both sides of each 1 MiB of starts and magnitudes
        int rows = 270_000; // The numbers of 131,072 rows take 1 MiB.
        ModelDisk disk = SegmentFixture.disk();
        MemorySegment entry = MemorySegment.ofArray(new byte[200]);
        try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 1)) {
            for (int row = 0; row < rows; row++) {
                writer.add(numbered(row, entry));
            }
            writer.finish();
        }
        ManualBackground background = new ManualBackground();
        Segment segment = open(disk, background, SegmentFixture.cache(background, 100), 1);
        SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
        MemorySegment memory = MemorySegment.ofArray(new long[50]);
        for (int row = 0; row < rows; row++) {
            RecordView wanted = numbered(row, entry);
            assertTrue(SegmentFixture.same(wanted, reader.read(row, (size, alignment) -> memory.asSlice(0, size))));
            assertEquals(row + 1.0, reader.magnitude(row));
        }
        for (long row : new long[]{-1, rows}) {
            assertThrows(IndexOutOfBoundsException.class, () -> reader.read(row, Arena.ofAuto()));
            assertThrows(IndexOutOfBoundsException.class, () -> reader.order(row));
            assertThrows(IndexOutOfBoundsException.class, () -> reader.size(row));
            assertThrows(IndexOutOfBoundsException.class, () -> reader.magnitude(row));
        }
        segment.release();
    }

    /** A record whose order, key, size and vector follow from its row. */
    private static RecordView numbered(int row, MemorySegment entry) {
        VectorRecord record = new VectorRecord(Key.of("k" + "x".repeat(row % 23) + row), Vector.of(row + 1f));
        RecordCodec.encodePut(record, row * 7L, entry, 0);
        try {
            return RecordCodec.open(entry, 0, RecordCodec.sizeOf(record));
        } catch (CorruptRecordException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aWriterThatFailedIsNotUsedAgain() throws Exception {
        // DES-005, Failure handling: a failed sync is not tried again, and the files are deleted
        for (ModelDisk.Op op : new ModelDisk.Op[]{ModelDisk.Op.WRITE, ModelDisk.Op.SYNC, ModelDisk.Op.RENAME,
                ModelDisk.Op.SYNC_DIRECTORY}) {
            ModelDisk disk = SegmentFixture.disk();
            try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 5)) {
                writer.add(SegmentFixture.put(1, "a", 5, 1));
                disk.failNext(1, (now, path) -> now == op);
                assertThrows(IOException.class, writer::finish);
                assertThrows(IllegalStateException.class, writer::finish);
                assertThrows(IllegalStateException.class, () -> writer.add(SegmentFixture.put(2, "a", 5, 1)));
            }
            assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
            if (op != ModelDisk.Op.SYNC_DIRECTORY) {
                try (BlockFileWriter file = new BlockFileWriter(disk, path(BlockFileType.KEYS), BlockFileType.KEYS,
                        FileId.random())) {
                    file.append(1);
                    disk.failNext(1, (now, path) -> now == op);
                    assertThrows(IOException.class, file::finish);
                    assertThrows(IllegalStateException.class, file::finish);
                }
                assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
            }
        }
    }

    @Test
    void aSegmentIsNotFinishedAfterItsTemporaryFileFailed() throws Exception {
        // DES-005, Failure handling: a second try would write some numbers twice
        for (ModelDisk.Op op : new ModelDisk.Op[]{ModelDisk.Op.CREATE, ModelDisk.Op.WRITE, ModelDisk.Op.READ}) {
            for (String name : new String[]{"starts.tmp", "magnitudes.tmp"}) {
                ModelDisk disk = SegmentFixture.disk();
                try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 5, 16)) {
                    disk.failNext(1, (now, path) -> now == op && path.endsWith(name));
                    assertThrows(IOException.class, () -> {
                        for (int row = 0; row < 9; row++) {
                            writer.add(SegmentFixture.put(row, "a", 5, row));
                        }
                        writer.finish();
                    });
                    assertThrows(IllegalStateException.class, () -> writer.add(SegmentFixture.put(99, "a", 5, 1)));
                    assertThrows(IllegalStateException.class, writer::finish);
                }
                assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
            }
        }
    }

    @Test
    void equalOrdersAreToldApartByKeyAlsoAcrossBlocks() throws Exception {
        // TST-005 U-13a, U-13: 20,000 events at one time fill two blocks of `keys` and more
        List<RecordView> events = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            events.add(SegmentFixture.event(i, "early-" + i, 0));
        }
        for (int i = 0; i < 20_000; i++) {
            events.add(SegmentFixture.event(1_000, String.format("same-%05d", i), 3));
        }
        events.add(SegmentFixture.event(1_001, "late", 100_000)); // Crosses the end of a block.
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 0, events);
        ManualBackground background = new ManualBackground();
        Segment segment = open(disk, background, SegmentFixture.cache(background, 100), 0);
        SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
        assertEquals(100, reader.firstFrom(1_000));
        assertEquals(100, reader.find(1_000, SegmentFixture.key("same-00000")));
        assertEquals(110, reader.find(1_000, SegmentFixture.key("same-00010")));
        assertEquals(-1, reader.find(1_000, SegmentFixture.key("same-00010x")));
        assertEquals(20_100, reader.firstFrom(1_001));
        assertEquals(20_101, reader.firstFrom(1_002));
        assertEquals(20_100, reader.find(1_001, SegmentFixture.key("late")));
        assertTrue(SegmentFixture.same(events.getLast(), reader.read(20_100, Arena.ofAuto())));
        segment.release();
    }

    @Test
    void aLookUpNeedsOneOrTwoBlocksForHashesAndHalvesForTimes() throws Exception {
        // TST-005 U-13a: 300,000 rows are 37 blocks of `keys`, and more than stay in memory while they are written
        int rows = 300_000;
        long[] hashes = new Random(5).longs(rows).toArray();
        long[] times = new long[rows]; // Quiet years, one busy hour with nearly all of them, and one far ahead.
        for (int i = 0; i < rows; i++) {
            times[i] = i < 100 ? i * 86_400_000L : i < rows - 1 ? 1_700_000_000_000L + i / 40 : 4_000_000_000_000L;
        }
        for (long[] orders : new long[][]{hashes, times}) {
            long[] sorted = orders.clone();
            for (int i = 0; i < rows; i++) {
                sorted[i] ^= Long.MIN_VALUE;
            }
            Arrays.sort(sorted);
            ModelDisk disk = SegmentFixture.disk();
            try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 0)) {
                for (int i = 0; i < rows; i++) {
                    writer.add(SegmentFixture.event(sorted[i] ^ Long.MIN_VALUE, String.format("%06d", i), 0));
                }
                writer.finish();
            }
            assertEquals(List.of("keys", "records", "vectors"),
                    disk.list(SegmentFixture.DIRECTORY).stream().sorted().toList());
            ManualBackground background = new ManualBackground();
            BlockCache cache = SegmentFixture.cache(background, 100);
            Segment segment = open(disk, background, cache, 0);
            SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
            Random random = new Random(6);
            int[] blocks = new int[20];
            for (int i = 0; i < 20_000; i++) {
                long order = orders[random.nextInt(rows)] + random.nextInt(2);
                long before = cache.hits(BlockFileType.KEYS) + cache.misses(BlockFileType.KEYS);
                long found = reader.firstFrom(order);
                blocks[(int) (cache.hits(BlockFileType.KEYS) + cache.misses(BlockFileType.KEYS) - before)]++;
                long wanted = order ^ Long.MIN_VALUE;
                assertTrue(found == rows || sorted[(int) found] >= wanted);
                assertTrue(found == 0 || sorted[(int) found - 1] < wanted);
            }
            System.out.println("U-13a, " + (orders == hashes ? "hashes" : "times") + ": look-ups by blocks read "
                    + Arrays.toString(blocks));
            int most = orders == hashes ? 2 : 3 + 6 + 1; // Three misses, then halves of 37 blocks.
            assertEquals(0, Arrays.stream(blocks, most + 1, blocks.length).sum());
            segment.release();
        }
    }

    @Test
    void rowsOutOfOrderOrOfAnotherDimensionAreRefused() throws Exception {
        // DES-005, Block files: wrong use of the writer
        ModelDisk disk = SegmentFixture.disk();
        try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 2)) {
            writer.add(SegmentFixture.put(5, "b", 2, 1));
            assertThrows(IllegalArgumentException.class, () -> writer.add(SegmentFixture.put(4, "c", 2, 1)));
            assertThrows(IllegalArgumentException.class, () -> writer.add(SegmentFixture.put(5, "a", 2, 1)));
            assertThrows(IllegalArgumentException.class, () -> writer.add(SegmentFixture.put(5, "b", 2, 1)));
            assertThrows(IllegalArgumentException.class, () -> writer.add(SegmentFixture.put(6, "c", 3, 1)));
            writer.add(SegmentFixture.put(-1, "a", 2, 1)); // The largest one, because orders have no sign.
        }
        assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY), "closed before it was finished");
        assertEquals(0, disk.openFiles());
    }

    // ---- U-7 ----

    /** Opens the segment on this disk and reads all of it. */
    private static List<RecordView> readAll(ModelDisk disk, int dimension) throws IOException {
        ManualBackground background = new ManualBackground();
        BlockCache cache = SegmentFixture.cache(background, 4);
        Segment segment = open(disk, background, cache, dimension);
        try {
            SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
            List<RecordView> records = new ArrayList<>();
            for (long row = 0; row < segment.rows(); row++) {
                records.add(reader.read(row, Arena.ofAuto()));
                reader.magnitude(row);
            }
            return records;
        } finally {
            segment.release();
        }
    }

    @Test
    void everyFlippedBitAndCutIsReported() throws Exception {
        // TST-005 U-7, REQ-009 AC3, AC8: each bit of each file. The files share nothing, so they run together
        List<Integer> flipped = List.of(TYPES).parallelStream().map(type -> {
            try {
                return flipEachBit(type);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).toList();
        System.out.println("U-7: bits flipped and reported in keys, records, vectors: " + flipped);
    }

    private static int flipEachBit(BlockFileType type) throws IOException {
        List<RecordView> records = SegmentFixture.puts(3, 5, 1);
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, records);
        assertEquals(3, readAll(disk, 5).size());
        byte[] bytes = disk.content(path(type));
        for (int bit = 0; bit < 8 * bytes.length; bit++) {
            byte[] changed = bytes.clone();
            changed[bit / 8] ^= (byte) (1 << bit % 8);
            disk.put(path(type), changed);
            int at = bit;
            Damaged damage = assertThrows(Damaged.class, () -> readAll(disk, 5), () -> type + ", bit " + at);
            assertEquals(path(type), damage.file());
            assertTrue(damage.offset() >= 0 && damage.offset() <= bytes.length);
        }
        for (int length = 0; length <= bytes.length + 1; length++) {
            if (length != bytes.length) {
                disk.put(path(type), Arrays.copyOf(bytes, length));
                assertEquals(path(type), assertThrows(Damaged.class, () -> readAll(disk, 5)).file());
            }
        }
        disk.remove(path(type));
        assertEquals(path(type), assertThrows(Damaged.class, () -> readAll(disk, 5)).file());
        assertEquals(0, disk.openFiles());
        return 8 * bytes.length;
    }

    @Test
    void aRightBlockOfAnotherFileOrPlaceIsDamage() throws Exception {
        // TST-005 U-7: two files with the same content have other ids
        List<RecordView> records = SegmentFixture.puts(100, 768, 1);
        ModelDisk disk = SegmentFixture.disk();
        ModelDisk other = SegmentFixture.disk();
        SegmentFixture.write(disk, 768, records);
        SegmentFixture.write(other, 768, records);
        for (BlockFileType type : TYPES) {
            byte[] bytes = disk.content(path(type));
            // The same content under the other file's list: only the id tells them apart.
            byte[] mixed = other.content(path(type));
            System.arraycopy(bytes, 0, mixed, 0, BlockFormat.HEADER);
            disk.put(path(type), mixed);
            assertEquals(path(type), assertThrows(Damaged.class, () -> readAll(disk, 768)).file());
            disk.put(path(type), bytes);
        }
        byte[] vectors = disk.content(path(BlockFileType.VECTORS));
        byte[] moved = vectors.clone();
        System.arraycopy(vectors, BlockFormat.HEADER, moved, BlockFormat.HEADER + BlockFormat.BLOCK, BlockFormat.BLOCK);
        disk.put(path(BlockFileType.VECTORS), moved);
        Damaged damage = assertThrows(Damaged.class, () -> readAll(disk, 768));
        assertEquals(BlockFormat.HEADER + BlockFormat.BLOCK, damage.offset());
    }

    @Test
    void theBytesOfAFileAreThoseOfTheDesign() throws Exception {
        // DES-005, Block files: a later version must read what this one wrote
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 768, SegmentFixture.puts(60, 768, 1));
        for (BlockFileType type : TYPES) {
            java.nio.ByteBuffer file = java.nio.ByteBuffer.wrap(disk.content(path(type)))
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            assertEquals("ARTMBLCK", new String(file.array(), 0, 8, java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals(1, file.getInt(8));
            assertEquals(type.ordinal() + 1, file.getInt(16));
            int content = Math.toIntExact(file.getLong(40));
            int blocks = (content + 65_535) / 65_536;
            assertEquals(4_096 + content + 4 * blocks, file.capacity());
            java.util.zip.CRC32C list = new java.util.zip.CRC32C();
            list.update(file.slice(24, 16));
            list.update(file.slice(4_096 + content, 4 * blocks));
            assertEquals((int) list.getValue(), file.getInt(48));
            for (int block = 0; block < blocks; block++) {
                java.util.zip.CRC32C checksum = new java.util.zip.CRC32C();
                checksum.update(file.slice(24, 16));
                checksum.update(java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(0, block));
                checksum.update(file.slice(4_096 + 65_536 * block, Math.min(65_536, content - 65_536 * block)));
                assertEquals((int) checksum.getValue(), file.getInt(4_096 + content + 4 * block));
            }
            java.util.zip.CRC32C header = new java.util.zip.CRC32C();
            header.update(file.slice(0, 12));
            header.update(file.slice(16, 4_080));
            assertEquals((int) header.getValue(), file.getInt(12));
        }
    }

    @Test
    void aSegmentWhoseFilesDoNotFitIsDamage() throws Exception {
        // TST-005 U-7: each file is right by itself
        ModelDisk disk = SegmentFixture.disk();
        ModelDisk other = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, SegmentFixture.puts(3, 5, 1));
        SegmentFixture.write(other, 5, SegmentFixture.puts(4, 5, 1));
        disk.put(path(BlockFileType.VECTORS), other.content(path(BlockFileType.VECTORS)));
        assertThrows(Damaged.class, () -> readAll(disk, 5));
        assertThrows(Damaged.class, () -> readAll(other, 6));
        assertThrows(Damaged.class, () -> {
            other.put(path(BlockFileType.KEYS), other.content(path(BlockFileType.RECORDS)));
            readAll(other, 5);
        });
    }

    // ---- U-35, S-1 ----

    private static byte[] withHeader(byte[] file, int at, long value, boolean wide) {
        byte[] changed = file.clone();
        MemorySegment header = MemorySegment.ofArray(changed).asSlice(0, BlockFormat.HEADER);
        if (wide) {
            header.set(RecordCodec.I64, at, value);
        } else {
            header.set(RecordCodec.U32, at, (int) value);
        }
        header.set(RecordCodec.U32, 12, new Checksum().add(header.asSlice(0, 12)).add(header.asSlice(16)).value());
        return changed;
    }

    @Test
    void anUnknownVersionIsNotDamage() throws Exception {
        // TST-005 U-35
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, SegmentFixture.puts(3, 5, 1));
        for (BlockFileType type : TYPES) {
            byte[] bytes = disk.content(path(type));
            disk.put(path(type), withHeader(bytes, 8, 2, false));
            int steps = disk.steps().size();
            UnknownFormat error = assertThrows(UnknownFormat.class, () -> readAll(disk, 5));
            assertEquals(path(type) + " has format version 2, but this node knows only 1. "
                + "Start the version of Artemis that wrote it. No data was changed.", error.getMessage());
            assertEquals(steps, disk.steps().size());
            disk.put(path(type), bytes);
        }
    }

    @Test
    void sizesPastTheirLimitAreRefusedBeforeMemoryIsTaken() throws Exception {
        // TST-005 S-1: with checksums that match, so only the limits can refuse them
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, SegmentFixture.puts(3, 5, 1));
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        byte[] bytes = disk.content(path(BlockFileType.KEYS));
        assertEquals(48, new Random(0).nextInt(1) + bytes.length - BlockFormat.HEADER - 4);
        for (int round = 0; round < 2; round++) { // The first round loads classes.
            for (long size : new long[]{-1, 47, 49, 48 + BlockFormat.BLOCK, BlockFormat.LARGEST_CONTENT,
                    BlockFormat.LARGEST_CONTENT + 1, Long.MAX_VALUE - 5_000, Long.MAX_VALUE}) {
                disk.put(path(BlockFileType.KEYS), withHeader(bytes, 40, size, true));
                long before = threads.getCurrentThreadAllocatedBytes() + disk.memoryTaken();
                assertThrows(Damaged.class, () -> BlockFile.open(disk, new ManualBackground(),
                        path(BlockFileType.KEYS), BlockFileType.KEYS), () -> "size " + size);
                long taken = threads.getCurrentThreadAllocatedBytes() + disk.memoryTaken() - before;
                assertTrue(round == 0 || taken < 100_000, "size " + size + " took " + taken + " bytes");
            }
        }
        for (long type : new long[]{0, 2, 5, -1}) {
            disk.put(path(BlockFileType.KEYS), withHeader(bytes, 16, type, false));
            assertThrows(Damaged.class, () -> readAll(disk, 5));
        }
        assertEquals(1L << 24, BlockFormat.blocks(BlockFormat.LARGEST_CONTENT));
    }

    @Test
    void theLargestContentIsAcceptedAndOneByteMoreIsNot() throws Exception {
        // TST-005 S-1: the header and the size of the file agree, so only the limit can refuse
        Path file = path(BlockFileType.KEYS);
        for (long size : new long[]{0, 8, BlockFormat.LARGEST_CONTENT}) {
            assertEquals(size, BlockFormat.decodeHeader(header(size), file, BlockFileType.KEYS,
                    BlockFormat.fileSize(size)).contentSize());
        }
        assertThrows(Damaged.class, () -> BlockFormat.decodeHeader(header(BlockFormat.LARGEST_CONTENT + 1), file,
                BlockFileType.KEYS, BlockFormat.fileSize(BlockFormat.LARGEST_CONTENT + 1)));
    }

    private static MemorySegment header(long size) {
        return BlockFormat.encodeHeader(Arena.ofAuto(), BlockFileType.KEYS,
                new BlockFormat.Header(FileId.random(), size, 0));
    }

    /** Files whose checksums are right, but whose rows name places and sizes that cannot be. */
    @Test
    void placesAndSizesOfRowsAreChecked() throws Exception {
        // TST-005 S-1, U-7, TST-013 I-3
        List<RecordView> records = SegmentFixture.puts(3, 5, 1);
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, records);
        long[] keys = MemorySegment.ofArray(disk.content(path(BlockFileType.KEYS))).asSlice(BlockFormat.HEADER, 48)
                .toArray(RecordCodec.I64);
        byte[] content = disk.content(path(BlockFileType.RECORDS));
        byte[] rows = Arrays.copyOfRange(content, BlockFormat.HEADER, content.length - 4);
        for (long start : new long[]{-8, 1, rows.length - 24, rows.length, Long.MAX_VALUE - 7}) {
            long[] changed = keys.clone();
            changed[4] = start;
            rewrite(disk, BlockFileType.KEYS, MemorySegment.ofArray(changed));
            assertThrows(Damaged.class, () -> readAll(disk, 5), () -> "start " + start);
        }
        rewrite(disk, BlockFileType.KEYS, MemorySegment.ofArray(keys));
        assertEquals(3, readAll(disk, 5).size());
        long[][] fields = {{0, 9, 1}, {2, 0, 2}, {2, 1_025, 2}, {4, 6, 2}, {8, -1, 4}, {12, -1, 4}, {12, 2 << 20, 4}};
        for (long[] field : fields) {
            byte[] changed = rows.clone();
            for (int i = 0; i < field[2]; i++) {
                changed[(int) field[0] + i] = (byte) (field[1] >>> 8 * i);
            }
            rewrite(disk, BlockFileType.RECORDS, MemorySegment.ofArray(changed));
            assertThrows(Damaged.class, () -> readAll(disk, 5), () -> Arrays.toString(field));
        }
    }

    @Test
    void theLargestRowIsReadAndOneThatClaimsMoreIsRefusedBeforeMemoryIsTaken() throws Exception {
        // TST-005 S-1: the file is long enough, so only the limits of DES-013 can refuse
        VectorRecord largest = RecordCodecTest.largestRecord();
        MemorySegment entry = MemorySegment.ofArray(new byte[RecordCodec.MAX_ENTRY_SIZE]);
        RecordCodec.encodePut(largest, 1, entry, 0);
        RecordView record = RecordCodec.open(entry, 0, entry.byteSize());
        assertEquals(Key.MAX_LENGTH, record.keySize());
        int dimension = record.dimension();
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, dimension, List.of(record));
        assertTrue(SegmentFixture.same(record, readAll(disk, dimension).getFirst()));

        byte[] content = disk.content(path(BlockFileType.RECORDS));
        int part = RecordCodec.MAX_ENTRY_SIZE - 4 * dimension;
        byte[] longer = Arrays.copyOf(Arrays.copyOfRange(content, BlockFormat.HEADER, BlockFormat.HEADER + part),
                part + (4 << 20));
        SegmentAllocator none = (size, alignment) -> {
            throw new AssertionError("memory for " + size + " bytes was taken");
        };
        long payload = record.payloadSize();
        long[][] fields = {{2, Key.MAX_LENGTH + 1, 2}, {2, 0xFFFF, 2}, {12, payload + 1, 4}, {12, payload + (2 << 20), 4}};
        for (long[] field : fields) {
            byte[] changed = longer.clone();
            if (field[0] == 2) { // A smaller payload, so that the size of the entry is no reason.
                Arrays.fill(changed, 12, 16, (byte) 0);
            }
            for (int i = 0; i < field[2]; i++) {
                changed[(int) field[0] + i] = (byte) (field[1] >>> 8 * i);
            }
            rewrite(disk, BlockFileType.RECORDS, MemorySegment.ofArray(changed));
            ManualBackground background = new ManualBackground();
            Segment segment = open(disk, background, SegmentFixture.cache(background, 80), dimension);
            SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
            assertThrows(Damaged.class, () -> reader.read(0, none), () -> Arrays.toString(field));
            segment.release();
        }
    }

    @Test
    void aWriterMayBeClosedTwice() throws Exception {
        // DES-005, Failure handling: the second close must not hide why the first one came
        ModelDisk disk = SegmentFixture.disk();
        for (boolean finished : new boolean[]{false, true}) {
            SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 5, 16);
            for (int row = 0; row < 9; row++) {
                writer.add(SegmentFixture.put(row, "a", 5, row));
            }
            if (finished) {
                writer.finish();
            }
            writer.close();
            writer.close();
            assertEquals(finished ? 3 : 0, disk.list(SegmentFixture.DIRECTORY).size());
        }
    }

    private static void rewrite(ModelDisk disk, BlockFileType type, MemorySegment content) throws IOException {
        try (BlockFileWriter writer = new BlockFileWriter(disk, path(type), type, FileId.random())) {
            writer.append(content);
            writer.finish();
        }
    }

    // ---- I-1, C-8 ----

    @Test
    void aFailedOperationLeavesNoFilesAndTheSameWorkSucceedsLater() throws Exception {
        // TST-005 I-1: each operation once and three times. The store tries again after 10 s (part 3)
        List<RecordView> records = SegmentFixture.puts(30, 768, 2);
        for (int times : new int[]{1, 3}) {
            for (int n = 1; ; n++) {
                ModelDisk disk = SegmentFixture.disk();
                int[] left = {n};
                ModelDisk.Op[] failed = {null};
                disk.failNext(times, (op, path) -> {
                    if (failed[0] == null && --left[0] == 0) {
                        failed[0] = op;
                    }
                    return op == failed[0];
                });
                if (left[0] == n && n > 200) {
                    throw new AssertionError("too many operations");
                }
                boolean done = false;
                for (int attempt = 1; attempt <= times + 1 && !done; attempt++) {
                    try {
                        writeWithSpool(disk, records);
                        done = true;
                    } catch (IOException e) {
                        assertTrue((e instanceof NotOpened ? e.getCause() : e).getMessage().startsWith("the disk failed"), e::toString);
                        assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
                        assertEquals(0, disk.openFiles());
                    }
                }
                assertTrue(done, "failed " + failed[0]);
                for (String name : disk.list(SegmentFixture.DIRECTORY)) { // The caller hears nothing of a leftover.
                    assertTrue(List.of("keys", "records", "vectors").contains(name)
                            || failed[0] == ModelDisk.Op.DELETE && name.endsWith(".tmp"), failed[0] + " left " + name);
                }
                assertEquals(30, readAll(disk.afterPowerLoss(new BitSet()), 768).size(), "synced once it is finished");
                if (failed[0] == null) {
                    System.out.println("I-1: each of " + (n - 1) + " operations of a segment failed " + times + " times");
                    assertTrue(n > 30, "only " + n + " operations");
                    break;
                }
            }
        }
    }

    /** Only the numbers of 8 rows stay in memory, so a temporary file is written and read too. */
    private static void writeWithSpool(Disk disk, List<RecordView> records) throws IOException {
        try (SegmentWriter writer = new SegmentWriter(disk, SegmentFixture.DIRECTORY, 768, 64)) {
            for (RecordView record : records) {
                writer.add(record);
            }
            writer.finish();
        }
    }

    @Test
    void aFullDiskIsNamedAndLeavesNothing() throws Exception {
        // TST-005 I-6 for the files of a segment
        List<RecordView> records = SegmentFixture.puts(200, 768, 2);
        for (long room : new long[]{0, 1, 100_000, 600_000}) {
            ModelDisk disk = SegmentFixture.disk();
            disk.capacity(room);
            assertThrows(DiskFull.class, () -> SegmentFixture.write(disk, 768, records));
            assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
            assertThrows(DiskFull.class, () -> writeWithSpool(disk, records));
            assertEquals(List.of(), disk.list(SegmentFixture.DIRECTORY));
            disk.capacity(Long.MAX_VALUE);
            SegmentFixture.write(disk, 768, records);
            assertEquals(200, readAll(disk, 768).size());
        }
    }

    @Test
    void aFailedReadIsRepairedOnceAndDamageAfterThat() throws Exception {
        // TST-005 I-1
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, SegmentFixture.puts(3, 5, 1));
        ManualBackground background = new ManualBackground();
        for (int n = 1; n <= 9; n++) {
            int[] left = {n};
            disk.failNext(1, (op, path) -> op == ModelDisk.Op.READ && --left[0] == 0);
            assertEquals(3, readAll(disk, 5).size());
            assertTrue(left[0] <= 0);
        }
        disk.failNext(2, (op, path) -> op == ModelDisk.Op.READ);
        assertThrows(Damaged.class, () -> open(disk, background, SegmentFixture.cache(background, 4), 5));
        assertEquals(CheckedRead.RETRY_NANOS, background.paused());
        disk.failNext(1, (op, path) -> op == ModelDisk.Op.OPEN);
        IOException error = assertThrows(IOException.class, () -> readAll(disk, 5));
        assertTrue(!(error instanceof Damaged), "a file that cannot be opened is not damage");
        assertEquals(0, disk.openFiles());
    }
}
