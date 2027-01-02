package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** One shard replica on this node, as it was opened: its log, its store and what was found. */
public final class Replica {

    private final ReplicaPlace place;
    private final ReplicaReport report;
    private final ShardLog log;
    private final ShardStore store;
    private final byte[] state;

    private Replica(ReplicaPlace place, ReplicaReport report, ShardLog log, ShardStore store, byte[] state) {
        this.place = place;
        this.report = report;
        this.log = log;
        this.store = store;
        this.state = state;
    }

    /** What was found. */
    public ReplicaReport report() {
        return report;
    }

    /** Null when the replica is missing. When something is damaged, only its {@code state} can be used. */
    public ShardLog log() {
        return log;
    }

    /** Null when the replica is missing or damaged. */
    public ShardStore store() {
        return store;
    }

    /** The state of {@code replication} at the flushed position, null without a store. */
    public byte[] state() {
        return state;
    }

    // ---- Making and opening ----

    /**
     * Writes a new, empty replica into a directory that exists and is empty. The caller syncs the directory
     * above, and gives it its name only after this returns.
     *
     * @param dimension the dimension of every vector, 0 for a shard of events or without records
     * @param low the smallest {@code order} of the shard, as an unsigned number
     * @param high the largest one
     * @param state the first content of the file {@code state}
     */
    static void create(LogShared shared, Path directory, ReplicaId id, long collection, int dimension, long low,
                       long high, byte[] state) throws IOException {
        Disk disk = shared.disk();
        disk.createDirectory(directory.resolve(ShardStore.SEGMENTS_DIRECTORY));
        ShardLog.create(shared, directory, id, 1, 1, 0, 1);
        VersionedFile.replace(disk, directory.resolve(ShardLog.STATE_FILE), ShardLog.STATE, state,
                shared.settings().mistakes());
        Manifest manifest = new Manifest(1, id, collection, dimension, low, high, 0, 0, 0, 0, new byte[0], List.of(),
                1, 1);
        VersionedFile.replace(disk, directory.resolve(ShardStore.MANIFEST_FILE), Manifest.KIND, manifest.encode(),
                shared.settings().mistakes());
        disk.syncDirectory(directory);
    }

    /**
     * Opens a replica and reports what is there. Nothing on disk changes. The caller then decides what to do
     * (DES-007), starts the log and the store, and applies the log from the flushed position on.
     *
     * @param mayFillDisk whether its log may use the last part of the disk, as the cluster records do
     * @throws UnknownFormat when an intact file has a format version that is not known
     * @throws IOException when a file could not be opened, which says nothing about damage
     */
    static Replica open(LogShared logShared, StoreShared shared, Path directory, ReplicaId id, boolean mayFillDisk,
                        ShardIndex index) throws IOException {
        return open(new ReplicaPlace(logShared, shared, directory, id, mayFillDisk, index));
    }

    /** The same. Its log is the newest one of the replica from then on. */
    static Replica open(ReplicaPlace place) throws IOException {
        Replica opened = openFound(place);
        if (opened.log != null) {
            place.logs().open().put(opened.log);
        }
        return opened;
    }

    private static Replica openFound(ReplicaPlace place) throws IOException {
        if (!place.disk().exists(place.directory())) {
            return new Replica(place, ReplicaReport.missing(), null, null, null);
        }
        Manifest manifest;
        try {
            manifest = readManifest(place);
        } catch (Damaged e) {
            return damaged(place, ReplicaReport.Part.MANIFEST, e);
        }
        return open(place, manifest, Set.of());
    }

    private static Manifest readManifest(ReplicaPlace place) throws IOException {
        Path path = place.manifest();
        Manifest manifest = Manifest.decode(VersionedFile.read(place.disk(), place.stores().background(), path,
                Manifest.KIND), path);
        if (!manifest.id().equals(place.id())) {
            throw new Damaged(path, VersionedFile.HEADER, "it belongs to another replica");
        }
        return manifest;
    }

    /**
     * Opens what a manifest names, whether it is on disk yet or not.
     *
     * @param inUse the numbers of older segments whose files views still read, so {@code start} leaves them
     */
    private static Replica open(ReplicaPlace place, Manifest manifest, Set<Long> inUse) throws IOException {
        List<Segment> segments = new ArrayList<>();
        ShardLog log = null;
        ShardStore store = null;
        try {
            for (Manifest.Segment described : manifest.segments()) {
                segments.add(openSegment(place.stores(), place.segments().resolve(Long.toString(described.number())),
                        manifest.dimension(), described));
            }
            AtomicLong number = new AtomicLong(manifest.number());
            log = ShardLog.open(place.logs(), place.directory(), place.id(), new LogScan.Manifest(manifest.number(),
                    manifest.firstLogFile(), manifest.flushed()), number::get, place.mayFillDisk());
            if (log.report().state() == LogReport.State.DAMAGED) {
                Replica found = new Replica(place, ReplicaReport.of(log.report()), log, null, null);
                segments.forEach(Segment::release);
                return found;
            }
            store = new ShardStore(place, manifest, segments, log, number, inUse);
            if (place.stores().settings().has(Mistake.NO_MEMORY_AFTER_OPENING_STORE)) {
                throw new OutOfMemoryError("for a test");
            }
            Replica opened = new Replica(place, ReplicaReport.of(log.report()), log, store, manifest.state());
            place.stores().opened(store); // Last, because nothing may fail after it.
            segments.forEach(Segment::release); // The store holds them too.
            return opened;
        } catch (IOException | RuntimeException | Error e) {
            if (store != null) {
                store.close();
            }
            segments.forEach(Segment::release);
            if (log != null) {
                log.abandon(); // Without a sync, because it wrote nothing. The next start syncs it.
            }
            if (e instanceof Damaged damage) {
                return damaged(place, ReplicaReport.Part.SEGMENTS, damage);
            }
            throw e;
        }
    }

    private static Replica damaged(ReplicaPlace place, ReplicaReport.Part part, Damaged damage) {
        return new Replica(place, ReplicaReport.damaged(part, damage),
                ShardLog.unusable(place.logs(), place.directory(), place.id(), damage), null, null);
    }

    /** Opens a segment, and checks that its files are those that the manifest names. */
    static Segment openSegment(StoreShared shared, Path at, int dimension, Manifest.Segment described)
            throws IOException {
        long deadline = shared.background().nanoTime() + shared.settings().lookupNanos();
        Segment segment = Segment.open(shared.disk(), shared.background(), shared.cache(), at, dimension, deadline);
        try {
            if (segment.rows() != described.rows()) {
                throw new Damaged(at, 0, "it has " + segment.rows() + " rows, the manifest names " + described.rows());
            }
            for (BlockFileType type : Segment.TYPES) {
                BlockFile file = segment.file(type);
                Manifest.File wanted = described.files().stream().filter(f -> f.type() == type).findFirst()
                        .orElseThrow(() -> new Damaged(at, 0, "the manifest does not name the file "
                                + type.fileName()));
                if (file.fileSize() != wanted.size() || file.checksum() != wanted.checksum()) {
                    throw new Damaged(file.path(), 0, "it is not the file that the manifest names");
                }
            }
            return segment;
        } catch (IOException | RuntimeException e) {
            segment.release();
            throw e;
        }
    }

    // ---- Starting over ----

    /**
     * Empties the replica, whatever is wrong with it, and keeps only its file {@code state} (DES-005, Snapshots).
     * Its log then begins with entry 1. The caller goes on with what this returns, as after an opening. Views of
     * the old store stay valid when the store was open until now. {@code replication} applies and appends nothing
     * while this runs.
     *
     * <p>The manifest may be damaged, so the caller says what the shard is, as for a new replica.
     *
     * @return the empty replica. This one and its store and log are closed
     * @throws LogFailed when nobody knows whether the replica is empty after the next start
     * @throws IOException when it failed for another reason. The replica is as it was, and the same call may be
     *     made again
     * @throws IllegalStateException when the storage is closed
     */
    public Replica clear(long collection, int dimension, long low, long high) throws IOException {
        if (log == null) {
            throw new IllegalStateException("there is no replica " + place.id());
        }
        return place.logs().open().during(() -> clearNow(collection, dimension, low, high));
    }

    private Replica clearNow(long collection, int dimension, long low, long high) throws IOException {
        if (store != null) {
            return store.clear(emptyOne(collection, dimension, low, high, 1));
        }
        long lastManifest = 0;
        long next = 1;
        try {
            Manifest found = readManifest(place);
            lastManifest = found.number();
            next = found.nextSegment();
        } catch (Damaged e) {
            // Then the log files and the segments on disk say which numbers were used.
        }
        return replace(place, log, lastManifest, emptyOne(collection, dimension, low, high,
                Math.max(next, unusedNumber(place))), Set.of());
    }

    private Manifest emptyOne(long collection, int dimension, long low, long high, long nextSegment) {
        return new Manifest(0, place.id(), collection, dimension, low, high, 0, 0, 0, 0, new byte[0], List.of(),
                nextSegment, 0);
    }

    /** A number above every one that a directory of a segment has. Makes the directory above them if it is gone. */
    static long unusedNumber(ReplicaPlace place) throws IOException {
        Disk disk = place.disk();
        if (!disk.exists(place.segments())) {
            disk.createDirectory(place.segments());
            disk.syncDirectory(place.directory());
        }
        return disk.list(place.segments()).stream().filter(LogFormat::isNumber).mapToLong(Long::parseLong).max()
                .orElse(0) + 1;
    }

    /**
     * Puts a manifest, with everything it names, in the place of what a replica has. The segments are on disk
     * already. The new log and store are opened before the manifest is written, so hardly anything can fail after.
     *
     * @param lastManifest the highest number of a manifest of this replica that is known
     * @param content the manifest, but for its number and its first log file
     * @param inUse the numbers of older segments whose files views still read
     * @throws LogFailed see {@link ShardLog#replaceBy}; then the files of both stay
     */
    static Replica replace(ReplicaPlace place, ShardLog old, long lastManifest, Manifest content, Set<Long> inUse)
            throws IOException {
        Replica[] next = {null};
        try {
            old.replaceBy(content.flushed(), content.term(), lastManifest, (number, logFile) -> {
                Manifest manifest = content.with(number, logFile);
                byte[] bytes = manifest.encode();
                next[0] = open(place, manifest, inUse);
                if (next[0].store == null) {
                    throw next[0].report.damage();
                }
                VersionedFile.replace(place.disk(), place.manifest(), Manifest.KIND, bytes,
                        place.stores().settings().mistakes());
                place.logs().open().put(next[0].log); // No other log of it is told of or writes its state now.
            });
        } catch (IOException | RuntimeException | Error e) {
            if (next[0] != null) {
                next[0].abandon();
            }
            throw e;
        }
        return next[0];
    }

    /** Gives up a replica that was opened and not used. Nothing on disk changes. */
    void abandon() {
        if (store != null) {
            store.close();
        }
        if (log != null) {
            place.logs().open().remove(log);
            log.abandon();
        }
    }
}
