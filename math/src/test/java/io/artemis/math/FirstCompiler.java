package io.artemis.math;

import java.lang.foreign.MemorySegment;
import java.util.Random;

/**
 * Calls every kernel 1,000 times, at 799 dimensions and then at 768, for TST-003 U-19. The order
 * matters: a kernel that has not met a rest after the last group of 32 when it is compiled can hide
 * that the compiler gives up on it.
 */
final class FirstCompiler {

    static final int CALLS = 1_000;

    private static double sink;

    private FirstCompiler() {
    }

    public static void main(String[] args) {
        Random random = new Random(19);
        for (int n : new int[]{799, 768}) {
            float[] q = TestData.vector(0, n, random);
            MemorySegment row = TestData.segment(TestData.vector(0, n, random));
            byte[] code = new byte[n];
            random.nextBytes(code);
            MemorySegment codeRow = MemorySegment.ofArray(code.clone());
            for (Kernel kernel : TestData.widths()) {
                for (int i = 0; i < CALLS; i++) {
                    sink += kernel.dot(q, row, 0, n) + kernel.squaredL2(q, row, 0, n) + kernel.manhattan(q, row, 0, n);
                }
            }
            for (int i = 0; i < CALLS; i++) {
                sink += PlainKernel.dot(q, row, 0, n) + PlainKernel.squaredL2(q, row, 0, n)
                        + PlainKernel.manhattan(q, row, 0, n);
                sink += DoubleKernel.dot(q, row, 0, n) + DoubleKernel.squaredL2(q, row, 0, n)
                        + DoubleKernel.manhattan(q, row, 0, n);
                sink += Codes.dot(code, codeRow, 0) + Codes.manhattan(code, codeRow, 0);
            }
        }
        System.out.println("done " + sink);
    }
}
