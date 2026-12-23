package io.artemis.observability;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the Prometheus text format, so tests compare series and values, not text. */
record Scrape(String text, Map<String, String> types, Map<String, Double> series) {

    static Scrape of(Meters meters) {
        return of(meters.render());
    }

    static Scrape of(byte[] text) {
        return of(new String(text, StandardCharsets.UTF_8));
    }

    static Scrape of(String text) {
        Map<String, String> types = new LinkedHashMap<>();
        Map<String, Double> series = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            if (line.startsWith("# TYPE ")) {
                String[] parts = line.split(" ");
                if (types.put(parts[2], parts[3]) != null) {
                    throw new AssertionError("family twice: " + line);
                }
            } else if (!line.startsWith("#") && !line.isBlank()) {
                int space = line.lastIndexOf(' ');
                String value = line.substring(space + 1);
                if (series.put(line.substring(0, space), Double.valueOf(value.replace("+Inf", "Infinity"))) != null) {
                    throw new AssertionError("series twice: " + line);
                }
            }
        }
        return new Scrape(text, types, series);
    }

    double value(String name) {
        Double value = series.get(name);
        if (value == null) {
            throw new AssertionError("no series " + name);
        }
        return value;
    }

    List<String> seriesOf(String family) {
        return series.keySet().stream().filter(s -> s.equals(family) || s.startsWith(family + "{")).toList();
    }
}
