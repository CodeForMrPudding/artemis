package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One shard at one applied position, however many entries follow (DES-005, Views). It shows each key once or
 * not at all. It keeps the memory and the files it reads until it is closed, so close it soon.
 *
 * <p>Several threads may read one view. Only {@link Scan} and {@link BlockReader} are for one thread each, and
 * nobody may read when the view is closed.
 */
public final class ShardView implements AutoCloseable {

    private final ShardStore store;
    private final long position;
    private final StoreParts parts;
    private final long openedAt;
    private final long deadline;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean warned = new AtomicBoolean();

    /** It takes over one hold of the parts. */
    ShardView(ShardStore store, long position, StoreParts parts, long openedAt, long deadline) {
        this.store = store;
        this.position = position;
        this.parts = parts;
        this.openedAt = openedAt;
        this.deadline = deadline;
    }

    /** The last entry whose effect it shows. */
    public long position() {
        return position;
    }

    long openedAt() {
        return openedAt;
    }

    boolean warnOnce() {
        return warned.compareAndSet(false, true);
    }

    StoreParts parts() {
        if (closed.get()) {
            throw new IllegalStateException("the view is closed");
        }
        return parts;
    }

    // ---- One key ----

    /**
     * The record of a key.
     *
     * @param order the hash of the key, or the time of an event
     * @param memory gives the memory for a copy, which stays valid after the view is closed
     * @throws Damaged when a block that was read is not what was written
     * @throws Overloaded when no memory became free before the deadline of the view
     */
    public Optional<RecordView> get(long order, MemorySegment key, SegmentAllocator memory) throws IOException {
        StoreParts parts = parts();
        if (!parts.isInRange(order)) {
            return Optional.empty();
        }
        for (Memtable memtable : parts.memtables) {
            int place = memtable.findVisible(order, key, position);
            if (place != 0) {
                return Optional.of(copy(memtable.record(place), memory));
            }
        }
        for (StoreParts.Part part : parts.segments.reversed()) {
            SegmentReader reader = new SegmentReader(part.segment(), deadline);
            long row = reader.find(order, key);
            if (row >= 0 && parts.isVisible(part, row, position)) {
                return Optional.of(reader.read(row, memory));
            }
        }
        return Optional.empty();
    }

    private static RecordView copy(RecordView record, SegmentAllocator memory) {
        MemorySegment entry = memory.allocate(record.size(), Long.BYTES);
        MemorySegment.copy(record.entry(), 0, entry, 0, entry.byteSize());
        try {
            return RecordCodec.open(entry, 0, entry.byteSize());
        } catch (CorruptRecordException e) {
            throw new IllegalStateException("a record in memory does not follow the format", e);
        }
    }

    /** The size of the record of a key, or 0 when there is none. */
    long sizeOf(long order, MemorySegment key) throws IOException {
        StoreParts parts = parts();
        if (!parts.isInRange(order)) {
            return 0;
        }
        for (Memtable memtable : parts.memtables) {
            int place = memtable.findVisible(order, key, position);
            if (place != 0) {
                return memtable.record(place).size();
            }
        }
        for (StoreParts.Part part : parts.segments.reversed()) {
            SegmentReader reader = new SegmentReader(part.segment(), deadline);
            long row = reader.find(order, key);
            if (row >= 0 && parts.isVisible(part, row, position)) {
                return reader.sizeFromKeys(row);
            }
        }
        return 0;
    }

    // ---- Everything ----

    /** The rows of one segment. */
    public final class Rows {

        private final StoreParts.Part part;

        private Rows(StoreParts.Part part) {
            this.part = part;
        }

        /** The first row inside the range of the shard. */
        public long firstRow() {
            return part.firstRow();
        }

        /** The row after the last one inside it. */
        public long endRow() {
            return part.endRow();
        }

        /** Whether the view shows the row. It reads memory only. */
        public boolean isVisible(long row) {
            return parts().isVisible(part, row, position);
        }

        /** A reader of one file of the segment, for one thread. */
        public BlockReader reader(BlockFileType type) {
            parts();
            return part.segment().reader(type, deadline);
        }
    }

    /** The segments of the shard. */
    public List<Rows> segments() {
        return parts().segments.stream().map(Rows::new).toList();
    }

    /** The visible records of each memtable, sorted by {@code order} and then key. They are not copied. */
    public List<Iterable<RecordView>> memtables() {
        List<Iterable<RecordView>> all = new ArrayList<>();
        for (Memtable memtable : parts().memtables) {
            all.add(() -> new InMemory(memtable));
        }
        return all;
    }

    private final class InMemory implements Iterator<RecordView> {

        private final Memtable memtable;
        private int place;

        private InMemory(Memtable memtable) {
            this.memtable = memtable;
            this.place = visibleFrom(memtable.firstFrom(parts().low));
        }

        private int visibleFrom(int from) {
            int at = from;
            while (at != 0 && !memtable.isVisible(at, position)) {
                at = memtable.next(at);
            }
            return at != 0 && Long.compareUnsigned(memtable.record(at).order(), parts.high) <= 0 ? at : 0;
        }

        @Override
        public boolean hasNext() {
            return place != 0;
        }

        @Override
        public RecordView next() {
            parts();
            if (place == 0) {
                throw new NoSuchElementException();
            }
            RecordView record = memtable.record(place);
            place = visibleFrom(memtable.next(place));
            return record;
        }
    }

    /** Every record of the view, one after another. */
    public interface Scan {

        /**
         * The next record, valid until the next call, or null after the last one. After an error the same call
         * may be made again, and no record is left out.
         */
        RecordView next() throws IOException;
    }

    /** One part of the shard, at its next record. */
    private interface Source {
        RecordView current();

        void advance() throws IOException;
    }

    /** All visible records, sorted by {@code order} and then key. */
    public Scan scan() throws IOException {
        List<Source> sources = new ArrayList<>();
        for (Iterable<RecordView> memtable : memtables()) {
            sources.add(new Source() {
                private final Iterator<RecordView> records = memtable.iterator();
                private RecordView current;

                @Override
                public RecordView current() {
                    return current;
                }

                @Override
                public void advance() {
                    current = records.hasNext() ? records.next() : null;
                }
            });
        }
        for (StoreParts.Part part : parts.segments) {
            sources.add(new Source() {
                private final SegmentReader reader = new SegmentReader(part.segment(), deadline);
                private MemorySegment memory = MemorySegment.ofArray(new long[512]);
                private long row = part.firstRow();
                private RecordView current;

                @Override
                public RecordView current() {
                    return current;
                }

                @Override
                public void advance() throws IOException {
                    while (row < part.endRow() && !parts.isVisible(part, row, position)) {
                        row++;
                    }
                    current = row < part.endRow() ? reader.read(row, this::room) : null;
                    row++; // Only now: after an error, the next call reads the same row again.
                }

                private MemorySegment room(long size, long alignment) {
                    if (memory.byteSize() < size) {
                        memory = MemorySegment.ofArray(new long[Math.toIntExact(size / Long.BYTES * 3 / 2)]);
                    }
                    return memory.asSlice(0, size);
                }
            });
        }
        for (Source source : sources) {
            source.advance();
        }
        return new Scan() {
            private Source last;

            @Override
            public RecordView next() throws IOException {
                parts();
                if (last != null) {
                    last.advance();
                }
                last = null;
                for (Source source : sources) {
                    if (source.current() != null && (last == null || isBefore(source.current(), last.current()))) {
                        last = source;
                    }
                }
                return last == null ? null : last.current();
            }
        };
    }

    private static boolean isBefore(RecordView a, RecordView b) {
        int byOrder = Long.compareUnsigned(a.order(), b.order());
        return byOrder != 0 ? byOrder < 0 : Keys.compare(a.key(), 0, a.keySize(), b.key()) < 0;
    }

    /** Counts what lies between two values of {@code order}, both included, without reading the records. */
    ShardStore.Usage usage(long low, long high) throws IOException {
        long records = 0;
        long bytes = 0;
        for (Iterable<RecordView> memtable : memtables()) {
            for (RecordView record : memtable) {
                if (Long.compareUnsigned(record.order(), low) >= 0 && Long.compareUnsigned(record.order(), high) <= 0) {
                    records++;
                    bytes += record.size();
                }
            }
        }
        for (StoreParts.Part part : parts.segments) {
            SegmentReader reader = new SegmentReader(part.segment(), deadline);
            long end = high == -1L ? part.endRow() : Math.min(part.endRow(), reader.firstFrom(high + 1));
            for (long row = Math.max(part.firstRow(), reader.firstFrom(low)); row < end; row++) {
                if (parts.isVisible(part, row, position)) {
                    records++;
                    bytes += reader.sizeFromKeys(row);
                }
            }
        }
        return new ShardStore.Usage(records, bytes);
    }

    /** Takes the {@code order} and the size of one record. */
    interface SizeUser {
        void use(long order, long size);
    }

    /** Gives the size of each record between two values of {@code order}, both included, in no order. */
    void eachSize(long low, long high, SizeUser user) throws IOException {
        for (Iterable<RecordView> memtable : memtables()) {
            for (RecordView record : memtable) {
                if (Long.compareUnsigned(record.order(), low) >= 0 && Long.compareUnsigned(record.order(), high) <= 0) {
                    user.use(record.order(), record.size());
                }
            }
        }
        for (StoreParts.Part part : parts.segments) {
            SegmentReader reader = new SegmentReader(part.segment(), deadline);
            long end = Math.min(part.endRow(), reader.endOf(high));
            for (long row = Math.max(part.firstRow(), reader.firstFrom(low)); row < end; row++) {
                if (parts.isVisible(part, row, position)) {
                    user.use(reader.order(row), reader.sizeFromKeys(row));
                }
            }
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            store.viewClosed(this);
            parts.release();
        }
    }
}
