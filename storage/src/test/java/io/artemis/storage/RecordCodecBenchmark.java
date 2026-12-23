package io.artemis.storage;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The budgets of DES-013 (TST-013 P-1 to P-4), for records of 768 dimensions, a key of 20
 * bytes and 100 bytes of metadata: 3,224 bytes each. Run alone with
 * {@code gradlew :storage:performanceTest}; the normal build leaves it out.
 *
 * <p>A single call of {@code open} takes less time than the clock resolves, so each sample
 * times a batch of 100 calls and divides; p95 is taken over the samples. Bytes on the heap
 * come from the JDK's per-thread allocation counter, after the JIT has warmed up.
 */
@Tag("performance")
class RecordCodecBenchmark {

    private static final int RECORDS = 1_000;
    private static final int OPERATIONS = 1_000_000;
    private static final int BATCH = 100;

    private static VectorRecord[] records;
    private static VectorRecord[] plain;

    @BeforeAll
    static void makeRecords() {
        Random random = new Random(3224);
        records = new VectorRecord[RECORDS];
        plain = new VectorRecord[RECORDS];
        for (int r = 0; r < RECORDS; r++) {
            float[] components = new float[768];
            for (int i = 0; i < components.length; i++) {
                components[i] = (float) random.nextGaussian();
            }
            byte[] key = new byte[20];
            random.nextBytes(key);
            Map<String, String> metadata = new LinkedHashMap<>();
            for (int f = 0; f < 4; f++) {
                metadata.put("name" + f, "value-" + String.format("%010d", random.nextInt(1_000_000_000)));
            }
            records[r] = new VectorRecord(Key.of(key), Vector.of(components), metadata);
            plain[r] = new VectorRecord(Key.of(key), Vector.of(components));
        }
        assertEquals(3_224, RecordCodec.sizeOf(records[0]), "the record of DES-013's budgets");
    }

    @Test
    void encodePutWithinTwoMicrosecondsAtP95() {
        // TST-013 P-1, REQ-021 AC3
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment target = arena.allocate(4_096, 8);
            double p95 = p95Nanos(i -> RecordCodec.encodePut(records[i % RECORDS], i, target, 0));
            report("P-1 encodePut", p95, 2_000);
        }
    }

    @Test
    void checkWithinTwoMicrosecondsAtP95() throws Exception {
        // TST-013 P-2, REQ-009 AC3
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment[] entries = encodedEntries(arena);
            double p95 = p95Nanos(i -> {
                try {
                    RecordCodec.check(entries[i % RECORDS], 0, 3_224);
                } catch (CorruptRecordException e) {
                    throw new AssertionError(e);
                }
            });
            report("P-2 check", p95, 2_000);
        }
    }

    @Test
    void openWithinOneHundredNanosecondsAtP95() throws Exception {
        // TST-013 P-3
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment[] entries = encodedEntries(arena);
            long[] sink = new long[1];
            double p95 = p95Nanos(i -> {
                try {
                    sink[0] += RecordCodec.open(entries[i % RECORDS], 0, 3_224).order();
                } catch (CorruptRecordException e) {
                    throw new AssertionError(e);
                }
            });
            report("P-3 open", p95, 100);
        }
    }

    @Test
    void heapBytesWithinTheBudgets() throws Exception {
        // TST-013 P-4, ADR-004
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment[] entries = encodedEntries(arena);
            MemorySegment target = arena.allocate(4_096, 8);
            long[] sink = new long[1];
            Operation open = i -> {
                RecordView view = RecordCodec.open(entries[i % RECORDS], 0, 3_224);
                sink[0] += view.order() + (long) view.component(0) + view.key().byteSize();
            };
            Operation check = i -> RecordCodec.check(entries[i % RECORDS], 0, 3_224);
            Operation plainPut = i -> RecordCodec.encodePut(plain[i % RECORDS], i, target, 0);
            Operation put = i -> RecordCodec.encodePut(records[i % RECORDS], i, target, 0);

            double openBytes = bytesPerCall(threads, open);
            double checkBytes = bytesPerCall(threads, check);
            double plainBytes = bytesPerCall(threads, plainPut);
            double putBytes = bytesPerCall(threads, put);
            System.out.printf("P-4 heap bytes per call: open %.2f, check %.2f, encodePut without metadata %.2f,"
                    + " with 100 bytes of metadata %.2f (budget 400)%n", openBytes, checkBytes, plainBytes, putBytes);
            assertTrue(openBytes < 1, "open allocated " + openBytes + " bytes per call");
            assertTrue(checkBytes < 1, "check allocated " + checkBytes + " bytes per call");
            assertTrue(plainBytes < 1, "encodePut without metadata allocated " + plainBytes + " bytes per call");
            assertTrue(putBytes <= 400, "encodePut with metadata allocated " + putBytes + " bytes per call");
        }
    }

    private interface Operation {
        void run(int i) throws Exception;
    }

    private static MemorySegment[] encodedEntries(Arena arena) {
        MemorySegment[] entries = new MemorySegment[RECORDS];
        for (int r = 0; r < RECORDS; r++) {
            entries[r] = arena.allocate(3_224, 8);
            RecordCodec.encodePut(records[r], r, entries[r], 0);
        }
        return entries;
    }

    private static double p95Nanos(Operation operation) {
        try {
            for (int i = 0; i < 200_000; i++) {
                operation.run(i);
            }
            long[] samples = new long[OPERATIONS / BATCH];
            int i = 0;
            for (int s = 0; s < samples.length; s++) {
                long start = System.nanoTime();
                for (int b = 0; b < BATCH; b++) {
                    operation.run(i++);
                }
                samples[s] = System.nanoTime() - start;
            }
            Arrays.sort(samples);
            return samples[(int) (samples.length * 0.95)] / (double) BATCH;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static double bytesPerCall(com.sun.management.ThreadMXBean threads, Operation operation) throws Exception {
        for (int i = 0; i < 200_000; i++) {
            operation.run(i);
        }
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < OPERATIONS; i++) {
            operation.run(i);
        }
        return (threads.getCurrentThreadAllocatedBytes() - before) / (double) OPERATIONS;
    }

    private static void report(String what, double p95Nanos, double budgetNanos) {
        System.out.printf("%s: %.0f ns at p95, budget %.0f ns%n", what, p95Nanos, budgetNanos);
        assertTrue(p95Nanos <= budgetNanos, what + " took " + p95Nanos + " ns at p95, budget " + budgetNanos);
    }
}
