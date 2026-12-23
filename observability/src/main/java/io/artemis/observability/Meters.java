package io.artemis.observability;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.jvm.JvmGcMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmThreadMetrics;
import io.micrometer.core.instrument.binder.system.ProcessorMetrics;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives every module its counters, gauges and histograms by the names of DES-011, each with the
 * labels it has there. Labels are given as pairs of name and value, in any order.
 *
 * <p>A name the catalogue lacks, a wrong set of labels, or a value outside a label's fixed list
 * throws {@link IllegalArgumentException}, so no text from a client can become a series. Updates and
 * registrations are safe from several threads. Callers keep the counter or histogram they get:
 * looking it up again for each event costs more than the update.
 */
public final class Meters implements AutoCloseable {

    /** Above this many replicas on the node, the families with a series for each are left out (DES-011). */
    static final int MAX_REPLICAS = 5_000;

    private static final Logger LOG = LoggerFactory.getLogger(Meters.class);

    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    private final Map<Series, Registered> registered = new ConcurrentHashMap<>();
    private final Map<String, Integer> shards = new ConcurrentHashMap<>();
    private final Map<String, RareLog> failingSources = new ConcurrentHashMap<>();
    private final RareLog tooManyReplicas;
    private final LongSupplier clock;
    private final JvmGcMetrics collector = new JvmGcMetrics();

    private record Series(String name, List<Tag> tags) {
    }

    /** One registration, equal only to itself: Micrometer's meters are equal when their names and tags are. */
    private static final class Registered {

        private final Meter meter;
        /** Held here because Micrometer holds the source of a counter weakly: a collection would end it. */
        private final Object source;

        Registered(Meter meter, Object source) {
            this.meter = meter;
            this.source = source;
        }
    }

    public Meters() {
        this(System::nanoTime);
    }

    /** With the clock of the rare log lines given, in nanoseconds. */
    Meters(LongSupplier clock) {
        this.clock = clock;
        this.tooManyReplicas = RareLog.every(Duration.ofDays(1), clock);
        new ProcessorMetrics().bindTo(registry);
        new JvmMemoryMetrics().bindTo(registry);
        new JvmThreadMetrics().bindTo(registry);
        collector.bindTo(registry);
    }

    /**
     * The counter with this name and these labels; the same one each time.
     *
     * @throws IllegalArgumentException when the catalogue has no such counter or label value
     */
    public Counter counter(String name, String... labels) {
        MetricCatalogue.Family family = family(name, MetricCatalogue.Type.COUNTER);
        var counter = io.micrometer.core.instrument.Counter.builder(name).description(family.help())
                .tags(tags(family, labels)).register(registry);
        return new Counter() {
            @Override
            public void increment() {
                counter.increment();
            }

            @Override
            public void add(long amount) {
                if (amount < 0) {
                    throw new IllegalArgumentException("amount is " + amount + ", must be 0 or more");
                }
                counter.increment(amount);
            }
        };
    }

    /**
     * A counter whose owner counts for itself, such as in a {@code LongAdder}. {@code total} gives the
     * count since the start, never falls, and never blocks. When it throws, the last value is shown.
     *
     * @throws IllegalArgumentException when the catalogue has no such counter or label value
     * @throws IllegalStateException when the series is registered already
     */
    public void counterFrom(String name, LongSupplier total, String... labels) {
        MetricCatalogue.Family family = family(name, MetricCatalogue.Type.COUNTER);
        Objects.requireNonNull(total, "total");
        List<Tag> tags = tags(family, labels);
        registered.compute(new Series(name, tags), (series, old) -> {
            refuseSecond(series, old);
            Total source = new Total(name, total);
            return new Registered(FunctionCounter.builder(name, source, Total::read)
                    .description(family.help()).tags(tags).register(registry), source);
        });
    }

    /**
     * The histogram of times with this name and these labels; the same one each time.
     *
     * @throws IllegalArgumentException when the catalogue has no such histogram or label value
     */
    public Histogram histogram(String name, String... labels) {
        MetricCatalogue.Family family = family(name, MetricCatalogue.Type.HISTOGRAM);
        Duration[] edges = new Duration[MetricCatalogue.BUCKETS_NANOS.length];
        for (int i = 0; i < edges.length; i++) {
            edges[i] = Duration.ofNanos(MetricCatalogue.BUCKETS_NANOS[i]);
        }
        // A timer, not a summary: Micrometer's summary rounds every value below 1 up to 1 (CR-010).
        Timer timer = Timer.builder(name).description(family.help()).tags(tags(family, labels))
                .serviceLevelObjectives(edges).register(registry);
        return nanos -> timer.record(Math.max(0, nanos), TimeUnit.NANOSECONDS);
    }

    /**
     * Registers a gauge. {@code source} reads a value that its owner published in a volatile field or
     * an atomic; it never reads a file, takes a lock or waits. When it throws, or gives NaN, the series
     * is left out of that render.
     *
     * @return what removes the series again
     * @throws IllegalArgumentException when the catalogue has no such gauge or label value
     * @throws IllegalStateException when the series is registered already
     */
    public Registration gauge(String name, DoubleSupplier source, String... labels) {
        MetricCatalogue.Family family = family(name, MetricCatalogue.Type.GAUGE);
        Objects.requireNonNull(source, "source");
        List<Tag> tags = tags(family, labels);
        Series series = new Series(name, tags);
        Registered gauge = registered.compute(series, (key, old) -> {
            refuseSecond(key, old);
            return new Registered(Gauge.builder(name, () -> read(name, source)).description(family.help())
                    .tags(tags).register(registry), source);
        });
        String shard = family.perShard() ? tags.getFirst().getValue() : null;
        if (shard != null) {
            shards.merge(shard, 1, Integer::sum);
        }
        return () -> registered.computeIfPresent(series, (key, current) -> {
            if (current != gauge) {
                return current;
            }
            // Inside the map's lock for this series, so a new gauge of the same name waits for the removal.
            registry.remove(gauge.meter);
            if (shard != null) {
                shards.computeIfPresent(shard, (id, count) -> count == 1 ? null : count - 1);
            }
            return null;
        });
    }

    private static void refuseSecond(Series series, Registered old) {
        if (old != null) {
            throw new IllegalStateException(series.name() + " " + series.tags() + " is registered already");
        }
    }

    private double read(String name, DoubleSupplier source) {
        try {
            return source.getAsDouble();
        } catch (RuntimeException | LinkageError e) {
            logFailure(name, e, "The source of a gauge failed; its series is left out");
            return Double.NaN;
        }
    }

    private void logFailure(String name, Throwable error, String message) {
        failingSources.computeIfAbsent(name, n -> RareLog.every(Duration.ofHours(1), clock))
                .log(heldBack -> LOG.atWarn().addKeyValue("metric", name).addKeyValue("held_back", heldBack)
                        .setCause(error).log(message));
    }

    /** The source of a counter; when it throws, the last value stays, since a counter never falls. */
    private final class Total {

        private final String name;
        private final LongSupplier source;
        private volatile long last;

        Total(String name, LongSupplier source) {
            this.name = name;
            this.source = source;
        }

        double read() {
            try {
                last = source.getAsLong();
            } catch (RuntimeException | LinkageError e) {
                logFailure(name, e, "The source of a counter failed; its last value is shown");
            }
            return last;
        }
    }

    /** The text of {@code /metrics}: Prometheus text format 0.0.4 in UTF-8 (DES-011). */
    public byte[] render() {
        int replicas = shards.size();
        boolean withShards = replicas <= MAX_REPLICAS;
        if (!withShards) {
            tooManyReplicas.log(heldBack -> LOG.atWarn().addKeyValue("event", "Shard metrics left out")
                    .addKeyValue("replicas", replicas).addKeyValue("limit", MAX_REPLICAS)
                    .log("This node holds {} replicas, more than {}; metrics by shard are left out and only totals "
                            + "are shown.", replicas, MAX_REPLICAS));
        }
        return MetricsText.write(registry.getPrometheusRegistry(), withShards);
    }

    /** Stops listening to the collector. */
    @Override
    public void close() {
        collector.close();
        registry.close();
    }

    private static MetricCatalogue.Family family(String name, MetricCatalogue.Type type) {
        MetricCatalogue.Family family = MetricCatalogue.FAMILIES.get(Objects.requireNonNull(name, "name"));
        if (family == null) {
            throw new IllegalArgumentException("metric " + name + " is not in the catalogue of DES-011");
        }
        if (family.type() != type) {
            throw new IllegalArgumentException("metric " + name + " is a " + family.type() + ", not a " + type);
        }
        return family;
    }

    /** The labels in the order of the catalogue, checked. */
    private static List<Tag> tags(MetricCatalogue.Family family, String... labels) {
        if (labels.length != 2 * family.labels().size()) {
            throw new IllegalArgumentException("metric " + family.name() + " has " + family.labels().size()
                    + " labels, given " + labels.length + " names and values");
        }
        Map<String, String> given = new HashMap<>();
        for (int i = 0; i < labels.length; i += 2) {
            given.put(labels[i], labels[i + 1]);
        }
        List<Tag> tags = new ArrayList<>(family.labels().size());
        for (MetricCatalogue.Label label : family.labels()) {
            String value = given.get(label.name());
            if (value == null || !label.allows(value)) {
                throw new IllegalArgumentException("metric " + family.name() + " has no value '" + value
                        + "' for its label " + label.name());
            }
            tags.add(Tag.of(label.name(), value));
        }
        return List.copyOf(tags);
    }
}
