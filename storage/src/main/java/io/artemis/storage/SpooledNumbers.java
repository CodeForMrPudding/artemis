package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Numbers for each row that go to the end of a block file, after what is written meanwhile. The first ones
 * stay in memory. When there are more, they go to a file of their own, so memory has a limit whatever the
 * number of rows. For one thread, the one that made it.
 */
final class SpooledNumbers implements AutoCloseable {

    /** What stays in memory: 1 MiB, the numbers of 131,072 rows. */
    static final int BUFFER = 1 << 20;

    private final Disk disk;
    private final Path path;
    private final Arena arena = Arena.ofConfined();
    private final MemorySegment buffer = arena.allocate(BUFFER, Long.BYTES);
    private final List<Integer> checksums = new ArrayList<>();
    private Disk.File file;
    private int buffered;

    /** @param path a name that is free, and that no later start takes for a complete file */
    SpooledNumbers(Disk disk, Path path) {
        this.disk = disk;
        this.path = path;
    }

    void add(long number) throws IOException {
        if (buffered == BUFFER) {
            if (file == null) {
                if (disk.exists(path)) {
                    disk.delete(path);
                }
                file = disk.create(path);
            }
            file.write(buffer, (long) checksums.size() * BUFFER);
            checksums.add(new Checksum().add(buffer).value());
            buffered = 0;
        }
        buffer.set(RecordCodec.I64, buffered, number);
        buffered += Long.BYTES;
    }

    /** Appends all numbers in their order. */
    void appendTo(BlockFileWriter target) throws IOException {
        MemorySegment part = checksums.isEmpty() ? null : arena.allocate(BUFFER, Long.BYTES);
        for (int i = 0; i < checksums.size(); i++) {
            int read = file.read(part, (long) i * BUFFER);
            if (read != BUFFER || new Checksum().add(part).value() != checksums.get(i)) {
                throw new IOException("the numbers written to " + path.getFileName() + " did not come back");
            }
            target.append(part);
        }
        target.append(buffer.asSlice(0, buffered));
    }

    @Override
    public void close() throws IOException {
        arena.close();
        if (file != null) {
            file.close();
            disk.delete(path);
        }
    }
}
