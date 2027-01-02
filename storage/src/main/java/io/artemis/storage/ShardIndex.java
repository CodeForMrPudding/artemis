package io.artemis.storage;

import java.lang.foreign.MemorySegment;

/**
 * What {@code storage} tells {@code index} about one shard replica (DES-005, Work for the index). The store
 * calls it, and no call may fail: an index handles its own errors.
 */
public interface ShardIndex {

    /** For a shard that has no index. */
    ShardIndex NONE = new ShardIndex() {
    };

    /**
     * The shard is ready. The view belongs to the index, which closes it. It returns soon, because closing the
     * storage waits for it, and builds the index on a thread of its own.
     */
    default void opened(ShardView view) {
        view.close();
    }

    /**
     * An entry was applied. It runs on the applying thread, before readers see the position, and takes only a
     * few microseconds. Removing audit events by age is not told, because they have no index.
     *
     * @param added the record that the entry added, valid while a view of this position is open, or null
     * @param goneKey the key whose older record the entry made gone, valid during the call, or null
     */
    default void applied(long position, RecordView added, MemorySegment goneKey) {
    }

    /** The store was closed. */
    default void closed() {
    }
}
