package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The newest log of each replica on this node, which alone may write the replica's file {@code state}. It tells
 * {@code replication} of each one that failed. Safe for any number of threads.
 */
final class OpenLogs {

    private static final Logger LOG = LoggerFactory.getLogger(OpenLogs.class);

    private final Background background;
    private final ReplicaListener listener;
    private final ConcurrentHashMap<ReplicaId, ShardLog> newest = new ConcurrentHashMap<>();
    /** Made now, because there may be no memory for it when a log fails. */
    private final Runnable telling = this::tell;
    private volatile boolean isOver;

    OpenLogs(Background background, ReplicaListener listener) {
        this.background = background;
        this.listener = listener;
    }

    /**
     * From now on this log is the one of its replica. It replaces one that is there without taking memory. Nobody
     * is told any more when that one had failed: the notice names the replica, and would seem to mean this log.
     */
    void put(ShardLog log) {
        newest.put(log.id(), log);
    }

    /** Forgets a log that nobody will use. */
    void remove(ShardLog log) {
        newest.remove(log.id(), log);
    }

    /** The newest log of a replica, open or closed, or null. */
    ShardLog of(ReplicaId id) {
        return newest.get(id);
    }

    List<ShardLog> all() {
        return List.copyOf(newest.values());
    }

    /** Whether this log may not write the file {@code state} any more, because a newer one does. */
    boolean isReplaced(ShardLog log) {
        ShardLog now = newest.get(log.id());
        return now != null && now != log;
    }

    /** After this no log writes anything, because another process may use the directory. */
    void end() {
        isOver = true;
        newest.values().forEach(ShardLog::awaitState); // One may have looked before.
    }

    boolean isOver() {
        return isOver;
    }

    /** A log failed. Never fails: what gets no thread now is told at the next {@link #tell}. */
    void failed() {
        try {
            background.promptly(telling);
        } catch (RuntimeException | Error e) {
            // There is no memory or no thread. The node looks again each second.
        }
    }

    /** Plans the notice again when one is missing. */
    void tellAgain() {
        if (newest.values().stream().anyMatch(ShardLog::isUntold)) {
            failed();
        }
    }

    /** Tells of each failed log that was not told yet. */
    private void tell() {
        for (ShardLog log : newest.values()) {
            Throwable cause = log.untoldFailure();
            if (cause != null && !isReplaced(log)) {
                try {
                    LOG.error("The log of shard {}, replica {}, failed and is not used any more.", log.id().shard(),
                            log.id().replica(), cause);
                    listener.logFailed(log.id(), cause);
                } catch (RuntimeException | Error e) { // The others are told all the same.
                    LOG.error("The failed log of shard {}, replica {}, could not be handled.", log.id().shard(),
                            log.id().replica(), e);
                }
            }
        }
    }
}
