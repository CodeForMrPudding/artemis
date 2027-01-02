package io.artemis.storage;

/**
 * Mistakes that a test builds in on purpose, to prove that the crash simulator finds them (TST-005,
 * Mutants). Only tests can set them; without a test there are none.
 */
enum Mistake {
    /** M-1: a file is renamed before it is synced. */
    RENAME_BEFORE_SYNC,
    /** M-2: the directory is not synced after a rename. */
    NO_DIRECTORY_SYNC,
    /** M-5: the first group of a new file counts before the last page of the old file is synced. */
    LAST_PAGE_NOT_SYNCED,
    /** M-8: a changed byte is taken for an interrupted write. */
    CHANGED_BYTE_IS_INTERRUPTION,
    /** M-3: the manifest of a flush is written before the log is synced up to its position. */
    MANIFEST_BEFORE_LOG_SYNC,
    /** M-9: an entry outside the range of the shard changes a count. */
    OUTSIDE_RANGE_COUNTS,
    /** M-6: the segments that a compaction replaced are deleted before its manifest is written. */
    OLD_FILES_BEFORE_MANIFEST,
    /** M-10: the manifest of a compaction takes the applied position, not the flushed one. */
    COMPACTION_TAKES_APPLIED_POSITION,
    /** M-7: the directory of a split's second replica gets its name before it is synced. */
    SPLIT_RENAMED_BEFORE_SYNC,
    /** A fault: memory runs out after the manifest of a flush is on disk, and before readers see it. */
    NO_MEMORY_AFTER_MANIFEST_OF_FLUSH,
    /** The same fault after the manifest of a compaction. */
    NO_MEMORY_AFTER_MANIFEST_OF_COMPACTION,
    /** The same fault after the manifest that a split gives the first shard. */
    NO_MEMORY_AFTER_MANIFEST_OF_SPLIT,
    /** The same fault after the manifest of a snapshot or of {@code clear}. */
    NO_MEMORY_AFTER_MANIFEST_OF_REPLACEMENT,
    /** Memory runs out just after the store of a replica was made, and before anybody has it. */
    NO_MEMORY_AFTER_OPENING_STORE,
    /** Memory runs out while a closed store is taken from the list of those that are open. */
    NO_MEMORY_WHILE_CLOSING_STORE
}
