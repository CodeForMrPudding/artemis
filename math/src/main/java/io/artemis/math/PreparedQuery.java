package io.artemis.math;

import java.util.Objects;

/**
 * A query vector made ready for scoring under one metric (DES-003): its own copy, its magnitude,
 * and its code. It never changes, so several threads may use it at once.
 */
public final class PreparedQuery {

    private final Metric metric;
    private final float[] values;
    private final double magnitude;
    private final float codeScale;
    private final byte[] code;

    private PreparedQuery(Metric metric, float[] values) {
        this.metric = metric;
        this.values = values;
        this.magnitude = Magnitude.of(values);
        if (metric == Metric.MANHATTAN) {
            this.codeScale = 0f;
            this.code = null;
        } else {
            this.codeScale = Codes.scale(values);
            this.code = Codes.encode(values, codeScale);
        }
    }

    /**
     * Prepares {@code query} for {@code metric}. The caller has checked that its dimension is at
     * most 4,096 (REQ-001 AC4) and that every component is finite (DES-002).
     *
     * @throws IllegalArgumentException when the query is empty, or its magnitude is 0 under
     *     {@code cosine}, which has no cosine (REQ-005 AC4)
     */
    public static PreparedQuery of(Metric metric, float[] query) {
        Objects.requireNonNull(metric, "metric");
        Objects.requireNonNull(query, "query");
        if (query.length == 0) {
            throw new IllegalArgumentException("query has 0 dimensions, min is 1");
        }
        PreparedQuery prepared = new PreparedQuery(metric, query.clone());
        if (metric == Metric.COSINE && prepared.magnitude == 0.0) {
            throw new IllegalArgumentException("query has magnitude 0, which has no cosine");
        }
        return prepared;
    }

    public Metric metric() {
        return metric;
    }

    public int dimension() {
        return values.length;
    }

    public double magnitude() {
        return magnitude;
    }

    /** The components; for kernels in this package, which only read them. */
    float[] values() {
        return values;
    }

    /** The scale of the query's own code; 0 under {@code manhattan}, whose codes use the file's scale. */
    public float codeScale() {
        return codeScale;
    }

    /**
     * The code of the query at its own scale, for {@code cosine}, {@code dot} and {@code l2}.
     *
     * @throws IllegalStateException under {@code manhattan}; use {@link #codeFor}
     */
    public byte[] code() {
        if (code == null) {
            throw new IllegalStateException("a manhattan query has a code for each file: use codeFor");
        }
        return code.clone();
    }

    /** The code of the query at {@code fileScale}, the {@code manhattan} scale of one file. */
    public byte[] codeFor(float fileScale) {
        return Codes.encode(values, fileScale);
    }
}
