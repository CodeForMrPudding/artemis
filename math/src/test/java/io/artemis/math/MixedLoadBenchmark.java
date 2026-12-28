package io.artemis.math;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The time of a comparison after a mixed load, in a virtual machine for each dimension (DES-003, CR-011). */
@Tag("performance")
class MixedLoadBenchmark {

    @Test
    void aFullVectorInCacheAfterAMixedLoad() throws Exception {
        // TST-003 P-4, REQ-021 AC2
        List<String> over = new ArrayList<>();
        for (int bits : new int[]{256, 128, 512}) {
            if (VectorSupport.preferredBits() < bits) {
                continue;
            }
            for (int dimension : new int[]{768, 799}) {
                long budget = dimension == 768 ? 120 : 200;
                List<String> results = FreshJvm.run(List.of(), MixedLoad.class, Integer.toString(bits), "time",
                        Integer.toString(dimension)).stream().filter(l -> l.startsWith("result ")).toList();
                assertEquals(Metric.values().length, results.size());
                for (String result : results) {
                    String[] parts = result.split(" ");
                    String line = "P-4 after a mixed load, " + bits + " bits, " + dimension + " dimensions, " + parts[1]
                            + ": " + parts[4] + " ns at p95, the median of rounds "
                            + String.join(" ", List.of(parts).subList(5, parts.length)) + ", " + (bits == 256 ? "budget " + budget + " ns" : "no budget");
                    System.out.println(line);
                    if (bits == 256 && Long.parseLong(parts[4]) > budget) {
                        over.add(line);
                    }
                }
            }
        }
        assertEquals(List.of(), over);
    }
}
