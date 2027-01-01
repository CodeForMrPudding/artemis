package io.artemis.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Blocks of files in memory (TST-005 U-27, U-27b). */
@Timeout(120)
class BlockCacheTest {

    private static final Path DIRECTORY = Path.of("segments");
    private static final long SECOND = 1_000_000_000L;

    private final ModelDisk disk = new ModelDisk().with(DIRECTORY);
    private final BackgroundThreads background = new BackgroundThreads(1);

    @AfterEach
    void stop() {
        background.close();
    }

    private BlockCache cache(int blocks) {
        return new BlockCache(Arena.ofAuto(), background, (long) blocks * BlockFormat.BLOCK);
    }

    private static long word(int file, int block) {
        return (long) file << 32 | block + 1;
    }

    /** A file whose every 8 bytes name the file and the block. The last block is half full. */
    private BlockFile file(int number, int blocks, BlockFileType type) throws IOException {
        Path path = DIRECTORY.resolve(Integer.toString(number));
        try (BlockFileWriter writer = new BlockFileWriter(disk, path, type, FileId.random())) {
            for (int block = 0; block < blocks; block++) {
                for (int at = 0; at < (block == blocks - 1 ? BlockFormat.BLOCK / 2 : BlockFormat.BLOCK); at += 8) {
                    writer.append(word(number, block));
                }
            }
            writer.finish();
        }
        return BlockFile.open(disk, background, path, type);
    }

    @Test
    void anotherFileWithTheSameIdIsRefused() throws Exception {
        // DES-005 Security: two files under one id would share blocks. A link to the same file may
        BlockCache cache = cache(8);
        FileId id = FileId.random();
        List<BlockFile> files = new ArrayList<>();
        for (int number = 1; number <= 3; number++) { // The third has as many blocks as the first, the second more.
            Path path = DIRECTORY.resolve("same-" + number);
            try (BlockFileWriter writer = new BlockFileWriter(disk, path, BlockFileType.RECORDS, id)) {
                for (int i = 0; i < (number == 2 ? 2 : 1) * BlockFormat.BLOCK; i += 8) {
                    writer.append(word(number, i));
                }
                writer.finish();
            }
            files.add(BlockFile.open(disk, background, path, BlockFileType.RECORDS));
        }
        BlockCache.Table first = cache.add(files.getFirst());
        assertThrows(Damaged.class, () -> cache.add(files.get(1)));
        assertThrows(Damaged.class, () -> cache.add(files.get(2)));
        assertEquals(first, cache.add(files.getFirst()), "the same file once more");
        cache.remove(first);
        cache.remove(first);
        cache.remove(cache.add(files.get(1))); // Nobody has the first one any more.
        for (BlockFile file : files) {
            file.close();
        }
    }

    private BlockReader reader(BlockCache cache, BlockFile file, long waitNanos) throws Damaged {
        return new BlockReader(cache, cache.add(file), file, background, background.nanoTime() + waitNanos);
    }

    private static void check(BlockReader reader, int place, int file, int block) {
        MemorySegment bytes = reader.memory(place);
        int length = reader.file().length(block);
        for (int at = 0; at < BlockFormat.BLOCK; at += 1_024) {
            assertEquals(at < length ? word(file, block) : 0, bytes.get(RecordCodec.I64, at));
        }
    }

    // ---- U-27 ----

    @Test
    void hitsAndMissesAreCountedByType() throws Exception {
        // TST-005 U-27, REQ-015 AC1
        BlockCache cache = cache(4);
        BlockReader keys = reader(cache, file(1, 3, BlockFileType.KEYS), SECOND);
        BlockReader vectors = reader(cache, file(2, 2, BlockFileType.VECTORS), SECOND);
        for (int i = 0; i < 3; i++) {
            int place = keys.hold(2);
            check(keys, place, 1, 2);
            keys.release(place);
        }
        vectors.release(vectors.hold(0));
        assertEquals(2, cache.hits(BlockFileType.KEYS));
        assertEquals(1, cache.misses(BlockFileType.KEYS));
        assertEquals(0, cache.hits(BlockFileType.VECTORS));
        assertEquals(1, cache.misses(BlockFileType.VECTORS));
        assertEquals(0, cache.hits(BlockFileType.RECORDS) + cache.misses(BlockFileType.RECORDS));
        assertEquals(2L * BlockFormat.BLOCK, cache.usedBytes());
        assertThrows(IndexOutOfBoundsException.class, () -> keys.hold(3));
    }

    @Test
    void theBlockNotUsedLatelyGivesWay() throws Exception {
        // TST-005 U-27: a held block never does
        BlockCache cache = cache(3);
        BlockReader reader = reader(cache, file(1, 10, BlockFileType.KEYS), SECOND);
        int held = reader.hold(0);
        for (int round = 0; round < 3; round++) {
            for (int block = 1; block < 10; block++) {
                int place = reader.hold(block);
                assertNotEquals(held, place);
                check(reader, place, 1, block);
                reader.release(place);
            }
        }
        check(reader, held, 1, 0);
        reader.release(held);
        assertEquals(3L * BlockFormat.BLOCK, cache.usedBytes());
        // Block 9 was used again after the last round of the pointer, so the other one goes.
        long misses = cache.misses(BlockFileType.KEYS);
        reader.release(reader.hold(0));
        assertEquals(misses, cache.misses(BlockFileType.KEYS));
    }

    @Test
    void oneReadServesEveryoneWhoWaitsForTheBlock() throws Exception {
        // TST-005 U-27
        BlockCache cache = cache(4);
        BlockFile file = file(1, 2, BlockFileType.RECORDS);
        AtomicInteger reads = new AtomicInteger();
        disk.failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.READ) {
                reads.incrementAndGet();
                waitUntilMissed(cache, BlockFileType.RECORDS, 8);
            }
            return false;
        });
        together(8, n -> {
            BlockReader reader = reader(cache, file, 60 * SECOND);
            int place = reader.hold(1);
            check(reader, place, 1, 1);
            reader.release(place);
        });
        assertEquals(1, reads.get());
        assertEquals(8, cache.misses(BlockFileType.RECORDS));
    }

    private static void waitUntilMissed(BlockCache cache, BlockFileType type, int times) {
        while (cache.misses(type) < times) {
            Thread.onSpinWait();
        }
    }

    private interface Work {
        void run(int number) throws Exception;
    }

    private static void together(int threads, Work work) throws Exception {
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        List<Thread> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int number = i;
            all.add(Thread.ofPlatform().start(() -> {
                try {
                    work.run(number);
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            }));
        }
        for (Thread thread : all) {
            thread.join();
        }
        if (wrong.get() != null) {
            throw new AssertionError("a thread failed", wrong.get());
        }
    }

    @Test
    void aNinthBlockWaitsForOneOfTheEight() throws Exception {
        // TST-005 U-27
        BlockCache cache = cache(20);
        BlockFile file = file(1, 10, BlockFileType.KEYS);
        BlockReader reader = reader(cache, file, 60 * SECOND);
        int[] places = new int[8];
        for (int block = 0; block < 8; block++) {
            places[block] = reader.hold(block);
        }
        CountDownLatch released = new CountDownLatch(1);
        Thread other = Thread.ofPlatform().start(() -> {
            background.pause(50_000_000L);
            released.countDown();
            reader.release(places[3]);
        });
        int ninth = reader.hold(8);
        assertEquals(0, released.getCount());
        check(reader, ninth, 1, 8);
        other.join();

        BlockReader late = reader(cache, file, 50_000_000L);
        for (int block = 0; block < 8; block++) {
            late.hold(block);
        }
        assertThrows(Overloaded.class, () -> late.hold(8));
    }

    @Test
    void whenAllAreHeldAReaderWaitsUntilItsDeadline() throws Exception {
        // TST-005 U-27
        BlockCache cache = cache(2);
        BlockFile file = file(1, 5, BlockFileType.KEYS);
        BlockReader holder = reader(cache, file, 60 * SECOND);
        int first = holder.hold(0);
        holder.hold(1);
        long start = System.nanoTime();
        assertThrows(Overloaded.class, () -> reader(cache, file, 50_000_000L).hold(2));
        assertTrue(System.nanoTime() - start >= 50_000_000L);
        // Another one waits longer, and goes on when a block is let go.
        Thread other = Thread.ofPlatform().start(() -> {
            background.pause(50_000_000L);
            holder.release(first);
        });
        BlockReader patient = reader(cache, file, 60 * SECOND);
        check(patient, patient.hold(2), 1, 2);
        other.join();
    }

    @Test
    void filesWithOneIdShareTheirBlocks() throws Exception {
        // TST-005 U-27: both halves after a split. The model has no links yet, so the second one is a copy
        BlockCache cache = cache(4);
        BlockFile file = file(1, 3, BlockFileType.VECTORS);
        Path link = DIRECTORY.resolve("9");
        disk.put(link, disk.content(file.path()));
        BlockFile second = BlockFile.open(disk, background, link, BlockFileType.VECTORS);
        BlockCache.Table a = cache.add(file);
        BlockCache.Table b = cache.add(second);
        int place = cache.hold(a, file, 1, Long.MAX_VALUE);
        assertEquals(place, cache.hold(b, second, 1, Long.MAX_VALUE));
        assertEquals(1, cache.misses(BlockFileType.VECTORS));
        cache.release(place);
        cache.release(place);
        cache.remove(a);
        cache.release(cache.hold(b, second, 1, Long.MAX_VALUE));
        assertEquals(1, cache.misses(BlockFileType.VECTORS), "still here for the other one");
        cache.remove(b);
        BlockCache.Table again = cache.add(file);
        cache.release(cache.hold(again, file, 1, Long.MAX_VALUE));
        assertEquals(2, cache.misses(BlockFileType.VECTORS), "forgotten with its last file");
    }

    @Test
    void blocksAreReadInAdvanceWithOneRead() throws Exception {
        // DES-005, Memory: up to 1 MiB
        BlockCache cache = cache(20);
        BlockFile file = file(1, 40, BlockFileType.RECORDS);
        BlockReader reader = reader(cache, file, SECOND);
        reader.release(reader.hold(5));
        AtomicInteger reads = new AtomicInteger();
        disk.failNext(1, (op, path) -> {
            reads.addAndGet(op == ModelDisk.Op.READ ? 1 : 0);
            return false;
        });
        reader.readAhead(5, 100);
        assertEquals(1, reads.get());
        for (int block = 5; block < 21; block++) {
            int place = reader.hold(block);
            check(reader, place, 1, block);
            reader.release(place);
        }
        assertEquals(1, reads.get());
        reader.readAhead(38, 10);
        check(reader, reader.hold(39), 1, 39);
        assertEquals(2, reads.get());
        // What it cannot read or check, it leaves to the reader that needs it.
        byte[] bytes = disk.content(file.path());
        byte[] changed = bytes.clone();
        changed[BlockFormat.HEADER + 31 * BlockFormat.BLOCK] ^= 1;
        disk.put(file.path(), changed);
        BlockFile damaged = BlockFile.open(disk, background, file.path(), BlockFileType.RECORDS);
        BlockCache other = cache(20);
        BlockReader second = reader(other, damaged, SECOND);
        second.readAhead(30, 3);
        second.release(second.hold(30));
        second.release(second.hold(32));
        assertEquals(0, other.misses(BlockFileType.RECORDS));
        assertThrows(Damaged.class, () -> second.hold(31));
    }

    // ---- U-27b ----

    @Test
    void aBlockGivenAwayAfterTheLookUpIsLookedUpAgain() throws Exception {
        // TST-005 U-27b: the reader gets its hold, finds another name, lets go and looks up again
        BlockFile file = file(1, 3, BlockFileType.KEYS);
        AtomicInteger calls = new AtomicInteger();
        BlockCache.Table[] table = new BlockCache.Table[1];
        BlockCache cache = new BlockCache(Arena.ofAuto(), background, BlockFormat.BLOCK) {
            @Override
            void afterLookup(int place) {
                if (calls.incrementAndGet() == 1) {
                    try {
                        release(hold(table[0], file, 2, Long.MAX_VALUE));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
            }
        };
        table[0] = cache.add(file);
        calls.set(1);
        cache.release(cache.hold(table[0], file, 0, Long.MAX_VALUE));
        calls.set(0);
        int place = cache.hold(table[0], file, 0, Long.MAX_VALUE);
        assertEquals(word(1, 0), cache.memory(place).get(RecordCodec.I64, 0));
        assertEquals(3, cache.misses(BlockFileType.KEYS) + cache.hits(BlockFileType.KEYS));
        cache.release(place);
    }

    @Test
    void aHeldBlockIsNotGivenAwayBeforeItsNameIsRead() throws Exception {
        // TST-005 U-27b: another reader wants the only place between the hold and the look at the name
        BlockFile file = file(1, 3, BlockFileType.KEYS);
        BlockCache.Table[] table = new BlockCache.Table[1];
        AtomicInteger calls = new AtomicInteger(1);
        BlockCache cache = new BlockCache(Arena.ofAuto(), background, BlockFormat.BLOCK) {
            @Override
            void afterHold(int place) {
                if (calls.incrementAndGet() == 1) {
                    assertThrows(Overloaded.class, () -> hold(table[0], file, 2, background.nanoTime() + 20_000_000L));
                }
            }
        };
        table[0] = cache.add(file);
        cache.release(cache.hold(table[0], file, 0, Long.MAX_VALUE));
        calls.set(0);
        int place = cache.hold(table[0], file, 0, Long.MAX_VALUE);
        assertEquals(1, cache.hits(BlockFileType.KEYS), "it got the block that was there");
        assertEquals(word(1, 0), cache.memory(place).get(RecordCodec.I64, 0));
        cache.release(place);
        assertTrue(calls.get() > 0);
    }

    @Test
    void aClaimedBlockCannotBeHeld() throws Exception {
        // TST-005 U-27b: the place is claimed between the look-up and the hold, and its new block is being read
        BlockFile file = file(1, 3, BlockFileType.KEYS);
        CountDownLatch reading = new CountDownLatch(1);
        BlockCache.Table[] table = new BlockCache.Table[1];
        AtomicInteger calls = new AtomicInteger(1);
        AtomicReference<Thread> other = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean wasHeld = new java.util.concurrent.atomic.AtomicBoolean();
        BlockCache cache = new BlockCache(Arena.ofAuto(), background, BlockFormat.BLOCK) {
            @Override
            void afterLookup(int place) {
                if (calls.incrementAndGet() == 1) {
                    other.set(Thread.ofPlatform().start(() -> {
                        try {
                            release(hold(table[0], file, 2, Long.MAX_VALUE));
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }));
                    try {
                        reading.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }

            @Override
            void afterHold(int place) {
                if (holds(place) < 1) {
                    wasHeld.set(true);
                }
            }
        };
        table[0] = cache.add(file);
        cache.release(cache.hold(table[0], file, 0, Long.MAX_VALUE));
        disk.failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.READ && reading.getCount() > 0) {
                reading.countDown();
                background.pause(30_000_000L); // Meanwhile the first reader tries its hold.
            }
            return false;
        });
        calls.set(0);
        int place = cache.hold(table[0], file, 0, Long.MAX_VALUE);
        assertEquals(word(1, 0), cache.memory(place).get(RecordCodec.I64, 0));
        cache.release(place);
        other.get().join();
        assertTrue(!wasHeld.get(), "a claimed block was held");
    }

    @Test
    void aFailedReadGivesItsBlockBackAndEveryWaiterGetsTheError() throws Exception {
        // TST-005 U-27b, I-1
        BlockCache cache = cache(1);
        BlockFile file = file(1, 3, BlockFileType.KEYS);
        BlockReader before = reader(cache, file, SECOND);
        before.release(before.hold(0));
        disk.failNext(2, (op, path) -> {
            waitUntilMissed(cache, BlockFileType.KEYS, 5);
            return op == ModelDisk.Op.READ;
        });
        AtomicInteger errors = new AtomicInteger();
        together(4, n -> {
            Damaged error = assertThrows(Damaged.class, () -> reader(cache, file, 60 * SECOND).hold(1));
            assertEquals(file.path(), error.file());
            assertEquals(BlockFormat.HEADER + BlockFormat.BLOCK, error.offset());
            errors.incrementAndGet();
        });
        assertEquals(4, errors.get());
        assertEquals(1, cache.failedReads());
        BlockReader after = reader(cache, file, SECOND);
        check(after, after.hold(1), 1, 1);
    }

    @Test
    void aFileThatCannotBeOpenedAgainIsNoFailedRead() throws Exception {
        // TST-005 U-27b, I-1; DES-005 Failure handling: nothing is wrong with the data
        BlockCache cache = cache(1);
        BlockFile first = file(1, 2, BlockFileType.KEYS);
        OpenFiles files = new OpenFiles(disk, 1);
        BlockFile file = BlockFile.open(files, background, first.path(), BlockFileType.KEYS);
        file(2, 1, BlockFileType.KEYS);
        files.open(DIRECTORY.resolve("2")).close(); // It takes the only place, so the first one is closed.
        disk.failNext(1, (op, path) -> {
            waitUntilMissed(cache, BlockFileType.KEYS, 4);
            return op == ModelDisk.Op.OPEN;
        });
        AtomicInteger errors = new AtomicInteger();
        together(4, n -> {
            assertThrows(NotOpened.class, () -> reader(cache, file, 60 * SECOND).hold(1));
            errors.incrementAndGet();
        });
        assertEquals(4, errors.get());
        assertEquals(0, cache.failedReads());
        BlockReader after = reader(cache, file, SECOND);
        check(after, after.hold(1), 1, 1);
    }

    @Test
    void noReaderWaitsForTheNextStepOfMemory() throws Exception {
        // DES-005, Memory: the cache takes its memory in steps of 64 MiB, which are 1,024 blocks
        ManualBackground clock = new ManualBackground();
        Arena real = Arena.ofAuto();
        List<Boolean> inBackground = new ArrayList<>();
        Arena counted = new Arena() {
            @Override
            public MemorySegment allocate(long size, long alignment) {
                inBackground.add(clock.isRunning());
                return real.allocate(size, alignment);
            }

            @Override
            public MemorySegment.Scope scope() {
                return real.scope();
            }

            @Override
            public void close() {
            }
        };
        BlockFile file = file(1, 2_200, BlockFileType.KEYS);
        BlockCache cache = new BlockCache(counted, clock, 2_200L * BlockFormat.BLOCK);
        BlockReader reader = new BlockReader(cache, cache.add(file), file, clock, Long.MAX_VALUE);
        for (int block = 0; block < 2_200; block++) {
            int place = reader.hold(block);
            check(reader, place, 1, block);
            reader.release(place);
            if (block == 1_500) { // The second step comes late. Until then, blocks are used again.
                assertEquals(List.of(false), inBackground);
                clock.run();
            } else if (block > 1_500 && block % 100 == 0) {
                clock.run();
            }
        }
        assertEquals(List.of(false, true), inBackground);
    }

    @Test
    void aMachineWithoutMemoryMakesTheCacheSmallerAndNoReaderFails() throws Exception {
        // DES-005, Failure handling: memory is short. The first step of 64 MiB is there, the second one is not
        ManualBackground clock = new ManualBackground();
        Arena real = Arena.ofAuto();
        java.util.concurrent.atomic.AtomicInteger steps = new java.util.concurrent.atomic.AtomicInteger();
        Arena once = new Arena() {
            @Override
            public MemorySegment allocate(long size, long alignment) {
                return steps.getAndIncrement() == 0 ? real.allocate(size, alignment)
                        : MemtableTest.withoutMemory().allocate(size, alignment);
            }

            @Override
            public MemorySegment.Scope scope() {
                return real.scope();
            }

            @Override
            public void close() {
            }
        };
        BlockFile file = file(1, 1_100, BlockFileType.KEYS);
        BlockCache cache = new BlockCache(once, clock, 1_100L * BlockFormat.BLOCK);
        BlockReader reader = new BlockReader(cache, cache.add(file), file, clock, Long.MAX_VALUE);
        for (int block = 0; block < 1_100; block++) {
            int place = reader.hold(block);
            check(reader, place, 1, block);
            reader.release(place);
            clock.run();
        }
        assertTrue(steps.get() >= 2);
        BlockCache ahead = new BlockCache(Arena.ofAuto(), background, 4L * BlockFormat.BLOCK) {
            @Override
            Arena readAheadMemory() {
                return MemtableTest.withoutMemory();
            }
        };
        BlockReader scan = reader(ahead, file, SECOND);
        scan.readAhead(0, 4);
        check(scan, scan.hold(0), 1, 0);
        BlockCache none = new BlockCache(MemtableTest.withoutMemory(), background, 4L * BlockFormat.BLOCK);
        assertThrows(Overloaded.class, () -> reader(none, file, SECOND / 100).hold(0));
    }

    @Test
    void aWaiterHearsOfEveryPlaceThatBecomesFree() throws Exception {
        // TST-005 U-27, U-27b: one reader's block is damaged, and the other one waits for the only place
        BlockFile good = file(1, 1, BlockFileType.KEYS);
        BlockFile bad = file(2, 1, BlockFileType.KEYS);
        byte[] changed = disk.content(bad.path());
        changed[BlockFormat.HEADER] ^= 1;
        disk.put(bad.path(), changed);
        BlockFile damaged = BlockFile.open(disk, background, bad.path(), BlockFileType.KEYS);
        BlockCache cache = cache(1);
        BlockCache.Table a = cache.add(good);
        BlockCache.Table b = cache.add(damaged);
        java.util.concurrent.atomic.AtomicInteger round = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger answered = new java.util.concurrent.atomic.AtomicInteger();
        int rounds = 100_000;
        together(2, n -> {
            for (int i = 1; i <= rounds; i++) {
                if (n == 0) {
                    round.set(i);
                    assertThrows(Damaged.class, () -> cache.hold(b, damaged, 0, Long.MAX_VALUE));
                    while (answered.get() < i) {
                        Thread.onSpinWait();
                    }
                } else {
                    while (round.get() < i) {
                        Thread.onSpinWait();
                    }
                    for (int spin = 0; spin < i % 1_000; spin++) { // Moves it along the read of the other one.
                        Thread.onSpinWait();
                    }
                    try {
                        cache.release(cache.hold(a, good, 0, System.nanoTime() + 2 * SECOND));
                    } finally {
                        answered.set(i);
                    }
                }
            }
        });
    }

    @Test
    void noReaderEverGetsAnotherFilesBytes() throws Exception {
        // TST-005 U-27b: 32 threads and 4 blocks, on x86 only here (CR-014 runs it on ARM). One file comes and goes
        BlockCache cache = cache(4);
        List<BlockFile> files = new ArrayList<>();
        for (int number = 0; number < 4; number++) {
            files.add(file(number, 6, BlockFileType.values()[number % 3]));
        }
        long until = System.nanoTime() + 4 * SECOND;
        AtomicInteger holds = new AtomicInteger();
        AtomicInteger waited = new AtomicInteger();
        together(32, n -> {
            Random random = new Random(n);
            int mine = 0;
            int overloaded = 0;
            while (System.nanoTime() < until) {
                int number = random.nextInt(4);
                BlockFile file = files.get(number);
                BlockCache.Table table = cache.add(file);
                BlockReader reader = new BlockReader(cache, table, file, background, System.nanoTime() + 20_000_000L);
                if (random.nextInt(10) == 0) {
                    reader.readAhead(random.nextInt(6), 2);
                }
                for (int i = 0; i < 20; i++) {
                    int block = random.nextInt(6);
                    try {
                        int place = reader.hold(block);
                        check(reader, place, number, block);
                        check(reader, place, number, block);
                        reader.release(place);
                        mine++;
                    } catch (Overloaded e) {
                        overloaded++; // 32 readers share 4 blocks, so some do not get one in time.
                        break;
                    }
                }
                cache.remove(table);
            }
            holds.addAndGet(mine);
            waited.addAndGet(overloaded);
        });
        System.out.println("U-27b: " + holds + " holds, " + waited + " gave up at the deadline");
        assertTrue(holds.get() > 10_000);
        // Nothing is left held: every block can be taken once more.
        BlockReader last = reader(cache, files.get(0), SECOND);
        for (int block = 0; block < 4; block++) {
            last.hold(block);
        }
    }
}
