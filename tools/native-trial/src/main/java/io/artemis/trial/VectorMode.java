package io.artemis.trial;

import java.util.Arrays;
import java.util.Random;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;

/**
 * The fixed shape of ADR-014 and DES-003, as in {@code tools/math-trial}: component i adds to lane i mod 32, then the
 * lanes are added as a fixed tree. Every register width must give the bits of the plain version.
 */
final class VectorMode {

    private VectorMode() {
    }

    static boolean run() {
        System.out.println("preferred width: " + FloatVector.SPECIES_PREFERRED.vectorBitSize() + " bits");
        long differ = bits();
        speed();
        return differ == 0;
    }

    static float reduce(float[] s) {
        for (int w = 16; w >= 1; w >>= 1) {
            for (int j = 0; j < w; j++) {
                s[j] += s[j + w];
            }
        }
        return s[0];
    }

    static float plain(float[] a, int x, float[] b, int y, int dim) {
        float[] s = new float[32];
        for (int i = 0; i < dim; i++) {
            s[i & 31] += a[x + i] * b[y + i];
        }
        return reduce(s);
    }

    static float vector(VectorSpecies<Float> sp, float[] a, int x, float[] b, int y, int dim) {
        int width = sp.length();
        int count = 32 / width;
        FloatVector[] acc = new FloatVector[count];
        Arrays.fill(acc, FloatVector.zero(sp));
        int full = dim & ~31;
        for (int i = 0; i < full; i += 32) {
            for (int k = 0; k < count; k++) {
                int o = i + k * width;
                acc[k] = acc[k].add(FloatVector.fromArray(sp, a, x + o).mul(FloatVector.fromArray(sp, b, y + o)));
            }
        }
        float[] s = new float[32];
        for (int k = 0; k < count; k++) {
            acc[k].intoArray(s, k * width);
        }
        for (int i = full; i < dim; i++) {
            s[i & 31] += a[x + i] * b[y + i];
        }
        return reduce(s);
    }

    private static final VectorSpecies<Float> S8 = FloatVector.SPECIES_256;

    /** The version written for 256-bit registers, which is the one measured for speed. */
    static float dot256(float[] a, int x, float[] b, int y, int dim, float[] s) {
        FloatVector s0 = FloatVector.zero(S8);
        FloatVector s1 = s0;
        FloatVector s2 = s0;
        FloatVector s3 = s0;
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

    @SuppressWarnings("unchecked")
    private static long bits() {
        Random r = new Random(1);
        int[] dims = {1, 7, 31, 32, 33, 100, 768, 1000, 4095, 4096};
        VectorSpecies<Float>[] widths = new VectorSpecies[] {
            FloatVector.SPECIES_128, FloatVector.SPECIES_256, FloatVector.SPECIES_512};
        long compared = 0;
        long differ = 0;
        float[] tmp = new float[32];
        for (int dim : dims) {
            float[] a = new float[dim];
            float[] b = new float[dim];
            for (int t = 0; t < 300; t++) {
                for (int i = 0; i < dim; i++) {
                    a[i] = (float) (r.nextGaussian() * Math.pow(10, r.nextInt(7) - 3));
                    b[i] = (float) (r.nextGaussian() * Math.pow(10, r.nextInt(7) - 3));
                }
                int p = Float.floatToRawIntBits(plain(a, 0, b, 0, dim));
                for (VectorSpecies<Float> sp : widths) {
                    if (Float.floatToRawIntBits(vector(sp, a, 0, b, 0, dim)) != p) {
                        differ++;
                    }
                }
                if (Float.floatToRawIntBits(dot256(a, 0, b, 0, dim, tmp)) != p) {
                    differ++;
                }
                compared++;
            }
        }
        System.out.printf("bits: %,d pairs over %d dimensions, against 128, 256 and 512 bits and the 256-bit version:"
                + " %d differ%n", compared, dims.length, differ);
        return differ;
    }

    private static void speed() {
        int dim = 768;
        Random r = new Random(3);
        float[] tmp = new float[32];
        for (int rows : new int[] {64, 100_000}) {
            float[] data = new float[rows * dim];
            for (int i = 0; i < data.length; i++) {
                data[i] = (float) r.nextGaussian();
            }
            float[] q = new float[dim];
            for (int i = 0; i < dim; i++) {
                q[i] = (float) r.nextGaussian();
            }
            String where = rows == 64 ? "64 rows in cache" : "100,000 rows from memory";
            long count = Math.max(2_000_000L, rows * 10L);
            double vec = NativeTrial.timeNs(count, i -> (long) dot256(q, 0, data, (int) (i % rows) * dim, dim, tmp));
            double pl = NativeTrial.timeNs(count / 4, i -> (long) plain(q, 0, data, (int) (i % rows) * dim, dim));
            System.out.printf("speed, %s: Vector API 256 bits %.1f ns, plain %.1f ns%n", where, vec, pl);
        }
    }
}
