package io.artemis.storage;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * One log file that belongs to a replica, and where some of its groups start, so a read need not begin at
 * the start of the file. Safe for one thread that adds places and any number that look them up.
 */
final class LogFile {

    /** Places are noted at least this many bytes apart, so a file of 64 MiB has at most about 1,000. */
    private static final int APART = 64 << 10;

    /** Where a group starts: its number in the file, its offset, and the position of its first entry. */
    record Place(int group, long offset, long position) {
    }

    private final long number;
    private final Path path;
    private final long size;
    private final long first;
    private final long termBefore;

    private Place[] places = new Place[4];
    private int count;

    LogFile(Path path, LogFormat.FirstPage page) {
        this.number = page.number();
        this.path = path;
        this.size = page.size();
        this.first = page.first();
        this.termBefore = page.termBefore();
        places[count++] = new Place(1, LogFormat.PAGE, first);
    }

    long number() {
        return number;
    }

    Path path() {
        return path;
    }

    long size() {
        return size;
    }

    /** The first position of the file. */
    long first() {
        return first;
    }

    /**
     * The first position that some file still has. A cut makes a later file start before an earlier one, so
     * this need not be the oldest file.
     */
    static long firstPosition(List<LogFile> files) {
        return files.stream().mapToLong(LogFile::first).min().orElseThrow();
    }

    /** The term of the entry before the first one. */
    long termBefore() {
        return termBefore;
    }

    synchronized void note(int group, long offset, long position) {
        Place last = places[count - 1];
        if (offset >= last.offset() + APART && position > last.position()) {
            if (count == places.length) {
                places = Arrays.copyOf(places, 2 * count);
            }
            places[count++] = new Place(group, offset, position);
        }
    }

    /** The last place noted that is not after this position. */
    synchronized Place placeBefore(long position) {
        int low = 0;
        int high = count - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (places[middle].position() <= position) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return places[low];
    }
}
