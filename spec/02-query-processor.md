# Module: Query Processor

Status: **Not yet designed** (stub)

## Purpose
Owns the query language and the lifecycle of a request from parsed input to
final merged result. Sits between the Client API Gateway and the per-shard
execution path (Index Manager / Math Engine / Storage Engine). Does not
itself perform distance computation or disk I/O — it plans and orchestrates.

## Responsibilities
- Define and parse the query grammar, including:
  - Key lookups: `GET <key>`, `PUT <key> <vector> [metadata]`, `DELETE <key>`.
  - Similarity search: `GET "<vector>" : <similarity_model> [TOP k] [WHERE <filter>]`.
- Validate queries (dimensionality matches collection, similarity model is
  supported, filter references valid metadata fields).
- Build a query plan: which shard(s) must be contacted (via the shard map
  from the Sharding & Partitioning Manager), whether metadata filters can
  be pushed down to the shard/index level.
- Fan out the plan to relevant shard leaders/replicas.
- Merge per-shard results (e.g. k-way merge of top-k similarity lists) into
  a single final result, respecting requested `TOP k` and ordering.
- Handle partial failures (a subset of shards unavailable) according to the
  configured consistency/availability tradeoff.

## Out of Scope
- Distance/similarity math itself (Mathematical Engine).
- Index structure and search algorithm internals (Index Manager).
- Shard placement/ownership decisions (Sharding & Partitioning Manager).

## Dependencies
- Sharding & Partitioning Manager (shard routing)
- Index Manager (per-shard search execution, via RPC)
- Mathematical Engine (for any processor-local computation, e.g. re-ranking
  merged results)
- Transport/RPC Layer (fan-out/fan-in)

## Open Questions
- Formal grammar (BNF/EBNF) for the query language.
- Filter language expressiveness (equality only vs. ranges/booleans).
- Scatter-gather fan-out strategy: query all shards vs. use routing hints
  (e.g. IVF cluster-aware routing to a subset of shards).
- Consistency model exposed per query (see also `07-replication-multiraft.md`).
- Client-facing pagination/streaming for large result sets.

## TODO
- [ ] Formal grammar definition.
- [ ] Query plan representation (IR).
- [ ] Fan-out/merge algorithm and failure semantics.
- [ ] Filter pushdown rules.
