package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MonitoringPortTest {

    private volatile Readiness.Answer answer = Readiness.Answer.notReady("warming up");
    private int port;
    private ApplicationContext context;

    @BeforeEach
    void open() throws IOException {
        port = PortClient.freePort();
        context = ApplicationContext.builder().properties(Map.of("artemis.monitoring.port", port,
                "micronaut.server.port", 1)).build();
        context.registerSingleton(Readiness.class, (Readiness) () -> answer);
        context.registerSingleton(NodeIdentity.class, new NodeIdentity("node-1"));
        context.start();
        context.getBean(EmbeddedServer.class).start();
    }

    @AfterEach
    void close() {
        context.close();
    }

    private String ready() throws IOException {
        PortClient.Answer got = PortClient.get(port, "/health/ready");
        return got.status() + " " + got.body();
    }

    private double nodeReady() {
        return Scrape.of(context.getBean(Meters.class)).value("artemis_node_ready");
    }

    // TST-011 U-13, REQ-015 AC4. A replica that is stuck is any gauge that never returns: see the slow render.
    @Test
    void answersLiveness() throws IOException {
        PortClient.Answer got = PortClient.get(port, "/health/live");
        assertEquals(200, got.status());
        assertEquals("{\"status\":\"live\"}", got.body());
        assertTrue(got.head().toLowerCase().contains("content-type: application/json"), got.head());
    }

    // TST-011 U-14, REQ-015 AC4 and AC6: each answer that node publishes, and the metric that follows.
    @Test
    void servesTheAnswerThatTheNodePublished() throws IOException {
        for (String reason : List.of("warming up", "recovering shards: 3 of 10 done", "not joined: seeds unreachable",
                "not serving: cluster records cannot be confirmed", "certificate expired", "shutting down")) {
            answer = Readiness.Answer.notReady(reason);
            assertEquals("503 {\"status\":\"not ready\",\"reason\":\"" + reason + "\"}", ready());
            assertEquals(0, nodeReady());
        }
        answer = Readiness.Answer.ready(List.of());
        assertEquals("200 {\"status\":\"ready\",\"offline_shards\":[]}", ready());
        assertEquals(1, nodeReady());
        answer = Readiness.Answer.ready(List.of(7L, 9_223_372_036_854_775_807L));
        assertEquals("200 {\"status\":\"ready\",\"offline_shards\":[7,9223372036854775807]}", ready());
        answer = Readiness.Answer.notReady("a \"quoted\"\nline");
        assertEquals("a \"quoted\"\nline",
                TestLog.JSON.readTree(ready().substring(4)).get("reason").asString());
    }

    // TST-011 U-7b: a probe gets the old answer or the new one, never a mix.
    @Test
    void neverMixesTwoAnswers() throws Exception {
        Readiness.Answer ready = Readiness.Answer.ready(List.of(1L, 2L, 3L));
        Readiness.Answer notReady = Readiness.Answer.notReady("warming up");
        Set<String> seen = ConcurrentHashMap.newKeySet();
        CountDownLatch done = new CountDownLatch(4);
        for (int t = 0; t < 4; t++) {
            Thread.ofPlatform().start(() -> {
                try (PortClient client = new PortClient(port, "127.0.0.2")) {
                    for (int i = 0; i < 2_000; i++) {
                        client.write(PortClient.request("GET", "/health/ready"));
                        PortClient.Answer got = client.answer();
                        seen.add(got.status() + " " + got.body());
                    }
                } catch (IOException e) {
                    seen.add(e.toString());
                } finally {
                    done.countDown();
                }
            });
        }
        while (done.getCount() > 0) {
            answer = ready;
            Thread.onSpinWait();
            answer = notReady;
        }
        assertEquals(Set.of("200 {\"status\":\"ready\",\"offline_shards\":[1,2,3]}",
                "503 {\"status\":\"not ready\",\"reason\":\"warming up\"}"), seen);
    }

    // TST-011 U-15, REQ-015 AC5; UX-002: the format, and every other path and method.
    @Test
    void servesThreePathsAndNothingElse() throws IOException {
        PortClient.Answer metrics = PortClient.get(port, "/metrics");
        assertEquals(200, metrics.status());
        assertTrue(metrics.head().toLowerCase().contains("content-type: text/plain; version=0.0.4"), metrics.head());
        assertTrue(Scrape.of(metrics.body()).types().keySet().containsAll(MetricCatalogue.FAMILIES.keySet()));

        for (String path : List.of("/", "/health", "/health/live/marker", "/metric", "/marker-key", "/beans", "/env",
                "/loggers", "/info", "/%2e%2e/metrics", "/health/ready%00", "//metrics", "/METRICS")) {
            PortClient.Answer got = PortClient.get(port, path);
            assertEquals(404, got.status(), path);
            assertEquals("", got.body(), path);
            assertFalse(got.head().contains("marker"));
        }
        for (String path : List.of("/health/live", "/health/ready", "/metrics")) {
            for (String method : List.of("POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE")) {
                PortClient.Answer got = PortClient.send(port, PortClient.request(method, path));
                assertEquals(405, got.status(), method + " " + path);
                assertEquals("", got.body());
            }
        }
        assertEquals(404, PortClient.send(port, PortClient.request("POST", "/other")).status());
    }

    // TST-011 U-15 and U-19; UX-002: each path has one format, whatever a client asks for.
    @Test
    void answersWhateverFormatAClientAccepts() throws IOException {
        for (String accept : List.of("text/plain", "text/plain;version=0.0.4", "text/html", "application/json",
                "application/openmetrics-text;version=1.0.0,text/plain;q=0.5", "*/*", "nonsense")) {
            for (String path : List.of("/metrics", "/health/live", "/health/ready")) {
                assertEquals(PortClient.get(port, path).status(),
                        PortClient.send(port, "GET " + path + " HTTP/1.1\r\nHost: node\r\nAccept: " + accept
                                + "\r\n\r\n").status(), path + " for " + accept);
            }
        }
    }

    // TST-011 U-15 and S-2: a body is refused, and nothing of a request reaches the log.
    @Test
    void refusesABodyAndLogsNothingOfARequest() throws Exception {
        try (CapturedLogs logs = new CapturedLogs(org.slf4j.Logger.ROOT_LOGGER_NAME, ch.qos.logback.classic.Level.INFO)) {
            for (String body : List.of("Content-Length: 12\r\n\r\nmarker-body1",
                    "Transfer-Encoding: chunked\r\n\r\nc\r\nmarker-body1\r\n0\r\n\r\n",
                    "Content-Length: 99999999999\r\n\r\n")) {
                for (String method : List.of("GET", "POST")) {
                    try (PortClient client = new PortClient(port, "127.0.0.3")) {
                        client.write(method + " /metrics HTTP/1.1\r\nHost: node\r\nX: marker-head\r\n" + body);
                        assertEquals(413, client.answer().status(), method + " " + body);
                        assertTrue(client.closesWithin(1_000));
                    }
                }
            }
            for (String bad : List.of("marker-word\r\n\r\n", "GET /metrics HTTP/9.x\r\nmarker: 1\r\n\r\n",
                    "GET /metrics HTTP/1.1\r\nmarker head\r\n\r\n")) {
                try (PortClient client = new PortClient(port, "127.0.0.4")) {
                    client.write(bad);
                    assertEquals(400, client.answer().status(), bad);
                    assertTrue(client.closesWithin(1_000));
                }
            }
            PortClient.send(port, "GET /marker-path HTTP/1.1\r\nHost: node\r\nAuthorization: marker-secret\r\n\r\n");
            assertTrue(logs.messages().stream().noneMatch(m -> m.contains("marker")), logs.messages().toString());
        }
    }

    // TST-011 U-16: 8 connections from one address and a 9th; 64 in all and a 65th.
    @Test
    void closesConnectionsAboveTheLimits() throws Exception {
        List<PortClient> open = new ArrayList<>();
        try {
            for (int address = 1; address <= 8; address++) {
                for (int i = 0; i < 8; i++) {
                    // An answer shows that the server has counted this one. It counts on several threads,
                    // so without the wait a later connection could take the place of an earlier one.
                    PortClient client = new PortClient(port, "127.0.1." + address);
                    open.add(client);
                    client.write(PortClient.request("GET", "/health/live"));
                    assertEquals(200, client.answer().status());
                }
                if (address == 1) {
                    try (PortClient ninth = new PortClient(port, "127.0.1.1")) {
                        assertTrue(ninth.closesWithin(500));
                    }
                }
            }
            try (PortClient last = new PortClient(port, "127.0.1.99")) {
                assertTrue(last.closesWithin(500));
            }
            for (PortClient client : open) {
                client.write(PortClient.request("GET", "/health/live"));
                assertEquals(200, client.answer().status());
            }
            open.removeLast().close();
            // The place is free again once the server has seen the close.
            for (int i = 0;; i++) {
                try (PortClient next = new PortClient(port, "127.0.1.99")) {
                    next.write(PortClient.request("GET", "/health/live"));
                    assertEquals(200, next.answer().status());
                    break;
                } catch (IOException e) {
                    assertTrue(i < 50, e.toString());
                    Thread.sleep(10);
                }
            }
        } finally {
            for (PortClient client : open) {
                client.close();
            }
        }
    }

    // TST-011 U-16: 8 KiB of headers and one byte more, as Netty counts them: without the line ends.
    @Test
    void refusesHeadersAboveTheLimit() throws IOException {
        String host = "Host: node";
        for (int over = 0; over <= 1; over++) {
            String header = "X: " + "h".repeat(8_192 - host.length() - 3 + over);
            PortClient.Answer got = PortClient.send(port,
                    "GET /health/live HTTP/1.1\r\n" + host + "\r\n" + header + "\r\n\r\n");
            assertEquals(over == 0 ? 200 : 431, got.status());
        }
    }

    // TST-011 U-16: a request complete after 1.9 s and after 2.1 s; also byte by byte.
    @Test
    void closesARequestThatArrivesTooSlowly() throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> answered = new ArrayList<>();
            for (int millis : new int[] {1_900, 2_100}) {
                for (int steps : new int[] {1, 10}) {
                    answered.add(pool.submit(() -> arrives(millis, steps)));
                }
            }
            assertEquals(List.of(true, true, false, false),
                    List.of(answered.get(0).get(), answered.get(1).get(), answered.get(2).get(), answered.get(3).get()));
        }
    }

    private boolean arrives(int millis, int steps) throws Exception {
        String request = PortClient.request("GET", "/health/live");
        try (PortClient client = new PortClient(port, "127.0.0.5")) {
            long start = System.nanoTime();
            client.write(request.substring(0, 1));
            for (int step = 1; step <= steps; step++) {
                sleepUntil(start, (long) millis * step / steps);
                int from = 1 + (request.length() - 1) * (step - 1) / steps;
                client.write(request.substring(from, 1 + (request.length() - 1) * step / steps));
            }
            return client.answer().status() == 200;
        } catch (IOException e) {
            return false;
        }
    }

    private static void sleepUntil(long start, long millis) throws InterruptedException {
        long left = millis - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        if (left > 0) {
            Thread.sleep(left);
        }
    }

    // TST-011 U-16: a connection idle for 1.9 s and for 2.1 s, before its first request and after one.
    @Test
    void closesAnIdleConnection() throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> closed = new ArrayList<>();
            for (int millis : new int[] {1_900, 2_100}) {
                for (boolean used : new boolean[] {false, true}) {
                    closed.add(pool.submit(() -> {
                        try (PortClient client = new PortClient(port, "127.0.0.6")) {
                            if (used) {
                                client.write(PortClient.request("GET", "/health/live"));
                                client.answer();
                            }
                            return client.closesWithin(millis);
                        }
                    }));
                }
            }
            assertEquals(List.of(false, false, true, true),
                    List.of(closed.get(0).get(), closed.get(1).get(), closed.get(2).get(), closed.get(3).get()));
        }
    }

    // TST-011 U-16 and S-3: 1,000 scrapes in one second from many addresses cost one render.
    @Test
    void rendersOncePerSecondUnderAFlood() throws Exception {
        MetricsPage page = context.getBean(MetricsPage.class);
        Thread.sleep(1_100);
        long before = page.renders();
        long start = System.nanoTime();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> scrapes = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                String from = "127.0.2." + (t + 1);
                scrapes.add(pool.submit(() -> {
                    try (PortClient client = new PortClient(port, from)) {
                        for (int i = 0; i < 125; i++) {
                            client.write(PortClient.request("GET", "/metrics"));
                            assertEquals(200, client.answer().status());
                        }
                    }
                    return null;
                }));
            }
            for (int i = 0; i < 20; i++) {
                assertEquals(200, PortClient.get(port, "/health/live").status());
            }
            for (Future<?> scrape : scrapes) {
                scrape.get();
            }
        }
        long seconds = (System.nanoTime() - start) / 1_000_000_000;
        LogQueueTest.await(() -> page.renders() > before);
        assertTrue(page.renders() - before <= 1 + seconds, page.renders() - before + " renders in " + seconds + " s");
    }

    // TST-011 U-13 and U-16: a render that never ends delays neither the probes nor other scrapes.
    @Test
    void answersProbesDuringASlowRender() throws Exception {
        CountDownLatch stuck = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        context.getBean(Meters.class).gauge("artemis_index_jobs_waiting", () -> {
            entered.countDown();
            try {
                stuck.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return 1;
        });
        try {
            Thread.sleep(1_100);
            PortClient.get(port, "/metrics");
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            long start = System.nanoTime();
            for (int i = 0; i < 50; i++) {
                assertEquals(200, PortClient.get(port, "/health/live").status());
                assertEquals(503, PortClient.get(port, "/health/ready").status());
                assertEquals(200, PortClient.get(port, "/metrics").status());
            }
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
        } finally {
            stuck.countDown();
        }
    }

    // TST-011 U-19 and S-2: the port has no credential, so what a client does must not fill the log.
    @Test
    void logsNothingWhenAClientBreaksTheConnection() throws Exception {
        try (CapturedLogs logs = new CapturedLogs(org.slf4j.Logger.ROOT_LOGGER_NAME, ch.qos.logback.classic.Level.INFO)) {
            for (int i = 0; i < 20; i++) {
                try (PortClient client = new PortClient(port, "127.0.0.7")) {
                    client.write(i % 2 == 0 ? "GET /met" : PortClient.request("GET", "/metrics"));
                    client.reset();
                }
            }
            assertEquals(200, PortClient.get(port, "/health/live").status());
            Thread.sleep(200);
            assertEquals(List.of(), logs.messages());
        }
    }

    // TST-011 S-4, its part with paths: they never become a series.
    @Test
    void doesNotGrowWithUnknownPaths() throws Exception {
        Meters meters = context.getBean(Meters.class);
        Set<String> before = ownSeries(Scrape.of(meters));
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> clients = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                int thread = t;
                clients.add(pool.submit(() -> {
                    try (PortClient client = new PortClient(port, "127.0.3." + (thread + 1))) {
                        for (int i = 0; i < 1_250; i++) {
                            client.write(PortClient.request("GET", "/client-text-" + thread + "-" + i));
                            assertEquals(404, client.answer().status());
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> client : clients) {
                client.get();
            }
        }
        Scrape after = Scrape.of(meters);
        assertEquals(before, ownSeries(after));
        assertFalse(after.text().contains("client-text"));
    }

    /** Without the meters of the process: a collection during the test may add the family of its pauses. */
    private static Set<String> ownSeries(Scrape scrape) {
        Set<String> own = new java.util.TreeSet<>(scrape.series().keySet());
        own.removeIf(series -> !series.startsWith("artemis_"));
        return own;
    }

    // TST-011 U-17: a port in use.
    @Test
    void saysWhenThePortCannotBeOpened() {
        ApplicationContext second = ApplicationContext.builder()
                .properties(Map.of("artemis.monitoring.port", port)).build();
        second.registerSingleton(Readiness.class, (Readiness) () -> answer);
        second.registerSingleton(NodeIdentity.class, new NodeIdentity("node-2"));
        try {
            second.start();
            MonitoringConfiguration configuration = second.getBean(MonitoringConfiguration.class);
            EmbeddedServer server = second.getBean(EmbeddedServer.class);
            assertThrows(RuntimeException.class, server::start);
            assertEquals("Setting 'artemis.monitoring.port' has invalid value '" + port + "': this port cannot be "
                    + "opened, because another program uses it or this account may not open it. Fix it, then restart.",
                    configuration.cannotBind().getMessage());
        } finally {
            second.close();
        }
    }
}
