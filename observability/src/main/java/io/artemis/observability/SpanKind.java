package io.artemis.observability;

/** The spans inside a request, by the names of DES-011. {@link Spans#startRequest} starts the outermost one. */
public enum SpanKind {

    QUERY_PLAN("query.plan"),
    QUERY_SHARD("query.shard"),
    REPLICATION_SEARCH("replication.search"),
    REPLICATION_READ("replication.read"),
    REPLICATION_WRITE("replication.write"),
    REPLICATION_COMMIT("replication.commit"),
    INDEX_SEARCH("index.search");

    private final String spanName;

    SpanKind(String spanName) {
        this.spanName = spanName;
    }

    String spanName() {
        return spanName;
    }
}
