package io.artemis.math;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * The 64 fixed pairs of vectors whose plain results the build stores (DES-003, "Known answers").
 * They cover all four metrics and every remainder from 0 to 31 after the last full group of 32.
 * In pairs 32 to 63, numbers below the smallest normal float32 decide the result, so a machine
 * that flushes them to zero fails the check. None of them falls back to float64, so the float32
 * kernels are what they test.
 *
 * <p>The pairs are made from fixed seeds; {@code known-answers.txt} holds, for each, the bits of
 * the float32 sum that the plain version gives.
 */
final class KnownAnswers {

    static final int PAIRS = 64;

    private final float[][] queries = new float[PAIRS][];
    private final MemorySegment[] stored = new MemorySegment[PAIRS];
    private final int[] expected;

    private KnownAnswers(int[] expected) {
        this.expected = expected;
        for (int p = 0; p < PAIRS; p++) {
            float[][] pair = pair(p);
            queries[p] = pair[0];
            stored[p] = MemorySegment.ofArray(littleEndian(pair[1]));
        }
    }

    /** The pairs with the bits the build stored. */
    static KnownAnswers load() {
        return new KnownAnswers(readExpected());
    }

    /** The pairs with other expected bits; for tests that make a version differ. */
    static KnownAnswers withExpected(int[] expected) {
        return new KnownAnswers(expected.clone());
    }

    static Metric metricOf(int pair) {
        return Metric.values()[pair % 4];
    }

    static int dimensionOf(int pair) {
        return 32 * (1 + pair / 32) + pair % 32;
    }

    /**
     * Pair {@code p}: a query and a stored vector. Pairs 0 to 31 have Gaussian components. Pairs
     * 32 to 63 are made so that numbers below the smallest normal float32 decide the result, so a
     * processor or library that flushes them to zero gives other bits (DES-003):
     *
     * <ul>
     *   <li>for {@code dot} and {@code cosine}, components 0 to 31 add +1 to each lane and 32 to 63
     *       add −1, so every lane is exactly 0; the components after them add products near
     *       1e-40, and the result is their sum. ‖a‖ · ‖b‖ stays near 64, far above 2⁻¹⁰⁰, so
     *       none falls back;</li>
     *   <li>for {@code manhattan}, every component is below the smallest normal float32, so every
     *       difference is too;</li>
     *   <li>for {@code l2}, a sum of squares below 2⁻¹⁰⁰ falls back to float64, so tiny terms
     *       cannot change its score; its pairs stay Gaussian.</li>
     * </ul>
     */
    static float[][] pair(int p) {
        int n = dimensionOf(p);
        Random random = new Random(0x4D61_7468L + p);
        float[] a = new float[n];
        float[] b = new float[n];
        Metric metric = metricOf(p);
        boolean tiny = p >= 32 && metric != Metric.L2;
        for (int i = 0; i < n; i++) {
            if (!tiny) {
                a[i] = (float) random.nextGaussian();
                b[i] = (float) random.nextGaussian();
            } else if (metric == Metric.MANHATTAN) {
                a[i] = (float) (random.nextGaussian() * 1e-39);
                b[i] = (float) (random.nextGaussian() * 1e-39);
            } else if (i < 32) {
                a[i] = 1f;
                b[i] = 1f;
            } else if (i < 64) {
                a[i] = 1f;
                b[i] = -1f;
            } else {
                a[i] = (float) ((1 + random.nextDouble()) * 1e-20);
                b[i] = (float) ((1 + random.nextDouble()) * 1e-20);
            }
        }
        return new float[][]{a, b};
    }

    /** The float32 sum of pair {@code p} under its metric, as {@code kernel} computes it. */
    float compute(Kernel kernel, int p) {
        int n = queries[p].length;
        return switch (metricOf(p)) {
            case COSINE, DOT -> kernel.dot(queries[p], stored[p], 0, n);
            case L2 -> kernel.squaredL2(queries[p], stored[p], 0, n);
            case MANHATTAN -> kernel.manhattan(queries[p], stored[p], 0, n);
        };
    }

    /** Whether {@code kernel} gives the stored bits on pair {@code p}. */
    boolean matches(Kernel kernel, int p) {
        return Float.floatToRawIntBits(compute(kernel, p)) == expected[p];
    }

    private static byte[] littleEndian(float[] values) {
        byte[] bytes = new byte[values.length * 4];
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < values.length; i++) {
            buffer.putFloat(4 * i, values[i]);
        }
        return bytes;
    }

    private static int[] readExpected() {
        int[] bits = new int[PAIRS];
        try (InputStream in = KnownAnswers.class.getResourceAsStream("known-answers.txt")) {
            if (in == null) {
                throw new IllegalStateException("known-answers.txt is missing from the build");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            int count = 0;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.trim().split("\\s+");
                int pair = Integer.parseInt(parts[0]);
                bits[pair] = Integer.parseUnsignedInt(parts[2], 16);
                count++;
            }
            if (count != PAIRS) {
                throw new IllegalStateException("known-answers.txt holds " + count + " pairs, expected " + PAIRS);
            }
            return bits;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
