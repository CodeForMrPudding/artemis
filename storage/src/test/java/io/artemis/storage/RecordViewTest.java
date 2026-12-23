package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordViewTest {

    private static final VectorRecord RECORD = new VectorRecord(Key.of("key"), Vector.of(1f, 2f, 3f),
            Map.of("color", "red", "colorful", "yes", "size", "9"), Optional.of(Payload.of(new byte[]{5, 6})));

    @Test
    void accessorsGiveEachHeaderFieldAndPart() throws Exception {
        byte[] bytes = RecordCodecTest.encode(RECORD);
        RecordView view = RecordCodec.open(RecordCodecTest.seg(bytes), 0, bytes.length);
        assertEquals(RecordCodec.KIND_PUT, view.kind());
        assertEquals(3, view.dimension());
        assertEquals(3, view.fieldCount());
        assertEquals(bytes.length, view.size());
        assertEquals(2f, view.component(1));
        assertEquals(2f, view.vector().get(RecordCodec.F32, 4));
        assertArrayEquals("key".getBytes(), view.key().toArray(ValueLayout.JAVA_BYTE));
        assertArrayEquals(new byte[]{5, 6}, view.payload().toArray(ValueLayout.JAVA_BYTE));
        assertEquals(view.metadataSize(), view.metadata().byteSize());
        assertThrows(IndexOutOfBoundsException.class, () -> view.component(3));
    }

    @Test
    void metadataValueFindsAFieldAndNothingElse() throws Exception {
        // TST-013 U-15
        byte[] bytes = RecordCodecTest.encode(RECORD);
        RecordView view = RecordCodec.open(RecordCodecTest.seg(bytes), 0, bytes.length);
        assertEquals("red", text(view.metadataValue(utf8("color")).orElseThrow()));
        assertEquals("yes", text(view.metadataValue(utf8("colorful")).orElseThrow()));
        assertEquals(Optional.empty(), view.metadataValue(utf8("weight")));
        assertEquals(Optional.empty(), view.metadataValue(utf8("col")), "the start of a name is not the name");

        int field0 = 32 + 16 + 3;
        bytes[field0] = 120; // nameSize of the first field now runs past metadataSize
        assertThrows(CorruptRecordException.class, () -> view.metadataValue(utf8("size")));
    }

    @Test
    void toRecordCopiesAndRefusesDamage() throws Exception {
        // TST-013 U-16
        byte[] bytes = RecordCodecTest.encode(RECORD);
        RecordView view = RecordCodec.open(RecordCodecTest.seg(bytes), 0, bytes.length);
        VectorRecord copy = view.toRecord();
        java.util.Arrays.fill(bytes, (byte) 0);
        assertEquals(RECORD, copy, "the record does not change with the memory");

        byte[] damaged = RecordCodecTest.encode(RECORD);
        RecordView before = RecordCodec.open(RecordCodecTest.seg(damaged), 0, damaged.length);
        damaged[32 + 16 + 3 + 4] = (byte) 0xFF; // first name byte: not UTF-8
        assertThrows(CorruptRecordException.class, before::toRecord);

        byte[] nan = RecordCodecTest.encode(RECORD);
        RecordView nanView = RecordCodec.open(RecordCodecTest.seg(nan), 0, nan.length);
        java.nio.ByteBuffer.wrap(nan).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(32, Float.NaN);
        assertThrows(CorruptRecordException.class, nanView::toRecord);
    }

    @Test
    void toRecordIsOnlyForAPut() throws Exception {
        byte[] bytes = new byte[(int) RecordCodec.sizeOfDelete(Key.of("k"))];
        RecordCodec.encodeDelete(Key.of("k"), 1, MemorySegment.ofArray(bytes), 0);
        RecordView view = RecordCodec.open(RecordCodecTest.seg(bytes), 0, bytes.length);
        assertThrows(IllegalStateException.class, view::toRecord);
    }

    @Test
    void eightThreadsReadOneViewAlike() throws Exception {
        // TST-013 U-18
        try (Arena arena = Arena.ofShared(); ExecutorService pool = Executors.newFixedThreadPool(8)) {
            MemorySegment memory = arena.allocate(RecordCodec.sizeOf(RECORD), 8);
            long size = RecordCodec.encodePut(RECORD, 77, memory, 0);
            RecordView view = RecordCodec.open(memory, 0, size);
            List<Callable<VectorRecord>> readers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                readers.add(() -> {
                    VectorRecord last = null;
                    for (int n = 0; n < 2_000; n++) {
                        last = view.toRecord();
                        assertEquals("9", text(view.metadataValue(utf8("size")).orElseThrow()));
                    }
                    return last;
                });
            }
            for (Future<VectorRecord> result : pool.invokeAll(readers)) {
                assertEquals(RECORD, result.get());
            }
        }
    }

    @Test
    void aViewOfFreedMemoryThrowsInsteadOfReading() throws Exception {
        // ADR-004, DES-013
        Arena arena = Arena.ofConfined();
        MemorySegment memory = arena.allocate(RecordCodec.sizeOf(RECORD), 8);
        long size = RecordCodec.encodePut(RECORD, 1, memory, 0);
        RecordView view = RecordCodec.open(memory, 0, size);
        arena.close();
        assertThrows(IllegalStateException.class, () -> view.component(0));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(MemorySegment slice) {
        return new String(slice.toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }
}
