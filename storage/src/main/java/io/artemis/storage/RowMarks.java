package io.artemis.storage;

import java.util.Arrays;

/**
 * Marks that a segment took over from the segments it replaced: rows that are gone, and since when. The manifest
 * does not have them yet, and they stand in the memtables under the old row numbers (DES-005, Compaction step 3).
 * It never changes.
 */
final class RowMarks {

    static final RowMarks NONE = new RowMarks(new int[0], new long[0], null);

    private final int[] rows;
    private final long[] positions;
    /** Marks on other rows, or null. */
    private final RowMarks more;

    private RowMarks(int[] rows, long[] positions, RowMarks more) {
        this.rows = rows;
        this.positions = positions;
        this.more = more;
    }

    /** The position since when a row is gone, or 0 when nothing here says so. */
    long gone(long row) {
        int at = rows.length == 0 ? -1 : Arrays.binarySearch(rows, (int) row);
        if (at >= 0) {
            return positions[at];
        }
        return more == null ? 0 : more.gone(row);
    }

    int count() {
        return rows.length + (more == null ? 0 : more.count());
    }

    interface User {
        void use(int row, long position);
    }

    void each(User user) {
        for (int i = 0; i < rows.length; i++) {
            user.use(rows[i], positions[i]);
        }
        if (more != null) {
            more.each(user);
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
        return kept.count == count() ? this : kept.build();
    }

    /** These marks and some later ones, on other rows. It copies nothing, because no entry is applied meanwhile. */
    RowMarks and(RowMarks later) {
        if (later.rows.length == 0) {
            return this;
        }
        return rows.length == 0 ? later : new RowMarks(later.rows, later.positions, this);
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
            return new RowMarks(byRow, since, null);
        }
    }
}
