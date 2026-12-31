package io.artemis.storage;

import java.io.EOFException;
import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/** Reads that try once more, as DES-005 asks (Failure handling). */
final class CheckedRead {

    /** How long a failed read waits before its only second try. */
    static final long RETRY_NANOS = 100_000_000L;

    private CheckedRead() {
    }

    /**
     * Fills {@code target} from {@code offset} of the file.
     *
     * @throws Damaged when both tries fail, or the file ends too early
     * @throws NotOpened when the file was closed meanwhile and could not be opened again; this is not damage
     * @throws NoSuchFileException when it was closed meanwhile and then deleted; the caller knows whether that
     *     is damage
     */
    static void fill(Disk.File file, Path path, Background background, MemorySegment target, long offset)
            throws IOException {
        try {
            fillOnce(file, target, offset);
        } catch (NotOpened | NoSuchFileException e) {
            throw e;
        } catch (IOException first) {
            background.pause(RETRY_NANOS);
            try {
                fillOnce(file, target, offset);
            } catch (NotOpened | NoSuchFileException e) {
                e.addSuppressed(first);
                throw e;
            } catch (IOException second) {
                second.addSuppressed(first);
                throw new Damaged(path, offset, "it could not be read twice", second);
            }
        }
    }

    private static void fillOnce(Disk.File file, MemorySegment target, long offset) throws IOException {
        int read = file.read(target, offset);
        if (read < target.byteSize()) {
            throw new EOFException("the file ends at byte " + (offset + read));
        }
    }
}
