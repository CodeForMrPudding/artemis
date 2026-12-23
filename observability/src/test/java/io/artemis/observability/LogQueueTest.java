package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import tools.jackson.databind.JsonNode;

class LogQueueTest {

    private static final int ERROR = 0;
    private static final int INFO = 2;
    private static final int DEBUG = 3;
    private static final int TRACE = 4;
    private static final int PRESSURE = 0;
    private static final int LINES = 1;
    private static final int BYTES = 2;

    static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() - end < 0, "waited too long");
            Thread.sleep(2);
        }
    }

    // TST-011 U-8: without a node id nothing is written, so the queue fills exactly.
    @Test
    void dropsTheLineAfterTheLast() {
        try (TestLog log = new TestLog(Level.TRACE)) {
            Logger logger = log.logger("io.artemis.storage.X");
            // 6,553 lines are just under 80% of 8,192.
            for (int i = 0; i < 6_553; i++) {
                logger.debug("x");
            }
            assertEquals(6_553, log.queue.waitingLines());
            logger.trace("the 6,554th still fits");
            logger.debug("dropped");
            logger.trace("dropped");
            assertEquals(6_554, log.queue.waitingLines());
            assertEquals(1, log.queue.dropped(DEBUG, PRESSURE));
            assertEquals(1, log.queue.dropped(TRACE, PRESSURE));
            for (int i = 6_554; i < 8_192; i++) {
                logger.info("x");
            }
            assertEquals(8_192, log.queue.waitingLines());
            assertEquals(0, log.queue.dropped(INFO, LINES));
            logger.info("the 8,193rd");
            logger.error("dropped too");
            assertEquals(8_192, log.queue.waitingLines());
            assertEquals(1, log.queue.dropped(INFO, LINES));
            assertEquals(1, log.queue.dropped(ERROR, LINES));
            assertEquals(8_192, log.lines().size());
            assertEquals(0, log.queue.waitingLines());
            assertEquals(0, log.queue.waitingBytes());
        }
    }

    private static Exception withFrames(int frames) {
        Exception e = new Exception();
        StackTraceElement[] stack = new StackTraceElement[frames];
        java.util.Arrays.fill(stack, new StackTraceElement("io.artemis.A", "b", "A.java", 1));
        e.setStackTrace(stack);
        return e;
    }

    // TST-011 U-8: 16 MiB, where a frame counts as 100 bytes.
    @Test
    void dropsTheLineThatPassesTheBytes() {
        long limit = 16L << 20;
        try (TestLog log = new TestLog(Level.TRACE)) {
            Logger logger = log.logger("io.artemis.storage.X");
            Exception large = withFrames(10_000);
            while (log.queue.waitingBytes() + 1_000_000 < limit) {
                logger.info("", large);
            }
            assertEquals(16, log.queue.waitingLines());
            assertEquals(16_000_000, log.queue.waitingBytes());
            logger.debug("over 80% of the bytes");
            assertEquals(1, log.queue.dropped(DEBUG, PRESSURE));
            int left = (int) (limit - 16_000_000);
            logger.info("m".repeat(left % 100 - 1), withFrames(left / 100));
            assertEquals(limit - 1, log.queue.waitingBytes());
            logger.info("mm");
            assertEquals(1, log.queue.dropped(INFO, BYTES));
            logger.info("m");
            assertEquals(limit, log.queue.waitingBytes());
            logger.info("m");
            assertEquals(2, log.queue.dropped(INFO, BYTES));
            logger.info("");
            assertEquals(19, log.queue.waitingLines());
        }
    }

    // TST-011 U-8; UX-002 "Log lines dropped", at most once a minute.
    @Test
    void reportsTheDropsOnceAMinuteAndShowsThemInTheMetrics() throws Exception {
        long minute = Duration.ofMinutes(1).toNanos();
        try (TestLog log = TestLog.withNode(Level.TRACE); Meters meters = new Meters()) {
            Logs.publish(log.queue, meters);
            Logger logger = log.logger("io.artemis.storage.X");
            log.out.block();
            for (int i = 0; i < 9_000; i++) {
                logger.info("x");
            }
            assertEquals(808, log.queue.dropped(INFO, LINES));
            Scrape scrape = Scrape.of(meters);
            assertEquals(808, scrape.value("artemis_log_lines_dropped_total{level=\"INFO\",reason=\"lines\"}"));
            assertEquals(15, scrape.seriesOf("artemis_log_lines_dropped_total").size());
            assertEquals(8_192, scrape.value("artemis_memory_bytes{pool=\"log_queue\"}"));
            log.out.unblock();
            await(() -> log.queue.waitingLines() == 0);
            Thread.sleep(50);
            assertFalse(log.out.text().contains("Log lines dropped"));
            log.clock.addAndGet(minute);
            await(() -> log.out.text().contains("Log lines dropped"));
            JsonNode report = log.lines().getLast();
            assertEquals("Log lines dropped", report.get("event").asString());
            assertEquals("WARN", report.get("level").asString());
            assertEquals("808 log lines were dropped in the last minute because the log output was too slow. "
                    + "Check the log collector.", report.get("message").asString());
            log.clock.addAndGet(10 * minute);
            Thread.sleep(50);
            assertEquals(8_193, log.lines().size(), "no line without a new drop");
        }
    }

    // TST-011 U-7b: 16 threads at once into the queue, with an output that stops now and then.
    @Test
    void countsEveryLineWrittenOrDropped() throws Exception {
        try (TestLog log = TestLog.withNode(Level.TRACE)) {
            int threads = 16;
            int each = 5_000;
            CountDownLatch done = new CountDownLatch(threads);
            log.out.block();
            for (int t = 0; t < threads; t++) {
                Logger logger = log.logger("io.artemis.storage.T" + t);
                Thread.ofPlatform().start(() -> {
                    for (int i = 0; i < each; i++) {
                        if (i % 2 == 0) {
                            logger.info("{}", i);
                        } else {
                            logger.debug("{}", i);
                        }
                        if (i == each / 2) {
                            log.out.unblock();
                        }
                    }
                    done.countDown();
                });
            }
            done.await();
            List<JsonNode> lines = log.lines();
            long dropped = 0;
            for (int level = 0; level < 5; level++) {
                for (int reason = 0; reason < 3; reason++) {
                    dropped += log.queue.dropped(level, reason);
                }
            }
            assertTrue(dropped > 0);
            assertEquals(threads * each, lines.size() + dropped);
            assertEquals(threads * (each / 2),
                    lines.stream().filter(l -> l.get("level").asString().equals("INFO")).count()
                            + log.queue.dropped(INFO, LINES) + log.queue.dropped(INFO, BYTES));
            // The lines of one thread stay in their order.
            for (int t = 0; t < threads; t++) {
                String name = "io.artemis.storage.T" + t;
                List<Integer> numbers = lines.stream().filter(l -> l.get("logger").asString().equals(name))
                        .map(l -> Integer.valueOf(l.get("message").asString())).toList();
                assertEquals(numbers.stream().sorted().toList(), numbers);
            }
        }
    }

    // TST-011 U-9: the start fails before `observability` is bound, and after.
    @Test
    void writesAFailedStart() {
        ByteArrayOutputStream error = new ByteArrayOutputStream();
        PrintStream standardError = new PrintStream(error, true, StandardCharsets.UTF_8);
        try (TestLog log = new TestLog(Level.INFO)) {
            log.logger("io.micronaut.X").info("early line");
            Logs.startFailed(log.queue, standardError, "Invalid setting value", "Setting 'a' is bad.",
                    new IllegalStateException("marker-1"));
            JsonNode line = TestLog.JSON.readTree(error.toString(StandardCharsets.UTF_8));
            assertEquals("Setting 'a' is bad.", line.get("message").asString());
            assertEquals("Invalid setting value", line.get("event").asString());
            assertEquals("ERROR", line.get("level").asString());
            assertEquals("observability", line.get("module").asString());
            assertFalse(line.has("node"));
            assertFalse(error.toString(StandardCharsets.UTF_8).contains("marker-1"));
            assertEquals("early line", log.onlyLine().get("message").asString());
        }
        error.reset();
        Logs.startFailed(null, standardError, null, "no queue", null);
        assertTrue(error.toString(StandardCharsets.UTF_8).contains("\"message\":\"no queue\""));

        error.reset();
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.logger("io.artemis.node.X").info("line before");
            Logs.startFailed(log.queue, standardError, null, "failed later", null);
            assertEquals(0, error.size());
            assertEquals(List.of("line before", "failed later"),
                    log.out.text().lines().map(l -> TestLog.JSON.readTree(l).get("message").asString()).toList());
            assertEquals("node-1", log.lines().getLast().get("node").asString());
        }
    }

    // TST-011 U-9: a shutdown with lines waiting, and with standard output blocked.
    @Test
    void writesTheQueueOutAtTheEndButNeverWaitsLonger() {
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            for (int i = 0; i < 8_000; i++) {
                log.logger("io.artemis.node.X").info("line {}", i);
            }
            assertEquals(0, log.queue.flush(Logs.END_LIMIT));
            assertEquals(8_000, log.out.text().lines().count());

            log.out.block();
            for (int i = 0; i < 100; i++) {
                log.logger("io.artemis.node.X").info("lost {}", i);
            }
            long start = System.nanoTime();
            assertEquals(100, log.queue.flush(Logs.END_LIMIT));
            double seconds = (System.nanoTime() - start) / 1e9;
            assertTrue(seconds >= 2 && seconds < 2.5, seconds + " s");
            assertEquals(100, log.queue.dropped(INFO, LINES));
            assertEquals(100, log.queue.flush(Logs.END_LIMIT));
            assertTrue((System.nanoTime() - start) / 1e9 < 2.7, "waited twice");
            assertEquals(100, log.queue.dropped(INFO, LINES), "counted twice");
        }
    }

    // TST-011 U-9: the reason is never lost, also when standard output is blocked.
    @Test
    void writesAFailedStartToStandardErrorWhenTheOutputIsBlocked() {
        ByteArrayOutputStream error = new ByteArrayOutputStream();
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.out.block();
            Logs.startFailed(log.queue, new PrintStream(error, true, StandardCharsets.UTF_8), null, "the reason",
                    null);
            JsonNode line = TestLog.JSON.readTree(error.toString(StandardCharsets.UTF_8));
            assertEquals("the reason", line.get("message").asString());
            assertEquals("node-1", line.get("node").asString());
        }
    }

    /** Writes half of the first bytes it gets and then throws {@code failure}; after that it works. */
    private static OutputStream failingOnce(ByteArrayOutputStream bytes, Throwable failure) {
        AtomicBoolean failed = new AtomicBoolean();
        return new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                boolean fails = failed.compareAndSet(false, true);
                synchronized (bytes) {
                    bytes.write(b, off, fails ? len / 2 : len);
                }
                if (fails && failure instanceof IOException e) {
                    throw e;
                } else if (fails) {
                    throw (Error) failure;
                }
            }
        };
    }

    // TST-011 U-19; DES-011 Logs: a line never breaks another. The torn half stands alone, and the line comes whole.
    @Test
    void writesAWholeLineAfterATornOne() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (LogQueue queue = new LogQueue(failingOnce(bytes, new IOException("no space")), System::nanoTime)) {
            queue.node("n");
            queue.add(LogLine.own(0, Level.INFO, LogQueueTest.class, null, "kept", java.util.Map.of(), null));
            await(() -> queue.waitingLines() == 0);
            List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
            assertEquals(2, lines.size(), lines.toString());
            assertEquals("kept", TestLog.JSON.readTree(lines.getLast()).get("message").asString());
        }
    }

    // TST-011 U-19: an error in the writer costs the lines it held, counted, and never the writer.
    @Test
    void goesOnAfterAnErrorInTheWriter() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (LogQueue queue = new LogQueue(failingOnce(bytes, new OutOfMemoryError("made up")), System::nanoTime)) {
            queue.node("n");
            queue.add(LogLine.own(0, Level.INFO, LogQueueTest.class, null, "lost", java.util.Map.of(), null));
            await(() -> queue.waitingLines() == 0);
            assertEquals(1, queue.dropped(INFO, LINES));
            queue.add(LogLine.own(0, Level.INFO, LogQueueTest.class, null, "next", java.util.Map.of(), null));
            await(() -> queue.waitingLines() == 0);
            assertEquals("next", TestLog.JSON.readTree(bytes.toString(StandardCharsets.UTF_8).lines().toList()
                    .getLast()).get("message").asString());
        }
    }

    // TST-011 U-19: an output that fails keeps the lines waiting, and is tried again.
    @Test
    void triesAgainWhenTheOutputFails() throws Exception {
        AtomicBoolean broken = new AtomicBoolean(true);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (broken.get()) {
                    throw new IOException("pipe closed");
                }
                synchronized (bytes) {
                    bytes.write(b, off, len);
                }
            }
        };
        try (LogQueue queue = new LogQueue(out, System::nanoTime)) {
            queue.node("n");
            queue.add(LogLine.own(0, Level.INFO, LogQueueTest.class, null, "kept", java.util.Map.of(), null));
            Thread.sleep(100);
            assertEquals(1, queue.waitingLines());
            broken.set(false);
            await(() -> queue.waitingLines() == 0);
            synchronized (bytes) {
                assertTrue(bytes.toString(StandardCharsets.UTF_8).contains("\"message\":\"kept\""));
            }
        }
    }
}
