package io.artemis.storage;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A snapshot as it goes from one node to another, kept in memory. Tests change it on the way. */
record SentSnapshot(byte[] manifest, Map<SnapshotFile, byte[]> files, List<LogEntry> entries) {

    /** Reads everything in pieces of this size. */
    static SentSnapshot of(StoreFixture leader, int piece) throws IOException {
        try (Snapshot snapshot = leader.store.openSnapshot()) {
            return of(snapshot, piece, List.copyOf(leader.entries));
        }
    }

    static SentSnapshot of(Snapshot snapshot, int piece, List<LogEntry> entries) throws IOException {
        Map<SnapshotFile, byte[]> files = new LinkedHashMap<>();
        for (SnapshotFile file : snapshot.files()) {
            byte[] bytes = new byte[Math.toIntExact(file.size())];
            int at = 0;
            while (at < bytes.length) {
                int read = snapshot.read(file, at,
                        MemorySegment.ofArray(bytes).asSlice(at, Math.min(piece, bytes.length - at)));
                if (read < 1) {
                    throw new IllegalStateException("nothing was read at " + at);
                }
                at += read;
            }
            files.put(file, bytes);
        }
        return new SentSnapshot(snapshot.manifest(), files, entries);
    }

    /** Sends everything in pieces of this size, and does not finish. */
    SnapshotTarget write(ShardStore to, int piece) throws IOException {
        return write(to, piece, Integer.MAX_VALUE);
    }

    /** Sends at most this many pieces. */
    SnapshotTarget write(ShardStore to, int piece, int most) throws IOException {
        SnapshotTarget target = to.receiveSnapshot(manifest);
        try {
            send(target, piece, most);
        } catch (IOException | RuntimeException | Error e) {
            target.close();
            throw e;
        }
        return target;
    }

    private void send(SnapshotTarget target, int piece, int most) throws IOException {
        int pieces = 0;
        for (Map.Entry<SnapshotFile, byte[]> file : files.entrySet()) {
            for (int at = 0; at < file.getValue().length && pieces < most; at += piece, pieces++) {
                target.write(file.getKey(), at, MemorySegment.ofArray(file.getValue())
                        .asSlice(at, Math.min(piece, file.getValue().length - at)));
            }
        }
    }

    int pieces(int piece) {
        return files.values().stream().mapToInt(bytes -> (bytes.length + piece - 1) / piece).sum();
    }
}
