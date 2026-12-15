package io.artemis.storage;

import java.io.IOException;
import java.util.Optional;

/**
 * Local, single-node storage for one shard. Has no knowledge of the network or the cluster.
 * Durability guarantees and behaviour under concurrent use are specified by the components
 * that implement them (WAL, read path), not by this interface.
 */
public interface StorageEngine extends AutoCloseable {

    /** Stores the record, replacing any existing record with the same key. */
    void put(VectorRecord record) throws IOException;

    /** Returns the most recently put record for the key, or empty if absent or deleted. */
    Optional<VectorRecord> get(Key key) throws IOException;

    /** Removes the key. Deleting an absent key is not an error. */
    void delete(Key key) throws IOException;

    /** Iterates every live record, each key exactly once, in ascending {@link Key} order. */
    CloseableIterator<VectorRecord> scan() throws IOException;

    @Override
    void close() throws IOException;
}
