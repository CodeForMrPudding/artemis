package io.artemis.observability;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/** TST-011 P-1, REQ-021 AC2: each update and a line on their own, and a made-up request (CR-010). */
@Tag("performance")
class RequestBenchmark {

    private static final String ID = "ABCDEFGHIJKLMNOPQRSTUVWX27";
    private static final Runnable NOTHING = () -> { };

    @Test
    void theUpdatesStayWithinTheirBudgets() {
        try (Meters meters = new Meters()) {
            Counter counter = meters.counter("artemis_requests_total", "operation", "Search", "code", "OK");
            AtomicLong inFlight = new AtomicLong();
            meters.gauge("artemis_requests_in_flight", inFlight::get);
            Histogram histogram = meters.histogram("artemis_request_duration_seconds", "operation", "Search");
            Bench.report("counter update", Bench.p95(counter::increment, NOTHING, 50_000), 50);
            Bench.report("gauge update", Bench.p95(inFlight::incrementAndGet, NOTHING, 50_000), 50);
            Bench.report("histogram update", Bench.p95(() -> histogram.record(1_200_000), NOTHING, 50_000), 200);
        }
    }

    @Test
    void aLineAndARequestStayWithinTheirBudgets() {
        try (Meters meters = new Meters(); TestLog log = TestLog.withNode(Level.INFO)) {
            Logger logger = log.logger("io.artemis.api.Handler");
            // The queue empties between batches, so no line is dropped, which would be cheaper.
            Runnable drain = () -> {
                while (log.queue.waitingLines() > 2_000) {
                    LockSupport.parkNanos(1_000_000);
                }
            };
            Bench.report("log line on the caller",
                    Bench.p95(() -> logger.info("Search of shard {} took {} us", 12, 900), drain, 4_000), 2_000);

            Counter requests = meters.counter("artemis_requests_total", "operation", "Search", "code", "OK");
            Histogram times = meters.histogram("artemis_request_duration_seconds", "operation", "Search");
            AtomicLong inFlight = new AtomicLong();
            try (RecordedSpans never = new RecordedSpans(0, () -> 0.5);
                    RecordedSpans always = new RecordedSpans(1, () -> 0.5)) {
                Bench.report("request, not sampled",
                        Bench.p95(request(never.spans, logger, requests, times, inFlight), drain, 4_000), 5_000);
                // Three spans each: the queue of 2,048 is emptied after every batch.
                Bench.report("request, sampled",
                        Bench.p95(request(always.spans, logger, requests, times, inFlight), () -> {
                            drain.run();
                            try {
                                always.sent();
                                always.batches.clear();
                            } catch (InterruptedException e) {
                                throw new IllegalStateException(e);
                            }
                        }, 100), 100_000);
                if (always.spans.waiting() != 0 || Scrape.of(always.meters)
                        .value("artemis_trace_spans_dropped_total") != 0) {
                    throw new AssertionError("spans were dropped");
                }
            }
            for (int level = 0; level < LogQueue.LEVELS.length; level++) {
                for (int reason = 0; reason < LogQueue.REASONS.length; reason++) {
                    if (log.queue.dropped(level, reason) != 0) {
                        throw new AssertionError("lines were dropped");
                    }
                }
            }
        }
    }

    private static Runnable request(Spans spans, Logger logger, Counter requests, Histogram times,
            AtomicLong inFlight) {
        return () -> {
            inFlight.incrementAndGet();
            Span request = spans.startRequest(ID, "Search");
            request.context().run(() -> {
                spans.start(SpanKind.QUERY_PLAN).set(SpanAttribute.SHARD_COUNT, 1).end();
                spans.start(SpanKind.QUERY_SHARD).set(SpanAttribute.SHARD_ID, 12).set(SpanAttribute.ATTEMPT, 1)
                        .set(SpanAttribute.OUTCOME, "OK").end();
                logger.info("Search of shard {} took {} us", 12, 900);
            });
            request.set(SpanAttribute.RESULT_CODE, "OK").end();
            requests.increment();
            times.record(1_200_000);
            inFlight.decrementAndGet();
        };
    }
}
