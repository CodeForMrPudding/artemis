package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** One replica directory on a disk of the simulator, and what a log on it needs. */
final class LogFixture {

    static final Path REPLICA = Path.of("shards", "7", "3");
    static final Path LOG = REPLICA.resolve("log");
    static final ReplicaId ID = new ReplicaId(7, 3);

    /** Files of 16 to 64 KiB, so that a test sees several of them. */
    static final LogSettings SMALL = new LogSettings(16 << 10, 64 << 10, 1_000_000_000L, 1L << 30, 8L << 20,
            60_000_000_000L, Set.of());

    final Disk disk;
    final Background background;
    /** Who was told of a failed log, with the cause. */
    final List<ReplicaId> told = java.util.Collections.synchronizedList(new ArrayList<>());
    final List<Throwable> causes = java.util.Collections.synchronizedList(new ArrayList<>());
    /** What was found damaged. */
    final List<Damaged> damages = java.util.Collections.synchronizedList(new ArrayList<>());
    final OpenLogs open;
    final AtomicBoolean full = new AtomicBoolean();
    final AtomicLong syncs = new AtomicLong();
    final LongAdder hits = new LongAdder();
    final LongAdder misses = new LongAdder();
    LogSettings settings = SMALL;
    SyncPolicy policy = SyncPolicy.perWrite();
    LogMemory memory = new LogMemory(Arena.ofAuto(), 16L << 20);
    long manifest = 1;
    long firstLogFile = 1;
    long flushed;

    LogFixture(Disk disk, Background background) {
        this.disk = disk;
        this.background = background;
        this.open = new OpenLogs(background, new ReplicaListener() {
            @Override
            public void logFailed(ReplicaId id, Throwable cause) {
                told.add(id);
                causes.add(cause);
            }

            @Override
            public void damageFound(ReplicaId id, Damaged damage) {
                damages.add(damage);
            }
        });
    }

    /** An empty disk with an empty log on it. */
    static LogFixture inMemory() throws IOException {
        return inMemory(SMALL);
    }

    static LogFixture inMemory(LogSettings settings) throws IOException {
        LogFixture fixture = new LogFixture(new ModelDisk().with(REPLICA), new ManualBackground());
        fixture.settings = settings;
        ShardLog.create(fixture.shared(), REPLICA, ID, 1, 1, 0, 1);
        fixture.disk.syncDirectory(REPLICA);
        return fixture;
    }

    /** The same settings on another disk, with a clock of its own. */
    LogFixture on(ModelDisk other) {
        LogFixture fixture = new LogFixture(other, new ManualBackground());
        fixture.settings = settings;
        fixture.policy = policy;
        fixture.memory = memory;
        fixture.manifest = manifest;
        fixture.firstLogFile = firstLogFile;
        fixture.flushed = flushed;
        return fixture;
    }

    LogFixture with(Mistake mistake) {
        settings = new LogSettings(settings.smallestFile(), settings.largestFile(), settings.closingNanos(),
                settings.keepBytes(), settings.tailBytes(), settings.deleteRetryNanos(), EnumSet.of(mistake));
        return this;
    }

    LogFixture every(int millis) {
        policy = SyncPolicy.every(Duration.ofMillis(millis));
        return this;
    }

    ModelDisk model() {
        return (ModelDisk) disk;
    }

    ManualBackground clock() {
        return (ManualBackground) background;
    }

    LogShared shared() {
        return new LogShared(disk, background, open, memory, settings, policy, full::get, nanos -> syncs.incrementAndGet(),
                hits, misses);
    }

    ShardLog open() throws IOException {
        return ShardLog.open(shared(), REPLICA, ID, new LogScan.Manifest(manifest, firstLogFile, flushed),
                () -> manifest, false);
    }

    /** Opens the log and starts a new file after its last usable entry. */
    ShardLog start() throws IOException {
        ShardLog log = open();
        log.startFileAt(log.report().position() + 1);
        return log;
    }

    LogReport report() throws IOException {
        try (ShardLog log = open()) {
            return log.report();
        }
    }

    // ---- Entries ----

    static LogEntry entry(long term, int size, long seed) {
        byte[] body = new byte[size];
        new Random(seed).nextBytes(body);
        return new LogEntry(term, (int) (seed & 0xFF), MemorySegment.ofArray(body));
    }

    static List<LogEntry> entries(int count, int size, long seed) {
        List<LogEntry> entries = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            entries.add(entry(1, size, seed * 1_000 + i));
        }
        return entries;
    }

    /** Null when the lists hold the same entries, otherwise what differs. */
    static String difference(List<LogEntry> expected, List<LogEntry> actual) {
        if (expected.size() != actual.size()) {
            return expected.size() + " entries expected, " + actual.size() + " found";
        }
        for (int i = 0; i < expected.size(); i++) {
            LogEntry a = expected.get(i);
            LogEntry b = actual.get(i);
            if (a.term() != b.term() || a.type() != b.type() || a.body().mismatch(b.body()) != -1) {
                return "entry " + i + " of the list differs";
            }
        }
        return null;
    }

    /** Every entry from {@code first} on, read in several calls. */
    static List<LogEntry> readAll(ShardLog log, long first) throws IOException {
        List<LogEntry> all = new ArrayList<>();
        while (true) {
            List<LogEntry> some = log.read(first + all.size(), 64 << 10);
            if (some.isEmpty()) {
                return all;
            }
            all.addAll(some);
        }
    }
}
