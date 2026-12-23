package io.artemis.observability;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The text of {@code /metrics}. A scrape gets the last text at once; when that text is older than 1 s,
 * the scrape also starts a new render, on a thread of its own and one at a time (DES-011). So neither a
 * slow render nor many scrapes ever hold up a request.
 */
final class MetricsPage implements AutoCloseable {

    static final long MAX_AGE_NANOS = TimeUnit.SECONDS.toNanos(1);

    private static final Logger LOG = LoggerFactory.getLogger(MetricsPage.class);

    private record Page(byte[] text, long startedNanos) {
    }

    private final Supplier<byte[]> source;
    private final LongSupplier clock;
    private final AtomicBoolean rendering = new AtomicBoolean();
    private final AtomicLong renders = new AtomicLong();
    private final RareLog failures;
    private final ExecutorService renderer = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("metrics-render").daemon().factory());
    private volatile Page page;

    /** Renders the first text on the calling thread, so there is one from the start. */
    MetricsPage(Supplier<byte[]> source, LongSupplier clock) {
        this.source = source;
        this.clock = clock;
        this.failures = RareLog.every(Duration.ofHours(1), clock);
        render();
    }

    byte[] text() {
        Page current = page;
        if (clock.getAsLong() - current.startedNanos > MAX_AGE_NANOS && rendering.compareAndSet(false, true)) {
            renderer.execute(() -> {
                try {
                    render();
                } catch (RuntimeException e) {
                    failures.log(heldBack -> LOG.atError().addKeyValue("held_back", heldBack).setCause(e)
                            .log("The metrics could not be rendered; the last ones stay"));
                } finally {
                    rendering.set(false);
                }
            });
        }
        return current.text;
    }

    private void render() {
        long start = clock.getAsLong();
        page = new Page(source.get(), start);
        renders.incrementAndGet();
    }

    long renders() {
        return renders.get();
    }

    @Override
    public void close() {
        renderer.shutdownNow();
    }
}
