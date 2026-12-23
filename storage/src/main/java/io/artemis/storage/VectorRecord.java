package io.artemis.storage;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One stored entry: a key, its vector, string metadata used for filtered search, and an
 * optional payload (DES-013).
 *
 * <p>The limits of REQ-002 AC7 and REQ-022 AC1 are checked when a record is created: at most
 * {@link #MAX_DIMENSION} components, {@link #MAX_FIELDS} metadata fields, names of
 * {@link #MAX_NAME_BYTES} and values of {@link #MAX_VALUE_BYTES} UTF-8 bytes. Text that UTF-8
 * cannot hold, such as half of a surrogate pair, is refused. Each refusal is an
 * {@link IllegalArgumentException} that names the size and the limit, never the text.
 */
public record VectorRecord(Key key, Vector vector, Map<String, String> metadata, Optional<Payload> payload) {

    /** The most components a vector may have (REQ-001 AC4). */
    public static final int MAX_DIMENSION = 4096;

    /** The most metadata fields a record may have (REQ-002 AC7). */
    public static final int MAX_FIELDS = 64;

    /** The longest name of a metadata field, in UTF-8 bytes (REQ-002 AC7). */
    public static final int MAX_NAME_BYTES = 128;

    /** The longest value of a metadata field, in UTF-8 bytes (REQ-002 AC7). */
    public static final int MAX_VALUE_BYTES = 1024;

    public VectorRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(vector, "vector");
        metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata"));
        Objects.requireNonNull(payload, "payload");
        if (vector.dimension() > MAX_DIMENSION) {
            throw new IllegalArgumentException(
                    "vector has " + vector.dimension() + " dimensions, max is " + MAX_DIMENSION);
        }
        if (metadata.size() > MAX_FIELDS) {
            throw new IllegalArgumentException(
                    "metadata has " + metadata.size() + " fields, max is " + MAX_FIELDS);
        }
        for (Map.Entry<String, String> field : metadata.entrySet()) {
            int nameBytes = Utf8.encodedLength(field.getKey(), "metadata name");
            if (nameBytes > MAX_NAME_BYTES) {
                throw new IllegalArgumentException(
                        "metadata name is " + nameBytes + " bytes, max is " + MAX_NAME_BYTES);
            }
            int valueBytes = Utf8.encodedLength(field.getValue(), "metadata value");
            if (valueBytes > MAX_VALUE_BYTES) {
                throw new IllegalArgumentException(
                        "metadata value is " + valueBytes + " bytes, max is " + MAX_VALUE_BYTES);
            }
        }
    }

    public VectorRecord(Key key, Vector vector, Map<String, String> metadata) {
        this(key, vector, metadata, Optional.empty());
    }

    public VectorRecord(Key key, Vector vector) {
        this(key, vector, Map.of(), Optional.empty());
    }
}
