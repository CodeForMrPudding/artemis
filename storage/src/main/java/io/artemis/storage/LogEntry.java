package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.util.Objects;

/**
 * One entry of a shard's log: the Raft term it was written in, its type, and its bytes. The type is a
 * number of {@code replication}, which {@code storage} keeps and does not read.
 *
 * <p>The bytes are not copied. Whoever gives an entry to the log leaves them unchanged until the call
 * returns; the bytes of an entry that the log gives out never change.
 */
public record LogEntry(long term, int type, MemorySegment body) {

    /**
     * @throws IllegalArgumentException when {@code term} is negative
     */
    public LogEntry {
        Objects.requireNonNull(body, "body");
        if (term < 0) {
            throw new IllegalArgumentException("term is " + term + ", must be 0 or more");
        }
        body = body.asReadOnly();
    }
}
