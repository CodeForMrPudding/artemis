package io.artemis.storage;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The compactions of one node: how many run at the same time, never two of one shard, and how much all of them
 * write in a second (DES-005, Compaction). Safe for any number of threads.
 */
final class CompactionQueue {

    /**
     * @param threads how many jobs run at the same time, 0 for none at all
     * @param bytesPerSecond how much they write together
     * @param checkNanos how often the waste of a whole shard is checked
     */
    record Limits(int threads, long bytesPerSecond, long checkNanos) {

        static final Limits DEFAULT = new Limits(Math.max(1, Runtime.getRuntime().availableProcessors() / 4),
                200L << 20, 600_000_000_000L);
        static final Limits NONE = new Limits(0, 1, 600_000_000_000L);
    }

    private final Background background;
    private final Limits limits;

    // Guarded by this.
    private final Set<Compactor> waiting = new LinkedHashSet<>();
    /** Those that have a thread, or wait for the background to give them one. */
    private final Set<Compactor> running = new HashSet<>();
    /** Those whose job has begun. */
    private final Set<Compactor> busy = new HashSet<>();
    private long writtenUntil = Long.MIN_VALUE;

    CompactionQueue(Background background, Limits limits) {
        this.background = background;
        this.limits = limits;
    }

    Limits limits() {
        return limits;
    }

    /** Lets a shard look for a job soon. While one runs, it looks again after it. */
    synchronized void request(Compactor shard) {
        if (limits.threads() > 0 && !shard.isStopped()) {
            waiting.add(shard);
            startNext();
        }
    }

    private void startNext() {
        for (var next = waiting.iterator(); running.size() < limits.threads() && next.hasNext(); ) {
            Compactor shard = next.next();
            if (!running.contains(shard)) {
                next.remove();
                running.add(shard);
                background.execute(() -> run(shard));
            }
        }
    }

    private void run(Compactor shard) {
        boolean more = false;
        synchronized (this) {
            busy.add(shard);
        }
        try {
            more = shard.runOne();
        } finally {
            synchronized (this) {
                busy.remove(shard);
                running.remove(shard);
                if (more && !shard.isStopped()) {
                    waiting.add(shard); // Behind the others.
                }
                startNext();
                notifyAll();
            }
        }
    }

    /**
     * Waits until no job of this shard runs. It must be stopped already, so one that begins later does nothing,
     * and one that never gets a thread is not waited for.
     */
    synchronized void awaitEnd(Compactor shard) {
        waiting.remove(shard);
        boolean interrupted = false;
        while (busy.contains(shard)) {
            try {
                wait();
            } catch (InterruptedException e) {
                interrupted = true; // The files of the shard may not be written after it was closed.
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits as long as the limit of bytes in a second asks for. */
    void pace(long bytes) {
        long wait;
        synchronized (this) {
            long now = background.nanoTime();
            long from = Math.max(now, writtenUntil);
            writtenUntil = from + (long) (bytes * 1e9 / limits.bytesPerSecond());
            wait = writtenUntil - now;
        }
        background.pause(wait);
    }
}
