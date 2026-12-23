package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ch.qos.logback.classic.Level;
import io.grpc.Metadata;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;

class RequestContextTest {

    static String requestId(int i) {
        return String.format("%026d", i).replace('0', 'A').replace('1', 'B').replace('8', 'I').replace('9', 'J');
    }

    // TST-011 U-6, REQ-008 AC2, REQ-015 AC2: threads, and another node through its metadata.
    @Test
    void everyLineCarriesItsOwnRequestId() throws Exception {
        try (RecordedSpans traces = new RecordedSpans(0.5, Math::random);
                TestLog log = TestLog.withNode(Level.INFO);
                ExecutorService platform = Executors.newFixedThreadPool(4);
                ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
            Logger api = log.logger("io.artemis.api.Handler");
            Logger index = log.logger("io.artemis.index.Search");
            Logger peer = log.logger("io.artemis.transport.Peer");
            CountDownLatch done = new CountDownLatch(100 * 5);
            for (int r = 0; r < 100; r++) {
                String id = requestId(r);
                virtual.execute(() -> traces.spans.startRequest(id, "Search").context().run(() -> {
                    api.info(id);
                    for (int shard = 0; shard < 4; shard++) {
                        (shard % 2 == 0 ? platform : virtual).execute(RequestContext.carry(() -> {
                            index.info(id);
                            Metadata metadata = new Metadata();
                            traces.spans.write(metadata);
                            platform.execute(() -> {
                                traces.spans.readFromMember(metadata).run(() -> peer.info(id));
                                index.info("no request");
                                done.countDown();
                            });
                        }));
                    }
                    api.info(id);
                    done.countDown();
                }));
            }
            done.await();
            List<JsonNode> lines = log.lines();
            assertEquals(100 * (2 + 4 + 4 + 4), lines.size());
            for (JsonNode line : lines) {
                if (line.get("message").asString().equals("no request")) {
                    assertNull(line.get("request_id"), line.toString());
                    assertNull(line.get("trace_id"), line.toString());
                } else {
                    assertEquals(line.get("message").asString(), line.get("request_id").asString());
                }
            }
            // The trace ids are there exactly for the sampled requests, the same on every line of a request.
            for (int r = 0; r < 100; r++) {
                String id = requestId(r);
                long traceIds = lines.stream().filter(l -> l.get("message").asString().equals(id))
                        .map(l -> l.has("trace_id") ? l.get("trace_id").asString() : "none").distinct().count();
                assertEquals(1, traceIds);
            }
            assertTrue(lines.stream().anyMatch(l -> l.has("trace_id") && l.has("span_id")));
            assertTrue(lines.stream().anyMatch(l -> l.has("request_id") && !l.has("trace_id")));
        }
    }

    // TST-011 U-6, REQ-015 AC2: a pooled thread keeps nothing of the request before.
    @Test
    void givesTheThreadBackItsContext() {
        RequestContext outer = new RequestContext("outer", "t", "s", true);
        RequestContext inner = new RequestContext("inner", "t2", "s2", false);
        assertNull(RequestContext.current());
        outer.run(() -> {
            assertThrows(IllegalStateException.class, () -> inner.run(() -> {
                assertSame(inner, RequestContext.current());
                assertEquals("inner", MDC.get("request_id"));
                assertNull(MDC.get("trace_id"));
                throw new IllegalStateException();
            }));
            assertSame(outer, RequestContext.current());
            assertEquals("outer", MDC.get("request_id"));
            assertEquals("t", MDC.get("trace_id"));
            assertEquals("s", MDC.get("span_id"));
        });
        assertNull(RequestContext.current());
        assertNull(MDC.get("request_id"));
        assertNull(MDC.get("trace_id"));
        Runnable work = () -> { };
        assertSame(work, RequestContext.carry(work));
    }
}
