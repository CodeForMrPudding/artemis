package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** TST-005 U-1: what a group looks like on disk does not depend on what its memory held before. */
class GroupMemoryTest {

    private static List<LogEntry> entries(Random random, int count, int most) {
        List<LogEntry> entries = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            byte[] body = new byte[random.nextInt(most)];
            random.nextBytes(body);
            entries.add(new LogEntry(random.nextInt(100), random.nextInt(), MemorySegment.ofArray(body)));
        }
        return entries;
    }

    private static MemorySegment encode(java.lang.foreign.SegmentAllocator memory, List<LogEntry> entries) {
        return LogFormat.encodeGroup(memory, LogFixture.ID, 3, 5, new LogFormat.GroupHeader(LogFormat.TYPE_ENTRIES,
                entries.size(), 17, 16, 15, Math.toIntExact(LogFormat.sizeOf(entries))), entries);
    }

    @Test
    void usedMemoryGivesTheSameBytesAsNewMemory() {
        GroupMemory memory = new GroupMemory();
        Random random = new Random(11);
        for (int round = 0; round < 300; round++) {
            // Small ones after large ones, and some that are larger than a piece.
            int most = round % 50 == 49 ? 200_000 : round % 3 == 0 ? 8_000 : 100;
            List<LogEntry> entries = entries(random, 1 + random.nextInt(100), most);
            try (GroupMemory.Lease used = memory.take(1 << 20); Arena fresh = Arena.ofConfined()) {
                assertEquals(-1, encode(fresh, entries).mismatch(encode(used, entries)), "round " + round);
            }
        }
    }

    @Test
    void groupsThatAreBuiltAtOnceShareNoMemory() {
        GroupMemory memory = new GroupMemory();
        List<GroupMemory.Lease> leases = new ArrayList<>();
        List<MemorySegment> parts = new ArrayList<>();
        for (int i = 0; i < GroupMemory.PIECES + 3; i++) {
            leases.add(memory.take(GroupMemory.LARGE));
            parts.add(leases.getLast().allocate(1_000, 8).fill((byte) (i + 1)));
        }
        for (int i = 0; i < parts.size(); i++) {
            assertEquals(i + 1, parts.get(i).get(java.lang.foreign.ValueLayout.JAVA_BYTE, 999));
            for (int k = 0; k < i; k++) {
                assertNotEquals(parts.get(i).address(), parts.get(k).address());
            }
        }
        long first = parts.getFirst().address();
        leases.forEach(GroupMemory.Lease::close);
        try (GroupMemory.Lease again = memory.take(GroupMemory.LARGE)) {
            assertEquals(first, again.allocate(8, 8).address(), "a piece is used again");
        }
        try (GroupMemory.Lease one = memory.take(GroupMemory.LARGE);
             GroupMemory.Lease two = memory.take(GroupMemory.LARGE)) {
            assertNotEquals(one.allocate(8, 8).address(), two.allocate(8, 8).address(), "one piece for two");
        }
        try (GroupMemory.Lease small = memory.take(GroupMemory.LARGE - 1)) {
            assertNotEquals(first, small.allocate(8, 8).address(), "a small group needs none");
        }
    }
}
