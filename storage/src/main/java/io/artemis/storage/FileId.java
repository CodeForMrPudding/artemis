package io.artemis.storage;

import java.security.SecureRandom;

/** The random 128 bits that name a block file for good, also after it was linked into another replica. */
record FileId(long high, long low) {

    private static final SecureRandom RANDOM = new SecureRandom();

    static FileId random() {
        return new FileId(RANDOM.nextLong(), RANDOM.nextLong());
    }
}
