package io.artemis.observability;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleSupplier;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

/** `Spans` whose batches go into a list, with a clock and a sampling that the test holds. */
final class RecordedSpans implements AutoCloseable, SpanExporter {

    final List<List<SpanData>> batches = new CopyOnWriteArrayList<>();
    final AtomicLong clock = new AtomicLong();
    final Meters meters = new Meters();
    final Spans spans;
    volatile CompletableResultCode answer = CompletableResultCode.ofSuccess();
    volatile Error failure;

    RecordedSpans(double rate, DoubleSupplier random) {
        spans = new Spans(rate, this, meters, "node-1", clock::get, random);
    }

    /** Lets 5 s pass, and gives every span sent so far. */
    List<SpanData> sent() throws InterruptedException {
        clock.addAndGet(SpanQueue.PERIOD.toNanos());
        LogQueueTest.await(() -> spans.waiting() == 0);
        return batches.stream().flatMap(List::stream).toList();
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> batch) {
        if (failure != null) {
            throw failure;
        }
        batches.add(List.copyOf(batch));
        return answer;
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public void close() {
        spans.close();
        meters.close();
    }
}
