package io.artemis.storage;

import io.artemis.observability.Meters;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.LongAdder;

/**
 * The storage of one node: its data directory with all shard replicas, and the memory, the background work and the
 * disk space that they share (DES-005). Safe for any number of threads, but for two calls about one replica, which
 * the caller makes one after the other.
 */
public final class Storage implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Storage.class);

    static final String LOCK_FILE = "LOCK";
    static final String SHARDS_DIRECTORY = "shards";
    private static final String LINK_CHECK = "LOCK.link";

    private static final long LOOK_NANOS = 1_000_000_000L;
    private static final int CORES = Runtime.getRuntime().availableProcessors();

    /** The sizes and times of a node. Tests use others than {@link #DEFAULT}. */
    record Settings(LogSettings logs, StoreSettings stores) {

        static final Settings DEFAULT = new Settings(LogSettings.DEFAULT, StoreSettings.DEFAULT);
    }

    private final Disk disk;
    private final OpenFiles files;
    private final Background background;
    private final Path shards;
    private final Disk.Lock lock;
    private final DiskSpace space;
    private final Trash trash;
    private final OpenLogs open;
    private final LogShared logs;
    private final StoreShared stores;
    /** Lets only so many replicas be read at a time, because each reads its whole log. */
    private final Semaphore opening = new Semaphore(Math.max(1, CORES / 2));
    /** Replicas that a call makes, opens or deletes now. */
    private final Set<ReplicaId> busy = ConcurrentHashMap.newKeySet();
    /** New replicas that failed when they had their name already, and could not be taken away. Nobody may use them. */
    private final Set<ReplicaId> unsure = ConcurrentHashMap.newKeySet();

    private Storage(OpenFiles files, Background background, Path directory, Disk.Lock lock, MemoryShares memory,
                    Arena arena, SyncPolicy policy, Settings settings, ReplicaListener listener, StorageMetrics metrics)
            throws IOException {
        this.disk = files;
        this.files = files;
        this.background = background;
        this.shards = directory.resolve(SHARDS_DIRECTORY);
        this.lock = lock;
        this.space = new DiskSpace(disk, directory);
        this.trash = new Trash(disk, background, directory.resolve(Trash.DIRECTORY));
        this.open = new OpenLogs(background, listener);
        this.logs = new LogShared(disk, background, open, new LogMemory(arena, memory.logs()), settings.logs(), policy,
                () -> space.level() == DiskState.Level.FULL, metrics.syncTimes(), new LongAdder(), new LongAdder());
        this.stores = new StoreShared(disk, background, new BlockCache(arena, background, memory.cache()),
                new MemtableMemory(arena, memory.memtables()), settings.stores(), space, trash, metrics);
    }

    // ---- Opening ----

    /**
     * Opens the data directory, and makes it when it is not there. Nothing else may use it until {@link #close}.
     *
     * @param listener hears of each log that fails and of damage that is found
     * @param meters gets the metrics of the storage (DES-011). They can serve only one storage that was opened
     * @throws DataDirectoryInUse when somebody uses the directory
     * @throws HardLinksMissing when the file system has no hard links
     * @throws UnknownFormat when an intact file of a replica has a format version that is not known; no file that
     *     was there has changed
     */
    public static Storage open(StorageConfiguration configuration, ReplicaListener listener, Meters meters)
            throws IOException {
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(meters, "meters");
        BackgroundThreads threads = new BackgroundThreads(CORES + CompactionQueue.Limits.DEFAULT.threads());
        try {
            return open(new SystemDisk(), threads, configuration.dataPath().toAbsolutePath().normalize(),
                    MemoryShares.of(configuration.memoryBytes()), Arena.global(), configuration.policy(),
                    Settings.DEFAULT, listener, new StorageMetrics(meters));
        } catch (IOException | RuntimeException | Error e) {
            threads.close();
            throw e;
        }
    }

    /** @param background the storage closes it, unless this throws */
    static Storage open(Disk disk, Background background, Path directory, MemoryShares memory, Arena arena,
                        SyncPolicy policy, Settings settings, ReplicaListener listener, StorageMetrics metrics)
            throws IOException {
        makeDirectory(disk, directory);
        Disk.Lock lock = disk.lock(directory.resolve(LOCK_FILE));
        if (lock == null) {
            throw new DataDirectoryInUse(directory);
        }
        try {
            try {
                disk.makePrivate(directory);
            } catch (IOException e) {
                LOG.warn("Other users of this machine may look into {}. They cannot look into what Artemis makes in it.",
                        directory, e);
            }
            checkHardLinks(disk, directory);
            makeDirectory(disk, directory.resolve(SHARDS_DIRECTORY));
            makeDirectory(disk, directory.resolve(Trash.DIRECTORY));
            Path shards = directory.resolve(SHARDS_DIRECTORY);
            new FormatCheck(disk, background).check(shards, replicasIn(disk, shards));
            syncNames(disk, directory);
            Storage storage = new Storage(new OpenFiles(disk, OpenFiles.DEFAULT_LIMIT), background, directory, lock,
                    memory, arena, policy, settings, listener, metrics);
            storage.trash.start();
            storage.deleteLeftovers();
            metrics.measureNode(storage.space, storage.stores.cache(), storage.stores.memory(), storage.logs);
            storage.look();
            storage.stores.check().start();
            return storage;
        } catch (IOException | RuntimeException | Error e) {
            lock.close();
            throw e;
        }
    }

    /** Makes sure that a directory is there, and stays there after a power loss. */
    private static void makeDirectory(Disk disk, Path directory) throws IOException {
        Path above = directory.getParent();
        boolean wasThere = disk.exists(directory);
        if (!wasThere) {
            if (above != null) {
                makeDirectory(disk, above);
            }
            try {
                disk.createDirectory(directory);
            } catch (FileAlreadyExistsException e) {
                // Another call for the same shard made it just now.
            }
        }
        if (above != null) {
            try {
                disk.syncDirectory(above); // Also when it was there: the run that made it may have ended just then.
            } catch (NotOpened e) {
                if (!(e.getCause() instanceof AccessDeniedException)) {
                    throw e;
                }
                if (!wasThere) {
                    try {
                        disk.delete(directory); // The next start would take it for an old one, which a power loss spares.
                    } catch (IOException again) {
                        e.addSuppressed(again);
                    }
                    throw e;
                }
                LOG.warn("{} may not be read, so nobody can make sure that {} stays there after a power loss. It does "
                        + "when it is older than the last start of this machine.", above, directory, e);
            }
        }
    }

    private static void checkHardLinks(Disk disk, Path directory) throws IOException {
        Path link = directory.resolve(LINK_CHECK);
        if (disk.exists(link)) {
            disk.delete(link); // From a run that ended just here.
        }
        try {
            disk.link(directory.resolve(LOCK_FILE), link);
        } catch (UnsupportedOperationException e) {
            throw new HardLinksMissing(directory, e);
        } catch (IOException e) {
            disk.create(link).close(); // On a full or broken disk this fails too, and says so.
            disk.delete(link);
            try {
                disk.link(directory.resolve(LOCK_FILE), link);
            } catch (IOException again) {
                again.addSuppressed(e);
                throw new HardLinksMissing(directory, again);
            }
        }
        disk.delete(link);
    }

    /**
     * Syncs the names of all replicas and of what is in the trash. The run before may have been killed just after
     * it gave or took one. What a power loss could still bring back must be whole, so nothing is deleted before.
     */
    private static void syncNames(Disk disk, Path directory) throws IOException {
        disk.syncDirectory(directory.resolve(Trash.DIRECTORY));
        Path shards = directory.resolve(SHARDS_DIRECTORY);
        disk.syncDirectory(shards);
        for (String shard : disk.list(shards)) {
            if (ReplicaId.isName(shard)) {
                disk.syncDirectory(shards.resolve(shard));
            }
        }
    }

    /** Deletes the directories of replicas that were not complete when the last run ended. */
    private void deleteLeftovers() throws IOException {
        for (String shard : disk.list(shards)) {
            if (ReplicaId.isName(shard)) {
                List<String> names = disk.list(shards.resolve(shard));
                names.stream().filter(name -> name.endsWith(LogFormat.UNFINISHED))
                        .forEach(name -> trash.deleteTree(shards.resolve(shard).resolve(name)));
                if (disk.list(shards.resolve(shard)).isEmpty()) {
                    trash.delete(shards.resolve(shard));
                }
            }
        }
    }

    /** What happens each second. */
    private void look() {
        if (open.isClosed()) {
            return;
        }
        try {
            if (space.read()) {
                stores.spaceChanged();
            }
            open.tellAgain(); // Only what got no thread when it failed.
        } finally {
            background.schedule(this::look, LOOK_NANOS);
        }
    }

    // ---- Replicas ----

    /** The replicas that have a directory here, in no order. Whether one can be used shows when it is opened. */
    public List<ReplicaId> replicas() throws IOException {
        open.checkOpen();
        return replicasIn(disk, shards).stream().filter(id -> !unsure.contains(id)).toList();
    }

    private static List<ReplicaId> replicasIn(Disk disk, Path shards) throws IOException {
        List<ReplicaId> found = new ArrayList<>();
        for (String shard : disk.list(shards)) {
            if (ReplicaId.isName(shard)) {
                for (String replica : disk.list(shards.resolve(shard))) {
                    if (ReplicaId.isName(replica)) {
                        found.add(new ReplicaId(Long.parseLong(shard), Long.parseLong(replica)));
                    }
                }
            }
        }
        return found;
    }

    static Path directoryOf(Path shards, ReplicaId id) {
        return shards.resolve(Long.toString(id.shard())).resolve(Long.toString(id.replica()));
    }

    /**
     * Makes an empty replica. When this returns, it is on disk for good. After a crash it is there complete, or not
     * at all.
     *
     * @param collection the id of the collection, which goes into the manifest
     * @param dimension the dimension of every vector, 0 for a shard of events or without records
     * @param low the smallest {@code order} of the shard, as an unsigned number
     * @param high the largest one
     * @param state the first content of the file {@code state} (DES-007)
     * @throws FileAlreadyExistsException when there is such a replica
     * @throws IOException when it failed for another reason. There is no such replica then, and the same call may be
     *     made again
     */
    public void createReplica(ReplicaId id, long collection, int dimension, long low, long high, byte[] state)
            throws IOException {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(state, "state");
        if (Long.compareUnsigned(low, high) > 0) {
            throw new IllegalArgumentException("the range from " + Long.toUnsignedString(low) + " to "
                    + Long.toUnsignedString(high) + " is empty");
        }
        alone(id, () -> {
            Path directory = directoryOf(shards, id);
            if (disk.exists(directory)) {
                throw new FileAlreadyExistsException(directory.toString());
            }
            makeDirectory(disk, directory.getParent());
            Path unfinished = directory.resolveSibling(id.replica() + LogFormat.UNFINISHED);
            trash.deleteTree(unfinished);
            try {
                disk.createDirectory(unfinished);
                Replica.create(logs, unfinished, id, collection, dimension, low, high, state);
                disk.rename(unfinished, directory);
                disk.syncDirectory(directory.getParent());
            } catch (IOException | RuntimeException | Error e) {
                trash.deleteTree(unfinished);
                takeBack(id, e);
                throw e;
            }
            return null;
        });
    }

    /** Takes a new replica away in one step, so that a crash leaves no part of it under its name. */
    private void takeBack(ReplicaId id, Throwable cause) {
        try {
            if (disk.exists(directoryOf(shards, id))) {
                unsure.add(id);
                takeAway(id);
            }
        } catch (IOException e) {
            cause.addSuppressed(e); // The next call about this replica tries it again.
        }
    }

    /** Moves it to the trash, for good when this returns. A call that failed is repeated from the start. */
    private void takeAway(ReplicaId id) throws IOException {
        Path directory = directoryOf(shards, id);
        if (disk.exists(directory)) {
            trash.move(directory);
        }
        disk.syncDirectory(trash.directory());
        if (disk.exists(directory.getParent())) {
            disk.syncDirectory(directory.getParent());
        }
        unsure.remove(id);
    }

    /**
     * Opens a replica and reports what is there (DES-005, Opening a shard). Nothing on disk changes. It waits while
     * many others are being opened.
     *
     * @param mayFillDisk whether its log may use the last part of the disk, as the cluster records do
     * @param index what follows its records
     * @return the replica with its report. Without a directory it has no log and no store
     * @throws UnknownFormat when an intact file has a format version that is not known
     * @throws IOException when a file could not be opened, which says nothing about damage
     * @throws IllegalStateException when it is open already
     */
    public Replica openReplica(ReplicaId id, boolean mayFillDisk, ShardIndex index) throws IOException {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(index, "index");
        return alone(id, () -> {
            checkClosed(id);
            opening.acquireUninterruptibly();
            try {
                return Replica.open(new ReplicaPlace(logs, stores, directoryOf(shards, id), id, mayFillDisk, index));
            } finally {
                opening.release();
            }
        });
    }

    /**
     * Deletes a replica with all its data. Its store and log are closed before. When this returns, it stays gone
     * also after a power loss; the space comes back soon after. Without such a replica it only makes sure of that.
     *
     * @throws IOException when it failed, for example because a view still reads the files. The same call may be made
     *     again
     * @throws IllegalStateException when its log or its store is open
     */
    public void deleteReplica(ReplicaId id) throws IOException {
        Objects.requireNonNull(id, "id");
        alone(id, () -> {
            checkClosed(id);
            Path directory = directoryOf(shards, id);
            if (files.isInUse(directory)) {
                throw new IOException("a view or a snapshot still reads the files of " + directory);
            }
            takeAway(id);
            ShardLog last = open.of(id);
            if (last != null) {
                open.remove(last);
            }
            trash.emptySoon();
            return null;
        });
    }

    private <T> T alone(ReplicaId id, OpenLogs.Call<T> work) throws IOException {
        if (!busy.add(id)) {
            throw new IllegalStateException("another call makes, opens or deletes " + id);
        }
        try {
            return open.during(() -> {
                if (unsure.contains(id)) {
                    takeAway(id);
                }
                return work.run();
            });
        } finally {
            busy.remove(id);
        }
    }

    private void checkClosed(ReplicaId id) {
        ShardLog last = open.of(id);
        if (last != null && !last.isClosed() || stores.openStores().stream().anyMatch(store -> store.id().equals(id))) {
            throw new IllegalStateException(id + " is open");
        }
    }

    // ---- The node ----

    /** For tests. */
    BlockCache cache() {
        return stores.cache();
    }

    /** For tests. */
    BackgroundCheck check() {
        return stores.check();
    }

    /** How much room the disk has, as of about the last second. */
    public DiskState diskState() {
        return space.state();
    }

    /**
     * Ends the use of the data directory. {@code replication} closes its replicas before. This closes those that
     * are still open, and waits for calls that run now and for the work in the background.
     *
     * @throws IOException when the log of such a replica could not be synced. Everything is closed all the same
     */
    @Override
    public void close() throws IOException {
        if (!open.close()) { // No later call opens anything.
            return;
        }
        IOException failure = null;
        for (ShardStore store : stores.openStores()) {
            store.close();
        }
        for (ShardLog log : open.all()) {
            try {
                log.close();
            } catch (IOException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        trash.end();
        stores.check().end();
        background.close();
        open.end(); // The listener may write the state of a replica until here.
        lock.close();
        if (failure != null) {
            throw failure;
        }
    }
}
