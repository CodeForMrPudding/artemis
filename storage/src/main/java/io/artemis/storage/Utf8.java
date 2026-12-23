package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Strict UTF-8 for the names and values of metadata (DES-013): lengths counted without a copy,
 * and bytes checked without creating objects.
 */
final class Utf8 {

    private Utf8() {
    }

    /**
     * The number of UTF-8 bytes of {@code text}, counted without encoding it.
     *
     * @throws IllegalArgumentException when {@code text} holds half of a surrogate pair, which
     *     UTF-8 cannot hold; the message names {@code what} and the position, never the text
     */
    static int encodedLength(String text, String what) {
        int bytes = 0;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c)) {
                if (i + 1 < length && Character.isLowSurrogate(text.charAt(i + 1))) {
                    bytes += 4;
                    i++;
                } else {
                    throw new IllegalArgumentException(
                            what + " is not valid UTF-8: unpaired surrogate at char " + i);
                }
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException(
                        what + " is not valid UTF-8: unpaired surrogate at char " + i);
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    /**
     * The offset, from {@code offset}, of the first byte that breaks strict UTF-8, or -1 when
     * all {@code length} bytes are valid. Overlong forms, surrogates (also as CESU-8) and code
     * points above U+10FFFF are invalid. Reads only the bytes given, and creates no objects.
     */
    static long firstInvalid(MemorySegment memory, long offset, long length) {
        long end = offset + length;
        long i = offset;
        while (i < end) {
            int b0 = memory.get(ValueLayout.JAVA_BYTE, i) & 0xFF;
            if (b0 < 0x80) {
                i++;
                continue;
            }
            int need;
            int min;
            int max;
            if (b0 >= 0xC2 && b0 <= 0xDF) {
                need = 1;
                min = 0x80;
                max = 0xBF;
            } else if (b0 == 0xE0) {
                need = 2;
                min = 0xA0;
                max = 0xBF;
            } else if (b0 == 0xED) {
                need = 2;
                min = 0x80;
                max = 0x9F;
            } else if (b0 >= 0xE1 && b0 <= 0xEF) {
                need = 2;
                min = 0x80;
                max = 0xBF;
            } else if (b0 == 0xF0) {
                need = 3;
                min = 0x90;
                max = 0xBF;
            } else if (b0 >= 0xF1 && b0 <= 0xF3) {
                need = 3;
                min = 0x80;
                max = 0xBF;
            } else if (b0 == 0xF4) {
                need = 3;
                min = 0x80;
                max = 0x8F;
            } else {
                return i - offset;
            }
            if (i + need >= end) {
                return i - offset;
            }
            int b1 = memory.get(ValueLayout.JAVA_BYTE, i + 1) & 0xFF;
            if (b1 < min || b1 > max) {
                return i - offset;
            }
            for (int k = 2; k <= need; k++) {
                int bk = memory.get(ValueLayout.JAVA_BYTE, i + k) & 0xFF;
                if (bk < 0x80 || bk > 0xBF) {
                    return i - offset;
                }
            }
            i += need + 1;
        }
        return -1;
    }
}
