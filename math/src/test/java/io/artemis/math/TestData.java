package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/** Vectors for the cases of TST-003: the six kinds of data of the trial (DES-003), and helpers. */
final class TestData {

    static final String[] KINDS = {"gaussian", "uniform 0..1", "nearly parallel", "exponents -20..20", "huge 1e30",
            "tiny 1e-30"};

    private TestData() {
    }

    static float[] vector(int kind, int n, Random random) {
        float[] v = new float[n];
        for (int i = 0; i < n; i++) {
            v[i] = switch (kind) {
                case 0 -> (float) random.nextGaussian();
                case 1 -> random.nextFloat();
                case 2 -> 1f + random.nextFloat() * 1e-3f;
                case 3 -> (float) ((random.nextBoolean() ? 1 : -1) * Math.pow(10, random.nextInt(41) - 20)
                        * (1 + random.nextDouble()));
                case 4 -> (float) (random.nextGaussian() * 1e30);
                default -> (float) (random.nextGaussian() * 1e-30);
            };
        }
        return v;
    }

    /** Two vectors, each with an exponent from −140 to 60, and in most of them components up to 2¹¹⁹ smaller (CR-012). */
    static float[][] extremePair(Random random, int n) {
        float[][] pair = new float[2][n];
        boolean mixed = random.nextInt(4) != 0;
        for (float[] v : pair) {
            double scale = Math.pow(2, random.nextInt(201) - 140);
            for (int i = 0; i < n; i++) {
                v[i] = (float) (random.nextGaussian() * scale * (mixed ? Math.pow(2, -random.nextInt(120)) : 1));
            }
        }
        return pair;
    }

    /** {@code values} as little-endian float32 in memory, as storage keeps them (ADR-004). */
    static MemorySegment segment(float[] values) {
        byte[] bytes = new byte[values.length * 4];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < values.length; i++) {
            buffer.putFloat(4 * i, values[i]);
        }
        return MemorySegment.ofArray(bytes);
    }

    /** The reference of REQ-005 AC5: products exact in float64, added in order. */
    static double reference(Metric metric, float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            double p = a[i];
            double q = b[i];
            sum += switch (metric) {
                case DOT, COSINE -> p * q;
                case L2 -> (p - q) * (p - q);
                case MANHATTAN -> Math.abs(p - q);
            };
        }
        return switch (metric) {
            case DOT, MANHATTAN -> sum;
            case L2 -> Math.sqrt(sum);
            case COSINE -> Math.max(-1, Math.min(1, sum / (Magnitude.of(a) * Magnitude.of(b))));
        };
    }

    static float compute(Kernel kernel, Metric metric, float[] a, float[] b) {
        MemorySegment stored = segment(b);
        return switch (metric) {
            case DOT, COSINE -> kernel.dot(a, stored, 0, a.length);
            case L2 -> kernel.squaredL2(a, stored, 0, a.length);
            case MANHATTAN -> kernel.manhattan(a, stored, 0, a.length);
        };
    }

    static Kernels kernelsWith(Kernel chosen) {
        return Kernels.start(true, 256, chosen, Kernel.PLAIN, KnownAnswers.load(), 0);
    }

    static Kernel[] widths() {
        return new Kernel[]{new Kernel512(), new Kernel256(), new Kernel128()};
    }

    /** The error of a score as REQ-005 AC5 measures it: relative, but absolute for cosine. */
    static double error(Metric metric, double score, float[] a, float[] b) {
        double reference = reference(metric, a, b);
        double distance = Math.abs(score - reference);
        double against = switch (metric) {
            case DOT -> Magnitude.of(a) * Magnitude.of(b);
            case COSINE -> 1;
            case L2, MANHATTAN -> reference;
        };
        return distance == 0 ? 0 : distance / against;
    }

    /** The bound of DES-003 for that error at {@code n} dimensions, with a little for the reference itself. */
    static double bound(Metric metric, int n) {
        int m = (n + 31) / 32;
        return 1e-12 + switch (metric) {
            case DOT, COSINE -> gamma(m + 5) + 0x1p-34;
            case L2 -> gamma(m + 7) * (1 + 0x1p-15) / 2;
            case MANHATTAN -> gamma(m + 5);
        };
    }

    /** γₖ of Higham for float32: k·u ÷ (1 − k·u), u = 2⁻²⁴ (DES-003, Error bound). */
    static double gamma(int k) {
        double u = 0x1p-24;
        return k * u / (1 - k * u);
    }
}
