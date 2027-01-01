package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Thrown when an intact file has a format version this version of Artemis does not know. This is not
 * damage: the node stops and changes nothing (DES-005). The message is that of UX-002.
 */
public class UnknownFormat extends IOException {

    UnknownFormat(Path file, long version, int known) {
        super(file + " has format version " + version + ", but this node knows only " + known
                + ". Start the version of Artemis that wrote it. No data was changed.");
    }
}
