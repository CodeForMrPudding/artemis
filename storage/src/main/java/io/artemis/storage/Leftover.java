package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;

/** Files that nothing needs any more. */
final class Leftover {

    private static final Logger LOG = LoggerFactory.getLogger(Leftover.class);

    private Leftover() {
    }

    /**
     * Deletes a file if it is there, for a writer that knows no {@link Trash}. One that cannot be deleted stays,
     * and the store moves it there afterwards.
     */
    static void delete(Disk disk, Path file) {
        try {
            if (disk.exists(file)) {
                disk.delete(file);
            }
        } catch (IOException e) {
            LOG.warn("The file {} could not be deleted. It stays for now.", file, e);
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
}
