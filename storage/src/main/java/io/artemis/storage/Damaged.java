package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Thrown when bytes on disk are not what was written. Names the file, the offset and the broken rule,
 * and never contains bytes of a client (REQ-015 AC5).
 */
public class Damaged extends IOException {

    private final transient Path file;
    private final long offset;

    Damaged(Path file, long offset, String rule) {
        this(file, offset, rule, null);
    }

    Damaged(Path file, long offset, String rule, Throwable cause) {
        super(file + " is damaged at byte " + offset + ": " + rule, cause);
        this.file = Objects.requireNonNull(file, "file");
        this.offset = offset;
    }

    /** The damaged file. */
    public Path file() {
        return file;
    }

    /** Where in the file the rule broke, in bytes. */
    public long offset() {
        return offset;
    }
}
