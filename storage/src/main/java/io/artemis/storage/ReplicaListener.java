package io.artemis.storage;

/**
 * What {@code storage} tells {@code replication} about a replica that is open (DES-005, Operations). The calls come
 * from background threads, for different replicas also at the same time, and may take their time.
 */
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

    /**
     * Bytes of this replica on disk are not what was written. It comes once for each time the replica was opened,
     * with the first damage that was met after that: by a caller, who got the same error, by a compaction, or by
     * the check in the background. {@code replication} marks the replica, stops serving from it, and lets the
     * leader fill it again (DES-007). Nothing comes for a log that was replaced already, and none for what
     * {@link Storage#openReplica} reports itself.
     *
     * @param damage names the file and the offset
     */
    void damageFound(ReplicaId replica, Damaged damage);
}
