package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RecordCodecTest {

    private static final long HASH = 0x0123456789ABCDEFL;

    // ---- U-1: any valid entry comes back unchanged ----

    @Test
    void randomRecordsComeBackBitForBit() throws Exception {
        // TST-013 U-1, REQ-002 AC1, REQ-003 AC1, REQ-022 AC1
        Random random = new Random(20261222L);
        for (int n = 0; n < 300; n++) {
            assertRoundTrip(randomRecord(random));
        }
    }

    @Test
    void edgeValuesComeBackBitForBit() throws Exception {
        // TST-013 U-1, REQ-002 AC1, REQ-022 AC1
        float[] edges = {-0.0f, 0.0f, Float.MIN_VALUE, -Float.MIN_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE,
                Float.MIN_NORMAL, 1e-40f};
        assertRoundTrip(new VectorRecord(Key.of(new byte[1]), Vector.of(edges)));
        assertRoundTrip(new VectorRecord(Key.of(new byte[2]), Vector.of(1f, 2f), Map.of("", ""),
                Optional.of(Payload.of(new byte[0]))));
        assertRoundTrip(new VectorRecord(Key.of(new byte[1024]), Vector.of(1f), Map.of(),
                Optional.of(Payload.of(new byte[1]))));
        assertRoundTrip(largestRecord());
    }

    @Test
    void emptyPayloadStaysDifferentFromNoPayload() throws Exception {
        // TST-013 U-1, REQ-022 AC1
        VectorRecord none = new VectorRecord(Key.of("k"), Vector.of(1f));
        VectorRecord empty = new VectorRecord(Key.of("k"), Vector.of(1f), Map.of(), Optional.of(Payload.of(new byte[0])));
        RecordView noneView = RecordCodec.open(seg(encode(none)), 0, encode(none).length);
        RecordView emptyView = RecordCodec.open(seg(encode(empty)), 0, encode(empty).length);
        assertFalse(noneView.hasPayload());
        assertTrue(emptyView.hasPayload());
        assertEquals(Optional.empty(), noneView.toRecord().payload());
        assertEquals(Optional.of(Payload.of(new byte[0])), emptyView.toRecord().payload());
    }

    @Test
    void deleteHoldsOnlyItsKeyAndEventItsTimeAndContent() throws Exception {
        // TST-013 U-1, REQ-002 AC1
        byte[] delete = encodeDelete(Key.of("user-42"));
        RecordView view = RecordCodec.open(seg(delete), 0, delete.length);
        RecordCodec.check(seg(delete), 0, delete.length);
        assertEquals(RecordCodec.KIND_DELETE, view.kind());
        assertArrayEquals("user-42".getBytes(), view.key().toArray(java.lang.foreign.ValueLayout.JAVA_BYTE));
        assertEquals(0, view.dimension());
        assertEquals(0, view.fieldCount());
        assertFalse(view.hasPayload());
        assertEquals(HASH, view.order());

        byte[] event = encodeEvent(Key.of("evt-1"), 1_766_448_000_000L, Payload.of("{\"a\":1}".getBytes()));
        view = RecordCodec.open(seg(event), 0, event.length);
        RecordCodec.check(seg(event), 0, event.length);
        assertEquals(RecordCodec.KIND_EVENT, view.kind());
        assertEquals(1_766_448_000_000L, view.order());
        assertArrayEquals("{\"a\":1}".getBytes(), view.payload().toArray(java.lang.foreign.ValueLayout.JAVA_BYTE));
    }

    @Test
    void encodingTwiceGivesTheSameBytesEvenOverDirtyMemory() {
        // TST-013 U-1
        VectorRecord record = new VectorRecord(Key.of("k"), Vector.of(1f, 2f, 3f), Map.of("a", "bc"),
                Optional.of(Payload.of(new byte[]{9})));
        byte[] clean = encode(record);
        byte[] dirty = new byte[clean.length];
        Arrays.fill(dirty, (byte) 0x5A);
        RecordCodec.encodePut(record, HASH, MemorySegment.ofArray(dirty), 0);
        assertArrayEquals(clean, dirty, "filler is zero whatever the memory held before");
        assertArrayEquals(clean, encode(record));
    }

    @Test
    void worksInMemoryOutsideTheHeap() throws Exception {
        // TST-013 U-1, ADR-004
        VectorRecord record = new VectorRecord(Key.of("k"), Vector.of(1f, -2f), Map.of("a", "b"));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment memory = arena.allocate(RecordCodec.sizeOf(record), 8);
            long size = RecordCodec.encodePut(record, HASH, memory, 0);
            RecordCodec.check(memory, 0, size);
            assertEquals(record, RecordCodec.open(memory, 0, size).toRecord());
        }
    }

    // ---- U-3 and U-7: the check part ----

    @Test
    void checkRefusesDimensionsPastTheRange() {
        // TST-013 U-3, REQ-001 AC4
        byte[] bytes = encode(new VectorRecord(Key.of("k"), Vector.of(1f, 2f)));
        setU16(bytes, 4, 0);
        assertCorrupt(bytes, "dimension is 0, must be 1 to 4096", 4);
        setU16(bytes, 4, 4097);
        assertCorrupt(bytes, "dimension is 4097, must be 1 to 4096", 4);
    }

    @Test
    void checkRefusesBytesThatAreNotStrictUtf8() {
        // TST-013 U-7, REQ-002 AC7
        int[][] bad = {{0xC0, 0x80}, {0xED, 0xA0, 0x80}, {0xC0, 0x41}, {0xFF, 0x41}, {0xE0, 0x80, 0x80},
                {0xF4, 0x90, 0x80, 0x80}, {0xC3}, {0xF0, 0x80, 0x80, 0x80}, {0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80},
                {0xF5, 0x80, 0x80, 0x80}, {0xF8, 0x80, 0x80, 0x80, 0x80}};
        for (int[] sequence : bad) {
            String filler = "z".repeat(sequence.length);
            byte[] bytes = encode(new VectorRecord(Key.of("k"), Vector.of(1f), Map.of("n", filler)));
            int value = valueOffsetOfOnlyField(bytes);
            for (int i = 0; i < sequence.length; i++) {
                bytes[value + i] = (byte) sequence[i];
            }
            String message = assertThrows(CorruptRecordException.class,
                    () -> RecordCodec.check(seg(bytes), 0, bytes.length)).getMessage();
            assertTrue(message.startsWith("value of field 0 is not valid UTF-8"), message);
        }
    }

    // ---- U-8 to U-10 ----

    @Test
    void sizeEqualsTheFormulaAndTheBytesWrittenForEveryFiller() throws Exception {
        // TST-013 U-8, REQ-019 AC2
        for (int dimension = 1; dimension <= 2; dimension++) {
            for (int keySize = 1; keySize <= 8; keySize++) {
                VectorRecord record = new VectorRecord(Key.of(new byte[keySize]), Vector.of(new float[dimension]));
                long expected = 32 + up8(4L * dimension) + up8(keySize);
                assertEquals(expected, RecordCodec.sizeOf(record));
                assertEquals(expected, encode(record).length);
            }
        }
        for (int keySize = 1; keySize <= 8; keySize++) {
            assertEquals(32 + up8(keySize), RecordCodec.sizeOfDelete(Key.of(new byte[keySize])));
            assertEquals(32 + up8(keySize), encodeDelete(Key.of(new byte[keySize])).length);
        }
        for (int payload = 0; payload <= 7; payload++) {
            Payload content = Payload.of(new byte[payload]);
            assertEquals(32 + up8(1 + payload), RecordCodec.sizeOfEvent(Key.of(new byte[1]), content));
            assertEquals(32 + up8(1 + payload), encodeEvent(Key.of(new byte[1]), 0, content).length);
        }
        VectorRecord withMetadata = new VectorRecord(Key.of("k"), Vector.of(1f), Map.of("é", "vv"));
        assertEquals(32 + 8 + up8(1 + 4 + 2 + 2), RecordCodec.sizeOf(withMetadata));
        assertEquals(1_140_000, RecordCodec.sizeOf(largestRecord()));
        assertEquals(1_140_000, encode(largestRecord()).length);
    }

    @Test
    void magnitudeIsTheSquaresAddedInFloat64FromComponentZero() throws Exception {
        // TST-013 U-9, REQ-005 AC4
        Random random = new Random(7);
        for (int n = 0; n < 200; n++) {
            float[] components = new float[1 + random.nextInt(800)];
            for (int i = 0; i < components.length; i++) {
                components[i] = (float) random.nextGaussian();
            }
            double sum = 0.0;
            for (float c : components) {
                sum += (double) c * (double) c;
            }
            byte[] bytes = encode(new VectorRecord(Key.of("k"), Vector.of(components)));
            assertEquals(Double.doubleToRawLongBits(Math.sqrt(sum)),
                    Double.doubleToRawLongBits(RecordCodec.open(seg(bytes), 0, bytes.length).magnitude()));
        }
        byte[] zeros = encode(new VectorRecord(Key.of("k"), Vector.of(new float[768])));
        assertEquals(0L, Double.doubleToRawLongBits(RecordCodec.open(seg(zeros), 0, zeros.length).magnitude()),
                "exactly +0.0 for a vector of zeros");
        float[] huge = new float[4096];
        Arrays.fill(huge, Float.MAX_VALUE);
        byte[] big = encode(new VectorRecord(Key.of("k"), Vector.of(huge)));
        double magnitude = RecordCodec.open(seg(big), 0, big.length).magnitude();
        assertTrue(Double.isFinite(magnitude), "never infinite: " + magnitude);
        RecordCodec.check(seg(big), 0, big.length);
    }

    @Test
    void metadataInAnyOrderGivesTheSameBytesSortedAsUnsignedBytes() throws Exception {
        // TST-013 U-10, REQ-002 AC1
        Map<String, String> one = new LinkedHashMap<>();
        one.put("z", "1");
        one.put("é", "2");
        one.put("a", "3");
        Map<String, String> two = new LinkedHashMap<>();
        two.put("a", "3");
        two.put("z", "1");
        two.put("é", "2");
        byte[] first = encode(new VectorRecord(Key.of("k"), Vector.of(1f), one));
        byte[] second = encode(new VectorRecord(Key.of("k"), Vector.of(1f), two));
        assertArrayEquals(first, second);
        // "é" is 0xC3 0xA9 in UTF-8, so it sorts after "z" (0x7A) as unsigned bytes.
        int name0 = 32 + 8 + 1 + 4;
        assertEquals('a', first[name0]);
        assertEquals('z', first[name0 + 1 + 1 + 4]);
        assertEquals((byte) 0xC3, first[name0 + 1 + 1 + 4 + 1 + 1 + 4]);
        RecordCodec.check(seg(first), 0, first.length);
    }

    // ---- U-11: the bytes are fixed ----

    @Test
    void writesAndReadsTheExpectedBytesOfEachKind() throws Exception {
        // TST-013 U-11, ADR-004
        VectorRecord put = new VectorRecord(Key.of("user-42"), Vector.of(0.1f, -0.0f, 3.5f),
                Map.of("category", "shoes", "b", "x"), Optional.of(Payload.of(new byte[]{0, 1, (byte) 0xFF})));
        byte[] expectedPut = resource("put.bin");
        assertArrayEquals(expectedPut, encode(put));
        assertEquals(put, RecordCodec.open(seg(expectedPut), 0, expectedPut.length).toRecord());
        RecordCodec.check(seg(expectedPut), 0, expectedPut.length);

        byte[] expectedDelete = resource("delete.bin");
        assertArrayEquals(expectedDelete, encodeDelete(Key.of("user-42")));
        RecordCodec.check(seg(expectedDelete), 0, expectedDelete.length);

        byte[] expectedEvent = resource("event.bin");
        assertArrayEquals(expectedEvent, encodeEvent(Key.of("evt-1"), 1_766_448_000_000L,
                Payload.of("{\"a\":1}".getBytes())));
        RecordView event = RecordCodec.open(seg(expectedEvent), 0, expectedEvent.length);
        assertEquals(1_766_448_000_000L, event.order());
        RecordCodec.check(seg(expectedEvent), 0, expectedEvent.length);
    }

    // ---- U-12: one refused entry for each rule, for each kind ----

    @Test
    void checkRefusesEachRuleOfThePut() {
        // TST-013 U-12, REQ-002 AC7, REQ-009 AC3
        byte[] base = encode(new VectorRecord(Key.of("k"), Vector.of(1f, 2f, 3f),
                Map.of("a", "1", "b", "2"), Optional.of(Payload.of(new byte[]{7}))));
        refused(base, b -> b[0] = 4, "kind is 4", 0);
        refused(base, b -> b[1] |= 2, "flags has bits 2", 1);
        refused(base, b -> b[1] |= (byte) 0x80, "flags has bits 80", 1);
        refused(base, b -> setU16(b, 2, 0), "keySize is 0", 2);
        refused(base, b -> setU16(b, 2, 1025), "keySize is 1025", 2);
        refused(base, b -> setU16(b, 4, 4097), "dimension is 4097", 4);
        refused(base, b -> setU16(b, 6, 65), "fieldCount is 65", 6);
        refused(base, b -> setU32(b, 8, 73_985), "metadataSize is 73985", 8);
        refused(base, b -> setU32(b, 12, 1_048_577), "payloadSize is 1048577", 12);
        refused(base, b -> b[1] = 0, "payloadSize is 1, must be 0 without flag bit 0", 12);
        refused(base, b -> setU16(b, 6, 1), "fields fill", -1);
        refused(base, b -> setU16(b, 6, 3), "field 2 has no room", -1);
        refused(base, b -> setU32(b, 8, 20), "entry size from its header", 0);
        int vectorFiller = 32 + 12;
        refused(base, b -> b[vectorFiller] = 1, "filler after the vector is not zero", vectorFiller);
        refused(base, b -> b[b.length - 1] = 1, "filler at the end is not zero", base.length - 1);
        refused(base, b -> setF32(b, 36, Float.NaN), "component 1 is not finite", 36);
        refused(base, b -> setF32(b, 40, Float.NEGATIVE_INFINITY), "component 2 is not finite", 40);
        refused(base, b -> b[24] ^= 1, "magnitude does not match", 24);
        int field0 = 32 + 16 + 1;
        int field1 = field0 + 4 + 1 + 1;
        refused(base, b -> b[field1 + 4] = 'a', "name of field 1 is not after the name before it", field1 + 4);
        refused(base, b -> b[field0 + 4] = 'c', "name of field 1 is not after the name before it", field1 + 4);
        refused(base, b -> b[field0 + 4] = (byte) 0xFF, "name of field 0 is not valid UTF-8", field0 + 4);
        refused(base, b -> b[field0 + 5] = (byte) 0xC0, "value of field 0 is not valid UTF-8", field0 + 5);
        refused(base, b -> setU16(b, field0, 129), "nameSize of field 0 is 129", field0);
        refused(base, b -> setU16(b, field0 + 2, 1025), "valueSize of field 0 is 1025", field0 + 2);
        refused(base, b -> setU16(b, field1 + 2, 2), "field 1 runs past metadataSize", field1);
    }

    @Test
    void checkRefusesEachRuleOfTheDelete() {
        // TST-013 U-12, REQ-009 AC3
        byte[] base = encodeDelete(Key.of("k"));
        refused(base, b -> b[0] = 0, "kind is 0", 0);
        refused(base, b -> b[1] = 1, "flags bit 0 is set for a delete", 1);
        refused(base, b -> b[1] = 4, "flags has bits 4", 1);
        refused(base, b -> setU16(b, 2, 0), "keySize is 0", 2);
        refused(base, b -> setU16(b, 2, 1025), "keySize is 1025", 2);
        refused(base, b -> setU32(b, 12, 1_048_577), "payloadSize is 1048577", 12);
        refused(base, b -> setU16(b, 4, 1), "dimension is 1, must be 0", 4);
        refused(base, b -> setU16(b, 6, 1), "fieldCount is 1, must be 0", 6);
        refused(base, b -> setU32(b, 8, 4), "metadataSize is 4, must be 0", 8);
        refused(base, b -> setU32(b, 12, 1), "payloadSize is 1, must be 0", 12);
        refused(base, b -> b[24 + 7] = 0x3F, "magnitude must be 0", 24);
        refused(base, b -> b[24 + 7] = (byte) 0x80, "magnitude must be 0", 24);
        refused(base, b -> b[b.length - 1] = 1, "filler at the end is not zero", base.length - 1);
    }

    @Test
    void checkRefusesEachRuleOfTheEvent() {
        // TST-013 U-12, REQ-009 AC3
        byte[] base = encodeEvent(Key.of("e"), 5, Payload.of(new byte[]{1, 2}));
        refused(base, b -> b[0] = (byte) 0xFF, "kind is 255", 0);
        refused(base, b -> setU16(b, 2, 0), "keySize is 0", 2);
        refused(base, b -> b[1] = 3, "flags has bits 2", 1);
        refused(base, b -> setU16(b, 2, 1025), "keySize is 1025", 2);
        refused(base, b -> setU16(b, 4, 2), "dimension is 2, must be 0", 4);
        refused(base, b -> setU16(b, 6, 2), "fieldCount is 2, must be 0", 6);
        refused(base, b -> setU32(b, 8, 1), "metadataSize is 1, must be 0", 8);
        refused(base, b -> setU32(b, 12, 1_048_577), "payloadSize is 1048577", 12);
        refused(base, b -> b[24] = 1, "magnitude must be 0", 24);
        refused(base, b -> b[b.length - 1] = 1, "filler at the end is not zero", base.length - 1);
    }

    // ---- U-13 and U-14 ----

    @Test
    void everyFlippedBitAndEveryShorterLengthIsRefusedOrStaysValid() {
        // TST-013 U-13, REQ-009 AC3
        for (byte[] base : threeKinds()) {
            for (int bit = 0; bit < base.length * 8; bit++) {
                byte[] bytes = base.clone();
                bytes[bit / 8] ^= (byte) (1 << (bit % 8));
                readsSafely(bytes, bytes.length);
            }
            for (int length = 0; length < base.length; length++) {
                byte[] shorter = Arrays.copyOf(base, length);
                assertThrows(CorruptRecordException.class, () -> RecordCodec.check(seg(shorter), 0, shorter.length));
                assertThrows(CorruptRecordException.class, () -> RecordCodec.open(seg(shorter), 0, shorter.length));
            }
            for (int extra = 1; extra <= 8; extra++) {
                byte[] longer = Arrays.copyOf(base, base.length + extra);
                String message = assertThrows(CorruptRecordException.class,
                        () -> RecordCodec.check(seg(longer), 0, longer.length)).getMessage();
                assertTrue(message.startsWith("entry size from its header"), message);
            }
        }
    }

    @Test
    void openAcceptsWhatOnlyCheckRefuses() throws Exception {
        // TST-013 U-14, REQ-009 AC3
        byte[] base = encode(new VectorRecord(Key.of("k"), Vector.of(1f, 2f, 3f), Map.of("a", "1", "b", "2")));
        int field0 = 32 + 16 + 1;
        java.util.List<java.util.function.Consumer<byte[]>> checkOnly = java.util.List.of(
                b -> setF32(b, 32, Float.NaN),
                b -> b[24] ^= 1,
                b -> b[44] = 1,
                b -> b[b.length - 1] = 1,
                b -> b[field0 + 4] = (byte) 0xFF,
                b -> b[field0 + 4] = 'c');
        for (java.util.function.Consumer<byte[]> change : checkOnly) {
            byte[] bytes = base.clone();
            change.accept(bytes);
            assertDoesNotThrow(() -> RecordCodec.open(seg(bytes), 0, bytes.length));
            assertThrows(CorruptRecordException.class, () -> RecordCodec.check(seg(bytes), 0, bytes.length));
        }
    }

    // ---- U-17 ----

    @Test
    void targetTooSmallByOneIsRefusedAndAnyOffsetWorks() throws Exception {
        // TST-013 U-17
        VectorRecord record = new VectorRecord(Key.of("key"), Vector.of(1f, 2f, 3f), Map.of("a", "b"));
        long size = RecordCodec.sizeOf(record);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encodePut(record, HASH, MemorySegment.ofArray(new byte[(int) size - 1]), 0));
        assertTrue(e.getMessage().contains("entry needs " + size), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encodePut(record, HASH, MemorySegment.ofArray(new byte[(int) size + 7]), 8));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment memory = arena.allocate(size + 80, 8);
            for (long offset = 0; offset <= 72; offset += 8) {
                assertEquals(size, RecordCodec.encodePut(record, HASH, memory, offset));
                RecordCodec.check(memory, offset, size);
                assertEquals(record, RecordCodec.open(memory, offset, size).toRecord());
            }
            byte[] bytes = encode(record);
            for (long offset = 1; offset <= 7; offset += 2) {
                MemorySegment.copy(MemorySegment.ofArray(bytes), 0, memory, offset, bytes.length);
                RecordCodec.check(memory, offset, size);
                assertEquals(record, RecordCodec.open(memory, offset, size).toRecord());
            }
        }
    }

    // ---- Security ----

    @Test
    void messagesNeverHoldClientBytes() {
        // TST-013 S-1, REQ-009 AC3
        String marker = "MARKER";
        byte[] base = encode(new VectorRecord(Key.of(marker), Vector.of(1f), Map.of(marker, marker),
                Optional.of(Payload.of(marker.getBytes()))));
        for (int bit = 0; bit < base.length * 8; bit++) {
            byte[] bytes = base.clone();
            bytes[bit / 8] ^= (byte) (1 << (bit % 8));
            try {
                RecordCodec.check(seg(bytes), 0, bytes.length);
            } catch (CorruptRecordException e) {
                assertFalse(e.getMessage().contains(marker), e.getMessage());
                assertTrue(e.getMessage().contains(" at byte "), e.getMessage());
            }
        }
    }

    @Test
    void largestSizesAndSumsPastTwoToThe32AreRefusedBeforeAnyPartIsRead() {
        // TST-013 S-2, REQ-009 AC3
        byte[] header = encodeDelete(Key.of("k"));
        byte[][] cases = new byte[6][];
        cases[0] = header.clone();
        setU32(cases[0], 12, -1);
        cases[1] = encode(new VectorRecord(Key.of("k"), Vector.of(1f), Map.of("a", "b"),
                Optional.of(Payload.of(new byte[1]))));
        setU32(cases[1], 8, -1);
        cases[2] = cases[1].clone();
        setU32(cases[2], 8, 73_984);
        setU32(cases[2], 12, 1_048_576);
        setU16(cases[2], 2, 0xFFFF);
        cases[3] = cases[1].clone();
        setU16(cases[3], 4, 0xFFFF);
        setU16(cases[3], 6, 0xFFFF);
        cases[4] = cases[1].clone();
        setU32(cases[4], 8, 73_984);
        setU32(cases[4], 12, 1_048_576);
        cases[5] = cases[1].clone();
        setU32(cases[5], 12, 0x8000_0000);
        for (byte[] bytes : cases) {
            assertThrows(CorruptRecordException.class, () -> RecordCodec.check(seg(bytes), 0, bytes.length));
        }
    }

    @Test
    void nothingIsAllocatedFromASizeBeforeItIsChecked() {
        // TST-013 S-3, REQ-009 AC3
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        byte[] big = encode(new VectorRecord(Key.of("k"), Vector.of(1f), Map.of(),
                Optional.of(Payload.of(new byte[4096]))));
        setU32(big, 12, 1_048_576);
        byte[] metadata = encode(new VectorRecord(Key.of("k"), Vector.of(1f), Map.of("a", "b")));
        setU32(metadata, 8, 73_984);
        byte[] key = encode(new VectorRecord(Key.of("k"), Vector.of(1f)));
        setU16(key, 2, 1_024);
        for (byte[] bytes : new byte[][]{big, metadata, key}) {
            for (int warm = 0; warm < 2_000; warm++) {
                readsSafely(bytes, bytes.length);
            }
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int n = 0; n < 1_000; n++) {
                readsSafely(bytes, bytes.length);
            }
            long perCall = (threads.getCurrentThreadAllocatedBytes() - before) / 1_000;
            // Each call copies the entry once and builds one exception; a size used before
            // its check would allocate it: 1 MiB for the payload, 72 KiB for the metadata.
            assertTrue(perCall < bytes.length + 8_192, "allocated " + perCall + " bytes for each refused entry");
        }
    }

    // ---- Helpers ----

    private static void assertRoundTrip(VectorRecord record) throws Exception {
        byte[] bytes = encode(record);
        assertEquals(RecordCodec.sizeOf(record), bytes.length);
        RecordCodec.check(seg(bytes), 0, bytes.length);
        RecordView view = RecordCodec.open(seg(bytes), 0, bytes.length);
        VectorRecord back = view.toRecord();
        assertEquals(record, back);
        for (int i = 0; i < record.vector().dimension(); i++) {
            assertEquals(Float.floatToRawIntBits(record.vector().get(i)), Float.floatToRawIntBits(back.vector().get(i)));
        }
        assertEquals(HASH, view.order());
        assertArrayEquals(bytes, encode(back), "encoding the decoded record gives the same bytes");
    }

    private static VectorRecord randomRecord(Random random) {
        int dimension = pick(random, 1, 2, 4096, 1 + random.nextInt(1024));
        float[] components = new float[dimension];
        for (int i = 0; i < dimension; i++) {
            components[i] = switch (random.nextInt(8)) {
                case 0 -> -0.0f;
                case 1 -> Float.MIN_VALUE;
                case 2 -> Float.MAX_VALUE;
                default -> (float) random.nextGaussian();
            };
        }
        byte[] key = new byte[pick(random, 1, 2, 1024, 1 + random.nextInt(64))];
        random.nextBytes(key);
        Map<String, String> metadata = new HashMap<>();
        int fields = pick(random, 0, 1, 64, random.nextInt(10));
        for (int i = 0; i < fields; i++) {
            metadata.put(String.format("f%03d", i) + "n".repeat(random.nextInt(120)),
                    "v".repeat(pick(random, 0, 1, 1024, random.nextInt(40))));
        }
        Optional<Payload> payload = switch (random.nextInt(4)) {
            case 0 -> Optional.empty();
            case 1 -> Optional.of(Payload.of(new byte[0]));
            default -> {
                byte[] bytes = new byte[pick(random, 1, 2, 70_000, random.nextInt(300))];
                random.nextBytes(bytes);
                yield Optional.of(Payload.of(bytes));
            }
        };
        return new VectorRecord(Key.of(key), Vector.of(components), metadata, payload);
    }

    private static int pick(Random random, int smallest, int next, int limit, int any) {
        return switch (random.nextInt(4)) {
            case 0 -> smallest;
            case 1 -> next;
            case 2 -> limit;
            default -> any;
        };
    }

    static VectorRecord largestRecord() {
        float[] components = new float[4096];
        Arrays.fill(components, 1f);
        Map<String, String> metadata = new HashMap<>();
        for (int i = 0; i < 64; i++) {
            metadata.put(String.format("%03d", i) + "n".repeat(125), "v".repeat(1024));
        }
        return new VectorRecord(Key.of(new byte[1024]), Vector.of(components), metadata,
                Optional.of(Payload.of(new byte[Payload.MAX_LENGTH])));
    }

    private static byte[][] threeKinds() {
        return new byte[][]{
                encode(new VectorRecord(Key.of("key"), Vector.of(1f, -2f, 0.5f), Map.of("a", "1", "bb", "22"),
                        Optional.of(Payload.of(new byte[]{1, 2, 3})))),
                encodeDelete(Key.of("key")),
                encodeEvent(Key.of("event"), 42, Payload.of(new byte[]{4, 5}))};
    }

    /** Opening and checking either succeed or throw {@link CorruptRecordException}, nothing else. */
    private static void readsSafely(byte[] bytes, int length) {
        MemorySegment exact = seg(Arrays.copyOf(bytes, length));
        try {
            RecordCodec.check(exact, 0, length);
        } catch (CorruptRecordException expected) {
            // refused, as it may be
        } catch (RuntimeException e) {
            fail("check threw " + e + " instead of CorruptRecordException");
        }
        try {
            RecordView view = RecordCodec.open(exact, 0, length);
            view.metadataValue(new byte[]{'a'});
            if (view.kind() == RecordCodec.KIND_PUT) {
                view.toRecord();
            }
        } catch (CorruptRecordException expected) {
            // refused, as it may be
        } catch (RuntimeException e) {
            fail("open threw " + e + " instead of CorruptRecordException");
        }
    }

    private static void refused(byte[] base, java.util.function.Consumer<byte[]> change, String rule, int byteOfEntry) {
        byte[] bytes = base.clone();
        change.accept(bytes);
        assertCorrupt(bytes, rule, byteOfEntry);
    }

    private static void assertCorrupt(byte[] bytes, String rule, int byteOfEntry) {
        String message = assertThrows(CorruptRecordException.class,
                () -> RecordCodec.check(seg(bytes), 0, bytes.length), rule).getMessage();
        assertTrue(message.startsWith(rule), "expected '" + rule + "' but got '" + message + "'");
        if (byteOfEntry >= 0) {
            assertTrue(message.endsWith(", at byte " + byteOfEntry + " of the entry"), message);
        }
    }

    private static int valueOffsetOfOnlyField(byte[] bytes) {
        int keySize = (bytes[2] & 0xFF) | (bytes[3] & 0xFF) << 8;
        int dimension = (bytes[4] & 0xFF) | (bytes[5] & 0xFF) << 8;
        int field = 32 + (int) up8(4L * dimension) + keySize;
        int nameSize = (bytes[field] & 0xFF) | (bytes[field + 1] & 0xFF) << 8;
        return field + 4 + nameSize;
    }

    static byte[] encode(VectorRecord record) {
        byte[] bytes = new byte[(int) RecordCodec.sizeOf(record)];
        RecordCodec.encodePut(record, HASH, MemorySegment.ofArray(bytes), 0);
        return bytes;
    }

    private static byte[] encodeDelete(Key key) {
        byte[] bytes = new byte[(int) RecordCodec.sizeOfDelete(key)];
        RecordCodec.encodeDelete(key, HASH, MemorySegment.ofArray(bytes), 0);
        return bytes;
    }

    private static byte[] encodeEvent(Key id, long time, Payload content) {
        byte[] bytes = new byte[(int) RecordCodec.sizeOfEvent(id, content)];
        RecordCodec.encodeEvent(id, time, content, MemorySegment.ofArray(bytes), 0);
        return bytes;
    }

    static MemorySegment seg(byte[] bytes) {
        return MemorySegment.ofArray(bytes);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = RecordCodecTest.class.getResourceAsStream("records/" + name)) {
            if (in == null) {
                throw new IOException("missing test resource records/" + name);
            }
            return in.readAllBytes();
        }
    }

    private static long up8(long n) {
        return (n + 7) & ~7L;
    }

    private static void setU16(byte[] b, int at, int value) {
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putShort(at, (short) value);
    }

    private static void setU32(byte[] b, int at, int value) {
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(at, value);
    }

    private static void setF32(byte[] b, int at, float value) {
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putFloat(at, value);
    }
}
