package io.artemis.storage;

/**
 * What {@code storage} tells {@code replication} about a replica that is open (DES-005, Operations). The calls come
 * from background threads, for different replicas also at the same time, and may take their time.
 */
@FunctionalInterface
public interface ReplicaListener {

    /**
     * A write or a sync ended the log of this replica. It comes once for each log, also when a caller met the
     * failure and got its {@link LogFailed}. {@code replication} marks the replica with
     * {@link ShardLog#writeState} and closes it (DES-007, step 3 of the recovery). Closing gives back the memory
     * of its memtables, for which other shards may wait. Nothing comes for a log that {@code replication} has
     * replaced already, by opening or clearing the replica.
     *
     * @param cause the first thing that failed
     */
    void logFailed(ReplicaId replica, Throwable cause);
}
