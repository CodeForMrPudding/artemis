package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;

/** Thrown when the file system cannot give a file a second name, which a split needs. The message is that of UX-002. */
public class HardLinksMissing extends IOException {

    HardLinksMissing(Path directory, Throwable cause) {
        super("The file system of " + directory + " does not support hard links, which Artemis needs. Use one that "
                + "does, such as ext4, XFS or NTFS, then restart.", cause);
    }
}
