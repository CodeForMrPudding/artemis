package io.artemis.math;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Helpers for the benchmarks of TST-003: how P-1, P-2 and P-5 measure, and the report against a budget. */
final class Bench {

    private static final int SETTLE = 2_048_000;
    private static final int ROUNDS = 5;
    private static final int SAMPLES = 200;
    private static final int BATCH = 640;

    static double sink;

    interface Score {
        double run(int i);
    }

    /**
     * The median of the 95th percentiles of five rounds, in ns for each comparison. One short slow phase of
     * the process does not decide it (CR-012).
     */
    static double p95(Score score) {
        for (int i = 0; i < SETTLE; i++) {
            sink += score.run(i);
        }
        double[] rounds = new double[ROUNDS];
        int i = 0;
        for (int r = 0; r < ROUNDS; r++) {
            long[] samples = new long[SAMPLES];
            for (int s = 0; s < SAMPLES; s++) {
                long start = System.nanoTime();
                for (int b = 0; b < BATCH; b++) {
                    sink += score.run(i++);
                }
                samples[s] = System.nanoTime() - start;
            }
            Arrays.sort(samples);
            rounds[r] = samples[(int) (SAMPLES * 0.95)] / (double) BATCH;
        }
        Arrays.sort(rounds);
        return rounds[ROUNDS / 2];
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
