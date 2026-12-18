import java.util.Arrays;
import java.util.Random;
import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * A trial of the distance kernels of DES-003 (CR-002). It is not the code of Artemis.
 *
 * <p>It checks three things. Every vector width gives the same bits as the plain version in 32 lanes (ADR-014). The
 * error against a double-precision reference stays under the bound DES-003 derives, and under the 1e-5 of REQ-005 AC5.
 * It also measures the time of one comparison on one thread.
 *
 * <p>Run one at a time: {@code java -Xmx2g --add-modules jdk.incubator.vector tools/math-trial/MathTrial.java
 * <bits|error|speed>}. The kernels here read Java arrays; Artemis reads off-heap memory (ADR-004).
 */
public final class MathTrial {

    static final int DOT = 0, L2 = 1, L1 = 2;
    static final String[] NAMES = {"dot", "l2", "manhattan"};

    // ---- The plain version: component i goes to lane i mod 32, then the lanes are added as a fixed tree.

    static float reduce(float[] s) {
        for (int w = 16; w >= 1; w >>= 1) {
            for (int j = 0; j < w; j++) {
                s[j] += s[j + w];
            }
        }
        return s[0];
    }

    static float term(int kind, float a, float b) {
        switch (kind) {
            case DOT: return a * b;
            case L2: { float d = a - b; return d * d; }
            default: return Math.abs(a - b);
        }
    }

    static float plain(int kind, float[] a, int x, float[] b, int y, int dim) {
        float[] s = new float[32];
        for (int i = 0; i < dim; i++) {
            s[i & 31] += term(kind, a[x + i], b[y + i]);
        }
        return reduce(s);
    }

    // ---- The Vector API in any width: 32 / width accumulators, stored as the 32 lanes, then the same tree.

    static FloatVector vterm(int kind, FloatVector a, FloatVector b) {
        switch (kind) {
            case DOT: return a.mul(b);
            case L2: { FloatVector d = a.sub(b); return d.mul(d); }
            default: return a.sub(b).abs();
        }
    }

    static float vector(VectorSpecies<Float> sp, int kind, float[] a, int x, float[] b, int y, int dim) {
        int width = sp.length(), count = 32 / width;
        FloatVector[] acc = new FloatVector[count];
        Arrays.fill(acc, FloatVector.zero(sp));
        int full = dim & ~31;
        for (int i = 0; i < full; i += 32) {
            for (int k = 0; k < count; k++) {
                int o = i + k * width;
                acc[k] = acc[k].add(vterm(kind, FloatVector.fromArray(sp, a, x + o), FloatVector.fromArray(sp, b, y + o)));
            }
        }
        float[] s = new float[32];
        for (int k = 0; k < count; k++) {
            acc[k].intoArray(s, k * width);
        }
        for (int i = full; i < dim; i++) {
            s[i & 31] += term(kind, a[x + i], b[y + i]);
        }
        return reduce(s);
    }

    // ---- A version written for 256-bit registers, as Artemis would have one for each width, for the speed test.
    // The first two steps of the tree are done on whole registers: lanes j and j + 16, then j and j + 8.

    static final VectorSpecies<Float> S8 = FloatVector.SPECIES_256;

    static float dot256(float[] a, int x, float[] b, int y, int dim, float[] s) {
        FloatVector s0 = FloatVector.zero(S8), s1 = s0, s2 = s0, s3 = s0;
        int full = dim & ~31;
        for (int i = 0; i < full; i += 32) {
            s0 = s0.add(FloatVector.fromArray(S8, a, x + i).mul(FloatVector.fromArray(S8, b, y + i)));
            s1 = s1.add(FloatVector.fromArray(S8, a, x + i + 8).mul(FloatVector.fromArray(S8, b, y + i + 8)));
            s2 = s2.add(FloatVector.fromArray(S8, a, x + i + 16).mul(FloatVector.fromArray(S8, b, y + i + 16)));
            s3 = s3.add(FloatVector.fromArray(S8, a, x + i + 24).mul(FloatVector.fromArray(S8, b, y + i + 24)));
        }
        if (full == dim) {
            s0.add(s2).add(s1.add(s3)).intoArray(s, 0);
            for (int w = 4; w >= 1; w >>= 1) {
                for (int j = 0; j < w; j++) {
                    s[j] += s[j + w];
                }
            }
            return s[0];
        }
        s0.intoArray(s, 0);
        s1.intoArray(s, 8);
        s2.intoArray(s, 16);
        s3.intoArray(s, 24);
        for (int i = full; i < dim; i++) {
            s[i & 31] += a[x + i] * b[y + i];
        }
        return reduce(s);
    }

    // ---- The fallback in double precision, same shape.

    static double plainDouble(int kind, float[] a, int x, float[] b, int y, int dim) {
        double[] s = new double[32];
        for (int i = 0; i < dim; i++) {
            double p = a[x + i], q = b[y + i];
            s[i & 31] += kind == DOT ? p * q : kind == L2 ? (p - q) * (p - q) : Math.abs(p - q);
        }
        for (int w = 16; w >= 1; w >>= 1) {
            for (int j = 0; j < w; j++) {
                s[j] += s[j + w];
            }
        }
        return s[0];
    }

    // ---- Codes: one signed byte for each component; whole numbers, so any order gives the same result.

    static int codeDot(byte[] a, int x, byte[] b, int y, int dim) {
        IntVector s0 = IntVector.zero(IntVector.SPECIES_256), s1 = s0;
        for (int i = 0; i < dim; i += 16) {
            ShortVector p = ((ShortVector) ByteVector.fromArray(ByteVector.SPECIES_128, a, x + i).castShape(ShortVector.SPECIES_256, 0))
                    .mul((ShortVector) ByteVector.fromArray(ByteVector.SPECIES_128, b, y + i).castShape(ShortVector.SPECIES_256, 0));
            s0 = s0.add((IntVector) p.castShape(IntVector.SPECIES_256, 0));
            s1 = s1.add((IntVector) p.castShape(IntVector.SPECIES_256, 1));
        }
        return s0.add(s1).reduceLanes(VectorOperators.ADD);
    }

    // ---- Reference and data.

    /** Products of float32 numbers are exact in float64; the sum in order is the reference REQ-005 AC5 names. */
    static double reference(int kind, float[] a, int x, float[] b, int y, int dim) {
        double s = 0;
        for (int i = 0; i < dim; i++) {
            double p = a[x + i], q = b[y + i];
            s += kind == DOT ? p * q : kind == L2 ? (p - q) * (p - q) : Math.abs(p - q);
        }
        return s;
    }

    static double magnitude(float[] a, int x, int dim) {
        double s = 0;
        for (int i = 0; i < dim; i++) {
            s += (double) a[x + i] * a[x + i];
        }
        return Math.sqrt(s);
    }

    static final String[] KINDS = {"gaussian", "uniform 0..1", "nearly parallel", "exponents -20..20", "huge 1e30", "tiny 1e-30"};

    static void fill(float[] v, int at, int dim, int kind, Random r) {
        for (int i = 0; i < dim; i++) {
            float f;
            switch (kind) {
                case 0: f = (float) r.nextGaussian(); break;
                case 1: f = r.nextFloat(); break;
                case 2: f = 1f + r.nextFloat() * 1e-3f; break;
                case 3: f = (float) ((r.nextBoolean() ? 1 : -1) * Math.pow(10, r.nextInt(41) - 20) * (1 + r.nextDouble())); break;
                case 4: f = (float) (r.nextGaussian() * 1e30); break;
                default: f = (float) (r.nextGaussian() * 1e-30); break;
            }
            v[at + i] = f;
        }
    }

    // ---- Scores as DES-003 defines them, with the fallback.

    static final double SMALL = Math.scalb(1.0, -100);

    /** Returns {score, 1 if the fallback ran}. */
    static double[] score(int metric, float[] a, float[] b, int dim, double ma, double mb) {
        // metric: 0 dot, 1 l2, 2 manhattan, 3 cosine
        int kind = metric == 3 ? DOT : metric;
        float f = vector(S8, kind, a, 0, b, 0, dim);
        boolean fallback = !Float.isFinite(f)
                || ((metric == 0 || metric == 3) && ma * mb < SMALL)
                || (metric == 1 && f < SMALL);
        double s = fallback ? plainDouble(kind, a, 0, b, 0, dim) : f;
        switch (metric) {
            case 1: s = Math.sqrt(s); break;
            case 3: s = Math.max(-1, Math.min(1, s / (ma * mb))); break;
            default: break;
        }
        return new double[] {s, fallback ? 1 : 0};
    }

    static double gamma(int k) {
        double u = Math.scalb(1.0, -24);
        return k * u / (1 - k * u);
    }

    // ---- The three tests.

    public static void main(String[] args) {
        switch (args.length == 0 ? "" : args[0]) {
            case "bits": bits(); break;
            case "error": error(); break;
            case "speed": speed(); break;
            default: System.out.println("usage: MathTrial <bits|error|speed>");
        }
    }

    static void bits() {
        Random r = new Random(1);
        int[] dims = {1, 3, 7, 16, 31, 32, 33, 63, 100, 384, 768, 1000, 1536, 4095, 4096};
        VectorSpecies<Float>[] widths = new VectorSpecies[] {FloatVector.SPECIES_128, FloatVector.SPECIES_256, FloatVector.SPECIES_512};
        long pairs = 0, differ = 0;
        float[] tmp = new float[32];
        for (int dim : dims) {
            float[] a = new float[dim], b = new float[dim];
            for (int t = 0; t < 2_000; t++) {
                int kind = t % KINDS.length;
                fill(a, 0, dim, kind, r);
                fill(b, 0, dim, (kind + t / KINDS.length) % KINDS.length, r);
                for (int m = 0; m < 3; m++) {
                    int p = Float.floatToRawIntBits(plain(m, a, 0, b, 0, dim));
                    for (VectorSpecies<Float> sp : widths) {
                        if (Float.floatToRawIntBits(vector(sp, m, a, 0, b, 0, dim)) != p) differ++;
                    }
                    if (m == DOT && Float.floatToRawIntBits(dot256(a, 0, b, 0, dim, tmp)) != p) differ++;
                    pairs++;
                }
            }
        }
        System.out.printf("bits: %,d comparisons over %d dimensions, plain against 128, 256, 512 bits and the 256-bit version: %d differ%n",
                pairs, dims.length, differ);
        System.out.println("preferred width on this machine: " + FloatVector.SPECIES_PREFERRED.vectorBitSize() + " bits");
    }

    static void error() {
        Random r = new Random(2);
        String[] metrics = {"dot (to |a||b|)", "l2 (relative)", "manhattan (relative)", "cosine (absolute)"};
        for (int dim : new int[] {768, 4096}) {
            int m = (dim + 31) / 32;
            // Roundings each term can pass through: its own, m - 1 in its lane, 5 in the tree. In l2 the rounded
            // difference is squared, so it counts twice; the square root halves the error and rounds once in float64.
            double gDot = gamma(m + 5), gL1 = gamma(m + 5), gL2 = gamma(m + 7) / 2 + Math.scalb(1.0, -53);
            double[] bound = {gDot, gL2, gL1, gDot + Math.scalb(1.0, -52)};
            System.out.printf("dimension %d: bounds dot %.2e, l2 %.2e, manhattan %.2e, cosine %.2e%n", dim, bound[0], bound[1], bound[2], bound[3]);
            float[] a = new float[dim], b = new float[dim];
            for (int kind = 0; kind < KINDS.length; kind++) {
                double[] worst = new double[4];
                long fallbacks = 0;
                int n = dim == 4096 ? 3_000 : 10_000;
                for (int t = 0; t < n; t++) {
                    fill(a, 0, dim, kind, r);
                    fill(b, 0, dim, kind, r);
                    if (kind == 2 && t % 2 == 1) System.arraycopy(a, 0, b, 0, dim); // equal vectors: l2 is 0
                    double ma = magnitude(a, 0, dim), mb = magnitude(b, 0, dim);
                    for (int metric = 0; metric < 4; metric++) {
                        double[] got = score(metric, a, b, dim, ma, mb);
                        fallbacks += (long) got[1];
                        double ref = reference(metric == 3 ? DOT : metric, a, 0, b, 0, dim);
                        double err;
                        switch (metric) {
                            case 0: err = Math.abs(got[0] - ref) / (ma * mb); break;
                            case 1: ref = Math.sqrt(ref); err = ref == 0 ? Math.abs(got[0]) : Math.abs(got[0] - ref) / ref; break;
                            case 2: err = ref == 0 ? Math.abs(got[0]) : Math.abs(got[0] - ref) / ref; break;
                            default: err = Math.abs(got[0] - Math.max(-1, Math.min(1, ref / (ma * mb)))); break;
                        }
                        worst[metric] = Math.max(worst[metric], err);
                        if (err > bound[metric] || err > 1e-5) {
                            System.out.printf("  OVER: %s %s err %.3e%n", KINDS[kind], metrics[metric], err);
                        }
                    }
                }
                System.out.printf("  %-18s worst: dot %.2e, l2 %.2e, manhattan %.2e, cosine %.2e; fallbacks %,d of %,d%n",
                        KINDS[kind], worst[0], worst[1], worst[2], worst[3], fallbacks, 4L * n);
            }
        }
    }

    static volatile double sink;

    static void speed() {
        int dim = 768;
        Random r = new Random(3);
        float[] tmp = new float[32];
        for (int rows : new int[] {64, 300_000}) {
            float[] data = new float[rows * dim];
            for (int i = 0; i < data.length; i++) data[i] = (float) r.nextGaussian();
            byte[] codes = new byte[rows * dim];
            for (int i = 0; i < codes.length; i++) codes[i] = (byte) (r.nextInt(255) - 127);
            float[] q = new float[dim];
            fill(q, 0, dim, 0, r);
            byte[] qc = new byte[dim];
            for (int i = 0; i < dim; i++) qc[i] = (byte) (r.nextInt(255) - 127);
            String where = rows == 64 ? "64 rows, in cache" : "300,000 rows in order, from memory";
            for (int round = 0; round < 3; round++) {
                boolean print = round == 2;
                long total = Math.max(2_000_000L, rows * 6L);
                time(print, where, "plain, 32 lanes", total, i -> plain(DOT, q, 0, data, (int) (i % rows) * dim, dim));
                time(print, where, "Vector API, 256 bits", total, i -> dot256(q, 0, data, (int) (i % rows) * dim, dim, tmp));
                time(print, where, "Vector API, any width", total, i -> vector(FloatVector.SPECIES_PREFERRED, DOT, q, 0, data, (int) (i % rows) * dim, dim));
                time(print, where, "fallback, double", total / 4, i -> plainDouble(DOT, q, 0, data, (int) (i % rows) * dim, dim));
                time(print, where, "codes, whole numbers", total, i -> codeDot(qc, 0, codes, (int) (i % rows) * dim, dim));
            }
        }
    }

    interface Kernel { double run(long i); }

    static void time(boolean print, String where, String what, long count, Kernel k) {
        double s = 0;
        long start = System.nanoTime();
        for (long i = 0; i < count; i++) s += k.run(i);
        long ns = System.nanoTime() - start;
        sink = s;
        if (print) System.out.printf("speed: %-36s %-24s %6.1f ns%n", where, what, (double) ns / count);
    }
}
