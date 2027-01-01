package io.artemis.math;

/**
 * Arrays for the kernels, one set for each thread (about 20 KiB): a copy of the stored vector,
 * so they read arrays instead of checking every load from memory, the 32 lanes in float32 and in
 * float64, and one piece of both vectors in float64. The plain kernels copy the whole vector; those for registers use the lanes and
 * the copy only for the components after the last group of 32 (DES-003, CR-011). Callers run
 * `math` on fixed pools of platform threads (ARCH-001), so each thread makes its arrays once,
 * and a comparison allocates nothing. A virtual thread would make its own set. A kernel uses
 * them only during one call, and the float32 and float64 kernels run one after the other, never
 * nested.
 */
final class Scratch {

    private static final int MAX_DIMENSION = 4096;

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private float[] vector = new float[MAX_DIMENSION];
    private final float[] lanes = new float[32];
    private final double[] doubleLanes = new double[32];
    private final double[] terms = new double[DoubleKernel.PIECE];
    private final double[] stored = new double[DoubleKernel.PIECE];

    private Scratch() {
    }

    static Scratch get() {
        return SCRATCH.get();
    }

    /** An array at least {@code n} long for the stored vector. */
    float[] vector(int n) {
        if (vector.length < n) {
            vector = new float[n];
        }
        return vector;
    }

    float[] lanes() {
        return lanes;
    }

    double[] doubleLanes() {
        return doubleLanes;
    }

    /** The query, then the terms, of one piece in {@link DoubleKernel}. */
    double[] terms() {
        return terms;
    }

    /** The stored vector of one piece in {@link DoubleKernel}. */
    double[] stored() {
        return stored;
    }
}
