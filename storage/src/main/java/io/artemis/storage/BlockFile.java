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
            BlockFormat.Header header = readHeader(file, path, background, arena, type);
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

    private static BlockFormat.Header readHeader(Disk.File file, Path path, Background background, Arena arena,
                                                 BlockFileType type) throws IOException {
        long size = file.size();
        if (size < BlockFormat.HEADER) {
            throw new Damaged(path, size, "the file ends inside its header");
        }
        MemorySegment bytes = arena.allocate(BlockFormat.HEADER, Long.BYTES);
        CheckedRead.fill(file, path, background, bytes, 0);
        return BlockFormat.decodeHeader(bytes, path, type, size);
    }

    /**
     * Reads only the header of a file.
     *
     * @throws Damaged when it is not what was written
     * @throws UnknownFormat when an intact file has another version
     */
    static void checkHeader(Disk disk, Background background, Path path, BlockFileType type) throws IOException {
        try (Disk.File file = disk.open(path); Arena arena = disk.memory()) {
            readHeader(file, path, background, arena, type);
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
        fill(bytes, offset(block));
        if (!matches(block, bytes)) {
            throw new Damaged(path, offset(block), "the checksum of block " + block + " does not match");
        }
        target.asSlice(bytes.byteSize()).fill((byte) 0);
    }

    /**
     * Reads bytes of the file as they are on disk, the header and the list too. Each part is checked first.
     *
     * @param offset a place in the file before its end
     * @param buffer room for one block
     * @return how many bytes it read, at least one. They end with their block, the header or the list
     * @throws Damaged when they are not what was written
     */
    int readRaw(long offset, MemorySegment target, MemorySegment buffer) throws IOException {
        long inContent = offset - BlockFormat.HEADER;
        if (inContent < 0) {
            MemorySegment header = buffer.asSlice(0, BlockFormat.HEADER);
            fill(header, 0);
            if (BlockFormat.decodeHeader(header, path, type, fileSize()).checksum() != checksum) {
                throw new Damaged(path, 0, "the header is not the one that was there when the file was opened");
            }
            return copy(header, offset, target);
        }
        if (inContent < contentSize) {
            int block = (int) (inContent / BlockFormat.BLOCK);
            read(block, buffer);
            return copy(buffer.asSlice(0, length(block)), inContent % BlockFormat.BLOCK, target);
        }
        int first = (int) ((inContent - contentSize) / Integer.BYTES);
        int count = Math.min(checksums.length - first, BlockFormat.BLOCK / Integer.BYTES);
        for (int i = 0; i < count; i++) {
            buffer.set(RecordCodec.U32, Integer.BYTES * (long) i, checksums[first + i]);
        }
        return copy(buffer.asSlice(0, Integer.BYTES * (long) count), (inContent - contentSize) % Integer.BYTES, target);
    }

    private static int copy(MemorySegment from, long offset, MemorySegment target) {
        int length = (int) Math.min(from.byteSize() - offset, target.byteSize());
        MemorySegment.copy(from, offset, target, 0, length);
        return length;
    }

    private void fill(MemorySegment bytes, long offset) throws IOException {
        try {
            CheckedRead.fill(file, path, background, bytes, offset);
        } catch (NoSuchFileException e) {
            throw new Damaged(path, offset, "the file is missing", e);
        }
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
