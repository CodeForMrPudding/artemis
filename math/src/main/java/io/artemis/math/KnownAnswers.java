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
 * They cover all four metrics, every remainder from 0 to 31 after the last full group of 32,
 * and products below the smallest normal float32. None of them falls back to float64, so the
 * float32 kernels are what they test.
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
     * Pair {@code p}: a query and a stored vector. Every fourth pair has components near 1e-20
     * in half its places, so their products, or the squares of their differences, fall below
     * the smallest normal float32, while the other half keeps the sum far above 2⁻¹⁰⁰.
     */
    static float[][] pair(int p) {
        int n = dimensionOf(p);
        Random random = new Random(0x4D61_7468L + p);
        float[] a = new float[n];
        float[] b = new float[n];
        boolean tiny = (p / 4) % 2 == 1;
        for (int i = 0; i < n; i++) {
            a[i] = (float) random.nextGaussian();
            b[i] = (float) random.nextGaussian();
            if (tiny && i % 2 == 1) {
                a[i] *= 1e-20f;
                b[i] = metricOf(p) == Metric.L2 ? a[i] + 1e-20f * (float) random.nextGaussian() : b[i] * 1e-20f;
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
