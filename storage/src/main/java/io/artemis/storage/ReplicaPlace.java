package io.artemis.storage;

import java.nio.file.Path;

/**
 * Where a replica lies, and what its log and its store need from the node. It stays the same when the replica is
 * cleared or filled by a snapshot.
 *
 * @param mayFillDisk whether its log may use the last part of the disk, as the cluster records do
 */
record ReplicaPlace(LogShared logs, StoreShared stores, Path directory, ReplicaId id, boolean mayFillDisk,
                    ShardIndex index) {

    Disk disk() {
        return stores.disk();
    }

    Path segments() {
        return directory.resolve(ShardStore.SEGMENTS_DIRECTORY);
    }

    Path manifest() {
        return directory.resolve(ShardStore.MANIFEST_FILE);
    }

    /** The place of another replica on this node: {@code shards/<shard id>/<replica number>}. */
    ReplicaPlace other(ReplicaId other, ShardIndex itsIndex) {
        Path shards = directory.getParent().getParent();
        return new ReplicaPlace(logs, stores,
                shards.resolve(Long.toString(other.shard())).resolve(Long.toString(other.replica())), other, false,
                itsIndex);
    }
}
