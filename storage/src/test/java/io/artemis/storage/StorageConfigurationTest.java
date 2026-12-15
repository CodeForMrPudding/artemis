package io.artemis.storage;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
