package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Reads the blocks of one file through the cache, for one user (DES-005, Memory). A block is held while its
 * bytes are used, and let go after. At most {@link #MOST_HOLDS} are held at a time.
 */
public final class BlockReader implements Blocks {

    /** So that one reader cannot keep the cache from the others. */
    public static final int MOST_HOLDS = 8;

    private final BlockCache cache;
    private final BlockCache.Table table;
    private final BlockFile file;
    private final Background background;
    private final long deadline;
    private final Semaphore holds = new Semaphore(MOST_HOLDS);

    /** @param deadline the {@link Background#nanoTime} until which it waits for memory */
    BlockReader(BlockCache cache, BlockCache.Table table, BlockFile file, Background background, long deadline) {
        this.cache = cache;
        this.table = table;
        this.file = file;
        this.background = background;
        this.deadline = deadline;
    }

    @Override
    public BlockFile file() {
        return file;
    }

    /**
     * Holds a block.
     *
     * @return its place, for {@link #memory} and {@link #release}
     * @throws Damaged when it is not what was written
     * @throws Overloaded when no memory became free before the deadline
     */
    @Override
    public int hold(int block) throws IOException {
        java.util.Objects.checkIndex(block, file.blocks());
        if (!holds.tryAcquire()) {
            waitForRelease();
        }
        boolean held = false;
        try {
            int place = cache.hold(table, file, block, deadline);
            held = true;
            return place;
        } finally {
            if (!held) {
                holds.release();
            }
        }
    }

    private void waitForRelease() throws Overloaded {
        try {
            if (!holds.tryAcquire(deadline - background.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new Overloaded("a reader held " + MOST_HOLDS + " blocks until the deadline");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Overloaded("the reader was interrupted while it waited for a block");
        }
    }

    /** The 64 KiB of a held block. After the end of a shorter last block come zeros. */
    @Override
    public MemorySegment memory(int place) {
        return cache.memory(place);
    }

    @Override
    public void release(int place) {
        cache.release(place);
        holds.release();
    }

    /** Reads up to 1 MiB of the next blocks in advance. */
    public void readAhead(int first, int count) {
        cache.readAhead(table, file, first, count);
    }
}
