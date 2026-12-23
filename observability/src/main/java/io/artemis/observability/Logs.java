package io.artemis.observability;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import ch.qos.logback.classic.Level;

/**
 * What {@code node} does with the log itself, beside logging through SLF4J: it gives the node id, writes
 * a failed start, and writes the queue out at the end (DES-011 Logs). Where {@code logback.xml} does not
 * name {@link LogAppender}, as in tests, the log has no queue and nothing waits.
 */
public final class Logs {

    /** How long the end of the process waits for the queue (DES-011). */
    public static final Duration END_LIMIT = Duration.ofSeconds(2);

    private static volatile LogQueue queue;

    private Logs() {
    }

    static void use(LogQueue next) {
        queue = next;
    }

    /** Gives every line its node id, and shows the queue in the metrics. Lines wait until this call. */
    public static void bind(String nodeId, Meters meters) {
        Objects.requireNonNull(nodeId, "nodeId");
        LogQueue current = queue;
        if (current != null) {
            current.node(nodeId);
            publish(current, meters);
        }
    }

    static void publish(LogQueue queue, Meters meters) {
        for (int level = 0; level < LogQueue.LEVELS.length; level++) {
            for (int reason = 0; reason < LogQueue.REASONS.length; reason++) {
                int l = level;
                int r = reason;
                meters.counterFrom("artemis_log_lines_dropped_total", () -> queue.dropped(l, r),
                        "level", LogQueue.LEVELS[l], "reason", LogQueue.REASONS[r]);
            }
        }
        meters.gauge("artemis_memory_bytes", queue::waitingBytes, "pool", "log_queue");
    }

    /**
     * Writes why the node did not start, and everything that waits. Before {@link #bind} the line goes to
     * standard error at once; after it, through the queue, and to standard error when the queue cannot
     * write it in time.
     *
     * @param event the event of UX-002 "Log messages", or null when it is none of them
     * @param error the exception, whose class and stack are written but not its message; or null
     */
    public static void startFailed(String event, String message, Throwable error) {
        startFailed(queue, System.err, event, message, error);
    }

    static void startFailed(LogQueue queue, PrintStream standardError, String event, String message,
            Throwable error) {
        LogLine line = LogLine.own(System.currentTimeMillis(), Level.ERROR, Logs.class, event, message, Map.of(),
                error);
        boolean written = false;
        if (queue != null && queue.hasNode()) {
            written = queue.add(line);
            written &= queue.flush(END_LIMIT) == 0;
        }
        if (!written) {
            writeTo(standardError, line, queue == null ? null : queue.node());
            if (queue != null) {
                queue.flush(END_LIMIT);
            }
        }
    }

    /** Another thread writes: standard error may be blocked too, and then the process must end without it. */
    private static void writeTo(PrintStream standardError, LogLine line, String node) {
        Thread last = Thread.ofPlatform().name("log-last").daemon().start(() -> {
            StringBuilder text = new StringBuilder();
            line.writeTo(text, node);
            standardError.writeBytes(text.toString().getBytes(StandardCharsets.UTF_8));
            standardError.flush();
        });
        try {
            last.join(END_LIMIT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Writes the queue out, waiting at most {@link #END_LIMIT}; the last step before the process ends.
     *
     * @return how many lines could not be written
     */
    public static int flush() {
        LogQueue current = queue;
        return current == null ? 0 : current.flush(END_LIMIT);
    }
}
