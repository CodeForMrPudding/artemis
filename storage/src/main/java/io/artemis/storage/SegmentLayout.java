package io.artemis.storage;

/** Where the parts of a row lie in the files of a segment (DES-005, Block files). */
final class SegmentLayout {

    private SegmentLayout() {
    }

    // `keys`: the `order` of each row, then for each row where its part in `records` starts.

    static long orderAt(long row) {
        return row * Long.BYTES;
    }

    static long startAt(long rows, long row) {
        return (rows + row) * Long.BYTES;
    }

    // `vectors`: vectors that never cross the end of a block, then the magnitude of each row.

    static int vectorsPerBlock(int dimension) {
        return dimension == 0 ? 0 : BlockFormat.BLOCK / (dimension * Float.BYTES);
    }

    static long vectorAt(int dimension, long row) {
        int perBlock = vectorsPerBlock(dimension);
        return row / perBlock * BlockFormat.BLOCK + row % perBlock * dimension * Float.BYTES;
    }

    /** Where the magnitudes start: after the last vector, at a multiple of 8. */
    static long magnitudesAt(int dimension, long rows) {
        return dimension == 0 || rows == 0 ? 0
                : RecordCodec.up8(vectorAt(dimension, rows - 1) + (long) dimension * Float.BYTES);
    }

    static long magnitudeAt(int dimension, long rows, long row) {
        return magnitudesAt(dimension, rows) + row * Long.BYTES;
    }

    /** The bytes of a row in `records`: its entry without the vector. */
    static long partSize(RecordView record) {
        return record.size() - RecordCodec.up8(4L * record.dimension());
    }
}
