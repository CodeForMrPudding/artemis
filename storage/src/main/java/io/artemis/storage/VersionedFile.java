package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Set;

/**
 * A small file that is always replaced as a whole, the form that {@code state} and {@code manifest} share
 * (DES-005, Files): name of the format 8, version 4, CRC32C checksum 4, length of the content 8, content.
 *
 * <p>The checksum covers everything else and stands at the same place in every version, so a damaged
 * version number is found as damage.
 */
final class VersionedFile {

    private static final int VERSION_AT = 8;
    private static final int CHECKSUM_AT = 12;
    private static final int LENGTH_AT = 16;
    static final int HEADER = 24;

    /**
     * One kind of such a file.
     *
     * @param name the first eight bytes of the file, as a little-endian number
     * @param version the version that is written, and the only one that is read
     * @param largest the most bytes the content may have
     */
    record Kind(long name, int version, long largest) {
    }

    private VersionedFile() {
    }

    /**
     * Replaces the file by one with this content. It returns once the content and the name survive a power
     * loss. When it throws, the file has the old or the new content, and nothing says which.
     *
     * @throws NotOpened when its temporary file could not be made; then the old content is still there
     * @throws NameUnsure when it failed after the content was written, so either version may be there. Whatever
     *     else is thrown, an {@link Error} too, leaves the old one
     * @throws IllegalArgumentException when the content is larger than its kind allows
     */
    static void replace(Disk disk, Path path, Kind kind, byte[] content, Set<Mistake> mistakes) throws IOException {
        if (content.length > kind.largest()) {
            throw new IllegalArgumentException(path.getFileName() + " has " + content.length + " bytes, max is "
                    + kind.largest());
        }
        Path unfinished = path.resolveSibling(path.getFileName() + LogFormat.UNFINISHED);
        try (Arena arena = Arena.ofConfined(); Disk.File file = createNew(disk, unfinished)) {
            MemorySegment bytes = arena.allocate(HEADER + (long) content.length, Long.BYTES);
            bytes.set(RecordCodec.I64, 0, kind.name());
            bytes.set(RecordCodec.U32, VERSION_AT, kind.version());
            bytes.set(RecordCodec.I64, LENGTH_AT, content.length);
            MemorySegment.copy(content, 0, bytes, ValueLayout.JAVA_BYTE, HEADER, content.length);
            bytes.set(RecordCodec.U32, CHECKSUM_AT, checksum(bytes));
            file.write(bytes, 0);
            if (!mistakes.contains(Mistake.RENAME_BEFORE_SYNC)) {
                file.sync();
            }
        }
        // Made before, because there may be no memory for it when it is needed.
        NameUnsure unsure = new NameUnsure("the new " + path.getFileName()
                + " may or may not have replaced the old one");
        try {
            disk.rename(unfinished, path);
            if (!mistakes.contains(Mistake.NO_DIRECTORY_SYNC)) {
                disk.syncDirectory(path.getParent());
            }
        } catch (IOException | RuntimeException | Error e) {
            unsure.initCause(e);
            throw unsure;
        }
    }

    /** Thrown when a rename or the sync after it failed, so nobody knows which version is on disk. */
    static final class NameUnsure extends IOException {

        NameUnsure(String message) {
            super(message);
        }
    }

    /** Nothing depends on this file yet, so a failure here is no failed write. */
    private static Disk.File createNew(Disk disk, Path unfinished) throws NotOpened {
        try {
            if (disk.exists(unfinished)) {
                disk.delete(unfinished);
            }
            return disk.create(unfinished);
        } catch (NotOpened e) {
            throw e;
        } catch (IOException e) {
            throw new NotOpened("the file " + unfinished.getFileName() + " could not be made", e);
        }
    }

    /**
     * Reads the content and checks it.
     *
     * @throws Damaged when the file is missing, or anything in it is not what was written
     * @throws UnknownFormat when an intact file has another version
     */
    static byte[] read(Disk disk, Background background, Path path, Kind kind) throws IOException {
        try (Arena arena = disk.memory(); Disk.File file = disk.open(path)) {
            long size = file.size();
            if (size < HEADER) {
                throw new Damaged(path, size, "the file ends inside its header");
            }
            MemorySegment header = arena.allocate(HEADER, Long.BYTES);
            CheckedRead.fill(file, path, background, header, 0);
            if (header.get(RecordCodec.I64, 0) != kind.name()) {
                throw new Damaged(path, 0, "this is another kind of file");
            }
            long length = header.get(RecordCodec.I64, LENGTH_AT);
            if (length != size - HEADER || length > kind.largest()) {
                throw new Damaged(path, LENGTH_AT, "the content has " + (size - HEADER) + " bytes, the header says "
                        + length + ", max is " + kind.largest());
            }
            MemorySegment bytes = arena.allocate(size, Long.BYTES);
            CheckedRead.fill(file, path, background, bytes, 0);
            if (bytes.get(RecordCodec.U32, CHECKSUM_AT) != checksum(bytes)) {
                throw new Damaged(path, CHECKSUM_AT, "the checksum does not match");
            }
            long version = Integer.toUnsignedLong(bytes.get(RecordCodec.U32, VERSION_AT));
            if (version != kind.version()) {
                throw new UnknownFormat(path, version, kind.version());
            }
            return bytes.asSlice(HEADER).toArray(ValueLayout.JAVA_BYTE);
        } catch (NoSuchFileException e) {
            throw new Damaged(path, 0, "the file is missing", e);
        }
    }

    private static int checksum(MemorySegment bytes) {
        return new Checksum().add(bytes.asSlice(0, CHECKSUM_AT)).add(bytes.asSlice(LENGTH_AT)).value();
    }
}
