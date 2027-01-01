package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The file {@code state}, through the log that keeps it (TST-005 U-33, U-7, U-35, S-1, C-18). */
class VersionedFileTest {

    private static final Path STATE = LogFixture.REPLICA.resolve("state");

    private static byte[] content(int size, long seed) {
        byte[] content = new byte[size];
        new Random(seed).nextBytes(content);
        return content;
    }

    @Test
    void stateComesBackAsWritten() throws Exception {
        // TST-005 U-33
        LogFixture fixture = LogFixture.inMemory();
        try (ShardLog log = fixture.start()) {
            Damaged missing = assertThrows(Damaged.class, log::readState);
            assertEquals(STATE, missing.file());
            for (int size : new int[]{0, 1, 488, 489, 100_000}) {
                log.writeState(content(size, size));
                assertArrayEquals(content(size, size), log.readState());
            }
        }
        assertArrayEquals(content(100_000, 100_000), fixture.open().readState());
        assertEquals(0, fixture.model().openChoices(), "a state that was written is synced");
    }

    @Test
    void aDamagedLogStillReadsAndWritesState() throws Exception {
        // TST-005 U-33; DES-007 step 1: a replica marks itself when its log has damage
        LogFixture fixture = LogFixture.inMemory();
        fixture.model().remove(LogFixture.LOG.resolve("1"));
        ShardLog log = fixture.open();
        assertEquals(LogReport.State.DAMAGED, log.report().state());
        log.writeState(content(20, 1));
        assertArrayEquals(content(20, 1), log.readState());
    }

    @Test
    void everyFlippedBitAndCutOfStateIsDamage() throws Exception {
        // TST-005 U-7, U-33, REQ-009 AC3
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.writeState(content(700, 1));
        byte[] bytes = fixture.model().content(STATE);
        for (int bit = 0; bit < 8 * bytes.length; bit++) {
            byte[] changed = bytes.clone();
            changed[bit / 8] ^= (byte) (1 << bit % 8);
            fixture.model().put(STATE, changed);
            int at = bit;
            assertEquals(STATE, assertThrows(Damaged.class, log::readState, () -> "bit " + at).file());
        }
        for (int length = 0; length < bytes.length; length++) {
            fixture.model().put(STATE, Arrays.copyOf(bytes, length));
            assertThrows(Damaged.class, log::readState);
        }
        fixture.model().put(STATE, Arrays.copyOf(bytes, bytes.length + 1));
        assertThrows(Damaged.class, log::readState);
    }

    @Test
    void anUnknownVersionOfStateIsNotDamage() throws Exception {
        // TST-005 U-35
        LogFixture fixture = LogFixture.inMemory();
        VersionedFile.Kind later = new VersionedFile.Kind(ShardLog.STATE.name(), 2, 1 << 20);
        VersionedFile.replace(fixture.disk, STATE, later, content(10, 1), java.util.Set.of());
        UnknownFormat error = assertThrows(UnknownFormat.class, () -> fixture.open().readState());
        assertTrue(error.getMessage().endsWith("has format version 2, but this node knows only 1. "
                + "Start the version of Artemis that wrote it. No data was changed."));
    }

    @Test
    void aSizePastTheLimitIsRefusedBeforeMemoryIsTaken() throws Exception {
        // TST-005 S-1: 64 MiB is the most, and a length that the file does not have is refused
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        assertThrows(IllegalArgumentException.class, () -> log.writeState(new byte[(64 << 20) + 1]));
        log.writeState(content(100, 1));
        byte[] bytes = fixture.model().content(STATE);
        fixture.model().put(STATE, Arrays.copyOf(bytes, 30));
        assertThrows(Damaged.class, log::readState); // Loads the classes, which would be counted below.
        for (long length : new long[]{-1, 101, 64L << 20, Long.MAX_VALUE}) {
            byte[] changed = bytes.clone();
            ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN).putLong(16, length);
            fixture.model().put(STATE, changed);
            assertTrue(takenByRefusal(fixture, log) < 200_000);
        }
    }

    private static long takenByRefusal(LogFixture fixture, ShardLog log) {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes() + fixture.model().memoryTaken();
        assertThrows(Damaged.class, log::readState);
        return threads.getCurrentThreadAllocatedBytes() + fixture.model().memoryTaken() - before;
    }

    @Test
    void theLargestStateIsAcceptedAndOneByteMoreIsRefused() throws Exception {
        // TST-005 S-1: files that really have these sizes
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        byte[] largest = new byte[64 << 20];
        largest[0] = 1;
        largest[largest.length - 1] = 2;
        log.writeState(largest);
        assertArrayEquals(largest, log.readState());
        fixture.disk.delete(STATE);
        try (Disk.File file = fixture.disk.create(STATE)) {
            MemorySegment header = MemorySegment.ofArray(new byte[VersionedFile.HEADER]);
            header.set(RecordCodec.I64, 0, ShardLog.STATE.name());
            header.set(RecordCodec.U32, 8, 1);
            header.set(RecordCodec.I64, 16, (64L << 20) + 1);
            file.write(header, 0);
            file.write(MemorySegment.ofArray(new byte[1]), VersionedFile.HEADER + (64L << 20));
        }
        takenByRefusal(fixture, log); // The first one loads classes.
        assertTrue(takenByRefusal(fixture, log) < 200_000);
    }

    @Test
    void aStopLeavesTheOldOrTheNewState() throws Exception {
        // TST-005 C-18: each stop while state is replaced, with every disk that it may leave
        for (int stop = 1; ; stop++) {
            LogFixture fixture = LogFixture.inMemory();
            ShardLog log = fixture.start();
            log.writeState(content(900, 1));
            int before = fixture.model().steps().size();
            fixture.model().stopBefore(before + stop);
            boolean done = false;
            try {
                log.writeState(content(1_100, 2));
                done = true;
            } catch (ModelDisk.Stopped | LogFailed e) { // At the rename and after it, every error ends the log.
                assertTrue(fixture.model().isStopped());
            }
            for (BitSet kept : ModelDisk.combinations(fixture.model().openChoices(), 1_000, new Random(stop))) {
                byte[] state = fixture.on(fixture.model().afterPowerLoss(kept)).open().readState();
                assertTrue(Arrays.equals(state, content(1_100, 2)) || !done && Arrays.equals(state, content(900, 1)),
                        "stop " + stop + ", kept " + kept);
            }
            if (done) {
                assertEquals(6, stop, "create, write, sync, rename and sync of the directory");
                return;
            }
        }
    }

    @Test
    void aFailedReplacementEndsTheLog() throws Exception {
        // TST-005 C-18, I-1: each step fails once
        for (ModelDisk.Op op : new ModelDisk.Op[]{ModelDisk.Op.WRITE, ModelDisk.Op.SYNC, ModelDisk.Op.RENAME,
                ModelDisk.Op.SYNC_DIRECTORY}) {
            LogFixture fixture = LogFixture.inMemory();
            ShardLog log = fixture.start();
            log.writeState(content(900, 1));
            fixture.model().failNext(1, (failing, path) -> failing == op);
            assertThrows(LogFailed.class, () -> log.writeState(content(1_100, 2)), op::toString);
            assertThrows(LogFailed.class, log::sync, op::toString);
            byte[] state = fixture.on(fixture.model().afterKill()).open().readState();
            assertTrue(Arrays.equals(state, content(900, 1)) || Arrays.equals(state, content(1_100, 2)));
        }
    }

    @Test
    void aReplacementThatCouldNotBeginIsTriedAgain() throws Exception {
        // DES-005, Failure handling: no file could be made, or an old unfinished one stays, and nothing was written
        for (ModelDisk.Op op : new ModelDisk.Op[]{ModelDisk.Op.CREATE, ModelDisk.Op.DELETE}) {
            LogFixture fixture = LogFixture.inMemory();
            ShardLog log = fixture.start();
            log.writeState(content(900, 1));
            fixture.model().put(LogFixture.REPLICA.resolve("state.tmp"), new byte[]{1});
            fixture.model().failNext(1, (failing, path) -> failing == op);
            assertThrows(NotOpened.class, () -> log.writeState(content(1_100, 2)), op::toString);
            assertArrayEquals(content(900, 1), log.readState());
            log.writeState(content(1_100, 2));
            assertArrayEquals(content(1_100, 2), log.readState());
            log.close();
        }
    }

    @Test
    void aFailedReadIsTriedOnceMore() throws IOException {
        // TST-005 I-1: once is repaired after 100 ms, twice is damage
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.writeState(content(900, 1));
        fixture.model().failNext(1, (op, path) -> op == ModelDisk.Op.READ);
        assertArrayEquals(content(900, 1), log.readState());
        assertEquals(100_000_000L, fixture.clock().paused());
        fixture.model().failNext(2, (op, path) -> op == ModelDisk.Op.READ);
        assertEquals(STATE, assertThrows(Damaged.class, log::readState).file());
    }
}
