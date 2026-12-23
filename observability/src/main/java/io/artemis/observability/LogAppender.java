package io.artemis.observability;

import java.io.FileDescriptor;
import java.io.FileOutputStream;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;

/**
 * The appender that {@code logback.xml} of {@code node} names: it gives every event to the queue, whose
 * writer thread writes one JSON line for each to standard output (DES-011).
 */
public final class LogAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

    private LogQueue queue;

    @Override
    public void start() {
        queue = new LogQueue(new FileOutputStream(FileDescriptor.out), System::nanoTime);
        Logs.use(queue);
        super.start();
    }

    @Override
    protected void append(ILoggingEvent event) {
        append(event, queue);
    }

    /** The work of the calling thread; a line that pressure would drop is not even made. */
    static void append(ILoggingEvent event, LogQueue queue) {
        if (queue.underPressure(event.getLevel())) {
            queue.countPressed(event.getLevel());
        } else {
            queue.add(LogLine.of(event));
        }
    }

    @Override
    public void stop() {
        if (isStarted()) {
            super.stop();
            queue.close();
        }
    }
}
