package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

/**
 * Writes and reads the binary format of one entry (DES-013), in memory the caller owns.
 *
 * <p>An entry is a header of 32 bytes, then the vector, the key, the metadata and the
 * payload, each part ending at a multiple of 8. All numbers are little-endian (ADR-004). There
 * are three kinds: a {@code put} holds a whole record, a {@code delete} only a key, and an
 * {@code event} an audit event's id as its key and its content as its payload.
 *
 * <p>Reading has two levels. {@link #open} checks the header against the bytes given, for
 * bytes whose checksum was just verified. {@link #check} checks every rule of the format, for
 * bytes from another node. Neither creates objects on the heap, and neither reads outside the
 * bytes given. A broken rule is a {@link CorruptRecordException} that names the rule and the
 * byte of the entry where it broke, and never contains client bytes.
 *
 * <p>The codec keeps no state, so every call may be repeated and used from any thread.
 */
public final class RecordCodec {

    /** Kind of an entry that holds a whole record. */
    public static final int KIND_PUT = 1;

    /** Kind of an entry that deletes a key. */
    public static final int KIND_DELETE = 2;

    /** Kind of an entry that holds an audit event (ADR-018). */
    public static final int KIND_EVENT = 3;

    /** Bytes of the header. */
    public static final int HEADER_SIZE = 32;

    /** The largest {@code metadataSize}: 64 fields of 4 + 128 + 1,024 bytes. */
    public static final int MAX_METADATA_SIZE = 73_984;

    /** The largest entry, in bytes. */
    public static final int MAX_ENTRY_SIZE = 1_140_000;

    static final int OFFSET_KIND = 0;
    static final int OFFSET_FLAGS = 1;
    static final int OFFSET_KEY_SIZE = 2;
    static final int OFFSET_DIMENSION = 4;
    static final int OFFSET_FIELD_COUNT = 6;
    static final int OFFSET_METADATA_SIZE = 8;
    static final int OFFSET_PAYLOAD_SIZE = 12;
    static final int OFFSET_ORDER = 16;
    static final int OFFSET_MAGNITUDE = 24;

    static final int FLAG_PAYLOAD = 1;

    static final ValueLayout.OfShort U16 = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final ValueLayout.OfInt U32 = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final ValueLayout.OfDouble F64 = ValueLayout.JAVA_DOUBLE_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final ValueLayout.OfFloat F32 = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private RecordCodec() {
    }

    // ---- Sizes ----

    /** The encoded size of a {@code put} of {@code record}; a storage quota counts it (REQ-019 AC2). */
    public static long sizeOf(VectorRecord record) {
        Objects.requireNonNull(record, "record");
        long metadataSize = 0;
        for (Map.Entry<String, String> field : record.metadata().entrySet()) {
            metadataSize += 4L + Utf8.encodedLength(field.getKey(), "metadata name")
                    + Utf8.encodedLength(field.getValue(), "metadata value");
        }
        long payloadSize = record.payload().map(Payload::length).orElse(0);
        return entrySize(record.vector().dimension(), record.key().length(), metadataSize, payloadSize);
    }

    /** The encoded size of a {@code delete} of {@code key}. */
    public static long sizeOfDelete(Key key) {
        Objects.requireNonNull(key, "key");
        return entrySize(0, key.length(), 0, 0);
    }

    /** The encoded size of an {@code event} with {@code eventId} and {@code content}. */
    public static long sizeOfEvent(Key eventId, Payload content) {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(content, "content");
        return entrySize(0, eventId.length(), 0, content.length());
    }

    static long entrySize(long dimension, long keySize, long metadataSize, long payloadSize) {
        return HEADER_SIZE + up8(4L * dimension) + up8(keySize + metadataSize + payloadSize);
    }

    static long up8(long n) {
        return (n + 7) & ~7L;
    }

    // ---- Encoding ----

    /**
     * Writes a {@code put} of {@code record} at {@code offset} of {@code target}. Metadata is
     * written sorted by name as unsigned bytes, so equal metadata gives equal bytes. The
     * magnitude is added in float64 from component 0 (DES-013).
     *
     * @param hash the hash of the key (ADR-008), which the shard leader's node computed
     * @return the number of bytes written, equal to {@link #sizeOf}
     * @throws IllegalArgumentException when the entry does not fit in {@code target} from
     *     {@code offset}
     */
    public static long encodePut(VectorRecord record, long hash, MemorySegment target, long offset) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(target, "target");
        Map<String, String> metadata = record.metadata();
        int fieldCount = metadata.size();
        byte[][] names = null;
        byte[][] values = null;
        long metadataSize = 0;
        if (fieldCount > 0) {
            names = new byte[fieldCount][];
            values = new byte[fieldCount][];
            int i = 0;
            for (Map.Entry<String, String> field : metadata.entrySet()) {
                names[i] = field.getKey().getBytes(StandardCharsets.UTF_8);
                values[i] = field.getValue().getBytes(StandardCharsets.UTF_8);
                metadataSize += 4L + names[i].length + values[i].length;
                i++;
            }
            sortByName(names, values);
        }
        Vector vector = record.vector();
        Key key = record.key();
        boolean hasPayload = record.payload().isPresent();
        int payloadSize = hasPayload ? record.payload().get().length() : 0;
        int dimension = vector.dimension();
        long size = entrySize(dimension, key.length(), metadataSize, payloadSize);
        requireRoom(target, offset, size);

        writeHeader(target, offset, KIND_PUT, hasPayload ? FLAG_PAYLOAD : 0, key.length(), dimension,
                fieldCount, metadataSize, payloadSize, hash, vector.magnitude());
        long position = offset + HEADER_SIZE;
        vector.copyTo(target, position);
        position += 4L * dimension;
        position = zeroTo(target, position, offset + HEADER_SIZE + up8(4L * dimension));
        key.copyTo(target, position);
        position += key.length();
        for (int i = 0; i < fieldCount; i++) {
            target.set(U16, position, (short) names[i].length);
            target.set(U16, position + 2, (short) values[i].length);
            position += 4;
            MemorySegment.copy(names[i], 0, target, ValueLayout.JAVA_BYTE, position, names[i].length);
            position += names[i].length;
            MemorySegment.copy(values[i], 0, target, ValueLayout.JAVA_BYTE, position, values[i].length);
            position += values[i].length;
        }
        if (hasPayload) {
            record.payload().get().copyTo(target, position);
            position += payloadSize;
        }
        zeroTo(target, position, offset + size);
        return size;
    }

    /**
     * Writes a {@code delete} of {@code key} at {@code offset} of {@code target}.
     *
     * @return the number of bytes written, equal to {@link #sizeOfDelete}
     * @throws IllegalArgumentException when the entry does not fit
     */
    public static long encodeDelete(Key key, long hash, MemorySegment target, long offset) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(target, "target");
        long size = sizeOfDelete(key);
        requireRoom(target, offset, size);
        writeHeader(target, offset, KIND_DELETE, 0, key.length(), 0, 0, 0, 0, hash, 0.0);
        long position = offset + HEADER_SIZE;
        key.copyTo(target, position);
        zeroTo(target, position + key.length(), offset + size);
        return size;
    }

    /**
     * Writes an {@code event} at {@code offset} of {@code target}: {@code eventId} as its key,
     * {@code timeMillis} as its {@code order}, and {@code content} as its payload (ADR-018).
     *
     * @param timeMillis the event's time in milliseconds since 1970, UTC
     * @return the number of bytes written, equal to {@link #sizeOfEvent}
     * @throws IllegalArgumentException when the entry does not fit
     */
    public static long encodeEvent(Key eventId, long timeMillis, Payload content, MemorySegment target, long offset) {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(target, "target");
        long size = sizeOfEvent(eventId, content);
        requireRoom(target, offset, size);
        writeHeader(target, offset, KIND_EVENT, FLAG_PAYLOAD, eventId.length(), 0, 0, 0, content.length(),
                timeMillis, 0.0);
        long position = offset + HEADER_SIZE;
        eventId.copyTo(target, position);
        position += eventId.length();
        content.copyTo(target, position);
        zeroTo(target, position + content.length(), offset + size);
        return size;
    }

    private static void writeHeader(MemorySegment target, long offset, int kind, int flags, int keySize,
            int dimension, int fieldCount, long metadataSize, long payloadSize, long order, double magnitude) {
        target.set(ValueLayout.JAVA_BYTE, offset + OFFSET_KIND, (byte) kind);
        target.set(ValueLayout.JAVA_BYTE, offset + OFFSET_FLAGS, (byte) flags);
        target.set(U16, offset + OFFSET_KEY_SIZE, (short) keySize);
        target.set(U16, offset + OFFSET_DIMENSION, (short) dimension);
        target.set(U16, offset + OFFSET_FIELD_COUNT, (short) fieldCount);
        target.set(U32, offset + OFFSET_METADATA_SIZE, (int) metadataSize);
        target.set(U32, offset + OFFSET_PAYLOAD_SIZE, (int) payloadSize);
        target.set(I64, offset + OFFSET_ORDER, order);
        target.set(F64, offset + OFFSET_MAGNITUDE, magnitude);
    }

    private static void requireRoom(MemorySegment target, long offset, long size) {
        if (offset < 0 || offset > target.byteSize() || target.byteSize() - offset < size) {
            throw new IllegalArgumentException("target has " + Math.max(0, target.byteSize() - Math.max(0, offset))
                    + " bytes from offset " + offset + ", entry needs " + size);
        }
    }

    private static long zeroTo(MemorySegment target, long from, long to) {
        for (long i = from; i < to; i++) {
            target.set(ValueLayout.JAVA_BYTE, i, (byte) 0);
        }
        return to;
    }

    /** Insertion sort by name as unsigned bytes; at most 64 fields, so it stays quick. */
    private static void sortByName(byte[][] names, byte[][] values) {
        for (int i = 1; i < names.length; i++) {
            byte[] name = names[i];
            byte[] value = values[i];
            int j = i - 1;
            while (j >= 0 && Arrays.compareUnsigned(names[j], name) > 0) {
                names[j + 1] = names[j];
                values[j + 1] = values[j];
                j--;
            }
            names[j + 1] = name;
            values[j + 1] = value;
        }
    }

    // ---- Reading ----

    /**
     * Opens the entry of {@code length} bytes at {@code offset} of {@code memory}, checking the
     * kind, the flags, each size against its limit, and that the size of the entry equals
     * {@code length} (DES-013). Use it for bytes whose checksum was just verified; use
     * {@link #check} for bytes from another node.
     *
     * @throws CorruptRecordException when a rule that {@code open} checks is broken
     * @throws IllegalArgumentException when {@code offset} and {@code length} lie outside
     *     {@code memory}
     */
    public static RecordView open(MemorySegment memory, long offset, long length) throws CorruptRecordException {
        Objects.requireNonNull(memory, "memory");
        if (offset < 0 || length < 0 || offset > memory.byteSize() || memory.byteSize() - offset < length) {
            throw new IllegalArgumentException("range of " + length + " bytes at offset " + offset
                    + " lies outside memory of " + memory.byteSize() + " bytes");
        }
        if (length < HEADER_SIZE) {
            throw corrupt("entry is " + length + " bytes, shorter than its header of " + HEADER_SIZE, 0);
        }
        int kind = memory.get(ValueLayout.JAVA_BYTE, offset + OFFSET_KIND) & 0xFF;
        if (kind != KIND_PUT && kind != KIND_DELETE && kind != KIND_EVENT) {
            throw corrupt("kind is " + kind + ", must be 1, 2 or 3", OFFSET_KIND);
        }
        int flags = memory.get(ValueLayout.JAVA_BYTE, offset + OFFSET_FLAGS) & 0xFF;
        if ((flags & ~FLAG_PAYLOAD) != 0) {
            throw corrupt("flags has bits " + Integer.toHexString(flags & ~FLAG_PAYLOAD) + " set that must be 0",
                    OFFSET_FLAGS);
        }
        boolean hasPayload = (flags & FLAG_PAYLOAD) != 0;
        if (kind == KIND_DELETE && hasPayload) {
            throw corrupt("flags bit 0 is set for a delete", OFFSET_FLAGS);
        }
        if (kind == KIND_EVENT && !hasPayload) {
            throw corrupt("flags bit 0 is not set for an event", OFFSET_FLAGS);
        }
        int keySize = memory.get(U16, offset + OFFSET_KEY_SIZE) & 0xFFFF;
        if (keySize < 1 || keySize > Key.MAX_LENGTH) {
            throw corrupt("keySize is " + keySize + ", must be 1 to " + Key.MAX_LENGTH, OFFSET_KEY_SIZE);
        }
        int dimension = memory.get(U16, offset + OFFSET_DIMENSION) & 0xFFFF;
        int fieldCount = memory.get(U16, offset + OFFSET_FIELD_COUNT) & 0xFFFF;
        long metadataSize = memory.get(U32, offset + OFFSET_METADATA_SIZE) & 0xFFFF_FFFFL;
        long payloadSize = memory.get(U32, offset + OFFSET_PAYLOAD_SIZE) & 0xFFFF_FFFFL;
        if (kind == KIND_PUT) {
            if (dimension < 1 || dimension > VectorRecord.MAX_DIMENSION) {
                throw corrupt("dimension is " + dimension + ", must be 1 to " + VectorRecord.MAX_DIMENSION,
                        OFFSET_DIMENSION);
            }
            if (fieldCount > VectorRecord.MAX_FIELDS) {
                throw corrupt("fieldCount is " + fieldCount + ", max is " + VectorRecord.MAX_FIELDS,
                        OFFSET_FIELD_COUNT);
            }
            if (metadataSize > MAX_METADATA_SIZE) {
                throw corrupt("metadataSize is " + metadataSize + ", max is " + MAX_METADATA_SIZE,
                        OFFSET_METADATA_SIZE);
            }
        } else {
            if (dimension != 0) {
                throw corrupt("dimension is " + dimension + ", must be 0 for this kind", OFFSET_DIMENSION);
            }
            if (fieldCount != 0) {
                throw corrupt("fieldCount is " + fieldCount + ", must be 0 for this kind", OFFSET_FIELD_COUNT);
            }
            if (metadataSize != 0) {
                throw corrupt("metadataSize is " + metadataSize + ", must be 0 for this kind", OFFSET_METADATA_SIZE);
            }
        }
        if (payloadSize > Payload.MAX_LENGTH) {
            throw corrupt("payloadSize is " + payloadSize + ", max is " + Payload.MAX_LENGTH, OFFSET_PAYLOAD_SIZE);
        }
        if (!hasPayload && payloadSize != 0) {
            throw corrupt("payloadSize is " + payloadSize + ", must be 0 without flag bit 0", OFFSET_PAYLOAD_SIZE);
        }
        long size = entrySize(dimension, keySize, metadataSize, payloadSize);
        if (size != length) {
            throw corrupt("entry size from its header is " + size + ", but " + length + " bytes were given", 0);
        }
        return new RecordView(memory, offset, kind, hasPayload, keySize, dimension, fieldCount, metadataSize,
                payloadSize, memory.get(I64, offset + OFFSET_ORDER), memory.get(F64, offset + OFFSET_MAGNITUDE));
    }

    /**
     * Checks every rule of the format for the entry of {@code length} bytes at {@code offset}
     * of {@code memory}: those of {@link #open}, and finite components, the magnitude, strict
     * UTF-8, names sorted and unique, fields that fill {@code metadataSize} exactly, and zeros
     * in every filler and unused field (DES-013). Use it for entries from another node, before
     * they enter the log.
     *
     * @throws CorruptRecordException naming the first rule that is broken and its byte
     * @throws IllegalArgumentException when {@code offset} and {@code length} lie outside
     *     {@code memory}
     */
    public static void check(MemorySegment memory, long offset, long length) throws CorruptRecordException {
        RecordView view = open(memory, offset, length);
        int dimension = view.dimension();
        long vectorEnd = HEADER_SIZE + 4L * dimension;
        if (view.kind() == KIND_PUT) {
            double sum = 0.0;
            for (int i = 0; i < dimension; i++) {
                float component = memory.get(F32, offset + HEADER_SIZE + 4L * i);
                if (!Float.isFinite(component)) {
                    throw corrupt("component " + i + " is not finite", HEADER_SIZE + 4L * i);
                }
                double d = component;
                sum += d * d;
            }
            long expected = Double.doubleToRawLongBits(Math.sqrt(sum));
            if (Double.doubleToRawLongBits(view.magnitude()) != expected) {
                throw corrupt("magnitude does not match the components", OFFSET_MAGNITUDE);
            }
        } else if (Double.doubleToRawLongBits(view.magnitude()) != 0L) {
            throw corrupt("magnitude must be 0 for this kind", OFFSET_MAGNITUDE);
        }
        requireZeros(memory, offset, vectorEnd, HEADER_SIZE + up8(4L * dimension), "filler after the vector");

        long metadataStart = view.metadataOffset() - offset;
        long metadataEnd = metadataStart + view.metadataSize();
        long position = metadataStart;
        long previousName = -1;
        int previousNameSize = 0;
        for (int i = 0; i < view.fieldCount(); i++) {
            if (metadataEnd - position < 4) {
                throw corrupt("field " + i + " has no room for its sizes in metadataSize", position);
            }
            int nameSize = memory.get(U16, offset + position) & 0xFFFF;
            int valueSize = memory.get(U16, offset + position + 2) & 0xFFFF;
            if (nameSize > VectorRecord.MAX_NAME_BYTES) {
                throw corrupt("nameSize of field " + i + " is " + nameSize + ", max is " + VectorRecord.MAX_NAME_BYTES,
                        position);
            }
            if (valueSize > VectorRecord.MAX_VALUE_BYTES) {
                throw corrupt("valueSize of field " + i + " is " + valueSize + ", max is "
                        + VectorRecord.MAX_VALUE_BYTES, position + 2);
            }
            long name = position + 4;
            long value = name + nameSize;
            long next = value + valueSize;
            if (next > metadataEnd) {
                throw corrupt("field " + i + " runs past metadataSize", position);
            }
            long bad = Utf8.firstInvalid(memory, offset + name, nameSize);
            if (bad >= 0) {
                throw corrupt("name of field " + i + " is not valid UTF-8", name + bad);
            }
            bad = Utf8.firstInvalid(memory, offset + value, valueSize);
            if (bad >= 0) {
                throw corrupt("value of field " + i + " is not valid UTF-8", value + bad);
            }
            if (previousName >= 0
                    && compareUnsigned(memory, offset + previousName, previousNameSize, offset + name, nameSize) >= 0) {
                throw corrupt("name of field " + i + " is not after the name before it", name);
            }
            previousName = name;
            previousNameSize = nameSize;
            position = next;
        }
        if (position != metadataEnd) {
            throw corrupt("fields fill " + (position - metadataStart) + " bytes of metadataSize "
                    + view.metadataSize(), position);
        }
        long restEnd = view.payloadOffset() - offset + view.payloadSize();
        requireZeros(memory, offset, restEnd, length, "filler at the end");
    }

    private static void requireZeros(MemorySegment memory, long offset, long from, long to, String what)
            throws CorruptRecordException {
        for (long i = from; i < to; i++) {
            if (memory.get(ValueLayout.JAVA_BYTE, offset + i) != 0) {
                throw corrupt(what + " is not zero", i);
            }
        }
    }

    static int compareUnsigned(MemorySegment memory, long a, int aSize, long b, int bSize) {
        int n = Math.min(aSize, bSize);
        for (int i = 0; i < n; i++) {
            int x = memory.get(ValueLayout.JAVA_BYTE, a + i) & 0xFF;
            int y = memory.get(ValueLayout.JAVA_BYTE, b + i) & 0xFF;
            if (x != y) {
                return x - y;
            }
        }
        return aSize - bSize;
    }

    static CorruptRecordException corrupt(String rule, long byteOfEntry) {
        return new CorruptRecordException(rule + ", at byte " + byteOfEntry + " of the entry");
    }
}
