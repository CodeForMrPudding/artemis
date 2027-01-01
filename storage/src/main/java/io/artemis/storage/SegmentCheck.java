package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/** Checks every byte and every rule of a segment that came from another node (DES-005, Snapshots). */
final class SegmentCheck {

    private final Segment segment;
    private final SegmentReader reader;
    private final Arena arena;
    private MemorySegment memory = MemorySegment.NULL;

    /** @param arena gives the memory for one record and a few blocks */
    SegmentCheck(Segment segment, Arena arena) {
        this.segment = segment;
        this.arena = arena;
        this.reader = Compactor.direct(segment, arena);
    }

    /**
     * Reads the whole segment.
     *
     * @param gone one bit for each row that is gone
     * @return the records that are not gone and lie in the range, with their size
     * @throws Damaged when a block does not match its checksum, or a row breaks a rule
     */
    ShardStore.Usage run(long[] gone, long low, long high) throws IOException {
        MemorySegment block = arena.allocate(BlockFormat.BLOCK, Long.BYTES);
        for (BlockFileType type : Segment.TYPES) {
            BlockFile file = segment.file(type);
            for (int i = 0; i < file.blocks(); i++) {
                file.read(i, block); // Also those that no row reads, such as the filler between vectors.
            }
        }
        long records = 0;
        long bytes = 0;
        long start = 0;
        long orderBefore = 0;
        byte[] keyBefore = new byte[Key.MAX_LENGTH];
        int keySizeBefore = 0;
        for (long row = 0; row < segment.rows(); row++) {
            require(reader.startOf(row) == start, row, "does not start where the one before it ends");
            RecordView record = reader.read(row, this::room);
            try {
                RecordCodec.check(record.entry(), 0, record.size());
            } catch (CorruptRecordException e) {
                throw new Damaged(segment.file(BlockFileType.RECORDS).path(), BlockFormat.HEADER + start,
                        e.getMessage(), e);
            }
            require(record.kind() == (segment.dimension() == 0 ? RecordCodec.KIND_EVENT : RecordCodec.KIND_PUT), row,
                    "has kind " + record.kind());
            require(record.order() == reader.order(row), row, "has another order than its record");
            require(Double.doubleToRawLongBits(record.magnitude())
                    == Double.doubleToRawLongBits(reader.magnitude(row)), row, "has another magnitude than its record");
            MemorySegment key = record.key();
            int byOrder = Long.compareUnsigned(orderBefore, record.order());
            require(row == 0 || byOrder < 0 || byOrder == 0
                            && Keys.compare(MemorySegment.ofArray(keyBefore), 0, keySizeBefore, key) < 0, row,
                    "is not after the row before it");
            orderBefore = record.order();
            keySizeBefore = (int) key.byteSize();
            MemorySegment.copy(key, 0, MemorySegment.ofArray(keyBefore), 0, keySizeBefore);
            start += SegmentLayout.partSize(record);
            if ((gone[(int) (row >>> 6)] >>> row & 1) == 0 && Long.compareUnsigned(record.order(), low) >= 0
                    && Long.compareUnsigned(record.order(), high) <= 0) {
                records++;
                bytes += record.size();
            }
        }
        require(start == segment.file(BlockFileType.RECORDS).contentSize(), segment.rows(), "should begin elsewhere");
        return new ShardStore.Usage(records, bytes);
    }

    private void require(boolean holds, long row, String what) throws Damaged {
        if (!holds) {
            throw new Damaged(segment.file(BlockFileType.KEYS).path(), BlockFormat.HEADER
                    + SegmentLayout.startAt(segment.rows(), row), "row " + row + " " + what);
        }
    }

    /** One record is there at a time, so all use the same memory. */
    private MemorySegment room(long size, long alignment) {
        if (memory.byteSize() < size) {
            memory = arena.allocate(Math.min(RecordCodec.MAX_ENTRY_SIZE, size * 2), Long.BYTES);
        }
        return memory.asSlice(0, size);
    }
}
