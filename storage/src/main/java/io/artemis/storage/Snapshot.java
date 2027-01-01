package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * A manifest and the files it names, for a replica on another node (DES-005, Snapshots). The files stay until it
 * is closed, whatever a flush, a compaction or a split does meanwhile. The caller closes it before it closes the
 * store, or before it opens the replica again. The caller decides how fast it reads. For one thread.
 */
public final class Snapshot implements AutoCloseable {

    private record Source(SnapshotFile file, BlockFile from) {
    }

    private final byte[] manifest;
    private final ShardStore.Base base;
    private final List<Source> sources = new ArrayList<>();
    private final Arena arena = Arena.ofShared(); // Another thread may close it.
    private final MemorySegment block = arena.allocate(BlockFormat.BLOCK, Long.BYTES);
    private boolean closed;

    /** It takes over the base. */
    Snapshot(Manifest manifest, ShardStore.Base base) throws IOException {
        this.manifest = manifest.encode();
        this.base = base;
        for (StoreParts.Part part : base.segments()) {
            for (Manifest.File file : part.files()) {
                sources.add(new Source(new SnapshotFile(part.number(), file.type(), file.size(), file.checksum()),
                        part.segment().file(file.type())));
            }
        }
    }

    /** The manifest, for {@link ShardStore#receiveSnapshot}. */
    public byte[] manifest() {
        return manifest.clone();
    }

    /** The files that the manifest names. */
    public List<SnapshotFile> files() {
        return sources.stream().map(Source::file).toList();
    }

    /**
     * Reads a piece of a file, past the cache. Only bytes whose checksum was right are given.
     *
     * @return the number of bytes, fewer than {@code target} has room for only at the end of the file
     * @throws Damaged when a block of this piece is not what was written
     * @throws IllegalArgumentException when the snapshot has no such file, or the offset is not in it
     */
    public int read(SnapshotFile file, long offset, MemorySegment target) throws IOException {
        if (closed) {
            throw new IllegalStateException("the snapshot is closed");
        }
        Source source = sources.stream().filter(s -> s.file().equals(file)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("the snapshot has no file " + file));
        if (offset < 0 || offset > file.size()) {
            throw new IllegalArgumentException("offset is " + offset + ", must be 0 to " + file.size());
        }
        int length = (int) Math.min(Math.min(target.byteSize(), Integer.MAX_VALUE), file.size() - offset);
        for (int done = 0; done < length; ) {
            done += source.from().readRaw(offset + done, target.asSlice(done, length - done), block);
        }
        return length;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            base.close();
            arena.close();
        }
    }
}
