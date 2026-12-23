package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertThrows(NullPointerException.class,
                () -> new VectorRecord(Key.of("k"), Vector.of(1f), Map.of(), null));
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

    @Test
    void keysAtTheLimitsAndPastThem() {
        // TST-013 U-2, REQ-002 AC4
        assertEquals(1, new VectorRecord(Key.of(new byte[1]), Vector.of(1f)).key().length());
        assertEquals(1024, new VectorRecord(Key.of(new byte[1024]), Vector.of(1f)).key().length());
        assertEquals("key is 0 bytes, min is 1",
                assertThrows(IllegalArgumentException.class, () -> Key.of(new byte[0])).getMessage());
        assertEquals("key is 1025 bytes, max is 1024",
                assertThrows(IllegalArgumentException.class, () -> Key.of(new byte[1025])).getMessage());
    }

    @Test
    void dimensionsAtTheLimitsAndPastThem() {
        // TST-013 U-3, REQ-001 AC4
        assertEquals(1, record(1).vector().dimension());
        assertEquals(4096, record(4096).vector().dimension());
        assertThrows(IllegalArgumentException.class, () -> Vector.of(new float[0]));
        assertEquals("vector has 4097 dimensions, max is 4096",
                assertThrows(IllegalArgumentException.class, () -> record(4097)).getMessage());
    }

    @Test
    void metadataAtTheLimitsAndPastThem() {
        // TST-013 U-4, REQ-002 AC7
        assertEquals(64, withFields(64).metadata().size());
        assertEquals("metadata has 65 fields, max is 64",
                assertThrows(IllegalArgumentException.class, () -> withFields(65)).getMessage());

        assertEquals(1, withField("n".repeat(128), "v").metadata().size());
        assertEquals("metadata name is 129 bytes, max is 128",
                assertThrows(IllegalArgumentException.class, () -> withField("n".repeat(129), "v")).getMessage());

        assertEquals(1, withField("n", "v".repeat(1024)).metadata().size());
        assertEquals("metadata value is 1025 bytes, max is 1024",
                assertThrows(IllegalArgumentException.class, () -> withField("n", "v".repeat(1025))).getMessage());

        // Sizes count UTF-8 bytes, not chars: 64 chars of two bytes each make 128 bytes.
        assertEquals(1, withField("é".repeat(64), "v").metadata().size());
        assertThrows(IllegalArgumentException.class, () -> withField("é".repeat(65), "v"));
    }

    @Test
    void shorterConstructorsHaveNoPayloadAndTheLongestHasOne() {
        // TST-013 U-4a, REQ-022 AC1
        assertEquals(Optional.empty(), new VectorRecord(Key.of("k"), Vector.of(1f)).payload());
        assertEquals(Optional.empty(), new VectorRecord(Key.of("k"), Vector.of(1f), Map.of()).payload());
        Payload payload = Payload.of(new byte[]{1, 2});
        assertEquals(Optional.of(payload),
                new VectorRecord(Key.of("k"), Vector.of(1f), Map.of(), Optional.of(payload)).payload());
    }

    @Test
    void componentsThatAreNotFiniteAreRefusedByPosition() {
        // TST-013 U-6, REQ-002 AC6
        float[] bad = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (float value : bad) {
            for (int position : new int[]{0, 2, 4}) {
                float[] components = {1f, 1f, 1f, 1f, 1f};
                components[position] = value;
                IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Vector.of(components));
                assertTrue(e.getMessage().startsWith("component " + position + " is not finite"), e.getMessage());
            }
        }
        float[] two = {1f, Float.NaN, 1f, Float.POSITIVE_INFINITY};
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Vector.of(two))
                .getMessage().startsWith("component 1 "));
    }

    @Test
    void textThatUtf8CannotHoldIsRefused() {
        // TST-013 U-7, REQ-002 AC7
        String lone = "a\uD800b";
        String loneLow = "\uDC00";
        assertEquals("metadata name is not valid UTF-8: unpaired surrogate at char 1",
                assertThrows(IllegalArgumentException.class, () -> withField(lone, "v")).getMessage());
        assertEquals("metadata value is not valid UTF-8: unpaired surrogate at char 0",
                assertThrows(IllegalArgumentException.class, () -> withField("n", loneLow)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> withField("n", "x\uD800"));
        // A whole pair is fine.
        assertEquals(1, withField("\uD83D\uDE00", "v").metadata().size());
    }

    @Test
    void messagesNameSizeAndLimitAndNeverTheText() {
        // TST-013 F-3, REQ-002 AC4, AC7; REQ-022 AC1
        String secret = "SECRET-MARKER";
        String message = assertThrows(IllegalArgumentException.class,
                () -> withField(secret + "n".repeat(129), "v")).getMessage();
        assertFalse(message.contains(secret), message);
        message = assertThrows(IllegalArgumentException.class,
                () -> withField("n", secret + "v".repeat(1025))).getMessage();
        assertFalse(message.contains(secret), message);
        assertTrue(message.contains("1038") && message.contains("1024"), message);
    }

    private static VectorRecord record(int dimension) {
        return new VectorRecord(Key.of("k"), Vector.of(new float[dimension]));
    }

    private static VectorRecord withFields(int count) {
        Map<String, String> fields = new HashMap<>();
        for (int i = 0; i < count; i++) {
            fields.put("f" + i, "v");
        }
        return new VectorRecord(Key.of("k"), Vector.of(1f), fields);
    }

    private static VectorRecord withField(String name, String value) {
        return new VectorRecord(Key.of("k"), Vector.of(1f), Map.of(name, value));
    }
}
