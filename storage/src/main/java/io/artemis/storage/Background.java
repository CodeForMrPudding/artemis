package io.artemis.storage;

/**
 * Time and work beside the calling thread. Tests replace it by a clock they set themselves.
 */
interface Background {

    /** The time in nanoseconds, from any fixed start; it never goes back. */
    long nanoTime();

    /** Runs the task soon, on another thread. */
    void execute(Runnable task);

    /** Runs the task on another thread once the delay has passed. */
    void schedule(Runnable task, long delayNanos);

    /** Runs the task on another thread at once, also when every thread of {@link #execute} is busy. */
    void promptly(Runnable task);

    /** Makes the calling thread wait. */
    void pause(long nanos);

    /** Ends the work, and waits for what runs. */
    default void close() {
    }
}
