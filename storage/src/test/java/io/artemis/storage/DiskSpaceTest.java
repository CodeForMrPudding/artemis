package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static io.artemis.storage.DiskState.Level.FULL;
import static io.artemis.storage.DiskState.Level.LOW;
import static io.artemis.storage.DiskState.Level.OK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005 U-37: the states of the disk, and what compaction does in them. */
class DiskSpaceTest {

    private static final long GIB = 1L << 30;
    private static final Path HERE = Path.of("data");

    @Test
    void aStateBeginsBelowItsLimitAndEndsAboveItByAMargin() {
        // U-37: 12 GiB or 10%, 2 GiB or 2%, whichever is smaller, and back by 1 GiB more
        long large = 1_000 * GIB;
        assertEquals(OK, DiskSpace.next(OK, 12 * GIB, large));
        assertEquals(LOW, DiskSpace.next(OK, 12 * GIB - 1, large));
        assertEquals(LOW, DiskSpace.next(LOW, 13 * GIB - 1, large));
        assertEquals(OK, DiskSpace.next(LOW, 13 * GIB, large));
        assertEquals(LOW, DiskSpace.next(LOW, 2 * GIB, large));
        assertEquals(FULL, DiskSpace.next(LOW, 2 * GIB - 1, large));
        assertEquals(FULL, DiskSpace.next(OK, 0, large));
        assertEquals(FULL, DiskSpace.next(FULL, 3 * GIB - 1, large));
        assertEquals(LOW, DiskSpace.next(FULL, 3 * GIB, large));
        assertEquals(LOW, DiskSpace.next(FULL, 13 * GIB - 1, large));
        assertEquals(OK, DiskSpace.next(FULL, 13 * GIB, large));
        assertEquals(12 * GIB, DiskSpace.lowBelow(120 * GIB + 100), "both limits are the same here");

        long small = 50 * GIB;
        assertEquals(5 * GIB, DiskSpace.lowBelow(small), 100);
        assertEquals(GIB, DiskSpace.fullBelow(small), 100);
        for (long total : new long[]{100L << 20, GIB, small, 99 * GIB, large}) { // Each state can end.
            assertEquals(OK, DiskSpace.next(FULL, total / 2, total), () -> total + " bytes");
            assertEquals(Math.min(GIB, total / 100), DiskSpace.margin(total));
        }
    }

    @Test
    void aDiskThatCannotBeReadKeepsItsState() throws Exception {
        // DES-005, Disk space
        ModelDisk disk = new ModelDisk().with(HERE);
        disk.capacity(100 * GIB);
        boolean[] broken = {false};
        Disk sick = new OpenFiles(disk, 10) {
            @Override
            public long freeBytes(Path path) throws java.io.IOException {
                if (broken[0]) {
                    throw new java.io.IOException("the disk failed");
                }
                return super.freeBytes(path);
            }
        };
        disk.free(GIB);
        DiskSpace space = new DiskSpace(sick, HERE);
        assertEquals(new DiskState(FULL, GIB), space.state());
        disk.free(50 * GIB);
        broken[0] = true;
        RecordingLogs.clear();
        assertFalse(space.read());
        assertFalse(space.read());
        assertEquals(new DiskState(FULL, GIB), space.state());
        assertEquals(1, RecordingLogs.lines().size(), "one line, and not one each second");
        broken[0] = false;
        assertTrue(space.read());
        assertFalse(space.read());
        assertEquals(new DiskState(OK, 50 * GIB), space.state());
        broken[0] = true;
        assertThrows(java.io.IOException.class, () -> new DiskSpace(sick, HERE), "the node does not start without it");
    }

    @Test
    void eachChangeIsLoggedInTheWordsOfTheInterface() throws Exception {
        // UX-002, Log messages: Disk low, Disk full, Disk has space again
        ModelDisk disk = new ModelDisk().with(HERE);
        disk.capacity(1_000 * GIB);
        disk.free(5 * GIB);
        RecordingLogs.clear();
        DiskSpace space = new DiskSpace(disk, HERE); // A node that starts on such a disk says so too.
        String start = "The disk of " + HERE + " has ";
        String low = " MiB free; below 12288 MiB, this node takes no puts for shards it leads. Free space, or add a node.";
        String full = " MiB free; below 2048 MiB, this node takes no writes. Free space, or add a node.";
        String again = " MiB free; this node takes writes again.";
        assertEquals(List.of(start + 5_120 + low), logged());
        disk.free(GIB);
        space.read();
        space.read();
        assertEquals(List.of(start + 1_024 + full), logged());
        disk.free(4 * GIB);
        space.read();
        assertEquals(List.of(start + 4_096 + again, start + 4_096 + low), logged());
        disk.free(20 * GIB);
        space.read();
        assertEquals(List.of(start + 20_480 + again), logged());
    }

    private static List<String> logged() {
        List<String> lines = RecordingLogs.lines().stream().map(RecordingLogs.Line::message).toList();
        RecordingLogs.clear();
        return lines;
    }

    @Test
    void compactionsShareTheRoomAboveTheLimitOfFull() throws Exception {
        // U-37
        ModelDisk disk = new ModelDisk().with(HERE);
        disk.capacity(1_000 * GIB);
        disk.free(10 * GIB);
        DiskSpace space = new DiskSpace(disk, HERE);
        assertEquals(8 * GIB, space.room());
        assertTrue(space.reserve(5 * GIB));
        assertFalse(space.reserve(3 * GIB + 1));
        assertTrue(space.reserve(3 * GIB));
        assertEquals(0, space.room());
        space.giveBack(5 * GIB);
        assertEquals(5 * GIB, space.room());
    }

    // ---- Which compaction starts ----

    /** A segment of so many bytes on disk, of which a percentage is waste. */
    private static CompactionRules.Facts facts(long number, long diskBytes, int waste) {
        return new CompactionRules.Facts(number, diskBytes, 100_000, waste * 1_000L, 100 - waste);
    }

    private static List<Long> next(boolean reducing, boolean isLow, long room, CompactionRules.Facts... segments) {
        CompactionRules.Job job = CompactionRules.next(List.of(segments), reducing, isLow, bytes -> bytes <= room);
        return job == null ? null : job.segments();
    }

    @Test
    void onALowDiskTheJobThatFreesTheMostStartsIfItFits() {
        // U-37, DES-005 Disk space
        CompactionRules.Facts[] segments = {facts(1, 1_000, 90), facts(2, 10_000, 40), facts(3, 1_600, 80)};
        assertEquals(List.of(1L), next(false, false, 100_000, segments), "the highest share");
        assertEquals(List.of(2L), next(false, true, 100_000, segments), "the most bytes, 4,000 of them");
        assertEquals(List.of(3L), next(false, true, 6_000, segments), "the first choice needs 6,000 and more");
        assertEquals(List.of(1L), next(false, true, 110, segments));
        assertNull(next(false, true, 99, segments));
        assertEquals(List.of(4L), next(false, true, 0, facts(1, 1_000, 90), facts(4, 1_000, 100)), "needs no room");
        // The waste of the whole shard, and a merge that frees nothing comes last.
        assertNull(next(false, true, 100_000, facts(1, 9_000, 20), facts(2, 1_000, 25)));
        assertEquals(List.of(1L), next(true, true, 100_000, facts(1, 9_000, 20), facts(2, 1_000, 25)));
        assertEquals(List.of(9L), next(false, true, 100_000, facts(1, 100, 0), facts(2, 100, 0), facts(3, 100, 0),
                facts(4, 100, 0), facts(9, 1_000, 31)));
        assertEquals(List.of(1L, 2L, 3L, 4L), next(false, true, 100_000, facts(1, 100, 0), facts(2, 100, 0),
                facts(3, 100, 0), facts(4, 100, 0)));
    }

    @Test
    void aJobThatDoesNotFitNeverStarts() {
        // U-37: it would fill the disk before it ends, also when the disk is not low yet
        assertEquals(List.of(1L), next(false, false, 1_000, facts(1, 1_000, 50), facts(2, 10_000, 60)));
        assertNull(next(false, false, 100, facts(1, 1_000, 50), facts(2, 10_000, 60)));
    }
}
