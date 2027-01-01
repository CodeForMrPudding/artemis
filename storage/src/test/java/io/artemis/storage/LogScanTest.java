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
        // The two logs share nothing, so they are tried together.
        List.of(true, false).parallelStream().forEach(synced -> {
            try {
                missingSectors(new Newest(synced), synced);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /** One sector that holds data, in any file, and what the table says when it alone never arrived. */
    private record Used(long file, int sector, boolean isNeeded, boolean isNewest) {
    }

    /**
     * Every sector with data in every file. Without a first page, or a sector of a group that entries follow
     * or lie in, an older file is damaged. Its last page may hold zeros after a crash (C-4), and nothing needs
     * a closing group at its end.
     */
    private static List<Used> usedSectors(Written written) throws IOException {
        List<Used> used = new ArrayList<>();
        for (long number : written.numbers()) {
            byte[] bytes = written.bytes(number);
            ByteBuffer file = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int lastWithEntries = 0;
            for (int at = PAGE; at < bytes.length - PAGE; at += PAGE) {
                if (file.getInt(at) != 0 && file.getInt(at + 4) == 0 && file.getInt(at + LogFormat.TAG + 4) > 0) {
                    lastWithEntries = file.getInt(at);
                }
            }
            for (int at = 0; at < bytes.length; at += SECTOR) {
                if (!LogFormat.isZero(MemorySegment.ofArray(bytes).asSlice(at, SECTOR))) {
                    boolean isGroup = at >= PAGE && at < bytes.length - PAGE;
                    used.add(new Used(number, at / SECTOR, at == 0 || isGroup && number != written.newest()
                            && file.getInt(at) <= lastWithEntries, isGroup && number == written.newest()));
                }
            }
        }
        return used;
    }

    private static void missingSectors(Newest newest, boolean synced) throws IOException {
        assertTrue(newest.groups.size() >= 4, newest.groups.toString());
        Written written = newest.written;
        List<Used> used = usedSectors(written);
        assertTrue(used.stream().map(Used::file).distinct().count() >= 3, used::toString);
        Random random = new Random(SEED);
        int[] seen = new int[LogReport.State.values().length];
        int cases = 0;
        int n = used.size();
        for (int a = 0; a < n; a++) {
            for (int b = a; b < n; b++) {
                for (int c = b; c < n; c++) {
                    List<Used> missing = List.of(used.get(a), used.get(b), used.get(c));
                    List<Integer> inNewest = missing.stream().filter(Used::isNewest).map(Used::sector).toList();
                    LogReport.State expected = missing.stream().anyMatch(Used::isNeeded) ? LogReport.State.DAMAGED
                            : newest.expectedWithout(inNewest);
                    LogReport report = reportWithout(written, missing, null, 0);
                    assertEquals(expected, report.state(), () -> "without " + missing);
                    seen[report.state().ordinal()]++;
                    // A byte in what is still whole and needed. A crash never does that, so it is damage.
                    int first = inNewest.isEmpty() ? Integer.MAX_VALUE : inNewest.getFirst();
                    List<Used> whole = used.stream().filter(u -> !missing.contains(u) && (u.isNeeded()
                            || u.isNewest() && u.sector() < first && !sameGroup(newest, u.sector(), first))).toList();
                    if (!whole.isEmpty()) {
                        Used changed = whole.get(random.nextInt(whole.size()));
                        int bit = random.nextInt(8 * SECTOR);
                        assertEquals(LogReport.State.DAMAGED, reportWithout(written, missing, changed, bit).state(),
                                () -> "without " + missing + " and with bit " + bit + " of " + changed + " changed");
                    }
                    cases++;
                }
            }
        }
        System.out.println("U-4, synced " + synced + ": " + n + " sectors of " + written.numbers().size() + " files, "
                + cases + " combinations; intact, interrupted, damaged: " + java.util.Arrays.toString(seen));
        assertTrue(seen[0] > 0 && seen[1] > 0 && seen[2] > 0);
        // Only a group that names a missing one makes its loss damage.
        assertEquals(synced, newest.expectedWithout(List.of(newest.groups.get(1)[0])) == LogReport.State.DAMAGED);
    }

    private static LogReport reportWithout(Written written, List<Used> missing, Used changed, int bit)
            throws IOException {
        TreeMap<Long, byte[]> before = new TreeMap<>();
        TreeMap<Long, byte[]> now = new TreeMap<>();
        for (Used sector : missing) {
            before.computeIfAbsent(sector.file(), written::bytes);
            now.put(sector.file(), without(now.getOrDefault(sector.file(), before.get(sector.file())),
                    List.of(sector.sector())));
        }
        if (changed != null) {
            before.computeIfAbsent(changed.file(), written::bytes);
            now.computeIfAbsent(changed.file(), file -> before.get(file).clone())[changed.sector() * SECTOR + bit / 8]
                    ^= (byte) (1 << bit % 8);
        }
        now.forEach((file, bytes) -> written.fixture().model().put(written.path(file), bytes));
        LogReport report = written.fixture().report();
        before.forEach((file, bytes) -> written.fixture().model().put(written.path(file), bytes));
        return report;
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

    /** Three files of three pages each, with one group in each: the smallest log that has every kind of page. */
    private static Written writeSmall() throws IOException {
        LogFixture fixture = LogFixture.inMemory(new LogSettings(3 * PAGE, 3 * PAGE, 1_000_000_000L, 1L << 30, 0,
                60_000_000_000L, java.util.Set.of()));
        List<LogEntry> entries = new ArrayList<>();
        try (ShardLog log = fixture.start()) {
            for (int i = 1; i <= 3; i++) {
                List<LogEntry> more = LogFixture.entries(2, 200 * i, i);
                log.append(entries.size() + 1L, more, entries.size(), true);
                entries.addAll(more);
            }
            fixture.clock().run(); // Deletes file 1, which never had an entry.
        }
        return new Written(fixture, entries);
    }

    @Test
    void everyFlippedBitAndCutIsReportedOrHarmless() throws Exception {
        // TST-005 U-7, REQ-009 AC3, AC8: each bit of each file. The files share nothing, so they run together
        assertEquals(List.of(2L, 3L, 4L), writeSmall().numbers());
        long[] seen = List.of(2L, 3L, 4L).parallelStream().map(LogScanTest::flipEachBit)
                .reduce(new long[2], (x, y) -> new long[]{x[0] + y[0], x[1] + y[1]});
        System.out.println("U-7: " + seen[0] + " flipped bits reported, " + seen[1] + " harmless");
        assertEquals(3 * 3 * PAGE * 8, seen[0] + seen[1]);
        assertEquals(0, seen[1], "each page of these files is read, so each bit is checked");
    }

    private static long[] flipEachBit(long number) {
        try {
            Written written = writeSmall();
            ModelDisk disk = written.fixture().model();
            byte[] bytes = written.bytes(number);
            long[] seen = new long[2];
            for (int bit = 0; bit < 8 * bytes.length; bit++) {
                byte[] changed = bytes.clone();
                changed[bit / 8] ^= (byte) (1 << bit % 8);
                disk.put(written.path(number), changed);
                seen[reportedOrHarmless(written, number, "bit " + bit + " of file " + number) ? 0 : 1]++;
            }
            for (int length = 0; length < bytes.length; length += SECTOR) {
                disk.put(written.path(number), java.util.Arrays.copyOf(bytes, length));
                assertTrue(reportedOrHarmless(written, number, "file " + number + " cut at " + length), "cut at " + length);
            }
            return seen;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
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
        // TST-005 U-12b, U-34: also with files left over, with an interrupted end, and with damage
        Written written = write(true);
        ModelDisk disk = written.fixture().model();
        disk.put(LogFixture.LOG.resolve("9.tmp"), new byte[100]);
        disk.put(LogFixture.LOG.resolve("notes"), new byte[10]);
        List<Path> files = disk.files();
        int steps = disk.steps().size();
        LogReport intact = new LogReport(LogReport.State.INTACT, written.entries().size(), 1, written.entries().size() - 2, null);
        ShardLog open = written.fixture().open();
        assertEquals(intact, open.report());
        assertEquals(steps, disk.steps().size());
        open.close(); // Only syncs, for the run before (DES-007, step 2).
        assertTrue(disk.steps().subList(steps, disk.steps().size()).stream()
                .allMatch(s -> s.op() == ModelDisk.Op.SYNC || s.op() == ModelDisk.Op.SYNC_DIRECTORY));

        LogFixture cut = LogFixture.inMemory();
        ShardLog log1 = cut.start();
        log1.append(1, LogFixture.entries(1, 100, 1), 0, true);
        log1.append(2, LogFixture.entries(1, 3_000, 2), 0, false);
        ModelDisk half = cut.model().afterKill();
        byte[] torn = half.content(LogFixture.LOG.resolve("2"));
        java.util.Arrays.fill(torn, 2 * PAGE + 1_024, 2 * PAGE + 4_096, (byte) 0);
        half.put(LogFixture.LOG.resolve("2"), torn);
        int before = half.steps().size();
        try (ShardLog log = cut.on(half).open()) {
            assertEquals(new LogReport(LogReport.State.INTERRUPTED, 1, 1, 0, null), log.report());
            assertEquals(before, half.steps().size());
        }
        assertEquals(-1, java.util.Arrays.mismatch(torn, half.content(LogFixture.LOG.resolve("2"))));

        steps = disk.steps().size();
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
            refused(newest, withHeader(newest, (int) number[0], number[1], number[2] == 1), usual,
                    "group header " + java.util.Arrays.toString(number));
        }
        // An entry that is larger than its group, or than any group, inside a group whose header is right.
        for (long size : new long[]{101, LogFormat.LARGEST_GROUP, Integer.MAX_VALUE, -1}) {
            byte[] changed = newest.bytes.clone();
            MemorySegment.ofArray(changed).set(RecordCodec.U32, PAGE + LogFormat.TAG + LogFormat.GROUP_HEADER, (int) size);
            refused(newest, changed, usual, "entry size " + size);
        }
    }

    @Test
    void numbersOfTheFirstPagePastTheirLimitAreRefused() throws Exception {
        // TST-005 S-1: shard, replica, file number, size, first position, term, manifest number
        Newest newest = new Newest(true);
        long usual = allocatedBy(newest, newest.bytes);
        long[][] numbers = {{16, 8}, {16, -1}, {24, 4}, {24, -1}, {32, 1}, {32, -1}, {40, 0}, {40, -1},
                {40, newest.bytes.length + PAGE}, {40, Long.MAX_VALUE}, {48, 0}, {48, -1}, {48, Long.MAX_VALUE},
                {56, -1}, {64, -1}};
        for (long[] number : numbers) {
            byte[] changed = newest.bytes.clone();
            MemorySegment page = MemorySegment.ofArray(changed).asSlice(0, PAGE);
            page.set(RecordCodec.I64, number[0], number[1]);
            page.set(RecordCodec.U32, 12, new Checksum().add(page.asSlice(0, 12)).add(page.asSlice(16)).value());
            refused(newest, changed, usual, "first page " + java.util.Arrays.toString(number));
        }
    }

    private static void refused(Newest newest, byte[] changed, long usual, String what) throws IOException {
        long taken = allocatedBy(newest, changed);
        assertEquals(LogReport.State.DAMAGED, newest.reportOf(changed).state(), what);
        assertTrue(taken < usual + 200_000, what + " took " + taken + " bytes, a whole log takes " + usual);
    }

    /** The bytes taken on the Java heap and off it, together. */
    private static long allocatedBy(Newest newest, byte[] bytes) throws IOException {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        LogFixture fixture = newest.written.fixture();
        fixture.model().put(newest.path, bytes);
        long before = threads.getCurrentThreadAllocatedBytes() + fixture.model().memoryTaken();
        fixture.report();
        long taken = threads.getCurrentThreadAllocatedBytes() + fixture.model().memoryTaken() - before;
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
