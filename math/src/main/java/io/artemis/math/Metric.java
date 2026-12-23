package io.artemis.math;

import java.util.Locale;
import java.util.Optional;

/** The four metrics of v1 (REQ-005 AC1), with the score a client sees and the distance (DES-003). */
public enum Metric {

    /** Cosine similarity, a·b ÷ (‖a‖ · ‖b‖), within −1 to 1. Higher is better. */
    COSINE("cosine", true),
    /** Dot product a·b. Higher is better. */
    DOT("dot", true),
    /** Euclidean distance √Σ(aᵢ − bᵢ)². Lower is better. */
    L2("l2", false),
    /** Manhattan distance Σ|aᵢ − bᵢ|. Lower is better. */
    MANHATTAN("manhattan", false);

    private final String wireName;
    private final boolean higherIsBetter;

    Metric(String wireName, boolean higherIsBetter) {
        this.wireName = wireName;
        this.higherIsBetter = higherIsBetter;
    }

    /** The metric named {@code name}, in any case; empty when no metric has that name. */
    public static Optional<Metric> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (Metric metric : values()) {
            if (metric.wireName.equals(lower)) {
                return Optional.of(metric);
            }
        }
        return Optional.empty();
    }

    /** The name in the query language and the client API (UX-001). */
    public String wireName() {
        return wireName;
    }

    public boolean higherIsBetter() {
        return higherIsBetter;
    }

    /**
     * The distance of {@code score}: smaller for more similar vectors, for every metric. Adding
     * 0.0 turns −0.0 into 0.0, so the two compare equal (DES-003, Order).
     */
    public double distance(double score) {
        return (higherIsBetter ? -score : score) + 0.0;
    }
}
