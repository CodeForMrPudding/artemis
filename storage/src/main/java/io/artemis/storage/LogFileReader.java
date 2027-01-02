package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.List;

/**
 * Reads one log file from its start to its end, and checks every byte before it is used. It opens the
 * file for itself, so a reader never disturbs the thread that writes. For one thread.
 */
final class LogFileReader implements AutoCloseable {

    private final Disk.File file;
    private final Path path;
    private final ReplicaId id;
    private final long number;
    private final long size;
    private final int readAhead;
    private final Background background;
    private final Arena arena;
    private final Checksum checksum = new Checksum();

    private MemorySegment window = MemorySegment.NULL;
    private long windowStart;
    private long windowLength;
    private MemorySegment data = MemorySegment.NULL;
    private long lastTerm;
    private long bytesRead;

    /** @param readAhead the bytes read at once; a larger group is read whole */
    LogFileReader(Disk disk, Background background, Path path, ReplicaId id, long number, int readAhead)
            throws IOException {
        this.background = background;
        this.path = path;
        this.id = id;
        this.number = number;
        this.readAhead = readAhead;
        this.file = disk.open(path);
        this.arena = disk.memory();
        try {
            this.size = file.size();
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    long size() {
        return size;
    }

    /** What it read from the disk so far. */
    long bytesRead() {
        return bytesRead;
    }

    /** Where the groups end: the start of the last page. */
    long end() {
        return size - LogFormat.PAGE;
    }

    LogFormat.FirstPage firstPage() throws IOException {
        if (size < LogFormat.PAGE) {
            throw new Damaged(path, size, "the file ends inside its first page");
        }
        return LogFormat.decodeFirstPage(bytes(0, LogFormat.PAGE), path, id, number, size);
    }

    /** The number of the next file that the last page names, or 0. */
    long next() throws IOException {
        return LogFormat.decodeLastPage(bytes(end(), LogFormat.PAGE), path, id, number, end());
    }

    /**
     * Reads the group at {@code offset} and checks its tags, checksums and zeros.
     *
     * @return its header, or null when the group is not whole and right
     */
    LogFormat.GroupHeader group(long offset, int group, long first) throws IOException {
        if (offset >= end()) {
            return null;
        }
        MemorySegment start = bytes(offset, LogFormat.SECTOR);
        if (start.get(RecordCodec.I64, 0) != LogFormat.tag(group, 0)) {
            return null;
        }
        LogFormat.GroupHeader header = LogFormat.decodeHeader(checksum, id, number, start);
        if (header == null || !header.isPlausible() || header.first() != first) {
            return null;
        }
        int sectors = header.sectors();
        long onDisk = LogFormat.upToPage((long) sectors * LogFormat.SECTOR);
        if (offset + onDisk > end()) {
            return null;
        }
        MemorySegment pages = bytes(offset, onDisk);
        long length = LogFormat.GROUP_HEADER + (long) header.size();
        if (data.byteSize() < length) {
            data = arena.allocate(Math.max(length, LogFormat.PAGE), Long.BYTES);
        }
        for (int sector = 0; sector < sectors; sector++) {
            long from = (long) sector * LogFormat.SECTOR;
            long to = (long) sector * LogFormat.DATA;
            if (pages.get(RecordCodec.I64, from) != LogFormat.tag(group, sector)) {
                return null;
            }
            MemorySegment.copy(pages, from + LogFormat.TAG, data, to, Math.min(LogFormat.DATA, length - to));
        }
        long used = (long) (sectors - 1) * LogFormat.SECTOR + LogFormat.TAG
                + (length - (long) (sectors - 1) * LogFormat.DATA);
        if (!LogFormat.isZero(pages.asSlice(used, onDisk - used))) {
            return null;
        }
        return entriesAreRight(header, length) ? header : null;
    }

    private boolean entriesAreRight(LogFormat.GroupHeader header, long length) {
        long at = LogFormat.GROUP_HEADER;
        for (int i = 0; i < header.count(); i++) {
            if (length - at < LogFormat.ENTRY_HEADER) {
                return false;
            }
            long body = Integer.toUnsignedLong(data.get(RecordCodec.U32, at));
            if (body > length - at - LogFormat.ENTRY_HEADER) {
                return false;
            }
            if (data.get(RecordCodec.U32, at + 4)
                    != LogFormat.checksumOfEntry(checksum, id, number, header.first() + i, data, at, body)
                    || data.get(RecordCodec.U32, at + 20) != 0 || data.get(RecordCodec.I64, at + 8) < 0) {
                return false;
            }
            lastTerm = data.get(RecordCodec.I64, at + 8);
            at += LogFormat.ENTRY_HEADER + body;
        }
        return at == length;
    }

    /** The term of the last entry of the group read last. */
    long lastTerm() {
        return lastTerm;
    }

    /**
     * Adds copies of the entries of the group read last, from one position to another.
     *
     * @param room the bytes of bodies that may still be added; the first entry of {@code target} always fits
     * @return the room that is left, or -1 when an entry did not fit
     */
    long copyEntries(LogFormat.GroupHeader header, long from, long to, long room, List<LogEntry> target) {
        long at = LogFormat.GROUP_HEADER;
        for (long position = header.first(); position <= Math.min(to, header.last()); position++) {
            long body = Integer.toUnsignedLong(data.get(RecordCodec.U32, at));
            if (position >= from) {
                if (body > room && !target.isEmpty()) {
                    return -1;
                }
                room = Math.max(0, room - body);
                byte[] copy = data.asSlice(at + LogFormat.ENTRY_HEADER, body).toArray(ValueLayout.JAVA_BYTE);
                target.add(new LogEntry(data.get(RecordCodec.I64, at + 8), data.get(RecordCodec.U32, at + 16),
                        MemorySegment.ofArray(copy)));
            }
            at += LogFormat.ENTRY_HEADER + body;
        }
        return room;
    }

    /** The sector at this offset. Its bytes are valid until the next read. */
    MemorySegment sector(long offset) throws IOException {
        return bytes(offset, LogFormat.SECTOR);
    }

    /** The header in this sector, or null when its checksum does not match. */
    LogFormat.GroupHeader header(MemorySegment sector) {
        return LogFormat.decodeHeader(checksum, id, number, sector);
    }

    Damaged damaged(long offset, String rule) {
        return new Damaged(path, offset, rule);
    }

    /** Bytes of the file, from the window in memory or read into it. The caller keeps inside the file. */
    private MemorySegment bytes(long offset, long length) throws IOException {
        if (offset < windowStart || offset + length > windowStart + windowLength) {
            long wanted = Math.min(Math.max(length, readAhead), size - offset);
            if (window.byteSize() < wanted) {
                window = arena.allocate(wanted, Long.BYTES);
            }
            windowLength = 0;
            CheckedRead.fill(file, path, background, window.asSlice(0, wanted), offset);
            bytesRead += wanted;
            windowStart = offset;
            windowLength = wanted;
        }
        return window.asSlice(offset - windowStart, length);
    }

    @Override
    public void close() throws IOException {
        arena.close();
        file.close();
    }
}
