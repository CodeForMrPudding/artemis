package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The budgets of DES-003 (TST-003 P-1 to P-3), one thread, 768 dimensions, and the cost of a
 * fallback (S-2). Run alone with {@code gradlew :math:performanceTest}; the normal build leaves it
 * out. Each sample times a batch of comparisons and divides; p95 is taken over the samples.
 */
/**
 * TST-003 P-2 and the cost part of S-2: a code, the plain version and the fallback. Run alone with {@code gradlew :math:performanceTest}, each class in a fresh JVM;
 * the normal build leaves it out.
 */
@Tag("performance")
class CodesBenchmark {

    private static final int N = 768;
    private static final int ROWS = 300_000;
    private static final int CACHED = 64;

    @Test
    void codesThePlainVersionAndTheFallback() {
        // TST-003 P-2, S-2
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
        double code = Bench.p95(i -> Codes.dot(queryCode, codeSegment, (long) N * (i % CACHED)), 600_000);
        Kernels plain = Kernels.start(true, 0, Kernel.PLAIN, Kernel.PLAIN, KnownAnswers.load(), 0);
        PreparedQuery query = PreparedQuery.of(Metric.DOT, q);
        double plainTime = Bench.p95(i -> plain.score(query, segment, 4L * N * (i % CACHED), 1.0), 600_000);
        // A query of tiny components makes every product of magnitudes fall below 2⁻¹⁰⁰.
        float[] tiny = q.clone();
        for (int i = 0; i < N; i++) {
            tiny[i] *= 1e-30f;
        }
        PreparedQuery tinyQuery = PreparedQuery.of(Metric.DOT, tiny);
        Kernels kernels = Kernels.start(System.nanoTime());
        double normal = Bench.p95(i -> kernels.score(query, segment, 4L * N * (i % CACHED), 1.0), 600_000);
        double fallback = Bench.p95(i -> kernels.score(tinyQuery, segment, 4L * N * (i % CACHED), 1e-30), 600_000);
        assertTrue(kernels.fallbacks() > 0, "the tiny query fell back");
        Bench.report("P-2 code, whole numbers", code, 160);
        Bench.report("P-2 plain version", plainTime, 700);
        Bench.report("P-2 fallback", fallback, 2_000);
        System.out.printf("S-2 a fallback costs %.1f times a normal comparison in cache (%.0f ns against %.0f ns)%n",
                fallback / normal, fallback, normal);
    }
}
