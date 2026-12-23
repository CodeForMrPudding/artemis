package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MagnitudeTest {

    @Test
    void givesTheBitsTheCodecStores() {
        // TST-003 U-9, DES-013
        // The magnitude that RecordCodec wrote into TST-013's file of expected bytes for a put,
        // whose vector is (0.1, −0.0, 3.5): bytes 24 to 31 of storage's put.bin.
        assertEquals(0x400C02ECD480A87FL, Double.doubleToRawLongBits(Magnitude.of(new float[]{0.1f, -0.0f, 3.5f})));
        Random random = new Random(9);
        for (int n = 0; n < 200; n++) {
            float[] v = TestData.vector(n % 6, 1 + random.nextInt(4096), random);
            double sum = 0.0;
            for (float c : v) {
                sum += (double) c * (double) c;
            }
            assertEquals(Double.doubleToRawLongBits(Math.sqrt(sum)), Double.doubleToRawLongBits(Magnitude.of(v)));
        }
        assertEquals(0L, Double.doubleToRawLongBits(Magnitude.of(new float[768])), "exactly +0.0 for zeros");
    }
}
