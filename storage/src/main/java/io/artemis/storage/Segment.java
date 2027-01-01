package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/**
 * One segment on disk: its three files, open and checked but for their blocks. The files stay open until the
 * last user lets the segment go. Safe for any number of threads.
 */
final class Segment extends Counted {

    /** The files of every segment, in the order of their numbers. */
    static final List<BlockFileType> TYPES = List.of(BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS);

    private final BlockCache cache;
    private final Background background;
    private final int dimension;
    private final long rows;
    private final BlockFile[] files = new BlockFile[3];
    private final BlockCache.Table[] tables = new BlockCache.Table[3];
    private long firstOrder;
    private long lastOrder;
    private volatile Runnable afterwards = () -> {
    };

    private Segment(BlockCache cache, Background background, int dimension, BlockFile[] opened,
                    BlockCache.Table[] added) {
        this.cache = cache;
        this.background = background;
        this.dimension = dimension;
        this.rows = opened[0].contentSize() / (2 * Long.BYTES);
        for (int i = 0; i < files.length; i++) {
            files[i] = opened[i];
            tables[i] = added[i];
        }
    }

    /**
     * Opens the files in a directory, and checks that they fit each other.
     *
     * @param dimension the dimension of the shard, 0 for a shard of events
     * @param deadline until when to wait for memory
     * @throws Damaged when a file is missing or not what was written
     * @throws UnknownFormat when an intact file has another version
     */
    static Segment open(Disk disk, Background background, BlockCache cache, Path directory, int dimension,
                        long deadline) throws IOException {
        BlockFile[] opened = new BlockFile[TYPES.size()];
        BlockCache.Table[] added = new BlockCache.Table[opened.length];
        Segment segment = null;
        try {
            for (int i = 0; i < opened.length; i++) {
                BlockFileType type = TYPES.get(i);
                opened[i] = BlockFile.open(disk, background, directory.resolve(type.fileName()), type);
            }
            long keySize = opened[0].contentSize();
            if (keySize % (2 * Long.BYTES) != 0) {
                throw new Damaged(opened[0].path(), 40, "its size fits no number of rows");
            }
            long rows = keySize / (2 * Long.BYTES);
            if (opened[2].contentSize() != SegmentLayout.magnitudeAt(dimension, rows, rows)) {
                throw new Damaged(opened[2].path(), 40, "its size does not fit " + rows + " rows of " + dimension
                        + " dimensions");
            }
            for (int i = 0; i < opened.length; i++) {
                added[i] = cache.add(opened[i]);
            }
            segment = new Segment(cache, background, dimension, opened, added);
            segment.readEnds(deadline);
            return segment;
        } catch (IOException | RuntimeException | Error e) {
            if (segment != null) {
                segment.release();
            } else {
                for (BlockCache.Table table : added) {
                    if (table != null) {
                        cache.remove(table);
                    }
                }
                closeAll(opened);
            }
            throw e;
        }
    }

    private void readEnds(long deadline) throws IOException {
        if (rows > 0) {
            BlockReader keys = reader(BlockFileType.KEYS, deadline);
            firstOrder = keys.number(SegmentLayout.orderAt(0));
            lastOrder = keys.number(SegmentLayout.orderAt(rows - 1));
        }
    }

    long rows() {
        return rows;
    }

    int dimension() {
        return dimension;
    }

    long firstOrder() {
        return firstOrder;
    }

    long lastOrder() {
        return lastOrder;
    }

    /** One of its files. */
    BlockFile file(BlockFileType type) {
        return files[type.ordinal()];
    }

    /** A reader of one file, for one user who holds the segment. */
    BlockReader reader(BlockFileType type, long deadline) {
        return new BlockReader(cache, tables[type.ordinal()], files[type.ordinal()], background, deadline);
    }

    /** Tells this of damage that anybody meets in its files from now on. */
    void tellOfDamage(Consumer<Damaged> listener) {
        for (BlockFile file : files) {
            file.tellOfDamage(listener);
        }
    }

    /** What to do once the last user is done and the files are closed. The caller holds the segment. */
    void afterUse(Runnable task) {
        afterwards = task;
    }

    @Override
    void end() {
        for (BlockCache.Table table : tables) {
            cache.remove(table);
        }
        closeAll(files);
        afterwards.run();
    }

    private static void closeAll(BlockFile[] files) {
        for (BlockFile file : files) {
            try {
                if (file != null) {
                    file.close();
                }
            } catch (IOException e) {
                // It was only read, so nothing is lost.
            }
        }
    }
}
