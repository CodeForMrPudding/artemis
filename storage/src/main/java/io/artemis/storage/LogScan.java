package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * Reads the log of a replica at a start and decides whether it is whole, was interrupted, or is damaged
 * (DES-005, Telling an interrupted write from damage). It changes nothing on disk.
 *
 * @param report what was found
 * @param files the files that belong to the log, in the order of their numbers; empty when it is damaged
 * @param leftovers files that belong to no log any more; empty when it is damaged
 * @param end where the last good group of the newest file ends; 0 when it is damaged
 */
record LogScan(LogReport report, List<LogFile> files, List<Path> leftovers, long end) {

    static LogScan damaged(Damaged damage) {
        return new LogScan(LogReport.damaged(damage), List.of(), List.of(), 0);
    }

    private static final int READ_AHEAD = 1 << 20;

    /**
     * What the manifest says about the log.
     *
     * @param number the number of the manifest; a log file that names a later one is left over
     * @param firstLogFile files with a lower number are left over
     * @param flushed the last position whose effect is in the segments
     */
    record Manifest(long number, long firstLogFile, long flushed) {
    }

    /**
     * @throws UnknownFormat when an intact file has a format version that is not known
     * @throws IOException when the directory or a file cannot be opened, which says nothing about damage
     */
    static LogScan of(Disk disk, Background background, Path directory, ReplicaId id, Manifest manifest,
                      LogSettings settings) throws IOException {
        try {
            return new Scanner(disk, background, directory, id, manifest, settings).scan();
        } catch (Damaged damage) {
            return damaged(damage);
        }
    }

    private static final class Scanner {

        private final Disk disk;
        private final Background background;
        private final Path directory;
        private final ReplicaId id;
        private final Manifest manifest;
        private final LogSettings settings;

        private final List<LogFile> files = new ArrayList<>();
        private final List<Path> leftovers = new ArrayList<>();
        private long lastTerm;
        private long commit;
        private long endOfGroups;

        Scanner(Disk disk, Background background, Path directory, ReplicaId id, Manifest manifest,
                LogSettings settings) {
            this.disk = disk;
            this.background = background;
            this.directory = directory;
            this.id = id;
            this.manifest = manifest;
            this.settings = settings;
        }

        LogScan scan() throws IOException {
            findFiles();
            LogFile newest = files.getLast();
            if (LogFile.firstPosition(files) > manifest.flushed() + 1) {
                throw new Damaged(LogFormat.file(directory, files.getFirst().number() - 1), 0,
                        "the file is missing, and entries from " + (manifest.flushed() + 1) + " on with it");
            }
            // The range of a file ends where a later one starts, because that one replaced the rest.
            long end = newest.first() - 1;
            long[] ends = new long[files.size()];
            for (int i = files.size() - 2; i >= 0; i--) {
                ends[i] = end;
                end = Math.min(end, files.get(i).first() - 1);
            }
            for (int i = 0; i < files.size() - 1; i++) {
                LogFile file = files.get(i);
                if (ends[i] > manifest.flushed() && file.first() <= ends[i]) {
                    readWhole(file, ends[i]);
                }
            }
            LogReport report = readNewest(newest);
            if (report.position() < manifest.flushed()) {
                throw new Damaged(newest.path(), 0, "the log ends at " + report.position()
                        + ", before the flushed position " + manifest.flushed());
            }
            return new LogScan(report, List.copyOf(files), List.copyOf(leftovers), endOfGroups);
        }

        /** Sorts the files of the directory, and checks their first and last pages. */
        private void findFiles() throws IOException {
            TreeMap<Long, Path> numbered = new TreeMap<>();
            List<String> names;
            try {
                names = disk.list(directory);
            } catch (NoSuchFileException e) {
                throw new Damaged(directory, 0, "the directory is missing", e);
            }
            for (String name : names) {
                Path path = directory.resolve(name);
                if (name.endsWith(LogFormat.UNFINISHED)) {
                    leftovers.add(path);
                } else if (LogFormat.isNumber(name)) {
                    numbered.put(Long.parseLong(name), path);
                }
            }
            leftovers.addAll(numbered.headMap(manifest.firstLogFile()).values());
            long missing = manifest.firstLogFile();
            long named = 0;
            for (var entry : numbered.tailMap(manifest.firstLogFile()).entrySet()) {
                long number = entry.getKey();
                Path path = entry.getValue();
                try (LogFileReader reader = open(path, number, LogFormat.PAGE)) {
                    LogFormat.FirstPage page = reader.firstPage();
                    if (page.manifest() > manifest.number()) {
                        leftovers.add(path);
                        continue;
                    }
                    if (!files.isEmpty() && files.getLast().number() != number - 1) {
                        throw new Damaged(LogFormat.file(directory, number - 1), 0, "the file is missing");
                    }
                    files.add(new LogFile(path, page));
                    missing = number + 1;
                    named = reader.next();
                    if (named != 0 && named != missing) {
                        throw reader.damaged(reader.end(), "the last page names file " + named);
                    }
                }
            }
            if (files.isEmpty() || named != 0) {
                throw new Damaged(LogFormat.file(directory, missing), 0, "the file is missing");
            }
        }

        private LogFileReader open(Path path, long number, int readAhead) throws IOException {
            try {
                return new LogFileReader(disk, background, path, id, number, readAhead);
            } catch (NoSuchFileException e) {
                throw new Damaged(path, 0, "the file is missing", e);
            }
        }

        /** Reads a file that is not the newest: every entry up to {@code end} must be right. */
        private void readWhole(LogFile file, long end) throws IOException {
            try (LogFileReader reader = open(file.path(), file.number(), READ_AHEAD)) {
                long position = file.first();
                long offset = LogFormat.PAGE;
                for (int group = 1; position <= end; group++) {
                    LogFormat.GroupHeader header = reader.group(offset, group, position);
                    if (header == null) {
                        throw reader.damaged(offset, "group " + group + " is missing or changed");
                    }
                    noteGroup(file, reader, group, offset, header);
                    position += header.count();
                    offset += LogFormat.upToPage((long) header.sectors() * LogFormat.SECTOR);
                }
            }
        }

        private void noteGroup(LogFile file, LogFileReader reader, int group, long offset,
                               LogFormat.GroupHeader header) {
            file.note(group, offset, header.first());
            commit = Math.max(commit, header.commit());
            if (header.count() > 0) {
                lastTerm = reader.lastTerm();
            }
        }

        /** Reads the newest file up to its last good group, and decides what the rest means. */
        private LogReport readNewest(LogFile file) throws IOException {
            try (LogFileReader reader = open(file.path(), file.number(), READ_AHEAD)) {
                lastTerm = file.termBefore();
                long position = file.first();
                long offset = LogFormat.PAGE;
                int group = 1;
                for (LogFormat.GroupHeader header = reader.group(offset, group, position); header != null;
                        header = reader.group(offset, group, position)) {
                    noteGroup(file, reader, group, offset, header);
                    position += header.count();
                    offset += LogFormat.upToPage((long) header.sectors() * LogFormat.SECTOR);
                    group++;
                }
                endOfGroups = offset;
                LogReport.State state = classifyRest(reader, offset, group, position);
                long last = position - 1;
                return new LogReport(state, last, lastTerm,
                        Math.max(Math.min(commit, last), Math.min(manifest.flushed(), last)), null);
            }
        }

        /**
         * Applies the table of DES-005 to everything after the last good group.
         *
         * @param from where the next group would start
         * @param next the number of the next group
         * @param position the position of the first entry that is not usable
         */
        private LogReport.State classifyRest(LogFileReader reader, long from, int next, long position)
                throws IOException {
            boolean onlyZeros = true;
            int group = next - 1;
            long groupStart = 0;
            long lastUsed = 0;
            LogFormat.GroupHeader nextHeader = null;
            for (long at = from; at < reader.end(); at += LogFormat.SECTOR) {
                Sector sector = new Sector(reader.sector(at));
                if (sector.isZero()) {
                    continue;
                }
                onlyZeros = false;
                long start = at - sector.number() * LogFormat.SECTOR;
                if (sector.group() == group && group >= next) {
                    if (start != groupStart) {
                        throw reader.damaged(at, "a sector has the tag of another place");
                    }
                } else {
                    // Each group before it takes a page at least, and it starts after all that was seen.
                    if (sector.group() <= group || start % LogFormat.PAGE != 0
                            || start < from + (sector.group() - next) * LogFormat.PAGE || start <= lastUsed
                            || sector.group() == next && start != from) {
                        throw reader.damaged(at, "a sector has the tag of another place");
                    }
                    group = (int) sector.group();
                    groupStart = start;
                }
                lastUsed = at;
                if (sector.number() == 0) {
                    LogFormat.GroupHeader header = reader.header(sector.bytes());
                    if (header == null) {
                        if (settings.has(Mistake.CHANGED_BYTE_IS_INTERRUPTION)) {
                            continue;
                        }
                        throw reader.damaged(at, "the header of group " + group + " does not match its checksum");
                    }
                    if (header.synced() >= position) {
                        throw reader.damaged(from, "entry " + position + " is missing, and group " + group
                                + " says it was synced");
                    }
                    if (group == next) {
                        nextHeader = header;
                    }
                }
            }
            if (onlyZeros) {
                return LogReport.State.INTACT;
            }
            if (nextHeader == null || settings.has(Mistake.CHANGED_BYTE_IS_INTERRUPTION)) {
                return LogReport.State.INTERRUPTED; // The first sector of the next group is all zeros.
            }
            if (nextHeader.isPlausible()
                    && from + (long) nextHeader.sectors() * LogFormat.SECTOR <= reader.end()) {
                for (int i = 1; i < nextHeader.sectors(); i++) {
                    if (LogFormat.isZero(reader.sector(from + (long) i * LogFormat.SECTOR))) {
                        return LogReport.State.INTERRUPTED;
                    }
                }
            }
            throw reader.damaged(from, "group " + next + " has all its sectors, and does not match its checksums");
        }
    }

    /** One sector with the parts of its tag. */
    private record Sector(MemorySegment bytes) {

        boolean isZero() {
            return LogFormat.isZero(bytes);
        }

        long group() {
            return Integer.toUnsignedLong(bytes.get(RecordCodec.U32, 0));
        }

        long number() {
            return Integer.toUnsignedLong(bytes.get(RecordCodec.U32, 4));
        }
    }
}
