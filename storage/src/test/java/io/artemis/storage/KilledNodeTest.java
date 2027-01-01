package io.artemis.storage;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005: the storage of a node as a program of its own, on the disk of this machine. */
class KilledNodeTest {

    private static final int REPLICAS = 4;

    private static NodeFixture node(Path data) {
        NodeFixture node = new NodeFixture(new SystemDisk(), new BackgroundThreads(3));
        node.data = data;
        node.settings = new Storage.Settings(LogSettings.DEFAULT, StoreSettings.DEFAULT);
        node.memory = new MemoryShares(32L << 20, 8L << 20, 8L << 20);
        return node;
    }

    private static ReplicaId id(int shard) {
        return new ReplicaId(shard, 1);
    }

    /** Writes to each replica in turn, flushes now and then, and prints each confirmed write. */
    static final class Writer {
        public static void main(String[] args) throws Exception {
            NodeFixture node = node(Path.of(args[0])).open();
            Replica[] replicas = new Replica[REPLICAS];
            for (int i = 0; i < REPLICAS; i++) {
                if (!node.storage.replicas().contains(id(i))) {
                    node.create(id(i));
                }
                replicas[i] = node.start(id(i));
            }
            for (long round = 1; ; round++) {
                for (int i = 0; i < REPLICAS; i++) {
                    long position = replicas[i].store().position() + 1;
                    NodeFixture.write(replicas[i], position);
                    System.out.println(i + " " + position);
                    System.out.flush();
                    if ((round + i * 13) % 50 == 0) {
                        replicas[i].log().notNeededBefore(replicas[i].store().flush() + 1);
                    }
                }
            }
        }
    }

    @Test
    @Timeout(120)
    void aNodeThatIsKilledLosesNoConfirmedWriteOfAnyReplica(@TempDir Path above) throws Exception {
        // TST-005 UC-1, REQ-009 AC9: four times on the same data
        Path data = above.resolve("data");
        long[] confirmed = new long[REPLICAS];
        for (int round = 1; round <= 4; round++) {
            Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx256m", "-cp", System.getProperty("java.class.path"), Writer.class.getName(), data.toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            int lines = 0;
            try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                for (String line = output.readLine(); line != null; line = output.readLine()) {
                    String[] parts = line.split(" ");
                    confirmed[Integer.parseInt(parts[0])] = Long.parseLong(parts[1]);
                    if (++lines == 300 * round + 7) {
                        assertThrows(DataDirectoryInUse.class, () -> {
                            NodeFixture second = node(data);
                            try {
                                second.open();
                            } finally {
                                second.background.close();
                            }
                        }, "U-36: another process has it");
                        process.destroyForcibly();
                    }
                }
            } finally {
                process.destroyForcibly();
            }
            process.waitFor();
            assertTrue(lines > 300 * round, "round " + round + " wrote " + lines);
            NodeFixture node = node(data).open();
            assertEquals(REPLICAS, node.storage.replicas().size());
            long[] found = new long[REPLICAS];
            for (int i = 0; i < REPLICAS; i++) {
                Replica replica = node.start(id(i));
                assertArrayEquals(NodeFixture.stateOf(id(i)), replica.log().readState());
                found[i] = replica.store().position();
                assertTrue(found[i] == confirmed[i] || found[i] == confirmed[i] + 1,
                        "replica " + i + ": " + confirmed[i] + " confirmed, " + found[i] + " found");
                NodeFixture.check(replica, found[i]);
            }
            System.out.println("UC-1: killed after " + lines + " writes, confirmed " + java.util.Arrays.toString(confirmed)
                    + ", found " + java.util.Arrays.toString(found));
            node.storage.close();
        }
    }

    @Test
    void theDataIsForTheUserOfTheNodeOnly(@TempDir Path above) throws Exception {
        // TST-005 S-4
        Assumptions.assumeTrue(above.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Path data = above.resolve("data");
        NodeFixture node = node(data).open().create(id(1));
        Replica replica = node.start(id(1));
        NodeFixture.write(replica, 1);
        replica.store().flush();
        try (var files = Files.walk(data)) {
            for (Path path : files.toList()) {
                String allowed = PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
                assertTrue(Set.of("rwx------", "rw-------").contains(allowed), path + " has " + allowed);
            }
        }
        node.storage.close();
    }
}
