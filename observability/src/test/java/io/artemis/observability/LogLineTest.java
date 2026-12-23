package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;

class LogLineTest {

    private static final String STORAGE = "io.artemis.storage.Segment";

    private static int utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    // TST-011 U-5, REQ-015 AC2; REQ-008 AC2: the fields and their order.
    @Test
    void writesTheFieldsInTheOrderOfTheDesign() {
        try (TestLog log = TestLog.withNode(Level.TRACE)) {
            MDC.put("request_id", "ABCDEFGHIJKLMNOPQRSTUVWXYZ");
            MDC.put("trace_id", "0af7651916cd43dd8448eb211c80319c");
            MDC.put("span_id", "b7ad6b7169203331");
            try {
                log.logger(STORAGE).atWarn().addKeyValue("event", "Disk low").addKeyValue("shard", 7L)
                        .addKeyValue("file", "a.log").addKeyValue("whole", true).addKeyValue("ratio", 0.5)
                        .addKeyValue("nan", Double.NaN).addKeyValue("none", (Object) null)
                        .setCause(new IllegalStateException("x")).log("disk {} low", 3);
            } finally {
                MDC.clear();
            }
            JsonNode line = log.onlyLine();
            assertEquals(List.of("time", "level", "node", "module", "logger", "event", "message", "request_id",
                    "trace_id", "span_id", "fields", "error", "thread"), List.copyOf(line.propertyNames()));
            assertTrue(line.get("time").asString().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z"));
            assertTrue(Math.abs(Instant.parse(line.get("time").asString()).toEpochMilli()
                    - System.currentTimeMillis()) < 60_000);
            assertEquals("WARN", line.get("level").asString());
            assertEquals("node-1", line.get("node").asString());
            assertEquals("storage", line.get("module").asString());
            assertEquals(STORAGE, line.get("logger").asString());
            assertEquals("Disk low", line.get("event").asString());
            assertEquals("disk 3 low", line.get("message").asString());
            assertEquals("{\"shard\":7,\"file\":\"a.log\",\"whole\":true,\"ratio\":0.5,\"nan\":\"NaN\","
                    + "\"none\":\"null\"}", line.get("fields").toString());
            assertEquals(Thread.currentThread().getName(), line.get("thread").asString());
        }
    }

    // TST-011 U-5: each level; what a line lacks is absent; the module of other code is "library".
    @Test
    void leavesOutWhatALineDoesNotHave() {
        try (TestLog log = TestLog.withNode(Level.TRACE)) {
            var logger = log.logger("io.netty.channel.Channel");
            logger.error("e");
            logger.warn("w");
            logger.info("i");
            logger.debug("d");
            logger.trace("t");
            List<JsonNode> lines = log.lines();
            assertEquals(List.of("ERROR", "WARN", "INFO", "DEBUG", "TRACE"),
                    lines.stream().map(l -> l.get("level").asString()).toList());
            for (JsonNode line : lines) {
                assertEquals(List.of("time", "level", "node", "module", "logger", "message", "thread"),
                        List.copyOf(line.propertyNames()));
                assertEquals("library", line.get("module").asString());
            }
        }
        assertEquals("math", LogLine.module("io.artemis.math.Kernels"));
        assertEquals("library", LogLine.module("io.artemis"));
        assertEquals("library", LogLine.module("io.artemisother.x.Y"));
    }

    // TST-011 U-5: 8 KiB for the message, one byte under, at and over, also inside a character.
    @Test
    void cutsAMessageOnlyPastItsLimit() {
        int limit = 8 << 10;
        for (String unit : List.of("a", "é", "€", "😀")) {
            String under = unit.repeat((limit - 1) / utf8(unit));
            String at = under + "b".repeat(limit - utf8(under));
            String over = at + "c";
            try (TestLog log = TestLog.withNode(Level.INFO)) {
                log.logger(STORAGE).info(under);
                log.logger(STORAGE).info(at);
                log.logger(STORAGE).info(over);
                log.logger(STORAGE).info(unit.repeat(2 * limit));
                List<String> messages = log.lines().stream().map(l -> l.get("message").asString()).toList();
                assertEquals(under, messages.get(0));
                assertEquals(at, messages.get(1));
                assertEquals(at + "… 1 bytes left out", messages.get(2));
                String kept = unit.repeat(limit / utf8(unit));
                assertEquals(kept + "… " + (2L * utf8(unit) * limit - utf8(kept)) + " bytes left out",
                        messages.get(3));
            }
        }
    }

    // TST-011 U-5: 4 KiB for the names and values of the fields.
    @Test
    void cutsFieldsOnlyPastTheirLimit() {
        int limit = 4 << 10;
        String value = "v".repeat(limit - 10);
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            var logger = log.logger(STORAGE);
            logger.atInfo().addKeyValue("shard", 12).addKeyValue("b", value + "v").log("one under");
            logger.atInfo().addKeyValue("shard", 12).addKeyValue("b", value + "vv").log("at");
            logger.atInfo().addKeyValue("shard", 12).addKeyValue("b", value + "vvv").log("one over");
            logger.atInfo().addKeyValue("shard", 12).addKeyValue("b", value + "vvv").addKeyValue("later", 5)
                    .log("a later field");
            logger.atInfo().addKeyValue("n".repeat(limit), 1).addKeyValue("c", 2).log("a name too long");
            List<JsonNode> fields = log.lines().stream().map(l -> l.get("fields")).toList();
            assertEquals(value + "v", fields.get(0).get("b").asString());
            assertEquals(value + "vv", fields.get(1).get("b").asString());
            assertEquals(value + "vv… 1 bytes left out", fields.get(2).get("b").asString());
            assertEquals(12, fields.get(2).get("shard").asInt());
            assertEquals(value + "vv… 7 bytes left out", fields.get(3).get("b").asString());
            assertFalse(fields.get(3).has("later"));
            assertEquals("{\"…\":\"… " + (limit + 1 + 2) + " bytes left out\"}", fields.get(4).toString());
        }
    }

    private static Exception withStackOf(int bytes) {
        // "java.lang.Exception", then lines of "\n\tat " and a frame of a chosen length.
        int left = bytes - "java.lang.Exception".length();
        List<StackTraceElement> frames = new java.util.ArrayList<>();
        while (left > 0) {
            int frame = left > 400 ? 200 : left;
            frames.add(new StackTraceElement("c", "m".repeat(frame - "\n\tat c.(F)".length()), "F", -1));
            left -= frame;
        }
        Exception e = new Exception("never shown");
        e.setStackTrace(frames.toArray(StackTraceElement[]::new));
        return e;
    }

    // TST-011 U-5: 64 KiB for the classes and stacks.
    @Test
    void cutsAStackOnlyPastItsLimit() {
        int limit = 64 << 10;
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            for (int bytes : new int[] {limit - 1, limit, limit + 1}) {
                log.logger(STORAGE).error("failed", withStackOf(bytes));
            }
            List<String> errors = log.lines().stream().map(l -> l.get("error").asString()).toList();
            assertEquals(limit - 1, utf8(errors.get(0)));
            assertEquals(limit, utf8(errors.get(1)));
            assertTrue(errors.get(2).endsWith("… 1 bytes left out"));
            assertEquals(limit, utf8(errors.get(2).substring(0, errors.get(2).lastIndexOf('…'))));
        }
    }

    // TST-011 U-5: text that could break a line; the writer goes on.
    @Test
    void escapesTextThatCouldBreakALine() {
        StringBuilder all = new StringBuilder("\"\\/ \u007f\u0085\u2028\u2029 é € 😀 ");
        for (char c = 0; c < 0x20; c++) {
            all.append(c);
        }
        String unpaired = "a\ud800b\udc00c\ud800";
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.logger(STORAGE).atInfo().addKeyValue("k\n\"", all).log(all.toString());
            log.logger(STORAGE).atInfo().addKeyValue("k", unpaired).log(unpaired);
            log.logger(STORAGE).info("after");
            List<JsonNode> lines = log.lines();
            assertEquals(3, lines.size());
            assertEquals(all.toString(), lines.get(0).get("message").asString());
            assertEquals(all.toString(), lines.get(0).get("fields").get("k\n\"").asString());
            assertEquals(unpaired, lines.get(1).get("message").asString());
            assertEquals("after", lines.get(2).get("message").asString());
            String text = log.out.text();
            assertTrue(text.contains("a\\ud800b\\udc00c\\ud800"));
            assertEquals(3, text.split("[\\n\\r\\u0085\\u2028\\u2029]").length);
        }
    }

    // TST-011 U-7, REQ-015 AC5, REQ-016 AC3: classes and stacks of all, and no message.
    @Test
    void keepsNoMessageOfAnException() {
        Exception library = new java.io.IOException("cannot parse marker-key-1");
        Exception own = new IllegalArgumentException("value marker-value-2 is too long", library);
        own.addSuppressed(new java.util.concurrent.TimeoutException("marker-secret-3"));
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.logger(STORAGE).error("write failed", own);
            String error = log.onlyLine().get("error").asString();
            assertTrue(error.startsWith("java.lang.IllegalArgumentException\n\tat io.artemis.observability"), error);
            assertTrue(error.contains("\n\tSuppressed: java.util.concurrent.TimeoutException\n\t\tat "), error);
            assertTrue(error.contains("\nCaused by: java.io.IOException\n\tat "), error);
            assertFalse(log.out.text().contains("marker-"));
        }
    }

    // TST-011 U-7, REQ-015 AC2: a cause that leads back to itself ends.
    @Test
    void writesAnExceptionThatCausesItself() {
        Exception a = new Exception("a");
        Exception b = new Exception("b", a);
        a.initCause(b);
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.logger(STORAGE).error("loop", a);
            String error = log.onlyLine().get("error").asString();
            assertEquals(3, error.split("java\\.lang\\.Exception", -1).length - 1, error);
        }
    }

    // TST-011 U-5, REQ-015 AC2: a log call never fails its caller.
    @Test
    void logsAValueThatCannotBeShown() {
        Object broken = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("marker-9");
            }
        };
        try (TestLog log = TestLog.withNode(Level.INFO)) {
            log.logger(STORAGE).atInfo().addKeyValue("k", broken).log("still logged");
            JsonNode line = log.onlyLine();
            assertEquals("still logged", line.get("message").asString());
            assertTrue(line.get("fields").get("k").asString().endsWith(" cannot be shown"));
        }
    }

    // TST-011 U-5: only a failed start before the settings are read lacks the node.
    @Test
    void waitsForTheNodeId() throws Exception {
        try (TestLog log = new TestLog(Level.INFO)) {
            log.logger(STORAGE).info("early");
            Thread.sleep(100);
            assertEquals("", log.out.text());
            log.queue.node("node-7");
            assertEquals("node-7", log.onlyLine().get("node").asString());
        }
        try (TestLog log = new TestLog(Level.INFO)) {
            log.logger(STORAGE).info("before the settings");
            assertNull(log.onlyLine().get("node"));
        }
    }

    // TST-011 U-5: the default level is INFO, in the file that node ships.
    @Test
    void logsFromInfoByDefault() throws Exception {
        String xml = Files.readString(Path.of("..", "node", "src", "main", "resources", "logback.xml"));
        assertTrue(xml.contains("<root level=\"info\">"), xml);
    }
}
