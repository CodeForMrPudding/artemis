package io.artemis.storage;

/**
 * Converts {@link VectorRecord}s to and from a self-contained binary form, used wherever a
 * record is persisted or shipped (WAL, segment files, Raft log entries, snapshots).
 */
public final class RecordCodec {

    private RecordCodec() {
    }

    /**
     * Encodes a record.
     * <p>
     * Contract: for every valid record {@code r}, {@code decode(encode(r))} equals {@code r}.
     */
    public static byte[] encode(VectorRecord record) {
        // TODO(learner)

        throw new UnsupportedOperationException("TODO(learner): RecordCodec.encode");
    }

    /**
     * Decodes bytes previously produced by {@link #encode}.
     *
     * @throws CorruptRecordException if {@code bytes} is not a valid encoding of a record
     */
    public static VectorRecord decode(byte[] bytes) throws CorruptRecordException {
        // TODO(learner)
        throw new UnsupportedOperationException("TODO(learner): RecordCodec.decode");
    }
}
