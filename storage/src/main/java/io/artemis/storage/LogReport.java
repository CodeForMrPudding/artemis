package io.artemis.storage;

/**
 * What was found when a log was opened (DES-005, Opening a shard).
 *
 * @param state whether the log is whole
 * @param position the last usable entry; the flushed position when there is none after it
 * @param term the term of that entry
 * @param commit the last position the log records as committed, at most {@code position}
 * @param damage the file, offset and rule when {@code state} is {@code DAMAGED}, otherwise null
 */
record LogReport(State state, long position, long term, long commit, Damaged damage) {

    enum State {
        /** No damage and no interrupted write was found. */
        INTACT,
        /** A write at the end was interrupted. Everything after {@code position} is unusable. */
        INTERRUPTED,
        /** Nothing of the log may be used. The other fields are 0. */
        DAMAGED
    }

    static LogReport damaged(Damaged damage) {
        return new LogReport(State.DAMAGED, 0, 0, 0, damage);
    }
}
