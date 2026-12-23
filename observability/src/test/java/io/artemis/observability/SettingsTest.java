package io.artemis.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.Test;

class SettingsTest {

    /** Binds the record from a configuration, as the node does. */
    private static <T> T bind(Class<T> type, Map<String, Object> settings) {
        try (ApplicationContext context = ApplicationContext.builder().properties(settings).build()) {
            context.start();
            return context.getBean(type);
        }
    }

    private static String refusal(Class<?> type, String name, Object value) {
        Throwable e = assertThrows(RuntimeException.class, () -> bind(type, Map.of(name, value)),
                name + " = " + value);
        while (e != null && !(e instanceof InvalidSettingException)) {
            e = e.getCause();
        }
        assertTrue(e != null, "not an InvalidSettingException");
        return e.getMessage();
    }

    // TST-011 U-17, REQ-014 AC7: the defaults of UX-002.
    @Test
    void takesTheDefaults() {
        assertEquals(9_090, bind(MonitoringConfiguration.class, Map.of()).portNumber());
        ObservabilityConfiguration traces = bind(ObservabilityConfiguration.class, Map.of());
        assertEquals(0.01, traces.sampleRate());
        assertEquals("", traces.traceEndpoint());
    }

    // TST-011 U-17: ports 0, 1, 65,535, 65,536 and abc.
    @Test
    void checksThePort() {
        for (Object port : List.of(1, 65_535, "443")) {
            assertEquals(Integer.parseInt(port.toString()),
                    bind(MonitoringConfiguration.class, Map.of("artemis.monitoring.port", port)).portNumber());
        }
        for (Object port : List.of(0, 65_536, -1, "abc", "", "99999999999", "1.5", " 80")) {
            assertEquals("Setting 'artemis.monitoring.port' has invalid value '" + port
                    + "': it must be a port from 1 to 65535. Fix it, then restart.",
                    refusal(MonitoringConfiguration.class, "artemis.monitoring.port", port));
        }
    }

    // TST-011 U-17: rates -0.1, 0, 1, 1.1 and abc.
    @Test
    void checksTheRate() {
        String name = "artemis.observability.trace-sample-rate";
        for (Object rate : List.of(0, 1, 0.5, "1.0", "1e-3", 1.0E-5, ".5")) {
            assertEquals(Double.parseDouble(rate.toString()),
                    bind(ObservabilityConfiguration.class, Map.of(name, rate)).sampleRate());
        }
        for (Object rate : List.of(-0.1, 1.1, "abc", "NaN", "Infinity", "", "1e9999", "0x1p-1", "1d")) {
            assertEquals("Setting '" + name + "' has invalid value '" + rate
                    + "': it must be a number from 0 to 1. Fix it, then restart.",
                    refusal(ObservabilityConfiguration.class, name, rate));
        }
    }

    // TST-011 U-17: endpoints empty, http, https and another scheme; a refusal shows no secret.
    @Test
    void checksTheEndpoint() {
        String name = "artemis.observability.trace-endpoint";
        for (String url : List.of("", "http://collector:4318", "https://collector/v1/traces?x=1", "HTTPS://[::1]:1/")) {
            assertEquals(url, bind(ObservabilityConfiguration.class, Map.of(name, url)).traceEndpoint());
        }
        // The exporter takes every endpoint that the rule takes.
        for (String url : List.of("HTTP://collector:4318/x", "Https://collector:4318", "https://collector?x=1")) {
            assertEquals(url, bind(ObservabilityConfiguration.class, Map.of(name, url)).traceEndpoint());
            Spans.exporter(url).close();
        }
        for (String url : List.of("http://user:marker?marker@host:4318", "http://user:marker#marker@host:4318",
                "http://user:marker?\nmarker@host", "user:marker?marker@host", "ftp://marker:marker@host/x?k=marker", "collector:4318", "//host", "http://",
                "http:///path", "https://marker:marker@ho st", "http://otel_collector:4318", "http://host:0", "http://host:65536", "grpc://host")) {
            String message = refusal(ObservabilityConfiguration.class, name, url);
            assertTrue(message.startsWith("Setting '" + name + "' has invalid value '"), message);
            assertTrue(message.endsWith("': it must be empty, or an http or https URL with a valid host name, "
                    + "which has no '_'. Fix it, then restart."), message);
            assertFalse(message.contains("marker"), message);
        }
    }
}
