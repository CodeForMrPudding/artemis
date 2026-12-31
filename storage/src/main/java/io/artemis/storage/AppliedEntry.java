package io.artemis.storage;

import java.lang.foreign.MemorySegment;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What one committed entry of the log does to a {@link ShardStore}. The log keeps the types of entries as
 * numbers that only {@code replication} knows, so {@code replication} says here what an entry means.
 *
 * @param term the term of the entry
 * @param kind what it does
 * @param body the bytes of a record (DES-013), checked before they entered the log; otherwise empty
 * @param low the new lower end of the shard's range, for {@link Kind#RAISE_LOW}
 * @param size the bytes the entry takes in the log, which count for the time of the next flush
 * @param state gives the state of {@code replication} after this entry, or null when the entry does not change
 *     it. The store asks when it writes a manifest, later and from any thread, perhaps more than once. The answer
 *     must be the same each time, whatever was applied since
 */
public record AppliedEntry(long term, Kind kind, MemorySegment body, long low, long size,
                           Supplier<byte[]> state) {

    /** What an entry does. */
    public enum Kind {
        /** A put, a delete or an event. */
        RECORD,
        /** Every record whose {@code order} is below a new lower end is gone: audit events by age. */
        RAISE_LOW,
        /** Nothing in the store changes but its position. */
        NOTHING
    }

    public AppliedEntry {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(body, "body");
    }

    public static AppliedEntry record(long term, MemorySegment body) {
        return new AppliedEntry(term, Kind.RECORD, body, 0, body.byteSize(), null);
    }

    public static AppliedEntry raiseLow(long term, long low, long size) {
        return new AppliedEntry(term, Kind.RAISE_LOW, MemorySegment.NULL, low, size, null);
    }

    public static AppliedEntry nothing(long term, long size) {
        return new AppliedEntry(term, Kind.NOTHING, MemorySegment.NULL, 0, size, null);
    }

    /** The same entry, after which {@code replication} has another state. */
    public AppliedEntry withState(Supplier<byte[]> after) {
        return new AppliedEntry(term, kind, body, low, size, after);
    }
}
