package io.artemis.storage;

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
