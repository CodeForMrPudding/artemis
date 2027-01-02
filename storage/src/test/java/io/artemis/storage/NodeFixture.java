package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The storage of a node on a disk of the simulator, driven as {@code replication} would. */
final class NodeFixture {

    static final Path DATA = Path.of("node", "data");
    static final ReplicaId FIRST = new ReplicaId(7, 3);
    static final ReplicaId SECOND = new ReplicaId(8, 1);
    static final int DIMENSION = 5;

    /** Small files, and no compaction. */
    static final Storage.Settings SMALL = new Storage.Settings(LogFixture.SMALL,
            StoreSettings.DEFAULT.withCompaction(CompactionQueue.Limits.NONE));

    final Disk disk;
    final Background background;
    Path data = DATA;
    Storage.Settings settings = SMALL;
    SyncPolicy policy = SyncPolicy.perWrite();
    MemoryShares memory = new MemoryShares(8L << 20, 4L << 20, 4L << 20);
    /** Who was told of a failed log, in this order. */
    final List<ReplicaId> told = Collections.synchronizedList(new ArrayList<>());
    /** What was found damaged, in this order. */
    final List<Damaged> damages = Collections.synchronizedList(new ArrayList<>());
    StorageMetrics metrics = StorageMetrics.NONE;
    final ReplicaListener listener = new ReplicaListener() {
        @Override
        public void logFailed(ReplicaId id, Throwable cause) {
            assertNotNull(cause);
            told.add(id);
        }

        @Override
        public void damageFound(ReplicaId id, Damaged damage) {
            assertTrue(damage.file().toString().contains(directory(id).toString()), damage.getMessage());
            damages.add(damage);
        }
    };

    /** Hears only of failed logs. */
    static ReplicaListener onFailure(BiConsumer<ReplicaId, Throwable> user) {
        return new ReplicaListener() {
            @Override
            public void logFailed(ReplicaId id, Throwable cause) {
                user.accept(id, cause);
            }

            @Override
            public void damageFound(ReplicaId id, Damaged damage) {
                throw new AssertionError("nothing is damaged here", damage);
            }
        };
    }

    final Map<ReplicaId, Replica> open = new ConcurrentHashMap<>();
    Storage storage;

    NodeFixture(Disk disk, Background background) {
        this.disk = disk;
        this.background = background;
    }

    static NodeFixture inMemory() {
        return on(emptyDisk());
    }

    static ModelDisk emptyDisk() {
        return new ModelDisk().with(DATA.getParent());
    }

    static NodeFixture on(ModelDisk disk) {
        return new NodeFixture(disk, new ManualBackground());
    }

    ModelDisk model() {
        return (ModelDisk) disk;
    }

    ManualBackground clock() {
        return (ManualBackground) background;
    }

    /** Before {@link #open}. */
    NodeFixture with(Mistake mistake) {
        StoreSettings usual = settings.stores();
        settings = new Storage.Settings(settings.logs(), new StoreSettings(usual.flushAfterNanos(), usual.quietNanos(),
                usual.flushAfterLogBytes(), usual.retryNanos(), usual.memoryNanos(), usual.failuresTold(),
                usual.oldViewNanos(), usual.lookupNanos(), usual.segmentDisk(), usual.compaction(), usual.check(),
                EnumSet.of(mistake)));
        return this;
    }

    NodeFixture open() throws IOException {
        storage = Storage.open(disk, background, data, memory, Arena.ofAuto(), policy, settings,
                listener, metrics);
        return this;
    }

    static Path directory(ReplicaId id) {
        return DATA.resolve("shards").resolve(Long.toString(id.shard())).resolve(Long.toString(id.replica()));
    }

    static byte[] stateOf(ReplicaId id) {
        return new byte[]{(byte) id.shard(), (byte) id.replica()};
    }

    NodeFixture create(ReplicaId... ids) throws IOException {
        for (ReplicaId id : ids) {
            storage.createReplica(id, 77, DIMENSION, 0, -1, stateOf(id));
        }
        return this;
    }

    Replica openReplica(ReplicaId id) throws IOException {
        Replica replica = storage.openReplica(id, false, ShardIndex.NONE);
        if (replica.store() != null) {
            open.put(id, replica);
        }
        return replica;
    }

    /** Opens a replica and applies its log. */
    Replica start(ReplicaId id) throws IOException {
        Replica replica = openReplica(id);
        assertNotNull(replica.store(), () -> String.valueOf(replica.report()));
        begin(replica);
        return replica;
    }

    static void begin(Replica replica) throws IOException {
        replica.log().sync();
        replica.log().startFileAt(replica.report().position() + 1);
        replica.store().start();
        long first = replica.store().position() + 1;
        replica.store().apply(first, StoreFixture.applied(first, LogFixture.readAll(replica.log(), first)));
    }

    /** Record i of any replica. */
    static LogEntry record(long i) {
        return StoreFixture.record(SegmentFixture.put(i % 9, "key-" + i, DIMENSION, i));
    }

    /** Appends and applies record {@code i} at position {@code i}. */
    static void write(Replica replica, long i) throws IOException {
        List<LogEntry> one = List.of(record(i));
        replica.log().append(i, one, i - 1, true);
        replica.store().apply(i, StoreFixture.applied(i, one));
    }

    /** That the replica holds records 1 to {@code count}, and nothing else. */
    static void check(Replica replica, long count) throws IOException {
        StoreFixture.Model model = new StoreFixture.Model(0, -1);
        for (long i = 1; i <= count; i++) {
            model.apply(record(i));
        }
        assertEquals(count, replica.store().position());
        assertEquals(count, replica.store().usage().records());
        try (ShardView view = replica.store().view(Long.MAX_VALUE)) {
            assertEquals(null, StoreFixture.difference(model, view));
        }
    }

    static void close(Replica replica) throws IOException {
        replica.store().close();
        replica.log().close();
    }
}
