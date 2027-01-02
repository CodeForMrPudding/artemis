package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One replica on a disk of the simulator, driven as {@code replication} would, beside a plain map. */
final class StoreFixture {

    static final Path REPLICA = LogFixture.REPLICA;
    static final Path MANIFEST = REPLICA.resolve("manifest");
    static final Path SEGMENTS = REPLICA.resolve("segments");

    /** What the types of entries mean here. */
    private static final int RECORD = 1;
    private static final int RAISE_LOW = 2;
    private static final int NOTHING = 3;
    private static final int SPLIT = 4;

    /** The second replica of a split. */
    static final ReplicaId SECOND = new ReplicaId(8, 1);
    static final Path SECOND_REPLICA = Path.of("shards", "8", "1");

    final Disk disk;
    final Background background;
    final LogFixture logs;
    /** Another one on a real disk. */
    Path directory = REPLICA;
    int dimension;
    ReplicaId id = LogFixture.ID;
    /** The other half, once the shard was split and its directory was made by this run. */
    Replica second;
    ShardIndex secondIndex = ShardIndex.NONE;
    static final Path TRASH = Path.of("trash");

    /** The disk as a test wants it. */
    static final class SetSpace implements Space {

        volatile DiskState.Level level = DiskState.Level.OK;
        volatile long room = Long.MAX_VALUE;
        private long reserved;

        @Override
        public DiskState.Level level() {
            return level;
        }

        @Override
        public synchronized long room() {
            return room - reserved;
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

        synchronized long reserved() {
            return reserved;
        }
    }

    final SetSpace space = new SetSpace();
    long low = 0;
    long high = -1L;
    /** Without compaction, so that other tests see the segments as they were flushed. */
    StoreSettings settings = StoreSettings.DEFAULT.withCompaction(CompactionQueue.Limits.NONE);
    MemtableMemory memory = new MemtableMemory(Arena.ofAuto(), 160L << 20);
    BlockCache cache;
    StoreShared shared;
    ShardIndex index = ShardIndex.NONE;
    Replica replica;
    ShardStore store;
    ShardLog log;
    /** Every entry that was appended, from position 1. */
    final List<LogEntry> entries = new ArrayList<>();

    StoreFixture(Disk disk, Background background, int dimension) {
        this.disk = disk;
        this.background = background;
        this.dimension = dimension;
        this.logs = new LogFixture(disk, background);
        this.cache = SegmentFixture.cache(background, 64);
    }

    /** An empty replica on an empty disk. */
    static StoreFixture inMemory(int dimension) throws IOException {
        return inMemory(dimension, 0, -1L);
    }

    static StoreFixture inMemory(int dimension, long low, long high) throws IOException {
        StoreFixture fixture = new StoreFixture(new ModelDisk().with(REPLICA), new ManualBackground(), dimension);
        fixture.low = low;
        fixture.high = high;
        fixture.create();
        return fixture;
    }

    void create() throws IOException {
        Replica.create(logs.shared(), directory, id, 77, dimension, low, high, new byte[]{1});
    }

    /** The same replica on another disk, with a clock and memory of its own. */
    StoreFixture on(ModelDisk other) {
        StoreFixture fixture = new StoreFixture(other, new ManualBackground(), dimension);
        fixture.low = low;
        fixture.high = high;
        fixture.id = id;
        fixture.directory = directory;
        fixture.settings = settings;
        fixture.logs.settings = logs.settings;
        fixture.logs.memory = logs.memory;
        fixture.memory = memory;
        fixture.entries.addAll(entries);
        return fixture;
    }

    ModelDisk model() {
        return (ModelDisk) disk;
    }

    ManualBackground clock() {
        return (ManualBackground) background;
    }

    StoreFixture with(Mistake mistake) {
        settings = settings(settings.segmentDisk(), Set.of(mistake));
        return this;
    }

    StoreFixture segmentsThrough(UnaryOperator<Disk> through) {
        settings = settings(through, settings.mistakes());
        return this;
    }

    /** With one compaction at a time, as fast as it can. */
    StoreFixture compacting() {
        settings = settings.withCompaction(new CompactionQueue.Limits(1, 1L << 50, 600_000_000_000L));
        return this;
    }

    private StoreSettings settings(UnaryOperator<Disk> through, Set<Mistake> mistakes) {
        return new StoreSettings(settings.flushAfterNanos(), settings.quietNanos(), settings.flushAfterLogBytes(),
                settings.retryNanos(), settings.memoryNanos(), settings.failuresTold(), settings.oldViewNanos(), settings.lookupNanos(), through,
                settings.compaction(), settings.check(), mistakes);
    }

    // ---- Opening ----

    Replica open() throws IOException {
        shared = new StoreShared(disk, background, cache, memory, settings, space, new Trash(disk, background, TRASH), StorageMetrics.NONE);
        replica = Replica.open(logs.shared(), shared, directory, id, false, index);
        store = replica.store();
        log = replica.log();
        return replica;
    }

    /** What {@code replication} would keep after a position. Each third entry changes it. */
    static byte[] stateAt(long position) {
        return position < 3 ? new byte[0] : ("state " + position / 3 * 3).getBytes(StandardCharsets.UTF_8);
    }

    /** Entries from this position on, each third with a new state. */
    static List<AppliedEntry> applied(long first, List<LogEntry> entries) {
        List<AppliedEntry> all = new ArrayList<>();
        for (LogEntry entry : entries) {
            long position = first + all.size();
            all.add(position % 3 == 0 ? applied(entry).withState(() -> stateAt(position)) : applied(entry));
        }
        return all;
    }

    /** Opens the replica and applies the log up to its last usable entry, as a start does. */
    StoreFixture start() throws IOException {
        open();
        return begin();
    }

    /** Goes on with a replica that a snapshot filled or that was cleared, as after an opening. */
    StoreFixture goOnWith(Replica other) throws IOException {
        replica = other;
        store = other.store();
        log = other.log();
        return begin();
    }

    private StoreFixture begin() throws IOException {
        assertTrue(replica.report().state() == ReplicaReport.State.INTACT
                || replica.report().state() == ReplicaReport.State.INTERRUPTED, replica.report()::toString);
        assertEquals(new String(stateAt(store.position()), StandardCharsets.UTF_8),
                new String(replica.state(), StandardCharsets.UTF_8));
        log.sync();
        log.startFileAt(replica.report().position() + 1);
        store.start();
        for (LogEntry entry : entries.subList(0, (int) Math.min(store.position(), entries.size()))) {
            noteSplit(entry); // The manifest has the lower half already.
        }
        long first = store.position() + 1;
        List<LogEntry> kept = LogFixture.readAll(log, first);
        applyAll(first, kept);
        assertEquals(replica.report().position(), store.position());
        return this;
    }

    static AppliedEntry applied(LogEntry entry) {
        long size = entry.body().byteSize();
        return switch (entry.type()) {
            case RECORD -> AppliedEntry.record(entry.term(), entry.body());
            case RAISE_LOW -> AppliedEntry.raiseLow(entry.term(), entry.body().get(ValueLayout.JAVA_LONG_UNALIGNED, 0), size);
            default -> AppliedEntry.nothing(entry.term(), size);
        };
    }

    // ---- Writing ----

    static LogEntry record(RecordView record) {
        return new LogEntry(1, RECORD, record.entry());
    }

    static LogEntry delete(long order, String key) {
        Key named = Key.of(key);
        MemorySegment entry = MemorySegment.ofArray(new byte[Math.toIntExact(RecordCodec.sizeOfDelete(named))]);
        RecordCodec.encodeDelete(named, order, entry, 0);
        return new LogEntry(1, RECORD, entry);
    }

    static LogEntry raiseLow(long low) {
        MemorySegment body = MemorySegment.ofArray(new byte[8]);
        body.set(ValueLayout.JAVA_LONG_UNALIGNED, 0, low);
        return new LogEntry(1, RAISE_LOW, body);
    }

    /** The entry that gives all records from this order on to a second shard. */
    static LogEntry split(long from) {
        return new LogEntry(1, SPLIT, raiseLow(from).body());
    }

    /**
     * Lets one operation fail, and then the next ones of the same kind on a file with the same name.
     *
     * @param n the number of the operation from now on
     * @param on no operation fails while this is false
     * @return gets the step that failed first
     */
    ModelDisk.Step[] failAt(int n, int times, boolean[] on) {
        ModelDisk.Step[] failed = {null};
        int[] left = {n};
        model().failNext(times, (op, path) -> {
            if (!on[0]) {
                return false;
            }
            if (failed[0] != null) {
                return op == failed[0].op() && path.getFileName().equals(failed[0].path().getFileName());
            }
            if (--left[0] == 0) {
                failed[0] = new ModelDisk.Step(op, path);
            }
            return left[0] == 0;
        });
        return failed;
    }

    private void noteSplit(LogEntry entry) {
        if (entry.type() == SPLIT && !id.equals(SECOND)) {
            high = entry.body().get(ValueLayout.JAVA_LONG_UNALIGNED, 0) - 1;
        }
    }

    /** Applies entries, and splits the shard where one of them says so. */
    void applyAll(long first, List<LogEntry> more) throws IOException {
        int done = 0;
        for (int i = 0; i < more.size(); i++) {
            LogEntry entry = more.get(i);
            long position = first + i;
            if (entry.type() == SPLIT && position > store.position()) {
                store.apply(first + done, applied(first + done, more.subList(done, i)));
                AppliedEntry split = applied(position, List.of(entry)).getFirst();
                second = store.split(position, split, entry.body().get(ValueLayout.JAVA_LONG_UNALIGNED, 0),
                        new SecondReplica(SECOND.shard(), SECOND.replica(), new byte[]{2}, stateAt(position),
                                secondIndex));
                noteSplit(entry);
                done = i + 1;
            }
        }
        store.apply(first + done, applied(first + done, more.subList(done, more.size())));
    }

    /** The other half of the shard, which is not opened yet. */
    StoreFixture secondHalf(long from, long itsHigh, long position) {
        StoreFixture half = new StoreFixture(disk, background, dimension);
        half.id = SECOND;
        half.directory = SECOND_REPLICA;
        half.low = from;
        half.high = itsHigh;
        half.settings = settings;
        half.logs.settings = logs.settings;
        half.logs.memory = logs.memory;
        half.memory = memory;
        half.cache = cache;
        half.shared = shared;
        half.entries.addAll(entries.subList(0, (int) position));
        return half;
    }

    static LogEntry nothing(int size) {
        return new LogEntry(1, NOTHING, MemorySegment.ofArray(new byte[size]));
    }

    /** Appends to the log and applies. */
    void write(boolean syncNow, List<LogEntry> more) throws IOException {
        long first = entries.size() + 1L;
        entries.addAll(more);
        log.append(first, more, first - 1, syncNow);
        applyAll(first, more);
    }

    void write(LogEntry... more) throws IOException {
        write(false, List.of(more));
    }

    /**
     * Runs this before each step that a flush takes on the disk, but not inside another one. Reads are left out,
     * because the block that is being read cannot be read again on the same thread.
     */
    static Runnable atEachStepOfAFlush(ModelDisk disk, Work work) {
        boolean[] state = {true, false};
        disk.failNext(1, (op, path) -> {
            boolean ofFlush = path.startsWith(SEGMENTS) || path.startsWith(MANIFEST)
                    || path.getFileName().toString().startsWith("manifest") || path.equals(REPLICA);
            if (state[0] && !state[1] && ofFlush && op != ModelDisk.Op.READ) {
                state[1] = true;
                try {
                    work.run();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                } finally {
                    state[1] = false;
                }
            }
            return false;
        });
        return () -> state[0] = false;
    }

    interface Work {
        void run() throws IOException;
    }

    // ---- Comparing ----

    record Name(long order, String key) implements Comparable<Name> {
        @Override
        public int compareTo(Name other) {
            int byOrder = Long.compareUnsigned(order, other.order);
            return byOrder != 0 ? byOrder : key.compareTo(other.key); // Keys here are ASCII.
        }
    }

    static Name nameOf(RecordView record) {
        return new Name(record.order(), new String(record.key().toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8));
    }

    /** The shard as a plain map. */
    static final class Model {

        final TreeMap<Name, RecordView> records = new TreeMap<>();
        long low;
        final long high;
        long position;

        Model(long low, long high) {
            this.low = low;
            this.high = high;
        }

        void apply(LogEntry entry) {
            position++;
            if (entry.type() == RAISE_LOW) {
                long to = entry.body().get(ValueLayout.JAVA_LONG_UNALIGNED, 0);
                if (Long.compareUnsigned(to, low) > 0) {
                    low = to;
                    records.keySet().removeIf(name -> Long.compareUnsigned(name.order(), low) < 0);
                }
            } else if (entry.type() == RECORD) {
                RecordView record = view(entry);
                if (Long.compareUnsigned(record.order(), low) < 0 || Long.compareUnsigned(record.order(), high) > 0) {
                    return;
                }
                if (record.kind() == RecordCodec.KIND_DELETE) {
                    records.remove(nameOf(record));
                } else {
                    records.put(nameOf(record), record);
                }
            }
        }

        long bytes() {
            return records.values().stream().mapToLong(RecordView::size).sum();
        }
    }

    static RecordView view(LogEntry entry) {
        try {
            return RecordCodec.open(entry.body(), 0, entry.body().byteSize());
        } catch (CorruptRecordException e) {
            throw new IllegalStateException(e);
        }
    }

    Model modelAt(long position) {
        Model model = new Model(low, high);
        entries.subList(0, (int) position).forEach(model::apply);
        return model;
    }

    /** Null when the view shows exactly the map, otherwise what differs. */
    static String difference(Model model, ShardView view) throws IOException {
        ShardView.Scan scan = view.scan();
        for (RecordView wanted : model.records.values()) {
            RecordView found = scan.next();
            if (found == null) {
                return nameOf(wanted) + " is missing at position " + view.position();
            }
            if (!SegmentFixture.same(wanted, found)) {
                return "position " + view.position() + " has " + nameOf(found) + ", expected " + nameOf(wanted);
            }
        }
        RecordView more = scan.next();
        return more == null ? null : nameOf(more) + " should not be there at position " + view.position();
    }

    /** Compares records and counts with the map at the applied position. */
    String difference() throws IOException {
        Model model = modelAt(store.position());
        ShardStore.Usage usage = store.usage();
        if (usage.records() != model.records.size() || usage.bytes() != model.bytes()) {
            return "counts " + usage + ", expected " + model.records.size() + " records and " + model.bytes() + " bytes";
        }
        try (ShardView view = store.view(Long.MAX_VALUE)) {
            return difference(model, view);
        }
    }

    void close() throws IOException {
        store.close();
        log.close();
    }
}
