package io.artemis.storage;

import java.util.Comparator;
import java.util.List;

/** Which segments of a shard are written again, and why (DES-005, Compaction). */
final class CompactionRules {

    /** So many segments of a similar size are merged into one. */
    static final int MERGED = 4;
    /** Sizes are similar when the largest is at most this many times the smallest. */
    private static final int SIMILAR = 4;
    private static final int MOST_WASTE_OF_SEGMENT = 30;
    private static final int MOST_WASTE_OF_SHARD = 15;
    private static final int WASTE_LEFT_IN_SHARD = 10;

    private CompactionRules() {
    }

    enum Reason {
        /** Every row is gone or outside the range, so the segment is dropped. */
        EMPTY,
        /** More than 30% of its bytes are waste. */
        WASTE,
        /** Four of a similar size become one. */
        MERGE,
        /** More than 15% of the whole shard were waste, and more than 10% still are. */
        SHARD
    }

    /**
     * A segment.
     *
     * @param diskBytes the size of its files
     * @param bytes the size of all its records
     * @param wasted the bytes of records that the manifest marks as gone, or outside the range
     * @param left how many rows are neither
     */
    record Facts(long number, long diskBytes, long bytes, long wasted, long left) {

        private double share() {
            return (double) wasted / bytes;
        }
    }

    record Job(Reason reason, List<Long> segments) {
    }

    /** Whether so much of the shard is waste that it is brought down. */
    static boolean isWasteful(List<Facts> segments) {
        return isOver(segments, MOST_WASTE_OF_SHARD);
    }

    private static boolean isOver(List<Facts> segments, int percent) {
        return sum(segments, Facts::wasted) * 100 > sum(segments, Facts::bytes) * percent;
    }

    private static long sum(List<Facts> segments, java.util.function.ToLongFunction<Facts> what) {
        return segments.stream().mapToLong(what).sum();
    }

    /**
     * The next job, or null when there is nothing to do.
     *
     * @param reducing whether the waste of the whole shard is being brought down
     */
    static Job next(List<Facts> segments, boolean reducing) {
        List<Long> empty = segments.stream().filter(s -> s.left() == 0).map(Facts::number).toList();
        if (!empty.isEmpty()) {
            return new Job(Reason.EMPTY, empty);
        }
        Facts worst = segments.stream().max(Comparator.comparingDouble(Facts::share)).orElse(null);
        if (worst != null && worst.wasted() * 100 > worst.bytes() * MOST_WASTE_OF_SEGMENT) {
            return new Job(Reason.WASTE, List.of(worst.number()));
        }
        List<Facts> bySize = segments.stream().sorted(Comparator.comparingLong(Facts::diskBytes)).toList();
        for (int i = 0; i + MERGED <= bySize.size(); i++) {
            if (bySize.get(i + MERGED - 1).diskBytes() <= SIMILAR * bySize.get(i).diskBytes()) {
                return new Job(Reason.MERGE, bySize.subList(i, i + MERGED).stream().map(Facts::number).toList());
            }
        }
        if (reducing && isOver(segments, WASTE_LEFT_IN_SHARD)) {
            return new Job(Reason.SHARD, List.of(worst.number()));
        }
        return null;
    }
}
