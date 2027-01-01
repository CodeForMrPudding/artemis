package io.artemis.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real node in a process of its own, with the logback.xml that it ships (TST-011 U-9, U-15, U-17). */
@Timeout(60)
class ApplicationTest {

    private static Process start(Map<String, String> environment, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-XX:+UseZGC",
                "-Dlogback.configurationFile=" + Path.of("src/main/resources/logback.xml").toUri(),
                "-cp", System.getProperty("java.class.path"), NodeForTest.class.getName()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().keySet().removeIf(name -> name.startsWith("ARTEMIS_") || name.startsWith("MICRONAUT_"));
        builder.environment().putAll(environment);
        return builder.start();
    }

    private static void send(Process node, String line) throws IOException {
        node.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
        node.getOutputStream().flush();
    }

    private static String read(java.io.InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String member(String line, String name) {
        var m = java.util.regex.Pattern.compile("\"" + name + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(line);
        return m.find() ? m.group(1) : null;
    }

    private static HttpResponse<String> get(HttpClient http, int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    // TST-011 U-5, U-9, U-13 to U-15; REQ-015 AC1, AC2, AC4: the three paths, the node id on every line, and the last lines at the end.
    @Test
    void servesThePortAndLogsJsonUntilItStops() throws Exception {
        int port = NodeTest.freePort();
        Process node = start(Map.of("ARTEMIS_MONITORING_PORT", String.valueOf(port),
                "ARTEMIS_CLUSTER_NODE_ID", "node-7"));
        try (BufferedReader out = node.inputReader(StandardCharsets.UTF_8);
                HttpClient http = HttpClient.newHttpClient()) {
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = out.readLine()) != null) {
                lines.add(line);
                if (("The monitoring port " + port + " is open").equals(member(line, "message"))) {
                    break;
                }
            }
            assertEquals("{\"status\":\"live\"}", get(http, port, "/health/live").body());
            assertEquals(503, get(http, port, "/health/ready").statusCode());
            assertEquals("{\"status\":\"not ready\",\"reason\":\"warming up\"}",
                    get(http, port, "/health/ready").body());
            String metrics = get(http, port, "/metrics").body();
            assertTrue(metrics.contains("# TYPE artemis_requests_total counter\n"));
            assertTrue(metrics.contains("jvm_threads_live_threads"));
            Thread.sleep(1_100);
            get(http, port, "/metrics");
            Thread.sleep(300);
            metrics = get(http, port, "/metrics").body();
            assertTrue(metrics.contains("artemis_node_ready 0.0\n"), metrics);
            assertTrue(metrics.contains("artemis_memory_bytes{pool=\"log_queue\"}"));
            assertTrue(metrics.contains("artemis_log_lines_dropped_total{level=\"INFO\",reason=\"lines\"} 0.0"));

            send(node, "lines 500");
            while ((line = out.readLine()) != null) {
                lines.add(line);
            }
            assertEquals(0, node.waitFor());
            assertEquals(500, lines.stream().filter(l -> "io.artemis.node.Load".equals(member(l, "logger"))).count());
            assertEquals("The node has stopped", member(lines.getLast(), "message"));
            for (String each : lines) {
                assertTrue(each.startsWith("{\"time\":\"") && each.endsWith("}"), each);
                assertEquals("node-7", member(each, "node"), each);
            }
            assertEquals("", read(node.getErrorStream()));
        } finally {
            node.destroyForcibly();
        }
    }

    // TST-011 U-9: at the end with standard output blocked, the process still ends after about 2 s.
    @Test
    void endsThoughStandardOutputIsBlocked() throws Exception {
        int port = NodeTest.freePort();
        Process node = start(Map.of(), "-artemis.monitoring.port=" + port);
        try (HttpClient http = HttpClient.newHttpClient()) {
            for (int i = 0; ; i++) {
                try {
                    get(http, port, "/health/live");
                    break;
                } catch (IOException e) {
                    assertTrue(i < 300, "the node did not start");
                    Thread.sleep(50);
                }
            }
            long start = System.nanoTime();
            // Nobody reads the output: 5 MB is more than a pipe holds.
            send(node, "lines 5000");
            assertTrue(node.waitFor(20, TimeUnit.SECONDS));
            double seconds = (System.nanoTime() - start) / 1e9;
            assertTrue(seconds >= 2 && seconds < 6, seconds + " s");
        } finally {
            node.destroyForcibly();
        }
    }

    // TST-011 U-19, REQ-015 AC2: an exception that nothing catches is a line of JSON, without its message.
    @Test
    void logsAThreadThatEndsWithAnException() throws Exception {
        Process node = start(Map.of("ARTEMIS_MONITORING_PORT", String.valueOf(NodeTest.freePort())));
        try {
            send(node, "crash");
            String out = read(node.getInputStream());
            assertEquals("", read(node.getErrorStream()));
            assertEquals(0, node.waitFor());
            assertEquals(1, out.lines().filter(l -> "ERROR".equals(member(l, "level"))
                    && "crashing".equals(member(l, "thread")) && l.contains("IllegalStateException")).count(), out);
            assertFalse(out.contains("marker"));
        } finally {
            node.destroyForcibly();
        }
    }

    // TST-011 U-9 and U-19: an error that is not an exception also ends the start, with its reason in the log.
    @Test
    void stopsOnAnErrorAtStart() throws Exception {
        Process node = start(Map.of("ARTEMIS_MONITORING_PORT", String.valueOf(NodeTest.freePort())),
                "-test.start-error=true");
        try {
            assertTrue(node.waitFor(20, TimeUnit.SECONDS), "the process goes on");
            String out = read(node.getInputStream());
            assertEquals(1, node.exitValue());
            assertEquals(1, out.lines().filter(l -> "ERROR".equals(member(l, "level"))
                    && l.contains("NoClassDefFoundError")).count(), out);
            assertEquals("", read(node.getErrorStream()));
            assertFalse(out.contains("marker"));
        } finally {
            node.destroyForcibly();
        }
    }

    private static void assertRefused(Process node, String message, boolean hasNode) throws Exception {
        try {
            // Read both ends at once; neither may fill while the other is read.
            var error = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return read(node.getErrorStream());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            String out = read(node.getInputStream());
            assertEquals(1, node.waitFor());
            String where = hasNode ? out : error.get();
            List<String> lines = where.lines().filter(l -> message.equals(member(l, "message"))).toList();
            assertEquals(1, lines.size(), "out: " + out + "\nerr: " + error.get());
            assertEquals("Invalid setting value", member(lines.getFirst(), "event"));
            assertEquals("ERROR", member(lines.getFirst(), "level"));
            assertEquals(hasNode ? "node-1" : null, member(lines.getFirst(), "node"));
            assertFalse((out + error.get()).contains("marker"));
        } finally {
            node.destroyForcibly();
        }
    }

    // TST-011 U-9 and U-17, REQ-014 AC7: a bad setting stops the start, before `observability` is bound.
    @Test
    void stopsOnAnInvalidSetting() throws Exception {
        assertRefused(start(Map.of("ARTEMIS_MONITORING_PORT", "abc")), "Setting 'artemis.monitoring.port' has "
                + "invalid value 'abc': it must be a port from 1 to 65535. Fix it, then restart.", false);
        assertRefused(start(Map.of("ARTEMIS_OBSERVABILITY_TRACE_ENDPOINT", "ftp://marker:marker@host")),
                "Setting 'artemis.observability.trace-endpoint' has invalid value 'ftp://host': it must be empty, "
                        + "or an http or https URL with a valid host name, which has no '_'. Fix it, then restart.", false);
    }

    // REQ-014 AC7, UX-002 Messages at the start: a node never runs with a sync policy that it does not know.
    @Test
    void stopsOnAnInvalidStorageSetting() throws Exception {
        assertRefused(start(Map.of("ARTEMIS_STORAGE_SYNC_POLICY", "never")), "Setting 'artemis.storage.sync-policy' has "
                + "invalid value 'never': it must be 'per-write' or 'interval'. Fix it, then restart.", false);
    }

    // TST-011 U-17, REQ-014 AC7: the form of the node id (UX-002).
    @Test
    void stopsOnAnInvalidNodeId() throws Exception {
        assertRefused(start(Map.of("ARTEMIS_CLUSTER_NODE_ID", "9 lives")), "Setting 'artemis.cluster.node-id' has "
                + "invalid value '9 lives': it must be 1 to 64 ASCII letters, digits, '_' or '-', starting with a "
                + "letter. Fix it, then restart.", false);
    }

    // TST-011 U-9 and U-17: a port in use stops the start, after `observability` is bound.
    @Test
    void stopsWhenThePortIsInUse() throws Exception {
        try (ServerSocket taken = new ServerSocket(0)) {
            int port = taken.getLocalPort();
            assertRefused(start(Map.of("ARTEMIS_MONITORING_PORT", String.valueOf(port))),
                    "Setting 'artemis.monitoring.port' has invalid value '" + port + "': this port cannot be opened, "
                            + "because another program uses it or this account may not open it. Fix it, then restart.",
                    true);
        }
    }
}
