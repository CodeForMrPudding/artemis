package io.artemis.storage;

import java.io.IOException;

/**
 * Thrown when a file, or a directory that is to be synced, could not be opened or made, for example because too
 * many files are open. Nothing was read, written or synced, so the same call may be made again.
 */
final class NotOpened extends IOException {

    NotOpened(String message, Throwable cause) {
        super(message, cause);
    }
}
