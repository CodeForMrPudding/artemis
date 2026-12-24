package io.artemis.math;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

/**
 * The mixed load of TST-003 U-20 and P-4, as a busy node could see it: many dimensions, metrics and
 * threads through one kernel. Afterwards one thread scores 64 rows in cache with each metric.
 *
 * <p>Arguments: the kernel ("512", "256", "128" or "plain"), what to measure ("bytes" for U-20,
 * "time" for P-4), and the dimensions. Each result is a line: "result", metric, dimension, kind of
 * query, value; for "time" also the values of the single rounds, fastest first.
 */
final class MixedLoad {

    private static final int[] DIMENSIONS = {1, 7, 33, 64, 96, 128, 384, 768, 799, 1536, 3072, 4096};
    private static final int THREADS = 5;
    private static final long LOAD_NANOS = 2_000_000_000L;
    private static final int ROWS = 64;
    private static final int ROUNDS = 5;

    private MixedLoad() {
    }

    /** Rows of one dimension in native memory, as the block cache holds them (ADR-020). */
    private record Rows(float[] query, MemorySegment segment, long[] offsets, double[] magnitudes) {

        static Rows of(Arena arena, int rows, int n, Random random) {
            return of(arena, rows, n, random, 1f);
        }

        /** Rows and a query of normal components times {@code scale}. */
        static Rows of(Arena arena, int rows, int n, Random random, float scale) {
            MemorySegment segment = arena.allocate(4L * rows * n, 64);
            long[] offsets = new long[rows];
            double[] magnitudes = new double[rows];
            for (int r = 0; r < rows; r++) {
                float[] v = scaled(TestData.vector(0, n, random), scale);
                offsets[r] = 4L * r * n;
                magnitudes[r] = Magnitude.of(v);
                MemorySegment.copy(v, 0, segment, Layouts.F32, offsets[r], n);
            }
            return new Rows(scaled(TestData.vector(0, n, random), scale), segment, offsets, magnitudes);
        }

        private static float[] scaled(float[] v, float scale) {
            for (int i = 0; i < v.length; i++) {
                v[i] *= scale;
            }
            return v;
        }

        void score(Kernels kernels, PreparedQuery query, double[] results, int calls) {
            for (int i = 0; i < calls; i++) {
                kernels.scoreRows(query, segment, offsets, magnitudes, results);
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Kernels kernels = TestData.kernelsWith(switch (args[0]) {
            case "512" -> new Kernel512();
            case "256" -> new Kernel256();
            case "128" -> new Kernel128();
            default -> Kernel.PLAIN;
        });
        Random random = new Random(20);
        try (Arena arena = Arena.ofShared()) {
            load(kernels, arena, random);
            for (int a = 2; a < args.length; a++) {
                int n = Integer.parseInt(args[a]);
                Rows rows = Rows.of(arena, ROWS, n, random);
                if (args[1].equals("time")) {
                    for (Metric metric : Metric.values()) {
                        time(kernels, rows, metric);
                    }
                    continue;
                }
                // Tiny components fall back to float64, except under manhattan, whose sums fall back
                // only when they overflow (DES-003).
                Rows tiny = Rows.of(arena, ROWS, n, random, 1e-30f);
                Rows huge = Rows.of(arena, ROWS, n, random, 5e37f);
                for (Metric metric : Metric.values()) {
                    bytes(kernels, rows, metric, "normal", false);
                    bytes(kernels, tiny, metric, "tiny", metric != Metric.MANHATTAN);
                }
                bytes(kernels, huge, Metric.MANHATTAN, "huge", true);
            }
        }
    }

    private static void load(Kernels kernels, Arena arena, Random random) throws InterruptedException {
        double[] results = new double[6];
        for (int n = 1; n <= 96; n++) {
            Rows rows = Rows.of(arena, 6, n, random);
            for (Metric metric : Metric.values()) {
                rows.score(kernels, PreparedQuery.of(metric, rows.query()), results, 1);
            }
        }
        Rows[] sets = new Rows[DIMENSIONS.length];
        for (int i = 0; i < sets.length; i++) {
            sets[i] = Rows.of(arena, 8, DIMENSIONS[i], random);
        }
        long end = System.nanoTime() + LOAD_NANOS;
        Thread[] threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            Random own = new Random(t);
            threads[t] = new Thread(() -> {
                double[] scores = new double[8];
                while (System.nanoTime() < end) {
                    Rows rows = sets[own.nextInt(sets.length)];
                    Metric metric = Metric.values()[own.nextInt(Metric.values().length)];
                    // One query for each set of rows: making vectors here would leave little time for scoring.
                    rows.score(kernels, PreparedQuery.of(metric, rows.query()), scores, 20);
                }
            });
            // The main thread rethrows nothing: a thread that dies ends the whole run with an error.
            threads[t].setUncaughtExceptionHandler((thread, e) -> {
                e.printStackTrace();
                Runtime.getRuntime().halt(1);
            });
            threads[t].start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
    }

    private static void bytes(Kernels kernels, Rows rows, Metric metric, String kind, boolean fallsBack) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        double[] results = new double[ROWS];
        PreparedQuery query = PreparedQuery.of(metric, rows.query());
        rows.score(kernels, query, results, 4_000);
        long fallbacks = kernels.fallbacks();
        long before = threads.getCurrentThreadAllocatedBytes();
        rows.score(kernels, query, results, 500);
        long each = (threads.getCurrentThreadAllocatedBytes() - before) / (500L * ROWS);
        if (kernels.fallbacks() - fallbacks != (fallsBack ? 500L * ROWS : 0)) {
            throw new IllegalStateException(metric + " " + kind + ": " + (kernels.fallbacks() - fallbacks) + " fallbacks");
        }
        print(metric, rows, kind, each);
    }

    private static void time(Kernels kernels, Rows rows, Metric metric) {
        double[] results = new double[ROWS];
        PreparedQuery query = PreparedQuery.of(metric, rows.query());
        rows.score(kernels, query, results, 32_000);
        // The median of the rounds: a short slow phase does not decide, a kernel that stays slow does.
        long[] rounds = new long[ROUNDS];
        for (int r = 0; r < ROUNDS; r++) {
            long[] samples = new long[200];
            for (int s = 0; s < samples.length; s++) {
                long start = System.nanoTime();
                rows.score(kernels, query, results, 10);
                samples[s] = System.nanoTime() - start;
            }
            Arrays.sort(samples);
            rounds[r] = samples[(int) (samples.length * 0.95)] / (10L * ROWS);
        }
        Arrays.sort(rounds);
        print(metric, rows, "normal", rounds[ROUNDS / 2], rounds);
    }

    private static void print(Metric metric, Rows rows, String kind, long value, long... rounds) {
        StringBuilder line = new StringBuilder("result " + metric + " " + rows.query().length + " " + kind + " " + value);
        for (long round : rounds) {
            line.append(' ').append(round);
        }
        System.out.println(line);
    }
}
