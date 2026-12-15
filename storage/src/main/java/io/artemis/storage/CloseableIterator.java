package io.artemis.storage;

import java.util.Iterator;

/**
 * An iterator that holds resources (open files, pinned state) until closed.
 * Always use it in try-with-resources.
 */
public interface CloseableIterator<T> extends Iterator<T>, AutoCloseable {

    @Override
    void close();
}
