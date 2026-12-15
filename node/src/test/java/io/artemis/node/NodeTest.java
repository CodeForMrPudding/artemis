package io.artemis.node;

import io.artemis.storage.StorageConfiguration;
import io.micronaut.runtime.EmbeddedApplication;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest
class NodeTest {

    @Inject
    EmbeddedApplication<?> application;

    @Inject
    StorageConfiguration storageConfig;

    @Test
    void startsAndPicksUpStorageConfigFromApplicationYml() {
        assertTrue(application.isRunning());
        assertEquals(Path.of("./data"), storageConfig.dataPath());
    }
}
