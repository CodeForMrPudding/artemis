# Module: Transport / RPC Layer

Status: **Not yet designed** (stub)

## Purpose
Cross-cutting networking substrate used by every other module for
inter-node communication: Raft RPCs, shard-to-shard traffic,
gateway-to-shard routing, and cluster membership/health protocols. Owns
connection management, serialization, retries/backoff, and transport
security.

## Responsibilities
- Define the inter-node RPC protocol (framing, serialization format).
- Connection pooling/reuse between nodes.
- Retry, timeout, and backoff policies for RPCs, with distinctions between
  idempotent and non-idempotent operations.
- TLS transport encryption and node-to-node authentication (mutual TLS or
  equivalent), in coordination with the Security module.
- Backpressure/flow control to avoid overwhelming a node during high load
  or large data transfers (e.g. snapshot streaming during rebalancing).

## Out of Scope
- What the RPCs mean semantically (owned by the calling module — Raft
  semantics belong to the Replication Layer, etc.).
- AuthZ policy decisions (Security module) — this layer enforces the
  transport-level authentication, not authorization logic.

## Dependencies
- Security (certificates/keys for mTLS, if used)

## Open Questions
- Serialization format (Protobuf, FlatBuffers, custom binary) — vectors are
  large and numerous, so encoding efficiency matters.
- Whether to build on an existing RPC framework (e.g. gRPC) vs. a custom
  lightweight protocol for inter-node traffic specifically (separate from
  the client-facing protocol in the Client API Gateway).
- Streaming support for large payloads (snapshot transfer, bulk scatter-
  gather results).

## TODO
- [ ] Choose serialization format.
- [ ] Choose/justify RPC framework vs. custom protocol.
- [ ] Define retry/backoff policy per RPC category.
- [ ] Define streaming protocol for snapshots/large transfers.
