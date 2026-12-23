package io.artemis.math;

import io.artemis.observability.Meters;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KernelsMetricsTest {

    private static List<String> lines(Meters meters, String metric) {
        return new String(meters.render(), StandardCharsets.UTF_8).lines().filter(l -> l.startsWith(metric)).toList();
    }

    // TST-003 I-2: the kernel in use, also after a switch, and the fallbacks.
    @Test
    void showsTheKernelInUseAndTheFallbacks() {
        try (Meters meters = new Meters()) {
            Kernels kernels = Kernels.start(0);
            kernels.publish(meters);
            assertEquals(4, lines(meters, "artemis_math_kernel{").size());
            assertInUse(meters, kernels.kernelName());
            assertEquals(List.of("artemis_math_fallbacks_total 0.0"), lines(meters, "artemis_math_fallbacks_total"));

            float[] huge = {1e30f, 2e30f, 3e30f};
            MemorySegment stored = TestData.segment(huge);
            PreparedQuery query = PreparedQuery.of(Metric.DOT, huge);
            for (int i = 0; i < 5; i++) {
                kernels.score(query, stored, 0, 1);
            }
            assertEquals(5, kernels.fallbacks());
            assertEquals(List.of("artemis_math_fallbacks_total 5.0"), lines(meters, "artemis_math_fallbacks_total"));

            kernels.replaceChosen(Kernel.PLAIN);
            assertInUse(meters, "plain");
            assertThrows(IllegalStateException.class, () -> kernels.publish(meters));
        }
    }

    private static void assertInUse(Meters meters, String width) {
        for (String line : lines(meters, "artemis_math_kernel{")) {
            assertEquals(line.contains("width=\"" + width + "\""), line.endsWith(" 1.0"), line);
        }
        assertTrue(lines(meters, "artemis_math_kernel{").stream().anyMatch(l -> l.endsWith(" 1.0")));
    }
}
