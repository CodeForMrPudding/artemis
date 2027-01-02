package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The records of one shard replica: memtables for the newest entries, and segments for the rest (DES-005).
 *
 * <p>One thread applies the committed entries in order. Any number of threads read through a {@link ShardView},
 * which takes no lock and shows the shard at one position. A flush runs in the background.
 *
 * <p>Two locks, always taken in this order:
 * <ul>
 *   <li>{@code changing}: changes of the manifest run one after another, so it is held while a segment is
 *       written;
 *   <li>{@code applying}: entries are applied one after another, and a flush changes over between two of them.
 *       It is held while an entry looks for the record it replaces, which may read from disk.
 * </ul>
 */
public final class ShardStore implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ShardStore.class);

    static final String SEGMENTS_DIRECTORY = "segments";
    static final String MANIFEST_FILE = "manifest";
    /** No shard gets so many entries or terms. A larger number from another node leaves no room to go on. */
    private static final long MOST_POSITION = 1L << 62;
    /** Where a snapshot arrives. */
    static final String INCOMING_DIRECTORY = "incoming";

    private static final long NONE = Long.MIN_VALUE;
    /** A year: as good as no limit, and far from an overflow. */
    private static final long PATIENT = 365L * 24 * 3_600 * 1_000_000_000;
    /** How many entries of a batch look for their old records at the same time. */
    private static final int LOOKUPS = 8;
    private static final int SMALLEST_BATCH = 4;
    private static final long VIEW_CHECKS = 6;
    /** The manifest names its segments in this order. */
    private static final Comparator<Manifest.Segment> BY_NUMBER = Comparator.comparingLong(Manifest.Segment::number);

    /** What readers see: the applied position with everything that belongs to it. */
    private record Shown(long position, long term, long records, long bytes, StoreParts parts,
                         Supplier<byte[]> state) {

        Shown with(StoreParts other) {
            return new Shown(position, term, records, bytes, other, state);
        }

        /** After an entry, which may bring a new state of {@code replication}. */
        Shown after(long at, AppliedEntry entry, long recordsNow, long bytesNow, StoreParts partsNow) {
            return new Shown(at, entry.term(), recordsNow, bytesNow, partsNow,
                    entry.state() == null ? state : entry.state());
        }
    }

    /** A memtable that was closed for writing, and the shard at its last entry. */
    private record Pending(Memtable memtable, Shown at) {
    }

    /** The record of a key that is not gone: in a memtable, or a row of a segment. */
    private record Old(Memtable memtable, int place, StoreParts.Part part, long row, long size) {
    }

    /** How many records there are, and their size (DES-013). */
    public record Usage(long records, long bytes) {
    }

    private final ReplicaPlace place;
    private final StoreShared shared;
    private final Disk disk;
    private final Background background;
    private final StoreSettings settings;
    private final Trash trash;
    private final Path replica;
    private final Path segments;
    private final ShardLog log;
    private final AtomicLong manifestNumber;
    private final ShardIndex index;
    private final int dimension;
    private final Compactor compactor;
    private final AtomicLong nextSegment;
    /**
     * Segments that belong to the shard no more, and whose files stay until their last view is closed. Some
     * are of the stores before this one, which delete them.
     */
    private final Set<Long> leaving = ConcurrentHashMap.newKeySet();

    private final ReentrantLock changing = new ReentrantLock();
    private final ReentrantLock applying = new ReentrantLock();

    // Guarded by `changing`.
    private Manifest manifest;
    private Throwable dead;

    // Guarded by `applying`.
    private long logBytes;
    private long firstEntry = NONE;
    /** The rows marked as gone while a compaction moves the marks of its segments, otherwise null. */
    private List<Mark> newMarks;
    /** Why an entry was applied in part. Readers do not see it, and nothing is applied or flushed after it. */
    private Throwable halfApplied;

    /** When a memtable was full. Set under `applying`. */
    private volatile long lastFull;
    /** Set under `applying`, and taken away under both locks. */
    private volatile Pending pending;
    private volatile Shown shown;
    private volatile long flushedPosition;
    /** The failure of the last try to flush, with its time. A flush that succeeds takes it away. Set under `changing`. */
    private volatile Failure lastFailure;
    private volatile boolean closed;
    /** Whether the index was told of this store. */
    private volatile boolean started;
    /** Ends the metrics of this store. */
    private volatile Runnable measuring = () -> {
    };
    /** Whether a {@link SnapshotTarget} uses the directory of arriving files. */
    private final AtomicBoolean receiving = new AtomicBoolean();
    /** Whether a {@link CheckpointFile} is written. */
    private final AtomicBoolean checkpointing = new AtomicBoolean();
    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicBoolean retryPlanned = new AtomicBoolean();
    private final AtomicInteger helpers = new AtomicInteger();

    private final Set<ShardView> views = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean viewCheckPlanned = new AtomicBoolean();

    /**
     * @param opened the segments that the manifest names, in its order. The store holds them for itself
     * @param manifestNumber gets the number of each manifest once it is on disk; the log uses it
     * @param inUse the numbers of older segments that {@link #start} does not delete
     */
    ShardStore(ReplicaPlace place, Manifest manifest, List<Segment> opened, ShardLog log,
               AtomicLong manifestNumber, Set<Long> inUse) throws IOException {
        this.place = place;
        this.shared = place.stores();
        this.disk = shared.disk();
        this.background = shared.background();
        this.settings = shared.settings();
        this.trash = shared.trash();
        this.replica = place.directory();
        this.segments = place.segments();
        this.log = log;
        this.manifestNumber = manifestNumber;
        this.index = place.index();
        this.leaving.addAll(inUse);
        this.dimension = manifest.dimension();
        this.flushedPosition = manifest.flushed();
        this.manifest = manifest;
        this.nextSegment = new AtomicLong(manifest.nextSegment());
        this.lastFull = background.nanoTime();
        List<StoreParts.Part> parts = new ArrayList<>();
        for (int i = 0; i < opened.size(); i++) {
            Manifest.Segment described = manifest.segments().get(i);
            SegmentReader reader = new SegmentReader(opened.get(i), deadline());
            parts.add(new StoreParts.Part(described.number(), opened.get(i), described.files(), described.gone(),
                    RowMarks.NONE, reader.firstFrom(manifest.low()), reader.endOf(manifest.high())));
        }
        this.compactor = new Compactor(this, shared);
        opened.forEach(segment -> segment.tellOfDamage(log::damageFound)); // What came before is in the report.
        Memtable empty = new Memtable(shared.memory());
        StoreParts first = new StoreParts(List.of(empty), parts, manifest.low(), manifest.high());
        try {
            shown = new Shown(manifest.flushed(), manifest.term(), manifest.records(), manifest.bytes(), first,
                    manifest::state);
        } catch (Error e) { // No memory. Nobody else can let the segments go.
            first.release();
            throw e;
        }
        empty.release();
    }

    private long deadline() {
        return background.nanoTime() + settings.lookupNanos();
    }

    /**
     * Deletes what a crash left in the directory, and tells the index that the shard is ready. Called once,
     * before the first entry is applied. The caller then applies the log from the flushed position on.
     *
     * @throws IOException when a log file of a manifest that was never written could not be deleted. The next
     *     flush would use its number, so nothing goes on before it is gone. The same call may be made again
     * @throws IllegalStateException when the store or the storage of the node is closed
     */
    public void start() throws IOException {
        place.logs().open().during(() -> { // Later, another process may use the directory.
            startNow();
            return null;
        });
    }

    private void startNow() throws IOException {
        checkOpen();
        log.syncFirst(); // The caller did it already (DES-005, Opening a shard).
        log.deleteLeftovers();
        changing.lock();
        try {
            deleteLeftovers();
        } finally {
            changing.unlock();
        }
        shared.started(this);
        started = true;
        index.opened(view(background.nanoTime() + PATIENT));
        compactor.start();
        shared.check().add(this);
        measuring = shared.metrics().measure(this);
    }

    private void deleteLeftovers() throws IOException {
        trash.delete(replica.resolve(MANIFEST_FILE + LogFormat.UNFINISHED));
        trash.deleteTree(replica.resolve(INCOMING_DIRECTORY));
        Path checkpoint = CheckpointFile.pathIn(replica);
        trash.delete(checkpoint.resolveSibling(checkpoint.getFileName() + LogFormat.UNFINISHED));
        Map<String, Manifest.Segment> named = new HashMap<>();
        for (Manifest.Segment segment : manifest.segments()) {
            named.put(Long.toString(segment.number()), segment);
        }
        boolean deleted = false;
        for (String name : new TreeSet<>(disk.list(segments))) {
            Path directory = segments.resolve(name);
            Manifest.Segment segment = named.get(name);
            if (segment == null) {
                if (LogFormat.isNumber(name)) {
                    nextSegment.accumulateAndGet(Long.parseLong(name) + 1, Math::max); // No number is used twice.
                    if (leaving.contains(Long.parseLong(name))) {
                        continue;
                    }
                }
                trash.deleteTree(directory);
                deleted = true;
                continue;
            }
            deleteTemporaryFiles(directory);
        }
        if (deleted) {
            disk.syncDirectory(segments);
        }
    }

    /** Deletes what a segment does not consist of. */
    private void deleteTemporaryFiles(Path directory) throws IOException {
        for (String file : disk.list(directory)) {
            if (Segment.TYPES.stream().noneMatch(type -> type.fileName().equals(file))) {
                trash.delete(directory.resolve(file));
            }
        }
    }

    // ---- Checking ----

    /**
     * Checks the bytes of an entry before they enter the log: the format, and that the kind and the dimension
     * fit this shard. A shard of events has dimension 0.
     */
    public void check(MemorySegment entry) throws CorruptRecordException {
        RecordCodec.check(entry, 0, entry.byteSize());
        RecordView view = RecordCodec.open(entry, 0, entry.byteSize());
        boolean isEvent = view.kind() == RecordCodec.KIND_EVENT;
        if (isEvent != (dimension == 0)) {
            throw RecordCodec.corrupt("kind " + view.kind() + " does not fit this shard", RecordCodec.OFFSET_KIND);
        }
        if (view.kind() == RecordCodec.KIND_PUT && view.dimension() != dimension) {
            throw RecordCodec.corrupt("dimension is " + view.dimension() + ", this shard has " + dimension,
                    RecordCodec.OFFSET_DIMENSION);
        }
    }

    // ---- Applying ----

    /**
     * Applies committed entries in their order. Entries that were applied before change nothing. While there is
     * no memory for memtables it waits, at most 10 s for each entry, or as long as the flush takes that it runs
     * itself.
     *
     * @param first the position of the first entry, at most one after the applied position
     * @return the applied position
     * @throws Damaged when a segment that had to be read is damaged
     * @throws LogFailed when the log failed, nobody knows which manifest is on disk, or memory ran out in the
     *     middle of an entry. It stays that way
     * @throws IOException when a file could not be opened, no block of the cache or no memory for a memtable came
     *     free in time, or the memtables could not be flushed three times in a row. The entry had no effect, those before it had
     *     theirs, and the same call may be made again
     */
    public long apply(long first, List<AppliedEntry> entries) throws IOException {
        readTogether(first, entries);
        applying.lock();
        try {
            if (halfApplied != null) {
                throw new LogFailed("an entry of " + replica + " was applied in part", halfApplied);
            }
            for (int i = 0; i < entries.size(); i++) {
                long position = first + i;
                if (position > shown.position()) {
                    makeRoom(entries.get(i));
                    if (position != shown.position() + 1) {
                        throw new IllegalArgumentException("position is " + position + ", must be "
                                + (shown.position() + 1));
                    }
                    applyOne(position, entries.get(i));
                }
            }
            return shown.position();
        } finally {
            applying.unlock();
        }
    }

    private void applyOne(long position, AppliedEntry entry) throws IOException {
        Shown before = shown;
        switch (entry.kind()) {
            case RECORD -> applyRecord(before, position, entry);
            case RAISE_LOW -> raiseLow(before, position, entry);
            case NOTHING -> shown = before.after(position, entry, before.records(), before.bytes(), before.parts());
        }
        logBytes += entry.size();
        if (firstEntry == NONE) {
            firstEntry = background.nanoTime();
            background.schedule(this::flushOld, settings.flushAfterNanos());
        }
    }

    private void applyRecord(Shown before, long position, AppliedEntry entry) throws IOException {
        RecordView record;
        try {
            record = RecordCodec.open(entry.body(), 0, entry.body().byteSize());
        } catch (CorruptRecordException e) {
            throw new IllegalArgumentException("the entry at position " + position + " was not checked", e);
        }
        StoreParts parts = before.parts();
        long records = before.records();
        long bytes = before.bytes();
        if (parts.isInRange(record.order())) {
            Memtable active = parts.memtables.getFirst();
            MemorySegment key = record.key();
            Old old = findOld(parts, record.order(), key, deadline()); // What may fail often comes before any change.
            try {
                RecordView added = null;
                if (record.kind() != RecordCodec.KIND_DELETE) {
                    added = active.record(active.add(record, position));
                    records++;
                    bytes += record.size();
                }
                if (old != null) {
                    markGone(active, old, position);
                    records--;
                    bytes -= old.size();
                }
                if (added != null || old != null) {
                    tellIndex(position, added, old == null ? null : key);
                }
                shown = before.after(position, entry, records, bytes, parts);
            } catch (RuntimeException | Error e) {
                // Too little memory, for example. Applied again, the entry would meet its own traces.
                halfApplied = e;
                throw log.fail(e);
            }
            return;
        }
        if (settings.has(Mistake.OUTSIDE_RANGE_COUNTS)) {
            records++;
        }
        shown = before.after(position, entry, records, bytes, parts);
    }

    private void markGone(Memtable active, Old old, long position) {
        if (old.part() != null) {
            active.markRow(old.part().number(), (int) old.row(), position);
            if (newMarks != null) {
                newMarks.add(new Mark(old.part().number(), (int) old.row(), position));
            }
            return;
        }
        old.memtable().markGone(old.place(), position);
        if (old.memtable() != active) {
            active.noteGone(old.place(), position); // It is being flushed, and gets a row in a segment.
        }
    }

    private void tellIndex(long position, RecordView added, MemorySegment goneKey) {
        try {
            index.applied(position, added, goneKey);
        } catch (RuntimeException e) {
            LOG.error("The index of {} failed at position {}.", replica, position, e);
        }
    }

    private static Old findOld(StoreParts parts, long order, MemorySegment key, long deadline) throws IOException {
        for (Memtable memtable : parts.memtables) {
            int place = memtable.find(order, key);
            if (place != 0) { // The newest record of the key. When it is gone, all older ones are too.
                return memtable.gone(place) != 0 ? null
                        : new Old(memtable, place, null, 0, memtable.record(place).size());
            }
        }
        for (StoreParts.Part part : parts.segments.reversed()) {
            SegmentReader reader = new SegmentReader(part.segment(), deadline);
            long row = reader.find(order, key);
            if (row >= part.firstRow() && row < part.endRow() && parts.gone(part, row) == 0) {
                return new Old(null, 0, part, row, reader.sizeFromKeys(row));
            }
        }
        return null;
    }

    /** Rows and records below the new end no longer count. They stay where they are until compaction. */
    private void raiseLow(Shown before, long position, AppliedEntry entry) throws IOException {
        StoreParts parts = before.parts();
        long records = before.records();
        long bytes = before.bytes();
        if (Long.compareUnsigned(entry.low(), parts.low) > 0) {
            List<StoreParts.Part> segmentParts = new ArrayList<>();
            for (StoreParts.Part part : parts.segments) {
                SegmentReader reader = new SegmentReader(part.segment(), deadline());
                long first = Math.min(part.endRow(), Math.max(part.firstRow(), reader.firstFrom(entry.low())));
                for (long row = part.firstRow(); row < first; row++) {
                    if (parts.gone(part, row) == 0) {
                        records--;
                        bytes -= reader.sizeFromKeys(row);
                    }
                }
                segmentParts.add(part.withRange(first, part.endRow()));
            }
            for (Memtable memtable : parts.memtables) {
                for (int place = memtable.firstFrom(parts.low); place != 0; place = memtable.next(place)) {
                    RecordView record = memtable.record(place);
                    if (Long.compareUnsigned(record.order(), entry.low()) >= 0) {
                        break;
                    }
                    if (memtable.gone(place) == 0) {
                        records--;
                        bytes -= record.size();
                    }
                }
            }
            StoreParts next = new StoreParts(parts.memtables, segmentParts, entry.low(), parts.high);
            shown = before.after(position, entry, records, bytes, next);
            parts.release();
        } else {
            shown = before.after(position, entry, records, bytes, parts);
        }
    }

    /** The key that an entry writes, copied, so that nobody needs the entry after {@code apply} returns. */
    private record Wanted(long position, long order, MemorySegment key) {
    }

    /**
     * Lets the blocks that the look-ups of a batch need be read at the same time, and not one after another.
     * A shard has at most {@link #LOOKUPS} such helpers in all, because each keeps the keys of its batch in
     * memory, and the background may be far behind.
     */
    private void readTogether(long first, List<AppliedEntry> entries) {
        if (entries.size() < SMALLEST_BATCH || helpers.get() >= LOOKUPS || shown.parts().segments.isEmpty()) {
            return;
        }
        List<Wanted> wanted = new ArrayList<>();
        for (int i = 1; i < entries.size(); i++) { // The applying thread starts with the first one itself.
            AppliedEntry entry = entries.get(i);
            if (entry.kind() == AppliedEntry.Kind.RECORD) {
                try {
                    RecordView record = RecordCodec.open(entry.body(), 0, entry.body().byteSize());
                    wanted.add(new Wanted(first + i, record.order(),
                            MemorySegment.ofArray(record.key().toArray(ValueLayout.JAVA_BYTE))));
                } catch (CorruptRecordException e) {
                    return; // The applying thread meets it too.
                }
            }
        }
        AtomicInteger next = new AtomicInteger();
        for (int i = 0; i < wanted.size() && helpers.get() < LOOKUPS; i++) {
            helpers.incrementAndGet();
            background.execute(() -> {
                try {
                    lookUp(next, wanted);
                } finally {
                    helpers.decrementAndGet();
                }
            });
        }
    }

    private void lookUp(AtomicInteger next, List<Wanted> wanted) {
        for (int n = next.getAndIncrement(); n < wanted.size(); n = next.getAndIncrement()) {
            Wanted one = wanted.get(n);
            if (one.position() <= shown.position() || closed) {
                continue;
            }
            try (ShardView view = view(deadline())) {
                findOld(view.parts(), one.order(), one.key(), deadline());
            } catch (IOException | RuntimeException e) {
                return; // The applying thread meets the same error and reports it.
            }
        }
    }

    // ---- Room for the next entry ----

    /** Waits until the entry fits. The lock is given back meanwhile, so that a flush can change over. */
    private void makeRoom(AppliedEntry entry) throws IOException {
        long size = entry.kind() == AppliedEntry.Kind.RECORD ? entry.body().byteSize() : 0;
        long shortSince = NONE;
        while (true) {
            checkOpen();
            if (logBytes >= settings.flushAfterLogBytes() && pending == null) {
                roll();
                flushSoon();
            }
            Memtable active = shown.parts().memtables.getFirst();
            long before = active.usedBytes();
            Memtable.Room room = size == 0 && entry.kind() != AppliedEntry.Kind.RECORD ? Memtable.Room.YES
                    : active.room(size);
            switch (room) {
                case YES -> {
                    if (active.usedBytes() > before) {
                        shared.memoryTaken();
                    }
                    return;
                }
                case FULL -> {
                    shortSince = NONE; // There is memory, and the wait for a flush has no limit.
                    lastFull = background.nanoTime();
                    if (pending == null) {
                        roll();
                        flushSoon();
                    } else {
                        withoutLock(this::flushPatiently);
                    }
                }
                case NO_MEMORY -> {
                    throwAfterFailures();
                    long now = background.nanoTime();
                    if (shortSince == NONE) {
                        shortSince = now;
                    }
                    long left = shortSince + settings.memoryNanos() - now;
                    if (left <= 0) {
                        LOG.warn("{} got no memory for its records in {} ms. The entry after position {} was not "
                                + "applied.", replica, settings.memoryNanos() / 1_000_000, shown.position());
                        throw new IOException("no memory for the records of " + replica + " came free in "
                                + settings.memoryNanos() / 1_000_000 + " ms");
                    }
                    withoutLock(() -> shared.waitForMemory(left));
                }
            }
        }
    }

    private record Failure(Throwable cause, long at) {
    }

    private interface Work {
        void run() throws IOException;
    }

    private void withoutLock(Work work) throws IOException {
        applying.unlock();
        try {
            work.run();
        } finally {
            applying.lock();
        }
    }

    /** Flushes on the thread that needs the room, or waits for the one that does it already. */
    private void flushPatiently() throws IOException {
        throwAfterFailures();
        long rest = untilNextTry();
        if (rest > 0) {
            background.pause(rest);
            return; // The background may have flushed meanwhile.
        }
        try {
            flushPending(false);
        } catch (LogFailed e) {
            throw e;
        } catch (IOException e) {
            LOG.warn("A flush of {} failed. It is tried again.", replica, e);
        }
    }

    /** How long a flush that failed is left alone by all but {@link #flush} (DES-005, Failure handling). */
    private long untilNextTry() {
        Failure last = lastFailure;
        return last == null ? 0 : last.at() + settings.retryNanos() - background.nanoTime();
    }

    /** Whether the log has ended, so that no later flush can succeed. */
    private boolean isOver() {
        Failure last = lastFailure;
        return last != null && last.cause() instanceof LogFailed;
    }

    private void throwAfterFailures() throws IOException {
        Failure last = lastFailure;
        if (last != null && last.cause() instanceof LogFailed failed) {
            throw failed; // No later flush can succeed, so waiting for one would never end.
        }
        if (failures.get() >= settings.failuresTold() && last != null) {
            throw new IOException("the memtable of " + replica + " could not be flushed", last.cause());
        }
    }

    // ---- Flushing ----

    /** Closes the newest memtable for writing and puts a new one before it. Under {@code applying}. */
    private void roll() {
        Shown now = shown;
        Memtable full = now.parts().memtables.getFirst();
        Memtable next = new Memtable(shared.memory());
        StoreParts parts = new StoreParts(List.of(next, full), now.parts().segments, now.parts().low,
                now.parts().high);
        next.release();
        pending = new Pending(full, now);
        shown = now.with(parts);
        logBytes = 0;
        firstEntry = NONE;
        now.parts().release();
    }

    /**
     * Writes everything applied so far into the segments, at once, also when a flush failed a short time ago.
     *
     * @return the flushed position
     * @throws IOException when it failed; the entries stay in the log and in memory, and the flush is tried again
     */
    public long flush() throws IOException {
        flushPending(true);
        applying.lock();
        try {
            checkOpen();
            if (pending == null && shown.position() > flushedPosition) {
                roll();
            }
        } finally {
            applying.unlock();
        }
        flushPending(true);
        return flushedPosition;
    }

    /** What came of a flush for memory. */
    enum Freed {
        YES,
        /** There was nothing, the last try failed a short time ago, or the log has ended. */
        NOTHING,
        /** Another thread flushes or uses the store now. */
        BUSY
    }

    /**
     * Flushes so that memory comes free, for any shard of the node.
     *
     * @param isPatient whether to wait until other threads are done with the store
     */
    Freed flushForMemory(boolean isPatient) throws IOException {
        if (closed || isOver()) {
            return Freed.NOTHING;
        }
        if (isPatient) {
            changing.lock();
        } else if (!changing.tryLock()) {
            return Freed.BUSY;
        }
        try {
            boolean flushed = flushPending(false);
            if (isPatient) {
                applying.lock();
            } else if (!applying.tryLock()) {
                return flushed ? Freed.YES : Freed.BUSY;
            }
            try {
                if (closed || pending != null || shown.position() == flushedPosition) {
                    return flushed ? Freed.YES : Freed.NOTHING;
                }
                roll();
            } finally {
                applying.unlock();
            }
            return flushPending(false) || flushed ? Freed.YES : Freed.NOTHING;
        } finally {
            changing.unlock();
        }
    }

    /** The flushed position. */
    public long flushedPosition() {
        return flushedPosition;
    }

    private void flushSoon() {
        background.execute(this::flushInBackground);
    }

    private void flushInBackground() {
        if (isOver()) {
            return; // The log said so when it ended.
        }
        try {
            if (!flushPending(false) && pending != null && !closed && !isOver()) {
                planRetry(Math.max(1, untilNextTry())); // Another thread tried a short time ago, and failed.
            }
        } catch (LogFailed e) {
            LOG.error("The log of {} failed during a flush.", replica, e);
        } catch (IOException | RuntimeException e) {
            LOG.warn("A flush of {} failed. It is tried again.", replica, e);
        }
    }

    /** Whoever started the flush that failed, the background tries it again (DES-005, Failure handling). */
    private void planRetry(long nanos) {
        if (retryPlanned.compareAndSet(false, true)) {
            background.schedule(() -> {
                retryPlanned.set(false);
                flushInBackground();
            }, nanos);
        }
    }

    /** Flushes a memtable whose first entry is old. */
    private void flushOld() {
        applying.lock();
        try {
            if (closed || isOver() || firstEntry == NONE
                    || background.nanoTime() - firstEntry < settings.flushAfterNanos()) {
                return; // It was flushed for another reason, and the next first entry plans its own time.
            }
            if (pending == null) {
                roll();
            } else {
                background.schedule(this::flushOld, settings.retryNanos());
            }
        } finally {
            applying.unlock();
        }
        flushInBackground();
    }

    /**
     * Runs the flush of the closed memtable, if there is one.
     *
     * @param atOnce also when the last try failed a short time ago
     * @return whether it was flushed
     */
    private boolean flushPending(boolean atOnce) throws IOException {
        changing.lock();
        try {
            Pending now = pending;
            if (now == null || closed || !atOnce && untilNextTry() > 0) {
                return false;
            }
            try {
                // Inside, so that whoever waits for a flush learns that none will come.
                if (dead != null) {
                    throw new LogFailed("a manifest of " + replica + " could not be put in force", dead);
                }
                log.checkNotFailed(); // Otherwise a whole segment would be written for nothing.
                write(now);
                failures.set(0);
                lastFailure = null;
            } catch (IOException | RuntimeException | Error e) { // No memory, for example: it is tried again too.
                lastFailure = new Failure(e, background.nanoTime());
                failures.incrementAndGet();
                if (!(e instanceof LogFailed)) {
                    planRetry(settings.retryNanos());
                }
                throw e;
            }
        } finally {
            changing.unlock();
        }
        if (background.nanoTime() - lastFull >= settings.quietNanos()) {
            try {
                log.startSmallFile();
            } catch (IOException e) {
                LOG.warn("The log of {} could not start a small file.", replica, e);
            }
        }
        compactor.request();
        return true;
    }

    /** A segment that is written and opened, and that no manifest names yet. */
    record NewSegment(long number, Path directory, Segment segment, List<Manifest.File> files) {

        Manifest.Segment described(long[] gone) {
            return new Manifest.Segment(number, segment.rows(), files, gone);
        }

        long[] noneGone() {
            return new long[Manifest.Segment.words(segment.rows())];
        }
    }

    /** The segment of a flush: its rows by the place of their records, for the marks made meanwhile. */
    private record Written(NewSegment made, int[] places, long[] byPlace) {
    }

    /** Gives the records of a new segment in their order. */
    interface Rows {
        void writeTo(SegmentWriter writer) throws IOException;
    }

    private void write(Pending flushed) throws IOException {
        Shown at = flushed.at();
        Written written = null;
        Manifest next;
        List<StoreParts.Part> old;
        long[] gone;
        try {
            written = writeSegment(flushed);
            if (!settings.has(Mistake.MANIFEST_BEFORE_LOG_SYNC)) {
                log.sync();
            }
            old = withMarks(shown.parts(), at.position());
            gone = written == null ? null : written.made().noneGone();
            next = describe(flushed, old, written, gone);
            VersionedFile.replace(disk, replica.resolve(MANIFEST_FILE), Manifest.KIND, next.encode(),
                    settings.mistakes());
        } catch (VersionedFile.NameUnsure e) {
            // Nobody knows which manifest is on disk, so its files stay.
            dead = e;
            if (written != null) {
                written.made().segment().release();
            }
            throw log.fail(e);
        } catch (IOException | RuntimeException | Error e) { // The manifest before is still there.
            if (written != null) {
                discard(written.made());
            }
            throw e;
        }
        manifest = next;
        manifestNumber.set(next.number());
        try {
            changeOver(old, written, gone);
        } catch (RuntimeException | Error e) {
            throw readersAreBehind(e);
        } finally {
            if (written != null) {
                written.made().segment().release(); // The parts hold it now.
            }
        }
        flushedPosition = at.position();
        log.flushedTo(at.position());
    }

    /**
     * Ends the use of the log after a failure between a manifest and the change for readers, which only a lack of
     * memory can cause. Readers still see the parts of the manifest before. Another manifest made from those would
     * leave out what this one has, so none is written any more. A start goes on from the manifest on disk.
     */
    private LogFailed readersAreBehind(Throwable cause) {
        dead = cause; // First, because the rest takes memory.
        return log.fail(cause);
    }

    /** Writes the records that are not gone at the flushed position. Null when there are none. */
    private Written writeSegment(Pending flushed) throws IOException {
        Memtable memtable = flushed.memtable();
        long position = flushed.at().position();
        StoreParts parts = flushed.at().parts();
        int[] places = new int[memtable.count()];
        int rows = 0;
        for (int place = memtable.firstFrom(parts.low); place != 0; place = memtable.next(place)) {
            if (memtable.isVisible(place, position) && parts.isInRange(memtable.record(place).order())) {
                places[rows++] = place;
            }
        }
        if (rows == 0) {
            return null;
        }
        places = Arrays.copyOf(places, rows);
        int[] inOrder = places;
        long[] byPlace = new long[rows]; // Made now, because little may fail once the manifest is on disk.
        for (int row = 0; row < rows; row++) {
            byPlace[row] = (long) places[row] << 32 | row;
        }
        Arrays.sort(byPlace);
        return new Written(writeSegment(writer -> {
            for (int place : inOrder) {
                writer.add(memtable.record(place));
            }
        }), places, byPlace);
    }

    /** Writes, syncs and opens a segment that no manifest names yet. It deletes what it wrote when it fails. */
    NewSegment writeSegment(Rows rows) throws IOException {
        long number = nextSegment.getAndIncrement();
        Path directory = segments.resolve(Long.toString(number));
        Disk through = settings.segmentDisk().apply(disk);
        through.createDirectory(directory);
        Segment segment = null;
        try {
            try (SegmentWriter writer = new SegmentWriter(through, directory, dimension)) {
                rows.writeTo(writer);
                writer.finish();
            }
            try {
                deleteTemporaryFiles(directory); // The writer may have left one that it could not delete.
            } catch (IOException e) {
                LOG.warn("The directory {} could not be read. The next start looks for temporary files.", directory, e);
            }
            through.syncDirectory(segments);
            // Opened before the manifest names it, so nothing can fail after that.
            try {
                segment = Segment.open(disk, background, shared.cache(), directory, dimension, deadline());
            } catch (Damaged e) { // No record is lost: the files are written again from what is still there.
                throw new IOException("the new segment " + directory + " is not what was written", e);
            }
            segment.tellOfDamage(log::damageFound);
            List<Manifest.File> files = new ArrayList<>();
            for (BlockFileType type : Segment.TYPES) {
                BlockFile file = segment.file(type);
                files.add(new Manifest.File(type, file.fileSize(), file.checksum()));
            }
            return new NewSegment(number, directory, segment, List.copyOf(files));
        } catch (IOException | RuntimeException | Error e) {
            if (segment != null) {
                segment.release();
            }
            trash.deleteTree(directory);
            throw e;
        }
    }

    private void discard(NewSegment segment) {
        segment.segment().release();
        trash.deleteTree(segment.directory());
    }

    /** The segments with new bits, for every row that is gone at this position. */
    private static List<StoreParts.Part> withMarks(StoreParts parts, long position) {
        Map<Long, long[]> changed = new HashMap<>();
        Map<Long, StoreParts.Part> byNumber = new HashMap<>();
        for (StoreParts.Part part : parts.segments) {
            byNumber.put(part.number(), part);
            part.moved().each((row, since) -> {
                if (since <= position) {
                    changed.computeIfAbsent(part.number(), s -> part.gone().clone())[row >>> 6] |= 1L << row;
                }
            });
        }
        for (Memtable memtable : parts.memtables) {
            memtable.eachMark((segment, row, since) -> {
                StoreParts.Part part = byNumber.get(segment);
                if (since <= position && part != null) {
                    changed.computeIfAbsent(segment, s -> part.gone().clone())[row >>> 6] |= 1L << row;
                }
            });
        }
        return parts.segments.stream().map(part -> changed.containsKey(part.number())
                ? part.withGone(changed.get(part.number()), part.moved().after(position)) : part).toList();
    }

    private Manifest describe(Pending flushed, List<StoreParts.Part> old, Written written, long[] gone) {
        Shown at = flushed.at();
        List<Manifest.Segment> described = new ArrayList<>();
        for (StoreParts.Part part : old) {
            described.add(new Manifest.Segment(part.number(), part.segment().rows(), part.files(), part.gone()));
        }
        if (written != null) {
            described.add(written.made().described(gone));
            described.sort(BY_NUMBER); // A compaction may have taken a higher number meanwhile.
        }
        return new Manifest(manifest.number() + 1, manifest.id(), manifest.collection(), manifest.dimension(),
                at.parts().low, at.parts().high, at.position(), at.term(), at.records(), at.bytes(), at.state().get(),
                described, nextSegment.get(), manifest.firstLogFile());
    }

    /** Puts the new segment in the place of its memtable, between two entries. Nothing here reads a file. */
    private void changeOver(List<StoreParts.Part> old, Written written, long[] gone) {
        applying.lock();
        try {
            Shown now = shown;
            StoreParts parts = now.parts();
            Memtable active = parts.memtables.getFirst();
            Memtable flushed = parts.memtables.getLast();
            List<StoreParts.Part> next = new ArrayList<>();
            for (int i = 0; i < old.size(); i++) { // The range may have changed since, but not the segments.
                next.add(parts.segments.get(i).withGone(old.get(i).gone(), old.get(i).moved()));
            }
            if (written != null) {
                NewSegment made = written.made();
                active.useNotes(made.number(), place -> rowOf(written.byPlace(), place));
                int first = firstRowFrom(flushed, written.places(), parts.low);
                next.add(new StoreParts.Part(made.number(), made.segment(), made.files(), gone, RowMarks.NONE,
                        first, written.places().length));
                next.sort(Comparator.comparingLong(StoreParts.Part::number));
            }
            if (settings.has(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_FLUSH)) {
                throw new OutOfMemoryError("for a test");
            }
            StoreParts changed = new StoreParts(List.of(active), next, parts.low, parts.high);
            shown = now.with(changed);
            pending = null;
            parts.release();
        } finally {
            applying.unlock();
        }
    }

    private static int rowOf(long[] byPlace, int place) {
        int at = Arrays.binarySearch(byPlace, (long) place << 32);
        return (int) byPlace[at < 0 ? -at - 1 : at];
    }

    private static int firstRowFrom(Memtable memtable, int[] places, long low) {
        int from = 0;
        int to = places.length;
        while (from < to) {
            int middle = from + to >>> 1;
            if (Long.compareUnsigned(memtable.record(places[middle]).order(), low) < 0) {
                from = middle + 1;
            } else {
                to = middle;
            }
        }
        return from;
    }

    // ---- Compacting ----

    /**
     * The segments as the manifest describes them, held, and its range. It holds no memtable, because a job may
     * take minutes, and the memory of memtables must come back after their flush.
     */
    record Base(List<StoreParts.Part> segments, long low, long high) implements AutoCloseable {

        @Override
        public void close() {
            segments.forEach(part -> part.segment().release());
        }
    }

    /** A row that was marked as gone. */
    private record Mark(long segment, int row, long position) {
    }

    Base compactionBase() {
        changing.lock();
        try {
            while (true) {
                StoreParts parts = shown.parts(); // Its segments and their bits change only with the manifest.
                if (parts.hold()) {
                    try {
                        parts.segments.forEach(part -> part.segment().hold()); // The parts hold them too.
                        return new Base(parts.segments, manifest.low(), manifest.high());
                    } finally {
                        parts.release();
                    }
                }
                checkOpen();
            }
        } finally {
            changing.unlock();
        }
    }

    /**
     * Puts one new segment in the place of some old ones, in the manifest and then for readers. The manifest
     * keeps its flushed position, and with it counts and state (DES-005, Manifest).
     *
     * @param old the segments as they were read
     * @param made the new segment, which this takes over, or null when no row was left
     * @param numbers for each old one, where its rows went
     */
    void replaceSegments(List<StoreParts.Part> old, NewSegment made, List<Compactor.NewRows> numbers)
            throws IOException {
        changing.lock();
        try {
            Manifest next;
            Moving moving;
            try {
                checkOpen();
                log.checkNotFailed();
                long[] gone = made == null ? null : made.noneGone();
                next = describeReplaced(old, made, gone, numbers);
                moving = collectMarks(old, made, gone, numbers);
                if (settings.has(Mistake.OLD_FILES_BEFORE_MANIFEST)) {
                    old.forEach(part -> trash.deleteTree(directoryOf(part)));
                }
                VersionedFile.replace(disk, replica.resolve(MANIFEST_FILE), Manifest.KIND, next.encode(),
                        settings.mistakes());
            } catch (VersionedFile.NameUnsure e) {
                dead = e; // Nobody knows which manifest is on disk, so the files of both stay.
                if (made != null) {
                    made.segment().release();
                }
                throw log.fail(e);
            } catch (IOException | RuntimeException | Error e) { // The manifest before is still there.
                if (made != null) {
                    discard(made);
                }
                throw e;
            }
            manifest = next;
            manifestNumber.set(next.number());
            try {
                changeOver(moving);
            } catch (RuntimeException | Error e) {
                throw readersAreBehind(e);
            } finally {
                if (made != null) {
                    made.segment().release(); // The parts hold it now.
                }
            }
        } finally {
            applying.lock();
            newMarks = null;
            applying.unlock();
            changing.unlock();
        }
    }

    private Path directoryOf(StoreParts.Part part) {
        return segments.resolve(Long.toString(part.number()));
    }

    /**
     * The manifest after a compaction. Sets the bits of rows that a flush marked since the old ones were read.
     * The segments that readers see are those of the last manifest, see {@link #readersAreBehind}.
     */
    private Manifest describeReplaced(List<StoreParts.Part> old, NewSegment made, long[] gone,
                                      List<Compactor.NewRows> numbers) {
        Map<Long, Integer> places = placesOf(old);
        List<Manifest.Segment> described = new ArrayList<>();
        for (StoreParts.Part now : shown.parts().segments) {
            Integer place = places.get(now.number());
            if (place == null) {
                described.add(new Manifest.Segment(now.number(), now.segment().rows(), now.files(), now.gone()));
                continue;
            }
            if (made != null) {
                long[] before = old.get(place).gone();
                for (int word = 0; word < before.length; word++) {
                    for (long more = now.gone()[word] & ~before[word]; more != 0; more &= more - 1) {
                        int row = numbers.get(place).of((long) word << 6 | Long.numberOfTrailingZeros(more));
                        if (row >= 0) {
                            gone[row >>> 6] |= 1L << row;
                        }
                    }
                }
            }
        }
        if (made != null) {
            described.add(made.described(gone));
            described.sort(BY_NUMBER); // A flush may have taken a higher number meanwhile.
        }
        long position = settings.has(Mistake.COMPACTION_TAKES_APPLIED_POSITION) ? shown.position()
                : manifest.flushed();
        return new Manifest(manifest.number() + 1, manifest.id(), manifest.collection(), manifest.dimension(),
                manifest.low(), manifest.high(), position, manifest.term(), manifest.records(), manifest.bytes(),
                manifest.state(), described, nextSegment.get(), manifest.firstLogFile());
    }

    private static Map<Long, Integer> placesOf(List<StoreParts.Part> parts) {
        Map<Long, Integer> places = new HashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            places.put(parts.get(i).number(), i);
        }
        return places;
    }

    /** What readers are shown after a compaction. {@code low} is the range for which {@code first} holds. */
    private record Moving(Map<Long, Integer> places, NewSegment made, long[] gone, List<Compactor.NewRows> numbers,
                          RowMarks moved, long low, long first, long end) {
    }

    /**
     * Collects the marks that the manifest does not have yet, under the new rows. They stand in the memtables
     * under the old ones, and there may be millions. So this runs before the manifest is written and while
     * entries go on. From here on, {@link #newMarks} takes those made meanwhile.
     */
    private Moving collectMarks(List<StoreParts.Part> old, NewSegment made, long[] gone,
                                List<Compactor.NewRows> numbers) {
        Map<Long, Integer> places = placesOf(old);
        StoreParts before;
        long position;
        applying.lock();
        try {
            newMarks = new ArrayList<>();
            before = shown.parts();
            position = shown.position();
            before.hold(); // The store holds it too, as long as the lock is held.
        } finally {
            applying.unlock();
        }
        try {
            RowMarks moved = made == null ? RowMarks.NONE : marksUpTo(position, before, places, gone, numbers);
            return new Moving(places, made, gone, numbers, moved, before.low, firstRow(made, before, places, numbers),
                    endRow(made, before, places, numbers));
        } finally {
            before.release();
        }
    }

    /** Shows readers the new segment between two entries. */
    private void changeOver(Moving moving) {
        applying.lock();
        try {
            if (settings.has(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_COMPACTION)) {
                throw new OutOfMemoryError("for a test");
            }
            change(moving);
        } finally {
            applying.unlock();
        }
    }

    /** Whether marks are collected for a compaction now. */
    boolean isMovingMarks() {
        applying.lock();
        try {
            return newMarks != null;
        } finally {
            applying.unlock();
        }
    }

    /** The first row of the new segment that is inside the range of these parts. */
    private static long firstRow(NewSegment made, StoreParts parts, Map<Long, Integer> places,
                                 List<Compactor.NewRows> numbers) {
        long first = made == null ? 0 : made.segment().rows();
        for (StoreParts.Part part : parts.segments) {
            if (made != null && places.containsKey(part.number())) {
                first = Math.min(first, numbers.get(places.get(part.number())).firstFrom(part.firstRow(), (int) first));
            }
        }
        return first;
    }

    /**
     * The row after the last one of the new segment that is inside the range. A split may have lowered that end
     * since the old segments were read. It stays meanwhile, because a split needs {@code changing} too.
     */
    private static long endRow(NewSegment made, StoreParts parts, Map<Long, Integer> places,
                               List<Compactor.NewRows> numbers) {
        long end = 0;
        for (StoreParts.Part part : parts.segments) {
            if (made != null && places.containsKey(part.number())) {
                end = Math.max(end, numbers.get(places.get(part.number())).endBefore(part.endRow(), (int) end));
            }
        }
        return end;
    }

    /** Needs {@code applying}. */
    private void change(Moving moving) {
        Map<Long, Integer> places = moving.places();
        NewSegment made = moving.made();
        List<Compactor.NewRows> numbers = moving.numbers();
        Shown now = shown;
        StoreParts parts = now.parts();
        List<StoreParts.Part> next = new ArrayList<>();
        List<StoreParts.Part> replaced = new ArrayList<>();
        for (StoreParts.Part part : parts.segments) {
            if (places.containsKey(part.number())) {
                replaced.add(part);
            } else {
                next.add(part);
            }
        }
        if (made != null) {
            RowMarks.Builder late = new RowMarks.Builder();
            for (Mark mark : newMarks) {
                Integer place = places.get(mark.segment());
                int row = place == null ? -1 : numbers.get(place).of(mark.row());
                if (row >= 0) {
                    late.add(row, mark.position());
                }
            }
            // The range rises seldom, and hardly ever just now.
            next.add(new StoreParts.Part(made.number(), made.segment(), made.files(), moving.gone(),
                    moving.moved().and(late.build()),
                    parts.low == moving.low() ? moving.first() : firstRow(made, parts, places, numbers),
                    moving.end()));
            next.sort(Comparator.comparingLong(StoreParts.Part::number));
        }
        shown = now.with(new StoreParts(parts.memtables, next, parts.low, parts.high));
        replaced.forEach(this::deleteAfterUse);
        parts.release();
    }

    /** Views may still read its files. */
    private void deleteAfterUse(StoreParts.Part part) {
        leaving.add(part.number());
        part.segment().afterUse(() -> background.execute(() -> {
            trash.deleteTree(directoryOf(part));
            leaving.remove(part.number());
        }));
    }

    /** The marks up to this position that are not among the bits of the new segment, under its row numbers. */
    private static RowMarks marksUpTo(long position, StoreParts parts, Map<Long, Integer> places, long[] gone,
                                      List<Compactor.NewRows> numbers) {
        RowMarks.Builder marks = new RowMarks.Builder();
        Memtable.MarkUser user = (segment, oldRow, since) -> {
            Integer place = since > position ? null : places.get(segment);
            int row = place == null ? -1 : numbers.get(place).of(oldRow);
            if (row >= 0 && (gone[row >>> 6] >>> row & 1) == 0) {
                marks.add(row, since);
            }
        };
        for (Memtable memtable : parts.memtables) {
            memtable.eachMark(user);
        }
        for (StoreParts.Part part : parts.segments) {
            if (places.containsKey(part.number())) {
                part.moved().each((row, since) -> user.use(part.number(), row, since));
            }
        }
        return marks.build();
    }

    // ---- Work for the index ----

    /**
     * Starts a new checkpoint of the index of this shard, beside the old one. The index writes one at a time, and
     * closes it before the store is closed.
     *
     * @throws IllegalStateException when another one is being written, or the store is closed
     */
    public CheckpointFile checkpointFile() throws IOException {
        checkOpen();
        if (!checkpointing.compareAndSet(false, true)) {
            throw new IllegalStateException("a checkpoint is being written already");
        }
        try {
            return new CheckpointFile(this, disk, replica);
        } catch (IOException | RuntimeException | Error e) {
            checkpointing.set(false);
            throw e;
        }
    }

    void checkpointEnded() {
        checkpointing.set(false);
    }

    // ---- Checking in the background ----

    /** What to read to check each file of this replica again. */
    List<BackgroundCheck.Part> checksOfFiles() {
        List<BackgroundCheck.Part> checks = new ArrayList<>();
        checks.add(BackgroundCheck.once(this::checkManifest));
        checks.add(BackgroundCheck.once(log::checkState));
        for (StoreParts.Part part : shown.parts().segments) {
            for (BlockFileType type : Segment.TYPES) {
                checks.add(new BackgroundCheck.OfSegment(this, part.number(), type));
            }
        }
        checks.addAll(log.checksOfFiles());
        return checks;
    }

    /**
     * Reads the manifest again. A change of the manifest waits for it: on Windows a file that is open could not be
     * replaced.
     *
     * @return the bytes it read
     */
    private long checkManifest() throws IOException {
        changing.lock();
        try {
            if (closed || dead != null || log.hasFailed()) { // Then it may be another one than this store knows.
                return 0;
            }
            byte[] content = VersionedFile.read(disk, background, place.manifest(), Manifest.KIND);
            if (Manifest.decode(content, place.manifest()).number() != manifest.number()) {
                throw new Damaged(place.manifest(), 0, "it is not the one that was written last");
            }
            return VersionedFile.HEADER + content.length;
        } catch (Damaged e) {
            log.damageFound(e);
            throw e;
        } finally {
            changing.unlock();
        }
    }

    /** A segment of the shard, which the caller lets go, or null when it has no such segment any more. */
    Segment holdSegment(long number) {
        while (!closed) {
            StoreParts parts = shown.parts();
            if (parts.hold()) {
                try {
                    Segment found = parts.segments.stream().filter(part -> part.number() == number)
                            .map(StoreParts.Part::segment).findFirst().orElse(null);
                    if (found != null) {
                        found.hold(); // The parts hold it too.
                    }
                    return found;
                } finally {
                    parts.release();
                }
            }
        }
        return null;
    }

    // ---- Splitting ----

    /**
     * The {@code order} with half the bytes of the shard on each side, which goes to the upper half. None when
     * a single one holds more than half of them, or the shard is empty.
     */
    public OptionalLong splitPoint() throws IOException {
        try (ShardView view = view(background.nanoTime() + PATIENT)) {
            return SplitPoint.of(view);
        }
    }

    /**
     * Applies the entry that splits the shard. This store keeps what lies below {@code from}, and a second
     * replica on this node gets the rest (DES-005, Split). Both use the same files through names of their own.
     *
     * <p>{@code replication} calls it on the applying thread, in the place of {@link #apply}. It waits for a
     * flush, so {@code replication} starts one with {@link #flush} when the entry enters the log.
     *
     * @param position the position of the entry, one after the applied position
     * @param entry its term, its size in the log, and the state of {@code replication} after it
     * @param from the smallest {@code order} of the second half
     * @return the second replica, opened but not started; its log begins after this position. Null when its
     *     directory was there already, from an earlier try or from before this replica was filled again. It
     *     stays as it is then, and the caller opens it unless it is open
     * @throws LogFailed when nobody knows which manifest, or which directory, is on disk. It stays that way
     * @throws IOException when it failed for another reason. The entry had no effect, and the same call may be
     *     made again
     */
    public Replica split(long position, AppliedEntry entry, long from, SecondReplica second) throws IOException {
        return place.logs().open().during(() -> splitNow(position, entry, from, second));
    }

    private Replica splitNow(long position, AppliedEntry entry, long from, SecondReplica second) throws IOException {
        flush(); // Hardly anything is left, and nothing more is applied meanwhile.
        ReplicaPlace there = place.other(new ReplicaId(second.shard(), second.number()), second.index());
        Replica opened = null;
        changing.lock();
        try {
            checkOpen();
            log.checkNotFailed();
            Shown before = shown;
            if (position != before.position() + 1 || flushedPosition != before.position()) {
                throw new IllegalArgumentException("position is " + position + ", must be " + (flushedPosition + 1));
            }
            if (Long.compareUnsigned(from, manifest.low()) <= 0 || Long.compareUnsigned(from, manifest.high()) > 0) {
                throw new IllegalArgumentException("the order " + Long.toUnsignedString(from)
                        + " leaves one half without a range");
            }
            if (log.sync() < position) { // The manifest says that the log is on disk up to there.
                throw new IllegalArgumentException("the log ends before position " + position);
            }
            long[] firstRows = firstRowsFrom(before.parts(), from);
            Usage upper = countFrom(before.parts(), firstRows);
            if (!disk.exists(there.directory())) {
                Manifest theirs = manifest.half(1, there.id(), from, manifest.high(), position, entry.term(), upper,
                        second.state(), 1);
                new SecondDirectory(place, there).write(theirs, second.stateFile());
                opened = Replica.open(there);
                if (opened.store() == null) {
                    throw ofThisReplica(opened.report(), there);
                }
            }
            syncNames(there.directory());
            Shown after = before.after(position, entry, before.records() - upper.records(),
                    before.bytes() - upper.bytes(), before.parts());
            Manifest next = manifest.half(manifest.number() + 1, manifest.id(), manifest.low(), from - 1, position,
                    entry.term(), new Usage(after.records(), after.bytes()), after.state().get(),
                    manifest.firstLogFile());
            try {
                VersionedFile.replace(disk, place.manifest(), Manifest.KIND, next.encode(), settings.mistakes());
            } catch (VersionedFile.NameUnsure e) {
                dead = e;
                throw log.fail(e);
            }
            manifest = next;
            manifestNumber.set(next.number());
            try {
                keepBelow(from, after, firstRows);
                flushedPosition = position;
                log.flushedTo(position);
                compactor.request();
            } catch (RuntimeException | Error e) {
                throw readersAreBehind(e);
            }
        } catch (IOException | RuntimeException | Error e) {
            if (opened != null) {
                opened.abandon();
            }
            throw e;
        } finally {
            changing.unlock();
        }
        return opened;
    }

    /** Damage that the second replica met. Its segments are the files of this one under other names. */
    private Damaged ofThisReplica(ReplicaReport report, ReplicaPlace there) {
        Damaged found = report.damage();
        if (report.part() != ReplicaReport.Part.SEGMENTS) {
            return found;
        }
        Damaged here = new Damaged(segments.resolve(there.segments().relativize(found.file())), found.offset(),
                "the second replica of a split found it damaged", found);
        log.damageFound(here);
        return here;
    }

    /** For each segment, the first row of the upper half that is in the range. */
    private long[] firstRowsFrom(StoreParts parts, long from) throws IOException {
        long[] rows = new long[parts.segments.size()];
        for (int i = 0; i < rows.length; i++) {
            StoreParts.Part part = parts.segments.get(i);
            long first = new SegmentReader(part.segment(), background.nanoTime() + PATIENT).firstFrom(from);
            rows[i] = Math.clamp(first, Math.min(part.firstRow(), part.endRow()), part.endRow());
        }
        return rows;
    }

    /**
     * Counts the records from these rows on. After a flush, every row that is gone has its bit. Only those are
     * looked at one by one, because entries wait for this.
     */
    private Usage countFrom(StoreParts parts, long[] firstRows) throws IOException {
        long records = 0;
        long bytes = 0;
        for (int i = 0; i < firstRows.length; i++) {
            StoreParts.Part part = parts.segments.get(i);
            SegmentReader reader = new SegmentReader(part.segment(), background.nanoTime() + PATIENT);
            long first = firstRows[i];
            long end = part.endRow();
            records += end - first;
            bytes += reader.sizeOfRows(first, end);
            for (long row = nextGone(part.gone(), first); row < end; row = nextGone(part.gone(), row + 1)) {
                records--;
                bytes -= reader.sizeFromKeys(row);
            }
        }
        return new Usage(records, bytes);
    }

    /** The first row from this one on that has its bit, or a very large number. */
    private static long nextGone(long[] gone, long row) {
        int word = (int) (row >>> 6);
        if (word >= gone.length) {
            return Long.MAX_VALUE;
        }
        long bits = gone[word] & -1L << row;
        while (bits == 0) {
            if (++word == gone.length) {
                return Long.MAX_VALUE;
            }
            bits = gone[word];
        }
        return (long) word << 6 | Long.numberOfTrailingZeros(bits);
    }

    /**
     * Makes the name of the second replica survive a power loss, also when a run before this one gave it. The
     * manifest of this half counts on it. Which names are on disk after a failed sync is not known, as for the
     * rename of a manifest.
     */
    private void syncNames(Path second) throws IOException {
        for (Path directory : List.of(second.getParent().getParent(), second.getParent())) {
            try {
                disk.syncDirectory(directory);
            } catch (NotOpened e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                throw log.fail(e);
            }
        }
    }

    /** Shows readers the lower half. Nothing here reads a file. */
    private void keepBelow(long from, Shown after, long[] firstRows) {
        applying.lock();
        try {
            StoreParts parts = shown.parts();
            List<StoreParts.Part> lower = new ArrayList<>();
            for (int i = 0; i < firstRows.length; i++) {
                StoreParts.Part part = parts.segments.get(i);
                lower.add(part.withRange(Math.min(part.firstRow(), firstRows[i]), firstRows[i]));
            }
            if (settings.has(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_SPLIT)) {
                throw new OutOfMemoryError("for a test");
            }
            shown = after.with(new StoreParts(parts.memtables, lower, parts.low, from - 1));
            logBytes = 0;
            firstEntry = NONE;
            parts.release();
        } finally {
            applying.unlock();
        }
    }

    // ---- Snapshots and starting over ----

    /**
     * The shard as it is now, for a replica on another node. It flushes first. The snapshot keeps the files
     * that it names until it is closed, so the caller closes it also when a transfer breaks off.
     */
    public Snapshot openSnapshot() throws IOException {
        flush();
        changing.lock();
        try {
            log.checkNotFailed();
            Base base = compactionBase();
            try {
                return new Snapshot(manifest, base);
            } catch (IOException | RuntimeException | Error e) {
                base.close();
                throw e;
            }
        } finally {
            changing.unlock();
        }
    }

    /**
     * Gets ready for the files of a snapshot. The replica stays as it is until {@link SnapshotTarget#finish}.
     *
     * @param manifest what {@link Snapshot#manifest} gave on the node of the leader
     * @throws CorruptRecordException when the manifest breaks a rule, belongs to another shard, or is older than
     *     the applied position
     * @throws DiskFull when the disk is {@code LOW} or has no room for the files
     */
    public SnapshotTarget receiveSnapshot(byte[] manifest) throws IOException {
        checkOpen();
        Manifest theirs = checkedManifest(manifest);
        long size = manifest.length + log.shared().settings().smallestFile();
        for (Manifest.Segment segment : theirs.segments()) {
            size += segment.files().stream().mapToLong(Manifest.File::size).sum();
        }
        if (shared.space().level() != DiskState.Level.OK || disk.freeBytes(replica) < size) {
            throw new DiskFull("the disk of " + replica + " has no room for a snapshot of " + size + " bytes");
        }
        if (!receiving.compareAndSet(false, true)) {
            throw new IllegalStateException("a snapshot arrives already");
        }
        try {
            Path incoming = replica.resolve(INCOMING_DIRECTORY);
            trash.deleteTree(incoming);
            return new SnapshotTarget(this, disk, trash, incoming, theirs);
        } catch (IOException | RuntimeException | Error e) {
            receiving.set(false);
            throw e;
        }
    }

    private Manifest checkedManifest(byte[] content) throws CorruptRecordException {
        if (content.length > Manifest.KIND.largest()) {
            throw new CorruptRecordException("the manifest has " + content.length + " bytes, max is "
                    + Manifest.KIND.largest());
        }
        Manifest theirs;
        try {
            theirs = Manifest.decode(content, Path.of(INCOMING_DIRECTORY, MANIFEST_FILE));
        } catch (Damaged e) {
            throw new CorruptRecordException("the manifest of the snapshot is wrong: " + e.getMessage(), e);
        }
        if (theirs.id().shard() != place.id().shard() || theirs.collection() != manifest.collection()
                || theirs.dimension() != dimension) {
            throw new CorruptRecordException("the snapshot is of shard " + theirs.id().shard() + " in collection "
                    + theirs.collection() + " with " + theirs.dimension() + " dimensions, and this is " + replica);
        }
        if (Long.compareUnsigned(theirs.low(), theirs.high()) > 0) {
            throw new CorruptRecordException("the range of the snapshot ends before it starts");
        }
        if (theirs.flushed() > MOST_POSITION || theirs.term() > MOST_POSITION
                || theirs.flushed() == 0 != (theirs.term() == 0)) {
            throw new CorruptRecordException("the snapshot ends at position " + theirs.flushed() + " in term "
                    + theirs.term() + ", which cannot be");
        }
        checkNewer(theirs);
        for (Manifest.Segment segment : theirs.segments()) {
            long keys = BlockFormat.fileSize(SegmentLayout.startAt(segment.rows(), segment.rows()));
            long vectors = BlockFormat.fileSize(SegmentLayout.magnitudeAt(dimension, segment.rows(), segment.rows()));
            if (segment.files().size() != Segment.TYPES.size()
                    || segment.files().stream().anyMatch(file -> !Segment.TYPES.contains(file.type())
                    || file.type() == BlockFileType.KEYS && file.size() != keys
                    || file.type() == BlockFileType.VECTORS && file.size() != vectors)) {
                throw new CorruptRecordException("the files of segment " + segment.number() + " do not fit its "
                        + segment.rows() + " rows");
            }
        }
        return theirs;
    }

    /** An older one would take back entries that were applied here. */
    private void checkNewer(Manifest theirs) throws CorruptRecordException {
        if (theirs.flushed() < shown.position()) {
            throw new CorruptRecordException("the snapshot ends at position " + theirs.flushed() + ", and "
                    + shown.position() + " was applied here");
        }
    }

    /** Checks the files of one segment that arrived, and counts what it holds of the shard. */
    Usage checkArrived(Path directory, Manifest theirs, Manifest.Segment described) throws IOException {
        try (Arena arena = disk.memory()) {
            Segment segment = Replica.openSegment(shared, directory, theirs.dimension(), described);
            try {
                return new SegmentCheck(segment, arena).run(described.gone(), theirs.low(), theirs.high());
            } finally {
                segment.release();
            }
        } catch (Damaged | UnknownFormat e) {
            throw new CorruptRecordException("segment " + described.number() + " of the snapshot is wrong: "
                    + e.getMessage(), e);
        }
    }

    void transferEnded() {
        receiving.set(false);
    }

    boolean isOpen() {
        return !closed;
    }

    /** Puts a snapshot that arrived in the place of this store and its log, see {@link SnapshotTarget#finish}. */
    Replica replaceBy(SnapshotTarget target) throws IOException {
        return place.logs().open().during(() -> replaceNow(target));
    }

    private Replica replaceNow(SnapshotTarget target) throws IOException {
        checkOpen();
        target.check();
        Manifest theirs = target.manifest();
        List<Path> moved = new ArrayList<>();
        Replica filled;
        changing.lock();
        try {
            checkOpen();
            checkNewer(theirs);
            List<Manifest.Segment> here = new ArrayList<>();
            for (int i = 0; i < theirs.segments().size(); i++) {
                Manifest.Segment segment = theirs.segments().get(i);
                long number = nextSegment.getAndIncrement();
                Path to = segments.resolve(Long.toString(number));
                disk.syncDirectory(target.directory(i));
                moved.add(to);
                disk.rename(target.directory(i), to);
                here.add(new Manifest.Segment(number, segment.rows(), segment.files(), segment.gone()));
            }
            disk.syncDirectory(segments);
            filled = replaceHeld(new Manifest(0, place.id(), theirs.collection(), dimension, theirs.low(),
                    theirs.high(), theirs.flushed(), theirs.term(), theirs.records(), theirs.bytes(), theirs.state(),
                    here, nextSegment.get(), 0));
        } catch (LogFailed e) {
            throw e; // Either manifest may count, so the files of both stay.
        } catch (IOException | RuntimeException | Error e) {
            moved.forEach(trash::deleteTree);
            throw e;
        } finally {
            changing.unlock();
        }
        endAfterReplacing();
        return filled;
    }

    /** Puts an empty store and log in the place of these, see {@link Replica#clear}. */
    Replica clear(Manifest empty) throws IOException {
        boolean wasOpen;
        Replica cleared;
        changing.lock();
        try {
            wasOpen = !closed;
            long next = nextSegment.accumulateAndGet(Replica.unusedNumber(place), Math::max);
            cleared = replaceHeld(new Manifest(0, empty.id(), empty.collection(), empty.dimension(), empty.low(),
                    empty.high(), 0, 0, 0, 0, empty.state(), List.of(), next, 0));
        } finally {
            changing.unlock();
        }
        if (wasOpen) {
            endAfterReplacing();
        }
        return cleared;
    }

    /** Needs {@code changing}, so no flush or compaction writes a manifest over the new one. */
    private Replica replaceHeld(Manifest content) throws IOException {
        StoreParts parts = null;
        applying.lock();
        try {
            if (shown.parts().hold()) { // Not when the store was closed, and its last view too.
                parts = shown.parts();
            }
        } finally {
            applying.unlock();
        }
        try {
            List<StoreParts.Part> old = parts == null ? List.of() : parts.segments;
            Set<Long> inUse = new HashSet<>(leaving);
            old.forEach(part -> inUse.add(part.number()));
            Replica next = Replica.replace(place, log, manifest.number(), content, inUse);
            applying.lock();
            try {
                closed = true;
            } finally {
                applying.unlock();
            }
            compactor.stopSoon();
            giveUp(old, parts);
            parts = null;
            return next;
        } finally {
            if (parts != null) {
                parts.release();
            }
        }
    }

    /** The new manifest counts, so nothing here may fail. The files of parts it misses stay until a start. */
    private void giveUp(List<StoreParts.Part> old, StoreParts parts) {
        try {
            if (settings.has(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_REPLACEMENT)) {
                throw new OutOfMemoryError("for a test");
            }
            old.forEach(this::deleteAfterUse);
        } catch (RuntimeException | Error e) {
            Leftover.leave(replica, e);
        }
        try {
            if (parts != null) {
                parts.release();
            }
        } catch (RuntimeException | Error e) {
            Leftover.leave(replica, e);
        }
    }

    /** A compaction that runs ends without an effect, because the store is closed now. */
    private void endAfterReplacing() {
        try {
            compactor.stop();
            shared.check().remove(this);
            end();
        } catch (RuntimeException | Error e) { // The caller needs the new replica all the same.
            Leftover.leave(replica, e);
        }
    }

    // ---- Reading ----

    /**
     * The shard at the applied position. The caller closes it, and soon: it keeps files and memory.
     *
     * @param deadline the time of {@link Background#nanoTime} until which its reads wait for memory
     */
    ShardView view(long deadline) {
        while (true) {
            checkOpen();
            Shown now = shown;
            if (now.parts().hold()) {
                ShardView view = new ShardView(this, now.position(), now.parts(), background.nanoTime(), deadline);
                views.add(view);
                planViewCheck();
                return view;
            }
        }
    }

    /** The shard at the applied position, for a reader that may wait this long for memory. */
    public ShardView view(java.time.Duration patience) {
        return view(background.nanoTime() + patience.toNanos());
    }

    void viewClosed(ShardView view) {
        views.remove(view);
    }

    private void planViewCheck() {
        if (!viewCheckPlanned.get() && viewCheckPlanned.compareAndSet(false, true)) {
            background.schedule(this::checkViews, settings.oldViewNanos() / VIEW_CHECKS);
        }
    }

    /** Warns once of each view that is open for too long, because it keeps files and memory. */
    private void checkViews() {
        viewCheckPlanned.set(false);
        long now = background.nanoTime();
        for (ShardView view : views) {
            if (now - view.openedAt() >= settings.oldViewNanos() && view.warnOnce()) {
                LOG.warn("A view of {} at position {} is open for more than {} s. It keeps files and memory.", replica,
                        view.position(), settings.oldViewNanos() / 1_000_000_000L);
            }
        }
        if (!views.isEmpty() && !closed) {
            planViewCheck();
        }
    }

    /** The applied position. */
    public long position() {
        return shown.position();
    }

    /** The size of the record of this key (DES-013), or 0 when there is none. */
    public long storedSize(long order, MemorySegment key) throws IOException {
        try (ShardView view = view(deadline())) {
            StoreParts parts = view.parts();
            if (!parts.isInRange(order)) {
                return 0;
            }
            return view.sizeOf(order, key);
        }
    }

    /** The records of the whole shard at the applied position. */
    public Usage usage() {
        Shown now = shown;
        return new Usage(now.records(), now.bytes());
    }

    /** The records whose {@code order} lies between these two, both included. */
    public Usage usage(long low, long high) throws IOException {
        try (ShardView view = view(deadline())) {
            return view.usage(low, high);
        }
    }

    /** The bytes that the segments and the log take on disk. Takes no lock. */
    public long diskBytes() {
        return segmentBytes() + log.diskBytes();
    }

    long segmentBytes() {
        return shown.parts().segments.stream().mapToLong(StoreParts.Part::diskBytes).sum();
    }

    long memtableBytes() {
        return shown.parts().memtables.stream().mapToLong(Memtable::usedBytes).sum();
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("the store is closed");
        }
    }

    ReplicaId id() {
        return place.id();
    }

    /** Looks for a compaction soon. */
    void requestCompaction() {
        compactor.request();
    }

    /** Ends the use of the store. Entries that are not flushed are in the log. Views that are open stay valid. */
    @Override
    public void close() {
        compactor.stop();
        shared.check().remove(this);
        changing.lock();
        applying.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
        } finally {
            applying.unlock();
            changing.unlock();
        }
        end();
    }

    private void end() {
        try {
            shared.remove(this);
        } catch (Error e) {
            // There is no memory for a shorter list. The store stays in it, and counts as closed.
        }
        shown.parts().release();
        measuring.run();
        if (started) {
            index.closed();
        }
    }

    @Override
    public String toString() {
        return replica.toString();
    }
}
