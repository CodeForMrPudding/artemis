package io.artemis.storage;

import java.io.IOException;

/**
 * Thrown when a directory could not be opened to sync it, for example because too many files are open. The
 * sync was not tried, so the same call may be made again.
 */
final class NotOpened extends IOException {

    NotOpened(String message, Throwable cause) {
        super(message, cause);
    }
}
