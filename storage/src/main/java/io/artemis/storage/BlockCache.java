package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Blocks of files in memory, for the whole node (ADR-020; DES-005, Memory). Safe for any number of threads.
 *
 * <p>Each place holds one block. Its state is the number of holds, or {@link #CLAIMED} while it is given to
 * another block. A place is claimed only when nobody holds it, and a claimed place cannot be held. What a
 * place holds changes only while it is claimed. So a reader that has its hold, and then finds the name of
 * the block it asked for, reads the right bytes until it lets go (ADR-004).
 *
 * <p>Memory comes in steps when it is first needed and stays with the node.
 */
class BlockCache {

    private static final int CLAIMED = -1;

    /** How many places one step of memory has: 64 MiB. */
    private static final int PLACES_PER_STEP = (64 << 20) / BlockFormat.BLOCK;

    /** The most that one read fetches in advance. */
    static final int READ_AHEAD_BLOCKS = 16;

    /**
     * The part of the cache's table for one file id. Files with one id share it, so both halves of a split
     * shard share their blocks.
     */
    static final class Table {
        /** For each block, its place plus 1, or 0. */
        private final AtomicIntegerArray places;
        private final FileId id;
        /** The checksum of the file's header, which stands for its content. */
        private final int checksum;
        private int users;

        private Table(FileId id, int checksum, int blocks) {
            this.id = id;
            this.checksum = checksum;
            this.places = new AtomicIntegerArray(blocks);
        }
    }

    /** A block that one thread reads while others wait for it. */
    private static final class Load {
        final CountDownLatch done = new CountDownLatch(1);
        /** Written before {@code done}; null when the readers should look again. */
        IOException error;
    }

    private record BlockName(FileId id, int block) {
    }

    private final Arena arena;
    private final Background background;
    private final int places;

    /** Holds of each place, or {@link #CLAIMED}. */
    private final AtomicIntegerArray states;
    /** What each place holds. Written only while it is claimed, before its state is set. */
    private final Table[] tables;
    private final int[] blocks;
    private final MemorySegment[] memory;
    private final boolean[] used;
    /** Whether the next step of memory is being taken. Guarded by {@code claiming}. */
    private boolean taking;

    private final ConcurrentHashMap<FileId, Table> files = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BlockName, Load> loads = new ConcurrentHashMap<>();

    /** Guards {@code made}, {@code hand} and the places that have memory. */
    private final ReentrantLock claiming = new ReentrantLock();
    private final Condition letGo = claiming.newCondition();
    private volatile int waiting;
    private volatile int made;
    private int hand;

    private final LongAdder[] hits = adders();
    private final LongAdder[] misses = adders();
    private final LongAdder failedReads = new LongAdder();

    BlockCache(Arena arena, Background background, long limitBytes) {
        this.arena = arena;
        this.background = background;
        this.places = Math.toIntExact(limitBytes / BlockFormat.BLOCK);
        if (places < 1) {
            throw new IllegalArgumentException("the block cache has " + limitBytes + " bytes, min is " + BlockFormat.BLOCK);
        }
        this.states = new AtomicIntegerArray(places);
        this.tables = new Table[places];
        this.blocks = new int[places];
        this.memory = new MemorySegment[places];
        this.used = new boolean[places];
    }

    private static LongAdder[] adders() {
        LongAdder[] adders = new LongAdder[BlockFileType.values().length];
        java.util.Arrays.setAll(adders, i -> new LongAdder());
        return adders;
    }

    // ---- Counters ----

    long hits(BlockFileType type) {
        return hits[type.ordinal()].sum();
    }

    /** Holds that had to wait for a read, of their own or of another reader. */
    long misses(BlockFileType type) {
        return misses[type.ordinal()].sum();
    }

    /** Reads that failed or gave a wrong checksum. A file that could not be opened is neither. */
    long failedReads() {
        return failedReads.sum();
    }

    /** The memory taken so far. */
    long usedBytes() {
        return (long) made * BlockFormat.BLOCK;
    }

    // ---- Files ----

    /**
     * Makes room in the table for a file. Every call needs one {@link #remove}.
     *
     * @throws Damaged when a file with other content is there under the same id. Ids are random, so no honest
     *     node makes such a file, but one from another node is not trusted
     */
    Table add(BlockFile file) throws Damaged {
        Table added = files.compute(file.id(), (id, table) -> {
            Table result = table == null ? new Table(id, file.checksum(), file.blocks()) : table;
            result.users++;
            return result;
        });
        if (added.checksum != file.checksum() || added.places.length() != file.blocks()) {
            remove(added);
            throw new Damaged(file.path(), 0, "another file has its id");
        }
        return added;
    }

    /** Forgets a file. When no other file has its id, its blocks are free at once. No block may be held. */
    void remove(Table table) {
        Table left = files.computeIfPresent(table.id, (id, same) -> --same.users == 0 ? null : same);
        if (left != null) {
            return;
        }
        for (int block = 0; block < table.places.length(); block++) {
            int place = table.places.get(block) - 1;
            if (place >= 0 && states.compareAndSet(place, 0, CLAIMED)) {
                if (tables[place] == table) {
                    forget(place);
                }
                free(place);
            }
        }
    }

    // ---- Holding ----

    /**
     * Holds a block, and reads it first when it is not here.
     *
     * @param deadline the {@link Background#nanoTime} until which to wait for room
     * @return the place of the block, for {@link #memory} and {@link #release}
     * @throws Overloaded when no place became free in time
     */
    int hold(Table table, BlockFile file, int block, long deadline) throws IOException {
        int place = holdIfHere(table, block);
        if (place >= 0) {
            hits[file.type().ordinal()].increment();
            return place;
        }
        misses[file.type().ordinal()].increment();
        BlockName name = new BlockName(table.id, block);
        while (true) {
            place = holdIfHere(table, block);
            if (place >= 0) {
                return place;
            }
            Load mine = new Load();
            Load other = loads.putIfAbsent(name, mine);
            if (other == null) {
                place = load(table, file, block, deadline, name, mine);
                if (place >= 0) {
                    return place;
                }
            } else {
                await(other, deadline);
                if (other.error != null) {
                    throw copyOf(other.error, file);
                }
            }
        }
    }

    private int holdIfHere(Table table, int block) {
        while (true) {
            int place = table.places.getAcquire(block) - 1;
            if (place < 0) {
                return -1;
            }
            afterLookup(place);
            int holds = states.getAcquire(place);
            if (holds == CLAIMED) {
                Thread.onSpinWait(); // Its entry in the table goes next.
                continue;
            }
            if (!states.compareAndSet(place, holds, holds + 1)) {
                continue;
            }
            afterHold(place);
            if (tables[place] == table && blocks[place] == block) {
                if (!used[place]) {
                    used[place] = true;
                }
                return place;
            }
            release(place); // It was given to another block between the look-up and the hold.
        }
    }

    /** Tests put another reader in here. */
    void afterLookup(int place) {
    }

    /** And here, before the reader looks at the name. */
    void afterHold(int place) {
    }

    private int load(Table table, BlockFile file, int block, long deadline, BlockName name, Load mine)
            throws IOException {
        try {
            int place = holdIfHere(table, block); // Another load may have ended since the last look.
            if (place >= 0) {
                return place;
            }
            place = claim(deadline);
            try {
                file.read(block, memory[place]);
            } catch (IOException | RuntimeException e) {
                free(place);
                if (!(e instanceof NotOpened)) {
                    failedReads.increment();
                }
                throw e;
            }
            publish(place, table, block);
            return place;
        } catch (Overloaded e) {
            throw e; // Those who wait may have more time.
        } catch (IOException e) {
            mine.error = e;
            throw e;
        } finally {
            loads.remove(name, mine);
            mine.done.countDown();
        }
    }

    /**
     * Gives a claimed place its new block, which the caller then holds. Without that hold, the place could be
     * claimed again before the table names it, and the table would keep a wrong entry.
     */
    private void publish(int place, Table table, int block) {
        tables[place] = table;
        blocks[place] = block;
        used[place] = true;
        states.setRelease(place, 1);
        table.places.setRelease(block, place + 1);
    }

    private void await(Load load, long deadline) throws Overloaded {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    if (load.done.await(deadline - background.nanoTime(), TimeUnit.NANOSECONDS)) {
                        return;
                    }
                    throw new Overloaded("a block was not read before the deadline");
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** The same error for another thread, which gets a stack of its own. */
    private static IOException copyOf(IOException error, BlockFile file) {
        if (error instanceof Damaged damaged) {
            return new Damaged(damaged.file(), damaged.offset(), "another reader found it damaged", damaged);
        }
        if (error instanceof NotOpened) {
            return new NotOpened("another reader could not open " + file.path().getFileName(), error);
        }
        return new IOException("another reader could not read " + file.path().getFileName(), error);
    }

    /** How many hold a place now, or a negative number while it is given away. For tests. */
    int holds(int place) {
        return states.get(place);
    }

    MemorySegment memory(int place) {
        return memory[place];
    }

    /** Lets a block go. Its bytes may change from then on. */
    void release(int place) {
        if (states.getAndAdd(place, -1) == 1 && waiting > 0) {
            wakeWaiting();
        }
    }

    private void wakeWaiting() {
        claiming.lock();
        try {
            letGo.signal();
        } finally {
            claiming.unlock();
        }
    }

    // ---- Giving places away ----

    /** Makes a claimed place free, with nothing in it. */
    private void free(int place) {
        states.set(place, 0); // Not setRelease: `waiting` must be read after this, or a waiter could sleep on.
        if (waiting > 0) {
            wakeWaiting();
        }
    }

    /** Takes the block out of a claimed place. */
    private void forget(int place) {
        Table table = tables[place];
        if (table != null) {
            table.places.compareAndSet(blocks[place], place + 1, 0);
            tables[place] = null;
        }
        used[place] = false;
    }

    /** An empty place that only the caller may use, until it publishes or frees it. */
    private int claim(long deadline) throws Overloaded {
        claiming.lock();
        try {
            int place = claimNow();
            if (place >= 0) {
                return place;
            }
            waiting++;
            try {
                while (true) {
                    place = claimNow();
                    if (place >= 0) {
                        return place;
                    }
                    long left = deadline - background.nanoTime();
                    if (left <= 0) {
                        throw new Overloaded("no block of the cache came free until the deadline");
                    }
                    try {
                        letGo.awaitNanos(left);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new Overloaded("the reader was interrupted while it waited for a block");
                    }
                }
            } finally {
                waiting--;
            }
        } finally {
            claiming.unlock();
        }
    }

    /** As {@link #claim}, or -1 when every place is held. The caller has the lock. */
    private int claimNow() {
        if (made == 0 && memory[0] == null) {
            useMemory(0, takeMemory(0)); // The first reader has nothing to go on with.
        }
        if (made < places && memory[made] != null) {
            int place = made;
            states.set(place, CLAIMED);
            made = place + 1;
            takeMemoryInTime();
            return place;
        }
        takeMemoryInTime(); // Until it is there, blocks that were not used for long give way.
        // Round one clears the flags, round two finds a place without one; round three takes any.
        int there = made; // All of them, unless the machine has no memory for the rest.
        for (int i = 0; i < 3 * there; i++) {
            int place = hand;
            hand = hand + 1 == there ? 0 : hand + 1;
            if (states.get(place) != 0) {
                continue;
            }
            if (used[place] && i < 2 * there) {
                used[place] = false;
            } else if (states.compareAndSet(place, 0, CLAIMED)) {
                forget(place);
                return place;
            }
        }
        return -1;
    }

    /**
     * Takes the next step of memory in the background, once three quarters of this one are used. Filling 64 MiB
     * with zeros takes about 10 ms, and no reader should wait for that. The caller has the lock.
     */
    private void takeMemoryInTime() {
        int next = (made + PLACES_PER_STEP / 4) / PLACES_PER_STEP * PLACES_PER_STEP;
        if (taking || next == 0 || next >= places || memory[next] != null) {
            return;
        }
        taking = true;
        background.execute(() -> {
            MemorySegment more = null;
            try {
                more = takeMemory(next);
            } catch (IllegalStateException e) {
                // The node ended meanwhile, and its memory with it.
            } finally {
                claiming.lock();
                try {
                    useMemory(next, more);
                    taking = false;
                } finally {
                    claiming.unlock();
                }
            }
        });
    }

    /** One step of memory, or null when the machine has none: the cache then stays as small as it is. */
    private MemorySegment takeMemory(int first) {
        try {
            return arena.allocate((long) Math.min(PLACES_PER_STEP, places - first) * BlockFormat.BLOCK, 4096);
        } catch (OutOfMemoryError e) {
            return null; // Nothing is wrong with the data, so this is no error of a reader (DES-005).
        }
    }

    private void useMemory(int first, MemorySegment more) {
        for (int i = 0; more != null && i < more.byteSize() / BlockFormat.BLOCK; i++) {
            memory[first + i] = more.asSlice((long) i * BlockFormat.BLOCK, BlockFormat.BLOCK);
        }
        if (more != null && waiting > 0) {
            letGo.signalAll();
        }
    }

    // ---- Reading in advance ----

    /** Where the bytes of one read in advance lie. Tests replace it. */
    Arena readAheadMemory() {
        return Arena.ofConfined();
    }

    /**
     * Brings the blocks from {@code first} on into memory with one read, as far as there is room without
     * waiting. Errors are left to the reader that needs the block.
     */
    void readAhead(Table table, BlockFile file, int first, int count) {
        int end = Math.min(file.blocks(), first + Math.min(count, READ_AHEAD_BLOCKS));
        while (first < end && table.places.getAcquire(first) != 0) {
            first++;
        }
        while (first < end && table.places.getAcquire(end - 1) != 0) {
            end--;
        }
        if (first >= end) {
            return;
        }
        List<Load> mine = new ArrayList<>();
        try (Arena buffers = readAheadMemory()) {
            int last = first;
            while (last < end) {
                Load load = new Load();
                if (loads.putIfAbsent(new BlockName(table.id, last), load) != null) {
                    break;
                }
                mine.add(load);
                last++;
            }
            if (mine.isEmpty()) {
                return;
            }
            long bytes = (long) (last - 1 - first) * BlockFormat.BLOCK + file.length(last - 1);
            MemorySegment buffer;
            try {
                buffer = buffers.allocate(bytes, 4096);
            } catch (OutOfMemoryError e) {
                return; // The reader that needs a block reads it into the cache.
            }
            if (!file.readUnchecked(first, buffer)) {
                return;
            }
            for (int block = first; block < last; block++) {
                MemorySegment from = buffer.asSlice((long) (block - first) * BlockFormat.BLOCK, file.length(block));
                if (table.places.getAcquire(block) != 0 || !file.matches(block, from)) {
                    continue;
                }
                claiming.lock();
                int place;
                try {
                    place = claimNow();
                } finally {
                    claiming.unlock();
                }
                if (place < 0) {
                    return;
                }
                MemorySegment.copy(from, 0, memory[place], 0, from.byteSize());
                memory[place].asSlice(from.byteSize()).fill((byte) 0);
                publish(place, table, block);
                release(place);
            }
        } finally {
            for (int i = 0; i < mine.size(); i++) {
                loads.remove(new BlockName(table.id, first + i), mine.get(i));
                mine.get(i).done.countDown();
            }
        }
    }
}
