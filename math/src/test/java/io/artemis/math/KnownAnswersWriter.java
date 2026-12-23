package io.artemis.math;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes {@code known-answers.txt}: for each pair of {@link KnownAnswers#pair}, the bits of the
 * float32 sum that the plain version gives (DES-003). Run it after changing the pairs, with
 * {@code gradlew :math:writeKnownAnswers}; TST-003 U-18 then checks that the file and the plain
 * version agree. Traces to CR-008.
 */
public final class KnownAnswersWriter {

    private KnownAnswersWriter() {
    }

    static String contents() {
        StringBuilder out = new StringBuilder();
        out.append("# Known answers of DES-003 (CR-008): for each of the 64 pairs of KnownAnswers.pair,\n");
        out.append("# its metric and the bits of the float32 sum that the plain version gives.\n");
        out.append("# Written by KnownAnswersWriter (gradlew :math:writeKnownAnswers); TST-003 U-18 checks it.\n");
        KnownAnswers answers = KnownAnswers.withExpected(new int[KnownAnswers.PAIRS]);
        for (int p = 0; p < KnownAnswers.PAIRS; p++) {
            float f = answers.compute(Kernel.PLAIN, p);
            out.append(p).append(' ').append(KnownAnswers.metricOf(p).wireName()).append(' ')
                    .append(String.format("%08x", Float.floatToRawIntBits(f))).append('\n');
        }
        return out.toString();
    }

    public static void main(String[] args) throws IOException {
        Path target = Path.of(args[0]);
        Files.writeString(target, contents(), StandardCharsets.US_ASCII);
        System.out.println("wrote " + target);
    }
}
