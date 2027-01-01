package io.artemis.storage;

/** What a block file holds (DES-005, Block files). The number stands in the file and never changes. */
public enum BlockFileType {
    KEYS(1),
    RECORDS(2),
    VECTORS(3),
    CHECKPOINT(4);

    final int number;

    BlockFileType(int number) {
        this.number = number;
    }

    /** The name of the file in the directory of its segment. */
    String fileName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
