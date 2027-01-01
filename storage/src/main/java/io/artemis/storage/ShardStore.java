package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    private final StoreShared shared;
    private final Disk disk;
    private final Background background;
    private final StoreSettings settings;
    private final Path replica;
    private final Path segments;
    private final ShardLog log;
    private final AtomicLong manifestNumber;
    private final ShardIndex index;
    private final int dimension;
    private final Compactor compactor;
    private final AtomicLong nextSegment;

    private final ReentrantLock changing = new ReentrantLock();
    private final ReentrantLock applying = new ReentrantLock();

    // Guarded by `changing`.
    private Manifest manifest;
    private Throwable dead;
    /** Why an entry was applied in part. Readers do not see it, and nothing is applied or flushed after it. */
    private Throwable halfApplied;

    // Guarded by `applying`.
    private long logBytes;
    private long firstEntry = NONE;
    /** The rows marked as gone while a compaction moves the marks of its segments, otherwise null. */
    private List<Mark> newMarks;

    /** When a memtable was full. Set under `applying`. */
    private volatile long lastFull;
    /** Set under `applying`, and taken away under both locks. */
    private volatile Pending pending;
    private volatile Shown shown;
    private volatile long flushedPosition;
    /** The failure of the last try to flush, with its time. A flush that succeeds takes it away. Set under `changing`. */
    private volatile Failure lastFailure;
    private volatile boolean closed;
    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicBoolean retryPlanned = new AtomicBoolean();
    private final AtomicInteger helpers = new AtomicInteger();

    private final Set<ShardView> views = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean viewCheckPlanned = new AtomicBoolean();

    /**
     * @param opened the segments that the manifest names, in its order. The store takes them over
     * @param manifestNumber gets the number of each manifest once it is on disk; the log uses it
     */
    ShardStore(StoreShared shared, Path replica, Manifest manifest, List<Segment> opened, ShardLog log,
               AtomicLong manifestNumber, ShardIndex index) throws IOException {
        this.shared = shared;
        this.disk = shared.disk();
        this.background = shared.background();
        this.settings = shared.settings();
        this.replica = replica;
        this.segments = replica.resolve(SEGMENTS_DIRECTORY);
        this.log = log;
        this.manifestNumber = manifestNumber;
        this.index = index;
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
        Memtable empty = new Memtable(shared.memory());
        shown = new Shown(manifest.flushed(), manifest.term(), manifest.records(), manifest.bytes(),
                new StoreParts(List.of(empty), parts, manifest.low(), manifest.high()), manifest::state);
        empty.release();
        opened.forEach(Segment::release); // The parts hold them now.
        this.compactor = new Compactor(this, shared);
    }

    private long deadline() {
        return background.nanoTime() + settings.lookupNanos();
    }

    /**
     * Deletes what a crash left in the directory, and tells the index that the shard is ready. Called once,
     * before the first entry is applied. The caller then applies the log from the flushed position on.
     */
    public void start() throws IOException {
        changing.lock();
        try {
            deleteLeftovers();
        } finally {
            changing.unlock();
        }
        shared.add(this);
        index.opened(view(background.nanoTime() + PATIENT));
        compactor.start();
    }

    private void deleteLeftovers() throws IOException {
        Leftover.delete(disk, replica.resolve(MANIFEST_FILE + LogFormat.UNFINISHED));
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
                }
                deleteDirectory(directory);
                deleted = true;
                continue;
            }
            for (String file : disk.list(directory)) {
                if (segment.files().stream().noneMatch(f -> f.type().fileName().equals(file))) {
                    Leftover.delete(disk, directory.resolve(file));
                }
            }
        }
        if (deleted) {
            disk.syncDirectory(segments);
        }
    }

    private void deleteDirectory(Path directory) {
        try {
            for (String file : disk.list(directory)) {
                Leftover.delete(disk, directory.resolve(file));
            }
        } catch (IOException e) {
            LOG.warn("The directory {} could not be read to delete it. It stays until the next start.", directory, e);
            return;
        }
        Leftover.delete(disk, directory);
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
     * no memory for memtables it waits, without a limit, and a warning goes to the log every 10 s.
     *
     * @param first the position of the first entry, at most one after the applied position
     * @return the applied position
     * @throws Damaged when a segment that had to be read is damaged
     * @throws LogFailed when the log failed, nobody knows which manifest is on disk, or memory ran out in the
     *     middle of an entry. It stays that way
     * @throws IOException when a file could not be opened, no block of the cache came free in time, or the
     *     memtables could not be flushed three times in a row. The entry had no effect, those before it had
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
                    if (shortSince == NONE || now - shortSince >= settings.retryNanos()) {
                        if (shortSince != NONE) {
                            LOG.warn("{} waits for memory for its records. No flush has made any free for {} ms.",
                                    replica, settings.retryNanos() / 1_000_000);
                        }
                        shortSince = now;
                    }
                    withoutLock(shared::waitForMemory);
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

    /**
     * Flushes so that memory comes free, for any shard of the node.
     *
     * @return false when nothing was flushed: there was nothing, the last try failed a short time ago, or the
     *     log has ended
     */
    boolean flushForMemory() throws IOException {
        if (closed || isOver()) {
            return false;
        }
        boolean flushed = flushPending(false);
        applying.lock();
        try {
            if (closed || pending != null || shown.position() == flushedPosition) {
                return flushed;
            }
            roll();
        } finally {
            applying.unlock();
        }
        return flushPending(false) || flushed;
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
            through.syncDirectory(segments);
            // Opened before the manifest names it, so nothing can fail after that.
            segment = Segment.open(disk, background, shared.cache(), directory, dimension, deadline());
            List<Manifest.File> files = new ArrayList<>();
            for (BlockFileType type : List.of(BlockFileType.KEYS, BlockFileType.RECORDS, BlockFileType.VECTORS)) {
                BlockFile file = segment.file(type);
                files.add(new Manifest.File(type, file.fileSize(), file.checksum()));
            }
            return new NewSegment(number, directory, segment, List.copyOf(files));
        } catch (IOException | RuntimeException | Error e) {
            if (segment != null) {
                segment.release();
            }
            deleteDirectory(directory);
            throw e;
        }
    }

    private void discard(NewSegment segment) {
        segment.segment().release();
        deleteDirectory(segment.directory());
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
                    old.forEach(part -> deleteDirectory(directoryOf(part)));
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
                          RowMarks moved, long low, long first) {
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
            return new Moving(places, made, gone, numbers, moved, before.low, firstRow(made, before, places, numbers));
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

    /** Needs {@code applying}. */
    private void change(Moving moving) {
        Map<Long, Integer> places = moving.places();
        NewSegment made = moving.made();
        List<Compactor.NewRows> numbers = moving.numbers();
        Shown now = shown;
        StoreParts parts = now.parts();
        List<StoreParts.Part> next = new ArrayList<>();
        List<Segment> replaced = new ArrayList<>();
        List<Runnable> deletions = new ArrayList<>();
        for (StoreParts.Part part : parts.segments) {
            if (places.containsKey(part.number())) {
                replaced.add(part.segment());
                deletions.add(() -> background.execute(() -> deleteDirectory(directoryOf(part))));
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
                    made.segment().rows()));
            next.sort(Comparator.comparingLong(StoreParts.Part::number));
        }
        shown = now.with(new StoreParts(parts.memtables, next, parts.low, parts.high));
        for (int i = 0; i < replaced.size(); i++) {
            replaced.get(i).afterUse(deletions.get(i));
        }
        parts.release();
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

    /** The bytes that the segments take on disk. */
    public long diskBytes() {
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

    /** Ends the use of the store. Entries that are not flushed are in the log. Views that are open stay valid. */
    @Override
    public void close() {
        compactor.stop();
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
        shared.remove(this);
        shown.parts().release();
        index.closed();
    }

    @Override
    public String toString() {
        return replica.toString();
    }
}
