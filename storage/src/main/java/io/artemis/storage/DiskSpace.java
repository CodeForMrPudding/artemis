package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The free space of the disk, and the state that follows from it (DES-005, Disk space). A state ends only when
 * {@link #margin} more than its limit is free, so it does not change back and forth.
 */
final class DiskSpace implements Space {

    private static final Logger LOG = LoggerFactory.getLogger(DiskSpace.class);

    private static final long GIB = 1L << 30;
    private static final long LOW = 12 * GIB;
    private static final int LOW_PERCENT = 10;
    private static final long FULL = 2 * GIB;
    private static final int FULL_PERCENT = 2;

    private final Disk disk;
    private final Path directory;
    private volatile DiskState state;
    private volatile long fullBelow;
    private long reserved;
    private boolean isUnread;

    DiskSpace(Disk disk, Path directory) throws IOException {
        this.disk = disk;
        this.directory = directory;
        this.state = new DiskState(DiskState.Level.OK, Long.MAX_VALUE);
        readNow();
    }

    static long lowBelow(long total) {
        return Math.min(LOW, total / 100 * LOW_PERCENT);
    }

    static long fullBelow(long total) {
        return Math.min(FULL, total / 100 * FULL_PERCENT);
    }

    /** 1 GiB, and less on a disk below 100 GiB. A state could otherwise never end on a very small one. */
    static long margin(long total) {
        return Math.min(GIB, total / 100);
    }

    /** The state that follows another one with this much free space. */
    static DiskState.Level next(DiskState.Level now, long free, long total) {
        long margin = margin(total);
        long full = fullBelow(total) + (now == DiskState.Level.FULL ? margin : 0);
        long low = lowBelow(total) + (now == DiskState.Level.OK ? 0 : margin);
        return free < full ? DiskState.Level.FULL : free < low ? DiskState.Level.LOW : DiskState.Level.OK;
    }

    DiskState state() {
        return state;
    }

    /**
     * Reads the free space again. When it cannot be read, the last state stays.
     *
     * @return whether the level changed
     */
    boolean read() {
        DiskState.Level before = state.level();
        try {
            readNow();
            isUnread = false;
        } catch (IOException | RuntimeException e) {
            if (!isUnread) {
                isUnread = true; // One line, and not one each second.
                LOG.warn("The free space of {} could not be read. The last known state, {}, stays.", directory, before,
                        e);
            }
        }
        DiskState now = state;
        if (now.level() == before) {
            return false;
        }
        if (now.level().compareTo(before) > 0) {
            LOG.warn("The disk of {} is {}: {} MiB are free.", directory, now.level(), now.freeBytes() >> 20);
        } else {
            LOG.info("The disk of {} is {} again: {} MiB are free.", directory, now.level(), now.freeBytes() >> 20);
        }
        return true;
    }

    private void readNow() throws IOException {
        long total = disk.totalBytes(directory); // Read each time, because a disk in a cloud can grow.
        long free = disk.freeBytes(directory);
        fullBelow = fullBelow(total);
        state = new DiskState(next(state.level(), free, total), free);
    }

    @Override
    public DiskState.Level level() {
        return state.level();
    }

    @Override
    public synchronized long room() {
        return state.freeBytes() - fullBelow - reserved;
    }

    @Override
    public synchronized boolean reserve(long bytes) {
        if (bytes > room()) {
            return false;
        }
        reserved += bytes;
        return true;
    }

    @Override
    public synchronized void giveBack(long bytes) {
        reserved -= bytes;
    }
}
