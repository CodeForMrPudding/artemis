package io.artemis.math;

import java.util.Objects;

/**
 * A query vector made ready for scoring under one metric (DES-003): its own copy, its magnitude,
 * a scaled copy for {@code dot} and {@code cosine}, and its code. It never changes, so several
 * threads may use it at once.
 */
public final class PreparedQuery {

    /** The scaled query has a magnitude from 2 to this power to below twice that (DES-003). */
    private static final int SCALED_EXPONENT = 64;

    /** A component below this part of the magnitude becomes 0 in the scaled query (DES-003). */
    private static final double DROPPED = 0x1p-40;

    private final Metric metric;
    private final float[] values;
    private final double magnitude;
    private final float[] scaled;
    private final double scaleBack;
    private final double scaledMagnitude;
    private final float codeScale;
    private final byte[] code;

    private PreparedQuery(Metric metric, float[] values) {
        this.metric = metric;
        this.values = values;
        this.magnitude = Magnitude.of(values);
        boolean scales = (metric == Metric.DOT || metric == Metric.COSINE) && magnitude > 0;
        int exponent = scales ? SCALED_EXPONENT - Math.getExponent(magnitude) : 0;
        this.scaled = scales ? scale(values, magnitude, exponent) : values;
        this.scaleBack = Math.scalb(1.0, -exponent);
        this.scaledMagnitude = Math.scalb(magnitude, exponent);
        if (metric == Metric.MANHATTAN) {
            this.codeScale = 0f;
            this.code = null;
        } else {
            this.codeScale = Codes.scale(values);
            this.code = Codes.encode(values, codeScale);
        }
    }

    /**
     * The query times 2 to the power of {@code exponent}, without its smallest components. No product with
     * a stored component is then below the smallest normal float32, where processors are slow (CR-012).
     */
    private static float[] scale(float[] values, double magnitude, int exponent) {
        double least = DROPPED * magnitude;
        double factor = Math.scalb(1.0, exponent);
        float[] scaled = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            scaled[i] = Math.abs(values[i]) < least ? 0f : (float) (values[i] * factor);
        }
        return scaled;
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

    /** What the kernels read under {@code dot} and {@code cosine}; the components themselves under the others. */
    float[] scaled() {
        return scaled;
    }

    /** The magnitude of the query, scaled like {@link #scaled}: the components it drops still count. */
    double scaledMagnitude() {
        return scaledMagnitude;
    }

    /** A power of two: a sum with {@link #scaled} times this is the sum with the query. */
    double scaleBack() {
        return scaleBack;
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
