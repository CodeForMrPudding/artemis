package io.artemis.storage;

import java.io.IOException;

/**
 * Thrown when a write or a sync of the log failed, now or earlier. The operating system may have
 * dropped data, so this log is never used again (ADR-016).
 */
public class LogFailed extends IOException {

    LogFailed(String message, Throwable cause) {
        super(message, cause);
    }
}
