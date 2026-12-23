package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * The kernels of DES-003 for 256-bit registers: 4 registers of 8 lanes. Register k holds
 * lanes k * 8 to k * 8 + 7. Terms are {@code mul} then {@code add}, never {@code fma}. The steps of the
 * tree that join whole registers run on registers, the rest on single lanes, so the bits equal
 * {@link PlainKernel} (ADR-014).
 *
 * <p>Components after the last group of 32 are loaded with a mask, so the lanes past them add
 * +0.0. A lane starts at +0.0 and can never become −0.0, so adding +0.0 leaves its bits as the
 * plain version's. Generated for CR-008.
 */
final class Kernel256 implements Kernel {

    private static final VectorSpecies<Float> S = FloatVector.SPECIES_256;

    @Override
    public String name() {
        return "256";
    }

    @Override
    public float dot(float[] q, MemorySegment segment, long offset, int n) {
        FloatVector r0 = FloatVector.zero(S), r1 = r0, r2 = r0, r3 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.mul(vb));
            va = FloatVector.fromArray(S, q, i + 8);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 8), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.mul(vb));
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r2 = r2.add(va.mul(vb));
            va = FloatVector.fromArray(S, q, i + 24);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 24), ByteOrder.LITTLE_ENDIAN);
            r3 = r3.add(va.mul(vb));
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.mul(vb));
            }
            if (rest > 8) {
                VectorMask<Float> m = S.indexInRange(8, rest);
                va = FloatVector.fromArray(S, q, full + 8, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 8), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.mul(vb));
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r2 = r2.add(va.mul(vb));
            }
            if (rest > 24) {
                VectorMask<Float> m = S.indexInRange(24, rest);
                va = FloatVector.fromArray(S, q, full + 24, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 24), ByteOrder.LITTLE_ENDIAN, m);
                r3 = r3.add(va.mul(vb));
            }
        }
        r0 = r0.add(r2);
        r1 = r1.add(r3);
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7);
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
        FloatVector r0 = FloatVector.zero(S), r1 = r0, r2 = r0, r3 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.sub(vb).mul(va.sub(vb)));
            va = FloatVector.fromArray(S, q, i + 8);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 8), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.sub(vb).mul(va.sub(vb)));
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r2 = r2.add(va.sub(vb).mul(va.sub(vb)));
            va = FloatVector.fromArray(S, q, i + 24);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 24), ByteOrder.LITTLE_ENDIAN);
            r3 = r3.add(va.sub(vb).mul(va.sub(vb)));
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.sub(vb).mul(va.sub(vb)));
            }
            if (rest > 8) {
                VectorMask<Float> m = S.indexInRange(8, rest);
                va = FloatVector.fromArray(S, q, full + 8, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 8), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.sub(vb).mul(va.sub(vb)));
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r2 = r2.add(va.sub(vb).mul(va.sub(vb)));
            }
            if (rest > 24) {
                VectorMask<Float> m = S.indexInRange(24, rest);
                va = FloatVector.fromArray(S, q, full + 24, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 24), ByteOrder.LITTLE_ENDIAN, m);
                r3 = r3.add(va.sub(vb).mul(va.sub(vb)));
            }
        }
        r0 = r0.add(r2);
        r1 = r1.add(r3);
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7);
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
        FloatVector r0 = FloatVector.zero(S), r1 = r0, r2 = r0, r3 = r0;
        FloatVector va;
        FloatVector vb;
        int full = n & ~31;
        for (int i = 0; i < full; i += 32) {
            va = FloatVector.fromArray(S, q, i + 0);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 0), ByteOrder.LITTLE_ENDIAN);
            r0 = r0.add(va.sub(vb).abs());
            va = FloatVector.fromArray(S, q, i + 8);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 8), ByteOrder.LITTLE_ENDIAN);
            r1 = r1.add(va.sub(vb).abs());
            va = FloatVector.fromArray(S, q, i + 16);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 16), ByteOrder.LITTLE_ENDIAN);
            r2 = r2.add(va.sub(vb).abs());
            va = FloatVector.fromArray(S, q, i + 24);
            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + 24), ByteOrder.LITTLE_ENDIAN);
            r3 = r3.add(va.sub(vb).abs());
        }
        int rest = n - full;
        if (rest > 0) {
            if (rest > 0) {
                VectorMask<Float> m = S.indexInRange(0, rest);
                va = FloatVector.fromArray(S, q, full + 0, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 0), ByteOrder.LITTLE_ENDIAN, m);
                r0 = r0.add(va.sub(vb).abs());
            }
            if (rest > 8) {
                VectorMask<Float> m = S.indexInRange(8, rest);
                va = FloatVector.fromArray(S, q, full + 8, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 8), ByteOrder.LITTLE_ENDIAN, m);
                r1 = r1.add(va.sub(vb).abs());
            }
            if (rest > 16) {
                VectorMask<Float> m = S.indexInRange(16, rest);
                va = FloatVector.fromArray(S, q, full + 16, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 16), ByteOrder.LITTLE_ENDIAN, m);
                r2 = r2.add(va.sub(vb).abs());
            }
            if (rest > 24) {
                VectorMask<Float> m = S.indexInRange(24, rest);
                va = FloatVector.fromArray(S, q, full + 24, m);
                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + 24), ByteOrder.LITTLE_ENDIAN, m);
                r3 = r3.add(va.sub(vb).abs());
            }
        }
        r0 = r0.add(r2);
        r1 = r1.add(r3);
        r0 = r0.add(r1);
        float l0 = r0.lane(0); float l1 = r0.lane(1); float l2 = r0.lane(2); float l3 = r0.lane(3); float l4 = r0.lane(4); float l5 = r0.lane(5); float l6 = r0.lane(6); float l7 = r0.lane(7);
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
