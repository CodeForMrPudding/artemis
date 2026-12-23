package io.artemis.math;

/**
 * The plain distance functions gave wrong results on this machine. The node would score
 * differently from the others (REQ-004 AC6), so it must stop (DES-003). The message is the one
 * of UX-002; its detail names the check, never a vector or a score.
 */
public final class DistanceCheckFailedException extends RuntimeException {

    public DistanceCheckFailedException(String detail) {
        super("The distance functions gave wrong results on this machine: " + detail
                + ". Check the processor and the Java runtime, then restart.");
    }
}
