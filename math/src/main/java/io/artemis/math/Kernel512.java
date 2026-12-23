package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * The kernels of DES-003 for 512-bit registers: 2 registers of 16 lanes. Register k holds
 * lanes k * 16 to k * 16 + 15. Terms are {@code mul} then {@code add}, never {@code fma}. The steps of the
 * tree that join whole registers run on registers, the rest on single lanes, so the bits equal
 * {@link PlainKernel} (ADR-014).
 *
 * <p>Components after the last group of 32 are loaded with a mask, so the lanes past them add
 * +0.0. A lane starts at +0.0 and can never become −0.0, so adding +0.0 leaves its bits as the
 * plain version's. Generated for CR-008.
 */
final class Kernel512 implements Kernel {

    private static final VectorSpecies<Float> S = FloatVector.SPECIES_512;

    @Override
    public String name() {
        return "512";
    }

    @Override
    public float dot(float[] q, MemorySegment segment, long offset, int n) {
        FloatVector r0 = FloatVector.zero(S), r1 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.mul(vb));
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.mul(vb));
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.mul(vb));
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.mul(vb));
            }
        }
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7); float l8 = r0.lane(8); float l9 = r0.lane(9); float l10 = r0.lane(10); float l11 = r0.lane(11); float l12 = r0.lane(12); float l13 = r0.lane(13); float l14 = r0.lane(14); float l15 = r0.lane(15);
        l0 += l8;
        l1 += l9;
        l2 += l10;
        l3 += l11;
        l4 += l12;
        l5 += l13;
        l6 += l14;
        l7 += l15;
        l0 += l4;
        l1 += l5;
        l2 += l6;
        l3 += l7;
        l0 += l2;
        l1 += l3;
        l0 += l1;
        return l0;
    }

    @Override
    public float squaredL2(float[] q, MemorySegment segment, long offset, int n) {
        FloatVector r0 = FloatVector.zero(S), r1 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.sub(vb).mul(va.sub(vb)));
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.sub(vb).mul(va.sub(vb)));
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.sub(vb).mul(va.sub(vb)));
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.sub(vb).mul(va.sub(vb)));
            }
        }
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7); float l8 = r0.lane(8); float l9 = r0.lane(9); float l10 = r0.lane(10); float l11 = r0.lane(11); float l12 = r0.lane(12); float l13 = r0.lane(13); float l14 = r0.lane(14); float l15 = r0.lane(15);
        l0 += l8;
        l1 += l9;
        l2 += l10;
        l3 += l11;
        l4 += l12;
        l5 += l13;
        l6 += l14;
        l7 += l15;
        l0 += l4;
        l1 += l5;
        l2 += l6;
        l3 += l7;
        l0 += l2;
        l1 += l3;
        l0 += l1;
        return l0;
    }

    @Override
    public float manhattan(float[] q, MemorySegment segment, long offset, int n) {
        FloatVector r0 = FloatVector.zero(S), r1 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.sub(vb).abs());
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.sub(vb).abs());
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.sub(vb).abs());
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.sub(vb).abs());
            }
        }
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7); float l8 = r0.lane(8); float l9 = r0.lane(9); float l10 = r0.lane(10); float l11 = r0.lane(11); float l12 = r0.lane(12); float l13 = r0.lane(13); float l14 = r0.lane(14); float l15 = r0.lane(15);
        l0 += l8;
        l1 += l9;
        l2 += l10;
        l3 += l11;
        l4 += l12;
        l5 += l13;
        l6 += l14;
        l7 += l15;
        l0 += l4;
        l1 += l5;
        l2 += l6;
        l3 += l7;
        l0 += l2;
        l1 += l3;
        l0 += l1;
        return l0;
    }

}
