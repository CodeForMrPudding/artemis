package io.artemis.math;

import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/** Memory layouts of `math`: stored vectors are little-endian float32 (ADR-004). */
final class Layouts {

    /** One component of a stored vector, at any address. */
    static final ValueLayout.OfFloat F32 = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private Layouts() {
    }
}
