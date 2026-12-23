package io.artemis.observability;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import org.slf4j.event.KeyValuePair;

/**
 * One line of the log. The calling thread makes it: it formats the message and the fields, cut to
 * their limits, and keeps the frames of a stack. The writer thread turns it into JSON (DES-011).
 *
 * <p>The key {@code event} of a log call names an event of UX-002 "Log messages"; every other key
 * becomes a member of {@code fields}. Messages of exceptions are never kept.
 */
final class LogLine {

    static final int MAX_MESSAGE_BYTES = 8 << 10;
    static final int MAX_FIELDS_BYTES = 4 << 10;
    static final int MAX_ERROR_BYTES = 64 << 10;

    /** What a frame of a stack counts for the limit of the queue (DES-011). */
    static final int FRAME_BYTES = 100;

    static final String REQUEST_ID = "request_id";
    static final String TRACE_ID = "trace_id";
    static final String SPAN_ID = "span_id";

    private static final String OWN_PACKAGE = "io.artemis.";
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    /** A field's value; {@code plain} values are numbers and booleans, written without quotes. */
    private record Value(String text, boolean plain) {
    }

    /** One exception of the error: how it hangs on the one before it, its class, its own frames, and how many
     * more it shares with the one it caused. The shared ones are not kept, so the queue's limit counts all. */
    private record Part(String prefix, String indent, String className, StackTraceElementProxy[] frames, int shared) {
    }

    private final long timeMillis;
    private final Level level;
    private final String logger;
    private final String thread;
    private final String event;
    private final String message;
    private final String requestId;
    private final String traceId;
    private final String spanId;
    private final Map<String, Value> fields;
    private final List<Part> error;
    private final long bytes;

    private LogLine(long timeMillis, Level level, String logger, String thread, String event, String message,
            Map<String, String> context, Map<String, Value> fields, List<Part> error) {
        this.timeMillis = timeMillis;
        this.level = level;
        this.logger = logger;
        this.thread = thread;
        this.event = event;
        this.message = message;
        this.requestId = context.get(REQUEST_ID);
        this.traceId = context.get(TRACE_ID);
        this.spanId = context.get(SPAN_ID);
        this.fields = fields;
        this.error = error;
        long sum = Utf8Cut.length(message);
        for (Map.Entry<String, Value> field : fields.entrySet()) {
            sum += Utf8Cut.length(field.getKey()) + Utf8Cut.length(field.getValue().text());
        }
        for (Part part : error) {
            sum += (long) FRAME_BYTES * part.frames().length;
        }
        this.bytes = sum;
    }

    /** The line of a log call, on the thread that made the call. */
    static LogLine of(ILoggingEvent event) {
        String name = null;
        Map<String, Value> fields = Map.of();
        List<KeyValuePair> pairs = event.getKeyValuePairs();
        if (pairs != null && !pairs.isEmpty()) {
            Map<String, Value> all = new LinkedHashMap<>();
            for (KeyValuePair pair : pairs) {
                if ("event".equals(pair.key)) {
                    name = String.valueOf(pair.value);
                } else {
                    all.put(String.valueOf(pair.key), value(pair.value));
                }
            }
            fields = cut(all);
        }
        String message = event.getFormattedMessage();
        return new LogLine(event.getTimeStamp(), event.getLevel(), event.getLoggerName(), event.getThreadName(), name,
                Utf8Cut.cut(message == null ? "" : message, MAX_MESSAGE_BYTES), event.getMDCPropertyMap(), fields,
                parts(event.getThrowableProxy()));
    }

    /** A line that this module writes itself, such as "Log lines dropped". */
    static LogLine own(long timeMillis, Level level, Class<?> logger, String event, String message,
            Map<String, Long> fields, Throwable error) {
        Map<String, Value> values = new LinkedHashMap<>();
        fields.forEach((key, value) -> values.put(key, value(value)));
        return new LogLine(timeMillis, level, logger.getName(), Thread.currentThread().getName(), event,
                Utf8Cut.cut(message, MAX_MESSAGE_BYTES), Map.of(), values,
                parts(error == null ? null : new ch.qos.logback.classic.spi.ThrowableProxy(error)));
    }

    private static Value value(Object value) {
        try {
            boolean plain = switch (value) {
                case Integer i -> true;
                case Long l -> true;
                case Short s -> true;
                case Byte b -> true;
                case Boolean b -> true;
                case Double d -> Double.isFinite(d);
                case Float f -> Float.isFinite(f);
                case null, default -> false;
            };
            return new Value(String.valueOf(value), plain);
        } catch (RuntimeException e) {
            // The caller logs; a value that cannot be shown must not fail it.
            return new Value(value.getClass().getName() + " cannot be shown", false);
        }
    }

    /** Keeps fields while their names and values fit, cuts the one that does not, and counts the rest. */
    private static Map<String, Value> cut(Map<String, Value> all) {
        long sum = 0;
        for (Map.Entry<String, Value> field : all.entrySet()) {
            sum += Utf8Cut.length(field.getKey()) + Utf8Cut.length(field.getValue().text());
        }
        if (sum <= MAX_FIELDS_BYTES) {
            return all;
        }
        Map<String, Value> kept = new LinkedHashMap<>();
        long left = MAX_FIELDS_BYTES;
        for (Map.Entry<String, Value> field : all.entrySet()) {
            long name = Utf8Cut.length(field.getKey());
            long text = Utf8Cut.length(field.getValue().text());
            if (name + text <= left) {
                kept.put(field.getKey(), field.getValue());
                left -= name + text;
                sum -= name + text;
                continue;
            }
            if (name < left) {
                String start = prefix(field.getValue().text(), left - name);
                sum -= name + Utf8Cut.length(start);
                kept.put(field.getKey(), new Value(start + Utf8Cut.leftOut(sum), false));
            } else {
                kept.put("…", new Value(Utf8Cut.leftOut(sum), false));
            }
            break;
        }
        return kept;
    }

    private static String prefix(String text, long maxBytes) {
        String cut = Utf8Cut.cut(text, (int) maxBytes);
        return cut.substring(0, cut.lastIndexOf('…'));
    }

    private static List<Part> parts(IThrowableProxy error) {
        if (error == null) {
            return List.of();
        }
        List<Part> parts = new ArrayList<>();
        addParts(parts, error, "", "");
        return parts;
    }

    private static void addParts(List<Part> parts, IThrowableProxy error, String prefix, String indent) {
        IThrowableProxy current = error;
        String hangs = prefix;
        while (current != null) {
            StackTraceElementProxy[] frames = current.getStackTraceElementProxyArray();
            int own = frames.length - Math.min(frames.length, Math.max(0, current.getCommonFrames()));
            parts.add(new Part(hangs, indent, current.getClassName(), Arrays.copyOf(frames, own), frames.length - own));
            for (IThrowableProxy suppressed : current.getSuppressed()) {
                addParts(parts, suppressed, "Suppressed: ", indent + "\t");
            }
            current = current.isCyclic() ? null : current.getCause();
            hangs = "Caused by: ";
        }
    }

    Level level() {
        return level;
    }

    /** What the line counts for the limit of the queue: its texts, and 100 bytes for each frame. */
    long bytes() {
        return bytes;
    }

    /**
     * Appends the line as one JSON object with the fields in the order of DES-011, and a line end.
     *
     * @param node the node id, or null before the settings are read
     */
    void writeTo(StringBuilder out, String node) {
        out.append("{\"time\":\"");
        TIME.formatTo(Instant.ofEpochMilli(timeMillis), out);
        out.append('"');
        member(out, "level", level.toString());
        member(out, "node", node);
        member(out, "module", module(logger));
        member(out, "logger", logger);
        member(out, "event", event);
        member(out, "message", message);
        member(out, REQUEST_ID, requestId);
        member(out, TRACE_ID, traceId);
        member(out, SPAN_ID, spanId);
        if (!fields.isEmpty()) {
            out.append(",\"fields\":{");
            String separator = "";
            for (Map.Entry<String, Value> field : fields.entrySet()) {
                out.append(separator);
                quote(out, field.getKey());
                out.append(':');
                if (field.getValue().plain()) {
                    out.append(field.getValue().text());
                } else {
                    quote(out, field.getValue().text());
                }
                separator = ",";
            }
            out.append('}');
        }
        if (!error.isEmpty()) {
            member(out, "error", Utf8Cut.cut(stack(), MAX_ERROR_BYTES));
        }
        member(out, "thread", thread);
        out.append("}\n");
    }

    /** Classes and frames, laid out as Java prints a stack, without any message. */
    private String stack() {
        StringBuilder text = new StringBuilder();
        for (Part part : error) {
            text.append(text.isEmpty() ? "" : "\n").append(part.indent()).append(part.prefix())
                    .append(part.className());
            for (StackTraceElementProxy frame : part.frames()) {
                text.append('\n').append(part.indent()).append("\tat ").append(frame.getStackTraceElement());
            }
            if (part.shared() > 0) {
                text.append('\n').append(part.indent()).append("\t... ").append(part.shared()).append(" more");
            }
        }
        return text.toString();
    }

    /** The module of a logger in {@code io.artemis.<module>}, else {@code library}. */
    static String module(String logger) {
        if (!logger.startsWith(OWN_PACKAGE)) {
            return "library";
        }
        int end = logger.indexOf('.', OWN_PACKAGE.length());
        return end < 0 ? "library" : logger.substring(OWN_PACKAGE.length(), end);
    }

    private static void member(StringBuilder out, String name, String value) {
        if (value != null) {
            out.append(",\"").append(name).append("\":");
            quote(out, value);
        }
    }

    /**
     * Quotes by RFC 8259. Escapes also an unpaired surrogate, which UTF-8 cannot hold, and the three
     * characters above ASCII that some readers take for the end of a line.
     */
    static void quote(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\u0085', '\u2028', '\u2029' -> escape(out, c);
                default -> {
                    if (c < 0x20) {
                        escape(out, c);
                    } else if (!Character.isSurrogate(c)) {
                        out.append(c);
                    } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                            && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(++i));
                    } else {
                        escape(out, c);
                    }
                }
            }
        }
        out.append('"');
    }

    private static void escape(StringBuilder out, char c) {
        out.append("\\u");
        for (int shift = 12; shift >= 0; shift -= 4) {
            out.append(Character.forDigit(c >> shift & 0xf, 16));
        }
    }
}
