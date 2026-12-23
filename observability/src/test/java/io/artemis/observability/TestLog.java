package io.artemis.observability;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A log of its own: real loggers, the real appender's work and queue, and an output the test holds. */
final class TestLog implements AutoCloseable {

    static final ObjectMapper JSON = new ObjectMapper();

    /** An output that can be blocked, as a full pipe is. */
    static final class Output extends OutputStream {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private volatile CountDownLatch gate = new CountDownLatch(0);

        void block() {
            gate = new CountDownLatch(1);
        }

        void unblock() {
            gate.countDown();
        }

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            try {
                gate.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            synchronized (bytes) {
                bytes.write(b, off, len);
            }
        }

        String text() {
            synchronized (bytes) {
                return bytes.toString(StandardCharsets.UTF_8);
            }
        }
    }

    final Output out = new Output();
    final AtomicLong clock = new AtomicLong();
    final LogQueue queue = new LogQueue(out, clock::get);
    private final LoggerContext context = new LoggerContext();

    TestLog(Level level) {
        context.setMDCAdapter(MDC.getMDCAdapter() instanceof ch.qos.logback.classic.util.LogbackMDCAdapter mdc
                ? mdc : new ch.qos.logback.classic.util.LogbackMDCAdapter());
        var appender = new UnsynchronizedAppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                LogAppender.append(event, queue);
            }
        };
        appender.setContext(context);
        appender.start();
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        root.setLevel(level);
        root.addAppender(appender);
        context.start();
        LoggerFactory.getLogger(TestLog.class);
    }

    static TestLog withNode(Level level) {
        TestLog log = new TestLog(level);
        log.queue.node("node-1");
        return log;
    }

    org.slf4j.Logger logger(String name) {
        return context.getLogger(name);
    }

    /** Every line written so far, each parsed on its own. */
    List<JsonNode> lines() {
        queue.flush(Duration.ofSeconds(10));
        return out.text().lines().map(JSON::readTree).toList();
    }

    JsonNode onlyLine() {
        List<JsonNode> lines = lines();
        if (lines.size() != 1) {
            throw new AssertionError(lines.size() + " lines: " + lines);
        }
        return lines.getFirst();
    }

    @Override
    public void close() {
        out.unblock();
        queue.close();
        context.stop();
    }
}
