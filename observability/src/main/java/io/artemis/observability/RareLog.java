package io.artemis.observability;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Logs one kind of event at most once in a period, with the number of events it held back since the
 * line before (DES-011). Safe from several threads; a caller never waits.
 *
 * <p>Make one for each kind of event, and one for each thing it is about when each needs its own line.
 */
public final class RareLog {

    private record State(boolean logged, long lastNanos, long heldBack) {
    }

    private final long periodNanos;
    private final LongSupplier clock;
    private final AtomicReference<State> state = new AtomicReference<>(new State(false, 0, 0));

    private RareLog(long periodNanos, LongSupplier clock) {
        this.periodNanos = periodNanos;
        this.clock = clock;
    }

    /**
     * One line at most in each {@code period}.
     *
     * @throws IllegalArgumentException when the period is not longer than 0
     */
    public static RareLog every(Duration period) {
        return every(period, System::nanoTime);
    }

    /** As {@link #every(Duration)}, with the clock given, in nanoseconds as {@link System#nanoTime()}. */
    public static RareLog every(Duration period, LongSupplier clock) {
        Objects.requireNonNull(period, "period");
        if (period.isNegative() || period.isZero()) {
            throw new IllegalArgumentException("period is " + period + ", must be longer than 0");
        }
        return new RareLog(period.toNanos(), Objects.requireNonNull(clock, "clock"));
    }

    /**
     * Calls {@code line} when no line was written in the last period, with the number of events held
     * back since the last one; otherwise only counts the event.
     */
    public void log(LongConsumer line) {
        Objects.requireNonNull(line, "line");
        long now = clock.getAsLong();
        while (true) {
            State old = state.get();
            boolean due = !old.logged || now - old.lastNanos >= periodNanos;
            State next = due ? new State(true, now, 0) : new State(true, old.lastNanos, old.heldBack + 1);
            if (state.compareAndSet(old, next)) {
                if (due) {
                    line.accept(old.heldBack);
                }
                return;
            }
        }
    }
}
