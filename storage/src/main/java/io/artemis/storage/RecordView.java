package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A view of one entry in memory the caller owns, made by {@link RecordCodec#open}. The parts
 * are slices of that memory, not copies.
 *
 * <p>A view is valid as long as its memory is (DES-013). It has no lock and may be read by
 * several threads. Reading it after its memory was freed throws instead of returning bytes
 * (ADR-004). {@link RecordCodec#open} checked only the header, so {@link #metadataValue} and
 * {@link #toRecord} check the parts they read, and throw {@link CorruptRecordException} when a
 * rule is broken.
 */
public final class RecordView {

    private final MemorySegment memory;
    private final long offset;
    private final int kind;
    private final boolean hasPayload;
    private final int keySize;
    private final int dimension;
    private final int fieldCount;
    private final long metadataSize;
    private final long payloadSize;
    private final long order;
    private final double magnitude;

    RecordView(MemorySegment memory, long offset, int kind, boolean hasPayload, int keySize, int dimension,
            int fieldCount, long metadataSize, long payloadSize, long order, double magnitude) {
        this.memory = memory;
        this.offset = offset;
        this.kind = kind;
        this.hasPayload = hasPayload;
        this.keySize = keySize;
        this.dimension = dimension;
        this.fieldCount = fieldCount;
        this.metadataSize = metadataSize;
        this.payloadSize = payloadSize;
        this.order = order;
        this.magnitude = magnitude;
    }

    /** {@link RecordCodec#KIND_PUT}, {@link RecordCodec#KIND_DELETE} or {@link RecordCodec#KIND_EVENT}. */
    public int kind() {
        return kind;
    }

    /** Whether the entry has a payload, also an empty one. */
    public boolean hasPayload() {
        return hasPayload;
    }

    public int keySize() {
        return keySize;
    }

    /** The number of components; 0 for a delete or an event. */
    public int dimension() {
        return dimension;
    }

    public int fieldCount() {
        return fieldCount;
    }

    public long metadataSize() {
        return metadataSize;
    }

    public long payloadSize() {
        return payloadSize;
    }

    /** The hash of the key (ADR-008), or the time of an event in milliseconds since 1970, UTC. */
    public long order() {
        return order;
    }

    /** The magnitude of the vector; 0 for a vector of zeros, a delete or an event. */
    public double magnitude() {
        return magnitude;
    }

    /** The size of the entry in bytes. */
    public long size() {
        return RecordCodec.entrySize(dimension, keySize, metadataSize, payloadSize);
    }

    /** Component {@code index} of the vector. */
    public float component(int index) {
        Objects.checkIndex(index, dimension);
        return memory.get(RecordCodec.F32, offset + RecordCodec.HEADER_SIZE + 4L * index);
    }

    /** The vector as little-endian float32 values. */
    public MemorySegment vector() {
        return memory.asSlice(offset + RecordCodec.HEADER_SIZE, 4L * dimension);
    }

    public MemorySegment key() {
        return memory.asSlice(keyOffset(), keySize);
    }

    /** The metadata fields as written: sizes, names and values (DES-013). */
    public MemorySegment metadata() {
        return memory.asSlice(metadataOffset(), metadataSize);
    }

    /** The payload; empty when the entry has none, which {@link #hasPayload} tells apart. */
    public MemorySegment payload() {
        return memory.asSlice(payloadOffset(), payloadSize);
    }

    /** The whole entry, as it lies in memory. */
    MemorySegment entry() {
        return memory.asSlice(offset, size());
    }

    long keyOffset() {
        return offset + RecordCodec.HEADER_SIZE + RecordCodec.up8(4L * dimension);
    }

    long metadataOffset() {
        return keyOffset() + keySize;
    }

    long payloadOffset() {
        return metadataOffset() + metadataSize;
    }

    /**
     * The value of the field whose name is {@code nameUtf8}, as a slice, or nothing when there
     * is no such field.
     *
     * @throws CorruptRecordException when the fields do not fit their sizes
     */
    public Optional<MemorySegment> metadataValue(byte[] nameUtf8) throws CorruptRecordException {
        Objects.requireNonNull(nameUtf8, "nameUtf8");
        long end = metadataOffset() + metadataSize;
        long position = metadataOffset();
        for (int i = 0; i < fieldCount; i++) {
            if (end - position < 4) {
                throw RecordCodec.corrupt("field " + i + " has no room for its sizes", position - offset);
            }
            int nameSize = memory.get(RecordCodec.U16, position) & 0xFFFF;
            int valueSize = memory.get(RecordCodec.U16, position + 2) & 0xFFFF;
            long name = position + 4;
            long value = name + nameSize;
            long next = value + valueSize;
            if (next > end) {
                throw RecordCodec.corrupt("field " + i + " runs past metadataSize", position - offset);
            }
            if (nameSize == nameUtf8.length && equalsBytes(name, nameUtf8)) {
                return Optional.of(memory.asSlice(value, valueSize));
            }
            position = next;
        }
        return Optional.empty();
    }

    private boolean equalsBytes(long at, byte[] bytes) {
        for (int i = 0; i < bytes.length; i++) {
            if (memory.get(ValueLayout.JAVA_BYTE, at + i) != bytes[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Copies a {@code put} into a {@link VectorRecord} that does not depend on this memory.
     *
     * <p>It checks only what it reads: that the fields fit their sizes, the text is UTF-8, the
     * names are unique and the components finite. It does not compare the stored magnitude, the
     * order of the names or the filler; {@link RecordCodec#check} is the full validation.
     *
     * @throws CorruptRecordException when a part it reads breaks a rule of the format
     * @throws IllegalStateException when the entry is not a {@code put}
     */
    public VectorRecord toRecord() throws CorruptRecordException {
        if (kind != RecordCodec.KIND_PUT) {
            throw new IllegalStateException("toRecord needs a put, this entry has kind " + kind);
        }
        byte[] keyBytes = new byte[keySize];
        MemorySegment.copy(memory, ValueLayout.JAVA_BYTE, keyOffset(), keyBytes, 0, keySize);
        float[] components = new float[dimension];
        MemorySegment.copy(memory, RecordCodec.F32, offset + RecordCodec.HEADER_SIZE, components, 0, dimension);
        Vector vector;
        try {
            vector = Vector.wrap(components);
        } catch (IllegalArgumentException e) {
            throw RecordCodec.corrupt("vector has a component that is not finite", RecordCodec.HEADER_SIZE);
        }

        Map<String, String> fields = new HashMap<>();
        long end = metadataOffset() + metadataSize;
        long position = metadataOffset();
        for (int i = 0; i < fieldCount; i++) {
            if (end - position < 4) {
                throw RecordCodec.corrupt("field " + i + " has no room for its sizes", position - offset);
            }
            int nameSize = memory.get(RecordCodec.U16, position) & 0xFFFF;
            int valueSize = memory.get(RecordCodec.U16, position + 2) & 0xFFFF;
            long name = position + 4;
            long value = name + nameSize;
            long next = value + valueSize;
            if (next > end) {
                throw RecordCodec.corrupt("field " + i + " runs past metadataSize", position - offset);
            }
            if (Utf8.firstInvalid(memory, name, nameSize) >= 0 || Utf8.firstInvalid(memory, value, valueSize) >= 0) {
                throw RecordCodec.corrupt("field " + i + " is not valid UTF-8", position - offset);
            }
            String fieldName = text(name, nameSize);
            if (fields.put(fieldName, text(value, valueSize)) != null) {
                throw RecordCodec.corrupt("name of field " + i + " appears twice", name - offset);
            }
            position = next;
        }
        if (position != end) {
            throw RecordCodec.corrupt("fields do not fill metadataSize", position - offset);
        }

        Optional<Payload> payload = Optional.empty();
        if (hasPayload) {
            byte[] payloadBytes = new byte[(int) payloadSize];
            MemorySegment.copy(memory, ValueLayout.JAVA_BYTE, payloadOffset(), payloadBytes, 0, payloadBytes.length);
            payload = Optional.of(Payload.wrap(payloadBytes));
        }
        try {
            return new VectorRecord(Key.wrap(keyBytes), vector, fields, payload);
        } catch (IllegalArgumentException e) {
            throw RecordCodec.corrupt("record breaks a limit of its value type", 0);
        }
    }

    private String text(long at, int size) {
        byte[] bytes = new byte[size];
        MemorySegment.copy(memory, ValueLayout.JAVA_BYTE, at, bytes, 0, size);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
