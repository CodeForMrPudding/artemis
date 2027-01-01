package io.artemis.storage;

/**
 * How {@code artemis.storage.memory-mib} is divided (DES-005, Memory).
 *
 * @param memtables the supply for the newest records
 * @param logs the supply for the last entries of the logs
 * @param cache the rest, for blocks of files. The graphs of {@code index} will take up to three quarters of all
 *     memory out of it (PLAN-001, step 5)
 */
record MemoryShares(long memtables, long logs, long cache) {

    private static final long MOST_FOR_LOGS = 256L << 20;

    static MemoryShares of(long bytes) {
        long memtables = bytes / 8;
        long logs = Math.min(MOST_FOR_LOGS, bytes / 16);
        return new MemoryShares(memtables, logs, bytes - memtables - logs);
    }
}
