package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** That Java's compilers turn the kernels into fast code, whatever ran before (CR-011). */
class KernelCompilationTest {

    @Test
    void theFirstCompilerCompilesEveryKernel() throws Exception {
        // TST-003 U-19, REQ-021 AC2
        List<String> lines = FreshJvm.run(
                List.of("-XX:TieredStopAtLevel=3", "-Xbatch", "-XX:+PrintCompilation"), FirstCompiler.class);
        List<String> skipped = lines.stream()
                .filter(l -> l.contains("io.artemis.math.") && l.contains("COMPILE SKIPPED")).toList();
        assertEquals(List.of(), skipped, "methods the first compiler gave up on");
        List<String> called = new ArrayList<>(List.of("Codes::dot", "Codes::manhattan"));
        for (String type : new String[]{"Kernel512", "Kernel256", "Kernel128", "PlainKernel", "DoubleKernel"}) {
            called.addAll(List.of(type + "::dot", type + "::squaredL2", type + "::manhattan"));
        }
        for (String method : called) {
            Pattern compiled = Pattern.compile(".* io\\.artemis\\.math\\." + Pattern.quote(method) + " \\(\\d+ bytes\\)");
            assertTrue(lines.stream().anyMatch(l -> compiled.matcher(l.stripTrailing()).matches()),
                    method + " is not on the list of compiled methods");
        }
    }

    @Test
    void aComparisonAllocatesNothingAfterAMixedLoad() throws Exception {
        // TST-003 U-20, REQ-021 AC2
        List<String> kernels = new ArrayList<>(List.of("plain"));
        for (int bits : new int[]{128, 256, 512}) {
            if (VectorSupport.preferredBits() >= bits) {
                kernels.add(Integer.toString(bits));
            }
        }
        List<String> allocating = new ArrayList<>();
        for (String kernel : kernels) {
            List<String> results = FreshJvm.run(List.of(), MixedLoad.class, kernel, "bytes", "768", "799").stream()
                    .filter(l -> l.startsWith("result ")).toList();
            // Each metric with normal and tiny components, and manhattan with huge ones, at both dimensions.
            assertEquals((Metric.values().length * 2 + 1) * 2, results.size(), kernel);
            results.stream().filter(l -> !l.endsWith(" 0")).forEach(l -> allocating.add(kernel + ": " + l));
        }
        assertEquals(List.of(), allocating, "bytes for each comparison");
    }
}
