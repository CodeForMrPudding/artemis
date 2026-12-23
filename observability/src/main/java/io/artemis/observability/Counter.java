package io.artemis.observability;

/** A counter of the catalogue (DES-011). Safe from several threads; never blocks. */
public interface Counter {

    /** Adds one. */
    void increment();

    /**
     * Adds {@code amount}.
     *
     * @throws IllegalArgumentException when {@code amount} is negative
     */
    void add(long amount);
}
