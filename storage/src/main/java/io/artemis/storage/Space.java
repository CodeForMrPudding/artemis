package io.artemis.storage;

/** What the stores of a node ask about the disk. Safe for any number of threads. */
interface Space {

    DiskState.Level level();

    /** The bytes that compactions may still write before the disk is {@code FULL}. */
    long room();

    /** Takes a part of the room for one compaction. False when it does not fit. */
    boolean reserve(long bytes);

    /** Ends what {@link #reserve} gave. */
    void giveBack(long bytes);
}
