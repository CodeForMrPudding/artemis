package io.artemis.storage;

import io.artemis.observability.InvalidSettingException;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest
@Property(name = "artemis.storage.data-dir", value = "build/test-data")
class StorageConfigurationTest {

    @Inject
    StorageConfiguration config;

    @Test
    void bindsDataDirFromProperties() {
        assertEquals(Path.of("build/test-data"), config.dataPath());
    }

    @Test
    void fallsBackToDefaultDataDir() {
        try (ApplicationContext ctx = ApplicationContext.run()) {
            assertEquals(Path.of("data"), ctx.getBean(StorageConfiguration.class).dataPath());
        }
    }

    private static StorageConfiguration of(Map<String, Object> settings) {
        try (ApplicationContext context = ApplicationContext.run(settings)) {
            return context.getBean(StorageConfiguration.class);
        }
    }

    @Test
    void theOtherSettingsHaveTheirDefaults() {
        // REQ-014 AC7; UX-002, Storage
        StorageConfiguration settings = of(Map.of());
        assertEquals(SyncPolicy.perWrite(), settings.policy());
        long machine = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory
                .getOperatingSystemMXBean()).getTotalMemorySize();
        assertTrue(Math.abs(settings.memoryBytes() - machine * 0.75) < 10, settings.memoryBytes() + " bytes");
        assertEquals(SyncPolicy.every(Duration.ofMillis(10)),
                of(Map.of("artemis.storage.sync-policy", "interval")).policy());
    }

    @Test
    void theOtherSettingsAreRead() {
        // REQ-014 AC7; UX-002, Storage
        StorageConfiguration settings = of(Map.of("artemis.storage.sync-policy", "interval",
                "artemis.storage.sync-interval-ms", "1000", "artemis.storage.memory-mib", "1024"));
        assertEquals(SyncPolicy.every(Duration.ofSeconds(1)), settings.policy());
        assertEquals(1L << 30, settings.memoryBytes());
    }

    private static void assertRefused(String name, String value, String rule) {
        Throwable error = assertThrows(RuntimeException.class, () -> of(Map.of("artemis.storage." + name, value)));
        while (!(error instanceof InvalidSettingException) && error.getCause() != null) {
            error = error.getCause();
        }
        assertEquals("Setting 'artemis.storage." + name + "' has invalid value '" + value + "': " + rule
                + ". Fix it, then restart.",
                error.getMessage());
    }

    @Test
    void wrongSettingsAreNamedWithTheirRule() {
        // REQ-014 AC7; UX-002, Messages at the start
        assertRefused("data-dir", " ", "it must name a directory");
        assertRefused("sync-policy", "never", "it must be 'per-write' or 'interval'");
        for (String value : new String[]{"0", "1001", "-5", "ten", "1.5"}) {
            assertRefused("sync-interval-ms", value, "it must be a number from 1 to 1000");
        }
        for (String value : new String[]{"1023", "-5", "much", "99999999999999999999"}) {
            assertRefused("memory-mib", value, "it must be a number, and 1024 or more");
        }
    }

    @Test
    void theMemoryIsDividedCompletely() {
        // TST-005 U-28, DES-005 Memory
        long gib = 1L << 30;
        assertEquals(new MemoryShares(gib / 8, gib / 16, gib / 16 * 13), MemoryShares.of(gib));
        assertEquals(new MemoryShares(8 * gib, gib / 4, 64 * gib - 8 * gib - gib / 4), MemoryShares.of(64 * gib));
        for (long bytes : new long[]{gib, gib + 1, 5 * gib - 3, 300 * gib}) {
            MemoryShares shares = MemoryShares.of(bytes);
            assertEquals(bytes, shares.memtables() + shares.logs() + shares.cache());
        }
    }
}
