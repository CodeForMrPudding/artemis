package io.artemis.math;

import java.lang.foreign.MemorySegment;

/**
 * The float64 fallback of DES-003, with the lanes and the tree of the float32 kernels. It multiplies,
 * then adds, and starts every lane at 0, also under {@code l2}: no square is too small for float64.
 *
 * <p>The fixed shape of ADR-014: component i adds its term to lane i mod 32, each lane starts at
 * +0.0, and the lanes are added as a tree for w = 16, 8, 4, 2 and 1. The vectors and the lanes
 * are in per-thread arrays, so a comparison
 * allocates nothing (CR-008).
 *
 * <p>Each piece of both vectors is converted to double in a loop of its own, which the compiler turns
 * into vector instructions. Converted one by one inside the calculation, a comparison takes about three times as
 * long (CR-012). The order of the additions, and so the bits, are the same.
 */
final class DoubleKernel {

    /** Components converted at a time. A multiple of 32, so each piece starts at lane 0. */
    static final int PIECE = 256;

    private DoubleKernel() {
    }

    /** The dot product in the fixed shape, in double. */
    static double dot(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = stored(scratch, segment, offset, n);
        double[] s = scratch.doubleLanes();
        double[] x = scratch.terms();
        double[] y = scratch.stored();
        for (int from = 0; from < n; from += PIECE) {
            int length = Math.min(PIECE, n - from);
            convert(q, from, x, length);
            convert(t, from, y, length);
            for (int i = 0; i < length; i++) {
                x[i] *= y[i];
            }
            add(x, s, length);
        }
        return tree(s);
    }

    /** The sum of squared differences in the fixed shape, in double. */
    static double squaredL2(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = stored(scratch, segment, offset, n);
        double[] s = scratch.doubleLanes();
        double[] x = scratch.terms();
        double[] y = scratch.stored();
        for (int from = 0; from < n; from += PIECE) {
            int length = Math.min(PIECE, n - from);
            convert(q, from, x, length);
            convert(t, from, y, length);
            for (int i = 0; i < length; i++) {
                double d = x[i] - y[i];
                x[i] = d * d;
            }
            add(x, s, length);
        }
        return tree(s);
    }

    /** The sum of absolute differences in the fixed shape, in double. */
    static double manhattan(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = stored(scratch, segment, offset, n);
        double[] s = scratch.doubleLanes();
        double[] x = scratch.terms();
        double[] y = scratch.stored();
        for (int from = 0; from < n; from += PIECE) {
            int length = Math.min(PIECE, n - from);
            convert(q, from, x, length);
            convert(t, from, y, length);
            for (int i = 0; i < length; i++) {
                x[i] = Math.abs(x[i] - y[i]);
            }
            add(x, s, length);
        }
        return tree(s);
    }

    /** A copy of the stored vector, with the lanes at 0. */
    private static float[] stored(Scratch scratch, MemorySegment segment, long offset, int n) {
        java.util.Arrays.fill(scratch.doubleLanes(), 0.0);
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        return t;
    }

    private static void convert(float[] from, int start, double[] to, int length) {
        for (int i = 0; i < length; i++) {
            to[i] = from[start + i];
        }
    }

    private static void add(double[] terms, double[] s, int length) {
        for (int i = 0; i < length; i++) {
            s[i & 31] += terms[i];
        }
    }

    private static double tree(double[] s) {
        for (int w = 16; w >= 1; w >>= 1) {
            for (int j = 0; j < w; j++) {
                s[j] += s[j + w];
            }
        }
        return s[0];
    }
}
