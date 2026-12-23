package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Codes of DES-003: a copy of a vector with one signed byte for each component, which
 * {@code index} uses to build and walk graphs (DES-004). An estimate only finds candidates;
 * every score that leaves {@code index} comes from the full vectors.
 *
 * <p>The whole-number sums can neither overflow nor depend on the order of additions, so these
 * kernels need no fixed shape.
 */
public final class Codes {

    /** The largest absolute code. */
    public static final int MAX_CODE = 127;

    /** Whether the Vector API is there; a constant, so the JIT keeps one path only. */
    private static final boolean VECTOR_API = ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent();

    private Codes() {
    }

    /**
     * The scale for {@code cosine}, {@code dot} and {@code l2}: the largest absolute component ÷
     * 127, in float32. 0 for a vector of zeros; any other vector gets at least the smallest
     * positive float32, so tiny components still get codes.
     */
    public static float scale(float[] vector) {
        float largest = 0f;
        for (float value : vector) {
            largest = Math.max(largest, Math.abs(value));
        }
        if (largest == 0f) {
            return 0f;
        }
        return Math.max(Float.MIN_VALUE, largest / MAX_CODE);
    }

    /**
     * Writes the code of {@code vector} at {@code scale} into {@code code}: each component ÷ the
     * scale in float32, rounded with ties to even, and kept within −127 to 127. With scale 0
     * every code is 0.
     *
     * @throws IllegalArgumentException when {@code code} is not as long as {@code vector}
     */
    public static void encode(float[] vector, float scale, byte[] code) {
        if (code.length != vector.length) {
            throw new IllegalArgumentException(
                    "code has " + code.length + " components, vector has " + vector.length);
        }
        for (int i = 0; i < vector.length; i++) {
            code[i] = scale == 0f ? 0 : codeOf(vector[i] / scale);
        }
    }

    /** The code of {@code vector} at {@code scale}, as a new array. */
    public static byte[] encode(float[] vector, float scale) {
        byte[] code = new byte[vector.length];
        encode(vector, scale, code);
        return code;
    }

    private static byte codeOf(float quotient) {
        float rounded = (float) Math.rint(quotient);
        if (rounded > MAX_CODE) {
            return MAX_CODE;
        }
        if (rounded < -MAX_CODE) {
            return -MAX_CODE;
        }
        return (byte) rounded;
    }

    /**
     * Counts the absolute components of a file's vectors by the top 16 bits of their float32
     * bits, for the {@code manhattan} scale of that file (DES-003, DES-004). The sign bit is 0, so
     * 32,768 buckets are used. One pass; the scale is within 1/128 of the true value.
     */
    public static final class Histogram {

        private static final int BUCKETS = 1 << 15;

        private final long[] counts = new long[BUCKETS];
        private long total;

        public void add(float[] vector) {
            for (float value : vector) {
                counts[Float.floatToRawIntBits(Math.abs(value)) >>> 16]++;
            }
            total += vector.length;
        }

        /**
         * The upper edge of the bucket where the count reaches 99.9%, ÷ 127; an edge above the
         * largest float32 is taken as the largest float32. 0 when nothing was added.
         */
        public float scale() {
            if (total == 0) {
                return 0f;
            }
            long needed = (long) Math.ceil(total * 0.999);
            long seen = 0;
            for (int bucket = 0; bucket < BUCKETS; bucket++) {
                seen += counts[bucket];
                if (seen >= needed) {
                    long upperBits = ((long) bucket + 1) << 16;
                    float edge = upperBits > Float.floatToRawIntBits(Float.MAX_VALUE)
                            ? Float.MAX_VALUE
                            : Float.intBitsToFloat((int) upperBits);
                    return Math.max(Float.MIN_VALUE, edge / MAX_CODE);
                }
            }
            return Float.MAX_VALUE / MAX_CODE;
        }
    }

    /** Σcᵢdᵢ of two codes of equal length. */
    public static int dot(byte[] a, byte[] b) {
        requireSameLength(a.length, b.length);
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    /** Σcᵢdᵢ of the query's code and the {@code q.length} code bytes of a row at {@code offset}. */
    public static int dot(byte[] q, MemorySegment codes, long offset) {
        if (VECTOR_API) {
            return CodesVector.dot(q, codes, offset);
        }
        int sum = 0;
        for (int i = 0; i < q.length; i++) {
            sum += q[i] * codes.get(ValueLayout.JAVA_BYTE, offset + i);
        }
        return sum;
    }

    /** Σ|cᵢ − dᵢ| of two codes of equal length. */
    public static int manhattan(byte[] a, byte[] b) {
        requireSameLength(a.length, b.length);
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += Math.abs(a[i] - b[i]);
        }
        return sum;
    }

    /** Σ|cᵢ − dᵢ| of the query's code and the code bytes of a row at {@code offset}. */
    public static int manhattan(byte[] q, MemorySegment codes, long offset) {
        if (VECTOR_API) {
            return CodesVector.manhattan(q, codes, offset);
        }
        int sum = 0;
        for (int i = 0; i < q.length; i++) {
            sum += Math.abs(q[i] - codes.get(ValueLayout.JAVA_BYTE, offset + i));
        }
        return sum;
    }

    private static void requireSameLength(int a, int b) {
        if (a != b) {
            throw new IllegalArgumentException("codes have " + a + " and " + b + " components");
        }
    }

    /**
     * The estimated distance of a query against a row, in float64 (DES-003): for {@code cosine}
     * −s_q · s_r · C ÷ (‖q‖ · ‖r‖), for {@code dot} −s_q · s_r · C, for {@code l2} the square
     * ‖q‖² + ‖r‖² − 2 · s_q · s_r · C, and for {@code manhattan} s · Σ|cᵢ − dᵢ|, where
     * {@code whole} is C or Σ|cᵢ − dᵢ| and the scale of the file is {@code queryScale}.
     */
    public static double estimate(Metric metric, long whole, float queryScale, float rowScale,
            double queryMagnitude, double rowMagnitude) {
        double scales = (double) queryScale * rowScale;
        return switch (metric) {
            case COSINE -> -scales * whole / (queryMagnitude * rowMagnitude);
            case DOT -> -scales * whole;
            case L2 -> queryMagnitude * queryMagnitude + rowMagnitude * rowMagnitude - 2 * scales * whole;
            case MANHATTAN -> (double) queryScale * whole;
        };
    }

    /**
     * The estimated distance between two rows of a {@code dot} graph (DES-004): 2L² − 2(s_a ·
     * s_b · C + e_a · e_b), where e = √max(0, L² − ‖x‖²) is the added component and L the largest
     * magnitude of the graph.
     */
    public static double estimateDotBetweenRows(long whole, float scaleA, float scaleB,
            double magnitudeA, double magnitudeB, double largestMagnitude) {
        double l2 = largestMagnitude * largestMagnitude;
        double ea = Math.sqrt(Math.max(0.0, l2 - magnitudeA * magnitudeA));
        double eb = Math.sqrt(Math.max(0.0, l2 - magnitudeB * magnitudeB));
        return 2 * l2 - 2 * ((double) scaleA * scaleB * whole + ea * eb);
    }
}
