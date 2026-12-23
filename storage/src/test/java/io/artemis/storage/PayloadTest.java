package io.artemis.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PayloadTest {

    @Test
    void acceptsTheLimitAndRefusesOneMore() {
        // TST-013 U-5, REQ-022 AC1
        assertEquals(Payload.MAX_LENGTH, Payload.of(new byte[Payload.MAX_LENGTH]).length());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Payload.of(new byte[Payload.MAX_LENGTH + 1]));
        assertEquals("payload is 1048577 bytes, max is 1048576", e.getMessage());
    }

    @Test
    void emptyPayloadIsAValue() {
        // TST-013 U-1, REQ-022 AC1
        assertEquals(0, Payload.of(new byte[0]).length());
    }

    @Test
    void copiesOnTheWayInAndOut() {
        byte[] source = {1, 2, 3};
        Payload payload = Payload.of(source);
        source[0] = 9;
        payload.toBytes()[1] = 9;
        assertEquals(Payload.of(new byte[]{1, 2, 3}), payload);
    }

    @Test
    void equalByContentAndHidesItInToString() {
        assertEquals(Payload.of(new byte[]{1}), Payload.of(new byte[]{1}));
        assertNotEquals(Payload.of(new byte[]{1}), Payload.of(new byte[]{2}));
        assertEquals("Payload[3 bytes]", Payload.of(new byte[]{'a', 'b', 'c'}).toString());
    }
}
