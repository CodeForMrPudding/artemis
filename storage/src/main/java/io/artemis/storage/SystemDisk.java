package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * The disk of the machine.
 *
 * <p>Windows cannot sync a directory from Java. There a renamed file is synced again instead, which
 * does not promise that the rename survives a power loss, so production runs on Linux (DES-005).
 *
 * <p>An interrupted thread closes the file it is using (see {@link FileChannel}), and the operation
 * fails. Threads that use a log or a store are therefore not interrupted.
 */
final class SystemDisk implements Disk {

    private static final Set<PosixFilePermission> PRIVATE = Set.of(PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);

    /** The locks that this process holds. */
    private static final Set<Path> LOCKED = ConcurrentHashMap.newKeySet();

    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    @Override
    public File create(Path file) throws IOException {
        return new SystemFile(FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,
                StandardOpenOption.WRITE));
    }

    @Override
    public File open(Path file) throws IOException {
        return new SystemFile(FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE));
    }

    @Override
    public boolean exists(Path path) {
        return Files.exists(path);
    }

    @Override
    public List<String> list(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).toList();
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /** Only the user of this process may look into it, because it holds the data of clients (DES-005, Security). */
    @Override
    public void createDirectory(Path directory) throws IOException {
        Path above = directory.toAbsolutePath().getParent();
        if (above != null && Files.getFileStore(above).supportsFileAttributeView(PosixFileAttributeView.class)) {
            Files.createDirectory(directory, PosixFilePermissions.asFileAttribute(PRIVATE));
        } else {
            Files.createDirectory(directory);
        }
    }

    @Override
    public void makePrivate(Path directory) throws IOException {
        PosixFileAttributeView view = Files.getFileAttributeView(directory, PosixFileAttributeView.class);
        if (view != null && !PRIVATE.containsAll(view.readAttributes().permissions())) {
            view.setPermissions(PRIVATE);
        }
    }

    /**
     * On Linux, closing any channel of the file gives back the lock of the whole process. So nothing else opens it,
     * and {@link #LOCKED} keeps a second caller in this process away from it.
     */
    @Override
    public Lock lock(Path file) throws IOException {
        Path real = file.toAbsolutePath().getParent().toRealPath().resolve(file.getFileName());
        if (!LOCKED.add(real)) {
            return null;
        }
        FileChannel channel = null;
        boolean isLocked = false;
        try {
            channel = FileChannel.open(real, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            isLocked = channel.tryLock() != null;
        } finally {
            if (!isLocked) {
                try {
                    if (channel != null) {
                        channel.close();
                    }
                } finally {
                    LOCKED.remove(real);
                }
            }
        }
        if (!isLocked) {
            return null;
        }
        FileChannel held = channel;
        return () -> {
            try {
                held.close();
            } finally {
                LOCKED.remove(real);
            }
        };
    }

    @Override
    public void rename(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        if (WINDOWS && Files.isRegularFile(to)) {
            try (FileChannel renamed = FileChannel.open(to, StandardOpenOption.WRITE)) {
                renamed.force(true);
            }
        }
    }

    @Override
    public void link(Path file, Path name) throws IOException {
        Files.createLink(name, file);
    }

    @Override
    public void delete(Path file) throws IOException {
        Files.delete(file);
    }

    @Override
    public void syncDirectory(Path directory) throws IOException {
        if (WINDOWS) {
            return;
        }
        FileChannel channel;
        try {
            channel = FileChannel.open(directory, StandardOpenOption.READ);
        } catch (IOException e) {
            throw new NotOpened("the directory " + directory + " could not be opened", e);
        }
        try (channel) {
            channel.force(true);
        }
    }

    @Override
    public long freeBytes(Path path) throws IOException {
        return Files.getFileStore(path).getUsableSpace();
    }

    @Override
    public long totalBytes(Path path) throws IOException {
        return Files.getFileStore(path).getTotalSpace();
    }

    private record SystemFile(FileChannel channel) implements File {

        @Override
        public long size() throws IOException {
            return channel.size();
        }

        @Override
        public int read(MemorySegment target, long offset) throws IOException {
            ByteBuffer buffer = target.asByteBuffer();
            while (buffer.hasRemaining()) {
                if (channel.read(buffer, offset + buffer.position()) < 0) {
                    break;
                }
            }
            return buffer.position();
        }

        @Override
        public void write(MemorySegment source, long offset) throws IOException {
            ByteBuffer buffer = source.asByteBuffer();
            while (buffer.hasRemaining()) {
                channel.write(buffer, offset + buffer.position());
            }
        }

        @Override
        public void sync() throws IOException {
            channel.force(true);
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }
}
