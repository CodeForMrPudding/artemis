package io.artemis.node;

import io.artemis.observability.NodeIdentity;
import io.micronaut.context.annotation.Factory;
import jakarta.inject.Singleton;

/** The single values that {@code node} passes to other modules (ARCH-001). */
@Factory
final class NodeFactory {

    @Singleton
    NodeIdentity identity(ClusterConfiguration cluster) {
        return new NodeIdentity(cluster.nodeId());
    }
}
