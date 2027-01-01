package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * What the stores of one node share: the disk, the block cache, and the supply of memory for memtables. When
 * three quarters of the supply are used, the largest memtable of the node is flushed (DES-005, Records in
 * memory). Safe for any number of threads.
 */
final class StoreShared {

    private static final Logger LOG = LoggerFactory.getLogger(StoreShared.class);

    /** How long a writer waits before it looks again whether memory came back. */
    private static final long LOOK_AGAIN_NANOS = 10_000_000L;

    private final Disk disk;
    private final Background background;
    private final BlockCache cache;
    private final MemtableMemory memory;
    private final StoreSettings settings;
    private final CompactionQueue compactions;
    private final BooleanSupplier isLow;
    private final List<ShardStore> stores = new CopyOnWriteArrayList<>();
    private final AtomicBoolean reliefPlanned = new AtomicBoolean();

    /** @param isLow whether the disk is {@code LOW}, so no snapshot is accepted (DES-005, Disk space) */
    StoreShared(Disk disk, Background background, BlockCache cache, MemtableMemory memory, StoreSettings settings,
                BooleanSupplier isLow) {
        this.isLow = isLow;
        this.disk = disk;
        this.background = background;
        this.cache = cache;
        this.memory = memory;
        this.settings = settings;
        this.compactions = new CompactionQueue(background, settings.compaction());
    }

    Disk disk() {
        return disk;
    }

    Background background() {
        return background;
    }

    BlockCache cache() {
        return cache;
    }

    MemtableMemory memory() {
        return memory;
    }

    StoreSettings settings() {
        return settings;
    }

    boolean isLow() {
        return isLow.getAsBoolean();
    }

    CompactionQueue compactions() {
        return compactions;
    }

    void add(ShardStore store) {
        stores.add(store);
    }

    void remove(ShardStore store) {
        stores.remove(store);
    }

    private boolean isShort() {
        return memory.usedBytes() > memory.limitBytes() / 4 * 3;
    }

    /** A memtable took more memory. Starts a flush in the background when little is left. */
    void memoryTaken() {
        if (isShort() && reliefPlanned.compareAndSet(false, true)) {
            background.execute(() -> {
                try {
                    int flushes = 0;
                    while (isShort() && flushes++ <= stores.size() && flushLargest()) {
                        // One after the other, until enough is free.
                    }
                } finally {
                    reliefPlanned.set(false);
                }
            });
        }
    }

    /** Makes a writer wait until some memory may be free. It holds no lock of a store. */
    void waitForMemory() {
        long before = memory.usedBytes();
        flushLargest();
        if (memory.usedBytes() >= before) {
            background.pause(LOOK_AGAIN_NANOS); // Readers may still hold the memtables.
        }
    }

    /**
     * Flushes the store with the largest memtables. When that fails or flushes nothing, the next one, so one
     * shard stops no other.
     */
    private boolean flushLargest() {
        // Read once, because they change while the list is sorted. Of equal ones the oldest store comes first.
        Map<ShardStore, Long> sizes = new LinkedHashMap<>();
        stores.forEach(store -> sizes.put(store, store.memtableBytes()));
        List<ShardStore> largestFirst = sizes.keySet().stream().filter(store -> sizes.get(store) > 0)
                .sorted(Comparator.comparing(sizes::get).reversed()).toList();
        for (ShardStore store : largestFirst) {
            try {
                if (store.flushForMemory()) {
                    return true;
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("The memtable of {} could not be flushed to free memory.", store, e);
            }
        }
        return false;
    }
}
