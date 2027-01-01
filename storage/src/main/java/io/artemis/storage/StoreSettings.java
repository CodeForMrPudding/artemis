package io.artemis.storage;

import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The sizes and times of a store. {@link #DEFAULT} has those of DES-005; tests use others.
 *
 * @param flushAfterNanos how long after its first entry a memtable is flushed
 * @param quietNanos how long no memtable was full before a flush makes the log start small again
 * @param flushAfterLogBytes the bytes of entries after which a memtable is flushed, whatever it holds
 * @param retryNanos how long a failed flush waits for the next try
 * @param memoryNanos how long an entry waits for memory before {@code apply} gives up
 * @param failuresTold after this many failures in a row the caller hears of it
 * @param oldViewNanos how old a view gets before the node logs a warning
 * @param lookupNanos how long an entry waits for blocks before it is given up
 * @param segmentDisk what a segment is written through; only tests of the simulator change it
 * @param compaction how much compaction may do at a time
 * @param check how fast and how often the files are read again
 * @param mistakes empty, except in tests of the crash simulator
 */
record StoreSettings(long flushAfterNanos, long quietNanos, long flushAfterLogBytes, long retryNanos,
                     long memoryNanos, int failuresTold, long oldViewNanos, long lookupNanos, UnaryOperator<Disk> segmentDisk,
                     CompactionQueue.Limits compaction, BackgroundCheck.Limits check, Set<Mistake> mistakes) {

    private static final long SECOND = 1_000_000_000L;

    static final StoreSettings DEFAULT = new StoreSettings(600 * SECOND, 600 * SECOND, 64L << 20, 10 * SECOND,
            10 * SECOND, 3, 60 * SECOND, SECOND, UnaryOperator.identity(), CompactionQueue.Limits.DEFAULT,
            BackgroundCheck.Limits.DEFAULT, Set.of());

    StoreSettings {
        mistakes = Set.copyOf(mistakes);
    }

    StoreSettings withCompaction(CompactionQueue.Limits limits) {
        return new StoreSettings(flushAfterNanos, quietNanos, flushAfterLogBytes, retryNanos, memoryNanos,
                failuresTold, oldViewNanos, lookupNanos, segmentDisk, limits, check, mistakes);
    }

    boolean has(Mistake mistake) {
        return mistakes.contains(mistake);
    }
}
