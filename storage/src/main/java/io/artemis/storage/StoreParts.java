package io.artemis.storage;

import java.util.List;

/**
 * The memtables and segments of a shard between two changes, and its range. It never changes, and it keeps
 * what it names until its last user is done, so a view that holds it needs nothing else.
 */
final class StoreParts extends Counted {

    /**
     * One segment as the manifest describes it.
     *
     * @param gone the bits of the manifest; later marks are in the memtables
     * @param moved later marks that it took over from the segments it replaced
     * @param firstRow the first row inside the range of the shard
     * @param endRow the row after the last one inside it
     */
    record Part(long number, Segment segment, List<Manifest.File> files, long[] gone, RowMarks moved, long firstRow,
                long endRow) {

        Part withGone(long[] bits, RowMarks later) {
            return new Part(number, segment, files, bits, later, firstRow, endRow);
        }

        Part withRange(long first, long end) {
            return new Part(number, segment, files, gone, moved, first, end);
        }

        long diskBytes() {
            return files.stream().mapToLong(Manifest.File::size).sum();
        }
    }

    /** The newest first. Entries are written to the first one. There are one or two. */
    final List<Memtable> memtables;
    final List<Part> segments;
    final long low;
    final long high;

    /** The caller holds everything it names here while this runs. */
    StoreParts(List<Memtable> memtables, List<Part> segments, long low, long high) {
        this.memtables = List.copyOf(memtables);
        this.segments = List.copyOf(segments);
        this.low = low;
        this.high = high;
        for (Memtable memtable : memtables) {
            keep(memtable);
        }
        for (Part part : segments) {
            keep(part.segment());
        }
    }

    private static void keep(Counted thing) {
        if (!thing.hold()) {
            throw new IllegalStateException("a part of a store has ended already");
        }
    }

    boolean isInRange(long order) {
        return Long.compareUnsigned(order, low) >= 0 && Long.compareUnsigned(order, high) <= 0;
    }

    /** The position since when a row is gone: 1 for one that the manifest names, 0 while it is not gone. */
    long gone(Part part, long row) {
        if ((part.gone()[(int) (row >>> 6)] >>> row & 1) != 0) {
            return 1; // Before every view that has these bits.
        }
        long before = part.moved().gone(row);
        if (before != 0) {
            return before;
        }
        for (Memtable memtable : memtables) {
            long position = memtable.goneRow(part.number(), (int) row);
            if (position != 0) {
                return position;
            }
        }
        return 0;
    }

    boolean isVisible(Part part, long row, long position) {
        if (row < part.firstRow() || row >= part.endRow()) {
            return false;
        }
        long gone = gone(part, row);
        return gone == 0 || gone > position;
    }

    @Override
    void end() {
        memtables.forEach(Counted::release);
        segments.forEach(part -> part.segment().release());
    }
}
