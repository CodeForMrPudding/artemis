package io.artemis.node;

import org.slf4j.LoggerFactory;

/**
 * Runs the real {@code main} in a process of its own. A line on standard input ends it with
 * {@code System.exit}, which runs the shutdown hook as a stop signal does; Windows has no such signal.
 * {@code lines N} first logs N lines of 1,000 characters.
 */
final class NodeForTest {

    private NodeForTest() {
    }

    public static void main(String[] args) throws Exception {
        Application.main(args);
        String command = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)).readLine();
        if (command.startsWith("lines ")) {
            for (int i = 0; i < Integer.parseInt(command.substring(6)); i++) {
                LoggerFactory.getLogger("io.artemis.node.Load").info("{} {}", i, "x".repeat(1_000));
            }
        }
        System.exit(0);
    }
}
