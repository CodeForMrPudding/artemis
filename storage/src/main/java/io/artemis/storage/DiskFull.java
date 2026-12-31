package io.artemis.storage;

import java.io.IOException;

/** Thrown when the disk has too little free space for a write. Nothing was written. */
public class DiskFull extends IOException {

    DiskFull(String message) {
        super(message);
    }
}
