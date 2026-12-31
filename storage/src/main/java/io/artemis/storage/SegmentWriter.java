package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;

/**
 * Writes the three files of one segment (DES-005, Block files). Rows come sorted by {@code order}, then key.
 * Closing before {@link #finish} deletes what it wrote. For one thread, the one that made it.
 */
final class SegmentWriter implements AutoCloseable {

    /** What of the starts and of the magnitudes stays in memory: 1 MiB each, for 131,072 rows. */
    private static final int SPOOL = 1 << 20;

    private final Disk disk;
    private final Path directory;
    private final int dimension;
    private final Arena arena = Arena.ofConfined();
    private final MemorySegment lastKey = arena.allocate(Key.MAX_LENGTH);
    private BlockFileWriter keys;
    private BlockFileWriter records;
    private BlockFileWriter vectors;
    private final SpooledNumbers starts;
    private final SpooledNumbers magnitudes;
    private long rows;
    private long lastOrder;
    private long lastKeySize;
    private boolean finished;
    /** Whether something was thrown in the middle of a row or of {@link #finish}, so the files do not fit. */
    private boolean failed;

    /**
     * @param directory the directory of the segment, which exists and is empty
     * @param dimension the dimension of every vector, 0 for a shard of events
     */
    SegmentWriter(Disk disk, Path directory, int dimension) throws IOException {
        this(disk, directory, dimension, SPOOL);
    }

    /** With another size for the numbers in memory, for tests. */
    SegmentWriter(Disk disk, Path directory, int dimension, int spool) throws IOException {
        this.disk = disk;
        this.directory = directory;
        this.dimension = dimension;
        this.starts = new SpooledNumbers(disk, directory.resolve("starts" + LogFormat.UNFINISHED), spool);
        this.magnitudes = new SpooledNumbers(disk, directory.resolve("magnitudes" + LogFormat.UNFINISHED), spool);
        try {
            keys = writer(BlockFileType.KEYS);
            records = writer(BlockFileType.RECORDS);
            vectors = writer(BlockFileType.VECTORS);
        } catch (IOException | RuntimeException e) {
            try {
                close();
            } catch (IOException second) {
                e.addSuppressed(second);
            }
            throw e;
        }
    }

    private BlockFileWriter writer(BlockFileType type) throws IOException {
        return new BlockFileWriter(disk, directory.resolve(type.fileName()), type, FileId.random());
    }

    long rows() {
        return rows;
    }

    /** Adds the next row. */
    void add(RecordView record) throws IOException {
        checkOpen();
        if (record.dimension() != dimension) {
            throw new IllegalArgumentException("the record has " + record.dimension() + " dimensions, the segment has "
                    + dimension);
        }
        MemorySegment key = record.key();
        if (rows > 0) {
            int order = Long.compareUnsigned(lastOrder, record.order());
            if (order > 0 || order == 0 && Keys.compare(lastKey, 0, lastKeySize, key) >= 0) {
                throw new IllegalArgumentException("row " + rows + " is not after the row before it");
            }
        }
        failed = true; // Until all parts of the row are in.
        MemorySegment.copy(key, 0, lastKey, 0, key.byteSize());
        lastKeySize = key.byteSize();
        lastOrder = record.order();

        keys.append(record.order());
        starts.add(records.position());
        MemorySegment entry = record.entry();
        records.append(entry.asSlice(0, RecordCodec.HEADER_SIZE));
        records.append(entry.asSlice(RecordCodec.HEADER_SIZE + RecordCodec.up8(4L * dimension)));
        if (dimension > 0) {
            if (rows % SegmentLayout.vectorsPerBlock(dimension) == 0) {
                vectors.padTo(BlockFormat.BLOCK);
            }
            vectors.append(record.vector());
        }
        magnitudes.add(Double.doubleToRawLongBits(record.magnitude()));
        rows++;
        failed = false;
    }

    private void checkOpen() {
        if (failed || finished) {
            throw new IllegalStateException("the segment in " + directory + " takes no more rows");
        }
    }

    /** Completes the files. When it returns, they and their names survive a power loss. */
    void finish() throws IOException {
        checkOpen();
        failed = true; // Until all is synced.
        starts.appendTo(keys);
        vectors.padTo(Long.BYTES);
        magnitudes.appendTo(vectors);
        keys.finish();
        records.finish();
        vectors.finish();
        disk.syncDirectory(directory);
        failed = false;
        finished = true;
    }

    @Override
    public void close() throws IOException {
        IOException first = null;
        for (AutoCloseable part : new AutoCloseable[]{keys, records, vectors, starts, magnitudes}) {
            try {
                if (part != null) {
                    part.close();
                }
            } catch (IOException e) {
                first = keepFirst(first, e);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        if (arena.scope().isAlive()) {
            arena.close();
        }
        if (!finished) {
            for (BlockFileType type : new BlockFileType[]{BlockFileType.KEYS, BlockFileType.RECORDS,
                    BlockFileType.VECTORS}) {
                try {
                    Path file = directory.resolve(type.fileName());
                    if (disk.exists(file)) {
                        disk.delete(file);
                    }
                } catch (IOException e) {
                    first = keepFirst(first, e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private static IOException keepFirst(IOException first, IOException next) {
        if (first == null) {
            return next;
        }
        first.addSuppressed(next);
        return first;
    }
}
