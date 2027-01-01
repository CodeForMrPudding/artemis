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
    /**
     * No mistake but a fault: memory runs out after the manifest of a compaction is on disk, and before readers
     * see it. It does so for new segments with an odd number, so that the next try succeeds.
     */
    NO_MEMORY_AFTER_MANIFEST
}
