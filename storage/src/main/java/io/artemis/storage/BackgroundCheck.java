package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Reads the files of every replica on the node again, one after the other, so that damage is found in data that no
 * request reads (DES-005, Checking in the background). It goes past the cache, and reads a small piece at a time, so
 * that it keeps no thread and no file for long. Safe for any number of threads.
 */
final class BackgroundCheck {

    private static final Logger LOG = LoggerFactory.getLogger(BackgroundCheck.class);

    /** How much is read at once. */
    static final int PIECE = 1 << 20;

    /** How long it rests when no replica is due. */
    private static final long REST_NANOS = 60_000_000_000L;

    /** How long a replica that could not be read waits for its next turn. */
    private static final long RETRY_NANOS = 600_000_000_000L;

    /**
     * @param bytesPerSecond how much is read in a second
     * @param periodNanos how long after the start of one check of a replica the next one begins
     */
    record Limits(long bytesPerSecond, long periodNanos) {

        static final Limits DEFAULT = new Limits(20L << 20, 7L * 24 * 3_600 * 1_000_000_000);
    }

    /** One file, or a part of one, that is checked piece by piece. */
    interface Part {

        /**
         * Reads and checks the next piece.
         *
         * @param bytes about how much to read
         * @return how much it read, 0 when nothing is left
         * @throws Damaged when something is not what was written. {@code replication} was told of it
         */
        long readMore(int bytes) throws IOException;
    }

    /** A file that is read at once. */
    interface Whole {

        /** Checks it, and says how much it read. */
        long read() throws IOException;
    }

    static Part once(Whole file) {
        return new Part() {

            private boolean isDone;

            @Override
            public long readMore(int bytes) throws IOException {
                if (isDone) {
                    return 0;
                }
                isDone = true;
                return file.read();
            }
        };
    }

    /** One file of a segment. It is left out once a compaction has replaced the segment. */
    static final class OfSegment implements Part {

        private final ShardStore store;
        private final long segment;
        private final BlockFileType type;
        private boolean areEndsRead;
        private int block;

        OfSegment(ShardStore store, long segment, BlockFileType type) {
            this.store = store;
            this.segment = segment;
            this.type = type;
        }

        @Override
        public long readMore(int bytes) throws IOException {
            Segment held = store.holdSegment(segment);
            if (held == null) {
                return 0;
            }
            try (Arena arena = Arena.ofConfined()) {
                BlockFile file = held.file(type);
                if (!areEndsRead) {
                    areEndsRead = true;
                    return file.checkEnds(arena);
                }
                MemorySegment memory = arena.allocate(BlockFormat.BLOCK, Long.BYTES);
                long read = 0;
                for (; read < bytes && block < file.blocks(); block++) {
                    file.read(block, memory);
                    read += file.length(block);
                }
                return read;
            } finally {
                held.release();
            }
        }
    }

    /** The check of one replica. Only the thread that reads a piece uses {@code parts}. */
    private static final class Round {

        private final ShardStore store;
        private final long since;
        private Queue<Part> parts;

        Round(ShardStore store, long since) {
            this.store = store;
            this.since = since;
        }

        /** How much the next piece had, 0 when all files were read. */
        long readMore() throws IOException {
            if (parts == null) {
                parts = new ArrayDeque<>(store.checksOfFiles());
            }
            for (Part part = parts.peek(); part != null; part = parts.peek()) {
                long read = part.readMore(PIECE);
                if (read > 0) {
                    return read;
                }
                parts.remove();
            }
            return 0;
        }
    }

    /** When the next round of a replica begins. It is changed in place, so that this needs no memory. */
    private static final class Due {

        private long at;

        Due(long at) {
            this.at = at;
        }
    }

    private final Background background;
    private final Limits limits;

    // Guarded by this.
    /** When the next round of each replica begins. */
    private final Map<ShardStore, Due> due = new LinkedHashMap<>();
    /** The replica whose turn it is, or null. */
    private Round round;
    /** Whether a piece of it is read now. */
    private boolean isReading;

    private volatile boolean isOver;

    BackgroundCheck(Background background, Limits limits) {
        this.background = background;
        this.limits = limits;
    }

    /** Begins. The first piece is read a minute later, when the node has most of its start behind it. */
    void start() {
        background.schedule(this::step, REST_NANOS);
    }

    /** Begins no other piece. */
    void end() {
        isOver = true;
    }

    /**
     * Checks this replica from now on. Nobody knows when it was last read, so its turn comes before the next round
     * of any other. Replicas that were opened together are taken in a random order: a node that starts often would
     * otherwise read the same ones each time.
     */
    synchronized void add(ShardStore store) {
        due.put(store, new Due(background.nanoTime() - ThreadLocalRandom.current().nextLong(limits.periodNanos())));
    }

    /** Leaves this replica alone from now on. It waits for the piece that is read now. */
    synchronized void remove(ShardStore store) {
        due.remove(store);
        if (round == null || round.store != store) {
            return;
        }
        boolean interrupted = false;
        while (round != null && round.store == store && isReading) {
            try {
                wait();
            } catch (InterruptedException e) {
                interrupted = true; // The files may be deleted once this returns.
            }
        }
        if (round != null && round.store == store) {
            round = null;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** How many replicas it checks. For tests. */
    synchronized int replicas() {
        return due.size();
    }

    private void step() {
        if (isOver) {
            return;
        }
        long wait = REST_NANOS;
        try {
            wait = readPiece();
        } catch (RuntimeException | Error e) { // No memory, for example.
            LOG.warn("The check of the files in the background failed. It goes on in a minute.", e);
        } finally {
            background.schedule(this::step, wait);
        }
    }

    /** How long to wait for the next piece. */
    private long readPiece() {
        long start = background.nanoTime();
        Round now = begin(start);
        if (now == null) {
            return REST_NANOS;
        }
        long read = 0;
        long next = start + RETRY_NANOS; // For an error that is not caught here.
        boolean isLast = false;
        try {
            read = now.readMore();
            next = now.since + limits.periodNanos();
        } catch (Damaged | LogFailed e) {
            isLast = true; // `replication` was told, and opens the replica again once it was filled.
        } catch (IOException | RuntimeException e) {
            LOG.warn("The files of {} could not be checked. It is tried again in 10 minutes.", now.store, e);
        } finally {
            if (read == 0) {
                finish(now, next, isLast);
            }
            pieceEnded();
        }
        return Math.max(0, (long) (read * 1e9 / limits.bytesPerSecond()) - (background.nanoTime() - start));
    }

    /** Goes on with the replica whose turn it is, or takes the one that is due for the longest time. */
    private synchronized Round begin(long now) {
        if (round == null) {
            ShardStore next = null;
            long longest = -1;
            for (Map.Entry<ShardStore, Due> entry : due.entrySet()) {
                long waits = now - entry.getValue().at;
                if (waits > longest) {
                    longest = waits;
                    next = entry.getKey();
                }
            }
            if (next == null) {
                return null;
            }
            round = new Round(next, now);
        }
        isReading = true;
        return round;
    }

    /**
     * @param next when its next round begins
     * @param isLast whether it has no next round
     */
    private synchronized void finish(Round ended, long next, boolean isLast) {
        Due its = due.get(ended.store);
        if (its != null) {
            its.at = next;
            if (isLast) {
                due.remove(ended.store);
            }
        }
        round = null;
    }

    private synchronized void pieceEnded() {
        isReading = false;
        notifyAll();
    }
}
