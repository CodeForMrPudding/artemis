package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs only in {@code testWithoutVectorApi}, on a virtual machine without
 * {@code --add-modules jdk.incubator.vector}: `math` must still load and score (DES-003).
 */
@Tag("no-vector-api")
class KernelsWithoutVectorApiTest {

    @Test
    void usesThePlainVersionAndWarns() {
        // TST-003 U-16
        assertFalse(ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent(),
                "this case must run without the Vector API");
        RecordingLogs.clear();
        Kernels kernels = Kernels.start(System.nanoTime());
        assertEquals("plain", kernels.kernelName());
        assertTrue(RecordingLogs.lines().stream().anyMatch(l -> l.level() == Level.WARN
                && l.message().startsWith("The Vector API is missing")));
        float[] a = {1f, 2f, 3f};
        assertEquals(14.0, kernels.score(PreparedQuery.of(Metric.DOT, a), TestData.segment(a), 0, Magnitude.of(a)));
    }

    @Test
    void codesUseThePlainLoops() {
        // TST-003 U-13
        byte[] q = {127, -127, 3};
        byte[] row = {127, 127, -2};
        assertEquals(127 * 127 - 127 * 127 - 6, Codes.dot(q, java.lang.foreign.MemorySegment.ofArray(row), 0));
        assertEquals(0 + 254 + 5, Codes.manhattan(q, java.lang.foreign.MemorySegment.ofArray(row), 0));
    }
}
