package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;

/**
 * A new checkpoint of the index of one shard replica, while it is written (DES-005, Work for the index). The old one
 * stays until {@link #finish}, which puts this one in its place as a whole. Closing before that deletes what was
 * written. For one thread.
 */
public final class CheckpointFile implements AutoCloseable {

    /** The directory of the index in that of its replica. */
    static final String DIRECTORY = "index";

    private final ShardStore store;
    private final Disk disk;
    private final Path directory;
    private final BlockFileWriter writer;
    private boolean closed;

    CheckpointFile(ShardStore store, Disk disk, Path replica) throws IOException {
        this.store = store;
        this.disk = disk;
        this.directory = replica.resolve(DIRECTORY);
        if (!disk.exists(directory)) {
            disk.createDirectory(directory);
        }
        disk.syncDirectory(replica); // Also when it was there: the run that made it may have ended just then.
        this.writer = new BlockFileWriter(disk, pathIn(replica), BlockFileType.CHECKPOINT, FileId.random());
    }

    static Path pathIn(Path replica) {
        return replica.resolve(DIRECTORY).resolve(BlockFileType.CHECKPOINT.fileName());
    }

    /** Adds bytes at the end. */
    public void append(MemorySegment bytes) throws IOException {
        writer.append(bytes);
    }

    /**
     * Makes this the checkpoint of the replica. When it returns, the checkpoint survives a power loss.
     *
     * <p>The caller does not close, clear or fill the replica while this runs. Its directory may belong to another
     * store after that.
     *
     * @throws IOException when it failed. The old checkpoint or this one is there, each of them whole
     * @throws IllegalStateException when the store is closed already
     */
    public void finish() throws IOException {
        if (!store.isOpen()) {
            throw new IllegalStateException("the store is closed");
        }
        writer.finish();
        disk.syncDirectory(directory);
    }

    @Override
    public void close() throws IOException {
        if (!closed) {
            closed = true;
            try {
                writer.close();
            } finally {
                store.checkpointEnded();
            }
        }
    }
}
