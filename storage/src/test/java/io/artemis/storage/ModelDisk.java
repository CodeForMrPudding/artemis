package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * The disk of the crash simulator (DES-005 Testing, TST-005 The crash simulator): files in memory, with what
 * a power loss may leave of them.
 *
 * <p>Each written sector that no sync covered holds either its old or its new bytes after a stop. A creation,
 * change of size, rename or deletion that no sync covered may be missing. A failed sync leaves the data of the
 * file unsynced for good, also when a later sync succeeds, as Linux may.
 */
final class ModelDisk implements Disk {

    static final int SECTOR = 512;

    enum Op { CREATE, OPEN, READ, WRITE, SYNC, RENAME, DELETE, SYNC_DIRECTORY, CREATE_DIRECTORY }

    /** One step that changed the disk or synced it, for tests that stop at a certain one. */
    record Step(Op op, Path path) {
    }

    /** Ends the program at a stop. An error, so that no code takes it for a failure of the disk. */
    static final class Stopped extends Error {
        Stopped() {
            super("the program was stopped", null, false, false);
        }
    }

    private static final class Fault {
        final BiPredicate<Op, Path> where;
        int times;

        Fault(BiPredicate<Op, Path> where, int times) {
            this.where = where;
            this.times = times;
        }
    }

    private static final class Node {
        final Map<Long, byte[]> synced = new HashMap<>();
        final Map<Long, byte[]> unsynced = new LinkedHashMap<>();
        /** Sectors that a failed sync gave up. */
        final Set<Long> dropped = new HashSet<>();
        long syncedSize;
        long size;

        byte[] sector(long number) {
            byte[] bytes = unsynced.get(number);
            return bytes != null ? bytes : synced.get(number);
        }
    }

    /** A change of names that no directory sync covered yet. {@code node} is null for a deletion. */
    private record NameChange(Path directory, Path removed, Path added, Node node) {

        void applyTo(Map<Path, Node> names) {
            if (removed != null) {
                names.remove(removed);
            }
            if (added != null) {
                names.put(added, node);
            }
        }
    }

    /** Stands for a directory among the names. */
    private final Node directory = new Node();

    private final Map<Path, Node> names = new HashMap<>();
    private final Map<Path, Node> syncedNames = new HashMap<>();
    private final List<NameChange> pending = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private final List<Fault> faults = new ArrayList<>();
    private int stopAt = Integer.MAX_VALUE;
    private boolean stopped;
    private long capacity = Long.MAX_VALUE;
    private int openFiles;
    private final java.util.concurrent.atomic.AtomicLong memoryTaken = new java.util.concurrent.atomic.AtomicLong();

    /** Makes a directory that is on the disk already. */
    synchronized ModelDisk with(Path path) {
        names.put(path, directory);
        syncedNames.put(path, directory);
        return this;
    }

    // ---- What tests set ----

    /** The program ends before the step with this number, from 1. */
    synchronized void stopBefore(int step) {
        stopAt = step;
    }

    synchronized boolean isStopped() {
        return stopped;
    }

    /** The changes and syncs so far. */
    synchronized List<Step> steps() {
        return List.copyOf(steps);
    }

    /** The next operations that fit fail, this many times. */
    synchronized void failNext(int times, BiPredicate<Op, Path> where) {
        faults.add(new Fault(where, times));
    }

    synchronized void capacity(long bytes) {
        capacity = bytes;
    }

    /** Files that were opened or created and not closed. */
    synchronized int openFiles() {
        return openFiles;
    }

    /** All bytes taken so far from {@link #memory}, also those given back. */
    long memoryTaken() {
        return memoryTaken.get();
    }

    @Override
    public Arena memory() {
        Arena arena = Arena.ofConfined();
        return new Arena() {
            @Override
            public MemorySegment allocate(long byteSize, long byteAlignment) {
                memoryTaken.addAndGet(byteSize);
                return arena.allocate(byteSize, byteAlignment);
            }

            @Override
            public MemorySegment.Scope scope() {
                return arena.scope();
            }

            @Override
            public void close() {
                arena.close();
            }
        };
    }

    synchronized long used() {
        return new HashSet<>(names.values()).stream().mapToLong(node -> node.size).sum();
    }

    synchronized byte[] content(Path path) {
        Node node = names.get(path);
        byte[] bytes = new byte[Math.toIntExact(node.size)];
        for (long sector = 0; sector * SECTOR < node.size; sector++) {
            byte[] from = node.sector(sector);
            if (from != null) {
                System.arraycopy(from, 0, bytes, (int) (sector * SECTOR),
                        (int) Math.min(SECTOR, node.size - sector * SECTOR));
            }
        }
        return bytes;
    }

    /** Replaces a file by these bytes, synced, as damage would. */
    synchronized void put(Path path, byte[] bytes) {
        Node node = new Node();
        node.size = bytes.length;
        node.syncedSize = bytes.length;
        for (long sector = 0; sector * SECTOR < bytes.length; sector++) {
            byte[] part = new byte[SECTOR];
            System.arraycopy(bytes, (int) (sector * SECTOR), part, 0,
                    (int) Math.min(SECTOR, bytes.length - sector * SECTOR));
            node.synced.put(sector, part);
        }
        names.put(path, node);
        syncedNames.put(path, node);
    }

    synchronized void remove(Path path) {
        names.remove(path);
        syncedNames.remove(path);
    }

    synchronized List<Path> files() {
        return names.entrySet().stream().filter(e -> e.getValue() != directory).map(Map.Entry::getKey).sorted().toList();
    }

    // ---- What a stop leaves ----

    /** How many things a power loss now decides: names, sizes and sectors that no sync covered. */
    synchronized int openChoices() {
        int count = pending.size();
        for (Node node : nodes()) {
            count += node.unsynced.size() + (node.size != node.syncedSize ? 1 : 0);
        }
        return count;
    }

    /** The nodes any name may lead to, in an order that is the same in each run. */
    private Set<Node> nodes() {
        Set<Node> nodes = new java.util.LinkedHashSet<>();
        Map<Path, Node> all = new java.util.TreeMap<>(syncedNames);
        nodes.addAll(all.values());
        pending.stream().filter(change -> change.node() != null).forEach(change -> nodes.add(change.node()));
        nodes.remove(directory);
        return nodes;
    }

    /** The disk after a power loss now, where {@code kept} says which of the {@link #openChoices} came through. */
    synchronized ModelDisk afterPowerLoss(BitSet kept) {
        ModelDisk after = new ModelDisk();
        Map<Path, Node> left = new HashMap<>(syncedNames);
        int choice = 0;
        for (NameChange change : pending) {
            if (kept.get(choice++)) {
                change.applyTo(left);
            }
        }
        // What lies in a directory that did not come through is gone with it.
        Set<Path> gone = new java.util.HashSet<>(names.keySet());
        gone.addAll(syncedNames.keySet());
        pending.forEach(change -> gone.add(change.directory()));
        gone.removeAll(left.keySet());
        while (left.keySet().removeIf(path -> gone.contains(path.getParent()) && gone.add(path))) {
            // Again, for what lay in a directory that was just taken away.
        }
        Map<Node, Node> copies = new HashMap<>();
        copies.put(directory, after.directory);
        for (Node node : nodes()) {
            Node copy = new Node();
            copy.synced.putAll(node.synced);
            copy.syncedSize = node.syncedSize;
            if (node.size != node.syncedSize && kept.get(choice++)) {
                copy.syncedSize = node.size;
            }
            for (Map.Entry<Long, byte[]> sector : node.unsynced.entrySet()) {
                if (kept.get(choice++) && sector.getKey() * SECTOR < copy.syncedSize) {
                    copy.synced.put(sector.getKey(), sector.getValue());
                }
            }
            copy.size = copy.syncedSize;
            copies.put(node, copy);
        }
        left.forEach((path, node) -> {
            after.names.put(path, copies.get(node));
            after.syncedNames.put(path, copies.get(node));
        });
        return after;
    }

    /** The disk after the end of the process alone: nothing written is lost, but nothing more is synced. */
    synchronized ModelDisk afterKill() {
        ModelDisk after = new ModelDisk();
        Map<Node, Node> copies = new HashMap<>();
        copies.put(directory, after.directory);
        for (Node node : nodes()) {
            Node copy = new Node();
            copy.synced.putAll(node.synced);
            copy.unsynced.putAll(node.unsynced); // A write replaces these bytes and never changes them.
            copy.dropped.addAll(node.dropped);
            copy.syncedSize = node.syncedSize;
            copy.size = node.size;
            copies.put(node, copy);
        }
        names.forEach((path, node) -> after.names.put(path, copies.get(node)));
        syncedNames.forEach((path, node) -> after.syncedNames.put(path, copies.get(node)));
        for (NameChange change : pending) {
            after.pending.add(new NameChange(change.directory(), change.removed(), change.added(),
                    copies.get(change.node())));
        }
        return after;
    }

    /**
     * What to keep in each disk that is tried: every combination of up to 8 choices, and otherwise
     * {@code draws} drawn from the seed, with all and nothing among them (TST-005, Combinations).
     */
    static Iterable<BitSet> combinations(int choices, int draws, Random random) {
        return () -> new Iterator<>() {
            private final int total = choices <= 8 ? 1 << choices : draws;
            private int next;

            @Override
            public boolean hasNext() {
                return next < total;
            }

            @Override
            public BitSet next() {
                int n = next++;
                if (choices <= 8) {
                    return BitSet.valueOf(new long[]{n});
                }
                BitSet kept = new BitSet(choices);
                double share = n == 0 ? 1 : n == 1 ? 0 : new double[]{0.05, 0.5, 0.95}[n % 3];
                for (int i = 0; i < choices; i++) {
                    kept.set(i, random.nextDouble() < share);
                }
                return kept;
            }
        };
    }

    // ---- Disk ----

    private void step(Op op, Path path) throws IOException {
        if (stopped) {
            throw new Stopped();
        }
        if (op != Op.READ && op != Op.OPEN) {
            if (steps.size() + 1 >= stopAt) {
                stopped = true;
                throw new Stopped();
            }
            steps.add(new Step(op, path));
        }
        for (Fault fault : faults) {
            if (fault.times > 0 && fault.where.test(op, path)) {
                fault.times--;
                throw new IOException("the disk failed at " + op + " of " + path.getFileName());
            }
        }
    }

    private void change(NameChange change) {
        change.applyTo(names);
        pending.add(change);
    }

    private Node find(Path path) throws IOException {
        Node node = names.get(path);
        if (node == null || node == directory) {
            throw new NoSuchFileException(path.toString());
        }
        return node;
    }

    @Override
    public synchronized File create(Path file) throws IOException {
        step(Op.CREATE, file);
        if (names.containsKey(file)) {
            throw new FileAlreadyExistsException(file.toString());
        }
        if (names.get(file.getParent()) != directory) {
            throw new NoSuchFileException(file.getParent().toString());
        }
        Node node = new Node();
        change(new NameChange(file.getParent(), null, file, node));
        return new ModelFile(file, node);
    }

    @Override
    public synchronized File open(Path file) throws IOException {
        step(Op.OPEN, file);
        return new ModelFile(file, find(file));
    }

    @Override
    public synchronized boolean exists(Path path) {
        return names.containsKey(path);
    }

    @Override
    public synchronized List<String> list(Path directory) throws IOException {
        if (names.get(directory) != this.directory) {
            throw new NoSuchFileException(directory.toString());
        }
        return names.keySet().stream().filter(path -> directory.equals(path.getParent()))
                .map(path -> path.getFileName().toString()).toList();
    }

    @Override
    public synchronized void createDirectory(Path directory) throws IOException {
        step(Op.CREATE_DIRECTORY, directory);
        change(new NameChange(directory.getParent(), null, directory, this.directory));
    }

    @Override
    public synchronized void rename(Path from, Path to) throws IOException {
        step(Op.RENAME, to);
        if (!from.getParent().equals(to.getParent())) {
            throw new UnsupportedOperationException("the model renames inside one directory only");
        }
        change(new NameChange(to.getParent(), from, to, find(from)));
    }

    @Override
    public synchronized void delete(Path file) throws IOException {
        step(Op.DELETE, file);
        if (names.get(file) != directory) {
            find(file);
        } else if (!list(file).isEmpty()) {
            throw new java.nio.file.DirectoryNotEmptyException(file.toString());
        }
        change(new NameChange(file.getParent(), file, null, null));
    }

    @Override
    public synchronized void syncDirectory(Path directory) throws IOException {
        try {
            step(Op.OPEN, directory);
        } catch (IOException e) {
            throw new NotOpened("the directory " + directory + " could not be opened", e);
        }
        step(Op.SYNC_DIRECTORY, directory);
        for (Iterator<NameChange> changes = pending.iterator(); changes.hasNext(); ) {
            NameChange change = changes.next();
            if (change.directory().equals(directory)) {
                change.applyTo(syncedNames);
                changes.remove();
            }
        }
    }

    @Override
    public synchronized long freeBytes(Path path) {
        return Math.max(0, capacity - used());
    }

    private final class ModelFile implements File {

        private final Path path;
        private final Node node;
        private boolean closed;

        ModelFile(Path path, Node node) {
            this.path = path;
            this.node = node;
            openFiles++;
        }

        private void checkOpen() throws IOException {
            if (closed) {
                throw new java.nio.channels.ClosedChannelException();
            }
        }

        @Override
        public long size() throws IOException {
            synchronized (ModelDisk.this) {
                checkOpen();
                return node.size;
            }
        }

        @Override
        public int read(MemorySegment target, long offset) throws IOException {
            synchronized (ModelDisk.this) {
                checkOpen();
                step(Op.READ, path);
                int length = (int) Math.max(0, Math.min(target.byteSize(), node.size - offset));
                for (int done = 0; done < length; ) {
                    long at = offset + done;
                    int inSector = (int) (at % SECTOR);
                    int part = Math.min(SECTOR - inSector, length - done);
                    byte[] bytes = node.sector(at / SECTOR);
                    if (bytes == null) {
                        target.asSlice(done, part).fill((byte) 0);
                    } else {
                        MemorySegment.copy(bytes, inSector, target, ValueLayout.JAVA_BYTE, done, part);
                    }
                    done += part;
                }
                return length;
            }
        }

        @Override
        public void write(MemorySegment source, long offset) throws IOException {
            synchronized (ModelDisk.this) {
                checkOpen();
                long length = source.byteSize();
                if (offset + length > node.size && used() + offset + length - node.size > capacity) {
                    step(Op.WRITE, path);
                    writeBytes(source.asSlice(0, Math.min(length, Math.max(0, node.size - offset))), offset);
                    throw new IOException("no space left on device");
                }
                try {
                    step(Op.WRITE, path);
                } catch (IOException e) {
                    writeBytes(source.asSlice(0, length / 2), offset); // A failed write may leave a part.
                    throw e;
                }
                writeBytes(source, offset);
            }
        }

        private void writeBytes(MemorySegment source, long offset) {
            long length = source.byteSize();
            for (long done = 0; done < length; ) {
                long at = offset + done;
                int inSector = (int) (at % SECTOR);
                int part = (int) Math.min(SECTOR - inSector, length - done);
                byte[] old = node.sector(at / SECTOR);
                MemorySegment from = source.asSlice(done, part);
                if (old != null || !LogFormat.isZero(from)) {
                    byte[] bytes = old == null ? new byte[SECTOR] : old.clone();
                    MemorySegment.copy(from, ValueLayout.JAVA_BYTE, 0, bytes, inSector, part);
                    node.unsynced.remove(at / SECTOR);
                    node.unsynced.put(at / SECTOR, bytes);
                    node.dropped.remove(at / SECTOR);
                }
                done += part;
            }
            node.size = Math.max(node.size, offset + length);
        }

        @Override
        public void sync() throws IOException {
            synchronized (ModelDisk.this) {
                checkOpen();
                try {
                    step(Op.SYNC, path);
                } catch (IOException e) {
                    node.dropped.addAll(node.unsynced.keySet());
                    throw e;
                }
                node.unsynced.entrySet().removeIf(sector -> {
                    if (node.dropped.contains(sector.getKey())) {
                        return false;
                    }
                    node.synced.put(sector.getKey(), sector.getValue());
                    return true;
                });
                node.syncedSize = node.size;
            }
        }

        @Override
        public void close() {
            synchronized (ModelDisk.this) {
                openFiles -= closed ? 0 : 1;
                closed = true;
            }
        }
    }
}
