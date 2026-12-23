package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Immutable record key. Keys are raw bytes, ordered by unsigned lexicographic comparison,
 * so ordering is independent of any character encoding.
 */
public final class Key implements Comparable<Key> {

    public static final int MAX_LENGTH = 1024;

    private final byte[] bytes;

    private Key(byte[] bytes) {
        if (bytes.length == 0) {
            throw new IllegalArgumentException("key is 0 bytes, min is 1");
        }
        if (bytes.length > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "key is " + bytes.length + " bytes, max is " + MAX_LENGTH);
        }
        this.bytes = bytes;
    }

    public static Key of(byte[] bytes) {
        return new Key(bytes.clone());
    }

    public static Key of(String utf8) {
        return new Key(utf8.getBytes(StandardCharsets.UTF_8));
    }

    /** Takes {@code bytes} without a copy; for callers in this package that made the array. */
    static Key wrap(byte[] bytes) {
        return new Key(bytes);
    }

    public int length() {
        return bytes.length;
    }

    /** Copies the bytes to {@code target} at {@code offset}, with no object on the heap. */
    void copyTo(MemorySegment target, long offset) {
        MemorySegment.copy(bytes, 0, target, ValueLayout.JAVA_BYTE, offset, bytes.length);
    }

    public byte[] toBytes() {
        return bytes.clone();
    }

    @Override
    public int compareTo(Key other) {
        return Arrays.compareUnsigned(bytes, other.bytes);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Key other && Arrays.equals(bytes, other.bytes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
        return "Key[" + HexFormat.of().formatHex(bytes) + "]";
    }
}
