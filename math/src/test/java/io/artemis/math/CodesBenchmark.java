package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TST-003 P-2: a code, the plain version, and the fallback after float32 and at once. Run alone with {@code gradlew :math:performanceTest}, each class in a fresh JVM;
 * the normal build leaves it out.
 */
@Tag("performance")
class CodesBenchmark {

    private static final int N = 768;
    private static final int ROWS = 300_000;
    private static final int CACHED = 64;

    @Test
    void codesThePlainVersionAndTheFallback() {
        // TST-003 P-2, REQ-021 AC2
        Random random = new Random(2);
        float[] q = TestData.vector(0, N, random);
        float[] stored = new float[N * CACHED];
        byte[] codes = new byte[N * CACHED];
        for (int r = 0; r < CACHED; r++) {
            float[] v = TestData.vector(0, N, random);
            System.arraycopy(v, 0, stored, r * N, N);
            System.arraycopy(Codes.encode(v, Codes.scale(v)), 0, codes, r * N, N);
        }
        MemorySegment segment = TestData.segment(stored);
        MemorySegment codeSegment = MemorySegment.ofArray(codes);
        byte[] queryCode = Codes.encode(q, Codes.scale(q));
        double code = Bench.p95(i -> Codes.dot(queryCode, codeSegment, (long) N * (i % CACHED)));
        Kernels plain = Kernels.start(true, 0, Kernel.PLAIN, Kernel.PLAIN, KnownAnswers.load(), 0);
        PreparedQuery query = PreparedQuery.of(Metric.DOT, q);
        double plainTime = Bench.p95(i -> plain.score(query, segment, 4L * N * (i % CACHED), 1.0));
        Kernels kernels = Kernels.start(System.nanoTime());
        double after = fallback(kernels, Metric.DOT, 1e30f, random);
        double atOnce = fallback(kernels, Metric.L2, 1e-20f, random);
        Bench.report("P-2 code, whole numbers", code, 160);
        Bench.report("P-2 plain version", plainTime, 700);
        Bench.report("P-2 fallback after float32, huge components under dot", after, 2_000);
        Bench.report("P-2 fallback at once, tiny components under l2", atOnce, 2_000);
    }

    /** The time of a comparison that always ends in float64, with components of about {@code scale}. */
    private static double fallback(Kernels kernels, Metric metric, float scale, Random random) {
        float[] q = TestData.vector(0, N, random);
        float[] stored = TestData.vector(0, N * CACHED, random);
        for (int i = 0; i < stored.length; i++) {
            stored[i] *= scale;
            q[i % N] = i < N ? q[i] * scale : q[i % N];
        }
        double magnitude = Magnitude.of(java.util.Arrays.copyOf(stored, N));
        PreparedQuery query = PreparedQuery.of(metric, q);
        MemorySegment segment = TestData.segment(stored);
        for (int r = 0; r < CACHED; r++) {
            long before = kernels.fallbacks();
            kernels.score(query, segment, 4L * N * r, magnitude);
            assertEquals(before + 1, kernels.fallbacks(), metric + " row " + r);
        }
        return Bench.p95(i -> kernels.score(query, segment, 4L * N * (i % CACHED), magnitude));
    }
}
