package io.artemis.observability;

import java.lang.management.ManagementFactory;

import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/** Builds the parts of this module once for the node. {@code node} provides {@link Readiness} and {@link NodeIdentity}. */
@Factory
final class ObservabilityFactory {

    @Singleton
    @Bean(preDestroy = "close")
    Meters meters() {
        Meters meters = new Meters();
        meters.gauge("artemis_memory_bytes",
                () -> ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(), "pool", "heap");
        return meters;
    }

    @Singleton
    @Bean(preDestroy = "close")
    Spans spans(ObservabilityConfiguration configuration, Meters meters, NodeIdentity node) {
        return Spans.to(configuration.traceEndpoint(), configuration.sampleRate(), meters, node.id());
    }

    /** Made with the context, not at the first request: its first render must not run on a server thread. */
    @Context
    @Bean(preDestroy = "close")
    @Requires(beans = Readiness.class)
    MetricsPage metricsPage(Meters meters, Readiness readiness) {
        meters.gauge("artemis_node_ready", () -> readiness.answer().isReady() ? 1 : 0);
        return new MetricsPage(meters::render, System::nanoTime);
    }
}
