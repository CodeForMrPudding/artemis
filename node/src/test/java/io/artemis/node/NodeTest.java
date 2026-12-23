package io.artemis.node;

import io.artemis.observability.NodeIdentity;
import io.artemis.observability.Readiness;
import io.artemis.storage.StorageConfiguration;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NodeTest implements TestPropertyProvider {

    @Inject
    EmbeddedServer server;

    @Inject
    StorageConfiguration storageConfig;

    @Inject
    NodeIdentity identity;

    @Inject
    Readiness readiness;

    private final int port = freePort();

    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Map<String, String> getProperties() {
        return Map.of("artemis.monitoring.port", String.valueOf(port));
    }

    @Test
    void startsAndPicksUpStorageConfigFromApplicationYml() {
        assertTrue(server.isRunning());
        assertEquals(Path.of("./data"), storageConfig.dataPath());
    }

    // TST-011 U-14, U-17: the one HTTP server of the node is the monitoring port. CR-010: the default id, and no state yet.
    @Test
    void opensTheMonitoringPortAndIsNotReady() {
        assertEquals(port, server.getPort());
        assertEquals("node-1", identity.id());
        assertFalse(readiness.answer().isReady());
        assertEquals("warming up", readiness.answer().reason());
    }
}
