package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * The last entries of one log, kept in memory for followers that are nearly up to date (DES-005, Keeping
 * the log). The oldest give way when the log's limit or the node's supply is reached. Safe for any number
 * of threads: readers get copies, so a piece can be used again at once.
 */
final class LogTail {

    /** Where the body of an entry lies in the stream of all bodies, which the pieces cut into parts. */
    private record Item(long term, int type, long start, int size) {
    }

    /** What an entry takes on the Java heap besides its body: its item, and its place in a ring half empty. */
    static final int ENTRY = 64;

    private final LogMemory memory;
    private final long limit;

    /** A ring: the entry at position {@code first + i} is at {@code (head + i) % items.length}. */
    private Item[] items = new Item[16];
    private int head;
    private int count;
    private long first;

    private final List<MemorySegment> pieces = new ArrayList<>();
    private long firstPiece;
    private long end;
    private boolean closed;

    LogTail(LogMemory memory, long limitBytes) {
        this.memory = memory;
        this.limit = limitBytes;
    }

    /** Adds the entry at the position after the last one. An entry that finds no room empties the tail. */
    synchronized void add(long position, LogEntry entry) {
        if (closed) {
            return;
        }
        if (count > 0 && position != first + count) {
            throw new IllegalArgumentException("position is " + position + ", must be " + (first + count));
        }
        int size = Math.toIntExact(entry.body().byteSize());
        while (used(pieces.size()) > limit || (firstPiece + pieces.size()) * LogMemory.PIECE - end < size) {
            MemorySegment piece = used(pieces.size() + 1) <= limit ? memory.take() : null;
            if (piece != null) {
                pieces.add(piece);
            } else if (count > 0) {
                dropFirst();
            } else {
                giveBackAll();
                return;
            }
        }
        if (count == 0) {
            first = position;
        }
        if (count == items.length) {
            Item[] larger = new Item[2 * count];
            for (int i = 0; i < count; i++) {
                larger[i] = item(i);
            }
            items = larger;
            head = 0;
        }
        items[(head + count) % items.length] = new Item(entry.term(), entry.type(), end, size);
        count++;
        for (long at = 0; at < size; ) {
            long place = (end + at) % LogMemory.PIECE;
            long length = Math.min(LogMemory.PIECE - place, size - at);
            MemorySegment.copy(entry.body(), at, piece(end + at), place, length);
            at += length;
        }
        end += size;
    }

    /**
     * Copies of the entries from {@code from} up to {@code last}, as many as {@code maxBytes} of bodies
     * allow and at least one; null when the first one is not here.
     */
    synchronized List<LogEntry> read(long from, long last, long maxBytes) {
        if (count == 0 || from < first || from >= first + count) {
            return null;
        }
        List<LogEntry> result = new ArrayList<>();
        long bytes = 0;
        for (long position = from; position <= Math.min(last, first + count - 1); position++) {
            Item item = item((int) (position - first));
            bytes += item.size();
            if (bytes > maxBytes && !result.isEmpty()) {
                break;
            }
            MemorySegment body = MemorySegment.ofArray(new byte[item.size()]);
            for (long at = 0; at < item.size(); ) {
                long place = (item.start() + at) % LogMemory.PIECE;
                long length = Math.min(LogMemory.PIECE - place, item.size() - at);
                MemorySegment.copy(piece(item.start() + at), place, body, at, length);
                at += length;
            }
            result.add(new LogEntry(item.term(), item.type(), body));
        }
        return result;
    }

    /** Drops the entries from this position on, because the log is cut there. */
    synchronized void cutFrom(long position) {
        while (count > 0 && first + count > position) {
            count--;
            int last = (head + count) % items.length;
            end = items[last].start();
            items[last] = null;
        }
    }

    /** Gives all memory back. Nothing is kept from then on. */
    synchronized void close() {
        closed = true;
        while (count > 0) {
            dropFirst();
        }
        giveBackAll();
    }

    /** The bytes that it takes with one more entry and this many pieces. */
    private long used(int pieces) {
        return (count + 1L) * ENTRY + (long) pieces * LogMemory.PIECE;
    }

    private Item item(int i) {
        return items[(head + i) % items.length];
    }

    private MemorySegment piece(long at) {
        return pieces.get((int) (at / LogMemory.PIECE - firstPiece));
    }

    private void dropFirst() {
        Item dropped = items[head];
        items[head] = null;
        head = (head + 1) % items.length;
        count--;
        first++;
        long start = dropped.start() + dropped.size();
        while (!pieces.isEmpty() && (firstPiece + 1) * LogMemory.PIECE <= start) {
            memory.giveBack(pieces.removeFirst());
            firstPiece++;
        }
    }

    private void giveBackAll() {
        pieces.forEach(memory::giveBack);
        pieces.clear();
        firstPiece = 0;
        end = 0;
    }
}
