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
}
