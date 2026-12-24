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
 * query, value.
 */
final class MixedLoad {

    private static final int[] DIMENSIONS = {1, 7, 33, 64, 96, 128, 384, 768, 799, 1536, 3072, 4096};
    private static final int THREADS = 5;
    private static final long LOAD_NANOS = 2_000_000_000L;
    private static final int ROWS = 64;

    private MixedLoad() {
    }

    /** Rows of one dimension in native memory, as the block cache holds them (ADR-020). */
    private record Rows(float[] query, MemorySegment segment, long[] offsets, double[] magnitudes) {

        static Rows of(Arena arena, int rows, int n, Random random) {
            MemorySegment segment = arena.allocate(4L * rows * n, 64);
            long[] offsets = new long[rows];
            double[] magnitudes = new double[rows];
            for (int r = 0; r < rows; r++) {
                float[] v = TestData.vector(0, n, random);
                offsets[r] = 4L * r * n;
                magnitudes[r] = Magnitude.of(v);
                MemorySegment.copy(v, 0, segment, Layouts.F32, offsets[r], n);
            }
            return new Rows(TestData.vector(0, n, random), segment, offsets, magnitudes);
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
                Rows rows = Rows.of(arena, ROWS, Integer.parseInt(args[a]), random);
                for (Metric metric : Metric.values()) {
                    if (args[1].equals("time")) {
                        time(kernels, rows, metric);
                    } else {
                        bytes(kernels, rows, metric);
                    }
                }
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

    private static void bytes(Kernels kernels, Rows rows, Metric metric) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        double[] results = new double[ROWS];
        float[] tiny = rows.query().clone();
        for (int i = 0; i < tiny.length; i++) {
            tiny[i] *= 1e-30f;
        }
        for (float[] vector : new float[][]{rows.query(), tiny}) {
            PreparedQuery query = PreparedQuery.of(metric, vector);
            rows.score(kernels, query, results, 4_000);
            long before = threads.getCurrentThreadAllocatedBytes();
            rows.score(kernels, query, results, 500);
            long each = (threads.getCurrentThreadAllocatedBytes() - before) / (500L * ROWS);
            print(metric, rows, vector == tiny ? "tiny" : "normal", each);
        }
    }

    private static void time(Kernels kernels, Rows rows, Metric metric) {
        double[] results = new double[ROWS];
        PreparedQuery query = PreparedQuery.of(metric, rows.query());
        rows.score(kernels, query, results, 32_000);
        long[] samples = new long[200];
        for (int s = 0; s < samples.length; s++) {
            long start = System.nanoTime();
            rows.score(kernels, query, results, 10);
            samples[s] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        print(metric, rows, "normal", samples[(int) (samples.length * 0.95)] / (10L * ROWS));
    }

    private static void print(Metric metric, Rows rows, String kind, long value) {
        System.out.println("result " + metric + " " + rows.query().length + " " + kind + " " + value);
    }
}
