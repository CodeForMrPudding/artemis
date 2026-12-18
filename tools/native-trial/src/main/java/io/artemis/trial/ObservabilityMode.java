package io.artemis.trial;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.JsonEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** The three libraries of ADR-015: Micrometer with Prometheus, OpenTelemetry over OTLP, Logback with JSON. */
final class ObservabilityMode {

    private ObservabilityMode() {
    }

    static boolean run() throws Exception {
        boolean metrics = metrics();
        boolean traces = traces();
        boolean logs = logs();
        return metrics && traces && logs;
    }

    private static boolean metrics() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        Counter.builder("artemis.trial.requests").tag("operation", "search").register(registry).increment(3);
        Timer timer = Timer.builder("artemis.trial.duration")
                .serviceLevelObjectives(Duration.ofMillis(1), Duration.ofMillis(20))
                .register(registry);
        timer.record(Duration.ofMillis(5));
        String text = registry.scrape();
        boolean ok = text.contains("artemis_trial_requests_total{operation=\"search\"} 3.0")
                && text.contains("artemis_trial_duration_seconds_bucket");
        System.out.println("metrics: Prometheus text of " + text.length() + " characters, counter and histogram "
                + (ok ? "present" : "MISSING"));
        return ok;
    }

    private static boolean traces() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AtomicLong bytes = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean named = new java.util.concurrent.atomic.AtomicBoolean();
        HttpServer receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/v1/traces", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                byte[] body = in.readAllBytes();
                bytes.addAndGet(body.length);
                if (new String(body, StandardCharsets.ISO_8859_1).contains("api.Search")) {
                    named.set(true);
                }
            }
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        receiver.start();
        try {
            String endpoint = "http://127.0.0.1:" + receiver.getAddress().getPort() + "/v1/traces";
            OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder().setEndpoint(endpoint).build();
            SdkTracerProvider provider = SdkTracerProvider.builder()
                    .setResource(Resource.create(Attributes.builder().put("service.name", "native-trial").build()))
                    .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                    .build();
            Tracer tracer = provider.get("io.artemis.trial");
            Span span = tracer.spanBuilder("api.Search").startSpan();
            span.setAttribute("shard", 1L);
            span.end();
            provider.forceFlush().join(10, TimeUnit.SECONDS);
            provider.shutdown().join(10, TimeUnit.SECONDS);
        } finally {
            receiver.stop(0);
        }
        boolean ok = requests.get() >= 1 && named.get();
        System.out.println("traces: the receiver got " + requests.get() + " OTLP request(s) of " + bytes.get()
                + " bytes, holding the span api.Search: " + named.get());
        return ok;
    }

    private static boolean logs() {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter());
        context.start();
        JsonEncoder encoder = new JsonEncoder();
        encoder.setContext(context);
        encoder.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
        appender.setContext(context);
        appender.setEncoder(encoder);
        appender.setOutputStream(out);
        appender.start();
        ch.qos.logback.classic.Logger logger = context.getLogger("io.artemis.trial");
        logger.addAppender(appender);
        logger.info("trial line {}", 42);
        appender.stop();
        context.getStatusManager().getCopyOfStatusList().stream()
                .filter(s -> s.getLevel() > ch.qos.logback.core.status.Status.INFO)
                .forEach(s -> System.out.println("logs: logback status: " + s + (s.getThrowable() == null ? "" : " " + s.getThrowable())));
        String text = out.toString(StandardCharsets.UTF_8).trim();
        String[] lines = text.split("\n");
        boolean ok = lines.length == 1 && Json.isValid(lines[0]) && lines[0].contains("\"level\":\"INFO\"");
        System.out.println("logs: " + lines.length + " line(s), valid JSON: " + Json.isValid(lines[0]));
        System.out.println("logs: " + out.size() + " bytes: " + (lines[0].length() > 200 ? lines[0].substring(0, 200) + "..." : lines[0]));
        return ok;
    }
}
