package io.artemis.storage;

import java.io.IOException;

/** Thrown when a log entry was asked for whose file is deleted already. A snapshot has its effect. */
public class NoLongerKept extends IOException {

    NoLongerKept(long position, long firstKept) {
        super("log entry " + position + " is no longer kept, the first one kept is " + firstKept);
    }
}
