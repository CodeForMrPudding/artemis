package io.artemis.storage;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Something that several users share and that ends after its last one (ADR-004). It starts with one user, its
 * owner. Safe for any number of threads.
 */
abstract class Counted {

    private final AtomicInteger users = new AtomicInteger(1);

    /** Adds a user. False when the last one has gone already; then it may not be used. */
    final boolean hold() {
        while (true) {
            int now = users.get();
            if (now == 0) {
                return false;
            }
            if (users.compareAndSet(now, now + 1)) {
                return true;
            }
        }
    }

    /** Ends one use. The last one ends the thing itself. */
    final void release() {
        int left = users.decrementAndGet();
        if (left == 0) {
            end();
        } else if (left < 0) {
            throw new IllegalStateException("released more often than held");
        }
    }

    /** Gives back what it has. Runs once, on the thread of the last user. */
    abstract void end();
}
