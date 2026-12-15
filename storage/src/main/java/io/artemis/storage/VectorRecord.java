package io.artemis.storage;

import java.util.Map;
import java.util.Objects;

/**
 * One stored entry: a key, its vector, and string metadata used for filtered search.
 */
public record VectorRecord(Key key, Vector vector, Map<String, String> metadata) {

    public VectorRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(vector, "vector");
        metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata"));
    }

    public VectorRecord(Key key, Vector vector) {
        this(key, vector, Map.of());
    }
}
