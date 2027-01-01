package io.artemis.storage;

import java.util.Set;

/**
 * The sizes and times of a log. {@link #DEFAULT} has those of DES-005; tests use smaller ones.
 *
 * @param smallestFile bytes of the first file of a replica and of a start
 * @param largestFile bytes up to which each next file doubles
 * @param closingNanos how long nothing is appended before a closing group is written
 * @param keepBytes above this, files whose entries are flushed go even when {@code replication} wants them
 * @param tailBytes the most that the last entries of one log take in memory
 * @param deleteRetryNanos how long a file that could not be deleted waits for the next try
 * @param mistakes empty, except in tests of the crash simulator
 */
record LogSettings(long smallestFile, long largestFile, long closingNanos, long keepBytes, long tailBytes,
                   long deleteRetryNanos, Set<Mistake> mistakes) {

    static final LogSettings DEFAULT = new LogSettings(256L << 10, 64L << 20, 1_000_000_000L, 1L << 30, 8L << 20,
            60_000_000_000L, Set.of());

    LogSettings {
        mistakes = Set.copyOf(mistakes);
    }

    boolean has(Mistake mistake) {
        return mistakes.contains(mistake);
    }
}
