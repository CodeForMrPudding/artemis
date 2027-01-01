package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-003 U-21, REQ-004 AC6, REQ-005 AC5: the scaled query of dot and cosine (DES-003, CR-012). */
class ScaledQueryTest {

    private static final Metric[] SCALED = {Metric.DOT, Metric.COSINE};

    @Test
    void everyMagnitudeIsScaledToTheSameRange() {
        // TST-003 U-21, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(1);
        for (float first : new float[]{Float.MIN_VALUE, 1e-40f, Float.MIN_NORMAL, 1e-20f, 1f, 1e20f, Float.MAX_VALUE}) {
            for (int n : new int[]{1, 7, 768}) {
                float[] q = new float[n];
                for (int i = 0; i < n; i++) {
                    q[i] = i == 0 ? first : (float) (first * random.nextDouble());
                }
                for (Metric metric : SCALED) {
                    PreparedQuery query = PreparedQuery.of(metric, q);
                    double magnitude = Magnitude.of(query.scaled());
                    assertTrue(magnitude >= 0x1p64 && magnitude < 0x1p65, first + " n=" + n + ": " + magnitude);
                    for (int i = 0; i < n; i++) {
                        assertEquals(q[i], query.scaled()[i] * query.scaleBack(), "exact");
                    }
                }
            }
        }
        float[] zeros = PreparedQuery.of(Metric.DOT, new float[5]).scaled();
        assertEquals(0.0, Magnitude.of(zeros));
        assertEquals(1.0, PreparedQuery.of(Metric.DOT, new float[5]).scaleBack());
        assertEquals(0.0, score(Kernel.PLAIN, Metric.DOT, new float[5], new float[]{1f, 2f, 3f, 4f, 5f}));
    }

    @Test
    void componentsBelowTheLimitAreDropped() {
        // TST-003 U-21, REQ-004 AC6, REQ-005 AC5
        // ‖q‖ is 1 in float64, since the squares of the others are far below its precision.
        float limit = 0x1p-40f;
        float[] q = {1f, limit, -limit, Math.nextDown(limit), -Math.nextDown(limit), Float.MIN_VALUE, -0f, 0f};
        PreparedQuery query = PreparedQuery.of(Metric.DOT, q);
        assertEquals(1.0, query.magnitude());
        assertEquals(0x1p-64, query.scaleBack());
        float[] expected = {0x1p64f, 0x1p24f, -0x1p24f, 0f, 0f, 0f, 0f, 0f};
        for (int i = 0; i < q.length; i++) {
            assertEquals(Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(query.scaled()[i]), "component " + i);
            assertEquals(q[i], query.values()[i], "the query itself stays");
        }
        // The smallest float32 as stored component counts, and the dropped components add nothing.
        float[] stored = {0f, Float.MIN_VALUE, 0f, 1f, 0f, 1f, 1f, 1f};
        for (Kernel kernel : new Kernel[]{Kernel.PLAIN, new Kernel512(), new Kernel256(), new Kernel128()}) {
            assertEquals(0x1p-40 * Float.MIN_VALUE, score(kernel, Metric.DOT, q, stored), kernel.name());
        }
    }

    @Test
    void onlyAHugeStoredMagnitudeFallsBack() {
        // TST-003 U-21, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(2);
        for (int n : new int[]{1, 64, 799}) {
            float[] q = TestData.vector(0, n, random);
            float[] direction = TestData.vector(0, n, random);
            double magnitude = Magnitude.of(direction);
            float[] below = scaled(direction, 0x1p62 * (1 - 1e-6) / magnitude);
            assertTrue(Magnitude.of(below) < 0x1p62);
            float[] parallel = scaled(q, 0x1p62 * (1 - 1e-6) / Magnitude.of(q));
            float[] huge = scaled(q, 1e21 / Magnitude.of(q) * Math.sqrt(n));
            for (Metric metric : SCALED) {
                Kernels kernels = TestData.kernelsWith(new Kernel256());
                assertWithin(kernels, metric, q, below);
                assertWithin(kernels, metric, q, parallel);
                assertEquals(0, kernels.fallbacks(), metric + " n=" + n);
                assertWithin(kernels, metric, q, huge);
                assertEquals(1, kernels.fallbacks(), metric + " n=" + n);
            }
        }
    }

    @Test
    void ordinaryPairsKeepTheirBitsAndEveryPairItsBound() {
        // TST-003 U-21, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(3);
        Kernel[] kernels = {Kernel.PLAIN, new Kernel512(), new Kernel256(), new Kernel128()};
        int ordinary = 0;
        for (int pair = 0; pair < 6_000; pair++) {
            int n = 1 + random.nextInt(300);
            float[][] v = pair % 2 == 0 ? new float[][]{TestData.vector(0, n, random), TestData.vector(0, n, random)}
                    : TestData.extremePair(random, n);
            if (Magnitude.of(v[0]) == 0 || Magnitude.of(v[1]) == 0) {
                continue;
            }
            for (float c : PreparedQuery.of(Metric.DOT, v[0]).scaled()) {
                // So no product with a stored component is below the smallest normal float32, except 0.
                assertTrue(c == 0 || Math.abs(c) >= 0x1p24f, "scaled component " + c);
            }
            double dot = score(Kernel.PLAIN, Metric.DOT, v[0], v[1]);
            for (Kernel kernel : kernels) {
                assertEquals(Double.doubleToRawLongBits(dot),
                        Double.doubleToRawLongBits(score(kernel, Metric.DOT, v[0], v[1])), kernel.name());
            }
            if (isOrdinary(v[0], v[1])) {
                ordinary++;
                float unscaled = TestData.compute(Kernel.PLAIN, Metric.DOT, v[0], v[1]);
                assertEquals(unscaled, dot, "pair " + pair);
                double cosine = unscaled / (Magnitude.of(v[0]) * Magnitude.of(v[1]));
                assertEquals(Math.max(-1.0, Math.min(1.0, cosine)),
                        score(Kernel.PLAIN, Metric.COSINE, v[0], v[1]), "pair " + pair);
            }
            for (Metric metric : SCALED) {
                assertWithin(TestData.kernelsWith(new Kernel256()), metric, v[0], v[1]);
            }
        }
        assertTrue(ordinary >= 2_900, ordinary + " ordinary pairs");
    }

    /** As TST-003 U-21 defines it. */
    private static boolean isOrdinary(float[] q, float[] v) {
        double limit = 0x1p-40 * Magnitude.of(q);
        for (int i = 0; i < q.length; i++) {
            double product = Math.abs((double) q[i] * v[i]);
            if (Math.abs(q[i]) < limit || product != 0 && product < Float.MIN_NORMAL) {
                return false;
            }
        }
        return Float.isFinite(TestData.compute(Kernel.PLAIN, Metric.DOT, q, v)) && Magnitude.of(v) < 0x1p62;
    }

    private static double score(Kernel kernel, Metric metric, float[] q, float[] v) {
        return TestData.kernelsWith(kernel).score(PreparedQuery.of(metric, q), TestData.segment(v), 0, Magnitude.of(v));
    }

    private static void assertWithin(Kernels kernels, Metric metric, float[] q, float[] v) {
        double score = kernels.score(PreparedQuery.of(metric, q), TestData.segment(v), 0, Magnitude.of(v));
        double error = TestData.error(metric, score, q, v);
        assertTrue(error <= TestData.bound(metric, q.length), () -> metric + " n=" + q.length + " error " + error);
    }

    private static float[] scaled(float[] v, double by) {
        float[] result = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            result[i] = (float) (v[i] * by);
        }
        return result;
    }
}
