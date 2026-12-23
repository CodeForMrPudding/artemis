package io.artemis.math;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Helpers for the benchmarks of TST-003: p95 over batches, and the report against a budget. */
final class Bench {

    private static final int BATCH = 64;

    static double sink;

    interface Score {
        double run(int i);
    }

    static double p95(Score score, int operations) {
        for (int i = 0; i < 300_000; i++) {
            sink += score.run(i);
        }
        long[] samples = new long[operations / BATCH];
        int i = 0;
        for (int s = 0; s < samples.length; s++) {
            long start = System.nanoTime();
            for (int b = 0; b < BATCH; b++) {
                sink += score.run(i++);
            }
            samples[s] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        return samples[(int) (samples.length * 0.95)] / (double) BATCH;
    }

    /** Reports one measurement, such as a cold start, against its budget. */
    static void reportOnce(String what, double nanos, double budget) {
        System.out.printf("%s: %.0f ns, budget %.0f ns%n", what, nanos, budget);
        assertTrue(nanos <= budget, what + " took " + nanos + " ns, budget " + budget);
    }

    static void report(String what, double nanos, double budget) {
        System.out.printf("%s: %.0f ns at p95, budget %.0f ns%n", what, nanos, budget);
        assertTrue(nanos <= budget, what + " took " + nanos + " ns at p95, budget " + budget);
    }
}
