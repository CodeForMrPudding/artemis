package io.artemis.observability;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

import ch.qos.logback.classic.Level;

/**
 * The lines that wait for standard output, and the one thread that writes them (DES-011). It holds at
 * most 8,192 lines and 16 MiB. Adding a line never waits: a line that does not fit is dropped and
 * counted by its level and the reason.
 *
 * <p>A line counts as waiting until it is written, so a blocked output cannot hold more than the limits.
 */
final class LogQueue implements AutoCloseable {

    static final int MAX_LINES = 8_192;
    static final long MAX_BYTES = 16L << 20;

    static final String[] LEVELS = {"ERROR", "WARN", "INFO", "DEBUG", "TRACE"};
    static final String[] REASONS = {"pressure", "lines", "bytes"};
    private static final int PRESSURE = 0;
    private static final int LINES = 1;
    private static final int BYTES = 2;

    /** The writer looks for lines this often, so a caller need not wake it for each one. */
    private static final long LOOK_NANOS = TimeUnit.MILLISECONDS.toNanos(10);
    /** From this many waiting lines on, a caller wakes the writer. */
    private static final int WAKE_LINES = MAX_LINES / 8;
    private static final int BATCH_CHARS = 64 << 10;
    private static final long REPORT_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final OutputStream out;
    private final LongSupplier clock;
    private final ConcurrentLinkedQueue<LogLine> lines = new ConcurrentLinkedQueue<>();
    /** Waiting lines in the upper 32 bits, their bytes in the lower 32, so both limits hold together. */
    private final AtomicLong waiting = new AtomicLong();
    private final AtomicIntegerArray waitingByLevel = new AtomicIntegerArray(LEVELS.length);
    private final LongAdder[][] dropped = new LongAdder[LEVELS.length][REASONS.length];
    private final Thread writer;
    private volatile String node;
    private volatile boolean writeWithoutNode;
    private volatile boolean closed;
    /** Whether the end of the process has waited its full time already. */
    private volatile boolean gaveUp;

    // Used by the writer thread only.
    private long reported;
    private boolean reportDue;
    private long reportNanos;
    /** Whether the output may end inside a line. */
    private boolean torn;

    /** @param clock nanoseconds as {@link System#nanoTime()}, for the line "Log lines dropped" */
    LogQueue(OutputStream out, LongSupplier clock) {
        this.out = Objects.requireNonNull(out, "out");
        this.clock = Objects.requireNonNull(clock, "clock");
        for (LongAdder[] byReason : dropped) {
            for (int i = 0; i < byReason.length; i++) {
                byReason[i] = new LongAdder();
            }
        }
        writer = Thread.ofPlatform().name("log-writer").daemon().start(this::writeLines);
    }

    /** Sets the node id of every line. Until then lines wait, because each must carry it. */
    void node(String id) {
        node = Objects.requireNonNull(id, "id");
    }

    String node() {
        return node;
    }

    boolean hasNode() {
        return node != null;
    }

    /** Whether a line of this level would be dropped now because the queue is 80% full. */
    boolean underPressure(Level level) {
        long now = waiting.get();
        return level.toInt() <= Level.DEBUG_INT && isPressed(now);
    }

    private static boolean isPressed(long state) {
        return (state >>> 32) * 10 >= MAX_LINES * 8L || (state & 0xffffffffL) * 10 >= MAX_BYTES * 8;
    }

    /** Counts a line that {@link #underPressure} dropped before it was made. */
    void countPressed(Level level) {
        dropped[index(level)][PRESSURE].increment();
    }

    /**
     * Takes the line, or drops and counts it. Never waits.
     *
     * @return whether the queue took it
     */
    boolean add(LogLine line) {
        int level = index(line.level());
        while (true) {
            long old = waiting.get();
            long count = old >>> 32;
            long bytes = old & 0xffffffffL;
            int reason;
            if (count >= MAX_LINES) {
                reason = LINES;
            } else if (bytes + line.bytes() > MAX_BYTES) {
                reason = BYTES;
            } else if (line.level().toInt() <= Level.DEBUG_INT && isPressed(old)) {
                reason = PRESSURE;
            } else {
                if (waiting.compareAndSet(old, old + (1L << 32) + line.bytes())) {
                    waitingByLevel.incrementAndGet(level);
                    lines.add(line);
                    if (count + 1 == WAKE_LINES) {
                        LockSupport.unpark(writer);
                    }
                    return true;
                }
                continue;
            }
            dropped[level][reason].increment();
            return false;
        }
    }

    private static int index(Level level) {
        return switch (level.toInt()) {
            case Level.ERROR_INT -> 0;
            case Level.WARN_INT -> 1;
            case Level.INFO_INT -> 2;
            case Level.DEBUG_INT -> 3;
            default -> 4;
        };
    }

    int waitingLines() {
        return (int) (waiting.get() >>> 32);
    }

    long waitingBytes() {
        return waiting.get() & 0xffffffffL;
    }

    long dropped(int level, int reason) {
        return dropped[level][reason].sum();
    }

    private long droppedInAll() {
        long sum = 0;
        for (LongAdder[] byReason : dropped) {
            for (LongAdder count : byReason) {
                sum += count.sum();
            }
        }
        return sum;
    }

    /**
     * Waits until every line is written, at most {@code limit}; for the end of the process. Lines that
     * are still waiting then are counted as dropped, with the reason {@code lines}. After that a second
     * call does not wait again.
     *
     * @return how many lines were not written
     */
    int flush(Duration limit) {
        writeWithoutNode = true;
        if (gaveUp) {
            return waitingLines();
        }
        long end = System.nanoTime() + limit.toNanos();
        LockSupport.unpark(writer);
        while (waitingLines() > 0 && System.nanoTime() - end < 0) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
        int left = waitingLines();
        if (left > 0) {
            gaveUp = true;
            for (int level = 0; level < LEVELS.length; level++) {
                dropped[level][LINES].add(waitingByLevel.get(level));
            }
        }
        return left;
    }

    private void writeLines() {
        StringBuilder text = new StringBuilder(BATCH_CHARS + (BATCH_CHARS >> 1));
        int[] levels = new int[LEVELS.length];
        while (!closed) {
            if (node == null && !writeWithoutNode) {
                LockSupport.parkNanos(LOOK_NANOS);
                continue;
            }
            int count = 0;
            long bytes = 0;
            try {
                LogLine line;
                while (text.length() < BATCH_CHARS && (line = lines.poll()) != null) {
                    levels[index(line.level())]++;
                    bytes += line.bytes();
                    count++;
                    append(text, line);
                }
                reportDrops(text);
                if (text.isEmpty()) {
                    LockSupport.parkNanos(LOOK_NANOS);
                } else {
                    write(text.toString().getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable e) {
                // Such as no memory. These lines are lost and counted; the writer goes on, or no line comes again.
                for (int level = 0; level < levels.length; level++) {
                    dropped[level][LINES].add(levels[level]);
                }
                LockSupport.parkNanos(LOOK_NANOS);
            }
            for (int level = 0; level < levels.length; level++) {
                waitingByLevel.addAndGet(level, -levels[level]);
                levels[level] = 0;
            }
            waiting.addAndGet(-(((long) count << 32) + bytes));
            text.setLength(0);
        }
    }

    private void append(StringBuilder text, LogLine line) {
        int start = text.length();
        try {
            line.writeTo(text, node);
        } catch (RuntimeException e) {
            // One line that cannot be written must not end the writer.
            text.setLength(start);
            LogLine.own(System.currentTimeMillis(), Level.ERROR, LogQueue.class, null,
                    "A log line could not be written as JSON and is left out. This is a fault in Artemis: "
                            + "report it with this line.", Map.of(), e).writeTo(text, node);
        }
    }

    /** Adds the line "Log lines dropped" of UX-002, at most once a minute, with the drops of that minute. */
    private void reportDrops(StringBuilder text) {
        long all = droppedInAll();
        if (all == reported) {
            return;
        }
        long now = clock.getAsLong();
        if (!reportDue) {
            reportDue = true;
            reportNanos = now;
        } else if (now - reportNanos >= REPORT_NANOS) {
            long count = all - reported;
            LogLine.own(System.currentTimeMillis(), Level.WARN, LogQueue.class, "Log lines dropped",
                    count + " log lines were dropped in the last minute because the log output was too slow. "
                            + "Check the log collector.", Map.of("count", count), null).writeTo(text, node);
            reported = all;
            reportDue = false;
        }
    }

    /**
     * Writes the bytes, and tries again each second when the output fails: the lines go on waiting. The
     * output does not say how much it took, so a new try starts a new line and repeats them all: a torn
     * line may stand before them, and a line may come twice, but none is lost or joined to another.
     */
    private void write(byte[] bytes) {
        while (!closed) {
            try {
                if (torn) {
                    out.write('\n');
                }
                // Stays set when anything but an IOException ends this, so the next batch starts a new line.
                torn = true;
                out.write(bytes);
                out.flush();
                torn = false;
                return;
            } catch (IOException e) {
                LockSupport.parkNanos(RETRY_NANOS);
            }
        }
    }

    /** Ends the writer thread; lines still waiting are lost. */
    @Override
    public void close() {
        closed = true;
        LockSupport.unpark(writer);
    }
}
