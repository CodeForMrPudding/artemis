package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;

import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * The whole-number kernels of {@link Codes} on the Vector API: 16 bytes at a time, widened to
 * 16-bit products and added in 32-bit lanes. Whole numbers give the same result in any order, so
 * these need no fixed shape (DES-003). {@link Codes} uses them only when the Vector API is there.
 */
final class CodesVector {

    private static final VectorSpecies<Byte> B = ByteVector.SPECIES_128;
    private static final VectorSpecies<Short> S = ShortVector.SPECIES_256;
    private static final VectorSpecies<Integer> I = IntVector.SPECIES_256;

    private CodesVector() {
    }

    static int dot(byte[] q, MemorySegment codes, long offset) {
        int n = q.length;
        IntVector s0 = IntVector.zero(I);
        IntVector s1 = s0;
        int full = n & ~15;
        for (int i = 0; i < full; i += 16) {
            ShortVector a = (ShortVector) ByteVector.fromArray(B, q, i).castShape(S, 0);
            ShortVector b = (ShortVector) ByteVector.fromMemorySegment(B, codes, offset + i, ByteOrder.LITTLE_ENDIAN)
                    .castShape(S, 0);
            ShortVector p = a.mul(b);
            s0 = s0.add((IntVector) p.castShape(I, 0));
            s1 = s1.add((IntVector) p.castShape(I, 1));
        }
        int sum = s0.add(s1).reduceLanes(VectorOperators.ADD);
        for (int i = full; i < n; i++) {
            sum += q[i] * codes.get(java.lang.foreign.ValueLayout.JAVA_BYTE, offset + i);
        }
        return sum;
    }

    static int manhattan(byte[] q, MemorySegment codes, long offset) {
        int n = q.length;
        IntVector s0 = IntVector.zero(I);
        IntVector s1 = s0;
        int full = n & ~15;
        for (int i = 0; i < full; i += 16) {
            ShortVector a = (ShortVector) ByteVector.fromArray(B, q, i).castShape(S, 0);
            ShortVector b = (ShortVector) ByteVector.fromMemorySegment(B, codes, offset + i, ByteOrder.LITTLE_ENDIAN)
                    .castShape(S, 0);
            ShortVector d = a.sub(b).abs();
            s0 = s0.add((IntVector) d.castShape(I, 0));
            s1 = s1.add((IntVector) d.castShape(I, 1));
        }
        int sum = s0.add(s1).reduceLanes(VectorOperators.ADD);
        for (int i = full; i < n; i++) {
            sum += Math.abs(q[i] - codes.get(java.lang.foreign.ValueLayout.JAVA_BYTE, offset + i));
        }
        return sum;
    }
}
