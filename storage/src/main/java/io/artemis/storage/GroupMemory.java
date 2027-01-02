package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Memory in which the logs of a node build their groups. A large group in new memory costs more time for that memory
 * than for its checksums, so a few pieces are used again. A group takes memory of its own when it is small, when it is
 * too large for a piece, or when no piece is free. Safe for several threads.
 */
final class GroupMemory {

    /** How many logs can use a piece at the same time. */
    static final int PIECES = 4;
    /** Room for a group of 1 MiB and its copy with tags. */
    static final long PIECE = 3L << 20;
    /** From this size on a group uses a piece. New memory for less than this is quick. */
    static final long LARGE = 128 << 10;

    private final AtomicReferenceArray<MemorySegment> free = new AtomicReferenceArray<>(PIECES);
    private final AtomicInteger made = new AtomicInteger();

    /** Memory for one group, all zeros, until it is closed. For one thread. */
    final class Lease implements SegmentAllocator, AutoCloseable {

        private final MemorySegment piece;
        private final SegmentAllocator parts;
        private Arena own;

        private Lease(MemorySegment piece) {
            this.piece = piece;
            this.parts = piece == null ? null : SegmentAllocator.slicingAllocator(piece);
        }

        @Override
        public MemorySegment allocate(long byteSize, long byteAlignment) {
            if (parts != null) {
                try {
                    return parts.allocate(byteSize, byteAlignment).fill((byte) 0); // The last group is still in it.
                } catch (IndexOutOfBoundsException e) {
                    // The group is larger than usual.
                }
            }
            if (own == null) {
                own = Arena.ofConfined();
            }
            return own.allocate(byteSize, byteAlignment);
        }

        @Override
        public void close() {
            if (own != null) {
                own.close();
            }
            if (piece != null) {
                giveBack(piece);
            }
        }
    }

    /** @param bytes the size of the group */
    Lease take(long bytes) {
        if (bytes < LARGE) {
            return new Lease(null);
        }
        for (int i = 0; i < PIECES; i++) {
            MemorySegment piece = free.getAndSet(i, null);
            if (piece != null) {
                return new Lease(piece);
            }
        }
        if (made.get() < PIECES && made.getAndIncrement() < PIECES) {
            try {
                return new Lease(Arena.ofAuto().allocate(PIECE, Long.BYTES));
            } catch (OutOfMemoryError e) {
                made.decrementAndGet(); // The group may still find what it needs.
            }
        }
        return new Lease(null);
    }

    private void giveBack(MemorySegment piece) {
        for (int i = 0; i < PIECES; i++) {
            if (free.compareAndSet(i, null, piece)) {
                return;
            }
        }
    }
}
