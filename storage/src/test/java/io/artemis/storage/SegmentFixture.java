package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/** Records for tests of memtables and segments, and a segment on a disk of the simulator. */
final class SegmentFixture {

    static final Path DIRECTORY = Path.of("segments", "1");

    private SegmentFixture() {
    }

    static MemorySegment key(String key) {
        return MemorySegment.ofArray(key.getBytes(StandardCharsets.UTF_8));
    }

    /** A put with everything drawn from the seed but its order and key. */
    static RecordView put(long order, String key, int dimension, long seed) {
        Random random = new Random(seed);
        float[] vector = new float[dimension];
        for (int i = 0; i < dimension; i++) {
            vector[i] = random.nextFloat() - 0.5f;
        }
        byte[] payload = new byte[random.nextInt(200)];
        random.nextBytes(payload);
        VectorRecord record = random.nextBoolean()
                ? new VectorRecord(Key.of(key), Vector.of(vector), Map.of("n", Long.toString(seed)),
                        Optional.of(Payload.of(payload)))
                : new VectorRecord(Key.of(key), Vector.of(vector));
        MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(RecordCodec.sizeOf(record))]);
        RecordCodec.encodePut(record, order, entry, 0);
        return open(entry);
    }

    static RecordView event(long time, String id, int size) {
        Payload content = Payload.of(new byte[size]);
        MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(
                RecordCodec.sizeOfEvent(Key.of(id), content))]);
        RecordCodec.encodeEvent(Key.of(id), time, content, entry, 0);
        return open(entry);
    }

    private static RecordView open(MemorySegment entry) {
        try {
            return RecordCodec.open(entry, 0, entry.byteSize());
        } catch (CorruptRecordException e) {
            throw new IllegalStateException(e);
        }
    }

    static final Comparator<RecordView> SORTED = (a, b) -> a.order() != b.order()
            ? Long.compareUnsigned(a.order(), b.order()) : Keys.compare(a.key(), 0, a.keySize(), b.key());

    /** Records with spread orders, sorted. */
    static List<RecordView> puts(int count, int dimension, long seed) {
        Random random = new Random(seed);
        List<RecordView> records = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            records.add(put(random.nextLong(), "key-" + i, dimension, seed * 1_000_000 + i));
        }
        records.sort(SORTED);
        return records;
    }

    static ModelDisk disk() {
        return new ModelDisk().with(DIRECTORY);
    }

    static void write(Disk disk, int dimension, List<RecordView> records) throws java.io.IOException {
        try (SegmentWriter writer = new SegmentWriter(disk, DIRECTORY, dimension)) {
            for (RecordView record : records) {
                writer.add(record);
            }
            writer.finish();
        }
    }

    static BlockCache cache(Background background, int blocks) {
        return new BlockCache(Arena.ofAuto(), background, (long) blocks * BlockFormat.BLOCK);
    }

    static boolean same(RecordView a, RecordView b) {
        return a.entry().mismatch(b.entry()) == -1;
    }
}
