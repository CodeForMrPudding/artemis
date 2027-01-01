package io.artemis.math;

import java.lang.foreign.MemorySegment;

/**
 * The plain kernels of DES-003, in float32: the reference every width must equal.
 *
 * <p>The fixed shape of ADR-014: component i adds its term to lane i mod 32, each lane starts at
 * +0.0, or under {@code l2} at {@link Kernel#L2_START}, and the lanes are added as a tree for
 * w = 16, 8, 4, 2 and 1. The stored vector is copied once into a per-thread array, and the lanes are a per-thread array too, so a comparison
 * allocates nothing (CR-008).
 */
final class PlainKernel {

    private PlainKernel() {
    }

    /** The dot product in the fixed shape, in float. */
    static float dot(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        float[] s = scratch.lanes();
        java.util.Arrays.fill(s, 0f);
        for (int i = 0; i < n; i++) {
            s[i & 31] += q[i] * t[i];
        }
        return tree(s);
    }

    /** The sum of squared differences in the fixed shape, in float, with the starts of the lanes. */
    static float squaredL2(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        float[] s = scratch.lanes();
        java.util.Arrays.fill(s, Kernel.L2_START);
        for (int i = 0; i < n; i++) {
            float d = q[i] - t[i];
            s[i & 31] = Math.fma(d, d, s[i & 31]);
        }
        return tree(s);
    }

    /** The sum of absolute differences in the fixed shape, in float. */
    static float manhattan(float[] q, MemorySegment segment, long offset, int n) {
        Scratch scratch = Scratch.get();
        float[] t = scratch.vector(n);
        MemorySegment.copy(segment, Layouts.F32, offset, t, 0, n);
        float[] s = scratch.lanes();
        java.util.Arrays.fill(s, 0f);
        for (int i = 0; i < n; i++) {
            s[i & 31] += Math.abs(q[i] - t[i]);
        }
        return tree(s);
    }

    private static float tree(float[] s) {
        for (int w = 16; w >= 1; w >>= 1) {
            for (int j = 0; j < w; j++) {
                s[j] += s[j + w];
            }
        }
        return s[0];
    }
}
