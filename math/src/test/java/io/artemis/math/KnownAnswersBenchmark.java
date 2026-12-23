package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

/**
 * The budgets of DES-003 (TST-003 P-1 to P-3), one thread, 768 dimensions, and the cost of a
 * fallback (S-2). Run alone with {@code gradlew :math:performanceTest}; the normal build leaves it
 * out. Each sample times a batch of comparisons and divides; p95 is taken over the samples.
 */
/**
 * TST-003 P-3: the check of known answers at start and while serving. Run alone with {@code gradlew :math:performanceTest}, each class in a fresh JVM;
 * the normal build leaves it out.
 */
@Tag("performance")
class KnownAnswersBenchmark {

    @Test
    void theCheckOfKnownAnswers() {
        // TST-003 P-3. At start the JVM is cold: this class runs in a fresh one (forkEvery = 1).
        long loadStart = System.nanoTime();
        KnownAnswers answers = KnownAnswers.load();
        double load = System.nanoTime() - loadStart;
        int bits = VectorSupport.preferredBits();
        long checkStart = System.nanoTime();
        Kernels kernels = Kernels.start(true, bits, null, Kernel.PLAIN, answers, 0);
        double atStart = System.nanoTime() - checkStart;

        long[] samples = new long[200];
        for (int warm = 1; warm <= 2_000; warm++) {
            kernels.checkIfDue(warm * Kernels.CHECK_INTERVAL_NANOS);
        }
        long now = 3_000 * Kernels.CHECK_INTERVAL_NANOS;
        for (int s = 0; s < samples.length; s++) {
            now += Kernels.CHECK_INTERVAL_NANOS;
            long start = System.nanoTime();
            kernels.checkIfDue(now);
            samples[s] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        System.out.printf("P-3 loading the 64 pairs and their bits, cold: %.0f ns (not part of the budget)%n", load);
        Bench.report("P-3 choice and check at start, cold, " + kernels.kernelName() + " bits", atStart, 1_000_000);
        Bench.report("P-3 check while serving", samples[(int) (samples.length * 0.95)], 1_000_000);
    }
}
