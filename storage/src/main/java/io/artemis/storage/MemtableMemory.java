package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayDeque;

/**
 * The supply of memory for the memtables of a node (DES-005, Records in memory). It takes memory off the Java
 * heap in steps when it is first needed, and never gives it back to the machine. Safe for any number of threads.
 *
 * <p>The first 8 bytes of a piece name the memtable that has it, 0 when none does.
 */
final class MemtableMemory {

    static final int PIECE = 2 << 20;

    /** The bytes at the start of a piece that belong to the supply. */
    static final int NAME_ROOM = 64;

    private static final int PIECES_PER_STEP = 32;

    private final Arena arena;
    private final int most;
    private final ArrayDeque<MemorySegment> free = new ArrayDeque<>();
    private int made;
    /** The bytes that memtables hold now. Changes under the lock, and is read without it. */
    private volatile long used;
    private long lastName;

    /** @param limitBytes the most that all memtables together may hold */
    MemtableMemory(Arena arena, long limitBytes) {
        this.arena = arena;
        this.most = Math.toIntExact(limitBytes / PIECE);
    }

    /** A name for a new memtable, which no other one had. */
    synchronized long nextName() {
        return ++lastName;
    }

    /** A piece that has this name, or null when all are in use or the machine has no more memory. The rest of it is left from its last use. */
    synchronized MemorySegment take(long name) {
        if (free.isEmpty()) {
            int step = Math.min(PIECES_PER_STEP, most - made);
            if (step == 0) {
                return null;
            }
            MemorySegment more;
            try {
                more = arena.allocate((long) step * PIECE, 4096);
            } catch (OutOfMemoryError e) {
                return null; // The machine has none now. The writer waits for a flush, as when all are in use.
            }
            for (int i = 0; i < step; i++) {
                free.add(more.asSlice((long) i * PIECE, PIECE));
            }
            made += step;
        }
        MemorySegment piece = free.pop();
        piece.set(ValueLayout.JAVA_LONG, 0, name);
        used += PIECE;
        return piece;
    }

    synchronized void giveBack(MemorySegment piece) {
        piece.set(ValueLayout.JAVA_LONG, 0, 0);
        free.push(piece);
        used -= PIECE;
    }

    /** The bytes that memtables hold now. */
    long usedBytes() {
        return used;
    }

    /** The most bytes that memtables may hold. */
    long limitBytes() {
        return (long) most * PIECE;
    }
}
