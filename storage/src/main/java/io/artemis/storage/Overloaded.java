package io.artemis.storage;

import java.io.IOException;

/** Thrown when the memory for a read did not become free before the deadline. The data is fine. */
public class Overloaded extends IOException {

    Overloaded(String message) {
        super(message);
    }
}
