package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Immutable payload of a record: any bytes, up to {@link #MAX_LENGTH}. An empty payload is a
 * value of its own, different from a record without one (DES-013).
 */
public final class Payload {

    /** The largest payload, in bytes (REQ-022 AC1). */
    public static final int MAX_LENGTH = 1_048_576;

    private final byte[] bytes;

    private Payload(byte[] bytes) {
        if (bytes.length > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "payload is " + bytes.length + " bytes, max is " + MAX_LENGTH);
        }
        this.bytes = bytes;
    }

    /**
     * Copies {@code bytes} into a new payload.
     *
     * @throws IllegalArgumentException when {@code bytes} is longer than {@link #MAX_LENGTH}
     */
    public static Payload of(byte[] bytes) {
        return new Payload(bytes.clone());
    }

    /** Takes {@code bytes} without a copy; for callers in this package that made the array. */
    static Payload wrap(byte[] bytes) {
        return new Payload(bytes);
    }

    public int length() {
        return bytes.length;
    }

    public byte[] toBytes() {
        return bytes.clone();
    }

    /** Copies the bytes to {@code target} at {@code offset}, with no object on the heap. */
    void copyTo(MemorySegment target, long offset) {
        MemorySegment.copy(bytes, 0, target, ValueLayout.JAVA_BYTE, offset, bytes.length);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Payload other && Arrays.equals(bytes, other.bytes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bytes);
    }

    /** Names the length only: a payload is client data (DES-013, Security). */
    @Override
    public String toString() {
        return "Payload[" + bytes.length + " bytes]";
    }
}
