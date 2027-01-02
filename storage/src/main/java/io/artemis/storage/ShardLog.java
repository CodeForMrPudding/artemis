package io.artemis.storage;

import io.artemis.observability.RareLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * The log of one shard replica: both its Raft log and its write-ahead log (ADR-016, DES-005 The log).
 *
 * <p>Entries have positions from 1. {@link #append} writes a group of them, and {@link #sync} makes
 * everything written before it survive a power loss. A log is opened with {@link #open}, and the first
 * append needs {@link #startFileAt} before it, so each start writes to a new file.
 *
 * <p>A write or sync that fails ends the use of the log: every later call throws {@link LogFailed}. A plain
 * {@link IOException} is different: a file could not be opened, or a file that nothing depends on yet could
 * not be made. Nothing was written to the log then, and the caller may try again. A call after
 * {@link #close}, a wrong position or a group that is too large is an error in Artemis and throws an
 * unchecked exception.
 *
 * <p>All operations may be called from any thread. Reads take no lock that is held across I/O. Four locks
 * are, each for one reason, and always taken in this order. A fifth, {@code stateFile}, belongs to the file
 * {@code state} alone: one thread replaces or checks it, which may take long. It is taken before {@code syncing}.
 * <ul>
 *   <li>{@code writing}: groups follow each other in the file, so one is written at a time;
 *   <li>{@code syncing}: one sync serves every caller that waits for it, and no file is closed under it;
 *   <li>{@code preparing}: a new file is filled by one thread, and a writer that needs it waits;
 *   <li>{@code deleting}: files go one after the other, and none goes after the log was closed.
 * </ul>
 */
public final class ShardLog implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ShardLog.class);

    /** The most bytes one {@link #append} may write, counted on disk with headers and tags. */
    public static final int LARGEST_APPEND = LogFormat.LARGEST_GROUP;

    /** The largest content of {@code state} (DES-005, Operations). */
    static final VersionedFile.Kind STATE = new VersionedFile.Kind(0x54415453_4D545241L, 1, 64L << 20);

    static final String LOG_DIRECTORY = "log";
    static final String STATE_FILE = "state";

    private static final long NONE = Long.MIN_VALUE;
    private static final int READ_AHEAD = 64 << 10;
    /** Each request may meet the same damage again. */
    private static final Duration DAMAGE_LINES = Duration.ofMinutes(1);

    /** The last position written, and the open file it was written to; null until the first append. */
    private record Written(long position, Disk.File file) {
    }

    /** A file filled with zeros and synced, that has no name yet. */
    private record Unfinished(long number, long size, Path path, Disk.File file) {
    }

    private final LogShared shared;
    private final Disk disk;
    private final Background background;
    private final LogSettings settings;
    private final Path replica;
    private final Path directory;
    private final ReplicaId id;
    private final boolean mayFillDisk;
    private final LongSupplier manifestNumber;
    private final LogReport report;
    private final LogTail lastEntries;

    private final ReentrantLock writing = new ReentrantLock();
    private final ReentrantLock syncing = new ReentrantLock();
    private final ReentrantLock preparing = new ReentrantLock();
    private final ReentrantLock deleting = new ReentrantLock();
    /** Held while the file {@code state} is replaced or checked. Taken before {@code syncing}, which no check takes. */
    private final ReentrantLock stateFile = new ReentrantLock();

    // Guarded by `writing`.
    private List<Path> leftovers;
    private boolean started;
    private boolean newFileNeeded = true;
    private long offset;
    private int group;
    private long lastTerm;
    private long commit;
    private long lastAppend;

    /**
     * Whether a file may have been deleted without a sync of the directory after it. True at first, because
     * the run before may have ended between the two. Guarded by `deleting`.
     */
    private boolean deletionUnsynced = true;

    // Guarded by `syncing`.
    private volatile boolean wholeLogUnsynced = true;

    // Guarded by `preparing`.
    private Unfinished unfinished;
    private long nextNumber;
    private long nextSize;

    /** Guards the next four fields; nothing else happens under it. */
    private final Object times = new Object();
    private volatile Written written;
    /** When the oldest write was made that no sync has begun to cover, or NONE. */
    private long waitingSince = NONE;
    /** The same for the writes that the running sync covers. */
    private long syncingSince = NONE;
    private long lastSyncStart = NONE;

    private final Object filesChange = new Object();
    private volatile List<LogFile> files;
    private volatile long durable;
    /** Counts the cuts, so a reader notices one that happened while it read. Changes under `writing`. */
    private volatile int cuts;
    private final AtomicLong flushed;
    private final AtomicLong notNeededBefore = new AtomicLong();
    private volatile Throwable failure;
    /** Whether {@code replication} was told of the failure. */
    private final AtomicBoolean told = new AtomicBoolean();
    /** The first damage that was met, and whether {@code replication} was told of it. */
    private final AtomicReference<Damaged> damage = new AtomicReference<>();
    private final AtomicBoolean toldOfDamage = new AtomicBoolean();
    private final RareLog damageLines;
    private volatile boolean closed;
    /** Whether another log took its place, see {@link #replaceBy}. Set under all four locks. */
    private boolean replaced;
    private final AtomicBoolean syncPlanned = new AtomicBoolean();
    private final AtomicBoolean closingPlanned = new AtomicBoolean();
    private final AtomicBoolean deletePlanned = new AtomicBoolean();

    private ShardLog(LogShared shared, Path replica, ReplicaId id, LogScan scan, LogScan.Manifest manifest,
                     LongSupplier manifestNumber, boolean mayFillDisk) {
        this.shared = shared;
        this.disk = shared.disk();
        this.background = shared.background();
        this.settings = shared.settings();
        this.replica = replica;
        this.directory = replica.resolve(LOG_DIRECTORY);
        this.id = id;
        this.mayFillDisk = mayFillDisk;
        this.manifestNumber = manifestNumber;
        this.report = scan.report();
        this.lastEntries = new LogTail(shared.memory(), settings.tailBytes());
        this.leftovers = scan.leftovers();
        this.files = scan.files();
        this.offset = scan.end(); // Nothing is written there: the next entries go to a new file.
        this.lastTerm = report.term();
        this.commit = report.commit();
        this.written = new Written(report.position(), null);
        this.flushed = new AtomicLong(manifest.flushed());
        this.nextNumber = files.isEmpty() ? 0 : files.getLast().number() + 1;
        this.nextSize = settings.smallestFile();
        this.damageLines = RareLog.every(DAMAGE_LINES, background::nanoTime);
    }

    // ---- Making and opening ----

    /**
     * Writes the first file of an empty log, in a directory that has none. The caller syncs what lies above.
     *
     * @param number the number of the file
     * @param first the position of the entry that will come first
     * @param termBefore the term of the entry before it, 0 when there is none
     * @param manifest the number of the manifest the file belongs to
     */
    static void create(LogShared shared, Path replica, ReplicaId id, long number, long first, long termBefore,
                       long manifest) throws IOException {
        Path directory = replica.resolve(LOG_DIRECTORY);
        if (!shared.disk().exists(directory)) {
            shared.disk().createDirectory(directory);
        }
        long size = shared.settings().smallestFile();
        Unfinished made = makeFile(shared, directory, number, size);
        try (Disk.File file = made.file()) {
            nameFile(shared, directory, made, new LogFormat.FirstPage(id, number, size, first, termBefore, manifest));
        }
    }

    /**
     * Reads the log of a replica and reports whether it is whole. Nothing on disk changes. A damaged log can
     * only be closed, and its {@code state} read and written.
     *
     * @param replica the directory of the replica
     * @param manifest what the manifest on disk says about the log
     * @param manifestNumber the number of the current manifest, for the files made later
     * @param mayFillDisk whether this log may use the last part of the disk, as the cluster records do
     * @throws UnknownFormat when an intact file has a format version that is not known
     */
    static ShardLog open(LogShared shared, Path replica, ReplicaId id, LogScan.Manifest manifest,
                         LongSupplier manifestNumber, boolean mayFillDisk) throws IOException {
        LogScan scan = LogScan.of(shared.disk(), shared.background(), replica.resolve(LOG_DIRECTORY), id, manifest,
                shared.settings());
        return new ShardLog(shared, replica, id, scan, manifest, manifestNumber, mayFillDisk);
    }

    /** The log of a replica whose manifest is damaged. Only its {@code state} can be used. */
    static ShardLog unusable(LogShared shared, Path replica, ReplicaId id, Damaged damage) {
        LogScan scan = LogScan.damaged(damage);
        return new ShardLog(shared, replica, id, scan, new LogScan.Manifest(0, 0, 0), () -> 0, false);
    }

    /** What the logs of the node share. */
    LogShared shared() {
        return shared;
    }

    ReplicaId id() {
        return id;
    }

    /** What {@link #open} found. */
    LogReport report() {
        return report;
    }

    /** Deletes the files that belong to no log any more. The first append does it too. */
    void deleteLeftovers() throws IOException {
        writing.lock();
        try {
            checkUsable();
            deleteLeftoversHeld();
        } finally {
            writing.unlock();
        }
    }

    /**
     * The directory is synced, so that a later manifest cannot bring an old file back to life. Only files of
     * a later manifest must be gone before the log goes on. Another one that cannot be deleted is tried again
     * with the next new file, and at the next start.
     */
    private void deleteLeftoversHeld() throws IOException {
        if (leftovers.isEmpty()) {
            return;
        }
        syncFirst();
        List<Path> stay = new ArrayList<>();
        preparing.lock(); // The next file may be prepared under the name of a leftover, and then it is none.
        try {
            for (Path path : leftovers) {
                if (unfinished != null && path.equals(unfinished.path())) {
                    continue;
                }
                try {
                    if (disk.exists(path)) {
                        disk.delete(path);
                    }
                } catch (IOException e) {
                    if (LogFormat.isNumber(path.getFileName().toString())
                            && Long.parseLong(path.getFileName().toString()) > files.getFirst().number()) {
                        throw e;
                    }
                    stay.add(path);
                }
            }
        } finally {
            preparing.unlock();
        }
        try {
            disk.syncDirectory(directory);
            leftovers = List.copyOf(stay);
        } catch (NotOpened e) {
            throw e; // The next try finds nothing to delete, and syncs.
        } catch (IOException | RuntimeException e) {
            throw fail(e);
        }
    }

    // ---- Writing ----

    /**
     * Writes these entries as one group.
     *
     * <p>When it returns, the entries survive the end of the process. They survive a power loss once
     * {@link #sync} returned their position, or at once with {@code syncNow}. Under an interval policy it
     * waits while an earlier write has waited for its sync longer than the interval.
     *
     * @param first the position of the first entry, one more than the last one of the log
     * @param commitPosition the last position known to be committed, which the group records
     * @param syncNow whether the entries must survive a power loss before this returns
     * @return the position of the last entry
     * @throws DiskFull when the disk has too little free space; nothing was written
     * @throws LogFailed when a write or a sync failed, now or earlier
     * @throws IOException when a file could not be opened or made; nothing was written, and the same call
     *     may be tried again
     * @throws IllegalArgumentException when the list is empty, the entries take more than
     *     {@link #LARGEST_APPEND}, or {@code first} is not the next position
     * @throws IllegalStateException when the log is closed, or {@link #startFileAt} was not called yet
     */
    public long append(long first, List<LogEntry> entries, long commitPosition, boolean syncNow)
            throws IOException {
        long size = LogFormat.sizeOf(entries);
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("a group has 0 entries, min is 1");
        }
        if (LogFormat.bytesOnDisk(size) > LARGEST_APPEND) {
            throw new IllegalArgumentException("a group takes " + LogFormat.bytesOnDisk(size) + " bytes, max is "
                    + LARGEST_APPEND);
        }
        if (commitPosition < 0) {
            throw new IllegalArgumentException("commit position is " + commitPosition + ", must be 0 or more");
        }
        long last;
        writing.lock();
        try {
            checkUsable();
            if (!started) {
                throw new IllegalStateException("the log was opened, and startFileAt was not called");
            }
            if (first != written.position() + 1) {
                throw new IllegalArgumentException("first position is " + first + ", must be "
                        + (written.position() + 1));
            }
            if (!mayFillDisk && shared.isFull().getAsBoolean()) {
                throw new DiskFull("the disk of " + directory + " is full");
            }
            commit = Math.max(commit, commitPosition);
            writeGroup(LogFormat.TYPE_ENTRIES, entries);
            last = written.position();
            lastAppend = background.nanoTime();
        } finally {
            writing.unlock();
        }
        // Only the first sync of a log opens files, and the first append made it with its new file.
        if (syncNow) {
            sync();
        } else if (!shared.policy().isPerWrite()) {
            planSync();
            if (oldestUnsyncedAge() > shared.policy().interval().toNanos()) {
                sync();
            }
        }
        if (closingPlanned.compareAndSet(false, true)) {
            background.schedule(this::closeWhenIdle, settings.closingNanos());
        }
        return last;
    }

    /** Writes one group at the end of the log, in a new file when it does not fit. Needs {@code writing}. */
    private void writeGroup(int type, List<LogEntry> entries) throws IOException {
        long size = LogFormat.sizeOf(entries);
        long onDisk = LogFormat.upToPage(LogFormat.bytesOnDisk(size));
        if (newFileNeeded || offset + onDisk > files.getLast().size() - LogFormat.PAGE) {
            startFile(onDisk);
        }
        LogFile file = files.getLast();
        Written before = written;
        long first = before.position() + 1;
        long last = before.position() + entries.size();
        try (GroupMemory.Lease memory = shared.memory().groups().take(size)) {
            LogFormat.GroupHeader header = new LogFormat.GroupHeader(type, entries.size(), first, durable, commit,
                    Math.toIntExact(size));
            before.file().write(LogFormat.encodeGroup(memory, id, file.number(), group, header, entries), offset);
            for (int i = 0; i < entries.size(); i++) {
                lastEntries.add(first + i, entries.get(i));
            }
        } catch (IOException | RuntimeException e) {
            throw fail(e);
        } catch (Error e) {
            fail(e);
            throw e;
        }
        file.note(group, offset, first);
        group++;
        offset += onDisk;
        if (!entries.isEmpty()) {
            lastTerm = entries.getLast().term();
        }
        synchronized (times) {
            written = new Written(last, before.file());
            if (waitingSince == NONE) {
                waitingSince = background.nanoTime();
            }
        }
        if (offset > file.size() / 2) {
            background.execute(this::prepareNext);
        }
    }

    /**
     * Makes a new file the end of the log (DES-005, A new file). When it returns, the file survives a power
     * loss, and the file before it names it. Needs {@code writing}.
     */
    private void startFile(long groupBytes) throws IOException {
        deleteLeftoversHeld();
        Unfinished next = prepared(groupBytes);
        syncing.lock();
        try {
            checkUsable();
            syncHeld();
            LogFile old = files.getLast();
            boolean isOpen = written.file() != null;
            Disk.File oldFile = isOpen ? written.file() : disk.openToWrite(old.path());
            // Up to here nothing changed, and the prepared file waits for the next try. From here on, an error
            // leaves a disk whose state is unknown.
            try {
                usePrepared(next);
                changeTo(next, old, oldFile);
            } catch (IOException | RuntimeException e) {
                closeAfter(e, next.file());
                if (!isOpen) {
                    closeAfter(e, oldFile);
                }
                throw fail(e);
            } catch (Error e) {
                fail(e);
                throw e;
            }
        } finally {
            syncing.unlock();
        }
        deleteSoon();
    }

    private void changeTo(Unfinished next, LogFile old, Disk.File oldFile) throws IOException {
        LogFormat.FirstPage page = new LogFormat.FirstPage(id, next.number(), next.size(), written.position() + 1,
                lastTerm, manifestNumber.getAsLong());
        LogFile named = nameFile(shared, directory, next, page);
        synchronized (filesChange) {
            List<LogFile> more = new ArrayList<>(files);
            more.add(named);
            files = List.copyOf(more);
        }
        try (Arena arena = Arena.ofConfined()) {
            oldFile.write(LogFormat.encodeLastPage(arena, id, old.number(), next.number()),
                    old.size() - LogFormat.PAGE);
        }
        if (!settings.has(Mistake.LAST_PAGE_NOT_SYNCED)) {
            oldFile.sync();
        }
        synchronized (times) {
            written = new Written(written.position(), next.file());
        }
        oldFile.close();
        offset = LogFormat.PAGE;
        group = 1;
        newFileNeeded = false;
    }

    private static void closeAfter(Exception cause, Disk.File file) {
        try {
            file.close();
        } catch (IOException e) {
            cause.addSuppressed(e);
        }
    }

    /**
     * Cuts the log: the entry at {@code position} and all after it are dropped, and the next append writes
     * there, in a new file. On disk the cut takes effect with that file, so a crash leaves the log either
     * uncut or cut. At a start it is called with the position after the last usable entry.
     *
     * @throws IllegalArgumentException when the position is after the next one, before the first one kept, or
     *     of an entry that the log records as committed
     * @throws Damaged when the entry before the position cannot be read; the log is not cut
     * @throws NoLongerKept when the file of the position was deleted during the call; the log is not cut
     * @throws IOException when a file could not be opened; the log is not cut
     */
    public void startFileAt(long position) throws IOException {
        writing.lock();
        try {
            checkUsable();
            long next = written.position() + 1;
            long firstKept = LogFile.firstPosition(files);
            if (position > next || position < firstKept) {
                throw new IllegalArgumentException("position is " + position + ", must be " + firstKept + " to " + next);
            }
            if (position < next && position <= commit) {
                throw new IllegalArgumentException("position is " + position + ", and entries up to " + commit
                        + " are committed");
            }
            long term;
            try {
                term = position == next ? lastTerm : termBefore(position);
            } catch (Damaged e) {
                damageFound(e);
                throw e;
            }
            syncing.lock();
            try {
                lastEntries.cutFrom(position);
                synchronized (times) {
                    written = new Written(position - 1, written.file());
                }
                cuts++; // After the new end, so a reader that sees this count also sees that end.
                durable = Math.min(durable, position - 1);
                synchronized (times) {
                    if (durable == position - 1) {
                        waitingSince = NONE; // What waited for a sync was cut off.
                    }
                }
            } finally {
                syncing.unlock();
            }
            lastTerm = term;
            newFileNeeded = true;
            started = true;
        } finally {
            writing.unlock();
        }
    }

    private long termBefore(long position) throws IOException {
        List<LogFile> now = files; // Read once: a deletion may shorten the list at any time.
        int index = fileOf(now, position);
        if (index < 0) {
            throw new NoLongerKept(position, LogFile.firstPosition(now));
        }
        LogFile file = now.get(index);
        if (file.first() == position) {
            return file.termBefore();
        }
        return readEntries(position - 1, position - 1, 1).getFirst().term();
    }

    /**
     * Starts again with the smallest file, so that the large one can be deleted once its entries are flushed.
     * The store calls it at the first flush after 10 minutes without a full memtable.
     */
    void startSmallFile() throws IOException {
        writing.lock();
        try {
            checkUsable();
            preparing.lock();
            try {
                nextSize = settings.smallestFile();
            } finally {
                preparing.unlock();
            }
            if (started && !newFileNeeded && files.getLast().size() > settings.smallestFile()) {
                startFile(0);
            }
        } finally {
            writing.unlock();
        }
    }

    // ---- New files ----

    private void prepareNext() {
        preparing.lock();
        try {
            if (!closed && failure == null && unfinished == null) {
                unfinished = makeFile(shared, directory, nextNumber, nextSize);
            }
        } catch (IOException e) {
            // Nothing depends on the file yet. The writer makes it when it needs it, and reports a failure then.
        } finally {
            preparing.unlock();
        }
    }

    /**
     * The prepared file, or one made now when there is none of the right size. It stays prepared until
     * {@link #usePrepared}, so an error before that loses nothing.
     */
    private Unfinished prepared(long groupBytes) throws IOException {
        preparing.lock();
        try {
            long size = nextSize;
            while (size < 2 * groupBytes) {
                size *= 2;
            }
            if (unfinished != null && unfinished.size() != size) {
                Unfinished wrong = unfinished;
                unfinished = null;
                wrong.file().close();
            }
            if (unfinished == null) {
                unfinished = makeFile(shared, directory, nextNumber, size);
            }
            return unfinished;
        } finally {
            preparing.unlock();
        }
    }

    private void usePrepared(Unfinished next) {
        preparing.lock();
        try {
            unfinished = null;
            nextNumber++;
            nextSize = Math.min(settings.largestFile(), 2 * next.size());
        } finally {
            preparing.unlock();
        }
    }

    /** Makes a file of zeros and syncs it. When that fails, it deletes what is there. */
    private static Unfinished makeFile(LogShared shared, Path directory, long number, long size) throws IOException {
        Disk disk = shared.disk();
        Path path = LogFormat.unfinished(directory, number);
        if (disk.exists(path)) {
            disk.delete(path);
        }
        if (disk.freeBytes(directory) < size) {
            throw new DiskFull("the disk of " + directory + " has no room for a log file of " + size + " bytes");
        }
        Disk.File file = disk.create(path);
        try {
            MemorySegment zeros = LogFormat.zeros();
            for (long at = 0; at < size; at += zeros.byteSize()) {
                file.write(zeros.asSlice(0, Math.min(zeros.byteSize(), size - at)), at);
            }
            if (!shared.settings().has(Mistake.RENAME_BEFORE_SYNC)) {
                file.sync();
            }
            return new Unfinished(number, size, path, file);
        } catch (IOException | RuntimeException e) {
            try {
                file.close();
                disk.delete(path);
                if (disk.freeBytes(directory) < size) {
                    throw new DiskFull("the disk of " + directory + " became full");
                }
            } catch (DiskFull full) {
                full.addSuppressed(e);
                throw full;
            } catch (IOException second) {
                e.addSuppressed(second);
            }
            throw e;
        }
    }

    /** Writes the first page, syncs it, and gives the file its name for good. */
    private static LogFile nameFile(LogShared shared, Path directory, Unfinished made, LogFormat.FirstPage page)
            throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            made.file().write(LogFormat.encodeFirstPage(arena, page), 0);
        }
        LogSettings settings = shared.settings();
        Path path = LogFormat.file(directory, page.number());
        if (settings.has(Mistake.RENAME_BEFORE_SYNC)) {
            shared.disk().rename(made.path(), path);
            made.file().sync();
        } else {
            made.file().sync();
            shared.disk().rename(made.path(), path);
        }
        if (!settings.has(Mistake.NO_DIRECTORY_SYNC)) {
            shared.disk().syncDirectory(directory);
        }
        return new LogFile(path, page);
    }

    // ---- Syncing ----

    /**
     * Makes every entry written before the call survive a power loss. Callers that wait together share one
     * sync. The first call after {@link #open} syncs every file and the names of the replica, because the run
     * before may not have.
     *
     * @return the position up to which the log is durable
     * @throws LogFailed when a write or a sync failed, now or earlier. A failed sync is never tried again,
     *     because the operating system may have dropped the data
     * @throws IOException when a file could not be opened, which only the first sync after a start does;
     *     the same call may be tried again
     */
    public long sync() throws IOException {
        checkUsable();
        long wanted = written.position();
        syncing.lock();
        try {
            checkUsable();
            if (wholeLogUnsynced || durable < Math.min(wanted, written.position())) {
                syncHeld();
            }
            return durable;
        } finally {
            syncing.unlock();
        }
    }

    /**
     * Syncs what the run before may have left unsynced, unless it was done. Before that, nothing may be deleted:
     * a power loss could still bring back an older manifest, which names other files.
     */
    void syncFirst() throws IOException {
        syncing.lock();
        try {
            if (wholeLogUnsynced) {
                checkUsable();
                syncHeld();
            }
        } finally {
            syncing.unlock();
        }
    }

    /** Syncs everything written so far. Needs {@code syncing}. */
    private void syncHeld() throws IOException {
        if (wholeLogUnsynced) {
            syncWholeLog();
        }
        Written covered;
        long start = background.nanoTime();
        synchronized (times) {
            covered = written;
            syncingSince = waitingSince;
            waitingSince = NONE;
            lastSyncStart = start;
        }
        try {
            if (covered.file() != null) {
                covered.file().sync();
            }
        } catch (IOException | RuntimeException e) {
            throw fail(e);
        } catch (Error e) {
            fail(e);
            throw e;
        }
        durable = covered.position();
        synchronized (times) {
            syncingSince = NONE;
        }
        shared.syncTimes().accept(background.nanoTime() - start);
    }

    /**
     * Syncs what the run before may have left unsynced. Nothing was written in this run yet. The process may have
     * been killed just after it renamed a manifest, or the directory of a new replica. Both are there now, but a
     * power loss could still take them away, with everything that this run confirms.
     */
    private void syncWholeLog() throws IOException {
        for (LogFile file : files) {
            Disk.File open;
            try {
                open = disk.openToWrite(file.path());
            } catch (NoSuchFileException e) {
                if (!files.contains(file)) {
                    continue; // It was deleted meanwhile, because the segments have its entries.
                }
                throw fail(e);
            }
            try (open) {
                open.sync();
            } catch (IOException | RuntimeException e) {
                throw fail(e);
            }
        }
        try {
            disk.syncDirectory(directory);
            disk.syncDirectory(replica);
            disk.syncDirectory(replica.getParent()); // `Storage` syncs the ones above when it opens.
        } catch (NotOpened e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw fail(e);
        }
        wholeLogUnsynced = false;
        deleteSoon(); // What was asked for before this sync had to wait for it.
    }

    /** How long the oldest write has waited that is not synced, in nanoseconds; 0 when all are. */
    private long oldestUnsyncedAge() {
        synchronized (times) {
            long oldest = syncingSince != NONE ? syncingSince : waitingSince;
            return oldest == NONE ? 0 : background.nanoTime() - oldest;
        }
    }

    /** Plans the next sync in the background, half an interval after the last one began. */
    private void planSync() {
        if (syncPlanned.compareAndSet(false, true)) {
            long delay;
            synchronized (times) {
                delay = lastSyncStart == NONE ? 0
                        : lastSyncStart + shared.policy().interval().toNanos() / 2 - background.nanoTime();
            }
            background.schedule(this::syncInBackground, Math.max(0, delay));
        }
    }

    private void syncInBackground() {
        syncPlanned.set(false);
        try {
            if (!closed && oldestUnsynced()) {
                sync();
            }
            if (!closed && oldestUnsynced()) {
                planSync();
            }
        } catch (IOException | IllegalStateException e) {
            // Kept in `failure`, so the next call reports it; or the log was closed meanwhile, which syncs it.
        }
    }

    private boolean oldestUnsynced() {
        synchronized (times) {
            return waitingSince != NONE;
        }
    }

    /** Writes a closing group once nothing was appended for a while, and otherwise looks again later. */
    private void closeWhenIdle() {
        writing.lock();
        try {
            if (closed || failure != null || newFileNeeded) {
                closingPlanned.set(false);
                return;
            }
            long left = lastAppend + settings.closingNanos() - background.nanoTime();
            if (left > 0) {
                background.schedule(this::closeWhenIdle, left);
                return;
            }
            closingPlanned.set(false);
            sync(); // The closing group names what is synced, so this comes first.
            writeGroup(LogFormat.TYPE_CLOSING, List.of());
            syncing.lock();
            try {
                checkUsable();
                syncHeld();
            } finally {
                syncing.unlock();
            }
        } catch (LogFailed e) {
            // Kept in `failure`: the next call reports it.
        } catch (IOException e) {
            // The group only helps to tell damage from an interruption. Without it the log stays correct.
        } finally {
            writing.unlock();
        }
    }

    // ---- Reading ----

    /**
     * Copies of the entries from {@code first} on, as many as {@code maxBytes} of their bytes allow and at
     * least one. Empty when {@code first} is the next position, or when the log was cut before it during the
     * call. The caller derives each position from its place in the list.
     *
     * @throws NoLongerKept when the file of the first entry was deleted
     * @throws Damaged when an entry on disk is not what was written
     * @throws IllegalArgumentException when {@code first} is after the next position, or a number is below 1
     */
    public List<LogEntry> read(long first, long maxBytes) throws IOException {
        checkUsable();
        long next = written.position() + 1;
        if (first < 1 || first > next) {
            throw new IllegalArgumentException("first position is " + first + ", must be 1 to " + next);
        }
        if (maxBytes < 1) {
            throw new IllegalArgumentException("largest number of bytes is " + maxBytes + ", min is 1");
        }
        while (true) {
            int before = cuts;
            long last = written.position();
            if (first > last) {
                return List.of();
            }
            List<LogEntry> inMemory = lastEntries.read(first, last, maxBytes);
            // A cut during the read could mix entries from before and after it, or show a part of a group that
            // is written there now, so the read starts again.
            if (inMemory != null) {
                if (cuts != before) {
                    continue;
                }
                shared.hits().increment();
                return inMemory;
            }
            shared.misses().increment();
            try {
                List<LogEntry> entries = readEntries(first, last, maxBytes);
                if (cuts == before) {
                    return entries;
                }
            } catch (Damaged | NoLongerKept e) {
                if (cuts == before) {
                    if (e instanceof Damaged damaged) {
                        damageFound(damaged);
                    }
                    throw e;
                }
            }
        }
    }

    private List<LogEntry> readEntries(long first, long last, long maxBytes) throws IOException {
        List<LogEntry> result = new ArrayList<>();
        long room = maxBytes;
        while (room > 0 && first + result.size() <= last) {
            long position = first + result.size();
            List<LogFile> now = files;
            int index = fileOf(now, position);
            if (index < 0) {
                if (result.isEmpty()) {
                    throw new NoLongerKept(position, LogFile.firstPosition(now));
                }
                return result;
            }
            LogFile file = now.get(index);
            long end = Math.min(last, endOf(now, index));
            try (LogFileReader reader = new LogFileReader(disk, background, file.path(), id, file.number(),
                    READ_AHEAD)) {
                room = readFile(reader, file, first, end, room, result);
            } catch (NoSuchFileException e) {
                if (files == now) {
                    throw new Damaged(file.path(), 0, "the file is missing", e);
                }
                // It was deleted since the list was read. The new list says what is still kept.
            }
        }
        return result;
    }

    private static long readFile(LogFileReader reader, LogFile file, long first, long end, long room,
                                 List<LogEntry> result) throws IOException {
        LogFile.Place place = file.placeBefore(first + result.size());
        long next = place.position();
        long at = place.offset();
        for (int number = place.group(); room > 0 && next <= end; number++) {
            LogFormat.GroupHeader header = reader.group(at, number, next);
            if (header == null) {
                throw reader.damaged(at, "group " + number + " is missing or changed");
            }
            next += header.count();
            at += LogFormat.upToPage((long) header.sectors() * LogFormat.SECTOR);
            if (next > first + result.size()) {
                room = reader.copyEntries(header, first + result.size(), end, room, result);
            }
        }
        return room;
    }

    /** The newest file that starts at or before the position, or -1. */
    private static int fileOf(List<LogFile> files, long position) {
        for (int i = files.size() - 1; i >= 0; i--) {
            if (files.get(i).first() <= position) {
                return i;
            }
        }
        return -1;
    }

    /** The last position that is read from this file: a later file replaced the rest. */
    private static long endOf(List<LogFile> files, int index) {
        long end = Long.MAX_VALUE;
        for (int i = index + 1; i < files.size(); i++) {
            end = Math.min(end, files.get(i).first() - 1);
        }
        return end;
    }

    // ---- Checking in the background ----

    /** The bytes that the log files take on disk, without the empty file that is made ready for later entries. */
    long diskBytes() {
        return files.stream().mapToLong(LogFile::size).sum();
    }

    /**
     * Reads the file {@code state} again and checks it. It waits for a write of that file, and a write waits for it:
     * on Windows a file that is open could not be replaced. Appends and syncs go on.
     *
     * @return the bytes it read
     */
    long checkState() throws IOException {
        stateFile.lock();
        try {
            return closed || failure != null ? 0 : VersionedFile.HEADER + readStateFile().length;
        } finally {
            stateFile.unlock();
        }
    }

    /** What to read to check each log file again. The newest one is checked up to the last group of this moment. */
    List<BackgroundCheck.Part> checksOfFiles() {
        writing.lock(); // Nobody is writing the last page of a file before the newest then.
        try {
            List<LogFile> now = files;
            List<BackgroundCheck.Part> checks = new ArrayList<>();
            for (LogFile file : now) {
                checks.add(file == now.getLast() ? new CheckOfFile(file, written.position(), offset)
                        : new CheckOfFile(file, Long.MAX_VALUE, 0));
            }
            return checks;
        } finally {
            writing.unlock();
        }
    }

    /**
     * Reads one log file again, group after group. What a cut left behind its last entry is not looked at, and
     * neither is a closing group at the end of an older file: a start reads older files up to their last entry only.
     */
    private final class CheckOfFile implements BackgroundCheck.Part {

        private final LogFile file;
        /** The last position to check, or the largest number for a file that is full. */
        private final long last;
        /** Where the groups of the newest file end. */
        private final long endOfGroups;
        private int group;
        private long at;
        private long position;
        private boolean done;

        CheckOfFile(LogFile file, long last, long endOfGroups) {
            this.file = file;
            this.last = last;
            this.endOfGroups = endOfGroups;
            this.position = file.first();
        }

        @Override
        public long readMore(int bytes) throws IOException {
            List<LogFile> now = files;
            int index = now.indexOf(file);
            if (done || index < 0 || closed || failure != null) {
                return 0; // It is through, or the file was deleted.
            }
            long read = 0;
            try (LogFileReader reader = new LogFileReader(disk, background, file.path(), id, file.number(), bytes)) {
                if (group == 0) {
                    reader.firstPage();
                    group = 1;
                    at = LogFormat.PAGE;
                    read = LogFormat.PAGE;
                }
                long end = Math.min(last, endOf(now, index));
                // After the last entry there may be a closing group, unless the log was cut before it.
                while (read < bytes && (position <= end || end == last && at < endOfGroups)) {
                    LogFormat.GroupHeader header = reader.group(at, group, position);
                    if (header == null) {
                        throw reader.damaged(at, "group " + group + " is missing or changed");
                    }
                    long size = LogFormat.upToPage((long) header.sectors() * LogFormat.SECTOR);
                    position += header.count();
                    at += size;
                    read += size;
                    group++;
                }
                if (position > end && (end != last || at >= endOfGroups)) {
                    done = true;
                    if (last == Long.MAX_VALUE) {
                        reader.next();
                    }
                }
                return reader.bytesRead();
            } catch (Damaged | NoSuchFileException e) {
                if (!files.contains(file)) {
                    return 0;
                }
                Damaged found = e instanceof Damaged damaged ? damaged
                        : new Damaged(file.path(), 0, "the file is missing", e);
                damageFound(found);
                throw found;
            }
        }
    }

    // ---- Keeping ----

    /**
     * Says that no entry before this position is needed by {@code replication}. Files go once the segments
     * have their entries too (ADR-016).
     */
    public void notNeededBefore(long position) {
        notNeededBefore.accumulateAndGet(position, Math::max);
        deleteSoon();
    }

    /** Says that the segments have every entry up to this position. */
    void flushedTo(long position) {
        flushed.accumulateAndGet(position, Math::max);
        deleteSoon();
    }

    /** Nothing is deleted before the first sync, see {@link #syncFirst}. */
    private void deleteSoon() {
        if (!wholeLogUnsynced && nextToDelete() != null) {
            background.execute(this::deleteOldFiles);
        }
    }

    /**
     * Deletes files that are no longer needed, the oldest first and never the newest. The directory is synced
     * after each one: a power loss could otherwise bring an older file back without the one after it, which
     * looks like a missing file.
     */
    private void deleteOldFiles() {
        deleting.lock();
        try {
            while (!closed && failure == null) {
                if (deletionUnsynced) {
                    try {
                        disk.syncDirectory(directory);
                    } catch (NotOpened e) {
                        deleteLater();
                        return;
                    }
                    deletionUnsynced = false;
                }
                LogFile oldest = nextToDelete();
                if (oldest == null) {
                    return;
                }
                List<LogFile> before;
                synchronized (filesChange) {
                    before = files;
                    files = List.copyOf(before.subList(1, before.size()));
                }
                try {
                    disk.delete(oldest.path());
                } catch (IOException e) {
                    synchronized (filesChange) {
                        List<LogFile> again = new ArrayList<>(files);
                        again.addFirst(oldest);
                        files = List.copyOf(again);
                    }
                    deleteLater();
                    return;
                }
                deletionUnsynced = true;
            }
        } catch (IOException | RuntimeException e) {
            fail(e);
        } finally {
            deleting.unlock();
        }
    }

    private void deleteLater() {
        if (deletePlanned.compareAndSet(false, true)) {
            background.schedule(() -> {
                deletePlanned.set(false);
                deleteOldFiles();
            }, settings.deleteRetryNanos());
        }
    }

    private LogFile nextToDelete() {
        List<LogFile> now = files;
        if (closed || failure != null || now.size() < 2) {
            return null;
        }
        long end = endOf(now, 0);
        long kept = now.stream().mapToLong(LogFile::size).sum();
        boolean hasEntries = end >= now.getFirst().first(); // A cut can leave a file without any.
        boolean needed = hasEntries && end >= notNeededBefore.get() && kept <= settings.keepBytes();
        return end <= flushed.get() && !needed ? now.getFirst() : null;
    }

    // ---- Starting over ----

    /** Puts a manifest in force that names a new first log file. */
    interface Successor {

        /**
         * @param manifest the number of that manifest
         * @param logFile the number of the file, which is on disk
         * @throws VersionedFile.NameUnsure when nobody knows which manifest is on disk. Whatever else is thrown,
         *     the one before is still there
         */
        void takeOver(long manifest, long logFile) throws IOException;
    }

    /**
     * Puts an empty log that begins after {@code position} in the place of this one (DES-005, Snapshots). This
     * one need not be usable for that, or open. When it throws something other than {@link LogFailed}, nothing
     * has changed.
     *
     * <p>The new file names a manifest that does not exist yet, so it counts for nothing until the successor
     * returns. Its number and that of the manifest are above every one on disk, whatever is damaged there.
     *
     * @param term the term of the entry at {@code position}, 0 when there is none
     * @param lastManifest the highest number of a manifest that the caller knows, 0 for none
     * @throws LogFailed when nobody knows which log counts after the next start, or the new file could not be
     *     deleted after a failure. A later manifest would bring that one to life
     */
    void replaceBy(long position, long term, long lastManifest, Successor successor) throws IOException {
        writing.lock();
        syncing.lock();
        preparing.lock();
        deleting.lock();
        try {
            if (replaced) {
                throw new IllegalStateException("another log took the place of the one in " + directory);
            }
            if (unfinished != null) {
                Unfinished unneeded = unfinished;
                unfinished = null;
                unneeded.file().close();
            }
            if (!disk.exists(directory)) {
                disk.createDirectory(directory);
                disk.syncDirectory(replica);
            }
            long number = 0;
            // One more than needed: after a failed rename, a manifest one higher than known may be on disk.
            long manifest = lastManifest + 1;
            for (String name : disk.list(directory)) {
                String digits = name.endsWith(LogFormat.UNFINISHED)
                        ? name.substring(0, name.length() - LogFormat.UNFINISHED.length()) : name;
                if (LogFormat.isNumber(digits)) {
                    number = Math.max(number, Long.parseLong(digits));
                    manifest = Math.max(manifest, digits.equals(name) ? manifestNamedBy(Long.parseLong(name)) : 0);
                }
            }
            number++;
            manifest++;
            try {
                create(shared, replica, id, number, position + 1, term, manifest);
                successor.takeOver(manifest, number);
            } catch (VersionedFile.NameUnsure e) {
                throw fail(e); // Either log may count, so the files of both stay.
            } catch (IOException | RuntimeException | Error e) {
                deleteNewFile(number, e);
                throw e;
            }
            replaced = true; // From here on nothing may fail, because the new manifest counts.
            try {
                closeFiles();
                if (settings.has(Mistake.NO_MEMORY_AFTER_MANIFEST_OF_REPLACEMENT)) {
                    throw new OutOfMemoryError("for a test");
                }
            } catch (IOException | RuntimeException | Error e) {
                Leftover.leave(replica, e);
            }
        } finally {
            deleting.unlock();
            preparing.unlock();
            syncing.unlock();
            writing.unlock();
        }
    }

    /** The manifest that a log file names, or 0 when it does not say. */
    private long manifestNamedBy(long number) throws IOException {
        try (LogFileReader reader = new LogFileReader(disk, background, LogFormat.file(directory, number), id, number,
                LogFormat.PAGE)) {
            return reader.firstPage().manifest();
        } catch (Damaged | NoSuchFileException e) {
            return 0;
        }
    }

    private void deleteNewFile(long number, Throwable cause) throws LogFailed {
        try {
            for (Path path : List.of(LogFormat.unfinished(directory, number), LogFormat.file(directory, number))) {
                if (disk.exists(path)) {
                    disk.delete(path);
                }
            }
            disk.syncDirectory(directory);
        } catch (IOException | RuntimeException e) {
            e.addSuppressed(cause);
            throw fail(e);
        }
    }

    /** Ends the use of a log that was opened and not used. It writes and syncs nothing. */
    void abandon() {
        writing.lock();
        syncing.lock();
        preparing.lock();
        deleting.lock();
        try {
            closeFiles();
        } catch (IOException e) {
            LOG.warn("A file of the log in {} could not be closed.", directory, e);
        } finally {
            deleting.unlock();
            preparing.unlock();
            syncing.unlock();
            writing.unlock();
        }
    }

    // ---- State ----

    /**
     * The content of the file {@code state}, which {@code replication} reads.
     *
     * @throws Damaged when it is missing or not what was written
     */
    public byte[] readState() throws IOException {
        checkNotFailed();
        return readStateFile();
    }

    private byte[] readStateFile() throws IOException {
        try {
            return VersionedFile.read(disk, background, replica.resolve(STATE_FILE), STATE);
        } catch (Damaged e) {
            damageFound(e);
            throw e;
        }
    }

    /**
     * Replaces the content of the file {@code state}. When it returns, the new content survives a power loss. This
     * says nothing about the log: it also works after the log failed or was closed, because {@code replication}
     * marks the replica then (DES-007). Each call writes a whole new file.
     *
     * @throws IllegalArgumentException when the content has more than 64 MiB
     * @throws IllegalStateException when a newer log of this replica is open, or the storage of the node is closed
     * @throws LogFailed when this write failed. It ends the use of the log. The old or the new content is there, and
     *     the same call may be tried again
     * @throws IOException when its temporary file could not be made, for whatever reason; nothing was written,
     *     and the same call may be tried again
     */
    public void writeState(byte[] content) throws IOException {
        Objects.requireNonNull(content, "content");
        if (content.length > STATE.largest()) {
            throw new IllegalArgumentException("state has " + content.length + " bytes, max is " + STATE.largest());
        }
        stateFile.lock(); // Two writers would use the same unfinished file. A check may read the old one for long.
        syncing.lock();
        try {
            if (replaced || shared.open().isReplaced(this)) {
                throw new IllegalStateException("another log took the place of the one in " + directory);
            }
            if (shared.open().isOver()) {
                throw new IllegalStateException("the storage of the node is closed");
            }
            try {
                VersionedFile.replace(disk, replica.resolve(STATE_FILE), STATE, content, settings.mistakes());
            } catch (NotOpened e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                throw fail(e);
            }
        } finally {
            syncing.unlock();
            stateFile.unlock();
        }
    }

    // ---- Failing and closing ----

    /** @throws LogFailed when a write or a sync failed, now or earlier */
    void checkNotFailed() throws LogFailed {
        Throwable cause = failure;
        if (cause != null) { // Also after `close`, which may be what failed.
            throw new LogFailed("the log in " + directory + " failed and is not used again", cause);
        }
        if (closed) {
            throw new IllegalStateException("the log is closed");
        }
    }

    boolean hasFailed() {
        return failure != null;
    }

    private void checkUsable() throws LogFailed {
        checkNotFailed();
        if (report.state() == LogReport.State.DAMAGED) {
            throw new LogFailed("the log in " + directory + " is damaged and is not used", report.damage());
        }
    }

    /**
     * Ends the use of the log, also when the replacement of a manifest failed: that counts as a failed sync
     * (DES-005, Failure handling). The first cause is the one that later calls name.
     */
    synchronized LogFailed fail(Throwable cause) {
        if (failure == null) {
            failure = cause;
            shared.open().tellSoon();
        }
        return cause instanceof LogFailed failed ? failed
                : new LogFailed("a write or sync of the log in " + directory + " failed", cause);
    }

    /** What ended this log, once, for {@code replication}; null when nothing did or it was told already. */
    Throwable untoldFailure() {
        Throwable cause = failure;
        return cause != null && told.compareAndSet(false, true) ? cause : null;
    }

    /**
     * Notes that a file of this replica is damaged, in the log of the node and for {@code replication}. Never fails,
     * because the caller has an error to pass on already.
     */
    void damageFound(Damaged found) {
        try {
            damageLines.log(heldBack -> LOG.error("Shard {}, replica {}: {}{}", id.shard(), id.replica(),
                    found.getMessage(), heldBack == 0 ? "" : " (and " + heldBack + " more since the last line)"));
        } catch (RuntimeException | Error e) {
            // There is no memory for a line.
        }
        if (damage.compareAndSet(null, found)) {
            shared.open().tellSoon();
        }
    }

    /** The first damage, once, for {@code replication}; null when there is none or it was told already. */
    Damaged untoldDamage() {
        Damaged found = damage.get();
        return found != null && toldOfDamage.compareAndSet(false, true) ? found : null;
    }

    /** Whether {@code replication} must still be told of a failure or of damage. */
    boolean isUntold() {
        return failure != null && !told.get() || damage.get() != null && !toldOfDamage.get();
    }

    /** Waits for a call of {@link #writeState} that runs now. */
    void awaitState() {
        syncing.lock();
        syncing.unlock();
    }

    boolean isClosed() {
        return closed;
    }

    /** Needs all four locks. A second call does nothing. */
    private void closeFiles() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        lastEntries.close();
        try (Disk.File current = written.file(); Disk.File next = unfinished == null ? null : unfinished.file()) {
            unfinished = null; // Its file is left over, and the next start deletes it.
        }
    }

    /**
     * Syncs the log, and closes its files. A second call does nothing. When the first call throws nothing, all
     * entries survive a power loss, also those of a log that was opened and not used (DES-007, step 2). A
     * damaged log is closed without a sync.
     *
     * @throws LogFailed when that sync fails, or when a write or sync failed earlier, also in the background.
     *     The files are closed all the same
     * @throws IOException when a file could not be opened to sync it; the files are closed all the same
     */
    @Override
    public void close() throws IOException {
        writing.lock();
        syncing.lock();
        preparing.lock();
        deleting.lock();
        try {
            if (closed) {
                return;
            }
            try {
                checkNotFailed();
                if (report.state() != LogReport.State.DAMAGED && (wholeLogUnsynced || durable < written.position())) {
                    syncHeld();
                }
            } finally {
                closeFiles();
            }
        } finally {
            deleting.unlock();
            preparing.unlock();
            syncing.unlock();
            writing.unlock();
        }
    }
}
