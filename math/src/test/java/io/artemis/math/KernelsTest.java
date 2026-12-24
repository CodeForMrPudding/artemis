package io.artemis.math;

import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KernelsTest {

    private static final Metric[] SUMS = {Metric.DOT, Metric.L2, Metric.MANHATTAN};

    // ---- U-1, U-4: the same bits everywhere ----

    @Test
    void everyWidthGivesTheBitsOfThePlainVersion() {
        // TST-003 U-1, REQ-004 AC6, AC10, REQ-001 AC4
        Random random = new Random(1);
        List<Integer> dimensions = new ArrayList<>();
        for (int n = 1; n <= 96; n++) {
            dimensions.add(n);
        }
        for (int n = 4065; n <= 4096; n++) {
            dimensions.add(n);
        }
        dimensions.add(768);
        for (int n : dimensions) {
            for (int kind = 0; kind < TestData.KINDS.length; kind++) {
                float[] a = TestData.vector(kind, n, random);
                float[] b = TestData.vector(kind, n, random);
                for (Metric metric : SUMS) {
                    int plain = Float.floatToRawIntBits(TestData.compute(Kernel.PLAIN, metric, a, b));
                    for (Kernel kernel : TestData.widths()) {
                        assertEquals(plain, Float.floatToRawIntBits(TestData.compute(kernel, metric, a, b)),
                                () -> kernel.name() + " " + metric + " n=" + n);
                    }
                }
            }
        }
    }

    @Test
    void theFallbackHasTheSameBitsWhateverTheWidth() {
        // TST-003 U-4, REQ-005 AC5
        float[] a = {1e30f, 2e30f, -3e30f, 4e30f, 5e30f};
        float[] b = {1e30f, -1e30f, 2e30f, 3e30f, 1e30f};
        MemorySegment stored = TestData.segment(b);
        for (Metric metric : Metric.values()) {
            PreparedQuery query = PreparedQuery.of(metric, a);
            long expected = Double.doubleToRawLongBits(
                    TestData.kernelsWith(Kernel.PLAIN).score(query, stored, 0, Magnitude.of(b)));
            for (Kernel kernel : TestData.widths()) {
                Kernels kernels = TestData.kernelsWith(kernel);
                assertEquals(expected, Double.doubleToRawLongBits(kernels.score(query, stored, 0, Magnitude.of(b))),
                        kernel.name() + " " + metric);
                assertTrue(kernels.fallbacks() > 0 || metric == Metric.MANHATTAN, "fell back under " + metric);
            }
        }
    }

    // ---- U-2: the error bound ----

    @Test
    void errorsStayBelowTheirBoundsAndBelowOneInAHundredThousand() {
        // TST-003 U-2, REQ-005 AC5, REQ-001 AC4
        Random random = new Random(2);
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        for (int n : new int[]{1, 768, 4096}) {
            int m = (n + 31) / 32;
            for (int kind = 0; kind < TestData.KINDS.length; kind++) {
                for (int pair = 0; pair < (n == 4096 ? 30 : 100); pair++) {
                    float[] a = TestData.vector(kind, n, random);
                    float[] b = kind == 2 && pair % 2 == 0 ? a.clone() : TestData.vector(kind, n, random);
                    MemorySegment stored = TestData.segment(b);
                    double norms = Magnitude.of(a) * Magnitude.of(b);
                    for (Metric metric : Metric.values()) {
                        double score = kernels.score(PreparedQuery.of(metric, a), stored, 0, Magnitude.of(b));
                        double reference = TestData.reference(metric, a, b);
                        double error;
                        double bound;
                        switch (metric) {
                            case DOT -> {
                                error = Math.abs(score - reference) / norms;
                                bound = TestData.gamma(m + 5);
                            }
                            case COSINE -> {
                                error = Math.abs(score - reference);
                                bound = TestData.gamma(m + 5) + 1e-15;
                            }
                            case L2 -> {
                                error = reference == 0 ? Math.abs(score) : Math.abs(score - reference) / reference;
                                bound = TestData.gamma(m + 7) / 2 + 1e-15;
                            }
                            default -> {
                                error = reference == 0 ? Math.abs(score) : Math.abs(score - reference) / reference;
                                bound = TestData.gamma(m + 5);
                            }
                        }
                        double e = error;
                        double limit = bound + 1e-12;
                        String kindName = TestData.KINDS[kind];
                        assertTrue(e <= limit, () -> metric + " " + kindName + " n=" + n + " error " + e
                                + " past bound " + limit);
                        assertTrue(e < 1e-5);
                    }
                }
            }
        }
    }

    // ---- U-3: where the fallback runs ----

    @Test
    void theFallbackRunsExactlyWhereTheDesignSays() {
        // TST-003 U-3, REQ-005 AC5
        float edge = 0x1p-50f;
        float below = Math.nextDown(edge);
        // Overflow in a product, and in a sum.
        assertFallsBack(true, Metric.DOT, new float[]{1e30f}, new float[]{1e30f});
        assertFallsBack(true, Metric.DOT, filled(8, 1e19f), filled(8, 1e19f));
        assertFallsBack(true, Metric.MANHATTAN, new float[]{3e38f, -3e38f}, new float[]{-3e38f, 3e38f});
        assertFallsBack(false, Metric.MANHATTAN, new float[]{1e-30f}, new float[]{0f});
        // ‖a‖ · ‖b‖ at 2⁻¹⁰⁰, and just below it.
        assertFallsBack(false, Metric.DOT, new float[]{edge}, new float[]{edge});
        assertFallsBack(true, Metric.DOT, new float[]{below}, new float[]{edge});
        assertFallsBack(false, Metric.COSINE, new float[]{edge}, new float[]{edge});
        assertFallsBack(true, Metric.COSINE, new float[]{below}, new float[]{edge});
        // A sum of squares at 2⁻¹⁰⁰, just below it, and equal vectors.
        assertFallsBack(false, Metric.L2, new float[]{edge}, new float[]{0f});
        assertFallsBack(true, Metric.L2, new float[]{below}, new float[]{0f});
        assertFallsBack(true, Metric.L2, new float[]{1f, 2f}, new float[]{1f, 2f});
        assertFallsBack(true, Metric.L2, filled(4, 3e38f), filled(4, -3e38f));
    }

    private static void assertFallsBack(boolean expected, Metric metric, float[] a, float[] b) {
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        double score = kernels.score(PreparedQuery.of(metric, a), TestData.segment(b), 0, Magnitude.of(b));
        assertEquals(expected ? 1 : 0, kernels.fallbacks(), metric + " fallback");
        assertTrue(Double.isFinite(score), metric + " score " + score);
        double reference = TestData.reference(metric, a, b);
        double tolerance = 1e-12 * Math.max(1.0, Math.abs(reference));
        assertTrue(Math.abs(score - reference) <= tolerance || metric == Metric.COSINE && Math.abs(score - reference) < 1e-6,
                metric + " " + score + " vs " + reference);
    }

    private static float[] filled(int n, float value) {
        float[] v = new float[n];
        java.util.Arrays.fill(v, value);
        return v;
    }

    // ---- U-5, U-7, U-8 ----

    @Test
    void scoresWorkedOutByHand() {
        // TST-003 U-5, REQ-005 AC1, AC2
        float[] a = {1f, 2f, 3f};
        float[] b = {4f, 5f, 6f};
        MemorySegment stored = TestData.segment(b);
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        assertEquals(32.0, kernels.score(PreparedQuery.of(Metric.DOT, a), stored, 0, Magnitude.of(b)));
        assertEquals(Math.sqrt(27.0), kernels.score(PreparedQuery.of(Metric.L2, a), stored, 0, Magnitude.of(b)), 1e-12);
        assertEquals(9.0, kernels.score(PreparedQuery.of(Metric.MANHATTAN, a), stored, 0, Magnitude.of(b)));
        assertEquals(32.0 / (Math.sqrt(14) * Math.sqrt(77)),
                kernels.score(PreparedQuery.of(Metric.COSINE, a), stored, 0, Magnitude.of(b)), 1e-7);
        assertTrue(Metric.COSINE.higherIsBetter() && Metric.DOT.higherIsBetter());
        assertTrue(!Metric.L2.higherIsBetter() && !Metric.MANHATTAN.higherIsBetter());
        assertTrue(Metric.DOT.distance(32) < Metric.DOT.distance(10), "higher dot is nearer");
        assertTrue(Metric.L2.distance(1) < Metric.L2.distance(2), "lower l2 is nearer");
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(Metric.DOT.distance(0.0)),
                "−0.0 becomes 0.0");
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(Metric.L2.distance(-0.0)));
    }

    @Test
    void aMagnitudeOfZeroUnderCosineIsRefused() {
        // TST-003 U-7, REQ-005 AC4
        assertThrows(IllegalArgumentException.class, () -> PreparedQuery.of(Metric.COSINE, new float[3]));
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        PreparedQuery query = PreparedQuery.of(Metric.COSINE, new float[]{1f, 0f, 0f});
        assertThrows(IllegalArgumentException.class, () -> kernels.score(query, TestData.segment(new float[3]), 0, 0.0));
        PreparedQuery.of(Metric.DOT, new float[3]);
    }

    @Test
    void brokenPreconditionsThrow() {
        // TST-003 U-8, S-1
        assertThrows(IllegalArgumentException.class, () -> PreparedQuery.of(Metric.DOT, new float[0]));
        float[] query = new float[768];
        java.util.Arrays.fill(query, 1f);
        MemorySegment stored = TestData.segment(new float[768]);
        for (Kernel kernel : new Kernel[]{Kernel.PLAIN, new Kernel512(), new Kernel256(), new Kernel128()}) {
            Kernels kernels = TestData.kernelsWith(kernel);
            for (Metric metric : Metric.values()) {
                PreparedQuery prepared = PreparedQuery.of(metric, query);
                assertThrows(IndexOutOfBoundsException.class, () -> kernels.score(prepared, stored, 4, 1.0),
                        kernel.name() + " read past the end");
                assertThrows(IndexOutOfBoundsException.class, () -> kernels.score(prepared, stored, 3072, 1.0));
                // The whole groups of 32 lie inside the segment, the 31 components after them do not.
                PreparedQuery longer = PreparedQuery.of(metric, java.util.Arrays.copyOf(query, 799));
                assertThrows(IndexOutOfBoundsException.class, () -> kernels.score(longer, stored, 0, 1.0),
                        kernel.name() + " read a rest past the end");
            }
            assertThrows(IndexOutOfBoundsException.class,
                    () -> kernel.dot(new float[]{1f, 1f, 1f}, TestData.segment(new float[2]), 0, 3));
        }
        assertThrows(IllegalArgumentException.class, () -> TestData.kernelsWith(new Kernel256())
                .scoreRows(PreparedQuery.of(Metric.DOT, query), stored, new long[2], new double[1], new double[2]));
    }

    // ---- U-15 to U-16: the choice and its checks ----

    @Test
    void aChosenKernelThatDiffersIsReplacedAndAPlainOneStopsTheNode() {
        // TST-003 U-15, REQ-004 AC6
        RecordingLogs.clear();
        Kernels kernels = Kernels.start(true, 256, new Differing(new Kernel256()), Kernel.PLAIN, KnownAnswers.load(), 0);
        assertEquals("plain", kernels.kernelName());
        assertTrue(RecordingLogs.lines().stream().anyMatch(l -> l.level() == Level.ERROR
                && l.message().startsWith("The 256-bit distance kernel differs from known answer")));
        DistanceCheckFailedException failed = assertThrows(DistanceCheckFailedException.class,
                () -> Kernels.start(true, 256, null, new Differing(Kernel.PLAIN), KnownAnswers.load(), 0));
        assertTrue(failed.getMessage().startsWith("The distance functions gave wrong results on this machine: "),
                failed.getMessage());
        assertTrue(failed.getMessage().endsWith(". Check the processor and the Java runtime, then restart."));
    }

    @Test
    void aChosenKernelThatThrowsIsReplacedByThePlainOne() {
        // TST-003 U-15
        Kernel throwing = new Kernel() {
            @Override
            public String name() {
                return "256";
            }

            @Override
            public float dot(float[] q, MemorySegment s, long o, int n) {
                throw new UnsupportedOperationException("not on this processor");
            }

            @Override
            public float squaredL2(float[] q, MemorySegment s, long o, int n) {
                throw new UnsupportedOperationException("not on this processor");
            }

            @Override
            public float manhattan(float[] q, MemorySegment s, long o, int n) {
                throw new UnsupportedOperationException("not on this processor");
            }
        };
        assertEquals("plain", Kernels.start(true, 256, throwing, Kernel.PLAIN, KnownAnswers.load(), 0).kernelName());
    }

    @Test
    void theCheckRunsEveryTenMinutesAndSwitchesOnAFailure() {
        // TST-003 U-15a
        Differing differing = new Differing(new Kernel256());
        differing.differ.set(false);
        long start = 1_000;
        Kernels kernels = Kernels.start(true, 256, differing, Kernel.PLAIN, KnownAnswers.load(), start);
        // After the code is compiled: score long enough for the JIT to compile the kernel.
        float[] warm = new float[768];
        java.util.Arrays.fill(warm, 0.5f);
        PreparedQuery warmQuery = PreparedQuery.of(Metric.DOT, warm);
        MemorySegment warmRow = TestData.segment(warm);
        for (int i = 0; i < 50_000; i++) {
            kernels.score(warmQuery, warmRow, 0, Magnitude.of(warm));
        }
        assertEquals("256", kernels.kernelName());
        int calls = differing.calls.get();
        kernels.checkIfDue(start + Kernels.CHECK_INTERVAL_NANOS - 1);
        assertEquals(calls, differing.calls.get(), "no check before 10 minutes");
        kernels.checkIfDue(start + Kernels.CHECK_INTERVAL_NANOS);
        assertTrue(differing.calls.get() > calls, "a check at 10 minutes");
        assertEquals("256", kernels.kernelName());
        differing.differ.set(true);
        kernels.checkIfDue(start + 2 * Kernels.CHECK_INTERVAL_NANOS);
        assertEquals("plain", kernels.kernelName(), "switched at 20 minutes");
    }

    @Test
    void sixteenThreadsGetThePlainBitsAlsoWhileTheKernelIsReplaced() throws Exception {
        // TST-003 U-15b, REQ-004 AC6
        try (ExecutorService pool = Executors.newFixedThreadPool(17)) {
            for (Kernel kernel : TestData.widths()) {
                for (boolean replacing : new boolean[]{false, true}) {
                    Kernels kernels = TestData.kernelsWith(kernel);
                    AtomicBoolean stop = new AtomicBoolean();
                    Future<?> switcher = pool.submit(() -> {
                        for (int i = 0; replacing && !stop.get(); i++) {
                            kernels.replaceChosen(i % 2 == 0 ? Kernel.PLAIN : kernel);
                        }
                    });
                    List<Callable<String>> scorers = new ArrayList<>();
                    for (int t = 0; t < 16; t++) {
                        Random own = new Random(t);
                        scorers.add(() -> scoreOwnVectors(kernels, own));
                    }
                    List<Future<String>> results = pool.invokeAll(scorers);
                    stop.set(true);
                    switcher.get();
                    for (Future<String> result : results) {
                        assertEquals("", result.get(), kernel.name() + " bits, replacing: " + replacing);
                    }
                }
            }
        }
    }

    /** Scores vectors that no other thread has, with and without a rest after 32; empty, or what differs. */
    private static String scoreOwnVectors(Kernels kernels, Random random) {
        int[] dimensions = {768, 799, 7};
        Metric[] metrics = Metric.values();
        PreparedQuery[] queries = new PreparedQuery[metrics.length * dimensions.length];
        MemorySegment[] rows = new MemorySegment[queries.length];
        double[] magnitudes = new double[queries.length];
        long[] expected = new long[queries.length];
        Kernels plain = TestData.kernelsWith(Kernel.PLAIN);
        for (int c = 0; c < queries.length; c++) {
            int n = dimensions[c % dimensions.length];
            float[] row = TestData.vector(0, n, random);
            queries[c] = PreparedQuery.of(metrics[c / dimensions.length], TestData.vector(0, n, random));
            rows[c] = TestData.segment(row);
            magnitudes[c] = Magnitude.of(row);
            expected[c] = Double.doubleToRawLongBits(plain.score(queries[c], rows[c], 0, magnitudes[c]));
        }
        for (int i = 0; i < 6_000; i++) {
            int c = i % queries.length;
            double score = kernels.score(queries[c], rows[c], 0, magnitudes[c]);
            if (Double.doubleToRawLongBits(score) != expected[c]) {
                return metrics[c / dimensions.length] + " at " + dimensions[c % dimensions.length] + " dimensions";
            }
        }
        return "";
    }

    @Test
    void aPlainVersionThatFailsLaterStopsTheNode() {
        // TST-003 U-15c
        Differing plain = new Differing(Kernel.PLAIN);
        plain.differ.set(false);
        Kernels kernels = Kernels.start(true, 256, new Differing(new Kernel256()), plain, KnownAnswers.load(), 0);
        assertEquals("plain", kernels.kernelName());
        plain.differ.set(true);
        assertThrows(DistanceCheckFailedException.class, () -> kernels.checkIfDue(Kernels.CHECK_INTERVAL_NANOS));
    }

    @Test
    void theChoiceFollowsTheWidthOfTheRegisters() {
        // TST-003 U-16
        assertEquals("plain", Kernels.forWidth(64, Kernel.PLAIN).name());
        assertEquals("128", Kernels.forWidth(128, Kernel.PLAIN).name());
        assertEquals("256", Kernels.forWidth(256, Kernel.PLAIN).name());
        assertEquals("512", Kernels.forWidth(512, Kernel.PLAIN).name());
        assertEquals("512", Kernels.forWidth(2048, Kernel.PLAIN).name());
        assertEquals("256", Kernels.start(true, 256, null, Kernel.PLAIN, KnownAnswers.load(), 0).kernelName());
        RecordingLogs.clear();
        assertEquals("plain", Kernels.start(false, 512, null, Kernel.PLAIN, KnownAnswers.load(), 0).kernelName());
        assertTrue(RecordingLogs.lines().stream().anyMatch(l -> l.level() == Level.WARN
                && l.message().startsWith("The Vector API is missing")));
        String preferred = Kernels.start(0).kernelName();
        assertTrue(List.of("128", "256", "512").contains(preferred), preferred);
    }

    // ---- U-17 ----

    @Test
    void scoreRowsGivesTheScoreOfEachRow() {
        // TST-003 U-17, REQ-005 AC1
        Random random = new Random(17);
        int rows = 64;
        int n = 768;
        float[] all = new float[rows * n];
        double[] magnitudes = new double[rows];
        long[] offsets = new long[rows];
        for (int r = 0; r < rows; r++) {
            float[] v = TestData.vector(0, n, random);
            System.arraycopy(v, 0, all, r * n, n);
            magnitudes[r] = Magnitude.of(v);
            offsets[r] = 4L * r * n;
        }
        MemorySegment segment = TestData.segment(all);
        Kernels kernels = TestData.kernelsWith(new Kernel256());
        double[] results = new double[rows];
        for (Metric metric : Metric.values()) {
            PreparedQuery query = PreparedQuery.of(metric, TestData.vector(0, n, random));
            kernels.scoreRows(query, segment, offsets, magnitudes, results);
            for (int r = 0; r < rows; r++) {
                assertEquals(kernels.score(query, segment, offsets[r], magnitudes[r]), results[r]);
            }
        }
        float[] v = TestData.vector(0, n, random);
        float[] opposite = v.clone();
        for (int i = 0; i < n; i++) {
            opposite[i] = -v[i];
        }
        PreparedQuery cosine = PreparedQuery.of(Metric.COSINE, v);
        double same = kernels.score(cosine, TestData.segment(v), 0, Magnitude.of(v));
        double minus = kernels.score(cosine, TestData.segment(opposite), 0, Magnitude.of(v));
        assertTrue(same <= 1.0 && same > 0.99999, "equal vectors: " + same);
        assertTrue(minus >= -1.0 && minus < -0.99999, "opposite vectors: " + minus);

        PreparedQuery manhattan = PreparedQuery.of(Metric.MANHATTAN, v);
        assertThrows(IllegalStateException.class, manhattan::code);
        assertEquals(0.0f, manhattan.codeScale());
        byte[] fileA = manhattan.codeFor(0.01f);
        byte[] fileB = manhattan.codeFor(0.02f);
        assertTrue(!java.util.Arrays.equals(fileA, fileB), "each file's scale gives its own code");
        assertEquals(java.util.Arrays.toString(Codes.encode(v, 0.01f)), java.util.Arrays.toString(fileA));
    }

    @Test
    void thePlainKernelsHandleMoreThan4096Dimensions() {
        // TST-003 U-1, DES-003 Threads and memory: the per-thread array grows
        Random random = new Random(5000);
        float[] a = TestData.vector(0, 5_000, random);
        float[] b = TestData.vector(0, 5_000, random);
        MemorySegment stored = TestData.segment(b);
        double reference = TestData.reference(Metric.DOT, a, b);
        assertEquals(reference, PlainKernel.dot(a, stored, 0, 5_000), 1e-3 * Magnitude.of(a) * Magnitude.of(b));
        assertEquals(reference, DoubleKernel.dot(a, stored, 0, 5_000), 1e-9 * Magnitude.of(a) * Magnitude.of(b));
        assertEquals(Float.floatToRawIntBits(PlainKernel.dot(a, stored, 0, 5_000)),
                Float.floatToRawIntBits(new Kernel256().dot(a, stored, 0, 5_000)));
    }

    // ---- S-3 ----

    @Test
    void logsHoldOnlyTheChoiceAndFailedChecks() {
        // TST-003 S-3
        RecordingLogs.clear();
        Kernels kernels = Kernels.start(true, 256, new Differing(new Kernel256()), Kernel.PLAIN, KnownAnswers.load(), 0);
        Kernels.start(false, 0, null, Kernel.PLAIN, KnownAnswers.load(), 0);
        Random random = new Random(3);
        for (Metric metric : Metric.values()) {
            float[] a = TestData.vector(4, 64, random);
            kernels.score(PreparedQuery.of(metric, a), TestData.segment(a), 0, Magnitude.of(a));
        }
        List<RecordingLogs.Line> lines = RecordingLogs.lines();
        assertTrue(!lines.isEmpty());
        for (RecordingLogs.Line line : lines) {
            String m = line.message();
            assertTrue(m.matches("Distance kernel: (512|256|128|plain)")
                            || m.startsWith("The Vector API is missing (--add-modules jdk.incubator.vector)")
                            || m.matches("The (512|256|128)-bit distance kernel differs from known answer \\d+: distances use the plain version"),
                    "unexpected log line: " + m);
        }
    }

    /** A kernel that adds one ulp to every result while {@link #differ} is set, and counts its calls. */
    static final class Differing implements Kernel {
        final Kernel inner;
        final AtomicBoolean differ = new AtomicBoolean(true);
        final AtomicInteger calls = new AtomicInteger();

        Differing(Kernel inner) {
            this.inner = inner;
        }

        private float change(float f) {
            calls.incrementAndGet();
            return differ.get() ? Math.nextUp(f) : f;
        }

        @Override
        public String name() {
            return inner.name();
        }

        @Override
        public float dot(float[] q, MemorySegment s, long o, int n) {
            return change(inner.dot(q, s, o, n));
        }

        @Override
        public float squaredL2(float[] q, MemorySegment s, long o, int n) {
            return change(inner.squaredL2(q, s, o, n));
        }

        @Override
        public float manhattan(float[] q, MemorySegment s, long o, int n) {
            return change(inner.manhattan(q, s, o, n));
        }
    }
}
