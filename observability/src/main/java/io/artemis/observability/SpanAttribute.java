package io.artemis.observability;

/** The attributes of the spans of DES-011. Collections and shards appear by id, never by name. */
public enum SpanAttribute {

    REQUEST_ID("request_id"),
    COLLECTION_ID("collection_id"),
    RESULT_CODE("result_code"),
    STATEMENT_KIND("statement_kind"),
    SHARD_COUNT("shard_count"),
    SHARD_ID("shard_id"),
    EPOCH("epoch"),
    NODE_ASKED("node_asked"),
    ATTEMPT("attempt"),
    OUTCOME("outcome"),
    READ_INDEX("read_index"),
    LOG_POSITION("log_position"),
    ENTRIES("entries"),
    MAJORITY_NANOS("majority_nanos"),
    SEGMENTS("segments"),
    COMPARISONS("comparisons"),
    MODE("mode");

    private final String key;

    SpanAttribute(String key) {
        this.key = key;
    }

    String key() {
        return key;
    }
}
