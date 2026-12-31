package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The limit of open files (TST-005 U-29). */
class OpenFilesTest {

    private static final Path DIRECTORY = Path.of("files");

    private static Path file(int number) {
        return DIRECTORY.resolve(Integer.toString(number));
    }

    /** Files whose one byte is their number. */
    private static ModelDisk disk(int files) {
        ModelDisk disk = new ModelDisk().with(DIRECTORY);
        for (int i = 0; i < files; i++) {
            disk.put(file(i), new byte[]{(byte) i});
        }
        return disk;
    }

    private static byte read(Disk.File file) throws IOException {
        MemorySegment target = MemorySegment.ofArray(new byte[1]);
        assertEquals(1, file.read(target, 0));
        return target.get(ValueLayout.JAVA_BYTE, 0);
    }

    @Test
    void theLeastRecentlyUsedOf4001FilesIsClosedAndOpenedAgain() throws Exception {
        // TST-005 U-29
        ModelDisk disk = disk(4_001);
        OpenFiles files = new OpenFiles(disk, OpenFiles.DEFAULT_LIMIT);
        List<Disk.File> open = new ArrayList<>();
        int[] opened = new int[4_001];
        disk.failNext(1, (op, path) -> { // Fails nothing, and counts.
            opened[Integer.parseInt(path.getFileName().toString())] += op == ModelDisk.Op.OPEN ? 1 : 0;
            return false;
        });
        for (int i = 0; i < 4_000; i++) {
            open.add(files.open(file(i)));
        }
        assertEquals(0, read(open.get(0))); // So file 1 was not used for the longest time.
        open.add(files.open(file(4_000)));
        assertEquals(4_000, disk.openFiles());
        assertEquals(0, read(open.get(0)));
        assertEquals(1, opened[0]);
        assertEquals(1, read(open.get(1)));
        assertEquals(2, opened[1]);
        assertEquals(4_000, disk.openFiles());
        for (int i = 0; i < 4_001; i++) {
            assertEquals((byte) i, read(open.get(i)));
        }
        for (Disk.File file : open) {
            file.close();
            file.close();
        }
        assertEquals(0, disk.openFiles());
        assertEquals(0, files.open());
        assertThrows(IllegalStateException.class, () -> read(open.get(0)));
    }

    @Test
    void aFileThatIsWrittenStaysOpenAndCounts() throws Exception {
        // TST-005 U-29, REQ-009 AC1: log files count, and closing one before its sync could hide a failure
        ModelDisk disk = disk(5);
        OpenFiles files = new OpenFiles(disk, 2);
        Disk.File log = files.create(DIRECTORY.resolve("log"));
        log.write(MemorySegment.ofArray(new byte[10]), 0);
        List<Disk.File> others = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            others.add(files.open(file(i)));
        }
        assertEquals(2, disk.openFiles());
        log.sync();
        assertEquals(10, log.size());
        others.get(3).write(MemorySegment.ofArray(new byte[]{9}), 0);
        IOException error = assertThrows(IOException.class, () -> read(others.get(1)));
        assertEquals("all 2 open files are in use, 1 cannot be opened", error.getMessage());
        others.get(3).close();
        assertEquals(1, read(others.get(1)));
        assertThrows(NoSuchFileException.class, () -> files.open(file(77)));
        assertEquals(1, read(others.get(1)));
    }

    @Test
    void aFailedOpeningTakesNoPlace() throws Exception {
        // TST-005 U-29, I-1
        ModelDisk disk = disk(3);
        OpenFiles files = new OpenFiles(disk, 1);
        Disk.File first = files.open(file(1));
        for (int i = 0; i < 3; i++) {
            disk.failNext(1, (op, path) -> op == ModelDisk.Op.OPEN);
            assertThrows(IOException.class, () -> files.open(file(2)));
        }
        assertEquals(0, files.open());
        assertEquals(1, read(first));
    }

    @Test
    void aFileThatCannotBeOpenedAgainIsNotDamage() throws Exception {
        // DES-005, Failure handling: too many files are open; REQ-009 AC3 speaks of damage only
        ModelDisk disk = SegmentFixture.disk();
        SegmentFixture.write(disk, 5, SegmentFixture.puts(3, 5, 1));
        disk.with(DIRECTORY).put(file(1), new byte[]{1});
        ManualBackground background = new ManualBackground();
        OpenFiles files = new OpenFiles(disk, 1);
        Segment segment = Segment.open(files, background, SegmentFixture.cache(background, 1),
                SegmentFixture.DIRECTORY, 5, Long.MAX_VALUE);
        SegmentReader reader = new SegmentReader(segment, Long.MAX_VALUE);
        Disk.File other = files.open(file(1));
        for (int i = 0; i < 3; i++) {
            disk.failNext(1, (op, path) -> op == ModelDisk.Op.OPEN);
            assertThrows(NotOpened.class, () -> reader.read(1, java.lang.foreign.Arena.ofAuto()));
        }
        other.write(MemorySegment.ofArray(new byte[1]), 0);
        IOException error = assertThrows(NotOpened.class, () -> reader.read(1, java.lang.foreign.Arena.ofAuto()));
        assertEquals("all 1 open files are in use, keys cannot be opened", error.getMessage());
        other.close();
        assertEquals(5, reader.read(1, java.lang.foreign.Arena.ofAuto()).dimension());
        // A file that is gone is damage.
        read(files.open(file(1)));
        disk.remove(SegmentFixture.DIRECTORY.resolve("vectors"));
        assertThrows(Damaged.class, () -> new SegmentReader(segment, Long.MAX_VALUE).magnitude(0));
        segment.release();
    }

    @Test
    void aLogThatFindsTooManyFilesOpenGoesOnLater() throws Exception {
        // DES-005, Failure handling: nothing is wrong with the data, so the same call works when there is room
        LogFixture before = LogFixture.inMemory();
        ShardLog first = before.start();
        first.append(1, LogFixture.entries(1, 100, 1), 0, true);
        first.writeState(new byte[]{1});
        interface Call {
            void run(ShardLog log) throws IOException;
        }
        Call[] calls = {ShardLog::sync, log -> log.append(2, LogFixture.entries(1, 10, 2), 1, true),
                log -> log.writeState(new byte[]{2})};
        for (int limit = 2; limit <= 4; limit++) { // An append needs the old and the new file.
            for (Call call : calls) {
                ModelDisk disk = before.model().afterKill();
                disk.with(DIRECTORY);
                for (int i = 0; i < 4; i++) {
                    disk.put(file(i), new byte[]{(byte) i});
                }
                OpenFiles files = new OpenFiles(disk, limit);
                LogFixture fixture = new LogFixture(files, new ManualBackground());
                ShardLog log = fixture.start();
                List<Disk.File> others = new ArrayList<>();
                for (int i = 0; i < limit; i++) {
                    others.add(files.openToWrite(file(i)));
                }
                // As the others let go one by one, the call fails until it has room, and never ends the log.
                boolean done = false;
                for (int i = 0; i <= limit && !done; i++) {
                    try {
                        call.run(log);
                        done = true;
                    } catch (NotOpened e) {
                        if (i < limit) {
                            others.get(i).close();
                        }
                    }
                }
                assertTrue(done, "limit " + limit);
                for (Disk.File other : others) {
                    other.close();
                }
                log.close();
                assertEquals(0, disk.openFiles());
            }
        }
    }

    @Test
    void theOldLogFileStaysOpenUntilItNamesTheNextOne() throws Exception {
        // DES-005, A new file: another reader wants its place between its opening and its last write
        LogFixture before = LogFixture.inMemory();
        before.start().append(1, LogFixture.entries(1, 100, 1), 0, true);
        ModelDisk disk = before.model().afterKill();
        disk.with(DIRECTORY).put(file(1), new byte[]{1});
        OpenFiles files = new OpenFiles(disk, 2);
        Disk.File other = files.open(file(1));
        boolean[] taking = {false};
        // The same disk, but after a file was renamed, a reader looks for a place.
        Disk busy = (Disk) java.lang.reflect.Proxy.newProxyInstance(Disk.class.getClassLoader(),
                new Class<?>[]{Disk.class}, (proxy, method, arguments) -> {
                    try {
                        Object result = method.invoke(files, arguments);
                        if (method.getName().equals("rename")) {
                            taking[0] = true;
                            assertThrows(NotOpened.class, other::size);
                        }
                        return result;
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        LogFixture fixture = new LogFixture(busy, new ManualBackground());
        ShardLog log = fixture.start();
        assertEquals(2, log.append(2, LogFixture.entries(1, 10, 2), 1, true));
        assertTrue(taking[0]);
        assertEquals(1, other.size());
        log.close();
    }

    @Test
    @Timeout(60)
    void manyThreadsStayUnderTheLimit() throws Exception {
        // TST-005 U-29: 6 threads, 6 places, 20 files
        ModelDisk disk = disk(20);
        OpenFiles files = new OpenFiles(disk, 6);
        List<Disk.File> open = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            open.add(files.open(file(i)));
        }
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 6; t++) {
            Random random = new Random(t);
            threads.add(Thread.ofPlatform().start(() -> {
                try {
                    for (int i = 0; i < 20_000; i++) {
                        int number = random.nextInt(20);
                        assertEquals(number, read(open.get(number)));
                        assertTrue(disk.openFiles() <= 6);
                    }
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertNull(wrong.get(), () -> wrong.get().toString());
    }
}
