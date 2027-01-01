package io.artemis.observability;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every metric of DES-011, with its type, its labels and the values each label may take. A label
 * value comes from a fixed list here, or is a shard id; it is never text from a client.
 */
final class MetricCatalogue {

    enum Type {
        COUNTER, GAUGE, HISTOGRAM
    }

    /** A label and its values; {@code null} values mean a shard id. */
    record Label(String name, Set<String> values) {

        boolean allows(String value) {
            return values == null ? isShardId(value) : values.contains(value);
        }

        /** Shard ids are counted up from 0 (DES-009): decimal digits of a long, without zeros in front. */
        private static boolean isShardId(String value) {
            int n = value.length();
            if (n == 0 || n > 19 || n > 1 && value.charAt(0) == '0') {
                return false;
            }
            for (int i = 0; i < n; i++) {
                if (value.charAt(i) < '0' || value.charAt(i) > '9') {
                    return false;
                }
            }
            return n < 19 || value.compareTo("9223372036854775807") <= 0;
        }
    }

    record Family(String name, Type type, String help, List<Label> labels) {

        /** Whether the family has a series for each replica, and is left out above the limit (DES-011). */
        boolean perShard() {
            return labels.stream().anyMatch(label -> label.values() == null);
        }
    }

    /** The operations of UX-001 and UX-002. */
    static final Set<String> OPERATIONS = Set.of(
            "CreateCollection", "DescribeCollection", "ListCollections", "GetMyPermissions", "ListPermissions",
            "DropCollection", "Put", "Get", "Delete", "Search", "Query", "GetClusterStatus",
            "DecommissionNode", "CancelDecommission",
            "RemoveNode", "CreateCredential", "ListCredentials", "RevokeCredential", "GrantPermission",
            "RevokePermission", "SetRateLimit", "SetRequestQuota", "SetStorageQuota", "ListStorageQuotas",
            "ReadAuditLog");

    /** The error codes of UX-001 and UX-002, and OK. */
    static final Set<String> CODES = Set.of(
            "OK", "COLLECTION_EXISTS", "COLLECTION_NOT_FOUND", "CREDENTIAL_EXISTS", "CREDENTIAL_NOT_FOUND",
            "DECOMMISSION_WOULD_UNDER_REPLICATE", "DIMENSION_MISMATCH", "INTERNAL", "INVALID_ARGUMENT",
            "INVALID_COLLECTION_NAME", "INVALID_DIMENSION", "INVALID_KEY", "INVALID_PERMISSION", "INVALID_TOP_K",
            "LAST_CLUSTER_ADMIN", "METADATA_TOO_LARGE", "NODE_NOT_DOWN", "NODE_NOT_FOUND", "NODE_NOT_UP",
            "NON_FINITE_COMPONENT", "OVERLOADED", "PAYLOAD_TOO_LARGE", "PERMISSION_DENIED", "RATE_LIMITED",
            "REMOVAL_WOULD_LOSE_DATA", "REQUEST_QUOTA_EXCEEDED", "REQUEST_TOO_LARGE", "RESPONSE_TOO_LARGE",
            "STATEMENT_TOO_LARGE", "STORAGE_QUOTA_EXCEEDED", "SYNTAX_ERROR", "TIMEOUT", "UNAUTHENTICATED",
            "UNAVAILABLE", "UNKNOWN_METRIC", "ZERO_VECTOR");

    /** The connections between two nodes (DES-010). */
    private static final Set<String> PEER_CONNECTIONS = Set.of("control", "entries", "requests", "bulk");

    /** The checks of DES-010 and DES-007 that refuse or drop a message (proposed, CR-010). */
    private static final Set<String> PEER_REASONS = Set.of(
            "wrong_cluster", "not_member", "old_start", "bad_start", "old_records", "too_large", "queue_full",
            "wrong_sender", "wrong_epoch", "bad_message");

    /** The upper edges of the buckets of every histogram, in nanoseconds (DES-011). */
    static final long[] BUCKETS_NANOS = {
            25_000L, 50_000L, 100_000L, 250_000L, 500_000L, 1_000_000L, 1_500_000L, 2_000_000L, 3_000_000L,
            4_000_000L, 6_000_000L, 10_000_000L, 20_000_000L, 50_000_000L, 100_000_000L, 500_000_000L,
            1_000_000_000L, 5_000_000_000L, 30_000_000_000L, 60_000_000_000L, 600_000_000_000L};

    /** Every family, by name, in the order of DES-011. */
    static final Map<String, Family> FAMILIES = byName(
            family("artemis_requests_total", Type.COUNTER, "Requests ended, by operation and code",
                    label("operation", OPERATIONS),
                    label("code", CODES)),
            family("artemis_request_duration_seconds", Type.HISTOGRAM,
                    "Time from the arrival of a request to its answer",
                    label("operation", OPERATIONS)),
            family("artemis_requests_in_flight", Type.GAUGE, "Requests under way"),
            family("artemis_replicas", Type.GAUGE, "Replicas on this node, by role and state",
                    label("role", "leader", "follower", "learner"),
                    label("state", "opening", "whole", "unproven", "new", "damaged", "offline")),
            family("artemis_replica_bytes", Type.GAUGE, "Bytes on disk of the replica", shard()),
            family("artemis_replica_rows", Type.GAUGE, "Visible records of the replica", shard()),
            family("artemis_replication_lag_entries", Type.GAUGE,
                    "On a leader, entries between its last one and its slowest follower", shard()),
            family("artemis_replication_apply_lag_seconds", Type.GAUGE,
                    "Age of the oldest committed entry not yet applied", shard()),
            family("artemis_rebalance_moves", Type.GAUGE,
                    "Plans under way, on the node that leads the cluster records",
                    label("kind", "replace", "move", "add", "remove", "continue", "split")),
            family("artemis_index_jobs_waiting", Type.GAUGE, "Rebuilds that wait for memory or threads"),
            family("artemis_index_tail_rows", Type.GAUGE, "Rows that count but are not yet in the graph", shard()),
            family("artemis_index_memory_bytes", Type.GAUGE, "Memory of the live graph of the shard", shard()),
            family("artemis_index_vectors_on_disk", Type.GAUGE,
                    "1 when the full vectors of the shard are not in memory", shard()),
            family("artemis_writes_held_seconds", Type.HISTOGRAM, "Time a write waited at the tail limit"),
            family("artemis_reads_without_lease_total", Type.COUNTER,
                    "Reads and searches that used a read index because no lease held"),
            family("artemis_search_hedges_total", Type.COUNTER,
                    "Parts of strong searches sent to a follower after the hedge delay"),
            family("artemis_cache_requests_total", Type.COUNTER,
                    "Lookups in the caches, by type of file and result",
                    label("cache", "block", "log"),
                    label("file", "keys", "records", "vectors", "log"),
                    label("result", "hit", "miss")),
            family("artemis_cache_bytes", Type.GAUGE, "Bytes held by each cache",
                    label("cache", "block", "log")),
            family("artemis_memory_bytes", Type.GAUGE, "Memory by its parts",
                    label("pool", "memtables", "log", "index", "block_cache", "heap", "log_queue")),
            family("artemis_disk_free_bytes", Type.GAUGE, "Free space on the disk of the data directory"),
            family("artemis_disk_state", Type.GAUGE, "1 for the current state of the disk",
                    label("state", "ok", "low", "full")),
            family("artemis_log_sync_duration_seconds", Type.HISTOGRAM, "Time of one sync of the log of a shard"),
            family("artemis_shard_search_duration_seconds", Type.HISTOGRAM, "Time of one search on one replica"),
            family("artemis_lease_valid", Type.GAUGE, "1 while the node holds its serving lease"),
            family("artemis_node_ready", Type.GAUGE, "1 while readiness answers 200"),
            family("artemis_cluster_shards", Type.GAUGE,
                    "Shards by state, on the node that leads the cluster records",
                    label("state", "healthy", "under_replicated", "unavailable", "damaged")),
            family("artemis_cluster_members", Type.GAUGE,
                    "Members by state, on the node that leads the cluster records",
                    label("state", "joining", "up", "down", "leaving")),
            family("artemis_peer_messages_refused_total", Type.COUNTER,
                    "Messages between nodes refused or dropped by a check",
                    label("kind", PEER_CONNECTIONS),
                    label("reason", PEER_REASONS)),
            family("artemis_peer_connections", Type.GAUGE, "Connections to other nodes, by kind",
                    label("kind", PEER_CONNECTIONS)),
            family("artemis_client_connections", Type.GAUGE, "Open client connections"),
            family("artemis_audit_events_waiting", Type.GAUGE,
                    "Events in the local file that the audit shard does not hold yet"),
            family("artemis_audit_events_counted_total", Type.COUNTER,
                    "Failures counted instead of written to the audit log",
                    label("reason", "combined", "storage_unavailable", "file_unwritable")),
            family("artemis_certificate_expiry_timestamp_seconds", Type.GAUGE,
                    "When the certificate of the node ends, in Unix seconds"),
            family("artemis_math_kernel", Type.GAUGE, "1 for the distance implementation in use",
                    label("width", "512", "256", "128", "plain")),
            family("artemis_math_fallbacks_total", Type.COUNTER, "Scores computed in float64 instead of float32"),
            family("artemis_log_lines_dropped_total", Type.COUNTER, "Log lines dropped, by level and reason",
                    label("level", "ERROR", "WARN", "INFO", "DEBUG", "TRACE"),
                    label("reason", "pressure", "lines", "bytes")),
            family("artemis_trace_spans_dropped_total", Type.COUNTER,
                    "Spans dropped because the queue was full or the endpoint failed"));

    private MetricCatalogue() {
    }

    private static Family family(String name, Type type, String help, Label... labels) {
        return new Family(name, type, help, List.of(labels));
    }

    private static Label label(String name, String... values) {
        return new Label(name, Set.of(values));
    }

    private static Label label(String name, Set<String> values) {
        return new Label(name, values);
    }

    private static Label shard() {
        return new Label("shard", null);
    }

    private static Map<String, Family> byName(Family... families) {
        Map<String, Family> map = new LinkedHashMap<>();
        Arrays.stream(families).forEach(family -> map.put(family.name(), family));
        return Collections.unmodifiableMap(map);
    }
}
