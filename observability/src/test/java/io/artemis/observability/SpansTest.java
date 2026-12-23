package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.grpc.Metadata;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.Test;

class SpansTest {

    private static final String ID = "ABCDEFGHIJKLMNOPQRSTUVWX27";
    private static final String TRACE = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    // TST-011 U-10, REQ-015 AC3.
    @Test
    void tracesTheFractionOfRequestsThatTheRateSays() throws Exception {
        for (double rate : new double[] {0, 0.01, 1}) {
            Random random = new Random(42);
            try (RecordedSpans traces = new RecordedSpans(rate, random::nextDouble)) {
                int sampled = 0;
                for (int i = 0; i < 20_000; i++) {
                    Span request = traces.spans.startRequest(ID, "Search");
                    if (request.context().sampled()) {
                        sampled++;
                    } else {
                        // No span objects: one empty span for the whole request.
                        request.context().run(() -> assertSame(request, traces.spans.start(SpanKind.QUERY_PLAN)));
                    }
                }
                if (rate == 0.01) {
                    assertTrue(sampled > 140 && sampled < 260, sampled + " of 20,000");
                } else {
                    assertEquals((int) (rate * 20_000), sampled);
                }
            }
        }
    }

    // TST-011 U-10: no endpoint, no span, also for a request that another node samples.
    @Test
    void recordsNothingWithoutAnEndpoint() {
        try (Meters meters = new Meters(); Spans spans = Spans.to("", 1, meters, "node-1")) {
            Span request = spans.startRequest(ID, "Put");
            assertFalse(request.context().sampled());
            request.set(SpanAttribute.RESULT_CODE, "OK").set(SpanAttribute.ATTEMPT, 1).end();
            Metadata metadata = new Metadata();
            metadata.put(Spans.TRACE_PARENT_KEY, TRACE);
            RequestContext remote = spans.readFromMember(metadata);
            assertTrue(remote.sampled());
            remote.run(() -> {
                assertSame(remote, spans.start(SpanKind.INDEX_SEARCH).context());
                Metadata next = new Metadata();
                spans.write(next);
                assertEquals(TRACE, next.get(Spans.TRACE_PARENT_KEY));
            });
            assertEquals(0, spans.waiting());
            assertEquals(0, Scrape.of(meters).value("artemis_trace_spans_dropped_total"));
        }
    }

    // DES-011 Traces: the spans hang together under one trace, also on another node, with their attributes.
    @Test
    void putsTheSpansOfARequestUnderOneTrace() throws Exception {
        try (RecordedSpans receiving = new RecordedSpans(1, () -> 0.5);
                RecordedSpans replica = new RecordedSpans(0, () -> 0.5)) {
            Span request = receiving.spans.startRequest(ID, "Search").set(SpanAttribute.COLLECTION_ID, 9);
            Metadata metadata = new Metadata();
            request.context().run(() -> {
                receiving.spans.start(SpanKind.QUERY_PLAN).set(SpanAttribute.SHARD_COUNT, 1).end();
                Span attempt = receiving.spans.start(SpanKind.QUERY_SHARD).set(SpanAttribute.SHARD_ID, 12)
                        .set(SpanAttribute.NODE_ASKED, "node-2").set(SpanAttribute.OUTCOME, null);
                attempt.context().run(() -> receiving.spans.write(metadata));
                attempt.end();
            });
            request.set(SpanAttribute.RESULT_CODE, "OK").end();
            request.end();
            replica.spans.readFromMember(metadata).run(() -> {
                assertEquals(ID, RequestContext.current().requestId());
                Span search = replica.spans.start(SpanKind.REPLICATION_SEARCH);
                search.context().run(() -> replica.spans.start(SpanKind.INDEX_SEARCH).end());
                search.end();
            });
            List<SpanData> here = receiving.sent();
            Map<String, SpanData> spans = java.util.stream.Stream.concat(here.stream(), replica.sent().stream())
                    .collect(Collectors.toMap(SpanData::getName, Function.identity()));
            assertEquals(java.util.Set.of("api.Search", "query.plan", "query.shard", "replication.search",
                    "index.search"), spans.keySet());
            assertEquals(1, spans.values().stream().map(SpanData::getTraceId).distinct().count());
            Map<String, String> parents = Map.of("query.plan", "api.Search", "query.shard", "api.Search",
                    "replication.search", "query.shard", "index.search", "replication.search");
            parents.forEach((child, parent) -> assertEquals(spans.get(parent).getSpanId(),
                    spans.get(child).getParentSpanId(), child));
            assertFalse(spans.get("api.Search").getParentSpanContext().isValid());
            var attributes = spans.get("api.Search").getAttributes();
            assertEquals(ID, attributes.get(AttributeKey.stringKey("request_id")));
            assertEquals(9, attributes.get(AttributeKey.longKey("collection_id")));
            assertEquals("OK", attributes.get(AttributeKey.stringKey("result_code")));
            assertEquals(2, spans.get("query.shard").getAttributes().size());
            assertEquals("node-1", spans.get("api.Search").getResource().getAttributes()
                    .get(AttributeKey.stringKey("service.instance.id")));
        }
    }

    // TST-011 U-11: both keys travel for sampled and unsampled requests.
    @Test
    void sendsBothKeysOnEveryCall() {
        for (double rate : new double[] {0, 1}) {
            try (RecordedSpans traces = new RecordedSpans(rate, () -> 0.5)) {
                Metadata metadata = new Metadata();
                traces.spans.write(metadata);
                assertTrue(metadata.keys().isEmpty(), "outside a request");
                // Values that are there already, such as those a client sent, do not travel on.
                metadata.put(Spans.REQUEST_ID_KEY, "client");
                metadata.put(Spans.TRACE_PARENT_KEY, TRACE);
                RequestContext context = traces.spans.startRequest(ID, "Get").context();
                context.run(() -> traces.spans.write(metadata));
                assertEquals(List.of(ID), all(metadata, Spans.REQUEST_ID_KEY));
                String trace = metadata.get(Spans.TRACE_PARENT_KEY);
                assertEquals(1, all(metadata, Spans.TRACE_PARENT_KEY).size());
                assertTrue(trace.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0" + (int) rate), trace);
                RequestContext read = traces.spans.readFromMember(metadata);
                assertEquals(ID, read.requestId());
                assertEquals(rate == 1, read.sampled());
                assertEquals(context.traceId(), read.traceId());
                assertEquals(context.spanId(), read.spanId());
            }
        }
    }

    private static List<String> all(Metadata metadata, Metadata.Key<String> key) {
        List<String> values = new java.util.ArrayList<>();
        metadata.getAll(key).forEach(values::add);
        return values;
    }

    // TST-011 U-11: values of the wrong form or length are dropped, each on its own.
    @Test
    void dropsWrongValuesOfAPeer() {
        try (RecordedSpans traces = new RecordedSpans(0, () -> 0.5)) {
            for (String id : List.of("", "A", ID + "A", ID.substring(1), ID.substring(1) + "0",
                    ID.substring(1) + "\"", ID.substring(1) + "=", "x".repeat(8_000))) {
                RequestContext read = traces.spans.readFromMember(metadata(id, TRACE));
                assertNull(read.requestId(), id);
                assertTrue(read.sampled());
                assertNotNull(read.traceId());
            }
            for (String trace : List.of("", "00", TRACE + "0", TRACE + "-00", TRACE.substring(0, 54),
                    TRACE.replace("00-0af", "01-0af"), TRACE.replace("00-0af", "ff-0af"),
                    TRACE.toUpperCase(), TRACE.replace("-01", "-0g"), TRACE.replace("-b7", "_b7"),
                    "00-" + "0".repeat(32) + "-b7ad6b7169203331-01",
                    "00-0af7651916cd43dd8448eb211c80319c-" + "0".repeat(16) + "-01")) {
                RequestContext read = traces.spans.readFromMember(metadata(ID, trace));
                assertEquals(ID, read.requestId());
                assertNull(read.traceId(), trace);
                assertFalse(read.sampled());
                read.run(() -> {
                    Metadata next = new Metadata();
                    traces.spans.write(next);
                    assertNull(next.get(Spans.TRACE_PARENT_KEY));
                    assertSame(read, traces.spans.start(SpanKind.INDEX_SEARCH).context());
                });
            }
            assertNull(traces.spans.readFromMember(new Metadata()).requestId());
        }
    }

    private static Metadata metadata(String id, String trace) {
        Metadata metadata = new Metadata();
        metadata.put(Spans.REQUEST_ID_KEY, id);
        metadata.put(Spans.TRACE_PARENT_KEY, trace);
        return metadata;
    }

    // TST-011 U-11, REQ-008 AC2: the form of a request id, and the operations of the catalogue.
    @Test
    void refusesARequestThatIsNotOfItsForm() {
        try (RecordedSpans traces = new RecordedSpans(1, () -> 0.5)) {
            assertThrows(IllegalArgumentException.class, () -> traces.spans.startRequest("short", "Search"));
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> traces.spans.startRequest(ID, "marker-1"));
            assertFalse(e.getMessage().contains("marker-1"));
        }
    }

    // TST-011 U-10, REQ-015 AC3: a span belongs to a request.
    @Test
    void startsNothingOutsideARequest() {
        try (RecordedSpans traces = new RecordedSpans(1, () -> 0.5)) {
            Span span = traces.spans.start(SpanKind.REPLICATION_COMMIT);
            span.end();
            assertSame(span, traces.spans.start(SpanKind.INDEX_SEARCH));
            assertEquals(0, traces.spans.waiting());
        }
    }
}
