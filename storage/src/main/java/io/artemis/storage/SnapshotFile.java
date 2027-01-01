package io.artemis.storage;

/**
 * One file of a {@link Snapshot}.
 *
 * @param segment the number of its segment on the sender. It names the file, and no name of a file is ever sent
 * @param type which file of the segment it is
 * @param size its bytes
 * @param checksum the checksum of its header, which covers everything else in it
 */
public record SnapshotFile(long segment, BlockFileType type, long size, int checksum) {
}
