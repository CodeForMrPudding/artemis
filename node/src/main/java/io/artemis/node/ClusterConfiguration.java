package io.artemis.node;

import io.artemis.observability.InvalidSettingException;
import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

/**
 * The settings {@code artemis.cluster} (UX-002), as far as they are built.
 *
 * @param nodeId the id of this node. PLAN-001 step 13 keeps the default {@code node-1} only for a one-node
 *               cluster in development mode, and otherwise stops the start with "Node id missing".
 */
@ConfigurationProperties("artemis.cluster")
record ClusterConfiguration(@Bindable(defaultValue = "node-1") String nodeId) {

    /** @throws InvalidSettingException when the id is not of the form of UX-002 */
    ClusterConfiguration {
        if (!nodeId.matches("[A-Za-z][A-Za-z0-9_-]{0,63}")) {
            throw new InvalidSettingException("artemis.cluster.node-id", nodeId,
                    "it must be 1 to 64 ASCII letters, digits, '_' or '-', starting with a letter");
        }
    }
}
