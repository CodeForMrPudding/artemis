package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TST-003 P-5: comparisons of extremely small components, one thread, 64 rows in cache, 768 dimensions. Run
 * alone with {@code gradlew :math:performanceTest}; the normal build leaves it out.
 */
@Tag("performance")
class TinyComponentsBenchmark {

    private static final int N = 768;
    private static final int ROWS = 64;
    private static final double BUDGET = 80;

    @Test
    void tinyComponentsAreAsFastAsNormalOnes() {
        // TST-003 P-5, REQ-021 AC2
        Kernels kernels = Kernels.start(System.nanoTime());
        List<String> over = new ArrayList<>();
        for (Metric metric : new Metric[]{Metric.DOT, Metric.COSINE, Metric.L2}) {
            measure(kernels, metric, "one normal component, the rest 1e-20", true, 1e-20, 1e-20, true, over);
            if (metric != Metric.L2) { // Under l2 these go to float64 at once, which is P-2.
                measure(kernels, metric, "all 1e-20", false, 1e-20, 1e-20, true, over);
            }
        }
        // The slow case that stays (DES-003, Security): recorded, without a budget.
        measure(kernels, Metric.DOT, "normal query, stored one normal and the rest 1e-40", true, 1, 1e-40, false, over);
        measure(kernels, Metric.L2, "one normal component, the rest 1e-40", true, 1e-40, 1e-40, false, over);
        assertEquals(List.of(), over);
    }

    private static void measure(Kernels kernels, Metric metric, String what, boolean oneNormal, double queryScale,
            double rowScale, boolean hasBudget, List<String> over) {
        Random random = new Random(5);
        PreparedQuery query = PreparedQuery.of(metric, vector(random, queryScale, oneNormal));
        float[] all = new float[N * ROWS];
        double[] magnitudes = new double[ROWS];
        for (int r = 0; r < ROWS; r++) {
            float[] row = vector(random, rowScale, oneNormal);
            magnitudes[r] = Magnitude.of(row);
            System.arraycopy(row, 0, all, r * N, N);
        }
        MemorySegment segment = TestData.segment(all);
        long fallbacks = kernels.fallbacks();
        double time = Bench.p95(i -> kernels.score(query, segment, 4L * N * (i % ROWS), magnitudes[i % ROWS]));
        assertEquals(fallbacks, kernels.fallbacks(), metric + " stays in float32");
        String line = "P-5 " + kernels.kernelName() + " bits, " + metric + ", " + what + ": " + Math.round(time)
                + " ns at p95, " + (hasBudget ? "budget " + Math.round(BUDGET) + " ns" : "no budget");
        System.out.println(line);
        if (hasBudget && time > BUDGET) {
            over.add(line);
        }
    }

    private static float[] vector(Random random, double scale, boolean oneNormal) {
        float[] v = new float[N];
        for (int i = 0; i < N; i++) {
            v[i] = (float) (random.nextGaussian() * scale);
        }
        if (oneNormal) {
            v[0] = (float) (1 + random.nextDouble());
        }
        return v;
    }
}
