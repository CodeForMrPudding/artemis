package io.artemis.storage;

import io.artemis.observability.Meters;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static io.artemis.storage.NodeFixture.FIRST;
import static io.artemis.storage.NodeFixture.SECOND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * REQ-015 AC1, the part of TST-011 F-1 for this module: the metrics of the storage have the names, labels and values
 * of DES-011.
 */
class StorageMetricsTest {

    private static final long SECOND_NANOS = 1_000_000_000L;

    private final Meters meters = new Meters();

    /** Each series of the storage with its value. */
    private Map<String, Double> scrape() {
        Map<String, Double> series = new TreeMap<>();
        for (String line : new String(meters.render(), StandardCharsets.UTF_8).split("\n")) {
            if (line.matches("artemis_(replica|cache|memory|disk|log_sync)_.*") && !line.contains("_bucket{")) {
                int space = line.lastIndexOf(' ');
                series.put(line.substring(0, space), Double.valueOf(line.substring(space + 1)));
            }
        }
        return series;
    }

    private static long sizeOnDisk(NodeFixture node, ReplicaId id) {
        return node.model().files().stream().filter(path -> !path.toString().endsWith(".tmp"))
                .filter(path -> path.startsWith(NodeFixture.directory(id).resolve("log"))
                        || path.startsWith(NodeFixture.directory(id).resolve("segments")))
                .mapToLong(path -> node.model().content(path).length).sum();
    }

    @Test
    void theValuesAreThoseOfTheStorage() throws Exception {
        NodeFixture node = NodeFixture.inMemory();
        node.metrics = new StorageMetrics(meters);
        node.open().create(FIRST, SECOND);
        assertEquals(0, scrape().keySet().stream().filter(name -> name.startsWith("artemis_replica")).count(),
                "no replica is started yet");
        Replica replica = node.start(FIRST);
        Replica other = node.start(SECOND);
        double before = scrape().get("artemis_log_sync_duration_seconds_count");
        int[] syncs = {0};
        node.model().failNext(1, (op, path) -> {
            syncs[0] += op == ModelDisk.Op.SYNC && path.getParent().getFileName().toString().equals("log") ? 1 : 0;
            return false;
        });
        for (int i = 1; i <= 30; i++) {
            NodeFixture.write(replica, i);
        }
        replica.store().flush();
        List<LogEntry> delete = List.of(StoreFixture.delete(1, "key-1"));
        replica.log().append(31, delete, 30, true);
        replica.store().apply(31, StoreFixture.applied(31, delete));
        node.clock().run();
        Map<String, Double> found = scrape();
        double measured = found.get("artemis_log_sync_duration_seconds_count") - before;
        assertTrue(measured >= 31 && measured < syncs[0], measured + " of " + syncs[0]
                + " syncs; those that prepare a file are left out, because no write waits for them");
        assertEquals(replica.store().usage().records(), found.get("artemis_replica_rows{shard=\"7\"}"));
        assertEquals(29, found.get("artemis_replica_rows{shard=\"7\"}"), "30 records, and one of them was deleted");
        assertEquals(0, found.get("artemis_replica_rows{shard=\"8\"}"));
        assertEquals(sizeOnDisk(node, FIRST), found.get("artemis_replica_bytes{shard=\"7\"}"));
        assertEquals(sizeOnDisk(node, SECOND), found.get("artemis_replica_bytes{shard=\"8\"}"));
        assertTrue(found.get("artemis_memory_bytes{pool=\"memtables\"}") > 0);
        assertTrue(found.get("artemis_memory_bytes{pool=\"log\"}") > 0);
        assertEquals(found.get("artemis_memory_bytes{pool=\"log\"}"), found.get("artemis_cache_bytes{cache=\"log\"}"));
        assertEquals(found.get("artemis_memory_bytes{pool=\"block_cache\"}"),
                found.get("artemis_cache_bytes{cache=\"block\"}"));

        // A read of the log from memory, and two scans: the first one fills the cache of blocks.
        replica.log().read(31, 1);
        for (int i = 0; i < 2; i++) {
            try (ShardView view = replica.store().view(Long.MAX_VALUE)) {
                ShardView.Scan scan = view.scan();
                while (scan.next() != null) {
                    // Each record once.
                }
            }
        }
        Map<String, Double> after = scrape();
        for (String file : new String[]{"keys", "records", "vectors"}) {
            BlockFileType type = BlockFileType.valueOf(file.toUpperCase(java.util.Locale.ROOT));
            String labels = "{cache=\"block\",file=\"" + file + "\",result=\"";
            assertEquals(node.storage.cache().hits(type),
                    after.get("artemis_cache_requests_total" + labels + "hit\"}"), file);
            assertEquals(node.storage.cache().misses(type),
                    after.get("artemis_cache_requests_total" + labels + "miss\"}"), file);
            assertTrue(node.storage.cache().hits(type) > 0 && node.storage.cache().misses(type) > 0, file);
        }
        assertTrue(after.get("artemis_cache_bytes{cache=\"block\"}") > 0);
        assertEquals(1, after.get("artemis_cache_requests_total{cache=\"log\",file=\"log\",result=\"hit\"}")
                - found.get("artemis_cache_requests_total{cache=\"log\",file=\"log\",result=\"hit\"}"));

        // The disk.
        assertEquals(1, after.get("artemis_disk_state{state=\"ok\"}"));
        node.model().free(1 << 20);
        node.clock().advance(2 * SECOND_NANOS);
        after = scrape();
        assertEquals(1 << 20, after.get("artemis_disk_free_bytes"));
        assertEquals(1, after.get("artemis_disk_state{state=\"full\"}"));
        assertEquals(0, after.get("artemis_disk_state{state=\"ok\"}"));
        assertEquals(0, after.get("artemis_disk_state{state=\"low\"}"));

        node.model().free(1L << 40);
        node.clock().advance(2 * SECOND_NANOS);

        // A replica that leaves takes its series along, and one that comes back has them again.
        NodeFixture.close(other);
        assertFalse(scrape().keySet().stream().anyMatch(name -> name.contains("shard=\"8\"")));
        other = node.start(SECOND);
        assertTrue(scrape().containsKey("artemis_replica_rows{shard=\"8\"}"));
        other = other.clear(77, NodeFixture.DIMENSION, 0, -1);
        assertFalse(scrape().containsKey("artemis_replica_rows{shard=\"8\"}"), "it was not started again");
        NodeFixture.begin(other);
        NodeFixture.write(other, 1);
        assertEquals(other.store().usage().records(), scrape().get("artemis_replica_rows{shard=\"8\"}"));
        node.storage.close();
        assertFalse(scrape().keySet().stream().anyMatch(name -> name.contains("shard=")));
        meters.close();
    }

    @Test
    void theWholeListIsThere() throws Exception {
        // DES-011, Metrics: the rows whose source is `storage`
        NodeFixture node = NodeFixture.inMemory();
        node.metrics = new StorageMetrics(meters);
        node.open().create(FIRST).start(FIRST);
        TreeSet<String> expected = new TreeSet<>();
        for (String file : new String[]{"keys", "records", "vectors"}) {
            expected.add("artemis_cache_requests_total{cache=\"block\",file=\"" + file + "\",result=\"hit\"}");
            expected.add("artemis_cache_requests_total{cache=\"block\",file=\"" + file + "\",result=\"miss\"}");
        }
        expected.add("artemis_cache_requests_total{cache=\"log\",file=\"log\",result=\"hit\"}");
        expected.add("artemis_cache_requests_total{cache=\"log\",file=\"log\",result=\"miss\"}");
        expected.add("artemis_cache_bytes{cache=\"block\"}");
        expected.add("artemis_cache_bytes{cache=\"log\"}");
        expected.add("artemis_memory_bytes{pool=\"memtables\"}");
        expected.add("artemis_memory_bytes{pool=\"log\"}");
        expected.add("artemis_memory_bytes{pool=\"block_cache\"}");
        expected.add("artemis_disk_free_bytes");
        expected.add("artemis_disk_state{state=\"ok\"}");
        expected.add("artemis_disk_state{state=\"low\"}");
        expected.add("artemis_disk_state{state=\"full\"}");
        expected.add("artemis_log_sync_duration_seconds_count");
        expected.add("artemis_log_sync_duration_seconds_sum");
        expected.add("artemis_replica_bytes{shard=\"7\"}");
        expected.add("artemis_replica_rows{shard=\"7\"}");
        TreeSet<String> found = new TreeSet<>(scrape().keySet());
        found.removeIf(name -> name.contains("pool=\"heap\"") || name.contains("pool=\"log_queue\""));
        assertEquals(expected, found);
        node.storage.close();
        meters.close();
    }

    @Test
    void aScrapeWaitsForNoLockAndReadsNoFile() throws Exception {
        // DES-011: a slow disk must not stop the scrape
        NodeFixture node = NodeFixture.inMemory();
        node.metrics = new StorageMetrics(meters);
        node.open().create(FIRST);
        Replica replica = node.start(FIRST);
        NodeFixture.write(replica, 1);
        Map<?, ?>[] during = {null};
        node.model().failNext(1, (op, path) -> {
            if (op == ModelDisk.Op.RENAME && during[0] == null) { // The store and its log are in the middle of it.
                during[0] = Map.of();
                Thread scraper = Thread.ofPlatform().start(() -> {
                    // The model disk has one lock for all, so a scrape that touched it would not end either.
                    during[0] = scrape();
                });
                try {
                    scraper.join(10_000);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                assertFalse(scraper.isAlive(), "the scrape waits for the disk or a lock");
            }
            return false;
        });
        replica.store().flush();
        assertTrue(during[0].size() > 15, String.valueOf(during[0]));
        node.storage.close();
        meters.close();
    }

    @Test
    void aReplicaStartsAlsoWithoutItsMetrics() throws Exception {
        // Two replicas of a shard are never on one node for long, but a start must not fail for a metric
        NodeFixture node = NodeFixture.inMemory();
        node.metrics = new StorageMetrics(meters);
        ReplicaId twin = new ReplicaId(FIRST.shard(), FIRST.replica() + 1);
        node.open().create(FIRST, twin);
        Replica first = node.start(FIRST);
        RecordingLogs.clear();
        Replica second = node.start(twin);
        NodeFixture.write(second, 1);
        NodeFixture.check(second, 1);
        assertTrue(RecordingLogs.lines().stream().anyMatch(line -> line.message().contains("is not shown")));
        NodeFixture.close(second);
        assertTrue(scrape().containsKey("artemis_replica_rows{shard=\"7\"}"), "those of the first one stay");
        NodeFixture.close(first);
        node.storage.close();
        meters.close();
    }

    @Test
    void openMeasuresWhatItOpens(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws IOException {
        StorageConfiguration configuration = new StorageConfiguration(directory.resolve("data").toString(), "per-write",
                "10", "1024");
        NodeFixture node = NodeFixture.inMemory();
        try (Storage storage = Storage.open(configuration, node.listener, meters)) {
            assertTrue(scrape().get("artemis_disk_free_bytes") > 0);
            assertEquals(storage.diskState().freeBytes(), scrape().get("artemis_disk_free_bytes"));
        }
        meters.close();
    }
}
