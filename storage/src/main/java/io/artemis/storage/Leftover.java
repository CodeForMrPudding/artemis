package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;

/** Files that nothing needs any more. */
final class Leftover {

    private static final Logger LOG = LoggerFactory.getLogger(Leftover.class);

    private Leftover() {
    }

    /**
     * Deletes a file if it is there. One that cannot be deleted stays until the next start, which deletes all
     * files that no manifest names. The caller need not know (DES-005, Failure handling).
     */
    static void delete(Disk disk, Path file) {
        try {
            if (disk.exists(file)) {
                disk.delete(file);
            }
        } catch (IOException e) {
            LOG.warn("The file {} could not be deleted. It stays until the next start.", file, e);
        }
    }

    /**
     * Notes that work after a new manifest failed, for lack of memory in most cases. The manifest counts, so the
     * caller goes on, and the next start does what is left. Never fails.
     */
    static void leave(Path replica, Throwable cause) {
        try {
            LOG.warn("Not all that was replaced in {} could be given up. The next start does the rest.", replica,
                    cause);
        } catch (RuntimeException | Error e) {
            // There is no memory for a line either.
        }
    }

    /** Deletes a directory with everything in it, as {@link #delete} does. */
    static void deleteTree(Disk disk, Path directory) {
        List<String> names;
        try {
            if (!disk.exists(directory)) {
                return;
            }
            names = disk.list(directory);
        } catch (NotDirectoryException | NoSuchFileException e) {
            names = List.of(); // It is a file.
        } catch (IOException e) {
            LOG.warn("The directory {} could not be read to delete it. It stays until the next start.", directory, e);
            return;
        }
        names.forEach(name -> deleteTree(disk, directory.resolve(name)));
        delete(disk, directory);
    }
}
