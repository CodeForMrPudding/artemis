package io.artemis.node;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.artemis.observability.Readiness;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NodeReadinessTest {

    // TST-011 U-14: a change between ready and not ready is logged once, with the reason.
    @Test
    void logsAChangeOnce() {
        Logger logger = (Logger) LoggerFactory.getLogger(NodeReadiness.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            NodeReadiness readiness = new NodeReadiness();
            assertEquals(Readiness.Answer.notReady("warming up"), readiness.answer());
            readiness.publish(Readiness.Answer.notReady("recovering shards: 1 of 2 done"));
            assertEquals(List.of(), lines.list);
            readiness.publish(Readiness.Answer.ready(List.of()));
            readiness.publish(Readiness.Answer.ready(List.of(4L)));
            assertEquals(List.of(4L), readiness.answer().offlineShards());
            readiness.publish(Readiness.Answer.notReady("certificate expired"));
            readiness.publish(Readiness.Answer.notReady("shutting down"));
            assertEquals("shutting down", readiness.answer().reason());
            assertEquals(List.of("The node is ready", "The node is not ready: certificate expired"),
                    lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(lines);
        }
    }
}
