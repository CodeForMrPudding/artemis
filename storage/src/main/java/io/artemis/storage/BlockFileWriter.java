package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Writes one block file from start to end (DES-005, Block files). The file has the ending {@code .tmp}
 * until {@link #finish}, so a file with its final name is complete. Closing before that deletes it.
 *
 * <p>For one thread, the one that made it.
 */
final class BlockFileWriter implements AutoCloseable {

    /** How much is gathered for one write. */
    private static final int BUFFER = 16 * BlockFormat.BLOCK;

    private final Disk disk;
    private final Path path;
    private final Path unfinished;
    private final BlockFileType type;
    private final FileId id;
    private final Arena arena = Arena.ofConfined();
    private final MemorySegment buffer = arena.allocate(BUFFER, Long.BYTES);
    private final MemorySegment number = arena.allocate(Long.BYTES, Long.BYTES);
    private final Checksum checksum = new Checksum();
    private final Disk.File file;
    private int[] checksums = new int[64];
    private int blocks;
    private int buffered;
    private long written;
    private boolean finished;
    /** Whether a write or sync failed. The data may be lost then, so the file is never finished. */
    private boolean failed;
    private boolean closed;

    BlockFileWriter(Disk disk, Path path, BlockFileType type, FileId id) throws IOException {
        this.disk = disk;
        this.path = path;
        this.unfinished = path.resolveSibling(path.getFileName() + LogFormat.UNFINISHED);
        this.type = type;
        this.id = id;
        try {
            if (disk.exists(unfinished)) {
                disk.delete(unfinished);
            }
            file = disk.create(unfinished);
        } catch (IOException | RuntimeException e) {
            arena.close();
            throw e;
        }
    }

    FileId id() {
        return id;
    }

    /** The bytes of content so far. */
    long position() {
        return written + buffered;
    }

    void append(MemorySegment bytes) throws IOException {
        checkOpen();
        if (bytes.byteSize() > BlockFormat.LARGEST_CONTENT - position()) {
            throw new IllegalArgumentException("the file would have more than " + BlockFormat.LARGEST_CONTENT + " bytes");
        }
        for (long at = 0; at < bytes.byteSize(); ) {
            int length = (int) Math.min(BUFFER - buffered, bytes.byteSize() - at);
            MemorySegment.copy(bytes, at, buffer, buffered, length);
            buffered += length;
            at += length;
            if (buffered == BUFFER) {
                writeBuffer();
            }
        }
    }

    void append(long value) throws IOException {
        checkOpen();
        number.set(RecordCodec.I64, 0, value);
        append(number);
    }

    /** Appends zeros until the content is a multiple of {@code size}, which divides a block. */
    void padTo(int size) throws IOException {
        long rest = position() % size;
        if (rest > 0) {
            append(LogFormat.zeros().asSlice(0, size - rest));
        }
    }

    private void writeBuffer() throws IOException {
        for (int at = 0; at < buffered; at += BlockFormat.BLOCK) {
            if (blocks == checksums.length) {
                checksums = Arrays.copyOf(checksums, 2 * blocks);
            }
            checksums[blocks] = BlockFormat.checksumOfBlock(checksum, id, blocks,
                    buffer.asSlice(at, Math.min(BlockFormat.BLOCK, buffered - at)));
            blocks++;
        }
        write(buffer.asSlice(0, buffered), BlockFormat.HEADER + written);
        written += buffered;
        buffered = 0;
    }

    private void write(MemorySegment bytes, long offset) throws IOException {
        try {
            file.write(bytes, offset);
        } catch (IOException e) {
            failed = true;
            if (disk.freeBytes(path.getParent()) < bytes.byteSize()) {
                DiskFull full = new DiskFull("the disk of " + path + " became full");
                full.addSuppressed(e);
                throw full;
            }
            throw e;
        }
    }

    /**
     * Writes what is left, syncs the file and gives it its final name. The caller syncs the directory,
     * once for all files it made there.
     */
    void finish() throws IOException {
        checkOpen();
        if (buffered > 0) {
            writeBuffer();
        }
        try (Arena end = Arena.ofConfined()) {
            MemorySegment list = end.allocate(Integer.BYTES * (long) blocks, Long.BYTES);
            for (int i = 0; i < blocks; i++) {
                list.set(RecordCodec.U32, Integer.BYTES * (long) i, checksums[i]);
            }
            write(list, BlockFormat.HEADER + written);
            write(BlockFormat.encodeHeader(end, type,
                    new BlockFormat.Header(id, written, BlockFormat.checksumOfList(id, list))), 0);
        }
        try {
            file.sync();
            disk.rename(unfinished, path);
        } catch (IOException e) {
            failed = true;
            throw e;
        }
        finished = true;
    }

    private void checkOpen() {
        if (closed || finished || failed) {
            throw new IllegalStateException("the file " + path.getFileName() + " takes no more bytes");
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        arena.close();
        try {
            file.close();
        } finally {
            if (!finished && disk.exists(unfinished)) {
                disk.delete(unfinished);
            }
        }
    }
}
