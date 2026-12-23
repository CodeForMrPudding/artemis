package io.artemis.observability;

import java.util.List;
import java.util.Objects;

/**
 * Whether the node is ready, for {@code /health/ready}; implemented by {@code node} from the states of
 * DES-001. {@link #answer()} gives one immutable answer that was published before: it never waits for a
 * lock or another node.
 */
public interface Readiness {

    Answer answer();

    /**
     * One answer.
     *
     * @param reason why the node is not ready, in the words of UX-002; null when it is ready
     * @param offlineShards the ids of shards that are reported offline
     */
    record Answer(String reason, List<Long> offlineShards) {

        public Answer {
            offlineShards = List.copyOf(offlineShards);
        }

        public static Answer ready(List<Long> offlineShards) {
            return new Answer(null, offlineShards);
        }

        public static Answer notReady(String reason) {
            return new Answer(Objects.requireNonNull(reason, "reason"), List.of());
        }

        public boolean isReady() {
            return reason == null;
        }
    }
}
