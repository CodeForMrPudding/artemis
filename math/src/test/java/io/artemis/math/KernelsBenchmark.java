package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Random;

/**
 * The budgets of DES-003 (TST-003 P-1 to P-3), one thread, 768 dimensions, and the cost of a
 * fallback (S-2). Run alone with {@code gradlew :math:performanceTest}; the normal build leaves it
 * out. Each sample times a batch of comparisons and divides; p95 is taken over the samples.
 */
/**
 * TST-003 P-1: a full vector from memory and in cache, one thread, 768 dimensions. Run alone with {@code gradlew :math:performanceTest}, each class in a fresh JVM;
 * the normal build leaves it out.
 */
@Tag("performance")
class KernelsBenchmark {

    private static final int N = 768;
    private static final int ROWS = 300_000;
    private static final int CACHED = 64;

    @Test
    void fullVectorsFromMemoryAndInCache() {
        // TST-003 P-1, REQ-021 AC2
        Random random = new Random(1);
        Kernels kernels = Kernels.start(System.nanoTime());
        PreparedQuery query = PreparedQuery.of(Metric.DOT, TestData.vector(0, N, random));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment rows = arena.allocate(4L * N * ROWS, 64);
            for (long i = 0; i < (long) N * ROWS; i++) {
                rows.setAtIndex(Layouts.F32, i, (float) random.nextGaussian());
            }
            double memory = Bench.p95(i -> kernels.score(query, rows, 4L * N * (i % ROWS), 1.0), 1_200_000);
            double cache = Bench.p95(i -> kernels.score(query, rows, 4L * N * (i % CACHED), 1.0), 1_200_000);
            Bench.report("P-1 full vector, " + kernels.kernelName() + " bits, from memory", memory, 400);
            Bench.report("P-1 full vector, " + kernels.kernelName() + " bits, in cache", cache, 80);
        }
    }
}
