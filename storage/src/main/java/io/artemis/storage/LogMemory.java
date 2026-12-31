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
    private final ArrayDeque<MemorySegment> free = new ArrayDeque<>();
    private long made;

    /** @param limitBytes the most that all shards together may hold */
    LogMemory(Arena arena, long limitBytes) {
        this.arena = arena;
        this.most = limitBytes / PIECE;
    }

    /** A piece, or null when all are in use. Its content is left from its last use. */
    synchronized MemorySegment take() {
        if (!free.isEmpty()) {
            return free.pop();
        }
        if (made == most) {
            return null;
        }
        made++;
        return arena.allocate(PIECE, Long.BYTES);
    }

    synchronized void giveBack(MemorySegment piece) {
        free.push(piece);
    }

    /** The bytes that shards hold now. */
    synchronized long usedBytes() {
        return (made - free.size()) * PIECE;
    }
}
