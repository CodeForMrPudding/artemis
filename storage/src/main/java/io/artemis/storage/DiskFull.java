package io.artemis.storage;

import java.io.IOException;
import java.nio.file.Path;

/** Thrown when the disk has too little free space for a write. Nothing was written. */
public class DiskFull extends IOException {

    DiskFull(String message) {
        super(message);
    }

    /** What to throw after a write that failed: a {@code DiskFull} when the space did not suffice. */
    static IOException orSame(IOException failed, Disk disk, Path file, long bytes) throws IOException {
        if (disk.freeBytes(file.getParent()) >= bytes) {
            return failed;
        }
        DiskFull full = new DiskFull("the disk of " + file + " became full");
        full.addSuppressed(failed);
        return full;
    }
}
