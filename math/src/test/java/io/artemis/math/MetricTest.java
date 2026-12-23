package io.artemis.math;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MetricTest {

    @Test
    void parsesEachNameInAnyCase() {
        // TST-003 U-6, REQ-005 AC1
        for (Metric metric : Metric.values()) {
            String name = metric.wireName();
            assertEquals(Optional.of(metric), Metric.parse(name));
            assertEquals(Optional.of(metric), Metric.parse(name.toUpperCase()));
            assertEquals(Optional.of(metric), Metric.parse(Character.toUpperCase(name.charAt(0)) + name.substring(1)));
        }
        assertEquals(Optional.empty(), Metric.parse("hamming"));
        assertEquals(Optional.empty(), Metric.parse(""));
        assertEquals(Optional.empty(), Metric.parse(null));
    }
}
