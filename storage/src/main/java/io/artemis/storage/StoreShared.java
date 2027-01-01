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
    private final BackgroundCheck check;
    private final Space space;
    private final Trash trash;
    private final StorageMetrics metrics;
    private final List<ShardStore> stores = new CopyOnWriteArrayList<>();
    /** These and the ones that were opened and not started yet. They keep files open too. */
    private final List<ShardStore> openStores = new CopyOnWriteArrayList<>();
    private final AtomicBoolean reliefPlanned = new AtomicBoolean();

    StoreShared(Disk disk, Background background, BlockCache cache, MemtableMemory memory, StoreSettings settings,
                Space space, Trash trash, StorageMetrics metrics) {
        this.metrics = metrics;
        this.space = space;
        this.trash = trash;
        this.disk = disk;
        this.background = background;
        this.cache = cache;
        this.memory = memory;
        this.settings = settings;
        this.compactions = new CompactionQueue(background, settings.compaction());
        this.check = new BackgroundCheck(background, settings.check());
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

    Space space() {
        return space;
    }

    Trash trash() {
        return trash;
    }

    StorageMetrics metrics() {
        return metrics;
    }

    /** The stores that were opened and not closed, started or not. */
    List<ShardStore> openStores() {
        return openStores.stream().filter(ShardStore::isOpen).toList(); // One may still be there, see `remove`.
    }

    /** The level of the disk changed, so other compactions may start now. */
    void spaceChanged() {
        stores.forEach(ShardStore::requestCompaction);
    }

    CompactionQueue compactions() {
        return compactions;
    }

    BackgroundCheck check() {
        return check;
    }

    void opened(ShardStore store) {
        openStores.add(store);
    }

    void started(ShardStore store) {
        stores.add(store);
    }

    /** Forgets a closed store. Without memory for a shorter list it fails, and the store stays there, closed. */
    void remove(ShardStore store) {
        if (settings.has(Mistake.NO_MEMORY_WHILE_CLOSING_STORE)) {
            throw new OutOfMemoryError("for a test");
        }
        stores.remove(store);
        openStores.remove(store);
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
                    while (isShort() && flushes++ <= stores.size() && flushLargest(true)) {
                        // One after the other, until enough is free.
                    }
                } finally {
                    reliefPlanned.set(false);
                }
            });
        }
    }

    /**
     * Makes a writer wait until some memory may be free. It holds no lock of a store. It may run a flush, but never
     * waits for that of another thread, which may take longer than the writer waits.
     *
     * @param mostNanos how long the writer still waits
     */
    void waitForMemory(long mostNanos) {
        long before = memory.usedBytes();
        memoryTaken();
        flushLargest(false);
        if (memory.usedBytes() >= before) {
            background.pause(Math.min(LOOK_AGAIN_NANOS, mostNanos)); // Readers may still hold the memtables.
        }
    }

    /**
     * Flushes the store with the largest memtables. When that fails or flushes nothing, the next one, so one
     * shard stops no other.
     *
     * @param isPatient whether to wait for a store that another thread uses. Otherwise this ends there, because that
     *     thread frees memory already, or the store can be flushed a moment later
     */
    private boolean flushLargest(boolean isPatient) {
        // Read once, because they change while the list is sorted. Of equal ones the oldest store comes first.
        Map<ShardStore, Long> sizes = new LinkedHashMap<>();
        stores.forEach(store -> sizes.put(store, store.memtableBytes()));
        List<ShardStore> largestFirst = sizes.keySet().stream().filter(store -> sizes.get(store) > 0)
                .sorted(Comparator.comparing(sizes::get).reversed()).toList();
        for (ShardStore store : largestFirst) {
            try {
                switch (store.flushForMemory(isPatient)) {
                    case YES -> {
                        return true;
                    }
                    case BUSY -> {
                        return false;
                    }
                    case NOTHING -> {
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("The memtable of {} could not be flushed to free memory.", store, e);
            }
        }
        return false;
    }
}
