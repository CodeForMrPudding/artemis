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

    enum Op { CREATE, OPEN, READ, WRITE, SYNC, RENAME, DELETE, LINK, SYNC_DIRECTORY, CREATE_DIRECTORY }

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
        /** The names in a directory, and null for a file. */
        final Map<String, Node> names;
        /** The names that a directory sync covered. */
        final Map<String, Node> syncedNames;

        private Node(boolean isDirectory) {
            names = isDirectory ? new java.util.TreeMap<>() : null;
            syncedNames = isDirectory ? new java.util.TreeMap<>() : null;
        }

        boolean isDirectory() {
            return names != null;
        }

        byte[] sector(long number) {
            byte[] bytes = unsynced.get(number);
            return bytes != null ? bytes : synced.get(number);
        }
    }

    /**
     * A change of names that no directory sync covered yet. Null stands for a name that is not there. A move to
     * another directory reaches the disk with the sync of that one.
     */
    private record NameChange(Node from, String removed, Node to, String added, Node node) {

        void applyTo(java.util.function.Function<Node, Map<String, Node>> names) {
            if (removed != null) {
                names.apply(from).remove(removed);
            }
            if (added != null) {
                names.apply(to).put(added, node);
            }
        }

        NameChange in(Map<Node, Node> copies) {
            return new NameChange(copies.get(from), removed, copies.get(to), added, copies.get(node));
        }
    }

    /** What all paths begin in. */
    private final Node root = new Node(true);
    private final List<NameChange> pending = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private final List<Fault> faults = new ArrayList<>();
    private int stopAt = Integer.MAX_VALUE;
    private boolean stopped;
    private long capacity = Long.MAX_VALUE;
    private Long free;
    private final Set<Path> locked = new HashSet<>();
    private final Set<ModelFile> open = new HashSet<>();
    private final java.util.concurrent.atomic.AtomicLong memoryTaken = new java.util.concurrent.atomic.AtomicLong();

    /** Makes a directory that is on the disk already. */
    synchronized ModelDisk with(Path path) {
        Node at = root;
        for (String name : parts(path)) {
            Node next = at.names.get(name);
            if (next == null) {
                next = new Node(true);
                at.names.put(name, next);
                at.syncedNames.put(name, next);
            }
            at = next;
        }
        return this;
    }

    private static List<String> parts(Path path) {
        List<String> parts = new ArrayList<>();
        if (path.getRoot() != null) {
            parts.add(path.getRoot().toString());
        }
        path.forEach(part -> parts.add(part.toString()));
        return parts;
    }

    /** What has this name, or null. */
    private Node at(Path path) {
        Node at = root;
        if (path != null) {
            for (String name : parts(path)) {
                at = at == null || !at.isDirectory() ? null : at.names.get(name);
            }
        }
        return at;
    }

    private Node directoryAt(Path path) throws NoSuchFileException {
        Node node = at(path);
        if (node == null || !node.isDirectory()) {
            throw new NoSuchFileException(String.valueOf(path));
        }
        return node;
    }

    /** All that lies below a directory, with its paths, now or after the syncs. */
    private static void walk(Node directory, Path above, boolean synced, java.util.function.BiConsumer<Path, Node> user) {
        (synced ? directory.syncedNames : directory.names).forEach((name, node) -> {
            Path path = above == null ? Path.of(name) : above.resolve(name);
            user.accept(path, node);
            if (node.isDirectory()) {
                walk(node, path, synced, user);
            }
        });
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

    synchronized long capacity() {
        return capacity;
    }

    /** From now on the disk says that so much is free, whatever is on it. */
    synchronized void free(long bytes) {
        free = bytes;
    }

    /** Files that were opened or created and not closed. */
    synchronized int openFiles() {
        return open.size();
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
        Set<Node> all = new HashSet<>();
        walk(root, null, false, (path, node) -> all.add(node));
        return all.stream().mapToLong(node -> node.size).sum();
    }

    synchronized byte[] content(Path path) {
        Node node = at(path);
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
        Node node = new Node(false);
        node.size = bytes.length;
        node.syncedSize = bytes.length;
        for (long sector = 0; sector * SECTOR < bytes.length; sector++) {
            byte[] part = new byte[SECTOR];
            System.arraycopy(bytes, (int) (sector * SECTOR), part, 0,
                    (int) Math.min(SECTOR, bytes.length - sector * SECTOR));
            node.synced.put(sector, part);
        }
        String name = path.getFileName().toString();
        at(path.getParent()).names.put(name, node);
        at(path.getParent()).syncedNames.put(name, node);
    }

    /** Changes one bit of a file where it is, also for those who have it open. */
    synchronized void damage(Path path, long offset) {
        Node node = at(path);
        node.synced.putIfAbsent(offset / SECTOR, new byte[SECTOR]); // Zeros that nobody wrote are there too.
        for (Map<Long, byte[]> sectors : List.of(node.synced, node.unsynced)) {
            byte[] sector = sectors.get(offset / SECTOR);
            if (sector != null) {
                byte[] changed = sector.clone(); // Copies of this disk share the sectors.
                changed[(int) (offset % SECTOR)] ^= 4;
                sectors.put(offset / SECTOR, changed);
            }
        }
    }

    synchronized void remove(Path path) {
        at(path.getParent()).names.remove(path.getFileName().toString());
        at(path.getParent()).syncedNames.remove(path.getFileName().toString());
    }

    synchronized List<Path> files() {
        List<Path> files = new ArrayList<>();
        walk(root, null, false, (path, node) -> {
            if (!node.isDirectory()) {
                files.add(path);
            }
        });
        return files.stream().sorted().toList();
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

    /** All that a name may lead to, in an order that is the same in each run. */
    private Set<Node> nodes() {
        Set<Node> nodes = new java.util.LinkedHashSet<>();
        collect(root, nodes);
        for (NameChange change : pending) {
            collect(change.from(), nodes);
            collect(change.to(), nodes);
            collect(change.node(), nodes);
        }
        return nodes;
    }

    private static void collect(Node node, Set<Node> nodes) {
        if (node != null && nodes.add(node) && node.isDirectory()) {
            node.syncedNames.values().forEach(inside -> collect(inside, nodes));
            node.names.values().forEach(inside -> collect(inside, nodes));
        }
    }

    /** A copy of each, still without names. */
    private static Map<Node, Node> copies(Set<Node> nodes, ModelDisk to) {
        Map<Node, Node> copies = new java.util.LinkedHashMap<>();
        for (Node node : nodes) {
            Node copy = copies.isEmpty() ? to.root : new Node(node.isDirectory());
            copy.synced.putAll(node.synced);
            copy.syncedSize = node.syncedSize;
            copies.put(node, copy);
        }
        return copies;
    }

    /** The disk after a power loss now, where {@code kept} says which of the {@link #openChoices} came through. */
    synchronized ModelDisk afterPowerLoss(BitSet kept) {
        ModelDisk after = new ModelDisk();
        Map<Node, Node> copies = copies(nodes(), after);
        copies.forEach((node, copy) -> {
            if (node.isDirectory()) {
                node.syncedNames.forEach((name, inside) -> copy.names.put(name, copies.get(inside)));
            }
        });
        int choice = 0;
        for (NameChange change : pending) {
            if (kept.get(choice++)) {
                change.in(copies).applyTo(node -> node.names);
            }
        }
        for (Map.Entry<Node, Node> entry : copies.entrySet()) {
            Node node = entry.getKey();
            Node copy = entry.getValue();
            if (node.size != node.syncedSize && kept.get(choice++)) {
                copy.syncedSize = node.size;
            }
            for (Map.Entry<Long, byte[]> sector : node.unsynced.entrySet()) {
                if (kept.get(choice++) && sector.getKey() * SECTOR < copy.syncedSize) {
                    copy.synced.put(sector.getKey(), sector.getValue());
                }
            }
            copy.size = copy.syncedSize;
            if (node.isDirectory()) {
                copy.syncedNames.putAll(copy.names);
            }
        }
        return after;
    }

    /** The disk after the end of the process alone: nothing written is lost, but nothing more is synced. */
    synchronized ModelDisk afterKill() {
        ModelDisk after = new ModelDisk();
        Map<Node, Node> copies = copies(nodes(), after);
        copies.forEach((node, copy) -> {
            copy.unsynced.putAll(node.unsynced); // A write replaces these bytes and never changes them.
            copy.dropped.addAll(node.dropped);
            copy.size = node.size;
            if (node.isDirectory()) {
                node.names.forEach((name, inside) -> copy.names.put(name, copies.get(inside)));
                node.syncedNames.forEach((name, inside) -> copy.syncedNames.put(name, copies.get(inside)));
            }
        });
        pending.forEach(change -> after.pending.add(change.in(copies)));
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

    private void change(Node from, String removed, Node to, String added, Node node) {
        NameChange change = new NameChange(from, removed, to, added, node);
        change.applyTo(directory -> directory.names);
        pending.add(change);
    }

    private static String nameOf(Path path) {
        return path.getFileName().toString();
    }

    private Node find(Path path) throws IOException {
        Node node = at(path);
        if (node == null || node.isDirectory()) {
            throw new NoSuchFileException(path.toString());
        }
        return node;
    }

    @Override
    public synchronized File create(Path file) throws IOException {
        step(Op.CREATE, file);
        if (at(file) != null) {
            throw new FileAlreadyExistsException(file.toString());
        }
        Node above = directoryAt(file.getParent());
        Node node = new Node(false);
        change(above, null, above, nameOf(file), node);
        return new ModelFile(file, node);
    }

    @Override
    public synchronized File open(Path file) throws IOException {
        step(Op.OPEN, file);
        return new ModelFile(file, find(file));
    }

    @Override
    public synchronized boolean exists(Path path) {
        return at(path) != null;
    }

    @Override
    public synchronized List<String> list(Path directory) throws IOException {
        return List.copyOf(directoryAt(directory).names.keySet());
    }

    @Override
    public synchronized void createDirectory(Path directory) throws IOException {
        step(Op.CREATE_DIRECTORY, directory);
        if (at(directory) != null) {
            throw new FileAlreadyExistsException(directory.toString());
        }
        Node above = directoryAt(directory.getParent());
        change(above, null, above, nameOf(directory), new Node(true));
    }

    @Override
    public synchronized void rename(Path from, Path to) throws IOException {
        step(Op.RENAME, to);
        Node node = at(from);
        if (node == null) {
            throw new NoSuchFileException(from.toString());
        }
        if (node.isDirectory() || at(to) != null && at(to).isDirectory()) {
            if (at(to) != null) {
                throw new FileAlreadyExistsException(to.toString());
            }
            if (open.stream().anyMatch(file -> file.path.startsWith(from))) {
                throw new IOException("Windows moves no directory with an open file, " + from);
            }
        }
        change(directoryAt(from.getParent()), nameOf(from), directoryAt(to.getParent()), nameOf(to), node);
    }

    @Override
    public synchronized void link(Path file, Path name) throws IOException {
        step(Op.LINK, name);
        if (at(name) != null) {
            throw new FileAlreadyExistsException(name.toString());
        }
        Node above = directoryAt(name.getParent());
        change(above, null, above, nameOf(name), find(file));
    }

    @Override
    public synchronized void delete(Path file) throws IOException {
        step(Op.DELETE, file);
        Node node = at(file);
        if (node == null) {
            throw new NoSuchFileException(file.toString());
        }
        if (node.isDirectory() && !node.names.isEmpty()) {
            throw new java.nio.file.DirectoryNotEmptyException(file.toString());
        }
        Node above = directoryAt(file.getParent());
        change(above, nameOf(file), above, null, null);
    }

    @Override
    public synchronized void syncDirectory(Path directory) throws IOException {
        try {
            step(Op.OPEN, directory);
        } catch (IOException e) {
            throw new NotOpened("the directory " + directory + " could not be opened", e);
        }
        step(Op.SYNC_DIRECTORY, directory);
        Node synced = directoryAt(directory);
        List<NameChange> done = pending.stream().filter(change -> change.to() == synced).toList();
        for (NameChange change : done) {
            change.applyTo(node -> node.syncedNames);
            if (change.from() != change.to()) { // It is not in the other directory too, even if it is new there.
                pending.subList(0, pending.indexOf(change))
                        .removeIf(before -> before.to() == change.from() && before.node() == change.node());
            }
        }
        pending.removeAll(done);
    }

    @Override
    public synchronized long freeBytes(Path path) {
        return free != null ? free : Math.max(0, capacity - used());
    }

    @Override
    public synchronized long totalBytes(Path path) {
        return capacity;
    }

    @Override
    public synchronized Lock lock(Path file) throws IOException {
        if (at(file) == null) {
            create(file).close();
        }
        return locked.add(file) ? () -> unlock(file) : null;
    }

    private synchronized void unlock(Path file) {
        locked.remove(file);
    }

    @Override
    public void makePrivate(Path directory) {
        // Nobody else looks into it.
    }

    private final class ModelFile implements File {

        private final Path path;
        private final Node node;
        private boolean closed;

        ModelFile(Path path, Node node) {
            this.path = path;
            this.node = node;
            open.add(this);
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
                open.remove(this);
                closed = true;
            }
        }
    }
}
