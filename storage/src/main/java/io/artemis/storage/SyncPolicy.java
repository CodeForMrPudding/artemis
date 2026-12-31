package io.artemis.storage;

import java.time.Duration;
import java.util.Objects;

/**
 * When the log is synced (REQ-009 AC5): before each confirmation, or in the background so that a power
 * loss takes at most one interval of confirmed writes. {@code interval} is zero for the first.
 */
public record SyncPolicy(Duration interval) {

    private static final Duration LARGEST = Duration.ofSeconds(1);

    /**
     * @throws IllegalArgumentException when the interval is neither zero nor 1 to 1,000 ms
     */
    public SyncPolicy {
        Objects.requireNonNull(interval, "interval");
        if (!interval.isZero() && (interval.compareTo(Duration.ofMillis(1)) < 0 || interval.compareTo(LARGEST) > 0)) {
            throw new IllegalArgumentException("sync interval is " + interval.toNanos() + " ns, must be 1 to 1000 ms");
        }
    }

    /** Every write is synced before it is confirmed. The default. */
    public static SyncPolicy perWrite() {
        return new SyncPolicy(Duration.ZERO);
    }

    /** The log is synced in the background, so that a power loss takes at most this much. */
    public static SyncPolicy every(Duration interval) {
        Objects.requireNonNull(interval, "interval");
        if (interval.isZero()) {
            throw new IllegalArgumentException("sync interval is 0 ns, must be 1 to 1000 ms");
        }
        return new SyncPolicy(interval);
    }

    boolean isPerWrite() {
        return interval.isZero();
    }
}
