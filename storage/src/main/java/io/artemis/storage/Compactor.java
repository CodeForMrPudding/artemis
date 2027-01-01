package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes segments of one shard again without the rows that are gone, and merges small ones (DES-005,
 * Compaction). It reads the segments as the manifest describes them and past the cache. Entries and flushes go on
 * meanwhile; only the change of the manifest waits for a flush, and a flush for it.
 */
final class Compactor {

    private static final Logger LOG = LoggerFactory.getLogger(Compactor.class);

    /** How much is written between two looks at the limit of the node. */
    private static final long PACE = 1L << 20;

    /** Thrown to end a job when the store closes. */
    private static final class Stopped extends RuntimeException {
        Stopped() {
            super("the compaction was stopped", null, false, false);
        }
    }

    /** The waste of a segment, for the bits and the range it was counted with. */
    private record Known(long[] gone, long low, long high, long first, long end, long goneBytes, long goneRows) {
    }

    private final ShardStore store;
    private final Disk disk;
    private final Background background;
    private final CompactionQueue queue;
    private final Space space;
    private final long retryNanos;
    private volatile boolean stopped;
    private volatile boolean checkShard;
    /** After a failure, nothing is tried before this time. */
    private volatile long notBefore;

    // Only the thread of a job uses these, and there is one job at a time.
    private Map<Long, Known> known = new HashMap<>();
    private boolean reducing;

    Compactor(ShardStore store, StoreShared shared) {
        this.store = store;
        this.disk = shared.disk();
        this.background = shared.background();
        this.queue = shared.compactions();
        this.space = shared.space();
        this.retryNanos = shared.settings().retryNanos();
        this.notBefore = background.nanoTime();
    }

    /** Begins to look for jobs: now, when {@link #request} asks for it, and for the whole shard every 10 minutes. */
    void start() {
        request();
        planCheck();
    }

    private void planCheck() {
        if (queue.limits().threads() > 0 && !stopped) {
            background.schedule(() -> {
                checkShard = true;
                request();
                planCheck();
            }, queue.limits().checkNanos());
        }
    }

    void request() {
        queue.request(this);
    }

    /** Ends the job that runs, without an effect, and lets no other begin. */
    void stop() {
        stopped = true;
        queue.awaitEnd(this);
    }

    /** The same without waiting for the job that runs. */
    void stopSoon() {
        stopped = true;
    }

    boolean isStopped() {
        return stopped;
    }

    /** Looks for a job and does it. Whether there may be another one. */
    boolean runOne() {
        if (stopped || background.nanoTime() - notBefore < 0) {
            return false; // After a failure, a later try is planned.
        }
        try {
            return work();
        } catch (Stopped e) {
            return false;
        } catch (Damaged e) {
            stopped = true; // A new store may compact again, once the replica was filled again.
            LOG.error("Damage was found in {} during a compaction. It is not compacted any more: {}", store,
                    e.getMessage());
            return false;
        } catch (LogFailed e) {
            stopped = true;
            LOG.error("The log of {} failed, so it is not compacted any more.", store, e);
            return false;
        } catch (IOException | RuntimeException | Error e) {
            if (stopped) {
                return false;
            }
            LOG.warn("A compaction of {} failed. It is tried again.", store, e);
            notBefore = background.nanoTime() + retryNanos;
            background.schedule(this::request, retryNanos);
            return false;
        }
    }

    private boolean work() throws IOException {
        if (space.level() == DiskState.Level.FULL) {
            return false; // A change of the level asks again.
        }
        try (ShardStore.Base base = store.compactionBase(); Arena arena = disk.memory()) {
            List<CompactionRules.Facts> facts = new ArrayList<>();
            Map<Long, Known> counted = new HashMap<>();
            for (StoreParts.Part part : base.segments()) {
                facts.add(count(part, base, arena, counted));
            }
            known = counted; // What is no longer there is forgotten.
            if (checkShard) {
                checkShard = false;
                reducing |= CompactionRules.isWasteful(facts);
            }
            CompactionRules.Job job = CompactionRules.next(facts, reducing, space.level() == DiskState.Level.LOW,
                    bytes -> bytes <= space.room());
            if (job == null) {
                reducing = false;
                return false;
            }
            long needed = job.neededBytes();
            if (needed > 0 && !space.reserve(needed)) {
                background.schedule(this::request, retryNanos); // Another shard took the room just now.
                return false;
            }
            try {
                List<StoreParts.Part> inputs = base.segments().stream()
                        .filter(part -> job.segments().contains(part.number())).toList();
                if (job.reason() == CompactionRules.Reason.EMPTY) {
                    store.replaceSegments(inputs, null, null);
                } else {
                    rewrite(inputs, arena);
                }
            } finally {
                space.giveBack(needed);
            }
            return true;
        }
    }

    // ---- Counting waste ----

    private CompactionRules.Facts count(StoreParts.Part part, ShardStore.Base base, Arena arena,
                                        Map<Long, Known> counted) throws IOException {
        Segment segment = part.segment();
        SegmentReader reader = direct(segment, arena);
        Known before = known.get(part.number());
        long first;
        long end;
        long[] seen;
        long goneBytes = 0;
        long goneRows = 0;
        if (before != null && before.low() == base.low() && before.high() == base.high()) {
            first = before.first();
            end = before.end();
            seen = before.gone();
            goneBytes = before.goneBytes();
            goneRows = before.goneRows();
        } else {
            first = reader.firstFrom(base.low());
            end = reader.endOf(base.high());
            seen = new long[part.gone().length];
        }
        long[] gone = part.gone();
        for (int word = 0; seen != gone && word < gone.length; word++) {
            for (long more = gone[word] & ~seen[word]; more != 0; more &= more - 1) {
                long row = (long) word << 6 | Long.numberOfTrailingZeros(more);
                if (row >= first && row < end) {
                    goneBytes += reader.sizeFromKeys(row);
                    goneRows++;
                }
            }
        }
        counted.put(part.number(), new Known(gone, base.low(), base.high(), first, end, goneBytes, goneRows));
        long all = reader.sizeOfRows(0, segment.rows());
        long wasted = all - reader.sizeOfRows(first, end) + goneBytes;
        return new CompactionRules.Facts(part.number(), part.diskBytes(), all, wasted, end - first - goneRows);
    }

    /** A reader past the cache. */
    static SegmentReader direct(Segment segment, Arena arena) {
        return new SegmentReader(segment, new DirectBlocks(segment.file(BlockFileType.KEYS), arena),
                new DirectBlocks(segment.file(BlockFileType.RECORDS), arena),
                new DirectBlocks(segment.file(BlockFileType.VECTORS), arena));
    }

    // ---- Writing ----

    /** The new number of each row of one old segment, -1 for a row that was left out. */
    record NewRows(MemorySegment numbers, long rows) {

        private static final ValueLayout.OfInt NUMBER = ValueLayout.JAVA_INT;

        int of(long row) {
            return numbers.getAtIndex(NUMBER, row);
        }

        private void set(long row, int number) {
            numbers.setAtIndex(NUMBER, row, number);
        }

        /** The row after the new number of the last one before this row that was copied, or {@code otherwise}. */
        int endBefore(long row, int otherwise) {
            for (long at = row - 1; at >= 0; at--) {
                if (of(at) >= 0) {
                    return of(at) + 1;
                }
            }
            return otherwise;
        }

        /** The new number of the first row from this one on that was copied, or {@code otherwise}. */
        int firstFrom(long row, int otherwise) {
            for (long at = row; at < rows; at++) {
                if (of(at) >= 0) {
                    return of(at);
                }
            }
            return otherwise;
        }
    }

    /** One old segment while it is copied, with the next record of it. */
    private final class Source {

        private final StoreParts.Part part;
        private final SegmentReader reader;
        private final Arena arena;
        private final NewRows numbers;
        private final long end;
        private MemorySegment memory = MemorySegment.NULL;
        private final SegmentAllocator allocator = this::room;
        private long row;
        private RecordView record;

        Source(StoreParts.Part part, Known range, Arena arena) throws IOException {
            this.part = part;
            this.arena = arena;
            this.reader = direct(part.segment(), arena);
            this.end = range.end();
            long rows = part.segment().rows();
            this.numbers = new NewRows(arena.allocate(ValueLayout.JAVA_INT, rows), rows);
            numbers.numbers().fill((byte) -1);
            this.row = range.first() - 1;
            next();
        }

        /** One record is there at a time, so all use the same memory. */
        private MemorySegment room(long size, long alignment) {
            if (memory.byteSize() < size) {
                memory = arena.allocate(Math.min(RecordCodec.MAX_ENTRY_SIZE, size * 2), Long.BYTES);
            }
            return memory.asSlice(0, size);
        }

        void next() throws IOException {
            do {
                row++;
            } while (row < end && (part.gone()[(int) (row >>> 6)] >>> row & 1) != 0);
            record = row < end ? reader.read(row, allocator) : null;
        }
    }

    private void rewrite(List<StoreParts.Part> inputs, Arena arena) throws IOException {
        List<Source> sources = new ArrayList<>();
        for (StoreParts.Part part : inputs) {
            sources.add(new Source(part, known.get(part.number()), arena));
        }
        ShardStore.NewSegment written = store.writeSegment(writer -> copy(sources, writer));
        store.replaceSegments(inputs, written, sources.stream().map(source -> source.numbers).toList());
    }

    private void copy(List<Source> sources, SegmentWriter writer) throws IOException {
        long unpaced = 0;
        for (Source next = smallest(sources); next != null; next = smallest(sources)) {
            if (stopped) {
                throw new Stopped();
            }
            next.numbers.set(next.row, Math.toIntExact(writer.rows()));
            writer.add(next.record);
            unpaced += next.record.size();
            if (unpaced >= PACE) {
                queue.pace(unpaced);
                unpaced = 0;
            }
            next.next();
        }
        queue.pace(unpaced);
    }

    private static Source smallest(List<Source> sources) {
        Source smallest = null;
        for (Source source : sources) {
            if (source.record != null && (smallest == null || compare(source.record, smallest.record) < 0)) {
                smallest = source;
            }
        }
        return smallest;
    }

    private static int compare(RecordView a, RecordView b) {
        int byOrder = Long.compareUnsigned(a.order(), b.order());
        return byOrder != 0 ? byOrder : Keys.compare(a.key(), 0, a.key().byteSize(), b.key());
    }
}
