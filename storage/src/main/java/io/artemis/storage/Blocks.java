package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;

/** The blocks of one file for one reader: through the cache ({@link BlockReader}), or past it ({@link DirectBlocks}). */
interface Blocks {

    BlockFile file();

    /** Makes a block readable until its {@link #release}, and gives its place for {@link #memory}. */
    int hold(int block) throws IOException;

    MemorySegment memory(int place);

    void release(int place);

    /** The number at a place of the content that is a multiple of 8, so it never crosses a block. */
    default long number(long at) throws IOException {
        int place = hold((int) (at / BlockFormat.BLOCK));
        try {
            return memory(place).get(RecordCodec.I64, at % BlockFormat.BLOCK);
        } finally {
            release(place);
        }
    }

    /** Copies content, across blocks when needed. */
    default void copy(long at, MemorySegment target, long offset, long length) throws IOException {
        for (long done = 0; done < length; ) {
            long inBlock = (at + done) % BlockFormat.BLOCK;
            long part = Math.min(BlockFormat.BLOCK - inBlock, length - done);
            int place = hold((int) ((at + done) / BlockFormat.BLOCK));
            try {
                MemorySegment.copy(memory(place), inBlock, target, offset + done, part);
            } finally {
                release(place);
            }
            done += part;
        }
    }
}
