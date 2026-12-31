package io.artemis.storage;

/**
 * What was found when a replica was opened (DES-005, Opening a shard).
 *
 * @param state what the replica is worth
 * @param position the last usable entry of the log
 * @param term the term of that entry
 * @param commit the last position the log records as committed
 * @param part what is damaged, or null
 * @param damage the file, offset and rule when something is damaged, otherwise null
 */
public record ReplicaReport(State state, long position, long term, long commit, Part part, Damaged damage) {

    /** What the replica is worth. */
    public enum State {
        /** There is no such directory. */
        MISSING,
        /** No damage and no interrupted write was found. */
        INTACT,
        /** A write at the end of the log was interrupted. */
        INTERRUPTED,
        /** Something is not what was written. Only {@code state} can be used. */
        DAMAGED
    }

    /** What can be damaged. */
    public enum Part {
        LOG,
        SEGMENTS,
        MANIFEST
    }

    static ReplicaReport missing() {
        return new ReplicaReport(State.MISSING, 0, 0, 0, null, null);
    }

    static ReplicaReport damaged(Part part, Damaged damage) {
        return new ReplicaReport(State.DAMAGED, 0, 0, 0, part, damage);
    }

    static ReplicaReport of(LogReport log) {
        return switch (log.state()) {
            case INTACT -> new ReplicaReport(State.INTACT, log.position(), log.term(), log.commit(), null, null);
            case INTERRUPTED -> new ReplicaReport(State.INTERRUPTED, log.position(), log.term(), log.commit(), null,
                    null);
            case DAMAGED -> damaged(Part.LOG, log.damage());
        };
    }
}
