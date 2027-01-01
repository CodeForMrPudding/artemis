package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The newest log of each replica on this node, which alone may write the replica's file {@code state}. It tells
 * {@code replication} of each one that failed or whose replica is damaged, and ends the calls that open or replace one when the storage closes.
 * Safe for any number of threads.
 */
final class OpenLogs {

    private static final Logger LOG = LoggerFactory.getLogger(OpenLogs.class);

    private final Background background;
    private final ReplicaListener listener;
    private final ConcurrentHashMap<ReplicaId, ShardLog> newest = new ConcurrentHashMap<>();
    /** Made now, because there may be no memory for it when a log fails. */
    private final Runnable telling = this::tell;
    /** Held for reading by each call that opens, makes or replaces a log, so that {@link Storage#close} finds it. */
    private final ReadWriteLock calls = new ReentrantReadWriteLock();
    private volatile boolean isClosed;
    private volatile boolean isOver;

    interface Call<T> {
        T run() throws IOException;
    }

    OpenLogs(Background background, ReplicaListener listener) {
        this.background = background;
        this.listener = listener;
    }

    /**
     * Runs a call that may open or replace a log.
     *
     * @throws IllegalStateException when the storage is closed, because another process may use the directory
     */
    <T> T during(Call<T> call) throws IOException {
        calls.readLock().lock();
        try {
            checkOpen();
            return call.run();
        } finally {
            calls.readLock().unlock();
        }
    }

    void checkOpen() {
        if (isClosed) {
            throw new IllegalStateException("the storage is closed");
        }
    }

    /**
     * Waits for the calls that run now, and refuses later ones.
     *
     * @return false when this happened before
     */
    boolean close() {
        calls.writeLock().lock();
        try {
            boolean isFirst = !isClosed;
            isClosed = true;
            return isFirst;
        } finally {
            calls.writeLock().unlock();
        }
    }

    boolean isClosed() {
        return isClosed;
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

    /** Something is to be told. Never fails: what gets no thread now is told at the next {@link #tell}. */
    void tellSoon() {
        try {
            background.promptly(telling);
        } catch (RuntimeException | Error e) {
            // There is no memory or no thread. The node looks again each second.
        }
    }

    /** Plans the notice again when one is missing. */
    void tellAgain() {
        if (newest.values().stream().anyMatch(ShardLog::isUntold)) {
            tellSoon();
        }
    }

    /** Tells of each failed log and each damaged replica that was not told yet. */
    private void tell() {
        for (ShardLog log : newest.values()) {
            Throwable cause = log.untoldFailure();
            if (cause != null) {
                tell(log, "failed log", () -> {
                    LOG.error("The log of shard {}, replica {}, failed and is not used any more.", log.id().shard(),
                            log.id().replica(), cause);
                    listener.logFailed(log.id(), cause);
                });
            }
            Damaged damage = log.untoldDamage();
            if (damage != null) {
                tell(log, "damage", () -> listener.damageFound(log.id(), damage));
            }
        }
    }

    private void tell(ShardLog log, String what, Runnable notice) {
        if (isReplaced(log)) {
            return;
        }
        try {
            notice.run();
        } catch (RuntimeException | Error e) { // The others are told all the same.
            LOG.error("The {} of shard {}, replica {}, could not be handled.", what, log.id().shard(),
                    log.id().replica(), e);
        }
    }
}
