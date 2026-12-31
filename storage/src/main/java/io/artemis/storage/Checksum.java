package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.util.zip.CRC32C;

/** A CRC32C over numbers and bytes, in the order they are added (ADR-004). For one thread. */
final class Checksum {

    private final CRC32C crc = new CRC32C();
    private final byte[] number = new byte[Long.BYTES];

    /** Starts again from nothing. */
    Checksum reset() {
        crc.reset();
        return this;
    }

    Checksum add(long value) {
        for (int i = 0; i < Long.BYTES; i++) {
            number[i] = (byte) (value >>> (8 * i));
        }
        crc.update(number, 0, Long.BYTES);
        return this;
    }

    Checksum add(MemorySegment bytes) {
        crc.update(bytes.asByteBuffer());
        return this;
    }

    int value() {
        return (int) crc.getValue();
    }
}
