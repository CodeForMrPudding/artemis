package io.artemis.observability;

import java.util.Objects;

/** The id of this node, which {@code node} provides; traces name the node by it (DES-011). */
public record NodeIdentity(String id) {

    public NodeIdentity {
        Objects.requireNonNull(id, "id");
    }
}
