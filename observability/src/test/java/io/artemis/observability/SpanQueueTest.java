package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.opentelemetry.sdk.common.CompletableResultCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpanQueueTest {

    private static final String ID = "ABCDEFGHIJKLMNOPQRSTUVWX27";
    private static final String DROPPED = "artemis_trace_spans_dropped_total";

    private static void end(Spans spans, int count) {
        for (int i = 0; i < count; i++) {
            spans.startRequest(ID, "Search").end();
        }
    }

    // TST-011 U-12: 2,048 spans wait, the 2,049th is dropped; a batch every 5 s.
    @Test
    void dropsTheSpanAfterTheLast() throws Exception {
        try (RecordedSpans traces = new RecordedSpans(1, () -> 0)) {
            end(traces.spans, 2_048);
            assertEquals(2_048, traces.spans.waiting());
            assertEquals(0, Scrape.of(traces.meters).value(DROPPED));
            end(traces.spans, 1);
            assertEquals(2_048, traces.spans.waiting());
            assertEquals(1, Scrape.of(traces.meters).value(DROPPED));
            traces.clock.addAndGet(SpanQueue.PERIOD.toNanos() - 1);
            Thread.sleep(300);
            assertTrue(traces.batches.isEmpty());
            traces.clock.addAndGet(1);
            LogQueueTest.await(() -> traces.spans.waiting() == 0);
            assertEquals(List.of(2_048), traces.batches.stream().map(List::size).toList());
            // An empty period sends nothing.
            traces.clock.addAndGet(SpanQueue.PERIOD.toNanos());
            Thread.sleep(300);
            assertEquals(1, traces.batches.size());
        }
    }

    // TST-011 U-19: an error in the sender costs its batch, counted, and never the sender.
    @Test
    void goesOnAfterAnErrorInTheSender() throws Exception {
        try (RecordedSpans traces = new RecordedSpans(1, () -> 0)) {
            traces.failure = new OutOfMemoryError("made up");
            end(traces.spans, 10);
            assertEquals(List.of(), traces.sent());
            assertEquals(10, Scrape.of(traces.meters).value(DROPPED));
            traces.failure = null;
            end(traces.spans, 3);
            assertEquals(3, traces.sent().size());
            assertEquals(10, Scrape.of(traces.meters).value(DROPPED));
        }
    }

    // TST-011 U-12: an endpoint that is down and comes back; "Traces dropped" at most once a minute.
    @Test
    void countsAndReportsWhatTheEndpointDoesNotTake() throws Exception {
        try (RecordedSpans traces = new RecordedSpans(1, () -> 0);
                CapturedLogs logs = new CapturedLogs(SpanQueue.class)) {
            traces.answer = CompletableResultCode.ofFailure();
            for (int i = 0; i < 12; i++) {
                end(traces.spans, 10);
                traces.sent();
            }
            assertEquals(120, Scrape.of(traces.meters).value(DROPPED));
            assertTrue(logs.events().size() <= 1, logs.messages().toString());
            traces.answer = CompletableResultCode.ofSuccess();
            end(traces.spans, 10);
            traces.sent();
            assertEquals(120, Scrape.of(traces.meters).value(DROPPED));
            traces.clock.addAndGet(Duration.ofMinutes(1).toNanos());
            LogQueueTest.await(() -> logs.messages().stream().mapToInt(SpanQueueTest::count).sum() == 120);
            assertTrue(logs.events().size() <= 2);
            assertTrue(logs.messages().getFirst().endsWith(" spans were dropped in the last minute: "
                    + "the trace endpoint did not take them. Check the trace endpoint."));
        }
    }

    private static int count(String message) {
        return Integer.parseInt(message.substring(0, message.indexOf(' ')));
    }

    /** `Spans` with the real exporter, and a clock that lets a batch go at once. */
    private static final class Exported implements AutoCloseable {

        final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        final Meters meters = new Meters();
        final Spans spans;

        Exported(String endpoint) {
            Spans.to(endpoint, 0, new Meters(), "n").close();
            spans = new Spans(1, Spans.exporter(endpoint), meters, "node-1", clock::get, () -> 0);
        }

        double seconds() throws InterruptedException {
            end(spans, 3);
            long start = System.nanoTime();
            clock.addAndGet(SpanQueue.PERIOD.toNanos());
            LogQueueTest.await(() -> spans.waiting() == 0);
            return (System.nanoTime() - start) / 1e9;
        }

        double dropped() {
            return Scrape.of(meters).value(DROPPED);
        }

        @Override
        public void close() {
            spans.close();
            meters.close();
        }
    }

    // TST-011 U-12: over HTTP, with and without a path; the log names the endpoint without its secrets.
    @Test
    void sendsBatchesOverHttp() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                received.add(exchange.getRequestURI() + " "
                        + new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains("api.Search"));
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        String host = "127.0.0.1:" + server.getAddress().getPort();
        try (CapturedLogs logs = new CapturedLogs(Spans.class)) {
            for (String url : List.of("http://" + host, "http://" + host + "/", "http://" + host + "/otlp/x",
                    "http://marker-user:marker-word@" + host + "/y?key=marker-query")) {
                try (Exported traces = new Exported(url)) {
                    traces.seconds();
                    assertEquals(0, traces.dropped(), url);
                }
            }
            assertEquals(List.of("/v1/traces true", "/v1/traces true", "/otlp/x true",
                    "/y?key=marker-query true"), received);
            assertEquals("Traces go to http://" + host + "/y", logs.messages().get(6));
            assertEquals("artemis.observability.trace-endpoint uses http, so traces are sent without encryption. "
                    + "Use https unless the collector runs on this host.", logs.messages().get(7));
            assertTrue(logs.messages().stream().noneMatch(m -> m.contains("marker")), logs.messages().toString());
        } finally {
            server.stop(0);
        }
    }

    // TST-011 U-12: nothing listens; and an endpoint that takes the connection and never answers.
    @Test
    void givesUpAnEndpointThatDoesNotAnswer() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            int closedPort;
            try (ServerSocket gone = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                closedPort = gone.getLocalPort();
            }
            try (Exported traces = new Exported("http://127.0.0.1:" + closedPort)) {
                assertTrue(traces.seconds() < 9);
                assertEquals(3, traces.dropped());
            }
            try (Exported traces = new Exported("http://127.0.0.1:" + silent.getLocalPort())) {
                double seconds = traces.seconds();
                assertTrue(seconds > 9.5 && seconds < 11.5, seconds + " s");
                assertEquals(3, traces.dropped());
            }
        }
    }

    // TST-011 U-12: a certificate that the default trust store does not accept.
    @Test
    void refusesAnEndpointItCannotTrust(@TempDir Path directory) throws Exception {
        Path store = directory.resolve("store.p12");
        String word = "for-this-test";
        int made = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "a", "-keyalg", "EC", "-dname", "CN=localhost", "-ext",
                "san=ip:127.0.0.1", "-keystore", store.toString(), "-storepass", word, "-storetype", "PKCS12")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        assertEquals(0, made);
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, word.toCharArray());
        }
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keys, word.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(factory.getKeyManagers(), null, null);
        HttpsServer server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        List<String> received = new CopyOnWriteArrayList<>();
        server.createContext("/", exchange -> {
            received.add(exchange.getRequestURI().toString());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (Exported traces = new Exported("https://127.0.0.1:" + server.getAddress().getPort())) {
            traces.seconds();
            assertEquals(3, traces.dropped());
            assertTrue(received.isEmpty());
        } finally {
            server.stop(0);
        }
    }

    // TST-011 U-12, REQ-016 AC3: no user name, password or query, also where the password holds ? or #.
    @Test
    void showsAnEndpointWithoutItsSecrets() {
        assertEquals("http://…", TraceEndpoint.withoutSecrets("http://user:pa?ss@host:4318"));
        assertEquals("http://…", TraceEndpoint.withoutSecrets("http://user:pa#ss@host:4318"));
        assertEquals("http://…", TraceEndpoint.withoutSecrets("http://user:12?x@host"));
        assertEquals("http://…", TraceEndpoint.withoutSecrets("http://user:p\n?\nss@host"));
        assertEquals("…", TraceEndpoint.withoutSecrets("user:pa?ss@host"));
        assertEquals("host", TraceEndpoint.withoutSecrets("user:pa://ss@host"));
        assertEquals("http://host", TraceEndpoint.withoutSecrets("http://user:pa/ss@host"));
        assertEquals("https://host/p", TraceEndpoint.withoutSecrets("https://host/p?\nkey=x"));
        assertEquals("https://host:4318/p", TraceEndpoint.withoutSecrets("https://host:4318/p?key=x#y"));
        assertEquals("https://host/p", TraceEndpoint.withoutSecrets("https://u:p@host/p?a=b"));
        assertEquals("ftp://host", TraceEndpoint.withoutSecrets("ftp://u:p@w@host"));
        assertEquals("host", TraceEndpoint.withoutSecrets("u:p@host"));
        assertFalse(TraceEndpoint.isEncrypted("http://https:1"));
        assertTrue(TraceEndpoint.isEncrypted("HTTPS://h"));
    }
}
