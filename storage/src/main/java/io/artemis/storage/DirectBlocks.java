package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Reads the blocks of one file past the cache, so that work in the background pushes out nothing that searches
 * need (DES-005, Compaction). Every block is checked. It keeps the last two, because {@code keys} is read at two
 * places in turn. For one thread, which holds one block at a time.
 */
final class DirectBlocks implements Blocks {

    private final BlockFile file;
    private final MemorySegment[] memory = new MemorySegment[2];
    private final int[] blocks = {-1, -1};
    private int last;

    DirectBlocks(BlockFile file, Arena arena) {
        this.file = file;
        for (int i = 0; i < memory.length; i++) {
            memory[i] = arena.allocate(BlockFormat.BLOCK, Long.BYTES);
        }
    }

    @Override
    public BlockFile file() {
        return file;
    }

    @Override
    public int hold(int block) throws IOException {
        java.util.Objects.checkIndex(block, file.blocks());
        if (blocks[last] != block) {
            last = 1 - last;
            if (blocks[last] != block) {
                blocks[last] = -1; // Until the read is done.
                file.read(block, memory[last]);
                blocks[last] = block;
            }
        }
        return last;
    }

    @Override
    public MemorySegment memory(int place) {
        return memory[place];
    }

    @Override
    public void release(int place) {
        // It stays until another block takes its memory.
    }
}
