package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
                double exact = switch (metric) {
                    case L2 -> ((double) pair[0][i] - pair[1][i]) * ((double) pair[0][i] - pair[1][i]);
                    case MANHATTAN -> Math.abs((double) pair[0][i] - pair[1][i]);
                    default -> (double) pair[0][i] * pair[1][i];
                };
                tiny |= exact != 0 && Math.abs(exact) < Float.MIN_NORMAL;
            }
            if (tiny) {
                withTinyProducts++;
            }
            kernels.score(PreparedQuery.of(metric, pair[0]), TestData.segment(pair[1]), 0, Magnitude.of(pair[1]));
        }
        assertEquals(EnumSet.allOf(Metric.class), metrics);
        assertEquals(32, remainders.size(), "every remainder from 0 to 31");
        assertTrue(withTinyProducts >= 16, withTinyProducts + " pairs with terms below the smallest normal float32");
        assertEquals(0, kernels.fallbacks(), "no pair falls back, so the float32 kernels are what is checked");
    }

    @Test
    void aMachineThatFlushesTinyNumbersToZeroFailsTheCheck() {
        // TST-003 U-18, U-15, REQ-004 AC6: what the tiny pairs are for (DES-003, Known answers)
        KnownAnswers answers = KnownAnswers.load();
        int caught = 0;
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            if (!answers.matches(new FlushToZero(), p)) {
                caught++;
            }
        }
        assertTrue(caught >= 8, "a flushing kernel differs on only " + caught + " pairs");
        assertThrows(DistanceCheckFailedException.class,
                () -> Kernels.start(true, 256, null, new FlushToZero(), answers, 0));
        assertEquals("plain", Kernels.start(true, 256, new FlushToZero(), Kernel.PLAIN, answers, 0).kernelName());
    }

    @Test
    void thePlainVersionReproducesTheStoredBitsAndEveryWidthToo() throws IOException {
        // TST-003 U-18, U-1, REQ-004 AC6
        KnownAnswers answers = KnownAnswers.load();
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            assertTrue(answers.matches(Kernel.PLAIN, p), "plain, pair " + p);
            for (Kernel kernel : TestData.widths()) {
                assertTrue(answers.matches(kernel, p), kernel.name() + ", pair " + p);
            }
        }
        try (InputStream in = KnownAnswers.class.getResourceAsStream("known-answers.txt")) {
            String stored = new String(in.readAllBytes(), StandardCharsets.US_ASCII).replace("\r\n", "\n");
            assertEquals(KnownAnswersWriter.contents(), stored, "known-answers.txt is what the writer gives");
        }
    }

    /**
     * The plain version on a machine that flushes numbers below the smallest normal float32 to
     * zero, in its inputs, its terms and its sums: what the check at start must catch.
     */
    static final class FlushToZero implements Kernel {

        private static float flush(float x) {
            return Math.abs(x) < Float.MIN_NORMAL ? 0f : x;
        }

        private static float run(int kind, float[] q, MemorySegment segment, long offset, int n) {
            float[] s = new float[32];
            for (int i = 0; i < n; i++) {
                float a = flush(q[i]);
                float b = flush(segment.get(Layouts.F32, offset + 4L * i));
                float term = switch (kind) {
                    case 0 -> flush(a * b);
                    case 1 -> {
                        float d = flush(a - b);
                        yield flush(d * d);
                    }
                    default -> flush(Math.abs(a - b));
                };
                s[i & 31] = flush(s[i & 31] + term);
            }
            for (int w = 16; w >= 1; w >>= 1) {
                for (int j = 0; j < w; j++) {
                    s[j] = flush(s[j] + s[j + w]);
                }
            }
            return s[0];
        }

        @Override
        public String name() {
            return "flush-to-zero";
        }

        @Override
        public float dot(float[] q, MemorySegment segment, long offset, int n) {
            return run(0, q, segment, offset, n);
        }

        @Override
        public float squaredL2(float[] q, MemorySegment segment, long offset, int n) {
            return run(1, q, segment, offset, n);
        }

        @Override
        public float manhattan(float[] q, MemorySegment segment, long offset, int n) {
            return run(2, q, segment, offset, n);
        }
    }
}
