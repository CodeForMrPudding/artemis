package io.artemis.storage;

import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * What the logs of one node share.
 *
 * @param policy when the logs are synced
 * @param isFull whether the disk is {@code FULL}, so nothing more is appended (DES-005, Disk space)
 * @param syncTimes gets the time of each sync in nanoseconds
 * @param hits counts reads answered from the last entries in memory
 * @param misses counts reads that needed a file
 */
record LogShared(Disk disk, Background background, LogMemory memory, LogSettings settings, SyncPolicy policy,
                 BooleanSupplier isFull, LongConsumer syncTimes, LongAdder hits, LongAdder misses) {
}
