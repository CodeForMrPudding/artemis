package io.artemis.math;

import java.lang.foreign.MemorySegment;

/**
 * One implementation of the three sums of DES-003, in the fixed shape of ADR-014. Every
 * implementation gives the same bits as {@link #PLAIN} on every input.
 *
 * <p>{@code q} is the query; the stored vector is read from {@code segment} at {@code offset} as
 * {@code n} little-endian float32 values. A read outside the segment throws
 * {@link IndexOutOfBoundsException}.
 */
interface Kernel {

    /**
     * Where each lane of {@link #squaredL2} starts. No lane is then below the smallest normal float32, where
     * processors are slow (DES-003, CR-012).
     */
    float L2_START = 0x1p-120f;

    /** The 32 starts together, which every sum of {@link #squaredL2} contains. */
    double L2_STARTS = 0x1p-115;

    /** The width it was written for: "512", "256", "128" or "plain". */
    String name();

    float dot(float[] q, MemorySegment segment, long offset, int n);

    /** The sum of squares plus {@link #L2_STARTS}. */
    float squaredL2(float[] q, MemorySegment segment, long offset, int n);

    float manhattan(float[] q, MemorySegment segment, long offset, int n);

    /** The plain version: no Vector API, the reference for every width. */
    Kernel PLAIN = new Kernel() {
        @Override
        public String name() {
            return "plain";
        }

        @Override
        public float dot(float[] q, MemorySegment segment, long offset, int n) {
            return PlainKernel.dot(q, segment, offset, n);
        }

        @Override
        public float squaredL2(float[] q, MemorySegment segment, long offset, int n) {
            return PlainKernel.squaredL2(q, segment, offset, n);
        }

        @Override
        public float manhattan(float[] q, MemorySegment segment, long offset, int n) {
            return PlainKernel.manhattan(q, segment, offset, n);
        }
    };
}
