package io.artemis.storage;

import java.util.Arrays;

/**
 * Marks that a segment took over from the segments it replaced: rows that are gone, and since when. The manifest
 * does not have them yet, and they stand in the memtables under the old row numbers (DES-005, Compaction step 3).
 * It never changes.
 */
final class RowMarks {

    static final RowMarks NONE = new RowMarks(new int[0], new long[0]);

    private final int[] rows;
    private final long[] positions;

    private RowMarks(int[] rows, long[] positions) {
        this.rows = rows;
        this.positions = positions;
    }

    /** The position since when a row is gone, or 0 when nothing here says so. */
    long gone(long row) {
        int at = rows.length == 0 ? -1 : Arrays.binarySearch(rows, (int) row);
        return at < 0 ? 0 : positions[at];
    }

    int count() {
        return rows.length;
    }

    interface User {
        void use(int row, long position);
    }

    void each(User user) {
        for (int i = 0; i < rows.length; i++) {
            user.use(rows[i], positions[i]);
        }
    }

    /** Only the marks after a position. Those up to it are in the manifest. */
    RowMarks after(long position) {
        Builder kept = new Builder();
        each((row, since) -> {
            if (since > position) {
                kept.add(row, since);
            }
        });
        return kept.count == rows.length ? this : kept.build();
    }

    /** These marks and some more, on other rows. */
    RowMarks and(RowMarks more) {
        if (more.rows.length == 0) {
            return this;
        }
        int[] bothRows = new int[rows.length + more.rows.length];
        long[] bothPositions = new long[bothRows.length];
        for (int at = 0, a = 0, b = 0; at < bothRows.length; at++) {
            boolean first = b == more.rows.length || a < rows.length && rows[a] < more.rows[b];
            bothRows[at] = first ? rows[a] : more.rows[b];
            bothPositions[at] = first ? positions[a++] : more.positions[b++];
        }
        return new RowMarks(bothRows, bothPositions);
    }

    /** Collects marks in any order, each row at most once. */
    static final class Builder {

        private long[] rows = new long[16];
        private long[] positions = new long[16];
        private int count;

        void add(int row, long position) {
            if (count == rows.length) {
                rows = Arrays.copyOf(rows, count * 2);
                positions = Arrays.copyOf(positions, count * 2);
            }
            rows[count] = (long) row << 32 | count;
            positions[count++] = position;
        }

        RowMarks build() {
            if (count == 0) {
                return NONE;
            }
            long[] sorted = Arrays.copyOf(rows, count);
            Arrays.sort(sorted);
            int[] byRow = new int[count];
            long[] since = new long[count];
            for (int i = 0; i < count; i++) {
                byRow[i] = (int) (sorted[i] >>> 32);
                since[i] = positions[(int) sorted[i]];
            }
            return new RowMarks(byRow, since);
        }
    }
}
