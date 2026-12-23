package io.artemis.math;

/** The length of a vector, as DES-013 defines it and the codec stores it. */
public final class Magnitude {

    private Magnitude() {
    }

    /**
     * √Σvᵢ², with the squares added in float64 one after the other from component 0, so every
     * node gets the same bits (DES-003, DES-013).
     */
    public static double of(float[] vector) {
        double sum = 0.0;
        for (float value : vector) {
            double d = value;
            sum += d * d;
        }
        return Math.sqrt(sum);
    }
}
