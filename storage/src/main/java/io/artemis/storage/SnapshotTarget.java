package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.List;

/**
 * A snapshot that arrives from another node (DES-005, Snapshots). Until {@link #finish} succeeds, the replica
 * stays as it was. Nothing that the sender says is used before it was checked, and it names no file on this disk.
 * For one thread.
 */
public final class SnapshotTarget implements AutoCloseable {

    private final ShardStore store;
    private final Disk disk;
    private final Trash trash;
    private final Path incoming;
    private final Manifest manifest;

    /** Only the last written file is open, because a snapshot may have thousands. */
    private Path openPath;
    private Disk.File open;
    /** Whether a write or sync failed. What arrived may not be on disk then, so it is never used. */
    private boolean failed;
    private boolean closed;

    /** @param manifest the one of the sender, checked */
    SnapshotTarget(ShardStore store, Disk disk, Trash trash, Path incoming, Manifest manifest) throws IOException {
        this.store = store;
        this.disk = disk;
        this.trash = trash;
        this.incoming = incoming;
        this.manifest = manifest;
        try {
            disk.createDirectory(incoming);
            for (int i = 0; i < manifest.segments().size(); i++) {
                disk.createDirectory(directory(i));
            }
        } catch (IOException | RuntimeException | Error e) {
            trash.deleteTree(incoming);
            throw e;
        }
    }

    Manifest manifest() {
        return manifest;
    }

    /** Where the files of a segment arrive, by its place in the manifest. */
    Path directory(int segment) {
        return incoming.resolve(Integer.toString(segment + 1));
    }

    /**
     * Writes a piece of a file. Pieces may come in any order, and one that comes twice replaces itself.
     *
     * @param file the file, as the manifest names it
     * @throws CorruptRecordException when the manifest names no such file, or the piece ends after the size it
     *     names
     * @throws DiskFull when there is no more space
     * @throws IOException when the disk failed. After this and the one before it, {@link #finish} fails too
     */
    public void write(SnapshotFile file, long offset, MemorySegment bytes) throws IOException {
        checkOpen();
        Path path = pathOf(file);
        if (offset < 0 || bytes.byteSize() > file.size() || offset > file.size() - bytes.byteSize()) {
            throw new CorruptRecordException("a piece of " + bytes.byteSize() + " bytes at " + offset
                    + " does not fit a file of " + file.size() + " bytes");
        }
        boolean wasFailed = failed;
        failed = true;
        if (!path.equals(openPath)) {
            closeFile();
            open = disk.exists(path) ? disk.openToWrite(path) : disk.create(path);
            openPath = path;
        }
        try {
            open.write(bytes, offset);
        } catch (IOException e) {
            throw DiskFull.orSame(e, disk, path, bytes.byteSize());
        }
        failed = wasFailed;
    }

    private Path pathOf(SnapshotFile file) throws CorruptRecordException {
        List<Manifest.Segment> segments = manifest.segments();
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i).number() == file.segment()
                    && segments.get(i).files().contains(new Manifest.File(file.type(), file.size(), file.checksum()))) {
                return directory(i).resolve(file.type().fileName());
            }
        }
        throw new CorruptRecordException("the manifest of the snapshot does not name " + file);
    }

    /** Syncs the file that is open, because closing it alone could hide a failed write. */
    private void closeFile() throws IOException {
        if (open != null) {
            Disk.File last = open;
            open = null;
            openPath = null;
            try (last) {
                last.sync();
            }
        }
    }

    /**
     * Checks everything that arrived, and puts it in the place of all that the replica has, its log too. The log
     * then begins after the position of the snapshot, so entries after it that were here are gone as well. The
     * caller goes on with what this returns, as after an opening: it syncs the log, calls
     * {@link ShardLog#startFileAt} and then {@link ShardStore#start}. Views of the old store stay valid.
     *
     * <p>{@code replication} applies and appends nothing while this runs, as for {@link ShardStore#split}. An
     * entry applied after the last look at the position would be lost with the old store.
     *
     * @return the replica with the snapshot. The store and the log before it are closed
     * @throws CorruptRecordException when something is missing or wrong
     * @throws LogFailed when nobody knows whether the snapshot counts after the next start
     * @throws IOException when it failed for another reason. After this and the first one, the old store and
     *     its log go on. The caller closes this target, and the transfer starts again with a new one
     */
    public Replica finish() throws IOException {
        checkOpen();
        if (failed) {
            throw new IOException("a file of the snapshot in " + incoming + " could not be written");
        }
        failed = true; // Until this succeeds.
        closeFile();
        Replica filled = store.replaceBy(this);
        closed = true;
        store.transferEnded();
        return filled; // Its start deletes what is left of `incoming/`.
    }

    /** Checks the files of every segment against the manifest, and the rows against its counts. */
    void check() throws IOException {
        long records = 0;
        long bytes = 0;
        for (int i = 0; i < manifest.segments().size(); i++) {
            ShardStore.Usage usage = store.checkArrived(directory(i), manifest, manifest.segments().get(i));
            records += usage.records();
            bytes += usage.bytes();
        }
        if (records != manifest.records() || bytes != manifest.bytes()) {
            throw new CorruptRecordException("the snapshot has " + records + " records with " + bytes
                    + " bytes, its manifest says " + manifest.records() + " with " + manifest.bytes());
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("the snapshot was closed");
        }
        if (!store.isOpen()) {
            throw new IllegalStateException("the store that the snapshot is for was closed");
        }
    }

    /**
     * Before {@link #finish} succeeded, this gives the snapshot up and deletes what arrived. When the store was
     * closed meanwhile, the next one does that, because the directory may belong to its own transfer already.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (open != null) {
                open.close();
            }
        } catch (IOException e) {
            // Nothing needs the file any more.
        }
        if (store.isOpen()) {
            trash.deleteTree(incoming);
        }
        store.transferEnded();
    }
}
