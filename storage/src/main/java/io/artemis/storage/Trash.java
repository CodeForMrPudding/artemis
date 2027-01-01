package io.artemis.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deletes what nobody needs any more. What cannot be deleted now moves to the directory {@code trash/} of the node
 * and is tried again each minute, and at the next start (DES-005, Failure handling). Safe for any number of threads.
 */
final class Trash {

    private static final Logger LOG = LoggerFactory.getLogger(Trash.class);

    static final String DIRECTORY = "trash";
    private static final long RETRY_NANOS = 60_000_000_000L;

    private final Disk disk;
    private final Background background;
    private final Path directory;
    private final AtomicLong nextName = new AtomicLong(1);
    private final AtomicBoolean isPlanned = new AtomicBoolean();
    private volatile boolean isOver;

    Trash(Disk disk, Background background, Path directory) {
        this.disk = disk;
        this.background = background;
        this.directory = directory;
    }

    /** Takes over what an earlier run left here, and deletes it in the background. */
    void start() throws IOException {
        List<String> names = disk.list(directory);
        names.stream().filter(LogFormat::isNumber).mapToLong(Long::parseLong).max()
                .ifPresent(largest -> nextName.accumulateAndGet(largest + 1, Math::max)); // A move would replace a file.
        if (!names.isEmpty()) {
            emptySoon();
        }
    }

    /** Begins no other deletion. */
    void end() {
        isOver = true;
    }

    /** Deletes a file or an empty directory if it is there. The caller need not know when that fails. */
    void delete(Path file) {
        try {
            if (disk.exists(file)) {
                disk.delete(file);
            }
        } catch (IOException e) {
            setAside(file, e);
        }
    }

    /** The same for a directory with everything in it. */
    void deleteTree(Path tree) {
        List<String> names;
        try {
            if (!disk.exists(tree)) {
                return;
            }
            names = disk.list(tree);
        } catch (NotDirectoryException | NoSuchFileException e) {
            names = List.of(); // It is a file.
        } catch (IOException e) {
            setAside(tree, e);
            return;
        }
        names.forEach(name -> deleteTree(tree.resolve(name)));
        delete(tree);
    }

    private void setAside(Path file, IOException cause) {
        try {
            move(file);
            LOG.warn("{} could not be deleted. It was moved to {}, and is tried again each minute.", file, directory,
                    cause);
        } catch (IOException e) {
            cause.addSuppressed(e);
            LOG.warn("{} could not be deleted or moved to {}. It stays until the next start.", file, directory, cause);
        }
    }

    /** Moves a file or a directory here, and deletes it in the background. The caller syncs both directories. */
    void move(Path file) throws IOException {
        disk.rename(file, directory.resolve(Long.toString(nextName.getAndIncrement())));
        emptyLater(RETRY_NANOS);
    }

    Path directory() {
        return directory;
    }

    void emptySoon() {
        background.execute(this::empty);
    }

    private void emptyLater(long nanos) {
        if (isPlanned.compareAndSet(false, true)) {
            background.schedule(() -> {
                isPlanned.set(false);
                empty();
            }, nanos);
        }
    }

    private void empty() {
        boolean isEmpty = true;
        try {
            List<String> names = disk.list(directory);
            // After the list, so it covers each name: a power loss could otherwise bring half of it back to its place.
            disk.syncDirectory(directory);
            for (String name : names) {
                isEmpty &= deleteForGood(directory.resolve(name));
            }
        } catch (IOException e) {
            LOG.warn("The directory {} could not be read or synced. It is tried again in a minute.", directory, e);
            isEmpty = false;
        }
        if (!isEmpty && !isOver) {
            emptyLater(RETRY_NANOS);
        }
    }

    /** Whether nothing is left of it. */
    private boolean deleteForGood(Path path) {
        if (isOver) {
            return false;
        }
        try {
            List<String> inside;
            try {
                inside = disk.list(path);
            } catch (NotDirectoryException | NoSuchFileException e) {
                inside = List.of();
            }
            boolean isEmpty = true;
            for (String name : inside) {
                isEmpty &= deleteForGood(path.resolve(name)); // The others go all the same, and give room.
            }
            if (isEmpty && disk.exists(path)) {
                disk.delete(path);
            }
            return isEmpty;
        } catch (IOException e) {
            LOG.debug("{} still cannot be deleted.", path, e);
            return false;
        }
    }
}
