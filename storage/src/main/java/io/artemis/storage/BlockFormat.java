package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;

/**
 * The bytes of a block file (DES-005, Block files). All numbers are little-endian.
 *
 * <pre>
 * First 4,096 bytes  name 8, version 4, checksum of this header 4, type 4, zeros 4, file id 16,
 *                    size of the content 8, checksum of the list 4, zeros
 * Content            blocks of 64 KiB; the last one may be shorter
 * List               one CRC32C for each block, over the file id, the number of the block and its bytes
 * </pre>
 *
 * <p>The checksum of the header covers the rest of the 4,096 bytes and stands at the same place in every
 * version, so a damaged version number is found as damage.
 */
final class BlockFormat {

    static final int HEADER = 4096;
    static final int BLOCK = 64 << 10;
    static final int VERSION = 1;

    /** The most content of one file, 1 TiB. It bounds the memory for the list at the end. */
    static final long LARGEST_CONTENT = 1L << 40;

    private static final long NAME = 0x4B434C424D545241L; // "ARTMBLCK" as it reads in the file
    private static final int VERSION_AT = 8;
    private static final int CHECKSUM_AT = 12;
    private static final int TYPE_AT = 16;
    private static final int ID_AT = 24;
    private static final int CONTENT_AT = 40;
    private static final int LIST_CHECKSUM_AT = 48;

    /** What the header of a file says. */
    record Header(FileId id, long contentSize, int listChecksum, int checksum) {

        /** One that is not written yet, so its own checksum is not known. */
        Header(FileId id, long contentSize, int listChecksum) {
            this(id, contentSize, listChecksum, 0);
        }
    }

    private BlockFormat() {
    }

    static int blocks(long contentSize) {
        return Math.toIntExact((contentSize + BLOCK - 1) / BLOCK);
    }

    static long fileSize(long contentSize) {
        return HEADER + contentSize + Integer.BYTES * (long) blocks(contentSize);
    }

    static MemorySegment encodeHeader(Arena arena, BlockFileType type, Header header) {
        MemorySegment bytes = arena.allocate(HEADER, Long.BYTES);
        bytes.set(RecordCodec.I64, 0, NAME);
        bytes.set(RecordCodec.U32, VERSION_AT, VERSION);
        bytes.set(RecordCodec.U32, TYPE_AT, type.number);
        bytes.set(RecordCodec.I64, ID_AT, header.id().high());
        bytes.set(RecordCodec.I64, ID_AT + 8, header.id().low());
        bytes.set(RecordCodec.I64, CONTENT_AT, header.contentSize());
        bytes.set(RecordCodec.U32, LIST_CHECKSUM_AT, header.listChecksum());
        bytes.set(RecordCodec.U32, CHECKSUM_AT, checksumOfHeader(bytes));
        return bytes;
    }

    private static int checksumOfHeader(MemorySegment header) {
        return new Checksum().add(header.asSlice(0, CHECKSUM_AT))
                .add(header.asSlice(TYPE_AT, HEADER - TYPE_AT)).value();
    }

    /** Checks a header against the file it was read from. */
    static Header decodeHeader(MemorySegment bytes, Path file, BlockFileType type, long fileSize)
            throws Damaged, UnknownFormat {
        if (bytes.get(RecordCodec.I64, 0) != NAME) {
            throw new Damaged(file, 0, "this is not a block file");
        }
        if (bytes.get(RecordCodec.U32, CHECKSUM_AT) != checksumOfHeader(bytes)) {
            throw new Damaged(file, 0, "the checksum of the header does not match");
        }
        long version = Integer.toUnsignedLong(bytes.get(RecordCodec.U32, VERSION_AT));
        if (version != VERSION) {
            throw new UnknownFormat(file, version, VERSION);
        }
        int found = bytes.get(RecordCodec.U32, TYPE_AT);
        if (found != type.number) {
            throw new Damaged(file, TYPE_AT, "the file has type " + found + ", must be " + type.number);
        }
        long content = bytes.get(RecordCodec.I64, CONTENT_AT);
        if (content < 0 || content > LARGEST_CONTENT || fileSize(content) != fileSize) {
            throw new Damaged(file, CONTENT_AT, "the file has " + fileSize + " bytes, its header says "
                    + content + " bytes of content, max is " + LARGEST_CONTENT);
        }
        return new Header(new FileId(bytes.get(RecordCodec.I64, ID_AT), bytes.get(RecordCodec.I64, ID_AT + 8)),
                content, bytes.get(RecordCodec.U32, LIST_CHECKSUM_AT), bytes.get(RecordCodec.U32, CHECKSUM_AT));
    }

    static int checksumOfBlock(Checksum checksum, FileId id, long number, MemorySegment bytes) {
        return checksum.reset().add(id.high()).add(id.low()).add(number).add(bytes).value();
    }

    static int checksumOfList(FileId id, MemorySegment list) {
        return new Checksum().add(id.high()).add(id.low()).add(list).value();
    }
}
