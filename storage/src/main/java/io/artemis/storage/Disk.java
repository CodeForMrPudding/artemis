package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.List;

/**
 * Every operation on files that the module makes (DES-005). The crash simulator replaces it.
 *
 * <p>Nothing here survives a power loss before it is synced: the bytes and the size of a file by
 * {@link File#sync}, its name by {@link #syncDirectory} on its directory. A rename is complete or
 * did not happen, once the directory is synced. All operations may be called from any thread.
 */
interface Disk {

    /** Creates an empty file and opens it. Fails when the name is taken. */
    File create(Path file) throws IOException;

    /** Opens a file that exists, for reading and writing. */
    File open(Path file) throws IOException;

    /** The same for a file that is then written or synced. It stays open until its user closes it. */
    default File openToWrite(Path file) throws IOException {
        return open(file);
    }

    /** Whether a file or directory has this name. */
    boolean exists(Path path) throws IOException;

    /** The names in a directory, in no order. */
    List<String> list(Path directory) throws IOException;

    /** Creates one directory; the one above must exist. */
    void createDirectory(Path directory) throws IOException;

    /**
     * Gives a file another name in one step, and replaces a file that has it. A directory moves with everything
     * in it, and only to a name that is free. No file in it may be open, because Windows refuses that.
     */
    void rename(Path from, Path to) throws IOException;

    /** Gives a file one more name. Its content stays until the last of its names is deleted. */
    void link(Path file, Path name) throws IOException;

    /** Deletes a file or an empty directory. */
    void delete(Path file) throws IOException;

    /** Waits until every creation, rename and deletion in the directory survives a power loss. */
    void syncDirectory(Path directory) throws IOException;

    /** Memory for bytes read from this disk, for one thread. Tests count what is taken from it. */
    default Arena memory() {
        return Arena.ofConfined();
    }

    /** The bytes that may still be written to the disk of this path. */
    long freeBytes(Path path) throws IOException;

    /** The size of the disk of this path. */
    long totalBytes(Path path) throws IOException;

    /**
     * Takes a lock that only one holder on the machine can have, and makes the file when it is not there. The end
     * of the process gives it back too.
     *
     * @return what gives it back, or null when somebody has it
     */
    Lock lock(Path file) throws IOException;

    /** Lets nobody but the user of this process look into a directory, where the system knows such a thing. */
    void makePrivate(Path directory) throws IOException;

    /** A lock that this process holds. */
    interface Lock extends AutoCloseable {

        @Override
        void close() throws IOException;
    }

    /** An open file. Reads and writes name their place, so several threads may use one file. */
    interface File extends AutoCloseable {

        /** The size in bytes. */
        long size() throws IOException;

        /**
         * Reads from {@code offset} until {@code target} is full or the file ends.
         *
         * @return the number of bytes read, fewer than asked only at the end of the file
         */
        int read(MemorySegment target, long offset) throws IOException;

        /** Writes all of {@code source} at {@code offset}, and makes the file longer when needed. */
        void write(MemorySegment source, long offset) throws IOException;

        /** Waits until all bytes written before the call, and the size, survive a power loss. */
        void sync() throws IOException;

        @Override
        void close() throws IOException;
    }
}
