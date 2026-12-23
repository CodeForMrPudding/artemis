package io.artemis.math;

import jdk.incubator.vector.FloatVector;

/**
 * The one place that asks the Vector API about the processor. {@link Kernels} loads it only
 * when the module {@code jdk.incubator.vector} is present, so {@code math} loads without it.
 */
final class VectorSupport {

    private VectorSupport() {
    }

    /** The widest register the processor offers, in bits ({@code FloatVector.SPECIES_PREFERRED}). */
    static int preferredBits() {
        return FloatVector.SPECIES_PREFERRED.vectorBitSize();
    }
}
