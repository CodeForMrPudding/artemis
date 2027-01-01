package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * An open block file. Its header and its list of checksums were checked, and the list stays in memory.
 * Safe for any number of threads.
 */
final class BlockFile implements AutoCloseable {

    private final Path path;
    private final Background background;
    private final Disk.File file;
    private final BlockFileType type;
    private final FileId id;
    private final long contentSize;
    private final int[] checksums;
    private final int checksum;

    private BlockFile(Path path, Background background, Disk.File file, BlockFileType type,
                      BlockFormat.Header header, int[] checksums) {
        this.path = path;
        this.background = background;
        this.file = file;
        this.type = type;
        this.id = header.id();
        this.contentSize = header.contentSize();
        this.checksum = header.checksum();
        this.checksums = checksums;
    }

    /**
     * Opens a file and checks everything but its blocks, which are checked as they are read.
     *
     * @throws Damaged when the file is missing, or its header or list is not what was written
     * @throws UnknownFormat when an intact file has another version
     */
    static BlockFile open(Disk disk, Background background, Path path, BlockFileType type) throws IOException {
        Disk.File file;
        try {
            file = disk.open(path);
        } catch (NoSuchFileException e) {
            throw new Damaged(path, 0, "the file is missing", e);
        }
        try (Arena arena = disk.memory()) {
            long size = file.size();
            if (size < BlockFormat.HEADER) {
                throw new Damaged(path, size, "the file ends inside its header");
            }
            MemorySegment bytes = arena.allocate(BlockFormat.HEADER, Long.BYTES);
            CheckedRead.fill(file, path, background, bytes, 0);
            BlockFormat.Header header = BlockFormat.decodeHeader(bytes, path, type, size);
            int[] checksums = new int[BlockFormat.blocks(header.contentSize())];
            MemorySegment list = arena.allocate(Integer.BYTES * (long) checksums.length, Long.BYTES);
            long listAt = BlockFormat.HEADER + header.contentSize();
            CheckedRead.fill(file, path, background, list, listAt);
            if (BlockFormat.checksumOfList(header.id(), list) != header.listChecksum()) {
                throw new Damaged(path, listAt, "the list of checksums does not match its own checksum");
            }
            for (int i = 0; i < checksums.length; i++) {
                checksums[i] = list.get(RecordCodec.U32, Integer.BYTES * (long) i);
            }
            return new BlockFile(path, background, file, type, header, checksums);
        } catch (IOException | RuntimeException | Error e) {
            try {
                file.close();
            } catch (IOException second) {
                e.addSuppressed(second);
            }
            if (e instanceof NoSuchFileException) {
                throw new Damaged(path, 0, "the file is missing", e);
            }
            throw e;
        }
    }

    Path path() {
        return path;
    }

    BlockFileType type() {
        return type;
    }

    FileId id() {
        return id;
    }

    long contentSize() {
        return contentSize;
    }

    /** The size of the whole file. */
    long fileSize() {
        return BlockFormat.fileSize(contentSize);
    }

    /** The checksum of the header. It covers the checksums of all blocks, so it stands for the whole file. */
    int checksum() {
        return checksum;
    }

    int blocks() {
        return checksums.length;
    }

    /** The bytes of a block, fewer than 64 KiB only for the last one. */
    int length(int block) {
        return (int) Math.min(BlockFormat.BLOCK, contentSize - (long) block * BlockFormat.BLOCK);
    }

    private static long offset(int block) {
        return BlockFormat.HEADER + (long) block * BlockFormat.BLOCK;
    }

    /**
     * Reads a block and checks it. Bytes of {@code target} after a short block become zeros.
     *
     * @throws Damaged when it cannot be read twice, or its checksum does not match
     */
    void read(int block, MemorySegment target) throws IOException {
        MemorySegment bytes = target.asSlice(0, length(block));
        try {
            CheckedRead.fill(file, path, background, bytes, offset(block));
        } catch (NoSuchFileException e) {
            throw new Damaged(path, offset(block), "the file is missing", e);
        }
        if (!matches(block, bytes)) {
            throw new Damaged(path, offset(block), "the checksum of block " + block + " does not match");
        }
        target.asSlice(bytes.byteSize()).fill((byte) 0);
    }

    /** Reads following blocks with one read and checks none of them. Whether all of it could be read. */
    boolean readUnchecked(int firstBlock, MemorySegment target) {
        try {
            return file.read(target, offset(firstBlock)) == target.byteSize();
        } catch (IOException e) {
            return false; // The reader that needs a block reads it again, and reports what is wrong.
        }
    }

    boolean matches(int block, MemorySegment bytes) {
        return BlockFormat.checksumOfBlock(new Checksum(), id, block, bytes) == checksums[block];
    }

    /** Closes the file. No read may be running. */
    @Override
    public void close() throws IOException {
        file.close();
    }
}
