package io.artemis.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VectorTest {

    @Test
    void equalByContent() {
        assertEquals(Vector.of(1f, 2f), Vector.of(1f, 2f));
        assertEquals(Vector.of(1f, 2f).hashCode(), Vector.of(1f, 2f).hashCode());
    }

    @Test
    void isImmutable() {
        float[] source = {1f, 2f};
        Vector v = Vector.of(source);
        source[0] = 99f;
        v.toArray()[1] = 99f;
        assertEquals(Vector.of(1f, 2f), v);
    }

    @Test
    void rejectsEmptyAndNonFinite() {
        assertThrows(IllegalArgumentException.class, () -> Vector.of());
        assertThrows(IllegalArgumentException.class, () -> Vector.of(1f, Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> Vector.of(Float.POSITIVE_INFINITY));
    }

    @Test
    void exposesDimensionAndComponents() {
        Vector v = Vector.of(0.5f, -1f, 3f);
        assertEquals(3, v.dimension());
        assertEquals(-1f, v.get(1));
    }
}
