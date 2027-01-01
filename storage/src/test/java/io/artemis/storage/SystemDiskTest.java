package io.artemis.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.foreign.MemorySegment;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real disk, and a log on it whose process is killed (TST-005 U-3, U-12). */
class SystemDiskTest {

    private static LogFixture on(Path directory, Background background) throws Exception {
        LogFixture fixture = new LogFixture(new SystemDisk(), background).every(1_000);
        fixture.settings = LogSettings.DEFAULT;
        return fixture;
    }

    private static ShardLog start(LogFixture fixture, Path replica) throws Exception {
        ShardLog log = ShardLog.open(fixture.shared(), replica, LogFixture.ID, new LogScan.Manifest(1, 1, 0),
                () -> 1, false);
        log.startFileAt(log.report().position() + 1);
        return log;
    }

    @Test
    void aLockIsGivenOnce(@TempDir Path directory) throws Exception {
        // TST-005 U-36, in one process, also under another name of the same directory
        Path file = directory.resolve("LOCK");
        Path other = directory.resolve("x").resolve("..").resolve("LOCK");
        Files.createDirectory(directory.resolve("x"));
        Disk.Lock lock = new SystemDisk().lock(file);
        assertNotNull(lock);
        assertNull(new SystemDisk().lock(file));
        assertNull(new SystemDisk().lock(other));
        lock.close();
        try (Disk.Lock again = new SystemDisk().lock(other)) {
            assertNotNull(again);
            assertNull(new SystemDisk().lock(file));
        }
    }

    @Test
    void operationsDoWhatTheirContractSays(@TempDir Path directory) throws Exception {
        // DES-005 Parts: `Disk`
        Disk disk = new SystemDisk();
        Path sub = directory.resolve("sub");
        disk.createDirectory(sub);
        Path file = sub.resolve("a");
        byte[] bytes = {1, 2, 3, 4, 5};
        try (Disk.File open = disk.create(file)) {
            open.write(MemorySegment.ofArray(bytes), 3);
            open.sync();
            assertEquals(8, open.size());
            byte[] read = new byte[10];
            assertEquals(6, open.read(MemorySegment.ofArray(read), 2));
            assertArrayEquals(new byte[]{0, 1, 2, 3, 4, 5, 0, 0, 0, 0}, read);
            assertEquals(0, open.read(MemorySegment.ofArray(read), 8));
        }
        assertThrows(FileAlreadyExistsException.class, () -> disk.create(file));
        assertThrows(NoSuchFileException.class, () -> disk.open(sub.resolve("b")));
        disk.create(sub.resolve("b")).close();
        disk.rename(file, sub.resolve("b"));
        disk.syncDirectory(sub);
        assertEquals(List.of("b"), disk.list(sub));
        assertEquals(8, Files.size(sub.resolve("b")));
        assertTrue(disk.freeBytes(sub) > 0);
        disk.delete(sub.resolve("b"));
        assertTrue(!disk.exists(sub.resolve("b")) && disk.exists(sub));
        assertThrows(NoSuchFileException.class, () -> disk.delete(sub.resolve("b")));
        disk.create(file).close();
        assertThrows(java.nio.file.DirectoryNotEmptyException.class, () -> disk.delete(sub));
        disk.delete(file);
        disk.delete(sub);
        assertTrue(!disk.exists(sub));
    }

    @Test
    void aLinkIsASecondNameAndADirectoryMovesWhole(@TempDir Path directory) throws Exception {
        // DES-005 Files, Split and Snapshots
        for (Disk disk : new Disk[]{new SystemDisk(), new OpenFiles(new SystemDisk(), 10),
                new ModelDisk().with(directory)}) {
            Path from = directory.resolve("from");
            disk.createDirectory(from);
            try (Disk.File file = disk.create(from.resolve("a")); java.lang.foreign.Arena arena =
                    java.lang.foreign.Arena.ofConfined()) {
                file.write(arena.allocateFrom("text"), 0);
                file.sync();
                disk.link(from.resolve("a"), from.resolve("b")); // While it is open.
            }
            assertThrows(java.nio.file.FileAlreadyExistsException.class,
                    () -> disk.link(from.resolve("a"), from.resolve("b")));
            assertThrows(java.nio.file.NoSuchFileException.class,
                    () -> disk.link(from.resolve("none"), from.resolve("c")));
            Path to = directory.resolve("above").resolve("to");
            disk.createDirectory(to.getParent());
            disk.rename(from, to);
            assertEquals(java.util.Set.of("a", "b"), java.util.Set.copyOf(disk.list(to)));
            assertTrue(!disk.exists(from) && !disk.exists(from.resolve("a")));
            disk.delete(to.resolve("a"));
            try (Disk.File file = disk.open(to.resolve("b"))) {
                assertEquals(5, file.size());
            }
            Trash trash = new Trash(disk, new ManualBackground(), to.resolveSibling("trash"));
            trash.deleteTree(to.getParent());
            trash.deleteTree(to.getParent()); // What is gone is gone.
            assertTrue(!disk.exists(to.getParent()));
        }
    }

    @Test
    void aLogOnTheRealDiskComesBack(@TempDir Path replica) throws Exception {
        // TST-005 U-12, REQ-009 AC2
        try (BackgroundThreads threads = new BackgroundThreads(2)) {
            LogFixture fixture = on(replica, threads);
            ShardLog.create(fixture.shared(), replica, LogFixture.ID, 1, 1, 0, 1);
            List<LogEntry> entries = LogFixture.entries(200, 5_000, 1);
            try (ShardLog log = start(fixture, replica)) {
                for (int i = 0; i < 200; i += 4) {
                    log.append(i + 1, entries.subList(i, i + 4), i, i % 16 == 0);
                }
                log.writeState(new byte[]{1, 2, 3});
            }
            try (ShardLog log = start(fixture, replica)) {
                assertEquals(200, log.report().position());
                assertNull(LogFixture.difference(entries, LogFixture.readAll(log, 1)));
                assertArrayEquals(new byte[]{1, 2, 3}, log.readState());
            }
        }
    }

    // ---- F-1 for the store ----

    /** Entry i of an endless list: puts, replacements and deletes of 500 keys. */
    private static LogEntry storeEntry(long i) {
        int id = (int) (i * 7_919 % 500);
        return i % 7 == 0 ? StoreFixture.delete(id % 9, "key-" + id)
                : StoreFixture.record(SegmentFixture.put(id % 9, "key-" + id, 16, i));
    }

    /** @param interval the milliseconds between two syncs, 0 for a sync per write */
    private static StoreFixture storeOn(Path replica, Background background, int interval) {
        StoreFixture fixture = new StoreFixture(new SystemDisk(), background, 16);
        fixture.directory = replica;
        fixture.logs.settings = LogSettings.DEFAULT;
        if (interval > 0) {
            fixture.logs.every(interval);
        }
        return fixture;
    }

    /** Writes and flushes until it is killed, and prints each position once it is applied. */
    static final class StoreWriter {
        public static void main(String[] args) throws Exception {
            int interval = Integer.parseInt(args[2]);
            StoreFixture fixture = storeOn(Path.of(args[0]), new BackgroundThreads(2), interval);
            for (long i = 1; i <= Long.parseLong(args[1]); i++) {
                fixture.entries.add(storeEntry(i));
            }
            fixture.start();
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    while (true) {
                        fixture.log.notNeededBefore(fixture.store.flush() + 1);
                    }
                } catch (java.io.IOException e) {
                    e.printStackTrace();
                }
            });
            for (long i = fixture.store.position() + 1; ; i++) {
                fixture.write(interval == 0, List.of(storeEntry(i)));
                System.out.println(i);
                System.out.flush();
            }
        }
    }

    @Test
    @Timeout(120)
    void aProcessThatIsKilledDuringFlushesLosesNoRecord(@TempDir Path above) throws Exception {
        // TST-005 F-1 without the power cut, U-15, REQ-009 AC1, AC9: six times on the same replica,
        // in turn with a sync per write and with one every 10 ms
        Path replica = java.nio.file.Files.createDirectory(above.resolve("3"));
        try (BackgroundThreads threads = new BackgroundThreads(2)) {
            storeOn(replica, threads, 0).create();
            MemtableMemory memory = new MemtableMemory(java.lang.foreign.Arena.ofAuto(), 160L << 20);
            long before = 0;
            for (int round = 1; round <= 6; round++) {
                int interval = round % 2 == 0 ? 10 : 0;
                Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Xmx256m", "-cp", System.getProperty("java.class.path"), StoreWriter.class.getName(),
                        replica.toString(), Long.toString(before), Integer.toString(interval)).redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                long confirmed = 0;
                try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    long wanted = before + 1_000L * round + 37;
                    for (String line = output.readLine(); line != null; line = output.readLine()) {
                        confirmed = Long.parseLong(line);
                        if (confirmed == wanted) {
                            process.destroyForcibly();
                        }
                    }
                }
                process.waitFor();
                assertTrue(confirmed > before, "round " + round + " confirmed nothing");
                StoreFixture fixture = storeOn(replica, threads, interval);
                fixture.memory = memory;
                for (long i = 1; i <= confirmed + 1; i++) { // One more may be there that was not printed.
                    fixture.entries.add(storeEntry(i));
                }
                fixture.start();
                long flushed = fixture.store.flushedPosition();
                before = fixture.store.position();
                assertTrue(before >= confirmed, confirmed + " confirmed, " + before + " found");
                assertNull(fixture.difference());
                System.out.println("F-1: " + (interval == 0 ? "per write" : "every 10 ms") + ", killed after " + confirmed + " confirmed, " + before + " found, flushed up to "
                        + flushed);
                assertTrue(flushed > 0);
                fixture.close();
            }
        }
    }

    /** Appends until it is killed, and prints each position once the log has confirmed it. */
    static final class Writer {
        public static void main(String[] args) throws Exception {
            Path replica = Path.of(args[0]);
            LogFixture fixture = on(replica, new BackgroundThreads(2));
            ShardLog log = start(fixture, replica);
            for (long i = log.report().position() + 1; ; i++) {
                log.append(i, List.of(LogFixture.entry(1, 1_000, i)), 0, false);
                System.out.println(i);
                System.out.flush();
            }
        }
    }

    @Test
    @Timeout(120)
    void aKilledProcessLosesNoConfirmedEntry(@TempDir Path replica) throws Exception {
        // TST-005 U-3, REQ-009 AC9: under an interval of 1 s, five times on the same log
        try (BackgroundThreads threads = new BackgroundThreads(2)) {
            LogFixture fixture = on(replica, threads);
            ShardLog.create(fixture.shared(), replica, LogFixture.ID, 1, 1, 0, 1);
            long before = 0;
            for (int round = 1; round <= 5; round++) {
                Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Xmx256m", "-cp", System.getProperty("java.class.path"), Writer.class.getName(),
                        replica.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                long confirmed = 0;
                try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    long wanted = before + 300L * round;
                    for (String line = output.readLine(); line != null; line = output.readLine()) {
                        confirmed = Long.parseLong(line);
                        if (confirmed == wanted) {
                            process.destroyForcibly();
                        }
                    }
                }
                process.waitFor();
                assertTrue(confirmed > before, "round " + round + " confirmed nothing");
                try (ShardLog log = ShardLog.open(fixture.shared(), replica, LogFixture.ID,
                        new LogScan.Manifest(1, 1, 0), () -> 1, false)) {
                    long found = log.report().position();
                    assertTrue(log.report().state() != LogReport.State.DAMAGED, log.report()::toString);
                    assertTrue(found >= confirmed, confirmed + " confirmed, " + found + " found");
                    List<LogEntry> entries = LogFixture.readAll(log, 1);
                    for (int i = 0; i < entries.size(); i++) {
                        assertNull(LogFixture.difference(List.of(LogFixture.entry(1, 1_000, i + 1)),
                                entries.subList(i, i + 1)), "entry " + (i + 1));
                    }
                    System.out.println("U-3: killed after " + confirmed + " confirmed, " + found + " found");
                    before = found;
                }
            }
        }
    }
}
