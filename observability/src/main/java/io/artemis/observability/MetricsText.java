package io.artemis.observability;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.snapshots.GaugeSnapshot;
import io.prometheus.metrics.model.snapshots.GaugeSnapshot.GaugeDataPointSnapshot;
import io.prometheus.metrics.model.snapshots.MetricSnapshot;
import io.prometheus.metrics.model.snapshots.MetricSnapshots;

/**
 * Writes the Prometheus text format 0.0.4, and puts right what Micrometer does other than DES-011 says
 * (CR-010): it leaves out the {@code _max} family that Micrometer adds to each histogram of the
 * catalogue and gauges without a value, and adds the header of a family without samples (UX-002).
 */
final class MetricsText {

    /** The {@code _max} families of the catalogue's histograms; those of the process meters stay. */
    private static final Set<String> MAXIMA = MetricCatalogue.FAMILIES.values().stream()
            .filter(family -> family.type() == MetricCatalogue.Type.HISTOGRAM)
            .map(family -> family.name() + "_max")
            .collect(Collectors.toUnmodifiableSet());

    private static final Set<String> PER_SHARD = MetricCatalogue.FAMILIES.values().stream()
            .filter(MetricCatalogue.Family::perShard)
            .map(MetricCatalogue.Family::name)
            .collect(Collectors.toUnmodifiableSet());

    private static final PrometheusTextFormatWriter WRITER =
            PrometheusTextFormatWriter.builder().setIncludeCreatedTimestamps(false).build();

    private MetricsText() {
    }

    static byte[] write(PrometheusRegistry registry, boolean withShards) {
        Predicate<String> included = name -> !MAXIMA.contains(name) && (withShards || !PER_SHARD.contains(name));
        List<MetricSnapshot> kept = new ArrayList<>();
        Set<String> written = new HashSet<>();
        for (MetricSnapshot snapshot : registry.scrape(included)) {
            MetricSnapshot shown = snapshot instanceof GaugeSnapshot gauge ? withoutMissing(gauge) : snapshot;
            if (!shown.getDataPoints().isEmpty()) {
                kept.add(shown);
                written.add(shown.getMetadata().getPrometheusName());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
        try {
            WRITER.write(out, new MetricSnapshots(kept));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        out.writeBytes(headersWithoutSamples(written).getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static GaugeSnapshot withoutMissing(GaugeSnapshot gauge) {
        List<GaugeDataPointSnapshot> points = gauge.getDataPoints();
        for (GaugeDataPointSnapshot point : points) {
            if (Double.isNaN(point.getValue())) {
                return new GaugeSnapshot(gauge.getMetadata(),
                        points.stream().filter(p -> !Double.isNaN(p.getValue())).toList());
            }
        }
        return gauge;
    }

    private static String headersWithoutSamples(Set<String> written) {
        StringBuilder headers = new StringBuilder();
        for (MetricCatalogue.Family family : MetricCatalogue.FAMILIES.values()) {
            // The library names a counter without its ending "_total".
            String name = family.name();
            String base = family.type() == MetricCatalogue.Type.COUNTER
                    ? name.substring(0, name.length() - "_total".length()) : name;
            if (!written.contains(base)) {
                headers.append("# HELP ").append(name).append(' ').append(family.help()).append('\n')
                        .append("# TYPE ").append(name).append(' ')
                        .append(family.type().name().toLowerCase(Locale.ROOT)).append('\n');
            }
        }
        return headers.toString();
    }
}
