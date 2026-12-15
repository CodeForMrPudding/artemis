# Module: Client API Gateway

Status: **Not yet designed** (stub)

## Purpose
Front door for all client traffic into the cluster. Terminates client
connections, authenticates/authorizes requests, applies rate limiting and
quotas, and forwards parsed requests to the Query Processor. Stateless —
any gateway instance can serve any client, so it scales horizontally behind
a load balancer.

## Responsibilities
- Accept client connections over the chosen wire protocol(s) (e.g. gRPC
  and/or HTTP/REST).
- Authenticate clients and attach identity/permissions context to requests
  (delegates policy decisions to the Security module).
- Enforce per-client/per-tenant rate limits and request quotas.
- Translate wire-format requests into the internal request representation
  consumed by the Query Processor.
- Expose cluster administration endpoints: create/drop/alter collection,
  cluster health/status, node list.
- Return results (including partial/error results) to clients in the
  advertised wire format.

## Out of Scope
- Query parsing/planning (Query Processor).
- Similarity computation, storage, consensus.

## Dependencies
- Query Processor (forwards requests to)
- Security (authN/authZ decisions)
- Transport/RPC Layer (underlying networking)
- Observability (request metrics/tracing)

## Open Questions
- Wire protocol(s): gRPC only, or also a REST/HTTP+JSON surface?
- Connection-level vs. request-level authentication (API keys, mTLS,
  tokens)?
- How admin endpoints are secured differently from data-plane endpoints.
- Load balancing strategy in front of gateway instances (client-side vs.
  external LB).

## TODO
- [ ] Define wire protocol and schema.
- [ ] Define admin API surface.
- [ ] Define rate limiting/quota model.
- [ ] Define error taxonomy returned to clients.
