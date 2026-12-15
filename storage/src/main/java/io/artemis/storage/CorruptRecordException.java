package io.artemis.storage;

import java.io.IOException;

/** Thrown when bytes cannot be decoded into a valid record. */
public class CorruptRecordException extends IOException {

    public CorruptRecordException(String message) {
        super(message);
    }

    public CorruptRecordException(String message, Throwable cause) {
        super(message, cause);
    }
}
