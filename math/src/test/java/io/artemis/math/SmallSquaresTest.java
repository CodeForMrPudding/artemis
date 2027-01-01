package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-003 U-22, REQ-004 AC6, REQ-005 AC5: l2 by fused multiply-add, from lanes that do not start at 0 (CR-012). */
class SmallSquaresTest {

    private static final int[] DIMENSIONS = {1, 31, 768, 799, 4096};

    private static List<Kernel> kernels() {
        List<Kernel> all = new ArrayList<>(List.of(TestData.widths()));
        all.add(Kernel.PLAIN);
        return all;
    }

    /** Every implementation gives the bits of the plain one, and a score within its bound. */
    private static void check(float[] a, float[] b, String what) {
        int plain = Float.floatToRawIntBits(TestData.compute(Kernel.PLAIN, Metric.L2, a, b));
        PreparedQuery query = PreparedQuery.of(Metric.L2, a);
        for (Kernel kernel : kernels()) {
            assertEquals(plain, Float.floatToRawIntBits(TestData.compute(kernel, Metric.L2, a, b)),
                    () -> kernel.name() + " " + what + " n=" + a.length);
        }
        double score = TestData.kernelsWith(new Kernel256()).score(query, TestData.segment(b), 0, Magnitude.of(b));
        double error = TestData.error(Metric.L2, score, a, b);
        assertTrue(error <= TestData.bound(Metric.L2, a.length), () -> what + " n=" + a.length + " error " + error);
    }

    @Test
    void equalVectorsGiveTheStartsAndTheScoreZero() {
        // TST-003 U-22, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(22);
        for (int n : DIMENSIONS) {
            float[] a = TestData.vector(0, n, random);
            for (Kernel kernel : kernels()) {
                assertEquals(0x1p-115f, TestData.compute(kernel, Metric.L2, a, a), kernel.name() + " n=" + n);
                double score = TestData.kernelsWith(kernel).score(PreparedQuery.of(Metric.L2, a), TestData.segment(a),
                        0, Magnitude.of(a));
                assertEquals(0.0, score, kernel.name() + " n=" + n);
            }
        }
    }

    @Test
    void onlyAFusedMultiplyAddGivesThisSum() {
        // TST-003 U-22, REQ-004 AC6, REQ-005 AC5
        // Lane 0 gets 2⁻²⁴, then (1 + 2⁻¹²)² = 1 + 2⁻¹¹ + 2⁻²⁴. Rounded first, that square loses its 2⁻²⁴.
        for (int n : new int[]{33, 64}) {
            float[] a = new float[n];
            a[0] = 0x1p-12f;
            a[32] = 1f + 0x1p-12f;
            for (Kernel kernel : kernels()) {
                assertEquals(1f + 0x1p-11f + 0x1p-23f, TestData.compute(kernel, Metric.L2, a, new float[n]),
                        kernel.name() + " n=" + n);
            }
        }
    }

    @Test
    void smallDifferencesKeepTheBitsAndTheBound() {
        // TST-003 U-22, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(23);
        for (int n : DIMENSIONS) {
            for (double scale : new double[]{1e-20, 1e-30, 1e-40}) {
                float[][] pair = new float[2][n];
                for (float[] v : pair) {
                    for (int i = 0; i < n; i++) {
                        v[i] = (float) (random.nextGaussian() * scale);
                    }
                    v[0] = (float) (1 + random.nextDouble());
                }
                check(pair[0], pair[1], "one normal component, the rest " + scale);
            }
            float[] a = TestData.vector(0, n, random);
            float[] near = a.clone();
            for (int i = 0; i < n; i++) {
                near[i] = random.nextInt(3) == 0 ? Math.nextUp(a[i]) : a[i];
            }
            check(a, near, "nearly equal");
            float[] one = new float[n];
            one[n - 1] = Math.nextUp(0x1p-50f);
            check(one, new float[n], "one difference just above the limit");
            Kernels kernels = TestData.kernelsWith(new Kernel256());
            kernels.score(PreparedQuery.of(Metric.L2, one), TestData.segment(new float[n]), 0, 0.0);
            assertEquals(0, kernels.fallbacks(), "it stays in float32, n=" + n);
        }
        // 4,096 squares of 2⁻¹¹² add up to 2⁻¹⁰⁰: each difference is a little over 2⁻⁵⁶.
        float[] many = new float[4_096];
        Arrays.fill(many, Math.nextUp(0x1p-56f));
        check(many, new float[4_096], "many differences just above the limit");
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        kernels.score(PreparedQuery.of(Metric.L2, many), TestData.segment(new float[4_096]), 0, 0.0);
        assertEquals(0, kernels.fallbacks(), "it stays in float32");
    }

    @Test
    void randomPairsKeepTheBitsAndTheBound() {
        // TST-003 U-22, REQ-004 AC6, REQ-005 AC5
        Random random = new Random(24);
        for (int pair = 0; pair < 10_000; pair++) {
            float[][] vectors = TestData.extremePair(random, 1 + random.nextInt(200));
            check(vectors[0], vectors[1], "pair " + pair);
        }
    }

    @Test
    void aProcessorWithoutTheInstructionIsNamedInTheLog() throws Exception {
        // TST-003 U-22, REQ-004 AC6, REQ-005 AC5
        // DES-003, Small squares under l2: the scores stay right, and only then there is a warning
        String warning = "WARN This processor has no fused multiply-add: l2 searches are hundreds of times slower";
        List<String> with = FreshJvm.run(List.of(), StartInFreshJvm.class);
        List<String> without = FreshJvm.run(List.of("-XX:-UseFMA"), StartInFreshJvm.class);
        assertTrue(with.stream().noneMatch(l -> l.contains("fused")), with::toString);
        // S-3: and no other warning or error
        assertEquals(List.of(warning), without.stream().filter(l -> l.startsWith("WARN ") || l.startsWith("ERROR "))
                .toList());
        assertTrue(with.contains("score 5.0") && without.contains("score 5.0"), without::toString);
    }
}
