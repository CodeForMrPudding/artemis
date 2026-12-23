package io.artemis.observability;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ended spans that wait for the trace endpoint, and the one thread that sends them every 5 s (DES-011).
 * It holds at most 2,048, those of a batch under way included. Ending a span never waits: a span that
 * does not fit is dropped and counted, and so is a batch that the endpoint does not take within 10 s.
 */
final class SpanQueue implements SpanProcessor {

    static final int MAX_SPANS = 2_048;
    static final Duration PERIOD = Duration.ofSeconds(5);
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final Logger LOG = LoggerFactory.getLogger(SpanQueue.class);
    private static final long REPORT_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final long LOOK_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

    private final SpanExporter exporter;
    private final LongSupplier clock;
    private final ConcurrentLinkedQueue<SpanData> spans = new ConcurrentLinkedQueue<>();
    private final AtomicInteger waiting = new AtomicInteger();
    private final LongAdder full = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final Thread sender;
    private volatile boolean closed;

    // Used by the sender thread only.
    private long reportedFull;
    private long reportedFailed;
    private boolean reportDue;
    private long reportNanos;

    /** @param clock nanoseconds as {@link System#nanoTime()}, for the batches and the line "Traces dropped" */
    SpanQueue(SpanExporter exporter, LongSupplier clock) {
        this.exporter = Objects.requireNonNull(exporter, "exporter");
        this.clock = Objects.requireNonNull(clock, "clock");
        long start = clock.getAsLong();
        sender = Thread.ofPlatform().name("trace-sender").daemon().start(() -> send(start));
    }

    @Override
    public void onStart(Context parent, ReadWriteSpan span) {
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        while (true) {
            int count = waiting.get();
            if (closed || count >= MAX_SPANS) {
                full.increment();
                return;
            }
            if (waiting.compareAndSet(count, count + 1)) {
                spans.add(span.toSpanData());
                return;
            }
        }
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    int waiting() {
        return waiting.get();
    }

    long dropped() {
        return full.sum() + failed.sum();
    }

    private void send(long start) {
        long last = start;
        while (!closed) {
            try {
                long now = clock.getAsLong();
                if (now - last >= PERIOD.toNanos()) {
                    last = now;
                    sendBatch();
                }
                reportDrops();
            } catch (Throwable e) {
                // Such as no memory. The batch is lost and counted; the sender goes on, or no span leaves again.
                LOG.debug("The trace sender failed", e);
            }
            LockSupport.parkNanos(LOOK_NANOS);
        }
    }

    private void sendBatch() {
        List<SpanData> batch = new ArrayList<>();
        SpanData span;
        while (batch.size() < MAX_SPANS && (span = spans.poll()) != null) {
            batch.add(span);
        }
        if (batch.isEmpty()) {
            return;
        }
        boolean taken = false;
        try {
            CompletableResultCode result = exporter.export(batch);
            taken = result.join(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).isSuccess();
        } catch (RuntimeException e) {
            LOG.debug("The trace exporter failed", e);
        } finally {
            if (!taken) {
                failed.add(batch.size());
            }
            waiting.addAndGet(-batch.size());
        }
    }

    /** Logs "Traces dropped" of UX-002, at most once a minute, with the drops of that minute. */
    private void reportDrops() {
        long nowFull = full.sum();
        long nowFailed = failed.sum();
        if (nowFull == reportedFull && nowFailed == reportedFailed) {
            return;
        }
        long now = clock.getAsLong();
        if (!reportDue) {
            reportDue = true;
            reportNanos = now;
        } else if (now - reportNanos >= REPORT_NANOS) {
            long count = nowFull - reportedFull + nowFailed - reportedFailed;
            String reason = nowFailed > reportedFailed ? "the trace endpoint did not take them"
                    : "more spans ended than the queue holds";
            LOG.atWarn().addKeyValue("event", "Traces dropped").addKeyValue("count", count)
                    .log("{} spans were dropped in the last minute: {}. Check the trace endpoint.", count, reason);
            reportedFull = nowFull;
            reportedFailed = nowFailed;
            reportDue = false;
        }
    }

    @Override
    public CompletableResultCode shutdown() {
        closed = true;
        LockSupport.unpark(sender);
        return exporter.shutdown();
    }

    @Override
    public CompletableResultCode forceFlush() {
        return CompletableResultCode.ofSuccess();
    }
}
