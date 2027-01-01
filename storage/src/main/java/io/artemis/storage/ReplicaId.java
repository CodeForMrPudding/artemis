package io.artemis.storage;

/**
 * Names one replica: its shard, and its number in the shard, which is never used again there. Shard 0 holds the
 * cluster records (DES-009).
 */
public record ReplicaId(long shard, long replica) {

    /** @throws IllegalArgumentException when a number is below 0 */
    public ReplicaId {
        if (shard < 0 || replica < 0) {
            throw new IllegalArgumentException("shard " + shard + " and replica " + replica + " must be 0 or more");
        }
    }

    /** Whether a directory has the name of a shard or a replica. Other than in the name of a file, 0 is a number. */
    static boolean isName(String name) {
        if (!name.matches("0|[1-9][0-9]{0,18}")) {
            return false;
        }
        try {
            Long.parseLong(name);
            return true;
        } catch (NumberFormatException e) {
            return false; // Larger than any id.
        }
    }
}
