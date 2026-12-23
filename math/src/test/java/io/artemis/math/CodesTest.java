package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodesTest {

    @Test
    void scalesAndCodesFollowTheRules() {
        // TST-003 U-11
        assertEquals(1f, Codes.scale(new float[]{-127f, 3f}));
        assertEquals(0f, Codes.scale(new float[8]), "a vector of zeros has scale 0");
        assertArrayEquals(new byte[8], Codes.encode(new float[8], 0f));
        assertEquals(Float.MIN_VALUE, Codes.scale(new float[]{Float.MIN_VALUE, 0f}), "tiny components keep a scale");
        // Its scale is the smallest float32 itself, since largest ÷ 127 would underflow to 0, so its code is 1, not 0.
        assertEquals(1, Codes.encode(new float[]{Float.MIN_VALUE}, Codes.scale(new float[]{Float.MIN_VALUE}))[0]);
        // Ties to even: 2.5 → 2, 3.5 → 4, −2.5 → −2.
        assertArrayEquals(new byte[]{2, 4, -2, 0}, Codes.encode(new float[]{2.5f, 3.5f, -2.5f, 0.5f}, 1f));
        // Past ±127 the code stays at ±127.
        assertArrayEquals(new byte[]{127, -127, 127}, Codes.encode(new float[]{200f, -1e30f, 128f}, 1f));
        float[] v = {0.3f, -1.27f, 0.01f};
        float scale = Codes.scale(v);
        byte[] code = Codes.encode(v, scale);
        assertEquals(-127, code[1]);
        for (int i = 0; i < v.length; i++) {
            assertEquals((byte) Math.rint(v[i] / scale), code[i]);
        }
        assertThrows(IllegalArgumentException.class, () -> Codes.encode(v, scale, new byte[2]));
    }

    @Test
    void theManhattanScaleTakesTheLargestFloatPastIt() {
        // TST-003 U-11
        Codes.Histogram huge = new Codes.Histogram();
        huge.add(new float[]{Float.MAX_VALUE, -Float.MAX_VALUE});
        assertEquals(Float.MAX_VALUE / 127, huge.scale());
        assertEquals(0f, new Codes.Histogram().scale(), "nothing added");
    }

    @Test
    void theManhattanScaleIsWithinOneIn128OfTheTrueValue() {
        // TST-003 U-12
        Random random = new Random(12);
        for (int kind = 0; kind < TestData.KINDS.length; kind++) {
            Codes.Histogram histogram = new Codes.Histogram();
            float[] all = new float[0];
            for (int v = 0; v < 50; v++) {
                float[] vector = TestData.vector(kind, 768, random);
                histogram.add(vector);
                int at = all.length;
                all = Arrays.copyOf(all, at + vector.length);
                System.arraycopy(vector, 0, all, at, vector.length);
            }
            float[] sorted = new float[all.length];
            for (int i = 0; i < all.length; i++) {
                sorted[i] = Math.abs(all[i]);
            }
            Arrays.sort(sorted);
            double truth = sorted[(int) Math.ceil(sorted.length * 0.999) - 1];
            double edge = (double) histogram.scale() * 127;
            assertTrue(edge >= truth * (1 - 1e-6), TestData.KINDS[kind] + ": edge " + edge + " below " + truth);
            assertTrue(edge <= truth * (1 + 1.0 / 128) + 1e-300, TestData.KINDS[kind] + ": edge " + edge + " vs " + truth);
        }
    }

    @Test
    void wholeNumbersMatchPlainLoopsAtTheirLargest() {
        // TST-003 U-13
        int n = 4096;
        byte[] max = new byte[n];
        byte[] min = new byte[n];
        Arrays.fill(max, (byte) 127);
        Arrays.fill(min, (byte) -127);
        assertEquals(4096 * 127 * 127, Codes.dot(max, max));
        assertEquals(-4096 * 127 * 127, Codes.dot(max, min));
        assertEquals(4096 * 254, Codes.manhattan(max, min));
        assertEquals(4096 * 254, Codes.manhattan(max, MemorySegment.ofArray(min), 0));
        Random random = new Random(13);
        byte[] a = new byte[n];
        byte[] b = new byte[n + 8];
        for (int i = 0; i < n; i++) {
            a[i] = (byte) (random.nextInt(255) - 127);
            b[i + 8] = (byte) (random.nextInt(255) - 127);
        }
        long dot = 0;
        long l1 = 0;
        for (int i = 0; i < n; i++) {
            dot += (long) a[i] * b[i + 8];
            l1 += Math.abs(a[i] - b[i + 8]);
        }
        assertEquals(dot, Codes.dot(a, MemorySegment.ofArray(b), 8));
        assertEquals(l1, Codes.manhattan(a, MemorySegment.ofArray(b), 8));
        assertEquals(dot, Codes.dot(a, Arrays.copyOfRange(b, 8, n + 8)));
        // TST-003 U-8: codes of different lengths.
        assertThrows(IllegalArgumentException.class, () -> Codes.dot(new byte[3], new byte[4]));
        assertThrows(IllegalArgumentException.class, () -> Codes.manhattan(new byte[3], new byte[4]));
    }

    @Test
    void theVectorSumsEqualPlainLoopsAtEveryLength() {
        // TST-003 U-13
        Random random = new Random(130);
        for (int n = 1; n <= 100; n++) {
            byte[] a = new byte[n];
            byte[] b = new byte[n + 3];
            for (int i = 0; i < n; i++) {
                a[i] = (byte) (random.nextInt(255) - 127);
                b[i + 3] = (byte) (random.nextInt(255) - 127);
            }
            int dot = 0;
            int l1 = 0;
            for (int i = 0; i < n; i++) {
                dot += a[i] * b[i + 3];
                l1 += Math.abs(a[i] - b[i + 3]);
            }
            assertEquals(dot, CodesVector.dot(a, MemorySegment.ofArray(b), 3), "n=" + n);
            assertEquals(l1, CodesVector.manhattan(a, MemorySegment.ofArray(b), 3), "n=" + n);
        }
    }

    @Test
    void estimatesEqualTheDistanceOnWholeMultiplesOfTheScale() {
        // TST-003 U-14
        Random random = new Random(14);
        int n = 64;
        float sq = 0.25f;
        float sr = 0.5f;
        byte[] cq = new byte[n];
        byte[] cr = new byte[n];
        float[] q = new float[n];
        float[] r = new float[n];
        for (int i = 0; i < n; i++) {
            cq[i] = (byte) (random.nextInt(255) - 127);
            cr[i] = (byte) (random.nextInt(255) - 127);
            q[i] = cq[i] * sq;
            r[i] = cr[i] * sr;
        }
        long c = Codes.dot(cq, cr);
        double mq = Magnitude.of(q);
        double mr = Magnitude.of(r);
        double dot = 0;
        double squares = 0;
        for (int i = 0; i < n; i++) {
            dot += (double) q[i] * r[i];
            squares += ((double) q[i] - r[i]) * ((double) q[i] - r[i]);
        }
        assertEquals(-dot, Codes.estimate(Metric.DOT, c, sq, sr, mq, mr), 1e-9);
        assertEquals(-dot / (mq * mr), Codes.estimate(Metric.COSINE, c, sq, sr, mq, mr), 1e-12);
        assertEquals(squares, Codes.estimate(Metric.L2, c, sq, sr, mq, mr), 1e-6 * squares);

        float[] r2 = new float[n];
        for (int i = 0; i < n; i++) {
            r2[i] = cr[i] * sq;
        }
        double l1 = 0;
        for (int i = 0; i < n; i++) {
            l1 += Math.abs((double) q[i] - r2[i]);
        }
        assertEquals(l1, Codes.estimate(Metric.MANHATTAN, Codes.manhattan(cq, cr), sq, sq, 0, 0), 1e-9);

        // Rows of a dot graph: 2L² − 2(a·b + eₐ·e_b) is ‖a′ − b′‖² for vectors with the added component.
        double largest = Math.max(mq, mr) * 1.5;
        double ea = Math.sqrt(largest * largest - mq * mq);
        double eb = Math.sqrt(largest * largest - mr * mr);
        double augmented = squares + (ea - eb) * (ea - eb);
        assertEquals(augmented, Codes.estimateDotBetweenRows(c, sq, sr, mq, mr, largest), 1e-6 * augmented);
    }
}
