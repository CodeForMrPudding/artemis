package io.artemis.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyTest {

    @Test
    void equalByContentNotIdentity() {
        Key a = Key.of(new byte[]{1, 2, 3});
        Key b = Key.of(new byte[]{1, 2, 3});
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void ordersBytesAsUnsigned() {
        Key low = Key.of(new byte[]{0x01});
        Key high = Key.of(new byte[]{(byte) 0xFF});
        assertTrue(low.compareTo(high) < 0, "0xFF must sort after 0x01, not as -1");
    }

    @Test
    void prefixSortsBeforeLongerKey() {
        assertTrue(Key.of("ab").compareTo(Key.of("abc")) < 0);
    }

    @Test
    void mutatingSourceArrayDoesNotChangeKey() {
        byte[] source = {1, 2, 3};
        Key key = Key.of(source);
        source[0] = 9;
        assertEquals(Key.of(new byte[]{1, 2, 3}), key);
    }

    @Test
    void mutatingReturnedBytesDoesNotChangeKey() {
        Key key = Key.of("abc");
        key.toBytes()[0] = 'z';
        assertEquals(Key.of("abc"), key);
    }

    @Test
    void rejectsEmptyAndOversizedKeys() {
        assertThrows(IllegalArgumentException.class, () -> Key.of(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> Key.of(new byte[Key.MAX_LENGTH + 1]));
        assertEquals(Key.MAX_LENGTH, Key.of(new byte[Key.MAX_LENGTH]).length());
    }

    @Test
    void differentKeysAreNotEqual() {
        assertNotEquals(Key.of("a"), Key.of("b"));
    }
}
