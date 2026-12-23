package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Immutable dense float vector. All components must be finite: NaN or infinity would
 * poison every similarity score computed against this vector.
 */
public final class Vector {

    private final float[] values;

    private Vector(float[] values) {
        if (values.length == 0) {
            throw new IllegalArgumentException("vector must have at least one dimension");
        }
        for (int i = 0; i < values.length; i++) {
            if (!Float.isFinite(values[i])) {
                throw new IllegalArgumentException("component " + i + " is not finite: " + values[i]);
            }
        }
        this.values = values;
    }

    public static Vector of(float... values) {
        return new Vector(values.clone());
    }

    public int dimension() {
        return values.length;
    }

    public float get(int index) {
        return values[index];
    }

    public float[] toArray() {
        return values.clone();
    }

    /** Takes {@code values} without a copy; for callers in this package that made the array. */
    static Vector wrap(float[] values) {
        return new Vector(values);
    }

    private static final ValueLayout.OfFloat LITTLE_ENDIAN_FLOAT =
            ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    /**
     * Copies the components to {@code target} at {@code offset} as little-endian float32
     * (ADR-004), with no object on the heap.
     */
    void copyTo(MemorySegment target, long offset) {
        MemorySegment.copy(values, 0, target, LITTLE_ENDIAN_FLOAT, offset, values.length);
    }

    /**
     * The square root of the sum of the squared components, added in float64 one after the
     * other from component 0, so every node gets the same bits (DES-013).
     */
    double magnitude() {
        double sum = 0.0;
        for (float value : values) {
            double d = value;
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Vector other && Arrays.equals(values, other.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }

    @Override
    public String toString() {
        return "Vector[dim=" + values.length + "]";
    }
}
