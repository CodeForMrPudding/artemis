package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;

/** Thrown when another process, or another {@link Storage}, uses the data directory. The message is that of UX-002. */
public class DataDirectoryInUse extends IOException {

    DataDirectoryInUse(Path directory) {
        super("Data directory " + directory + " is used by another process. Stop that process, or set "
                + "artemis.storage.data-dir to another directory, then restart.");
    }
}
