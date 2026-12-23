package io.artemis.node;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import io.artemis.observability.Readiness;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The readiness of this node. Whoever changes the state publishes a whole new answer, so a probe reads
 * the old one or the new one and never waits (DES-011).
 *
 * <p>Until PLAN-001 step 13 builds the states of DES-001, the answer stays "warming up": the node serves
 * nothing yet.
 */
@Singleton
final class NodeReadiness implements Readiness {

    private static final Logger LOG = LoggerFactory.getLogger(NodeReadiness.class);

    private final AtomicReference<Answer> current = new AtomicReference<>(Answer.notReady("warming up"));

    @Override
    public Answer answer() {
        return current.get();
    }

    /** Replaces the answer, and logs once when the node becomes ready or stops being ready. */
    void publish(Answer next) {
        Answer old = current.getAndSet(Objects.requireNonNull(next, "next"));
        if (old.isReady() && !next.isReady()) {
            LOG.warn("The node is not ready: {}", next.reason());
        } else if (!old.isReady() && next.isReady()) {
            LOG.info("The node is ready");
        }
    }
}
