package io.artemis.storage;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import static io.artemis.storage.NodeFixture.FIRST;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TST-005 I-8: checkpoints of `index`, written through the store. */
class CheckpointFileTest {

    private static final Path PATH = NodeFixture.directory(FIRST).resolve("index").resolve("checkpoint");
    private static final Path UNFINISHED = PATH.resolveSibling("checkpoint.tmp");

    /** Of two blocks. */
    private static byte[] content(int seed) {
        byte[] bytes = new byte[BlockFormat.BLOCK + 1_000 * seed];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    private static void write(ShardStore store, int seed) throws IOException {
        MemorySegment bytes = MemorySegment.ofArray(content(seed));
        try (CheckpointFile file = store.checkpointFile()) {
            file.append(bytes.asSlice(0, 50_000));
            file.append(bytes.asSlice(50_000));
            file.finish();
        }
    }

    private static byte[] read(NodeFixture node) throws IOException {
        try (BlockFile file = BlockFile.open(node.disk, node.background, PATH, BlockFileType.CHECKPOINT)) {
            MemorySegment block = Arena.ofAuto().allocate(BlockFormat.BLOCK, Long.BYTES);
            byte[] all = new byte[(int) file.contentSize()];
            for (int i = 0; i < file.blocks(); i++) {
                file.read(i, block);
                MemorySegment.copy(block, ValueLayout.JAVA_BYTE, 0, all, i * BlockFormat.BLOCK, file.length(i));
            }
            return all;
        }
    }

    @Test
    void aCheckpointIsReplacedWholeOrNotAtAll() throws Exception {
        // TST-005 I-8: a stop at each step of the first checkpoint and of the next one
        for (int old = 0; old <= 1; old++) {
            NodeFixture before = NodeFixture.inMemory().open().create(FIRST);
            Replica replica = before.start(FIRST);
            NodeFixture.write(replica, 1);
            if (old == 1) {
                write(replica.store(), 1);
            }
            before.storage.close();
            int[] found = new int[2];
            int stop = 0;
            for (boolean isDone = false; !isDone; stop++) {
                NodeFixture node = NodeFixture.on(before.model().afterKill()).open();
                ShardStore store = node.start(FIRST).store();
                node.model().stopBefore(node.model().steps().size() + stop + 1);
                try {
                    write(store, 2);
                    isDone = true;
                } catch (ModelDisk.Stopped e) {
                    // The program ends here.
                }
                found[check(node.model().afterKill(), old, "killed before step " + stop, isDone)]++;
                for (BitSet kept : ModelDisk.combinations(node.model().openChoices(), 256, new Random(stop))) {
                    found[check(node.model().afterPowerLoss(kept), old, "step " + stop + ", kept " + kept, isDone)]++;
                }
            }
            System.out.println("I-8: " + (stop - 1) + " stops, " + found[0] + " disks without the new checkpoint and "
                    + found[1] + " with it");
            assertTrue(stop > 6 && found[0] > 0 && found[1] > 0);
        }
    }

    private static int check(ModelDisk disk, int old, String what, boolean isDone) throws IOException {
        NodeFixture node = NodeFixture.on(disk).open();
        NodeFixture.check(node.start(FIRST), 1);
        node.clock().run();
        assertFalse(disk.exists(UNFINISHED), what);
        if (!disk.exists(PATH)) {
            assertEquals(0, old, what + ": the old one is gone");
            assertFalse(isDone, what + ": the new one is gone");
            return 0;
        }
        byte[] content = read(node);
        boolean isNew = content.length == content(2).length;
        assertArrayEquals(content(isNew ? 2 : 1), content, what);
        assertTrue(isNew || old == 1 && !isDone, what);
        write(node.open.get(FIRST).store(), 3); // And the next one can be written.
        assertArrayEquals(content(3), read(node), what);
        return isNew ? 1 : 0;
    }

    @Test
    void eachOperationOfACheckpointFails() throws Exception {
        // TST-005 I-1, I-8: the store goes on, and the same call works later
        int cases = 0;
        for (int step = 0; ; step++) {
            NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
            Replica replica = node.start(FIRST);
            write(replica.store(), 1);
            int[] left = {step};
            node.model().failNext(1, (op, path) -> path.toString().contains("index") && left[0]-- == 0);
            try {
                write(replica.store(), 2);
                if (left[0] >= 0) {
                    break;
                }
            } catch (IOException e) {
                assertArrayEquals(content(read(node).length == content(1).length ? 1 : 2), read(node));
            }
            cases++;
            assertFalse(node.model().exists(UNFINISHED), "step " + step);
            NodeFixture.write(replica, 1);
            write(replica.store(), 3);
            assertArrayEquals(content(3), read(node));
            NodeFixture.check(replica, 1);
            assertEquals(List.of(), node.told);
            node.storage.close();
            assertEquals(0, node.model().openFiles());
        }
        assertTrue(cases >= 5, cases + " cases");
    }

    @Test
    void oneCheckpointAtATime() throws Exception {
        // TST-005 I-8, REQ-009 AC6
        NodeFixture node = NodeFixture.inMemory().open().create(FIRST);
        ShardStore store = node.start(FIRST).store();
        CheckpointFile first = store.checkpointFile();
        assertThrows(IllegalStateException.class, store::checkpointFile);
        first.append(MemorySegment.ofArray(content(1)));
        first.close(); // Given up.
        first.close();
        assertFalse(node.model().exists(PATH));
        assertFalse(node.model().exists(UNFINISHED));
        CheckpointFile second = store.checkpointFile();
        first.close(); // It ends nothing but itself.
        assertThrows(IllegalStateException.class, store::checkpointFile);
        second.append(MemorySegment.ofArray(content(2)));
        store.close();
        assertThrows(IllegalStateException.class, second::finish, "its directory may belong to another store");
        second.close();
        assertFalse(node.model().exists(PATH));
        assertThrows(IllegalStateException.class, store::checkpointFile);
        node.storage.close();
        assertEquals(0, node.model().openFiles());
    }
}
