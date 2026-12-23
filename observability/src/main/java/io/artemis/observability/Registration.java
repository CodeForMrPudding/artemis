package io.artemis.observability;

/** A gauge that is registered; closing it removes its series, for example when a replica leaves the node. */
public interface Registration extends AutoCloseable {

    @Override
    void close();
}
