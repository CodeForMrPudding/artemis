package io.artemis.math;

import java.lang.foreign.MemorySegment;

/**
 * The float64 fallback of DES-003, in the same shape as the float32 kernels.
 *
 * <p>The fixed shape of ADR-014: component i adds its term to lane i mod 32, each lane starts at
 * +0.0, and the lanes are added as a tree for w = 16, 8, 4, 2 and 1. The stored vector is copied
 * once into a per-thread array, and the lanes are a per-thread array too, so a comparison
 * allocates nothing (CR-008).
 */
final class DoubleKernel {

    private DoubleKernel() {
    }

    /** The dot product in the fixed shape, in double. */
    static double dot(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        double[] s = scratch.doubleLanes();
        java.util.Arrays.fill(s, 0.0);
        for (int i = 0; i < n; i++) {
            s[i & 31] += ((double) q[i]) * t[i];
        }
        return tree(s);
    }

    /** The sum of squared differences in the fixed shape, in double. */
    static double squaredL2(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        double[] s = scratch.doubleLanes();
        java.util.Arrays.fill(s, 0.0);
        for (int i = 0; i < n; i++) {
            s[i & 31] += ((double) q[i] - t[i]) * ((double) q[i] - t[i]);
        }
        return tree(s);
    }

    /** The sum of absolute differences in the fixed shape, in double. */
    static double manhattan(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        double[] s = scratch.doubleLanes();
        java.util.Arrays.fill(s, 0.0);
        for (int i = 0; i < n; i++) {
            s[i & 31] += Math.abs((double) q[i] - t[i]);
        }
        return tree(s);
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
