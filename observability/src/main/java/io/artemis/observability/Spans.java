package io.artemis.observability;

import java.net.URI;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;

import io.grpc.Metadata;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts the spans of requests and carries the request between nodes (DES-011). The node that receives a
 * request decides once whether it is traced; other nodes follow. Safe from several threads.
 *
 * <p>A request that is not sampled creates no span objects: {@link #start} gives a shared one that does
 * nothing. With the endpoint empty no request is sampled, and no span is recorded.
 */
public final class Spans implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Spans.class);

    /** The library writes failures, with the URL, to standard error on its own; this module counts them. */
    private static final java.util.logging.Logger LIBRARY_LOG = java.util.logging.Logger.getLogger("io.opentelemetry");

    static final Metadata.Key<String> REQUEST_ID_KEY =
            Metadata.Key.of("artemis-request-id", Metadata.ASCII_STRING_MARSHALLER);
    static final Metadata.Key<String> TRACE_PARENT_KEY =
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);

    private static final int REQUEST_ID_LENGTH = 26;
    private static final int TRACE_PARENT_LENGTH = 55;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** Outside a request there is nothing to trace or carry. */
    private static final Span OUTSIDE = new RequestContext(null, null, null, false).noSpan();

    private final double sampleRate;
    private final DoubleSupplier random;
    private final SpanQueue queue;
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    /** @param exporter null when no span leaves the node */
    Spans(double sampleRate, SpanExporter exporter, Meters meters, String nodeId, LongSupplier clock,
            DoubleSupplier random) {
        this.sampleRate = sampleRate;
        this.random = random;
        if (exporter == null) {
            queue = null;
            provider = null;
            tracer = null;
            meters.counterFrom("artemis_trace_spans_dropped_total", () -> 0);
        } else {
            queue = new SpanQueue(exporter, clock);
            provider = SdkTracerProvider.builder()
                    .setResource(Resource.getDefault().toBuilder().put("service.name", "artemis")
                            .put("service.instance.id", nodeId).build())
                    .setSampler(Sampler.alwaysOn()).addSpanProcessor(queue).build();
            tracer = provider.get("io.artemis");
            meters.counterFrom("artemis_trace_spans_dropped_total", queue::dropped);
        }
    }

    /**
     * Traces a fraction of the requests to an endpoint that takes OTLP over HTTP.
     *
     * @param endpoint empty, or an {@code http} or {@code https} URL; without a path, the standard path
     *        {@code /v1/traces} is added
     */
    static Spans to(String endpoint, double sampleRate, Meters meters, String nodeId) {
        SpanExporter exporter = null;
        if (!endpoint.isEmpty()) {
            LIBRARY_LOG.setLevel(java.util.logging.Level.OFF);
            exporter = exporter(endpoint);
            LOG.info("Traces go to {}", TraceEndpoint.withoutSecrets(endpoint));
            if (!TraceEndpoint.isEncrypted(endpoint)) {
                LOG.atWarn().addKeyValue("event", "Trace endpoint not encrypted")
                        .log("artemis.observability.trace-endpoint uses http, so traces are sent without encryption. "
                                + "Use https unless the collector runs on this host.");
            }
        }
        return new Spans(sampleRate, exporter, meters, nodeId, System::nanoTime,
                () -> ThreadLocalRandom.current().nextDouble());
    }

    static SpanExporter exporter(String endpoint) {
        String url = TraceEndpoint.withLowerCaseScheme(endpoint);
        URI uri = URI.create(url);
        String path = uri.getRawPath();
        String target = path == null || path.isEmpty() || path.equals("/")
                ? uri.getScheme() + "://" + uri.getRawAuthority() + "/v1/traces"
                        + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())
                : url;
        // No retry: a batch gets 10 s in all, and what fails is counted (DES-011).
        return OtlpHttpSpanExporter.builder().setEndpoint(target).setTimeout(SpanQueue.TIMEOUT)
                .setConnectTimeout(SpanQueue.TIMEOUT).setRetryPolicy(null).build();
    }

    /**
     * Starts a request on the node that receives it, and decides whether it is traced. What the client
     * sent plays no part in it.
     *
     * @param requestId the request id of DES-001
     * @param operation an operation of UX-001 or UX-002, which names the span {@code api.<operation>}
     * @throws IllegalArgumentException when either is not of its form
     */
    public Span startRequest(String requestId, String operation) {
        if (!isRequestId(Objects.requireNonNull(requestId, "requestId"))) {
            throw new IllegalArgumentException("request id has " + requestId.length()
                    + " characters or others than base32, must be " + REQUEST_ID_LENGTH + " of base32");
        }
        if (!MetricCatalogue.OPERATIONS.contains(Objects.requireNonNull(operation, "operation"))) {
            throw new IllegalArgumentException("operation is not one of UX-001 or UX-002");
        }
        if (tracer == null || random.getAsDouble() >= sampleRate) {
            ThreadLocalRandom ids = ThreadLocalRandom.current();
            return new RequestContext(requestId, hex(ids.nextLong() | 1) + hex(ids.nextLong()),
                    hex(ids.nextLong() | 1), false).noSpan();
        }
        return new Recorded(tracer.spanBuilder("api." + operation).setNoParent().startSpan(), requestId)
                .set(SpanAttribute.REQUEST_ID, requestId);
    }

    /**
     * Starts a span inside the request of this thread. Outside a request, or in one that is not sampled,
     * the span does nothing.
     */
    public Span start(SpanKind kind) {
        Objects.requireNonNull(kind, "kind");
        RequestContext parent = RequestContext.current();
        if (parent == null) {
            return OUTSIDE;
        }
        if (tracer == null || !parent.sampled()) {
            return parent.noSpan();
        }
        SpanContext remote = SpanContext.create(parent.traceId(), parent.spanId(), TraceFlags.getSampled(),
                TraceState.getDefault());
        return new Recorded(tracer.spanBuilder(kind.spanName())
                .setParent(Context.root().with(io.opentelemetry.api.trace.Span.wrap(remote))).startSpan(),
                parent.requestId());
    }

    /** Writes the request of this thread into the metadata of a call to another node; nothing outside a request. */
    public void write(Metadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        RequestContext context = RequestContext.current();
        if (context == null) {
            return;
        }
        metadata.discardAll(REQUEST_ID_KEY);
        metadata.discardAll(TRACE_PARENT_KEY);
        if (context.requestId() != null) {
            metadata.put(REQUEST_ID_KEY, context.requestId());
        }
        if (context.traceId() != null) {
            metadata.put(TRACE_PARENT_KEY, "00-" + context.traceId() + "-" + context.spanId()
                    + (context.sampled() ? "-01" : "-00"));
        }
    }

    /**
     * The request that another node sent with a call. A value of the wrong form or length is left out, and
     * the call goes on without it.
     *
     * <p>Call this only for calls on the node port from a member (DES-010). A client's values are never
     * read: a request on the client port begins with {@link #startRequest}.
     */
    public RequestContext readFromMember(Metadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        String requestId = metadata.get(REQUEST_ID_KEY);
        if (requestId != null && !isRequestId(requestId)) {
            requestId = null;
        }
        String trace = metadata.get(TRACE_PARENT_KEY);
        if (trace == null || !isTraceParent(trace)) {
            return new RequestContext(requestId, null, null, false);
        }
        boolean sampled = (Character.digit(trace.charAt(54), 16) & 1) == 1;
        return new RequestContext(requestId, trace.substring(3, 35), trace.substring(36, 52), sampled);
    }

    private static boolean isRequestId(String value) {
        if (value.length() != REQUEST_ID_LENGTH) {
            return false;
        }
        for (int i = 0; i < REQUEST_ID_LENGTH; i++) {
            char c = value.charAt(i);
            if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '2' && c <= '7')) {
                return false;
            }
        }
        return true;
    }

    /** The form of W3C Trace Context, version 00: {@code 00-<32 hex>-<16 hex>-<2 hex>}, ids not all zeros. */
    private static boolean isTraceParent(String value) {
        return value.length() == TRACE_PARENT_LENGTH && value.startsWith("00-") && value.charAt(35) == '-'
                && value.charAt(52) == '-' && isHex(value, 3, 35) && isHex(value, 36, 52) && isHex(value, 53, 55)
                && !isZero(value, 3, 35) && !isZero(value, 36, 52);
    }

    private static boolean isHex(String value, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = value.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isZero(String value, int from, int to) {
        for (int i = from; i < to; i++) {
            if (value.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }

    private static String hex(long value) {
        char[] text = new char[16];
        for (int i = 0; i < 16; i++) {
            text[i] = HEX[(int) (value >>> (60 - 4 * i)) & 0xf];
        }
        return new String(text);
    }

    int waiting() {
        return queue == null ? 0 : queue.waiting();
    }

    /** Ends the export; spans that still wait are lost, as they are when the process dies (DES-011). */
    @Override
    public void close() {
        if (provider != null) {
            provider.shutdown();
        }
    }

    private static final class Recorded implements Span {

        private final io.opentelemetry.api.trace.Span span;
        private final RequestContext context;

        Recorded(io.opentelemetry.api.trace.Span span, String requestId) {
            this.span = span;
            this.context = new RequestContext(requestId, span.getSpanContext().getTraceId(),
                    span.getSpanContext().getSpanId(), true);
        }

        @Override
        public Span set(SpanAttribute attribute, String value) {
            if (value != null) {
                span.setAttribute(attribute.key(), value);
            }
            return this;
        }

        @Override
        public Span set(SpanAttribute attribute, long value) {
            span.setAttribute(attribute.key(), value);
            return this;
        }

        @Override
        public RequestContext context() {
            return context;
        }

        @Override
        public void end() {
            span.end();
        }
    }
}
