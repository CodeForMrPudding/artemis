package io.artemis.storage;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Looks at the format version of every file that the replicas of a node use, before the start changes anything
 * (DES-005, Opening a shard). A newer version of Artemis may know what this one would delete.
 */
final class FormatCheck {

    /** Each waits for small reads, so more threads than cores help. */
    private static final int THREADS = 16;

    private final Disk disk;
    private final Background background;

    FormatCheck(Disk disk, Background background) {
        this.disk = disk;
        this.background = background;
    }

    /**
     * @param shards the directory of all shards
     * @throws UnknownFormat when an intact file has a version that is not known
     * @throws IOException when a file could not be opened, so that nobody knows its version
     */
    void check(Path shards, List<ReplicaId> replicas) throws IOException {
        List<Callable<Void>> checks = new ArrayList<>();
        for (ReplicaId id : replicas) {
            checks.add(() -> {
                check(Storage.directoryOf(shards, id), id);
                return null;
            });
        }
        try (ExecutorService threads = Executors.newFixedThreadPool(THREADS,
                Thread.ofPlatform().daemon().name("storage-check-", 0).factory())) {
            for (Future<Void> done : threads.invokeAll(checks)) {
                done.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("the start was interrupted", e);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case IOException cause -> throw cause;
                case RuntimeException cause -> throw cause;
                case Error cause -> throw cause;
                default -> throw new IllegalStateException(e.getCause());
            }
        }
    }

    private interface Look {
        void run() throws IOException;
    }

    /** Damage does not stop the node: the opening of the replica reports it. */
    private static void unlessDamaged(Look look) throws IOException {
        try {
            look.run();
        } catch (Damaged | NoSuchFileException e) {
            // See above.
        }
    }

    private void check(Path replica, ReplicaId id) throws IOException {
        unlessDamaged(() -> VersionedFile.read(disk, background, replica.resolve(ShardLog.STATE_FILE), ShardLog.STATE));
        unlessDamaged(() -> {
            Path path = replica.resolve(ShardStore.MANIFEST_FILE);
            Manifest manifest = Manifest.decode(VersionedFile.read(disk, background, path, Manifest.KIND), path);
            for (Manifest.Segment segment : manifest.segments()) {
                Path directory = replica.resolve(ShardStore.SEGMENTS_DIRECTORY).resolve(Long.toString(segment.number()));
                for (BlockFileType type : Segment.TYPES) {
                    unlessDamaged(() -> BlockFile.checkHeader(disk, background, directory.resolve(type.fileName()), type));
                }
            }
        });
        unlessDamaged(() -> {
            Path log = replica.resolve(ShardLog.LOG_DIRECTORY);
            for (String name : disk.list(log)) {
                if (LogFormat.isNumber(name)) {
                    unlessDamaged(() -> {
                        try (LogFileReader reader = new LogFileReader(disk, background, log.resolve(name), id,
                                Long.parseLong(name), LogFormat.PAGE)) {
                            reader.firstPage();
                        }
                    });
                }
            }
        });
    }
}
