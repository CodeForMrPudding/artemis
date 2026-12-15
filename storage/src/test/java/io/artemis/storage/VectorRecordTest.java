package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VectorRecordTest {

    @Test
    void metadataIsCopiedAndUnmodifiable() {
        Map<String, String> source = new HashMap<>();
        source.put("category", "shoes");
        VectorRecord record = new VectorRecord(Key.of("k"), Vector.of(1f), source);

        source.put("category", "hats");
        assertEquals("shoes", record.metadata().get("category"));
        assertThrows(UnsupportedOperationException.class, () -> record.metadata().put("x", "y"));
    }

    @Test
    void rejectsNulls() {
        assertThrows(NullPointerException.class, () -> new VectorRecord(null, Vector.of(1f)));
        assertThrows(NullPointerException.class, () -> new VectorRecord(Key.of("k"), null));
        assertThrows(NullPointerException.class, () -> new VectorRecord(Key.of("k"), Vector.of(1f), null));
    }

    @Test
    void shortConstructorHasNoMetadata() {
        assertTrue(new VectorRecord(Key.of("k"), Vector.of(1f)).metadata().isEmpty());
    }

    @Test
    void recordsWithSameContentAreEqual() {
        assertEquals(
                new VectorRecord(Key.of("k"), Vector.of(1f, 2f), Map.of("a", "b")),
                new VectorRecord(Key.of("k"), Vector.of(1f, 2f), Map.of("a", "b")));
    }
}
