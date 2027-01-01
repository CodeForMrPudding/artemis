package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Keeps the number of open files under a limit, log files included (DES-005, Memory). A file that is only
 * read is closed when it was not used for the longest time and another one needs its place. It is opened
 * again when it is needed. A file that was created here or written stays open until its user closes it,
 * so no failed write is forgotten.
 *
 * <p>Safe for any number of threads. No lock is held while a file is opened, read or closed.
 */
class OpenFiles implements Disk {

    /** The limit of DES-005. */
    static final int DEFAULT_LIMIT = 4_000;

    private final Disk disk;
    private final int limit;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();

    /** Open files that nobody uses now, the one not used for the longest time first. */
    private final LinkedHashSet<Shared> idle = new LinkedHashSet<>();
    /** All files that their users have not closed. */
    private final Set<Shared> users = new HashSet<>();
    private int open;

    OpenFiles(Disk disk, int limit) {
        this.disk = disk;
        this.limit = limit;
    }

    /** The files that are open now, or being opened. */
    int open() {
        lock.lock();
        try {
            return open;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public File create(Path path) throws IOException {
        Shared file = new Shared(path, true);
        file.openFirst(() -> disk.create(path));
        return file;
    }

    @Override
    public File open(Path path) throws IOException {
        Shared file = new Shared(path, false);
        file.openFirst(() -> disk.open(path));
        return file;
    }

    @Override
    public File openToWrite(Path path) throws IOException {
        Shared file = new Shared(path, true);
        file.openFirst(() -> disk.openToWrite(path));
        return file;
    }

    @Override
    public boolean exists(Path path) throws IOException {
        return disk.exists(path);
    }

    @Override
    public List<String> list(Path directory) throws IOException {
        return disk.list(directory);
    }

    @Override
    public void createDirectory(Path directory) throws IOException {
        disk.createDirectory(directory);
    }

    @Override
    public void rename(Path from, Path to) throws IOException {
        disk.rename(from, to);
    }

    @Override
    public void link(Path file, Path name) throws IOException {
        disk.link(file, name);
    }

    @Override
    public void delete(Path file) throws IOException {
        disk.delete(file);
    }

    @Override
    public void syncDirectory(Path directory) throws IOException {
        disk.syncDirectory(directory);
    }

    @Override
    public Arena memory() {
        return disk.memory();
    }

    @Override
    public long freeBytes(Path path) throws IOException {
        return disk.freeBytes(path);
    }

    @Override
    public long totalBytes(Path path) throws IOException {
        return disk.totalBytes(path);
    }

    @Override
    public Lock lock(Path file) throws IOException {
        return disk.lock(file);
    }

    @Override
    public void makePrivate(Path directory) throws IOException {
        disk.makePrivate(directory);
    }

    /** Whether a user has not closed a file below this directory yet, whether it is open at the moment or not. */
    boolean isInUse(Path directory) {
        lock.lock();
        try {
            return users.stream().anyMatch(file -> file.path.startsWith(directory));
        } finally {
            lock.unlock();
        }
    }

    private interface Opening {
        File open() throws IOException;
    }

    /** A file for its user, whether it is open at the moment or not. The lock guards every field. */
    private final class Shared implements File {

        private final Path path;
        private File real;
        private int uses;
        private boolean opening;
        private boolean staysOpen;
        private boolean closed;

        Shared(Path path, boolean staysOpen) {
            this.path = path;
            this.staysOpen = staysOpen;
        }

        void openFirst(Opening how) throws IOException {
            acquire(how, false);
            lock.lock();
            try {
                users.add(this);
            } finally {
                lock.unlock();
            }
            release();
        }

        private File acquire(boolean forWriting) throws IOException {
            return acquire(() -> {
                try {
                    return disk.open(path);
                } catch (NoSuchFileException e) {
                    throw e; // Somebody deleted it, and waiting does not bring it back.
                } catch (IOException e) {
                    throw new NotOpened("the file " + path.getFileName() + " could not be opened again", e);
                }
            }, forWriting);
        }

        private File acquire(Opening how, boolean forWriting) throws IOException {
            File victim = null;
            lock.lock();
            try {
                while (opening) {
                    changed.awaitUninterruptibly();
                }
                if (closed) {
                    throw new IllegalStateException("the file " + path.getFileName() + " is closed");
                }
                staysOpen |= forWriting;
                if (real != null) {
                    idle.remove(this);
                    uses++;
                    return real;
                }
                if (open < limit) {
                    open++;
                } else if (!idle.isEmpty()) {
                    Shared oldest = idle.removeFirst();
                    victim = oldest.real; // Its place passes to this file, so the number stays.
                    oldest.real = null;
                } else {
                    throw new NotOpened("all " + limit + " open files are in use, " + path.getFileName()
                            + " cannot be opened", null);
                }
                opening = true;
            } finally {
                lock.unlock();
            }
            File opened = null;
            try {
                if (victim != null) {
                    victim.close();
                }
                opened = how.open();
                return opened;
            } finally {
                lock.lock();
                try {
                    opening = false;
                    real = opened;
                    if (opened != null) {
                        uses++;
                    } else {
                        open--;
                    }
                    changed.signalAll();
                } finally {
                    lock.unlock();
                }
            }
        }

        private void release() {
            lock.lock();
            try {
                if (--uses == 0 && !staysOpen) {
                    idle.add(this);
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public long size() throws IOException {
            File file = acquire(false);
            try {
                return file.size();
            } finally {
                release();
            }
        }

        @Override
        public int read(MemorySegment target, long offset) throws IOException {
            File file = acquire(false);
            try {
                return file.read(target, offset);
            } finally {
                release();
            }
        }

        @Override
        public void write(MemorySegment source, long offset) throws IOException {
            File file = acquire(true);
            try {
                file.write(source, offset);
            } finally {
                release();
            }
        }

        @Override
        public void sync() throws IOException {
            File file = acquire(true);
            try {
                file.sync();
            } finally {
                release();
            }
        }

        @Override
        public void close() throws IOException {
            File toClose;
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                if (uses > 0 || opening) {
                    throw new IllegalStateException("the file " + path.getFileName() + " is in use");
                }
                closed = true;
                users.remove(this);
                idle.remove(this);
                toClose = real;
                real = null;
            } finally {
                lock.unlock();
            }
            if (toClose != null) {
                try {
                    toClose.close();
                } finally {
                    lock.lock();
                    try {
                        open--;
                    } finally {
                        lock.unlock();
                    }
                }
            }
        }
    }
}
