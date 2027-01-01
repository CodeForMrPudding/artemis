package io.artemis.storage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongPredicate;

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

        private double freedBytes() {
            return diskBytes * share();
        }
    }

    /** @param freedBytes about how much smaller the files get */
    record Job(Reason reason, List<Long> segments, long freedBytes, long writtenBytes) {

        private static Job of(Reason reason, List<Facts> segments) {
            long all = sum(segments, Facts::diskBytes);
            long freed = (long) segments.stream().mapToDouble(Facts::freedBytes).sum();
            return new Job(reason, segments.stream().map(Facts::number).toList(), freed, all - freed);
        }

        /** What it takes on the disk while it runs, with some room for the temporary files of the writer. */
        long neededBytes() {
            return reason == Reason.EMPTY ? 0 : writtenBytes + writtenBytes / 16;
        }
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
     * The next job, or null when there is nothing to do or nothing fits.
     *
     * @param reducing whether the waste of the whole shard is being brought down
     * @param isLow whether the disk is {@code LOW}. Then the job that frees the most comes first (DES-005, Disk
     *     space)
     * @param fits whether this many bytes may still be written. A job that does not fit never starts, because the
     *     disk would be full before it ends
     */
    static Job next(List<Facts> segments, boolean reducing, boolean isLow, LongPredicate fits) {
        Job usual = next(segments, reducing);
        if (usual == null || usual.reason() == Reason.EMPTY || !isLow && fits.test(usual.neededBytes())) {
            return usual;
        }
        return all(segments, reducing).stream().filter(job -> fits.test(job.neededBytes()))
                .max(Comparator.comparingLong(Job::freedBytes)
                        .thenComparing(Comparator.comparingLong(Job::neededBytes).reversed())).orElse(null);
    }

    /** Every job but the dropping of segments, in no order. */
    private static List<Job> all(List<Facts> segments, boolean reducing) {
        List<Job> jobs = new ArrayList<>();
        segments.stream().filter(CompactionRules::isWastefulAlone).forEach(s -> jobs.add(Job.of(Reason.WASTE,
                List.of(s))));
        List<Facts> bySize = bySize(segments);
        for (int i = 0; i + MERGED <= bySize.size(); i++) {
            if (areSimilar(bySize, i)) {
                jobs.add(Job.of(Reason.MERGE, bySize.subList(i, i + MERGED)));
            }
        }
        if (reducing && isOver(segments, WASTE_LEFT_IN_SHARD)) {
            segments.stream().filter(s -> s.wasted() > 0).forEach(s -> jobs.add(Job.of(Reason.SHARD, List.of(s))));
        }
        return jobs;
    }

    private static boolean isWastefulAlone(Facts segment) {
        return segment.wasted() * 100 > segment.bytes() * MOST_WASTE_OF_SEGMENT;
    }

    private static List<Facts> bySize(List<Facts> segments) {
        return segments.stream().sorted(Comparator.comparingLong(Facts::diskBytes)).toList();
    }

    private static boolean areSimilar(List<Facts> bySize, int first) {
        return bySize.get(first + MERGED - 1).diskBytes() <= SIMILAR * bySize.get(first).diskBytes();
    }

    /** The next job when there is enough room, or null. */
    private static Job next(List<Facts> segments, boolean reducing) {
        List<Facts> empty = segments.stream().filter(s -> s.left() == 0).toList();
        if (!empty.isEmpty()) {
            return Job.of(Reason.EMPTY, empty);
        }
        Facts worst = segments.stream().max(Comparator.comparingDouble(Facts::share)).orElse(null);
        if (worst != null && isWastefulAlone(worst)) {
            return Job.of(Reason.WASTE, List.of(worst));
        }
        List<Facts> bySize = bySize(segments);
        for (int i = 0; i + MERGED <= bySize.size(); i++) {
            if (areSimilar(bySize, i)) {
                return Job.of(Reason.MERGE, bySize.subList(i, i + MERGED));
            }
        }
        if (reducing && isOver(segments, WASTE_LEFT_IN_SHARD)) {
            return Job.of(Reason.SHARD, List.of(worst));
        }
        return null;
    }
}
