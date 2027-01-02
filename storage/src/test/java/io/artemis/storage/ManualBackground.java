package io.artemis.storage;

import java.util.ArrayDeque;
import java.util.PriorityQueue;

/** Time and background work that move only when a test says so, on the thread of the test. */
final class ManualBackground implements Background {

    private record Planned(long due, long order, Runnable task) {
    }

    private final ArrayDeque<Runnable> ready = new ArrayDeque<>();
    private final PriorityQueue<Planned> planned = new PriorityQueue<>((a, b) -> a.due() != b.due()
            ? Long.compare(a.due(), b.due()) : Long.compare(a.order(), b.order()));
    private long now = 1_000_000;
    private long order;
    private long paused;
    /** Callers that wait longer than this in all wait for something that never comes. */
    long mostPaused = Long.MAX_VALUE;
    private boolean running;

    @Override
    public synchronized long nanoTime() {
        return now;
    }

    @Override
    public synchronized void execute(Runnable task) {
        ready.add(task);
    }

    @Override
    public void promptly(Runnable task) {
        execute(task);
    }

    @Override
    public synchronized void schedule(Runnable task, long delayNanos) {
        planned.add(new Planned(now + delayNanos, order++, task));
    }

    @Override
    public synchronized void pause(long nanos) {
        now += nanos;
        paused += nanos;
        if (paused > mostPaused) {
            throw new AssertionError("callers waited " + paused / 1_000_000 + " ms");
        }
    }

    /** How long callers were made to wait in all. */
    synchronized long paused() {
        return paused;
    }

    /** How much work is planned for later. */
    synchronized int planned() {
        return planned.size();
    }

    /** How much work waits for a thread. */
    synchronized int waiting() {
        return ready.size();
    }

    /** Runs all work that is ready, and what it adds. */
    void run() {
        running = true;
        try {
            for (Runnable task = next(); task != null; task = next()) {
                task.run();
            }
        } finally {
            running = false;
        }
    }

    /** Whether background work runs now, and not a call of the test. */
    boolean isRunning() {
        return running;
    }

    private synchronized Runnable next() {
        while (!planned.isEmpty() && planned.peek().due() <= now) {
            ready.add(planned.poll().task());
        }
        return ready.poll();
    }

    /** Moves the time on, and runs each planned task when it is due. */
    void advance(long nanos) {
        long end = nanoTime() + nanos;
        run();
        while (true) {
            synchronized (this) {
                if (planned.isEmpty() || planned.peek().due() > end) {
                    now = end;
                    break;
                }
                now = Math.max(now, planned.peek().due());
            }
            run();
        }
        run();
    }

    /** Moves the time on, and runs nothing. */
    synchronized void passTime(long nanos) {
        now += nanos;
    }
}
