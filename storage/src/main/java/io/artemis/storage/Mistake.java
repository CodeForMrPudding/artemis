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
    OUTSIDE_RANGE_COUNTS
}
