package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Builds the directory of the second replica of a split (DES-005, Split). It holds the files of the first one
 * under names of its own, so each replica deletes them when it likes.
 */
final class SecondDirectory {

    private final ReplicaPlace first;
    private final ReplicaPlace second;
    private final Disk disk;

    SecondDirectory(ReplicaPlace first, ReplicaPlace second) {
        this.first = first;
        this.second = second;
        this.disk = first.disk();
    }

    /**
     * Writes everything under a temporary name, syncs it and gives it its name. The caller syncs the directories
     * above. When this throws, no directory has the name.
     *
     * @param manifest the manifest of the second replica. Its log begins after the position in there
     */
    void write(Manifest manifest, byte[] stateFile) throws IOException {
        Path shard = second.directory().getParent();
        if (!disk.exists(shard)) {
            disk.createDirectory(shard);
        }
        Path unfinished = shard.resolve(second.id().replica() + LogFormat.UNFINISHED);
        Trash trash = first.stores().trash();
        trash.deleteTree(unfinished); // From a crash during an earlier try.
        boolean early = first.stores().settings().has(Mistake.SPLIT_RENAMED_BEFORE_SYNC);
        try {
            disk.createDirectory(unfinished);
            LogSettings logs = second.logs().settings();
            ShardLog.create(second.logs(), unfinished, second.id(), manifest.firstLogFile(), manifest.flushed() + 1,
                    manifest.term(), manifest.number());
            VersionedFile.replace(disk, unfinished.resolve(ShardLog.STATE_FILE), ShardLog.STATE, stateFile,
                    logs.mistakes());
            VersionedFile.replace(disk, unfinished.resolve(ShardStore.MANIFEST_FILE), Manifest.KIND,
                    manifest.encode(), logs.mistakes());
            link(manifest, unfinished);
            if (early) {
                disk.rename(unfinished, second.directory());
            }
            sync(manifest, early ? second.directory() : unfinished);
            if (!early) {
                disk.rename(unfinished, second.directory());
            }
        } catch (IOException | RuntimeException | Error e) {
            trash.deleteTree(unfinished);
            throw e;
        }
    }

    private void link(Manifest manifest, Path to) throws IOException {
        Path segments = to.resolve(ShardStore.SEGMENTS_DIRECTORY);
        disk.createDirectory(segments);
        for (Manifest.Segment segment : manifest.segments()) {
            String number = Long.toString(segment.number());
            disk.createDirectory(segments.resolve(number));
            for (Manifest.File file : segment.files()) {
                String name = file.type().fileName();
                disk.link(first.segments().resolve(number).resolve(name), segments.resolve(number).resolve(name));
            }
        }
    }

    /** The files were synced when they were written. What is new are their names. */
    private void sync(Manifest manifest, Path directory) throws IOException {
        Path segments = directory.resolve(ShardStore.SEGMENTS_DIRECTORY);
        for (Manifest.Segment segment : manifest.segments()) {
            disk.syncDirectory(segments.resolve(Long.toString(segment.number())));
        }
        disk.syncDirectory(segments);
        disk.syncDirectory(directory);
    }
}
