package io.artemis.storage;

/** Names one replica: its shard, and its number in the shard, which is never used again there. */
record ReplicaId(long shard, long replica) {

    ReplicaId {
        if (shard < 0 || replica < 0) {
            throw new IllegalArgumentException("shard " + shard + " and replica " + replica + " must be 0 or more");
        }
    }
}
