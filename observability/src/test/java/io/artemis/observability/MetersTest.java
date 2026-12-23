package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MetersTest {

    private final AtomicLong clock = new AtomicLong();
    private final Meters meters = new Meters(clock::get);

    @AfterEach
    void close() {
        meters.close();
    }

    /** One allowed value for each label. */
    private static String[] someLabels(MetricCatalogue.Family family) {
        List<String> labels = new ArrayList<>();
        for (MetricCatalogue.Label label : family.labels()) {
            labels.add(label.name());
            labels.add(label.values() == null ? "42" : label.values().iterator().next());
        }
        return labels.toArray(String[]::new);
    }

    // TST-011 U-1, REQ-015 AC1: the catalogue in the code is the table of DES-011.
    @Test
    void theCatalogueIsTheTableOfTheDesign() throws IOException {
        Pattern row = Pattern.compile("\\| `(artemis_\\w+)` \\| (counter|gauge|histogram) \\| ([^|]*) \\|.*");
        Map<String, String> design = new TreeMap<>();
        for (String line : Files.readAllLines(
                Path.of("..", "knowledge", "architecture", "designs", "DES-011-observability.md"))) {
            Matcher m = row.matcher(line);
            if (m.matches()) {
                String labels = Pattern.compile("`(\\w+)`").matcher(m.group(3)).results()
                        .map(r -> r.group(1)).collect(Collectors.joining(","));
                design.put(m.group(1), m.group(2) + " " + labels);
            }
        }
        Map<String, String> code = new TreeMap<>();
        MetricCatalogue.FAMILIES.forEach((name, family) -> code.put(name, family.type().name().toLowerCase() + " "
                + family.labels().stream().map(MetricCatalogue.Label::name).collect(Collectors.joining(","))));
        assertEquals(37, design.size());
        assertEquals(design, code);
    }

    // TST-011 U-1, REQ-015 AC1; UX-002: families without samples appear with no values.
    @Test
    void everyMetricAppearsWithItsTypeAndLabels() {
        Scrape before = Scrape.of(meters);
        for (MetricCatalogue.Family family : MetricCatalogue.FAMILIES.values()) {
            assertEquals(family.type().name().toLowerCase(), before.types().get(family.name()), family.name());
            assertTrue(before.seriesOf(family.name()).isEmpty(), family.name());
        }
        for (MetricCatalogue.Family family : MetricCatalogue.FAMILIES.values()) {
            switch (family.type()) {
                case COUNTER -> meters.counter(family.name(), someLabels(family)).add(3);
                case GAUGE -> meters.gauge(family.name(), () -> 7, someLabels(family));
                case HISTOGRAM -> meters.histogram(family.name(), someLabels(family)).record(1_200_000);
            }
        }
        Scrape after = Scrape.of(meters);
        for (MetricCatalogue.Family family : MetricCatalogue.FAMILIES.values()) {
            assertEquals(family.type().name().toLowerCase(), after.types().get(family.name()), family.name());
            String shown = family.type() == MetricCatalogue.Type.HISTOGRAM ? family.name() + "_count" : family.name();
            List<String> series = after.seriesOf(shown);
            assertEquals(1, series.size(), family.name());
            for (MetricCatalogue.Label label : family.labels()) {
                assertTrue(series.getFirst().contains(label.name() + "=\""), series.getFirst());
            }
            double expected = switch (family.type()) {
                case COUNTER -> 3;
                case GAUGE -> 7;
                case HISTOGRAM -> 1;
            };
            assertEquals(expected, after.value(series.getFirst()), family.name());
            assertFalse(after.types().containsKey(family.name() + "_max"), family.name());
        }
        // The families of the catalogue come once each, in both texts.
        assertEquals(before.types().keySet(), after.types().keySet());
    }

    // TST-011 U-1; STD-003 rule 3.
    @Test
    void refusesNamesAndLabelsOutsideTheCatalogue() {
        assertThrows(IllegalArgumentException.class, () -> meters.counter("artemis_other_total"));
        assertThrows(IllegalArgumentException.class, () -> meters.gauge("artemis_requests_total", () -> 1));
        assertThrows(IllegalArgumentException.class, () -> meters.counter("artemis_node_ready"));
        assertThrows(IllegalArgumentException.class,
                () -> meters.histogram("artemis_request_duration_seconds", "operation", "my_collection"));
        assertThrows(IllegalArgumentException.class, () -> meters.histogram("artemis_request_duration_seconds"));
        assertThrows(IllegalArgumentException.class,
                () -> meters.histogram("artemis_request_duration_seconds", "op", "Search"));
        assertThrows(IllegalArgumentException.class,
                () -> meters.counter("artemis_requests_total", "operation", "Search", "operation", "Search"));
        for (String shard : List.of("", "-1", "01", "x", "1 ", "9223372036854775808", "12345678901234567890", "٣")) {
            assertThrows(IllegalArgumentException.class,
                    () -> meters.gauge("artemis_replica_rows", () -> 1, "shard", shard), shard);
        }
        for (String shard : List.of("0", "9223372036854775807")) {
            meters.gauge("artemis_replica_rows", () -> 1, "shard", shard);
        }
        assertThrows(IllegalArgumentException.class,
                () -> meters.counter("artemis_math_fallbacks_total").add(-1));
        assertThrows(NullPointerException.class, () -> meters.counter(null));
    }

    // TST-011 U-1 and U-18: a replica that closes and opens again keeps its metrics.
    @Test
    void givesTheSameCounterEachTimeAndRefusesASecondGauge() {
        meters.counter("artemis_requests_total", "operation", "Search", "code", "OK").increment();
        meters.counter("artemis_requests_total", "code", "OK", "operation", "Search").increment();
        assertEquals(2, Scrape.of(meters).value("artemis_requests_total{code=\"OK\",operation=\"Search\"}"));

        Registration gauge = meters.gauge("artemis_replica_rows", () -> 1, "shard", "7");
        assertThrows(IllegalStateException.class, () -> meters.gauge("artemis_replica_rows", () -> 2, "shard", "7"));
        gauge.close();
        gauge.close();
        assertTrue(Scrape.of(meters).seriesOf("artemis_replica_rows").isEmpty());
        meters.gauge("artemis_replica_rows", () -> 3, "shard", "7");
        gauge.close();
        assertEquals(3, Scrape.of(meters).value("artemis_replica_rows{shard=\"7\"}"));

        meters.counterFrom("artemis_math_fallbacks_total", () -> 5);
        assertThrows(IllegalStateException.class, () -> meters.counterFrom("artemis_math_fallbacks_total", () -> 6));
        assertEquals(5, Scrape.of(meters).value("artemis_math_fallbacks_total"));
    }

    // TST-011 U-8, U-12, U-18, U-19; REQ-015 AC1: the registry alone would let the sources be collected.
    @Test
    void readsEverySourceAfterACollection() throws InterruptedException {
        AtomicLong count = new AtomicLong(1);
        meters.counterFrom("artemis_math_fallbacks_total", () -> count.get());
        meters.gauge("artemis_replica_rows", () -> count.get(), "shard", "1");
        var before = Scrape.of(meters).series().keySet();
        var canary = new java.lang.ref.WeakReference<>(new Object());
        for (int i = 0; i < 100 && canary.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertEquals(null, canary.get(), "no collection ran");
        count.set(101);
        Scrape after = Scrape.of(meters);
        assertEquals(101, after.value("artemis_math_fallbacks_total"));
        assertEquals(101, after.value("artemis_replica_rows{shard=\"1\"}"));
        assertTrue(after.series().keySet().containsAll(before), "a series of the process is gone");
    }

    // TST-011 U-19: a counter must not fall or vanish, so its last value stays.
    @Test
    void keepsTheLastValueOfACounterThatThrows() {
        AtomicLong count = new AtomicLong(7);
        meters.counterFrom("artemis_math_fallbacks_total", () -> {
            if (count.get() < 0) {
                throw new IllegalStateException("marker-key-9");
            }
            return count.get();
        });
        assertEquals(7, Scrape.of(meters).value("artemis_math_fallbacks_total"));
        count.set(-1);
        assertEquals(7, Scrape.of(meters).value("artemis_math_fallbacks_total"));
    }

    // TST-011 U-2; DES-011 Failure handling: the series is left out, and logged once an hour.
    @Test
    void leavesOutAGaugeThatThrows() {
        AtomicLong rows = new AtomicLong(10);
        meters.gauge("artemis_replica_rows", rows::get, "shard", "1");
        meters.gauge("artemis_replica_rows", () -> {
            throw new IllegalStateException("marker-key-9");
        }, "shard", "2");
        meters.gauge("artemis_node_ready", () -> {
            throw new IllegalStateException("marker-key-9");
        });
        try (CapturedLogs logs = new CapturedLogs(Meters.class)) {
            for (int i = 0; i < 3; i++) {
                rows.set(10 + i);
                Scrape scrape = Scrape.of(meters);
                assertEquals(List.of("artemis_replica_rows{shard=\"1\"}"), scrape.seriesOf("artemis_replica_rows"));
                assertEquals(10 + i, scrape.value("artemis_replica_rows{shard=\"1\"}"));
                assertEquals("gauge", scrape.types().get("artemis_node_ready"));
                assertTrue(scrape.seriesOf("artemis_node_ready").isEmpty());
            }
            assertEquals(2, logs.events().size(), "one line for each metric: " + logs.messages());
            clock.addAndGet(Duration.ofHours(1).toNanos() - 1);
            Scrape.of(meters);
            assertEquals(2, logs.events().size());
            clock.addAndGet(1);
            Scrape.of(meters);
            assertEquals(4, logs.events().size());
            assertTrue(logs.messages().stream().noneMatch(m -> m.contains("marker-key-9")));
        }
    }

    // TST-011 U-3, REQ-015 AC1.
    @Test
    void leavesOutPerShardSeriesAboveTheLimit() {
        meters.gauge("artemis_replicas", () -> 5_000, "role", "leader", "state", "whole");
        for (int i = 0; i < 5_000; i++) {
            meters.gauge("artemis_replica_rows", () -> 1, "shard", String.valueOf(i));
            meters.gauge("artemis_replica_bytes", () -> 1, "shard", String.valueOf(i));
        }
        try (CapturedLogs logs = new CapturedLogs(Meters.class)) {
            assertEquals(5_000, Scrape.of(meters).seriesOf("artemis_replica_rows").size());
            assertTrue(logs.events().isEmpty());

            Registration last = meters.gauge("artemis_replica_rows", () -> 1, "shard", "5000");
            for (int i = 0; i < 2; i++) {
                Scrape over = Scrape.of(meters);
                assertTrue(over.seriesOf("artemis_replica_rows").isEmpty());
                assertTrue(over.seriesOf("artemis_replica_bytes").isEmpty());
                assertEquals("gauge", over.types().get("artemis_replica_rows"));
                assertEquals(5_000, over.value("artemis_replicas{role=\"leader\",state=\"whole\"}"));
            }
            assertEquals(List.of("This node holds 5001 replicas, more than 5000; metrics by shard are left out and "
                    + "only totals are shown."), logs.messages());
            clock.addAndGet(Duration.ofDays(1).toNanos());
            Scrape.of(meters);
            assertEquals(2, logs.events().size());

            last.close();
            assertEquals(5_000, Scrape.of(meters).seriesOf("artemis_replica_rows").size());
        }
    }

    // TST-011 U-4: at each edge, one nanosecond below and above it.
    @Test
    void countsTimesInTheRightBuckets() {
        double[] seconds = {0.000025, 0.00005, 0.0001, 0.00025, 0.0005, 0.001, 0.0015, 0.002, 0.003, 0.004, 0.006,
            0.01, 0.02, 0.05, 0.1, 0.5, 1, 5, 30, 60, 600};
        Histogram histogram = meters.histogram("artemis_shard_search_duration_seconds");
        for (double edge : seconds) {
            long nanos = Math.round(edge * 1e9);
            histogram.record(nanos - 1);
            histogram.record(nanos);
            histogram.record(nanos + 1);
        }
        histogram.record(-5);
        Scrape scrape = Scrape.of(meters);
        List<String> buckets = scrape.seriesOf("artemis_shard_search_duration_seconds_bucket");
        assertEquals(seconds.length + 1, buckets.size());
        for (int i = 0; i < seconds.length; i++) {
            String bucket = buckets.get(i);
            double le = Double.parseDouble(bucket.substring(bucket.indexOf("le=\"") + 4, bucket.lastIndexOf('"')));
            assertEquals(seconds[i], le, bucket);
            // The negative time counts as 0; three for each edge before, and two at this one.
            assertEquals(1 + 3 * i + 2, scrape.value(bucket), bucket);
        }
        int all = 3 * seconds.length + 1;
        assertEquals(all, scrape.value("artemis_shard_search_duration_seconds_bucket{le=\"+Inf\"}"));
        assertEquals(all, scrape.value("artemis_shard_search_duration_seconds_count"));
        assertEquals(24, all(scrape, "artemis_shard_search_duration_seconds"));
    }

    private static long all(Scrape scrape, String prefix) {
        return scrape.series().keySet().stream().filter(s -> s.startsWith(prefix)).count();
    }

    // TST-011 U-1, REQ-015 AC1: Micrometer's meters for the process, with the pauses of the Z collector.
    @Test
    void showsTheProcessAndThePausesOfTheCollector() throws InterruptedException {
        Scrape scrape = null;
        for (int i = 0; i < 50; i++) {
            System.gc();
            Thread.sleep(20);
            scrape = Scrape.of(meters);
            if (scrape.types().containsKey("jvm_gc_pause_seconds_max")) {
                break;
            }
        }
        assertTrue(scrape.types().keySet().containsAll(List.of("process_cpu_usage", "jvm_threads_live_threads",
                "jvm_memory_used_bytes", "jvm_gc_pause_seconds", "jvm_gc_pause_seconds_max")),
                scrape.types().keySet().toString());
        assertTrue(scrape.seriesOf("jvm_gc_pause_seconds_count").stream().anyMatch(s -> s.contains("ZGC")),
                scrape.seriesOf("jvm_gc_pause_seconds_count").toString());
    }

    // TST-011 U-7a: totals are exact, and no render shows a torn value.
    @Test
    void countsExactlyWhileRendersRun() throws InterruptedException {
        Counter counter = meters.counter("artemis_requests_total", "operation", "Search", "code", "OK");
        Histogram histogram = meters.histogram("artemis_request_duration_seconds", "operation", "Search");
        int threads = 16;
        int each = 10_000_000 / threads;
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            Thread.ofPlatform().start(() -> {
                for (int i = 0; i < each; i++) {
                    counter.increment();
                    histogram.record(1_200_000);
                }
                done.countDown();
            });
        }
        double last = 0;
        int renders = 0;
        while (done.getCount() > 0) {
            Scrape scrape = Scrape.of(meters);
            double now = scrape.value("artemis_requests_total{code=\"OK\",operation=\"Search\"}");
            assertTrue(now >= last && now <= 10_000_000 && now == Math.rint(now), last + " then " + now);
            double infinite = scrape.value(
                    "artemis_request_duration_seconds_bucket{operation=\"Search\",le=\"+Inf\"}");
            assertEquals(infinite, scrape.value("artemis_request_duration_seconds_count{operation=\"Search\"}"));
            last = now;
            renders++;
        }
        done.await();
        assertTrue(renders > 1);
        Scrape scrape = Scrape.of(meters);
        assertEquals(10_000_000, scrape.value("artemis_requests_total{code=\"OK\",operation=\"Search\"}"));
        assertEquals(10_000_000, scrape.value("artemis_request_duration_seconds_count{operation=\"Search\"}"));
        assertEquals(0, scrape.value("artemis_request_duration_seconds_bucket{operation=\"Search\",le=\"0.001\"}"));
        assertEquals(10_000_000,
                scrape.value("artemis_request_duration_seconds_bucket{operation=\"Search\",le=\"0.0015\"}"));
        assertEquals(12_000, scrape.value("artemis_request_duration_seconds_sum{operation=\"Search\"}"), 0.001);
    }

    // TST-011 U-18, its part with values the test publishes (CR-010).
    @Test
    void showsTheMetricsOfTheGraphAndTheLeases() {
        AtomicLong tail = new AtomicLong();
        AtomicLong memory = new AtomicLong();
        AtomicLong onDisk = new AtomicLong();
        LongAdder hedges = new LongAdder();
        meters.gauge("artemis_index_tail_rows", tail::get, "shard", "12");
        meters.gauge("artemis_index_memory_bytes", memory::get, "shard", "12");
        meters.gauge("artemis_index_vectors_on_disk", onDisk::get, "shard", "12");
        meters.counterFrom("artemis_search_hedges_total", hedges::sum);
        Counter withoutLease = meters.counter("artemis_reads_without_lease_total");
        Histogram held = meters.histogram("artemis_writes_held_seconds");
        tail.set(123_456);
        memory.set(3L << 33);
        onDisk.set(1);
        hedges.add(4);
        withoutLease.add(9);
        held.record(20_000);
        held.record(70_000);
        Scrape scrape = Scrape.of(meters);
        assertEquals(123_456, scrape.value("artemis_index_tail_rows{shard=\"12\"}"));
        assertEquals(3L << 33, scrape.value("artemis_index_memory_bytes{shard=\"12\"}"));
        assertEquals(1, scrape.value("artemis_index_vectors_on_disk{shard=\"12\"}"));
        assertEquals(4, scrape.value("artemis_search_hedges_total"));
        assertEquals(9, scrape.value("artemis_reads_without_lease_total"));
        assertEquals(1, scrape.value("artemis_writes_held_seconds_bucket{le=\"2.5E-5\"}"));
        assertEquals(1, scrape.value("artemis_writes_held_seconds_bucket{le=\"5.0E-5\"}"));
        assertEquals(2, scrape.value("artemis_writes_held_seconds_bucket{le=\"1.0E-4\"}"));
    }

    // TST-011 S-4, its series part: names from a client never become a series.
    @Test
    void doesNotGrowWithInputFromClients() {
        meters.counter("artemis_requests_total", "operation", "Search", "code", "OK").increment();
        int before = MetricCatalogue.FAMILIES.size() + Scrape.of(meters).seriesOf("artemis_requests_total").size();
        for (int i = 0; i < 10_000; i++) {
            String text = "client-text-" + i;
            assertThrows(IllegalArgumentException.class,
                    () -> meters.counter("artemis_requests_total", "operation", text, "code", "OK"));
            assertThrows(IllegalArgumentException.class,
                    () -> meters.counter("artemis_requests_total", "operation", "Search", "code", text));
        }
        Scrape after = Scrape.of(meters);
        assertEquals(before, MetricCatalogue.FAMILIES.size() + after.seriesOf("artemis_requests_total").size());
        assertFalse(after.text().contains("client-text"));
    }
}
