package io.artemis.observability;

import java.util.Objects;

import org.slf4j.MDC;

/**
 * The request that a thread works for: its request id and its place in the trace (DES-011). While a
 * piece of work runs in it, every log line of that thread carries the request id, and the ids of the
 * trace when the request is sampled.
 *
 * <p>A context never changes. Work that moves to another thread takes it along with {@link #carry}, or
 * runs in it with {@link #run}. {@link Spans} makes contexts.
 */
public final class RequestContext {

    private static final ScopedValue<RequestContext> CURRENT = ScopedValue.newInstance();

    private final String requestId;
    private final String traceId;
    private final String spanId;
    private final boolean sampled;
    /** The one span object of a request that is not sampled (DES-011). */
    private final Span noSpan = new NoSpan(this);

    /** @param requestId null when a peer sent none that is valid; so are the trace's ids */
    RequestContext(String requestId, String traceId, String spanId, boolean sampled) {
        this.requestId = requestId;
        this.traceId = traceId;
        this.spanId = spanId;
        this.sampled = sampled;
    }

    /** The context this thread runs in, or null outside a request. */
    public static RequestContext current() {
        return CURRENT.isBound() ? CURRENT.get() : null;
    }

    /** The request id, or null when a peer sent none that is valid. */
    public String requestId() {
        return requestId;
    }

    /** Whether the request is traced. */
    public boolean sampled() {
        return sampled;
    }

    /** A span that records nothing, in this context. */
    Span noSpan() {
        return noSpan;
    }

    String traceId() {
        return traceId;
    }

    String spanId() {
        return spanId;
    }

    /** Runs {@code work} on this thread in this context. */
    public void run(Runnable work) {
        Objects.requireNonNull(work, "work");
        call(() -> {
            work.run();
            return null;
        });
    }

    /** Runs {@code work} on this thread in this context, and gives its result or its exception. */
    public <T, X extends Throwable> T call(ScopedValue.CallableOp<? extends T, X> work) throws X {
        Objects.requireNonNull(work, "work");
        String oldRequest = put(LogLine.REQUEST_ID, requestId);
        String oldTrace = put(LogLine.TRACE_ID, sampled ? traceId : null);
        String oldSpan = put(LogLine.SPAN_ID, sampled ? spanId : null);
        try {
            return ScopedValue.where(CURRENT, this).call(work);
        } finally {
            put(LogLine.REQUEST_ID, oldRequest);
            put(LogLine.TRACE_ID, oldTrace);
            put(LogLine.SPAN_ID, oldSpan);
        }
    }

    private static String put(String key, String value) {
        String old = MDC.get(key);
        if (value != null) {
            MDC.put(key, value);
        } else if (old != null) {
            MDC.remove(key);
        }
        return old;
    }

    /** {@code work} that runs in the context of the calling thread, wherever it runs; the same outside a request. */
    public static Runnable carry(Runnable work) {
        Objects.requireNonNull(work, "work");
        RequestContext context = current();
        return context == null ? work : () -> context.run(work);
    }

    /** Holds the context and records nothing. */
    private record NoSpan(RequestContext context) implements Span {

        @Override
        public Span set(SpanAttribute attribute, String value) {
            return this;
        }

        @Override
        public Span set(SpanAttribute attribute, long value) {
            return this;
        }

        @Override
        public void end() {
        }

        @Override
        public String toString() {
            return "NoSpan";
        }
    }
}
