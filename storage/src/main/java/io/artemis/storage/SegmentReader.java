package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.util.Objects;

/** Finds and reads rows of one segment, for one user who holds it. For one thread. */
final class SegmentReader {

    static final int ORDERS_PER_BLOCK = BlockFormat.BLOCK / Long.BYTES;

    /** After this many blocks that did not hold the place, the range is halved at each step. */
    private static final int MISSES_BEFORE_HALVING = 3;

    private final Segment segment;
    private final long rows;
    private final Blocks keys;
    private final Blocks records;
    private final Blocks vectors;
    /** Room for a header and a key. */
    private final MemorySegment scratch = MemorySegment.ofArray(new byte[RecordCodec.HEADER_SIZE + Key.MAX_LENGTH]);

    SegmentReader(Segment segment, long deadline) {
        this(segment, segment.reader(BlockFileType.KEYS, deadline), segment.reader(BlockFileType.RECORDS, deadline),
                segment.reader(BlockFileType.VECTORS, deadline));
    }

    /** With another way to the blocks of its files. */
    SegmentReader(Segment segment, Blocks keys, Blocks records, Blocks vectors) {
        this.segment = segment;
        this.rows = segment.rows();
        this.keys = keys;
        this.records = records;
        this.vectors = vectors;
    }

    long order(long row) throws IOException {
        Objects.checkIndex(row, rows);
        return keys.number(SegmentLayout.orderAt(row));
    }

    /**
     * The first row whose {@code order} is not below this one, or the number of rows. It estimates the place,
     * because hashes are evenly spread, and halves the range after three misses, which works for any values.
     */
    long firstFrom(long order) throws IOException {
        if (rows == 0 || Long.compareUnsigned(order, segment.firstOrder()) <= 0) {
            return 0;
        }
        if (Long.compareUnsigned(order, segment.lastOrder()) > 0) {
            return rows;
        }
        long low = 0; // The answer lies from here ...
        long high = rows; // ... to here.
        long lowOrder = segment.firstOrder();
        long highOrder = segment.lastOrder();
        for (int misses = 0; low < high; misses++) {
            long guess = misses < MISSES_BEFORE_HALVING
                    ? low + Math.min(high - low - 1, (long) ((high - low) * share(order, lowOrder, highOrder)))
                    : low + high >>> 1;
            long block = guess / ORDERS_PER_BLOCK;
            long from = Math.max(low, block * ORDERS_PER_BLOCK);
            long to = Math.min(high, (block + 1) * ORDERS_PER_BLOCK);
            int place = keys.hold((int) block);
            try {
                MemorySegment orders = keys.memory(place);
                long first = orders.get(RecordCodec.I64, from % ORDERS_PER_BLOCK * Long.BYTES);
                long last = orders.get(RecordCodec.I64, (to - 1) % ORDERS_PER_BLOCK * Long.BYTES);
                if (Long.compareUnsigned(last, order) < 0) {
                    low = to;
                    lowOrder = last;
                } else if (Long.compareUnsigned(first, order) >= 0) {
                    high = from;
                    highOrder = first;
                } else {
                    long below = from;
                    long notBelow = to - 1;
                    while (notBelow - below > 1) {
                        long middle = below + notBelow >>> 1;
                        if (Long.compareUnsigned(orders.get(RecordCodec.I64, middle % ORDERS_PER_BLOCK * Long.BYTES),
                                order) < 0) {
                            below = middle;
                        } else {
                            notBelow = middle;
                        }
                    }
                    return notBelow;
                }
            } finally {
                keys.release(place);
            }
        }
        return low;
    }

    /** The row after the last one whose {@code order} is at most this one. */
    long endOf(long order) throws IOException {
        return order == -1L ? rows : firstFrom(order + 1);
    }

    /** How far a value lies between two others, from 0 to 1. */
    private static double share(long order, long low, long high) {
        double all = asDouble(high - low);
        return all <= 0 ? 0 : Math.clamp(asDouble(order - low) / all, 0.0, 1.0);
    }

    private static double asDouble(long unsigned) {
        return (unsigned >>> 1) * 2.0 + (unsigned & 1);
    }

    /** The row with this key, or -1. */
    long find(long order, MemorySegment key) throws IOException {
        for (long row = firstFrom(order); row < rows && order(row) == order; row++) {
            RecordHeader header = header(row);
            int compared = Keys.compare(scratch, RecordCodec.HEADER_SIZE, header.keySize(), key);
            if (compared == 0) {
                return row;
            }
            if (compared > 0) {
                return -1;
            }
        }
        return -1;
    }

    /** Where a row lies in {@code records}, and the sizes that its header gives. */
    private record RecordHeader(long start, int keySize, long entrySize) {
    }

    /** Reads the header and the key of a row into {@link #scratch}. */
    private RecordHeader header(long row) throws IOException {
        Objects.checkIndex(row, rows);
        long start = keys.number(SegmentLayout.startAt(rows, row));
        long end = records.file().contentSize();
        if (start < 0 || start % Long.BYTES != 0 || start > end - RecordCodec.HEADER_SIZE) {
            throw new Damaged(keys.file().path(), BlockFormat.HEADER + SegmentLayout.startAt(rows, row),
                    "row " + row + " starts outside its file");
        }
        records.copy(start, scratch, 0, RecordCodec.HEADER_SIZE);
        int dimension = scratch.get(RecordCodec.U16, RecordCodec.OFFSET_DIMENSION) & 0xFFFF;
        int keySize = scratch.get(RecordCodec.U16, RecordCodec.OFFSET_KEY_SIZE) & 0xFFFF;
        long size = RecordCodec.entrySize(dimension, keySize,
                Integer.toUnsignedLong(scratch.get(RecordCodec.U32, RecordCodec.OFFSET_METADATA_SIZE)),
                Integer.toUnsignedLong(scratch.get(RecordCodec.U32, RecordCodec.OFFSET_PAYLOAD_SIZE)));
        if (dimension != segment.dimension() || keySize < 1 || keySize > Key.MAX_LENGTH
                || size > RecordCodec.MAX_ENTRY_SIZE || start + size - RecordCodec.up8(4L * dimension) > end) {
            throw new Damaged(records.file().path(), BlockFormat.HEADER + start, "row " + row
                    + " has sizes that do not fit");
        }
        records.copy(start + RecordCodec.HEADER_SIZE, scratch, RecordCodec.HEADER_SIZE, keySize);
        return new RecordHeader(start, keySize, size);
    }

    /** The size of the whole entry of a row, from {@code keys} alone: rows lie next to each other in {@code records}. */
    long sizeFromKeys(long row) throws IOException {
        Objects.checkIndex(row, rows);
        long start = keys.number(SegmentLayout.startAt(rows, row));
        long end = row + 1 < rows ? keys.number(SegmentLayout.startAt(rows, row + 1)) : records.file().contentSize();
        if (start < 0 || end <= start || end > records.file().contentSize()) {
            throw new Damaged(keys.file().path(), BlockFormat.HEADER + SegmentLayout.startAt(rows, row),
                    "row " + row + " has no place in its file");
        }
        return end - start + RecordCodec.up8(4L * segment.dimension());
    }

    /** The size of the entries from one row to before another, from {@code keys} alone. */
    long sizeOfRows(long first, long end) throws IOException {
        return startOf(end) - startOf(first) + (end - first) * RecordCodec.up8(4L * segment.dimension());
    }

    /** Where the part of a row begins in {@code records}, or the end of that file for the row after the last one. */
    long startOf(long row) throws IOException {
        return row < rows ? keys.number(SegmentLayout.startAt(rows, row)) : records.file().contentSize();
    }

    /** The size of the whole entry of a row (DES-013). */
    long size(long row) throws IOException {
        return header(row).entrySize();
    }

    /** A copy of the record of a row, in memory from the caller. */
    RecordView read(long row, SegmentAllocator memory) throws IOException {
        RecordHeader header = header(row);
        int dimension = segment.dimension();
        long vector = RecordCodec.up8(4L * dimension);
        MemorySegment entry = memory.allocate(header.entrySize(), Long.BYTES);
        records.copy(header.start(), entry, 0, RecordCodec.HEADER_SIZE);
        if (dimension > 0) {
            entry.set(RecordCodec.I64, RecordCodec.HEADER_SIZE + vector - Long.BYTES, 0); // The filler, if any.
            vectors.copy(SegmentLayout.vectorAt(dimension, row), entry, RecordCodec.HEADER_SIZE, 4L * dimension);
        }
        records.copy(header.start() + RecordCodec.HEADER_SIZE, entry, RecordCodec.HEADER_SIZE + vector,
                header.entrySize() - RecordCodec.HEADER_SIZE - vector);
        try {
            return RecordCodec.open(entry, 0, header.entrySize());
        } catch (CorruptRecordException e) {
            throw new Damaged(records.file().path(), BlockFormat.HEADER + header.start(), e.getMessage(), e);
        }
    }

    /** The magnitude of the vector of a row. */
    double magnitude(long row) throws IOException {
        Objects.checkIndex(row, rows);
        return Double.longBitsToDouble(vectors.number(SegmentLayout.magnitudeAt(segment.dimension(), rows, row)));
    }
}
