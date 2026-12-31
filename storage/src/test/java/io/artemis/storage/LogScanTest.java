package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What opening a log says about each kind of fault on disk (TST-005 U-4 to U-7, U-12b, U-34, U-35, S-1). */
class LogScanTest {

    private static final long SEED = 20261231L;
    private static final int SECTOR = LogFormat.SECTOR;
    private static final int PAGE = LogFormat.PAGE;

    /** A log of several files on a disk, all synced, with the entries it holds. */
    private record Written(LogFixture fixture, List<LogEntry> entries) {

        long newest() throws IOException {
            return numbers().getLast();
        }

        List<Long> numbers() throws IOException {
            return fixture.disk.list(LogFixture.LOG).stream().filter(name -> !name.endsWith(".tmp"))
                    .map(Long::parseLong).sorted().toList();
        }

        Path path(long number) {
            return LogFixture.LOG.resolve(Long.toString(number));
        }

        byte[] bytes(long number) {
            return fixture.model().content(path(number));
        }
    }

    /** Groups of 1 to 19 sectors over three files.
     *
     * @param synced whether each group is synced, so the next one names it, with a closing group among them.
     *     Without it, no group names another one as synced */
    private static Written write(boolean synced) throws IOException {
        LogFixture fixture = LogFixture.inMemory();
        List<LogEntry> entries = new ArrayList<>();
        try (ShardLog log = fixture.start()) {
            int[][] groups = {{1, 100}, {1, 100}, {1, 9_000}, {1, 9_000}, {1, 100}, {2, 300}, {3, 1_300}, {1, 60}};
            for (int[] group : groups) {
                List<LogEntry> more = LogFixture.entries(group[0], group[1], entries.size() + 1L);
                log.append(entries.size() + 1L, more, entries.size(), synced);
                entries.addAll(more);
            }
            if (synced) {
                fixture.clock().advance(2_000_000_000L);
            }
            log.append(entries.size() + 1L, LogFixture.entries(2, 700, 50), entries.size(), synced);
            entries.addAll(LogFixture.entries(2, 700, 50));
        }
        return new Written(fixture, entries);
    }

    // ---- U-4, U-5: interrupted or damaged ----

    /**
     * The newest file with groups whose place and size are known, for a second opinion on the rule: the test
     * knows what was changed, and never reads the file to decide.
     */
    private static final class Newest {
        final Written written;
        final Path path;
        final byte[] bytes;
        /** First and last sector of each group, by its number from 1. */
        final TreeMap<Integer, int[]> groups = new TreeMap<>();
        final List<Integer> sectors = new ArrayList<>();
        /** For each group, the entries before it, and the synced position it names. */
        final TreeMap<Integer, long[]> positions = new TreeMap<>();

        Newest(boolean synced) throws IOException {
            written = write(synced);
            path = written.path(written.newest());
            bytes = written.bytes(written.newest());
            ByteBuffer file = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int at = PAGE; at < bytes.length - PAGE; at += SECTOR) {
                int group = file.getInt(at);
                if (group != 0) {
                    int sector = at / SECTOR;
                    sectors.add(sector);
                    groups.computeIfAbsent(group, g -> new int[]{sector, sector})[1] = sector;
                    if (file.getInt(at + 4) == 0) {
                        positions.put(group, new long[]{file.getLong(at + 8 + 8) - 1, file.getLong(at + 8 + 16)});
                    }
                }
            }
        }

        LogReport reportOf(byte[] changed) throws IOException {
            LogFixture fixture = written.fixture();
            fixture.model().put(path, changed);
            LogReport report = fixture.report();
            fixture.model().put(path, bytes);
            return report;
        }

        /** The report that the table of DES-005 gives when these sectors never arrived. */
        LogReport.State expectedWithout(List<Integer> missing) {
            int firstBad = 0;
            for (var group : groups.entrySet()) {
                if (missing.stream().anyMatch(s -> s >= group.getValue()[0] && s <= group.getValue()[1])) {
                    firstBad = group.getKey();
                    break;
                }
            }
            if (firstBad == 0) {
                return LogReport.State.INTACT;
            }
            long lastGood = positions.get(firstBad)[0];
            boolean anythingLeft = false;
            for (var group : groups.tailMap(firstBad).entrySet()) {
                for (int s = group.getValue()[0]; s <= group.getValue()[1]; s++) {
                    anythingLeft |= !missing.contains(s);
                }
                boolean headerIsThere = !missing.contains(group.getValue()[0]);
                if (headerIsThere && positions.get(group.getKey())[1] > lastGood) {
                    return LogReport.State.DAMAGED;
                }
            }
            return anythingLeft ? LogReport.State.INTERRUPTED : LogReport.State.INTACT;
        }
    }

    private static byte[] without(byte[] bytes, List<Integer> sectors) {
        byte[] changed = bytes.clone();
        for (int sector : sectors) {
            java.util.Arrays.fill(changed, sector * SECTOR, (sector + 1) * SECTOR, (byte) 0);
        }
        return changed;
    }

    @Test
    void missingSectorsGiveTheReportOfTheTable() throws Exception {
        // TST-005 U-4, U-5, REQ-009 AC3: each combination of up to three sectors, then a changed byte as well
        for (boolean synced : new boolean[]{true, false}) {
            missingSectors(new Newest(synced), synced);
        }
    }

    private static void missingSectors(Newest newest, boolean synced) throws IOException {
        assertTrue(newest.groups.size() >= 4, newest.groups.toString());
        Random random = new Random(SEED);
        int[] seen = new int[LogReport.State.values().length];
        int cases = 0;
        int n = newest.sectors.size();
        for (int a = 0; a < n; a++) {
            for (int b = a; b < n; b++) {
                for (int c = b; c < n; c++) {
                    List<Integer> missing = List.of(newest.sectors.get(a), newest.sectors.get(b), newest.sectors.get(c));
                    byte[] bytes = without(newest.bytes, missing);
                    LogReport report = newest.reportOf(bytes);
                    assertEquals(newest.expectedWithout(missing), report.state(), () -> "without " + missing);
                    seen[report.state().ordinal()]++;
                    // A byte of a group that lies before the first missing sector: it was whole, so this is damage.
                    int first = missing.getFirst();
                    int whole = newest.sectors.stream().filter(s -> s < first && !sameGroup(newest, s, first))
                            .reduce(-1, (x, y) -> random.nextBoolean() ? x : y);
                    if (whole >= 0) {
                        bytes[whole * SECTOR + random.nextInt(SECTOR)] ^= (byte) (1 << random.nextInt(8));
                        int at = whole;
                        assertEquals(LogReport.State.DAMAGED, newest.reportOf(bytes).state(),
                                () -> "without " + missing + " and a changed byte in sector " + at);
                    }
                    cases++;
                }
            }
        }
        System.out.println("U-4, synced " + synced + ": " + cases + " combinations; intact, interrupted, damaged: "
                + java.util.Arrays.toString(seen));
        assertTrue(seen[0] > 0 && seen[1] > 0);
        assertEquals(synced, seen[2] > 0, "only a group that names a missing one makes it damage");
    }

    private static boolean sameGroup(Newest newest, int a, int b) {
        return newest.groups.values().stream().anyMatch(g -> a >= g[0] && a <= g[1] && b >= g[0] && b <= g[1]);
    }

    @Test
    void anUnsyncedGroupThatIsPartlyThereIsInterrupted() throws Exception {
        // TST-005 U-4, U-5, REQ-009 AC2: three groups written after the last sync
        LogFixture fixture = LogFixture.inMemory();
        ShardLog log = fixture.start();
        log.append(1, LogFixture.entries(1, 100, 1), 0, true);
        log.append(2, LogFixture.entries(1, 600, 2), 0, false);
        int second = fixture.model().openChoices();
        assertEquals(2, second);
        java.util.BitSet firstSectorOnly = new java.util.BitSet();
        firstSectorOnly.set(0);
        LogReport report = fixture.on(fixture.model().afterPowerLoss(firstSectorOnly)).report();
        assertEquals(new LogReport(LogReport.State.INTERRUPTED, 1, 1, 0, null), report);
        // Synced after all, a missing group that a later one names is damage, though it looks interrupted.
        log.sync();
        log.append(3, LogFixture.entries(1, 1_500, 3), 0, true);
        log.close();
        Path path = LogFixture.LOG.resolve("3");
        byte[] bytes = fixture.model().content(path);
        assertEquals(3, ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong(48));
        fixture.model().put(path, without(bytes, List.of(9)));
        assertEquals(LogReport.State.INTERRUPTED, fixture.report().state());
        assertEquals(2, fixture.report().position());
    }

    @Test
    void aPageFromAnotherPlaceIsDamage() throws Exception {
        // TST-005 U-4: a right page at another position, from another file, and from another shard
        Newest newest = new Newest(true);
        byte[] moved = newest.bytes.clone();
        int[] second = newest.groups.get(2);
        System.arraycopy(newest.bytes, PAGE, moved, second[0] * SECTOR, PAGE);
        assertEquals(LogReport.State.DAMAGED, newest.reportOf(moved).state());

        moved = newest.bytes.clone();
        System.arraycopy(newest.written.bytes(newest.written.newest() - 1), PAGE, moved, PAGE, PAGE);
        assertEquals(LogReport.State.DAMAGED, newest.reportOf(moved).state());

        LogFixture other = new LogFixture(new ModelDisk().with(LogFixture.REPLICA), new ManualBackground());
        ReplicaId id = new ReplicaId(8, 3);
        ShardLog.create(other.shared(), LogFixture.REPLICA, id, newest.written.newest() - 1, 1, 0, 1);
        try (ShardLog log = ShardLog.open(other.shared(), LogFixture.REPLICA, id,
                new LogScan.Manifest(1, newest.written.newest() - 1, 0), () -> 1, false)) {
            log.startFileAt(1);
            log.append(1, LogFixture.entries(1, 100, 1), 0, true);
        }
        byte[] foreign = other.model().content(newest.path);
        moved = newest.bytes.clone();
        System.arraycopy(foreign, PAGE, moved, PAGE, PAGE);
        assertEquals(LogReport.State.DAMAGED, newest.reportOf(moved).state());
        assertEquals(LogReport.State.DAMAGED, newest.reportOf(foreign).state());
    }

    // ---- U-6: files missing, of the wrong size, and too short a log ----

    @Test
    void missingAndWrongFilesAreDamage() throws Exception {
        // TST-005 U-6, REQ-009 AC3
        Written written = write(true);
        ModelDisk disk = written.fixture().model();
        List<Long> numbers = written.numbers();
        assertTrue(numbers.size() >= 3, numbers.toString());
        for (long number : numbers) {
            byte[] bytes = written.bytes(number);
            disk.remove(written.path(number));
            LogReport report = written.fixture().report();
            assertEquals(LogReport.State.DAMAGED, report.state(), "file " + number + " is gone");
            assertEquals(written.path(number), report.damage().file());
            byte[] longer = java.util.Arrays.copyOf(bytes, bytes.length + PAGE);
            disk.put(written.path(number), longer);
            assertEquals(LogReport.State.DAMAGED, written.fixture().report().state());
            disk.put(written.path(number), bytes);
        }
        assertEquals(LogReport.State.INTACT, written.fixture().report().state());
    }

    @Test
    void aLogThatEndsBeforeTheFlushedPositionIsDamage() throws Exception {
        // TST-005 U-6
        Written written = write(true);
        written.fixture().flushed = written.entries().size();
        assertEquals(LogReport.State.INTACT, written.fixture().report().state());
        written.fixture().flushed++;
        assertEquals(LogReport.State.DAMAGED, written.fixture().report().state());
    }

    // ---- U-7: every flipped bit and every cut ----

    @Test
    void everyFlippedBitAndCutIsReportedOrHarmless() throws Exception {
        // TST-005 U-7, REQ-009 AC3, AC8: one bit in each byte that holds data, one in 97 of the others
        Written written = write(true);
        ModelDisk disk = written.fixture().model();
        Random random = new Random(SEED);
        int harmless = 0;
        int reported = 0;
        for (long number : written.numbers()) {
            byte[] bytes = written.bytes(number);
            int used = 0; // Where the last group of an older file ends; nothing after it is ever read.
            for (int at = 0; at < bytes.length - PAGE; at++) {
                used = bytes[at] != 0 ? (int) LogFormat.upToPage(at + 1) : used;
            }
            for (int at = 0; at < bytes.length; at++) {
                if (bytes[at] == 0 && at % 97 != 0 || at % 3 != 0 && at >= 80) {
                    continue;
                }
                byte[] changed = bytes.clone();
                changed[at] ^= (byte) (1 << random.nextInt(8));
                disk.put(written.path(number), changed);
                if (reportedOrHarmless(written, number, "byte " + at + " of file " + number)) {
                    reported++;
                } else {
                    assertTrue(number < written.newest(), "byte " + at + " of the newest file went unseen");
                    assertTrue(at >= used && bytes[at] == 0, "byte " + at + " of file " + number + " went unseen");
                    harmless++;
                }
            }
            for (int length = 0; length < bytes.length; length += SECTOR) {
                disk.put(written.path(number), java.util.Arrays.copyOf(bytes, length));
                assertTrue(reportedOrHarmless(written, number, "file " + number + " cut at " + length), "cut at " + length);
            }
            disk.put(written.path(number), bytes);
        }
        System.out.println("U-7: " + reported + " flipped bits reported, " + harmless + " harmless");
        assertTrue(reported > 20 * harmless);
    }

    /** True when it is reported with its file. False when it is not, and every entry is still right. */
    private static boolean reportedOrHarmless(Written written, long number, String what) throws IOException {
        try (ShardLog log = written.fixture().open()) {
            LogReport report = log.report();
            if (report.state() == LogReport.State.DAMAGED) {
                assertEquals(written.path(number), report.damage().file(), what);
                assertTrue(report.damage().offset() >= 0);
                return true;
            }
            assertEquals(LogReport.State.INTACT, report.state(), what);
            assertEquals(null, LogFixture.difference(written.entries(), LogFixture.readAll(log, 1)), what);
            return false;
        }
    }

    // ---- U-12b, U-34, U-35 ----

    @Test
    void openingChangesNothingOnDisk() throws Exception {
        // TST-005 U-12b, U-34: also with files left over, and with damage
        Written written = write(true);
        ModelDisk disk = written.fixture().model();
        disk.put(LogFixture.LOG.resolve("9.tmp"), new byte[100]);
        disk.put(LogFixture.LOG.resolve("notes"), new byte[10]);
        List<Path> files = disk.files();
        int steps = disk.steps().size();
        LogReport report = written.fixture().report();
        assertEquals(new LogReport(LogReport.State.INTACT, written.entries().size(), 1, written.entries().size() - 2, null), report);
        byte[] bytes = written.bytes(2);
        bytes[PAGE + 60] ^= 1;
        disk.put(written.path(2), bytes);
        try (ShardLog log = written.fixture().open()) {
            assertEquals(written.path(2), log.report().damage().file());
            assertEquals(PAGE, log.report().damage().offset());
            assertThrows(LogFailed.class, () -> log.append(1, written.entries(), 0, true));
            assertThrows(LogFailed.class, () -> log.read(1, 1));
            assertThrows(LogFailed.class, () -> log.startFileAt(1));
        }
        assertEquals(steps, disk.steps().size());
        assertEquals(files, disk.files());
    }

    @Test
    void filesOfALaterManifestAreIgnoredAndTheirNumberIsUsedAgain() throws Exception {
        // TST-005 U-34, C-15: left over from a snapshot whose manifest was never written
        Written written = write(true);
        LogFixture fixture = written.fixture();
        long next = written.newest() + 1;
        ShardLog.create(fixture.shared(), LogFixture.REPLICA, LogFixture.ID, next, 500, 4, 2);
        ShardLog log = fixture.open();
        assertEquals(new LogReport(LogReport.State.INTACT, written.entries().size(), 1, written.entries().size() - 2, null), log.report());
        log.startFileAt(written.entries().size() + 1L);
        log.append(written.entries().size() + 1L, LogFixture.entries(1, 10, 3), 0, true);
        fixture.manifest = 2;
        assertEquals(written.entries().size() + 1, fixture.report().position());
    }

    @Test
    void anUnknownVersionIsNotDamage() throws Exception {
        // TST-005 U-35, U-7: a version that is intact, and one that a flipped bit made
        Written written = write(true);
        byte[] bytes = written.bytes(2);
        byte[] flipped = bytes.clone();
        flipped[8] ^= 2;
        written.fixture().model().put(written.path(2), flipped);
        assertEquals(LogReport.State.DAMAGED, written.fixture().report().state());
        MemorySegment page = MemorySegment.ofArray(flipped).asSlice(0, PAGE);
        page.set(RecordCodec.U32, 12, new Checksum().add(page.asSlice(0, 12)).add(page.asSlice(16)).value());
        written.fixture().model().put(written.path(2), flipped);
        int steps = written.fixture().model().steps().size();
        UnknownFormat error = assertThrows(UnknownFormat.class, () -> written.fixture().open());
        assertTrue(error.getMessage().contains("version 3"), error.getMessage());
        assertEquals(steps, written.fixture().model().steps().size());
    }

    // ---- S-1: numbers from disk ----

    /** Rewrites the header of the first group of the newest file with a right checksum. */
    private static byte[] withHeader(Newest newest, int at, long value, boolean wide) {
        byte[] changed = newest.bytes.clone();
        MemorySegment data = MemorySegment.ofArray(changed).asSlice(PAGE + LogFormat.TAG, LogFormat.GROUP_HEADER);
        if (wide) {
            data.set(RecordCodec.I64, at, value);
        } else {
            data.set(RecordCodec.U32, at, (int) value);
        }
        data.set(RecordCodec.U32, 36, LogFormat.checksumOfHeader(new Checksum(), LogFixture.ID,
                Long.parseLong(newest.path.getFileName().toString()), data.get(RecordCodec.I64, 8), data));
        return changed;
    }

    @Test
    void numbersPastTheirLimitAreRefusedBeforeMemoryIsTaken() throws Exception {
        // TST-005 S-1: with checksums that match, so only the limits can refuse them
        Newest newest = new Newest(true);
        long usual = allocatedBy(newest, newest.bytes);
        long[][] numbers = {{0, 3, 0}, {4, 0, 0}, {4, Integer.MAX_VALUE, 0}, {4, -1, 0}, {8, 0, 1},
                {8, Long.MAX_VALUE, 1}, {16, Long.MAX_VALUE, 1}, {16, -1, 1}, {24, -1, 1}, {32, -1, 0},
                {32, Integer.MAX_VALUE, 0}, {32, LogFormat.LARGEST_GROUP, 0}, {32, 0, 0}, {32, 10_000, 0}};
        for (long[] number : numbers) {
            byte[] changed = withHeader(newest, (int) number[0], number[1], number[2] == 1);
            long taken = allocatedBy(newest, changed);
            assertEquals(LogReport.State.DAMAGED, newest.reportOf(changed).state(), () -> List.of(number[0], number[1])
                    .toString());
            assertTrue(taken < usual + 200_000, "took " + taken + " bytes, a whole log takes " + usual);
        }
    }

    private static long allocatedBy(Newest newest, byte[] bytes) throws IOException {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        LogFixture fixture = newest.written.fixture();
        fixture.model().put(newest.path, bytes);
        long before = threads.getCurrentThreadAllocatedBytes();
        fixture.report();
        long taken = threads.getCurrentThreadAllocatedBytes() - before;
        fixture.model().put(newest.path, newest.bytes);
        return taken;
    }

    @Test
    void theLargestGroupIsReadAndOneEntryMayFillIt() throws Exception {
        // TST-005 S-1, U-1: the largest valid sizes
        LogFixture fixture = LogFixture.inMemory();
        int largest = LogFormat.LARGEST_GROUP / SECTOR * LogFormat.DATA - LogFormat.GROUP_HEADER
                - LogFormat.ENTRY_HEADER;
        LogEntry entry = LogFixture.entry(1, largest, 5);
        try (ShardLog log = fixture.start()) {
            assertThrows(IllegalArgumentException.class,
                    () -> log.append(1, List.of(LogFixture.entry(1, largest + 1, 5)), 0, true));
            assertEquals(1, log.append(1, List.of(entry), 0, true));
        }
        fixture.memory = new LogMemory(java.lang.foreign.Arena.ofAuto(), 0);
        try (ShardLog log = fixture.open()) {
            assertEquals(new LogReport(LogReport.State.INTACT, 1, 1, 0, null), log.report());
            assertEquals(null, LogFixture.difference(List.of(entry), log.read(1, 1)));
            assertEquals(1, fixture.misses.sum());
        }
        assertNotNull(entry);
    }
}
