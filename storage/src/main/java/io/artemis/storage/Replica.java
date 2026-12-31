package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One shard replica on this node, as it was opened: its log, its store and what was found.
 *
 * @param report what was found
 * @param log null when the replica is missing; when something is damaged, only its {@code state} can be used
 * @param store null when the replica is missing or damaged
 * @param state the state of {@code replication} at the flushed position, null without a store
 */
public record Replica(ReplicaReport report, ShardLog log, ShardStore store, byte[] state) {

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
     * @throws LogFailed when a sync of the log failed after something else did; nobody may open it again
     * @throws UnknownFormat when an intact file has a format version that is not known
     * @throws IOException when a file could not be opened, which says nothing about damage
     */
    static Replica open(LogShared logShared, StoreShared shared, Path directory, ReplicaId id, boolean mayFillDisk,
                        ShardIndex index) throws IOException {
        Disk disk = shared.disk();
        if (!disk.exists(directory)) {
            return new Replica(ReplicaReport.missing(), null, null, null);
        }
        Manifest manifest;
        Path path = directory.resolve(ShardStore.MANIFEST_FILE);
        try {
            manifest = Manifest.decode(VersionedFile.read(disk, shared.background(), path, Manifest.KIND), path);
            if (!manifest.id().equals(id)) {
                throw new Damaged(path, VersionedFile.HEADER, "it belongs to another replica");
            }
        } catch (Damaged e) {
            return damaged(logShared, directory, id, ReplicaReport.Part.MANIFEST, e);
        }
        List<Segment> segments = new ArrayList<>();
        ShardLog log = null;
        try {
            for (Manifest.Segment described : manifest.segments()) {
                segments.add(open(shared, directory, manifest.dimension(), described));
            }
            AtomicLong number = new AtomicLong(manifest.number());
            log = ShardLog.open(logShared, directory, id, new LogScan.Manifest(manifest.number(),
                    manifest.firstLogFile(), manifest.flushed()), number::get, mayFillDisk);
            if (log.report().state() == LogReport.State.DAMAGED) {
                segments.forEach(Segment::release);
                return new Replica(ReplicaReport.of(log.report()), log, null, null);
            }
            ShardStore store = new ShardStore(shared, directory, manifest, segments, log, number, index);
            return new Replica(ReplicaReport.of(log.report()), log, store, manifest.state());
        } catch (IOException | RuntimeException e) {
            segments.forEach(Segment::release);
            if (log != null) {
                try {
                    log.close(); // It syncs what an earlier run of the node wrote.
                } catch (LogFailed failed) {
                    failed.addSuppressed(e);
                    throw failed; // It counts more than any other error, and it must not be tried again (ADR-016).
                } catch (IOException second) {
                    e.addSuppressed(second);
                }
            }
            if (e instanceof Damaged damage) {
                return damaged(logShared, directory, id, ReplicaReport.Part.SEGMENTS, damage);
            }
            throw e;
        }
    }

    private static Replica damaged(LogShared shared, Path directory, ReplicaId id, ReplicaReport.Part part,
                                   Damaged damage) {
        return new Replica(ReplicaReport.damaged(part, damage), ShardLog.unusable(shared, directory, id, damage), null,
                null);
    }

    /** Opens a segment, and checks that its files are those that the manifest names. */
    private static Segment open(StoreShared shared, Path directory, int dimension, Manifest.Segment described)
            throws IOException {
        Path at = directory.resolve(ShardStore.SEGMENTS_DIRECTORY).resolve(Long.toString(described.number()));
        long deadline = shared.background().nanoTime() + shared.settings().lookupNanos();
        Segment segment = Segment.open(shared.disk(), shared.background(), shared.cache(), at, dimension, deadline);
        try {
            if (segment.rows() != described.rows()) {
                throw new Damaged(at, 0, "it has " + segment.rows() + " rows, the manifest names " + described.rows());
            }
            for (BlockFileType type : List.of(BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS)) {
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
}
