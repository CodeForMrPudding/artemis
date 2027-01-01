package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

import com.sun.management.HotSpotDiagnosticMXBean;
import io.artemis.observability.Meters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Scores of DES-003, with the kernel chosen at start.
 *
 * <p>At start it takes the widest register the processor offers, among 512, 256 and 128 bits,
 * or the plain version without the Vector API. It runs the chosen kernel and the plain one on the
 * known answers: a chosen kernel that differs is replaced by the plain one, and a plain one that
 * differs stops the node with {@link DistanceCheckFailedException}. The check runs again when the
 * caller calls {@link #checkIfDue}, every 10 minutes, once the code is compiled.
 *
 * <p>Scores are float64. A float32 sum that overflows, or under {@code l2} would be below 2⁻¹⁰⁰, is
 * computed in float64 instead. Every method is safe from several threads, and a
 * comparison allocates nothing. {@code math} starts no thread and keeps no state but its kernel.
 */
public final class Kernels {

    /** A sum of squares below this is computed in float64 (DES-003). */
    static final double SMALL = 0x1p-100;

    /** How often {@link #checkIfDue} repeats the check of known answers (DES-003). */
    static final long CHECK_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(10);

    private static final Logger LOG = LoggerFactory.getLogger(Kernels.class);

    private final Kernel plain;
    private final KnownAnswers answers;
    private final LongAdder fallbacks = new LongAdder();
    private volatile Kernel chosen;
    private long lastCheckNanos;

    private Kernels(Kernel chosen, Kernel plain, KnownAnswers answers, long nowNanos) {
        this.chosen = chosen;
        this.plain = plain;
        this.answers = answers;
        this.lastCheckNanos = nowNanos;
    }

    /**
     * Chooses the kernel for this processor and checks it against the known answers.
     *
     * @param nowNanos the caller's clock, {@code System.nanoTime()}, for {@link #checkIfDue}
     * @throws DistanceCheckFailedException when the plain version gives wrong results
     */
    public static Kernels start(long nowNanos) {
        boolean vectorApi = ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent();
        int bits = vectorApi ? VectorSupport.preferredBits() : 0;
        if (!fusesMultiplyAndAdd()) {
            LOG.warn("This processor has no fused multiply-add: l2 searches are hundreds of times slower");
        }
        return start(vectorApi, bits, null, Kernel.PLAIN, KnownAnswers.load(), nowNanos);
    }

    /** Whether the virtual machine has the instruction that {@code l2} needs to be fast; true when it does not say. */
    private static boolean fusesMultiplyAndAdd() {
        try {
            HotSpotDiagnosticMXBean machine = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            return machine == null || !"false".equals(machine.getVMOption("UseFMA").getValue());
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    /**
     * Chooses as {@link #start(long)} does, with everything given: whether the Vector API is
     * there, the width of the registers, and the kernels. {@code override}, when not null, is
     * taken instead of the kernel for the width; tests use it to make a kernel differ.
     */
    static Kernels start(boolean vectorApi, int preferredBits, Kernel override, Kernel plain, KnownAnswers answers,
            long nowNanos) {
        Kernel candidate;
        if (!vectorApi) {
            LOG.warn("The Vector API is missing (--add-modules jdk.incubator.vector): distances use the plain version");
            candidate = plain;
        } else if (override != null) {
            candidate = override;
        } else {
            candidate = forWidth(preferredBits, plain);
        }
        Kernels kernels = new Kernels(candidate, plain, answers, nowNanos);
        kernels.verify();
        LOG.info("Distance kernel: {}", kernels.kernelName());
        return kernels;
    }

    /** The kernel for registers of {@code bits}: 512, 256 or 128 bits, or the plain one below 128. */
    static Kernel forWidth(int bits, Kernel plain) {
        String name;
        if (bits >= 512) {
            name = "io.artemis.math.Kernel512";
        } else if (bits >= 256) {
            name = "io.artemis.math.Kernel256";
        } else if (bits >= 128) {
            name = "io.artemis.math.Kernel128";
        } else {
            return plain;
        }
        try {
            // Loaded by name, so that `math` loads on a virtual machine without the Vector API.
            return (Kernel) Class.forName(name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.error("The {}-bit distance kernel cannot be loaded: distances use the plain version", bits);
            return plain;
        }
    }

    /**
     * Repeats the check of known answers when 10 minutes have passed since the last one. The
     * node calls it from its own scheduler; {@code math} starts no thread.
     *
     * @param nowNanos the caller's clock, the same as given to {@link #start(long)}
     * @throws DistanceCheckFailedException when the plain version gives wrong results
     */
    public synchronized void checkIfDue(long nowNanos) {
        if (nowNanos - lastCheckNanos >= CHECK_INTERVAL_NANOS) {
            lastCheckNanos = nowNanos;
            verify();
        }
    }

    private void verify() {
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            if (!answers.matches(plain, p)) {
                throw new DistanceCheckFailedException("the plain version differs from known answer " + p
                        + " (" + KnownAnswers.metricOf(p).wireName() + ")");
            }
        }
        Kernel current = chosen;
        if (current != plain) {
            for (int p = 0; p < KnownAnswers.PAIRS; p++) {
                boolean matches;
                try {
                    matches = answers.matches(current, p);
                } catch (RuntimeException | LinkageError e) {
                    // A kernel the processor or the runtime cannot run counts as one that differs.
                    matches = false;
                }
                if (!matches) {
                    LOG.error("The {}-bit distance kernel differs from known answer {}: distances use the plain version",
                            current.name(), p);
                    chosen = plain;
                    return;
                }
            }
        }
    }

    /** The kernel in use: "512", "256", "128" or "plain"; for {@code artemis_math_kernel} (DES-011). */
    public String kernelName() {
        return chosen.name();
    }

    /** How many scores were computed in float64 instead of float32; for {@code artemis_math_fallbacks_total} (DES-011). */
    public long fallbacks() {
        return fallbacks.sum();
    }

    /**
     * Shows the kernel in use and the fallbacks in the metrics (DES-011); called once, at start. The
     * metrics follow a later switch to the plain version.
     *
     * @throws IllegalStateException when kernels are published in {@code meters} already
     */
    public void publish(Meters meters) {
        Objects.requireNonNull(meters, "meters");
        for (String width : new String[] {"512", "256", "128", "plain"}) {
            meters.gauge("artemis_math_kernel", () -> width.equals(kernelName()) ? 1 : 0, "width", width);
        }
        meters.counterFrom("artemis_math_fallbacks_total", this::fallbacks);
    }

    /**
     * The score of the stored vector at {@code offset} of {@code segment}, whose magnitude is
     * {@code storedMagnitude}, against {@code query} (DES-003). Higher is better for
     * {@code cosine} and {@code dot}, lower for {@code l2} and {@code manhattan}.
     *
     * @throws IllegalArgumentException when the stored magnitude is 0 under {@code cosine}
     * @throws IndexOutOfBoundsException when the vector lies outside the segment
     */
    public double score(PreparedQuery query, MemorySegment segment, long offset, double storedMagnitude) {
        Kernel kernel = chosen;
        float[] q = query.values();
        int n = q.length;
        switch (query.metric()) {
            case DOT -> {
                float sum = kernel.dot(query.scaled(), segment, offset, n);
                return Float.isFinite(sum) ? sum * query.scaleBack()
                        : fallBack(Metric.DOT, q, segment, offset, n);
            }
            case COSINE -> {
                if (storedMagnitude == 0.0) {
                    throw new IllegalArgumentException("stored vector has magnitude 0, which has no cosine");
                }
                float sum = kernel.dot(query.scaled(), segment, offset, n);
                // Scaling the sum back first gives the same bits, since the scale is a power of two, and
                // takes about 4 ns more (CR-012).
                double cosine = Float.isFinite(sum) ? sum / (query.scaledMagnitude() * storedMagnitude)
                        : fallBack(Metric.DOT, q, segment, offset, n) / (query.magnitude() * storedMagnitude);
                return Math.max(-1.0, Math.min(1.0, cosine));
            }
            case L2 -> {
                double most = query.magnitude() + storedMagnitude;
                if (most * most < SMALL) { // The sum cannot reach the limit, so float32 would be thrown away.
                    return Math.sqrt(fallBack(Metric.L2, q, segment, offset, n));
                }
                double squares = kernel.squaredL2(q, segment, offset, n) - Kernel.L2_STARTS;
                if (!Double.isFinite(squares) || squares < SMALL) {
                    squares = fallBack(Metric.L2, q, segment, offset, n);
                }
                return Math.sqrt(squares);
            }
            case MANHATTAN -> {
                float sum = kernel.manhattan(q, segment, offset, n);
                if (!Float.isFinite(sum)) {
                    return fallBack(Metric.MANHATTAN, q, segment, offset, n);
                }
                return sum;
            }
            default -> throw new IllegalStateException("unknown metric " + query.metric());
        }
    }

    private double fallBack(Metric metric, float[] q, MemorySegment segment, long offset, int n) {
        fallbacks.increment();
        return switch (metric) {
            case DOT, COSINE -> DoubleKernel.dot(q, segment, offset, n);
            case L2 -> DoubleKernel.squaredL2(q, segment, offset, n);
            case MANHATTAN -> DoubleKernel.manhattan(q, segment, offset, n);
        };
    }

    /**
     * Scores many rows of one segment: row i lies at {@code offsets[i]} with magnitude
     * {@code magnitudes[i]}, and its score goes into {@code results[i]}. Allocates nothing.
     *
     * @throws IllegalArgumentException when the three arrays differ in length
     */
    public void scoreRows(PreparedQuery query, MemorySegment segment, long[] offsets, double[] magnitudes,
            double[] results) {
        Objects.requireNonNull(results, "results");
        if (offsets.length != magnitudes.length || offsets.length != results.length) {
            throw new IllegalArgumentException("offsets, magnitudes and results have " + offsets.length + ", "
                    + magnitudes.length + " and " + results.length + " entries");
        }
        for (int i = 0; i < offsets.length; i++) {
            results[i] = score(query, segment, offsets[i], magnitudes[i]);
        }
    }

    /** Replaces the chosen kernel; for tests of a switch under load (TST-003 U-15b). */
    void replaceChosen(Kernel kernel) {
        chosen = kernel;
    }
}
