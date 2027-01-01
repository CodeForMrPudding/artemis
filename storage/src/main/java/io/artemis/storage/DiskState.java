package io.artemis.storage;

/**
 * How much room the disk of the data directory has (DES-005, Disk space).
 *
 * @param freeBytes what was free when it was read last, within about a second
 */
public record DiskState(Level level, long freeBytes) {

    /** What still goes on. */
    public enum Level {
        /** Everything. */
        OK,
        /** No snapshot is accepted, and compaction starts only what fits. Leaders refuse puts or hand over (DES-007). */
        LOW,
        /** Nothing is appended but to the cluster records, and no compaction starts. */
        FULL
    }
}
