package io.artemis.storage;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/** {@link Background} with a fixed number of threads. Tasks that wait when it closes do not run. */
final class BackgroundThreads implements Background, AutoCloseable {

    private final ScheduledThreadPoolExecutor timer;
    private final ExecutorService workers;
    /** Makes a thread when none is idle. */
    private final ExecutorService prompt = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("storage-prompt-", 0).factory());

    BackgroundThreads(int threads) {
        workers = Executors.newFixedThreadPool(threads, Thread.ofPlatform().daemon().name("storage-", 0).factory());
        timer = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("storage-timer").factory());
        timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    @Override
    public long nanoTime() {
        return System.nanoTime();
    }

    @Override
    public void execute(Runnable task) {
        run(task, workers);
    }

    @Override
    public void promptly(Runnable task) {
        run(task, prompt);
    }

    private static void run(Runnable task, ExecutorService threads) {
        try {
            threads.execute(task);
        } catch (RejectedExecutionException e) {
            if (!threads.isShutdown()) {
                throw e;
            }
        }
    }

    @Override
    public void schedule(Runnable task, long delayNanos) {
        try {
            timer.schedule(() -> execute(task), delayNanos, TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException e) {
            if (!timer.isShutdown()) {
                throw e;
            }
        }
    }

    @Override
    public void pause(long nanos) {
        long end = System.nanoTime() + nanos;
        for (long left = nanos; left > 0; left = end - System.nanoTime()) {
            LockSupport.parkNanos(left);
        }
    }

    @Override
    public void close() {
        timer.shutdown();
        workers.shutdown();
        prompt.shutdown();
        try {
            workers.awaitTermination(1, TimeUnit.MINUTES);
            prompt.awaitTermination(1, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
