package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;

/**
 * The records of the newest entries of a shard, in a skip list off the Java heap (DES-005, Records in memory).
 * They are sorted by {@code order} as an unsigned number, then by key, and the newest record of a key first.
 *
 * <p>One thread writes. Any number of threads read without a lock, each while it holds the memtable. A record
 * is written completely before a link leads to it, so readers never see a part of one.
 *
 * <p>A record is named by a <em>place</em>, a number above 0 that stays valid while the memtable is held.
 */
final class Memtable extends Counted {

    private static final Logger LOG = LoggerFactory.getLogger(Memtable.class);

    /** Closed for writing at this many pieces, 64 MiB (ADR-003). */
    static final int MOST_PIECES = 32;

    /** Enough for the smallest records, with one in four on each next level. */
    private static final int LEVELS = 12;

    private static final int PIECE_BITS = Integer.numberOfTrailingZeros(MemtableMemory.PIECE);
    private static final int IN_PIECE = MemtableMemory.PIECE - 1;

    // A place is where the entry of DES-013 starts. Before it lie, from the entry downwards:
    private static final int GONE = -8;
    private static final int START = -16;
    private static final int SIZE = -20;
    private static final int LINKS = -24;

    /** The vector starts 32 bytes into the entry, and at a multiple of 64. */
    private static final int ALIGNMENT = 64;

    private static final VarHandle LINK = ValueLayout.JAVA_INT.varHandle();
    private static final VarHandle POSITION = ValueLayout.JAVA_LONG.varHandle();

    /** Whether one more record fits. */
    enum Room {
        YES,
        /** The memtable has its 64 MiB. It is flushed, and a new one takes its place. */
        FULL,
        /** The supply of the node has no piece left. The writer waits for a flush. */
        NO_MEMORY
    }

    private final MemtableMemory memory;
    private final long name;
    private final MemorySegment[] pieces = new MemorySegment[MOST_PIECES];
    private volatile int pieceCount;

    // Only the writer uses these.
    private int used;
    private long random = 0x9E3779B97F4A7C15L;
    private final int[] before = new int[LEVELS];

    private volatile int count;

    Memtable(MemtableMemory memory) {
        this.memory = memory;
        this.name = memory.nextName();
    }

    /** The records in it, also those that are gone. */
    int count() {
        return count;
    }

    /** The memory it holds. */
    long usedBytes() {
        return (long) pieceCount * MemtableMemory.PIECE;
    }

    // ---- Writing, by one thread ----

    /** Makes sure that an entry of this size fits, so the next {@link #add} of it cannot fail. */
    Room room(long size) {
        if (pieceCount > 0 && placeFor(used, LEVELS) + size <= MemtableMemory.PIECE) {
            return Room.YES;
        }
        if (pieceCount == MOST_PIECES) {
            return Room.FULL;
        }
        MemorySegment piece = memory.take(name);
        if (piece == null) {
            return Room.NO_MEMORY;
        }
        used = MemtableMemory.NAME_ROOM;
        if (pieceCount == 0) {
            for (int level = 0; level < LEVELS; level++) {
                piece.set(ValueLayout.JAVA_INT, headLink(level), 0);
            }
            used += LEVELS * Integer.BYTES;
        }
        pieces[pieceCount] = piece;
        pieceCount = pieceCount + 1;
        return Room.YES;
    }

    private static long headLink(int level) {
        return MemtableMemory.NAME_ROOM + (long) level * Integer.BYTES;
    }

    /** Where in a piece the next entry starts, after its links and numbers. */
    private static int placeFor(int used, int height) {
        int least = used - LINKS + height * Integer.BYTES;
        return (least - RecordCodec.HEADER_SIZE + ALIGNMENT - 1 & -ALIGNMENT) + RecordCodec.HEADER_SIZE;
    }

    /**
     * Adds the record of an entry, copied from anywhere. {@link #room} must have said yes for its size.
     *
     * @param position the position of the entry in the log, from which on the record is there
     * @return the place of the record
     */
    int add(RecordView record, long position) {
        MemorySegment entry = record.entry();
        int height = height();
        int start = placeFor(used, height);
        int size = Math.toIntExact(entry.byteSize());
        if (pieceCount == 0 || start + size > MemtableMemory.PIECE) {
            throw new IllegalStateException("no room was made for an entry of " + size + " bytes");
        }
        MemorySegment piece = pieces[pieceCount - 1];
        MemorySegment.copy(entry, 0, piece, start, size);
        piece.set(ValueLayout.JAVA_LONG, start + GONE, 0L);
        piece.set(ValueLayout.JAVA_LONG, start + START, position);
        piece.set(ValueLayout.JAVA_INT, start + SIZE, size);
        used = start + size;

        int place = pieceCount - 1 << PIECE_BITS | start;
        search(record.order(), record.key(), before);
        for (int level = 0; level < height; level++) {
            piece.set(ValueLayout.JAVA_INT, start + LINKS - (long) level * Integer.BYTES, link(before[level], level));
        }
        for (int level = 0; level < height; level++) {
            setLink(before[level], level, place);
        }
        count = count + 1;
        return place;
    }

    /** Says that a record is gone from this position on. Readers of earlier positions still see it. */
    void markGone(int place, long position) {
        POSITION.setRelease(piece(place), (long) (place & IN_PIECE) + GONE, position);
    }

    private int height() {
        random ^= random << 13;
        random ^= random >>> 7;
        random ^= random << 17;
        return Math.min(LEVELS, 1 + Long.numberOfTrailingZeros(random) / 2);
    }

    // ---- Reading ----

    /** The newest record of this key, or 0. */
    int find(long order, MemorySegment key) {
        int place = search(order, key, null);
        return place != 0 && compare(place, order, key) == 0 ? place : 0;
    }

    /** The first record whose {@code order} is not below this one, or 0. */
    int firstFrom(long order) {
        return search(order, MemorySegment.NULL, null);
    }

    /** The first record of all, or 0. */
    int first() {
        return pieceCount == 0 ? 0 : link(0, 0);
    }

    /** The record after this one, or 0. */
    int next(int place) {
        return link(place, 0);
    }

    /** The position from which on a record is there. */
    long start(int place) {
        return piece(place).get(ValueLayout.JAVA_LONG, (long) (place & IN_PIECE) + START);
    }

    /** The position from which on it is gone, or 0 while it is not. */
    long gone(int place) {
        return (long) POSITION.getAcquire(piece(place), (long) (place & IN_PIECE) + GONE);
    }

    /** Whether a reader at this position sees the record. */
    boolean isVisible(int place, long position) {
        if (start(place) > position) {
            return false;
        }
        long gone = gone(place);
        return gone == 0 || gone > position;
    }

    RecordView record(int place) {
        MemorySegment piece = piece(place);
        int start = place & IN_PIECE;
        try {
            return RecordCodec.open(piece, start, piece.get(ValueLayout.JAVA_INT, (long) start + SIZE));
        } catch (CorruptRecordException e) {
            throw new IllegalStateException("a record in memory does not follow the format", e);
        }
    }

    /**
     * The first record that is not before this order and key, or 0.
     *
     * @param last gets the last record before it on each level, or is null
     */
    private int search(long order, MemorySegment key, int[] last) {
        if (pieceCount == 0) {
            return 0;
        }
        int from = 0;
        int next = 0;
        for (int level = LEVELS - 1; level >= 0; level--) {
            next = link(from, level);
            while (next != 0 && compare(next, order, key) < 0) {
                from = next;
                next = link(from, level);
            }
            if (last != null) {
                last[level] = from;
            }
        }
        return next;
    }

    private int compare(int place, long order, MemorySegment key) {
        MemorySegment piece = piece(place);
        long start = place & IN_PIECE;
        int byOrder = Long.compareUnsigned(piece.get(RecordCodec.I64, start + RecordCodec.OFFSET_ORDER), order);
        if (byOrder != 0) {
            return byOrder;
        }
        int keySize = piece.get(RecordCodec.U16, start + RecordCodec.OFFSET_KEY_SIZE) & 0xFFFF;
        int dimension = piece.get(RecordCodec.U16, start + RecordCodec.OFFSET_DIMENSION) & 0xFFFF;
        long keyAt = start + RecordCodec.HEADER_SIZE + RecordCodec.up8(4L * dimension);
        return Keys.compare(piece, keyAt, keySize, key);
    }

    /** The link of a record on one level; place 0 stands for the start of the list. */
    private int link(int place, int level) {
        return (int) LINK.getAcquire(piece(place), linkAt(place, level));
    }

    private void setLink(int place, int level, int to) {
        LINK.setRelease(piece(place), linkAt(place, level), to);
    }

    private static long linkAt(int place, int level) {
        return place == 0 ? headLink(level) : (long) (place & IN_PIECE) + LINKS - (long) level * Integer.BYTES;
    }

    /** The piece of a place. It must still have the name of this memtable (ADR-004). */
    private MemorySegment piece(int place) {
        MemorySegment piece = pieces[place >>> PIECE_BITS];
        if (piece == null || piece.get(ValueLayout.JAVA_LONG, 0) != name) {
            IllegalStateException error = new IllegalStateException(
                    "a memtable was read after its memory was given to another one");
            LOG.error("Internal error: {}", error.getMessage(), error);
            throw error;
        }
        return piece;
    }

    @Override
    void end() {
        for (int i = 0; i < pieceCount; i++) {
            memory.giveBack(pieces[i]);
        }
    }
}
