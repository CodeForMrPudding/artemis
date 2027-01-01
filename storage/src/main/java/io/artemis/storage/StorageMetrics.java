package io.artemis.storage;

import io.artemis.observability.Histogram;
import io.artemis.observability.Meters;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * The numbers of the storage for monitoring, under the names of DES-011. Every value is one that its owner
 * publishes: nothing here reads a file or takes a lock.
 */
final class StorageMetrics {

    private static final Logger LOG = LoggerFactory.getLogger(StorageMetrics.class);

    /** For a store that nobody measures, as in most tests. */
    static final StorageMetrics NONE = new StorageMetrics(null);

    private final Meters meters;

    /** @param meters what gets the numbers, or null. It can serve one {@link Storage} in its life */
    StorageMetrics(Meters meters) {
        this.meters = meters;
    }

    /** What takes the time of each sync of a log, in nanoseconds. */
    LongConsumer syncTimes() {
        if (meters == null) {
            return nanos -> {
            };
        }
        Histogram times = meters.histogram("artemis_log_sync_duration_seconds");
        return times::record;
    }

    /** Measures what all replicas of the node share. */
    void measureNode(DiskSpace space, BlockCache cache, MemtableMemory memtables, LogShared logs) {
        if (meters == null) {
            return;
        }
        for (BlockFileType type : Segment.TYPES) {
            counted(() -> cache.hits(type), "block", type.fileName(), "hit");
            counted(() -> cache.misses(type), "block", type.fileName(), "miss");
        }
        counted(logs.hits()::sum, "log", "log", "hit");
        counted(logs.misses()::sum, "log", "log", "miss");
        LogMemory entries = logs.memory();
        meters.gauge("artemis_cache_bytes", cache::usedBytes, "cache", "block");
        meters.gauge("artemis_cache_bytes", entries::usedBytes, "cache", "log");
        meters.gauge("artemis_memory_bytes", memtables::usedBytes, "pool", "memtables");
        meters.gauge("artemis_memory_bytes", entries::usedBytes, "pool", "log");
        meters.gauge("artemis_memory_bytes", cache::usedBytes, "pool", "block_cache");
        meters.gauge("artemis_disk_free_bytes", () -> space.state().freeBytes());
        for (DiskState.Level level : DiskState.Level.values()) {
            meters.gauge("artemis_disk_state", () -> space.level() == level ? 1 : 0, "state",
                    level.name().toLowerCase(Locale.ROOT));
        }
    }

    private void counted(LongSupplier total, String cache, String file, String result) {
        meters.counterFrom("artemis_cache_requests_total", total, "cache", cache, "file", file, "result", result);
    }

    /**
     * Measures a replica until the returned task runs. A replica can be used without it, so this never fails.
     *
     * @return what ends it
     */
    Runnable measure(ShardStore store) {
        if (meters == null) {
            return () -> {
            };
        }
        try {
            String shard = Long.toString(store.id().shard());
            var bytes = meters.gauge("artemis_replica_bytes", store::diskBytes, "shard", shard);
            try {
                var rows = meters.gauge("artemis_replica_rows", () -> store.usage().records(), "shard", shard);
                return () -> {
                    bytes.close();
                    rows.close();
                };
            } catch (RuntimeException | Error e) {
                bytes.close();
                throw e;
            }
        } catch (RuntimeException | Error e) {
            LOG.warn("The size of {} is not shown in the metrics.", store, e);
            return () -> {
            };
        }
    }
}
