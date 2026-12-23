package io.artemis.node;

import io.artemis.observability.NodeIdentity;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

/** The single values that {@code node} passes to other modules (ARCH-001). */
@Factory
final class NodeFactory {

    /**
     * The node id. PLAN-001 step 13 keeps the default {@code node-1} only for a one-node cluster in
     * development mode, and otherwise stops the start with "Node id missing" (UX-002).
     */
    @Singleton
    NodeIdentity identity(@Value("${artemis.cluster.node-id:node-1}") String id) {
        return new NodeIdentity(id);
    }
}
