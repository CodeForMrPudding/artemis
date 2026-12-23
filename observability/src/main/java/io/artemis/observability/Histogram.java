package io.artemis.observability;

/** A histogram of times of the catalogue (DES-011). Safe from several threads; never blocks. */
public interface Histogram {

    /**
     * Records one time, in nanoseconds. The metric shows seconds. A negative time, which a clock
     * that is read on two processors can give, counts as 0.
     */
    void record(long nanos);
}
