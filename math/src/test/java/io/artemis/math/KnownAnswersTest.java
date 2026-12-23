package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnownAnswersTest {

    @Test
    void thePairsCoverWhatTheDesignAsks() {
        // TST-003 U-18, ADR-014
        Set<Metric> metrics = EnumSet.noneOf(Metric.class);
        Set<Integer> remainders = new HashSet<>();
        int withTinyProducts = 0;
        Kernels kernels = TestData.kernelsWith(Kernel.PLAIN);
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            Metric metric = KnownAnswers.metricOf(p);
            float[][] pair = KnownAnswers.pair(p);
            metrics.add(metric);
            remainders.add(pair[0].length % 32);
            boolean tiny = false;
            for (int i = 0; i < pair[0].length; i++) {
                float term = metric == Metric.L2 ? (pair[0][i] - pair[1][i]) * (pair[0][i] - pair[1][i])
                        : pair[0][i] * pair[1][i];
                double exact = metric == Metric.L2
                        ? ((double) pair[0][i] - pair[1][i]) * ((double) pair[0][i] - pair[1][i])
                        : (double) pair[0][i] * pair[1][i];
                tiny |= exact != 0 && Math.abs(exact) < Float.MIN_NORMAL && metric != Metric.MANHATTAN && term == term;
            }
            if (tiny) {
                withTinyProducts++;
            }
            kernels.score(PreparedQuery.of(metric, pair[0]), TestData.segment(pair[1]), 0, Magnitude.of(pair[1]));
        }
        assertEquals(EnumSet.allOf(Metric.class), metrics);
        assertEquals(32, remainders.size(), "every remainder from 0 to 31");
        assertTrue(withTinyProducts >= 8, withTinyProducts + " pairs with products below the smallest normal float32");
        assertEquals(0, kernels.fallbacks(), "no pair falls back, so the float32 kernels are what is checked");
    }

    @Test
    void thePlainVersionReproducesTheStoredBitsAndEveryWidthToo() {
        // TST-003 U-18, U-1, REQ-004 AC6
        KnownAnswers answers = KnownAnswers.load();
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            assertTrue(answers.matches(Kernel.PLAIN, p), "plain, pair " + p);
            for (Kernel kernel : TestData.widths()) {
                assertTrue(answers.matches(kernel, p), kernel.name() + ", pair " + p);
            }
        }
    }
}
