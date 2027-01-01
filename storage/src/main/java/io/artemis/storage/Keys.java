package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** Compares keys where they lie. */
final class Keys {

    private Keys() {
    }

    /** Compares as unsigned bytes, a shorter key before a longer one that starts with it. */
    static int compare(MemorySegment memory, long at, long size, MemorySegment key) {
        long length = key.byteSize();
        long differs = MemorySegment.mismatch(memory, at, at + size, key, 0, length);
        if (differs < 0) {
            return 0;
        }
        if (differs == size || differs == length) {
            return Long.compare(size, length);
        }
        return Byte.compareUnsigned(memory.get(ValueLayout.JAVA_BYTE, at + differs),
                key.get(ValueLayout.JAVA_BYTE, differs));
    }
}
