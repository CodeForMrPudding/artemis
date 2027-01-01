package io.artemis.storage;

import java.io.IOException;
import java.util.OptionalLong;

/**
 * Finds the {@code order} that halves the bytes of a shard (DES-005, Operations). It counts the bytes of the whole
 * range in up to 65,536 equal pieces, and then looks at the piece with the middle in the same way. Hashes are evenly
 * spread, so the second pass reads next to nothing, and no values need more than four or five passes.
 */
final class SplitPoint {

    private static final int BITS = 16;

    private SplitPoint() {
    }

    /** The first value of the upper half, or none when a single value holds more than half of the bytes. */
    static OptionalLong of(ShardView view) throws IOException {
        long low = view.parts().low;
        long high = view.parts().high;
        long from = low;
        long to = high;
        long total = -1;
        long before = 0; // The bytes below `from`.
        while (true) {
            int shift = Math.max(0, Long.SIZE - Long.numberOfLeadingZeros(to - from) - BITS);
            long[] pieces = new long[(int) (to - from >>> shift) + 1];
            long first = from;
            view.eachSize(from, to, (order, size) -> pieces[(int) (order - first >>> shift)] += size);
            if (total < 0) {
                total = 0;
                for (long piece : pieces) {
                    total += piece;
                }
                if (total == 0) {
                    return OptionalLong.empty();
                }
            }
            int middle = 0;
            while (2 * (before + pieces[middle]) < total) {
                before += pieces[middle++];
            }
            from += (long) middle << shift;
            if (shift == 0) {
                return choose(low, high, from, before, pieces[middle], total);
            }
            long end = from + (1L << shift) - 1;
            to = Long.compareUnsigned(end, from) < 0 || Long.compareUnsigned(end, to) > 0 ? to : end;
        }
    }

    /** The value that holds the middle goes to the half that is then closer to the middle. */
    private static OptionalLong choose(long low, long high, long middle, long before, long size, long total) {
        if (2 * size > total) {
            return OptionalLong.empty();
        }
        boolean goesUp = middle == high
                || middle != low && Math.abs(2 * before - total) <= Math.abs(2 * (before + size) - total);
        return OptionalLong.of(goesUp ? middle : middle + 1);
    }
}
