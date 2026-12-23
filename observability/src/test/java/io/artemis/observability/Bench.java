package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

/** Helpers for the benchmarks of TST-011: p95 over batches, and the report against a budget. */
final class Bench {

    private static final int BATCH = 64;

    private Bench() {
    }

    /** The p95 of one call in nanoseconds, over batches of 64; {@code between} runs outside the time. */
    static double p95(Runnable call, Runnable between, int batches) {
        long[] samples = new long[batches];
        for (int round = 0; round < 2; round++) {
            // The first round warms the code up.
            for (int s = 0; s < batches; s++) {
                long start = System.nanoTime();
                for (int i = 0; i < BATCH; i++) {
                    call.run();
                }
                samples[s] = System.nanoTime() - start;
                between.run();
            }
        }
        return at95(samples) / (double) BATCH;
    }

    static long at95(long[] samples) {
        Arrays.sort(samples);
        return samples[(int) (samples.length * 0.95)];
    }

    static void report(String what, double nanos, double budget) {
        System.out.printf("%s: %,.0f ns at p95, budget %,.0f ns%n", what, nanos, budget);
        assertTrue(nanos <= budget, what + " took " + nanos + " ns at p95, budget " + budget);
    }
}
