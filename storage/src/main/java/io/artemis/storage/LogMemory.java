package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayDeque;

/**
 * The supply of memory for the last log entries of all shards on a node (DES-005, Memory). It takes its
 * memory off the Java heap when it is first needed, and never gives it back to the machine. Safe for any
 * number of threads.
 */
final class LogMemory {

    /** The size of one piece. A shard with few writes holds one. */
    static final int PIECE = 64 << 10;

    private final Arena arena;
    private final long most;
    private final GroupMemory groups = new GroupMemory();
    private final ArrayDeque<MemorySegment> free = new ArrayDeque<>();
    private long made;
    /** The bytes that shards hold now. Changes under the lock, and is read without it. */
    private volatile long used;

    /** @param limitBytes the most that all shards together may hold */
    LogMemory(Arena arena, long limitBytes) {
        this.arena = arena;
        this.most = limitBytes / PIECE;
    }

    /** Where groups are built before they are written. */
    GroupMemory groups() {
        return groups;
    }

    /** A piece, or null when all are in use. Its content is left from its last use. */
    synchronized MemorySegment take() {
        MemorySegment piece;
        if (!free.isEmpty()) {
            piece = free.pop();
        } else if (made == most) {
            return null;
        } else {
            piece = arena.allocate(PIECE, Long.BYTES);
            made++;
        }
        used += PIECE;
        return piece;
    }

    synchronized void giveBack(MemorySegment piece) {
        free.push(piece);
        used -= PIECE;
    }

    /** The bytes that shards hold now. */
    long usedBytes() {
        return used;
    }
}
