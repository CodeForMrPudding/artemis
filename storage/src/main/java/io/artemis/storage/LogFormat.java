package io.artemis.storage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.nio.file.Path;
import java.util.List;

/**
 * The bytes of a log file (DES-005, The log). All numbers are little-endian.
 *
 * <pre>
 * First page   name 8, version 4, checksum 4, shard 8, replica 8, file number 8, size 8,
 *              first position 8, term of the entry before it 8, manifest number 8, zeros
 * Other pages  groups, each from the start of a page
 * Last page    number of the next file 8, checksum 4, zeros; all zeros until that file exists
 *
 * Sector of a group  number of the group in the file 4, number of the sector in the group 4, data 504
 * Data of a group    header, then each entry; zeros up to the end of the page
 * Group header       type 4, entries 4, first position 8, synced position 8, commit position 8,
 *                    size of the entries with their headers 4, checksum 4
 * Entry header       size of the body 4, checksum 4, term 8, type 4, zeros 4
 * </pre>
 *
 * <p>Checksums are CRC32C. That of the first page covers the whole page and stands at the same place in
 * every version, so a damaged version number is found as damage. The others also cover the shard, the
 * file number and the position, so bytes that belong elsewhere do not pass.
 */
final class LogFormat {

    static final int PAGE = 4096;
    static final int SECTOR = 512;
    static final int TAG = 8;
    static final int DATA = SECTOR - TAG;
    static final int GROUP_HEADER = 40;
    static final int ENTRY_HEADER = 24;

    /** The largest group, in bytes on disk with its tags. */
    static final int LARGEST_GROUP = 3 << 20;

    static final int VERSION = 1;

    static final int TYPE_ENTRIES = 1;
    static final int TYPE_CLOSING = 2;

    /** The ending of a file that is not complete yet. */
    static final String UNFINISHED = ".tmp";

    private static final long NAME = 0x474F4C4D54524141L; // "AARTMLOG" as it reads in the file
    private static final int VERSION_AT = 8;
    private static final int CHECKSUM_AT = 12;
    private static final int AFTER_CHECKSUM = 16;

    private static final MemorySegment ZEROS = MemorySegment.ofArray(new byte[1 << 20]).asReadOnly();

    /** What the first page of a file says. */
    record FirstPage(ReplicaId id, long number, long size, long first, long termBefore, long manifest) {
    }

    /** What the header of a group says. {@code size} counts the entries with their headers. */
    record GroupHeader(int type, int count, long first, long synced, long commit, int size) {

        /** Whether the numbers fit each other and the limits. */
        boolean isPlausible() {
            boolean fits = type == TYPE_ENTRIES
                    ? count >= 1 && size >= (long) count * ENTRY_HEADER && bytesOnDisk(size) <= LARGEST_GROUP
                    : type == TYPE_CLOSING && count == 0 && size == 0;
            return fits && first >= 1 && synced >= 0 && synced < first && commit >= 0;
        }

        int sectors() {
            return LogFormat.sectors(size);
        }

        /** The last position of the group; for a closing group, the one before it. */
        long last() {
            return first + count - 1;
        }
    }

    private LogFormat() {
    }

    static Path file(Path directory, long number) {
        return directory.resolve(Long.toString(number));
    }

    /** Whether this is the name of a complete log file. */
    static boolean isNumber(String name) {
        return name.matches("[1-9][0-9]{0,17}");
    }

    static Path unfinished(Path directory, long number) {
        return directory.resolve(number + UNFINISHED);
    }

    static boolean isZero(MemorySegment bytes) {
        for (long at = 0; at < bytes.byteSize(); at += ZEROS.byteSize()) {
            long length = Math.min(ZEROS.byteSize(), bytes.byteSize() - at);
            if (MemorySegment.mismatch(bytes, at, at + length, ZEROS, 0, length) >= 0) {
                return false;
            }
        }
        return true;
    }

    /** One MiB of zeros, for filling a new file. */
    static MemorySegment zeros() {
        return ZEROS;
    }

    static long upToPage(long bytes) {
        return (bytes + PAGE - 1) & -PAGE;
    }

    // ---- First and last page ----

    static MemorySegment encodeFirstPage(Arena arena, FirstPage page) {
        MemorySegment bytes = arena.allocate(PAGE, Long.BYTES);
        bytes.set(RecordCodec.I64, 0, NAME);
        bytes.set(RecordCodec.U32, VERSION_AT, VERSION);
        bytes.set(RecordCodec.I64, 16, page.id().shard());
        bytes.set(RecordCodec.I64, 24, page.id().replica());
        bytes.set(RecordCodec.I64, 32, page.number());
        bytes.set(RecordCodec.I64, 40, page.size());
        bytes.set(RecordCodec.I64, 48, page.first());
        bytes.set(RecordCodec.I64, 56, page.termBefore());
        bytes.set(RecordCodec.I64, 64, page.manifest());
        bytes.set(RecordCodec.U32, CHECKSUM_AT, checksumOfFirstPage(bytes));
        return bytes;
    }

    private static int checksumOfFirstPage(MemorySegment page) {
        return new Checksum().add(page.asSlice(0, CHECKSUM_AT))
                .add(page.asSlice(AFTER_CHECKSUM, PAGE - AFTER_CHECKSUM)).value();
    }

    /** Checks a first page against the file it was read from. */
    static FirstPage decodeFirstPage(MemorySegment page, Path file, ReplicaId id, long number, long size)
            throws Damaged, UnknownFormat {
        if (page.get(RecordCodec.I64, 0) != NAME) {
            throw new Damaged(file, 0, "this is not a log file");
        }
        if (page.get(RecordCodec.U32, CHECKSUM_AT) != checksumOfFirstPage(page)) {
            throw new Damaged(file, 0, "the checksum of the first page does not match");
        }
        long version = Integer.toUnsignedLong(page.get(RecordCodec.U32, VERSION_AT));
        if (version != VERSION) {
            throw new UnknownFormat(file, version, VERSION);
        }
        FirstPage first = new FirstPage(id, page.get(RecordCodec.I64, 32), page.get(RecordCodec.I64, 40),
                page.get(RecordCodec.I64, 48), page.get(RecordCodec.I64, 56), page.get(RecordCodec.I64, 64));
        if (page.get(RecordCodec.I64, 16) != id.shard() || page.get(RecordCodec.I64, 24) != id.replica()
                || first.number() != number) {
            throw new Damaged(file, 16, "the file belongs to another place");
        }
        if (first.size() != size) {
            throw new Damaged(file, 40, "the file has " + size + " bytes, its first page says " + first.size());
        }
        if (size < 3L * PAGE || size % PAGE != 0 || first.first() < 1 || first.termBefore() < 0
                || first.manifest() < 0) {
            throw new Damaged(file, 32, "a number of the first page is outside its range");
        }
        return first;
    }

    static MemorySegment encodeLastPage(Arena arena, ReplicaId id, long number, long next) {
        MemorySegment bytes = arena.allocate(SECTOR, Long.BYTES);
        bytes.set(RecordCodec.I64, 0, next);
        bytes.set(RecordCodec.U32, 8, checksumOfLastPage(id, number, next));
        return bytes;
    }

    private static int checksumOfLastPage(ReplicaId id, long number, long next) {
        return new Checksum().add(id.shard()).add(number).add(next).value();
    }

    /** The number of the next file, or 0 when none was written yet. */
    static long decodeLastPage(MemorySegment page, Path file, ReplicaId id, long number, long offset) throws Damaged {
        if (isZero(page)) {
            return 0;
        }
        long next = page.get(RecordCodec.I64, 0);
        if (page.get(RecordCodec.U32, 8) != checksumOfLastPage(id, number, next)
                || !isZero(page.asSlice(12, PAGE - 12))) {
            throw new Damaged(file, offset, "the last page does not match its checksum");
        }
        return next;
    }

    // ---- Groups ----

    /** The sectors that a group with this many bytes of entries takes. */
    static int sectors(long size) {
        return Math.toIntExact((GROUP_HEADER + size + DATA - 1) / DATA);
    }

    /** The bytes on disk of a group with this many bytes of entries, up to its last sector. */
    static long bytesOnDisk(long size) {
        return (GROUP_HEADER + size + DATA - 1) / DATA * SECTOR;
    }

    /** The bytes that entries take in a group, with their headers. */
    static long sizeOf(List<LogEntry> entries) {
        long size = 0;
        for (LogEntry entry : entries) {
            size += ENTRY_HEADER + entry.body().byteSize();
        }
        return size;
    }

    static long tag(int group, int sector) {
        return Integer.toUnsignedLong(group) | (long) sector << 32;
    }

    /**
     * The sectors of a group, ready to be written at the start of a page.
     *
     * @param memory gives zeros
     */
    static MemorySegment encodeGroup(SegmentAllocator memory, ReplicaId id, long fileNumber, int group,
                                     GroupHeader header, List<LogEntry> entries) {
        MemorySegment data = memory.allocate(GROUP_HEADER + (long) header.size(), Long.BYTES);
        Checksum checksum = new Checksum();
        data.set(RecordCodec.U32, 0, header.type());
        data.set(RecordCodec.U32, 4, header.count());
        data.set(RecordCodec.I64, 8, header.first());
        data.set(RecordCodec.I64, 16, header.synced());
        data.set(RecordCodec.I64, 24, header.commit());
        data.set(RecordCodec.U32, 32, header.size());
        data.set(RecordCodec.U32, 36, checksumOfHeader(checksum, id, fileNumber, header.first(), data));
        long at = GROUP_HEADER;
        long position = header.first();
        for (LogEntry entry : entries) {
            MemorySegment body = entry.body();
            data.set(RecordCodec.U32, at, Math.toIntExact(body.byteSize()));
            data.set(RecordCodec.I64, at + 8, entry.term());
            data.set(RecordCodec.U32, at + 16, entry.type());
            MemorySegment.copy(body, 0, data, at + ENTRY_HEADER, body.byteSize());
            data.set(RecordCodec.U32, at + 4,
                    checksumOfEntry(checksum, id, fileNumber, position, data, at, body.byteSize()));
            at += ENTRY_HEADER + body.byteSize();
            position++;
        }
        int sectors = header.sectors();
        MemorySegment bytes = memory.allocate((long) sectors * SECTOR, Long.BYTES);
        for (int sector = 0; sector < sectors; sector++) {
            long to = (long) sector * SECTOR;
            long from = (long) sector * DATA;
            bytes.set(RecordCodec.I64, to, tag(group, sector));
            MemorySegment.copy(data, from, bytes, to + TAG, Math.min(DATA, data.byteSize() - from));
        }
        return bytes;
    }

    static int checksumOfHeader(Checksum checksum, ReplicaId id, long fileNumber, long first, MemorySegment data) {
        return checksum.reset().add(id.shard()).add(fileNumber).add(first)
                .add(data.asSlice(0, GROUP_HEADER - 4)).value();
    }

    static int checksumOfEntry(Checksum checksum, ReplicaId id, long fileNumber, long position, MemorySegment data,
                               long at, long bodySize) {
        return checksum.reset().add(id.shard()).add(fileNumber).add(position).add(data.asSlice(at, 4))
                .add(data.asSlice(at + 8, ENTRY_HEADER - 8 + bodySize)).value();
    }

    /** The header in the first sector of a group, or null when its checksum does not match. */
    static GroupHeader decodeHeader(Checksum checksum, ReplicaId id, long fileNumber, MemorySegment sector) {
        MemorySegment data = sector.asSlice(TAG, GROUP_HEADER);
        long first = data.get(RecordCodec.I64, 8);
        if (data.get(RecordCodec.U32, 36) != checksumOfHeader(checksum, id, fileNumber, first, data)) {
            return null;
        }
        return new GroupHeader(data.get(RecordCodec.U32, 0), data.get(RecordCodec.U32, 4), first,
                data.get(RecordCodec.I64, 16), data.get(RecordCodec.I64, 24), data.get(RecordCodec.U32, 32));
    }
}
