package io.artemis.storage;

import java.util.Objects;

/**
 * What {@code replication} decides about the second replica of a split (DES-007, Split).
 *
 * @param shard the id of the new shard
 * @param number the number of the replica in it
 * @param stateFile the first content of its file {@code state}: term, vote and mark
 * @param state the state of {@code replication} at the position of the split, which goes into its manifest
 * @param index what follows its records
 */
public record SecondReplica(long shard, long number, byte[] stateFile, byte[] state, ShardIndex index) {

    public SecondReplica {
        stateFile = stateFile.clone();
        state = state.clone();
        Objects.requireNonNull(index, "index");
    }

    @Override
    public byte[] stateFile() {
        return stateFile.clone();
    }

    @Override
    public byte[] state() {
        return state.clone();
    }
}
