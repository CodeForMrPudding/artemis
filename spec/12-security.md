# Module: Security

Status: **Not yet designed** (stub)

## Purpose
Cross-cutting authentication, authorization, and encryption across the
system: who a client is, what they're allowed to do, and how data is
protected in transit and at rest. Also owns multi-tenancy isolation if/when
the database supports multiple tenants sharing a cluster.

## Responsibilities
- Authentication: verify client identity at the Client API Gateway (API
  keys, tokens, mTLS certificates — mechanism TBD).
- Authorization: policy model for what an authenticated identity can do
  (per-collection read/write, admin operations), enforced at the Gateway
  and re-checked as needed deeper in the stack.
- Encryption in transit: certificate/key management for the Transport/RPC
  Layer's TLS usage (both client-facing and inter-node).
- Encryption at rest: key management for the Storage Engine if/when
  at-rest encryption is required.
- Multi-tenancy isolation: preventing cross-tenant data access/leakage if
  a single cluster serves multiple tenants (may reuse the authorization
  model plus physical/logical isolation guarantees).
- Audit logging of sensitive operations (admin actions, access to
  restricted collections), feeding into the Observability module.

## Out of Scope
- Metrics/tracing plumbing itself (Observability) — this module produces
  audit-relevant events, Observability carries them.

## Dependencies
- Client API Gateway (authN entry point)
- Transport/RPC Layer (TLS enforcement point)
- Storage Engine (at-rest encryption hook, if implemented)

## Open Questions
- AuthN mechanism(s) for v1 (API keys vs. mTLS vs. OAuth/OIDC integration).
- Authorization granularity (cluster/collection/record-level?).
- Whether at-rest encryption is a v1 requirement or a later addition.
- Key management/rotation strategy and whether an external KMS is assumed.
- Multi-tenancy: is this a v1 requirement, or single-tenant-per-cluster
  initially?

## TODO
- [ ] Choose authN mechanism(s).
- [ ] Define authorization model and enforcement points.
- [ ] Define key management approach (transit + at-rest).
- [ ] Define audit event schema.
