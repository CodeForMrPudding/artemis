package io.artemis.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Which files belong to a replica, and what the shard was at the flushed position (DES-005, Manifest).
 *
 * @param number rises with each new manifest
 * @param collection the collection of the shard, a number that the store only keeps
 * @param dimension the dimension of every vector, 0 for a shard without records or of events
 * @param low the smallest {@code order} of the shard, as an unsigned number
 * @param high the largest one, which still belongs to it
 * @param flushed the last position whose effect is in the segments
 * @param term the term of that entry, 0 when there is none
 * @param records the records at the flushed position
 * @param bytes their size (DES-013)
 * @param state bytes of {@code replication} at the flushed position, which the store does not read
 * @param segments the segments, in the order of their numbers
 * @param nextSegment no segment ever had this number or a later one
 * @param firstLogFile log files with a lower number do not belong to the replica
 */
record Manifest(long number, ReplicaId id, long collection, int dimension, long low, long high, long flushed,
                long term, long records, long bytes, byte[] state, List<Segment> segments, long nextSegment,
                long firstLogFile) {

    /** Bits for the most rows, the most of {@code replication}, and room for everything else. */
    static final VersionedFile.Kind KIND = new VersionedFile.Kind(0x4E414D53_4D545241L, 1, 128L << 20);

    static final int MOST_SEGMENTS = 1_000;
    static final int MOST_FILES = 64;
    static final long MOST_ROWS = 1L << 28;
    static final int MOST_STATE = 64 << 20;

    private static final int FIXED = 13 * Long.BYTES + Integer.BYTES;
    private static final int SEGMENT = 3 * Long.BYTES;
    private static final int FILE = 2 * Long.BYTES;

    /** One file of a segment. Its checksum is that of its header, which covers all others. */
    record File(BlockFileType type, long size, int checksum) {
    }

    /**
     * One segment.
     *
     * @param gone one bit for each row, set when the row is gone at the flushed position. It is not copied
     */
    record Segment(long number, long rows, List<File> files, long[] gone) {

        static int words(long rows) {
            return Math.toIntExact(rows + Long.SIZE - 1 >>> 6);
        }
    }

    Manifest {
        segments = List.copyOf(segments);
    }

    /** The same content under another number, with a log that begins with another file. */
    Manifest with(long otherNumber, long otherFirstLogFile) {
        return new Manifest(otherNumber, id, collection, dimension, low, high, flushed, term, records, bytes, state,
                segments, nextSegment, otherFirstLogFile);
    }

    /** What the store writes after {@code split} for one half of the range, at the position of that entry. */
    Manifest half(long otherNumber, ReplicaId of, long from, long to, long position, long ofEntry,
                  ShardStore.Usage inside, byte[] otherState, long otherFirstLogFile) {
        return new Manifest(otherNumber, of, collection, dimension, from, to, position, ofEntry, inside.records(),
                inside.bytes(), otherState, segments, nextSegment, otherFirstLogFile);
    }

    /**
     * The content of the file.
     *
     * @throws IOException when it is over a limit of {@link #decode}, which would then refuse it
     */
    byte[] encode() throws IOException {
        long rows = segments.stream().mapToLong(Segment::rows).sum();
        if (segments.size() > MOST_SEGMENTS || rows > MOST_ROWS || state.length > MOST_STATE) {
            throw new IOException("the manifest of " + id + " would have " + segments.size() + " segments, " + rows
                    + " rows and a state of " + state.length + " bytes, max is " + MOST_SEGMENTS + ", " + MOST_ROWS
                    + " and " + MOST_STATE);
        }
        long size = FIXED + state.length;
        for (Segment segment : segments) {
            size += SEGMENT + (long) segment.files().size() * FILE + (long) segment.gone().length * Long.BYTES;
        }
        ByteBuffer to = ByteBuffer.allocate(Math.toIntExact(size)).order(ByteOrder.LITTLE_ENDIAN);
        to.putLong(number).putLong(id.shard()).putLong(id.replica()).putLong(collection).putInt(dimension)
                .putInt(segments.size()).putLong(low).putLong(high).putLong(flushed).putLong(term).putLong(records)
                .putLong(bytes).putLong(nextSegment).putLong(firstLogFile);
        to.putInt(state.length);
        for (Segment segment : segments) {
            to.putLong(segment.number()).putLong(segment.rows()).putInt(segment.files().size()).putInt(0);
            for (File file : segment.files()) {
                to.putLong(file.size()).putInt(file.type().number).putInt(file.checksum());
            }
            for (long word : segment.gone()) {
                to.putLong(word);
            }
        }
        to.put(state);
        return to.array();
    }

    /**
     * Reads the content of a manifest and checks every number before it is used.
     *
     * @throws Damaged when a rule is broken
     */
    static Manifest decode(byte[] content, Path path) throws Damaged {
        ByteBuffer from = ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN);
        Reader reader = new Reader(from, path);
        reader.need(FIXED);
        long number = reader.atLeast(1, "number");
        long shard = reader.atLeast(0, "shard");
        long replica = reader.atLeast(0, "replica");
        long collection = from.getLong();
        int dimension = from.getInt();
        int count = from.getInt();
        long low = from.getLong();
        long high = from.getLong();
        reader.require(dimension >= 0 && dimension <= VectorRecord.MAX_DIMENSION, "dimension " + dimension);
        reader.require(count >= 0 && count <= MOST_SEGMENTS, "number of segments " + count);
        long flushed = reader.atLeast(0, "flushed position");
        long term = reader.atLeast(0, "term");
        long records = reader.atLeast(0, "number of records");
        long bytes = reader.atLeast(0, "number of bytes");
        long nextSegment = reader.atLeast(1, "next segment");
        long firstLogFile = reader.atLeast(1, "first log file");
        int stateSize = from.getInt();
        reader.require(stateSize >= 0 && stateSize <= MOST_STATE, "size of the state " + stateSize);
        List<Segment> segments = new ArrayList<>();
        long rowsInAll = 0;
        long before = 0;
        for (int i = 0; i < count; i++) {
            reader.need(SEGMENT);
            long segment = reader.atLeast(before + 1, "number of a segment");
            reader.require(segment < nextSegment, "next segment " + nextSegment); // So `before + 1` cannot overflow.
            long rows = reader.atLeast(1, "rows of a segment");
            int files = from.getInt();
            reader.require(from.getInt() == 0, "filler of a segment");
            rowsInAll = rows > MOST_ROWS ? Long.MAX_VALUE : rowsInAll + rows;
            reader.require(rowsInAll <= MOST_ROWS, "rows in all");
            reader.require(files >= 1 && files <= MOST_FILES, "number of files " + files);
            reader.need((long) files * FILE + (long) Segment.words(rows) * Long.BYTES);
            segments.add(new Segment(segment, rows, reader.files(files), reader.bits(rows)));
            before = segment;
        }
        reader.require(records <= rowsInAll, "number of records " + records);
        reader.require(from.remaining() == stateSize, "size of the state " + stateSize);
        byte[] state = new byte[stateSize];
        from.get(state);
        return new Manifest(number, new ReplicaId(shard, replica), collection, dimension, low, high, flushed, term,
                records, bytes, state, segments, nextSegment, firstLogFile);
    }

    /** Reads numbers, and says where a rule is broken. */
    private record Reader(ByteBuffer from, Path path) {

        void require(boolean holds, String what) throws Damaged {
            if (!holds) {
                throw new Damaged(path, VersionedFile.HEADER + (long) from.position(), what + " cannot be");
            }
        }

        void need(long size) throws Damaged {
            require(from.remaining() >= size, "its end");
        }

        long atLeast(long least, String what) throws Damaged {
            long value = from.getLong();
            require(value >= least, what + " " + value);
            return value;
        }

        List<File> files(int count) throws Damaged {
            List<File> files = new ArrayList<>();
            Set<BlockFileType> seen = EnumSet.noneOf(BlockFileType.class);
            for (int i = 0; i < count; i++) {
                long size = from.getLong();
                int number = from.getInt();
                BlockFileType type = Arrays.stream(BlockFileType.values()).filter(t -> t.number == number)
                        .findFirst().orElse(null);
                require(type != null && seen.add(type), "type of a file " + number);
                require(size >= BlockFormat.HEADER && size <= BlockFormat.fileSize(BlockFormat.LARGEST_CONTENT),
                        "size of a file " + size);
                files.add(new File(type, size, from.getInt()));
            }
            return List.copyOf(files);
        }

        long[] bits(long rows) throws Damaged {
            long[] bits = new long[Segment.words(rows)];
            for (int i = 0; i < bits.length; i++) {
                bits[i] = from.getLong();
            }
            int used = (int) (rows & Long.SIZE - 1);
            require(used == 0 || bits[bits.length - 1] >>> used == 0, "a bit after the last row");
            return bits;
        }
    }
}
