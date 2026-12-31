package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.foreign.Arena;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The records of the newest entries in memory (TST-005 U-27c, and what U-13 and U-15 need of a memtable). */
class MemtableTest {

    private static MemtableMemory memory(int pieces) {
        return new MemtableMemory(Arena.ofAuto(), (long) pieces * MemtableMemory.PIECE);
    }

    private static int add(Memtable table, RecordView record, long position) {
        assertEquals(Memtable.Room.YES, table.room(record.size()));
        return table.add(record, position);
    }

    @Test
    void recordsAreFoundInTheirOrderWithTheNewestOfAKeyFirst() {
        // TST-005 U-13, U-15 for a memtable, REQ-002 AC1 to AC3, REQ-003 AC1, AC2: random puts, replacements and deletes against a sorted map
        record Version(RecordView record, long start, long gone) {
        }
        Random random = new Random(20261231L);
        MemtableMemory memory = memory(8);
        Memtable table = new Memtable(memory);
        TreeMap<Integer, List<Version>> model = new TreeMap<>();
        long position = 0;
        for (int i = 0; i < 6_000; i++) {
            int id = random.nextInt(1_500);
            long order = (id % 300) * 0x9E3779B97F4A7C15L; // Five keys share each order, and some are above 2^63.
            String key = "key-" + id;
            position++;
            List<Version> versions = model.computeIfAbsent(id, k -> new ArrayList<>());
            boolean isLive = !versions.isEmpty() && versions.getLast().gone() == 0;
            if (isLive) {
                int place = table.find(order, SegmentFixture.key(key));
                assertEquals(0, table.gone(place));
                table.markGone(place, position);
                Version last = versions.removeLast();
                versions.add(new Version(last.record(), last.start(), position));
            }
            if (!isLive || random.nextInt(3) > 0) {
                RecordView record = SegmentFixture.put(order, key, 1 + id % 40, i);
                add(table, record, position);
                versions.add(new Version(record, position, 0));
            }
        }
        for (var entry : model.entrySet()) {
            int id = entry.getKey();
            int place = table.find((id % 300) * 0x9E3779B97F4A7C15L, SegmentFixture.key("key-" + id));
            for (Version version : entry.getValue().reversed()) {
                assertTrue(SegmentFixture.same(version.record(), table.record(place)));
                assertEquals(version.start(), table.start(place));
                assertEquals(version.gone(), table.gone(place));
                for (long at : new long[]{version.start() - 1, version.start(), version.gone() - 1, version.gone(), position}) {
                    boolean visible = version.start() <= at && (version.gone() == 0 || version.gone() > at);
                    assertEquals(visible, table.isVisible(place, at));
                }
                place = table.next(place);
            }
        }
        int seen = 0;
        RecordView before = null;
        for (int place = table.first(); place != 0; place = table.next(place)) {
            RecordView record = table.record(place);
            assertTrue(before == null || SegmentFixture.SORTED.compare(before, record) <= 0);
            assertEquals(0, record.vector().address() % 64, "a vector starts at a multiple of 64 bytes");
            before = record;
            seen++;
        }
        assertEquals(table.count(), seen);
        assertEquals(0, table.find(12_345, SegmentFixture.key("key-1")));
        long order = 77 * 0x9E3779B97F4A7C15L;
        assertEquals(order, table.record(table.firstFrom(order)).order());
        assertTrue(Long.compareUnsigned(table.record(table.firstFrom(order + 1)).order(), order) > 0);
        assertEquals(0, table.firstFrom(-1));
        table.release();
        assertEquals(0, memory.usedBytes());
    }

    @Test
    void anEmptyMemtableTakesNoMemory() {
        // DES-005, Records in memory: a node with many quiet shards stays small
        MemtableMemory memory = memory(1);
        Memtable table = new Memtable(memory);
        assertEquals(0, table.first());
        assertEquals(0, table.firstFrom(0));
        assertEquals(0, table.find(0, SegmentFixture.key("a")));
        assertEquals(0, memory.usedBytes());
        assertThrows(IllegalStateException.class, () -> table.add(SegmentFixture.put(1, "a", 1, 1), 1));
    }

    @Test
    void aMemtableIsFullAt64MiBAndSaysWhenTheSupplyIsEmpty() {
        // TST-005 U-28 for the supply: the wait for a flush comes with part 3
        MemtableMemory memory = memory(40);
        assertEquals(80L << 20, memory.limitBytes());
        Memtable first = new Memtable(memory);
        RecordView large = SegmentFixture.event(1, "event", 1 << 20);
        int added = 0;
        while (first.room(large.size()) == Memtable.Room.YES) {
            first.add(large, ++added);
        }
        assertEquals(Memtable.Room.FULL, first.room(large.size()));
        assertEquals(64L << 20, first.usedBytes());
        assertEquals(32, added, "one of a little more than 1 MiB for each piece of 2 MiB");
        assertEquals(Memtable.Room.YES, first.room(1_000), "a small one still fits");
        Memtable second = new Memtable(memory);
        int more = 0;
        while (second.room(large.size()) == Memtable.Room.YES) {
            second.add(large, ++more);
        }
        assertEquals(Memtable.Room.NO_MEMORY, second.room(large.size()));
        assertEquals(8, more);
        assertEquals(80L << 20, memory.usedBytes());
        first.release();
        assertEquals(Memtable.Room.YES, second.room(large.size()));
        second.add(large, 9);
        second.release();
        assertEquals(0, memory.usedBytes());
    }

    @Test
    void anEntryThatFitsAlwaysHasRoomForItsMark() {
        // TST-005 U-28, U-15: marks count towards the 64 MiB, and one never fails after its record was added
        java.util.Random random = new java.util.Random(4);
        for (int largest : new int[]{0, 40, 5_000, 1 << 20}) { // 0: only marks, as for deletes.
            Memtable memtable = new Memtable(new MemtableMemory(Arena.ofAuto(), 64L << 20));
            int rows = 0;
            while (true) {
                RecordView record = largest == 0 ? null
                        : SegmentFixture.event(rows, "event", random.nextInt(largest) + 1);
                Memtable.Room room = memtable.room(record == null ? 0 : record.size());
                if (room != Memtable.Room.YES) {
                    assertEquals(Memtable.Room.FULL, room);
                    break;
                }
                if (record != null) {
                    memtable.add(record, rows + 1);
                }
                memtable.markRow(1L << 40 | rows % 3, rows, rows + 1);
                rows++;
            }
            assertEquals(64L << 20, memtable.usedBytes());
            assertEquals(rows, memtable.marks());
            for (int row = 0; row < rows; row += 1 + rows / 10_000) {
                assertEquals(row + 1, memtable.goneRow(1L << 40 | row % 3, row));
            }
            for (long segment = 1; segment < 1_000_000; segment++) { // About eight share the bucket of row 0.
                if (memtable.goneRow(segment, 0) != 0) {
                    throw new AssertionError("row 0 of segment " + segment);
                }
            }
            long[] sum = {0, 0};
            memtable.eachMark((segment, row, position) -> {
                sum[0]++;
                sum[1] += position - row;
            });
            assertEquals(rows, sum[0]);
            assertEquals(rows, sum[1]);
            assertTrue(largest != 0 || rows > 2_700_000, rows + " marks of 24 bytes");
            memtable.release();
        }
    }

    @Test
    void aMachineWithoutMemoryLooksLikeASupplyInUse() {
        // DES-005, Failure handling: memory is short. The writer waits, and nothing is damaged
        Memtable table = new Memtable(new MemtableMemory(withoutMemory(), 64L << 20));
        assertEquals(Memtable.Room.NO_MEMORY, table.room(100));
        assertEquals(0, table.usedBytes());
        table.release();
    }

    static Arena withoutMemory() {
        return new Arena() {
            @Override
            public java.lang.foreign.MemorySegment allocate(long size, long alignment) {
                throw new OutOfMemoryError("the machine has no memory for " + size + " bytes");
            }

            @Override
            public java.lang.foreign.MemorySegment.Scope scope() {
                return Arena.global().scope();
            }

            @Override
            public void close() {
            }
        };
    }

    @Test
    void memoryReturnsAfterTheLastReader() {
        // DES-005, Records in memory; ADR-004
        MemtableMemory memory = memory(4);
        Memtable table = new Memtable(memory);
        int place = add(table, SegmentFixture.put(1, "a", 8, 1), 1);
        assertTrue(table.hold());
        table.release();
        assertEquals(1, table.start(place));
        assertEquals(MemtableMemory.PIECE, memory.usedBytes());
        table.release();
        assertEquals(0, memory.usedBytes());
        assertFalse(table.hold());
        assertThrows(IllegalStateException.class, table::release);
    }

    @Test
    void aReaderOfAPieceThatWasGivenAwayIsStopped() {
        // TST-005 U-27c, ADR-004: the reader forgot to hold the memtable
        MemtableMemory memory = memory(1);
        Memtable old = new Memtable(memory);
        int place = add(old, SegmentFixture.put(1, "a", 8, 1), 1);
        old.release();
        RecordingLogs.clear();
        assertThrows(IllegalStateException.class, () -> old.record(place), "given back");
        Memtable next = new Memtable(memory);
        add(next, SegmentFixture.put(1, "a", 8, 2), 1);
        for (Runnable read : List.<Runnable>of(() -> old.record(place), () -> old.start(place), () -> old.gone(place),
                () -> old.next(place), old::first, () -> old.find(1, SegmentFixture.key("a")))) {
            IllegalStateException error = assertThrows(IllegalStateException.class, read::run);
            assertEquals("a memtable was read after its memory was given to another one", error.getMessage());
        }
        assertEquals(7, RecordingLogs.lines().size());
        assertEquals(org.slf4j.event.Level.ERROR, RecordingLogs.lines().getFirst().level());
        assertEquals("Internal error: a memtable was read after its memory was given to another one",
                RecordingLogs.lines().getFirst().message());
        assertEquals(1, next.count());
    }

    @Test
    @Timeout(60)
    void readersNeverSeeAPartOfARecord() throws Exception {
        // DES-005, Applying entries step 6: one thread writes, four read without a lock
        MemtableMemory memory = memory(32);
        Memtable table = new Memtable(memory);
        AtomicLong applied = new AtomicLong();
        AtomicLong read = new AtomicLong();
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        List<Thread> readers = new ArrayList<>();
        int records = 60_000;
        for (int r = 0; r < 4; r++) {
            Random random = new Random(r);
            readers.add(Thread.ofPlatform().start(() -> {
                try {
                    for (long at = 0; at < records; ) {
                        at = applied.getAcquire();
                        if (at == 0) {
                            continue;
                        }
                        long id = 1 + random.nextLong(at);
                        int place = table.find(id * 0x9E3779B97F4A7C15L, SegmentFixture.key("k" + id));
                        assertEquals(id, table.start(place));
                        RecordView record = table.record(place);
                        assertEquals((float) id, record.component(3));
                        RecordCodec.check(record.entry(), 0, record.size());
                        // The key before it is gone once this one is there.
                        if (id % 2 == 0) {
                            int before = table.find((id - 1) * 0x9E3779B97F4A7C15L, SegmentFixture.key("k" + (id - 1)));
                            assertFalse(table.isVisible(before, id));
                            assertTrue(table.isVisible(before, id - 1));
                        }
                        read.incrementAndGet();
                    }
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            }));
        }
        int last = 0;
        for (long id = 1; id <= records && wrong.get() == null; id++) {
            float value = id;
            VectorRecord record = new VectorRecord(Key.of("k" + id), Vector.of(value, value, value, value));
            java.lang.foreign.MemorySegment entry = java.lang.foreign.MemorySegment
                    .ofArray(new byte[(int) RecordCodec.sizeOf(record)]);
            RecordCodec.encodePut(record, id * 0x9E3779B97F4A7C15L, entry, 0);
            int place = add(table, RecordCodec.open(entry, 0, entry.byteSize()), id);
            if (id % 2 == 0) {
                table.markGone(last, id);
            }
            last = place;
            applied.setRelease(id);
        }
        applied.setRelease(records);
        for (Thread reader : readers) {
            reader.join();
        }
        assertNull(wrong.get(), () -> wrong.get().toString());
        System.out.println("memtable: " + records + " records written while " + read + " were read");
        assertTrue(read.get() > 1_000);
        table.release();
    }
}
