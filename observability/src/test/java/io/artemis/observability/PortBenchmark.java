package io.artemis.observability;

import java.util.List;
import java.util.Map;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** TST-011 P-2: the largest render, of 37,000 series, and a probe. */
@Tag("performance")
class PortBenchmark {

    private static final List<String> PER_SHARD = MetricCatalogue.FAMILIES.values().stream()
            .filter(MetricCatalogue.Family::perShard).map(MetricCatalogue.Family::name).toList();

    @Test
    void rendersTheMostSeriesThereCanBe() {
        try (Meters meters = new Meters()) {
            for (int shard = 0; shard < Meters.MAX_REPLICAS; shard++) {
                for (int f = 0; f < PER_SHARD.size(); f++) {
                    double value = shard * 1_000_003.0 + f;
                    meters.gauge(PER_SHARD.get(f), () -> value, "shard", String.valueOf(shard));
                }
            }
            for (String operation : MetricCatalogue.OPERATIONS) {
                meters.histogram("artemis_request_duration_seconds", "operation", operation).record(1_200_000);
                for (String code : MetricCatalogue.CODES) {
                    meters.counter("artemis_requests_total", "operation", operation, "code", code).increment();
                }
            }
            for (int warm = 0; warm < 60; warm++) {
                meters.render();
            }
            int series = Scrape.of(meters).series().size();
            long[] samples = new long[100];
            for (int i = 0; i < samples.length; i++) {
                long start = System.nanoTime();
                meters.render();
                samples[i] = System.nanoTime() - start;
            }
            System.out.printf("%,d series, %,d bytes%n", series, meters.render().length);
            if (series < 36_500) {
                throw new AssertionError("only " + series + " series");
            }
            Bench.report("render of /metrics", Bench.at95(samples), 110_000_000);
        }
    }

    @Test
    void answersAProbe() throws Exception {
        int port = PortClient.freePort();
        try (ApplicationContext context = ApplicationContext.builder()
                .properties(Map.of("artemis.monitoring.port", port)).build()) {
            context.registerSingleton(Readiness.class, (Readiness) () -> Readiness.Answer.ready(List.of(1L, 2L)));
            context.registerSingleton(NodeIdentity.class, new NodeIdentity("node-1"));
            context.start();
            context.getBean(EmbeddedServer.class).start();
            String request = PortClient.request("GET", "/health/ready");
            long[] samples = new long[5_000];
            try (PortClient client = new PortClient(port, "127.0.0.1")) {
                for (int round = 0; round < 2; round++) {
                    for (int i = 0; i < samples.length; i++) {
                        long start = System.nanoTime();
                        client.write(request);
                        if (client.answer().status() != 200) {
                            throw new AssertionError("not ready");
                        }
                        samples[i] = System.nanoTime() - start;
                    }
                }
            }
            Bench.report("/health/ready", Bench.at95(samples), 1_000_000);
        }
    }
}
