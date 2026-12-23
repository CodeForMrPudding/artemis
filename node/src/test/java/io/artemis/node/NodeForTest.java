package io.artemis.node;

import org.slf4j.LoggerFactory;

/**
 * Runs the real {@code main} in a process of its own. A line on standard input ends it with
 * {@code System.exit}, which runs the shutdown hook as a stop signal does; Windows has no such signal.
 * {@code lines N} first logs N lines of 1,000 characters; {@code crash} first ends a thread with an exception.
 */
final class NodeForTest {

    private NodeForTest() {
    }

    /** A part of the node whose start ends with an error that is not an exception. */
    @io.micronaut.context.annotation.Requires(property = "test.start-error")
    @jakarta.inject.Singleton
    static final class FailingPart implements io.micronaut.context.event.ApplicationEventListener<
            io.micronaut.runtime.server.event.ServerStartupEvent> {

        @Override
        public void onApplicationEvent(io.micronaut.runtime.server.event.ServerStartupEvent event) {
            throw new NoClassDefFoundError("marker");
        }
    }

    public static void main(String[] args) throws Exception {
        Application.main(args);
        String command = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)).readLine();
        if (command.startsWith("lines ")) {
            for (int i = 0; i < Integer.parseInt(command.substring(6)); i++) {
                LoggerFactory.getLogger("io.artemis.node.Load").info("{} {}", i, "x".repeat(1_000));
            }
        }
        if (command.equals("crash")) {
            Thread thread = new Thread(() -> {
                throw new IllegalStateException("marker");
            }, "crashing");
            thread.start();
            thread.join();
        }
        System.exit(0);
    }
}
