---
id: ADR-019
type: decision
title: Enforce limits across nodes with allowances
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  requirements: [REQ-019]
  decisions: [ADR-007, ADR-012]
  designs: [ARCH-001, DES-001, DES-006, DES-007, DES-009]
  standards: []
  plans: []
  changes: [CR-002, CR-006]
---

## Context

Rate limits and daily request quotas belong to a credential, and storage quotas to a collection (REQ-019 AC1 to AC3). A credential may use every node at once, and a collection has many shards. A node that counts only its own requests would let a client pass the limit once per node.

## Decision

The leader of the cluster records hands out parts of each limit, called allowances. A node or shard never uses more than it was given, so a limit is never exceeded.

- **Rate limits:** a node asks for an allowance when a limited credential first uses it, and renews it each second. Each allowance expires after 1 s (proposed), so a new leader waits 1 s before it hands out any.
- **Proof:** the leader hands out allowances only after it has confirmed with a majority that it still leads.
- **Daily quotas:** each allowance is written to the cluster records before it is handed out, and lasts until it is used or until 00:00 UTC. It is 1% of the quota (proposed), but at least one request. The cluster time of DES-009, the middle value of the voters' clocks, decides when a day ends. It sends how long an allowance still lasts, and the node counts from when it asked.
- **Storage quotas:** the allowance goes to each shard. It is written to the cluster records and then to the shard's log, so it survives any change of leader. The shard's leader checks it before a put enters the log. Every replica counts the shard's use in the same way, because use follows from the log.
- **Before a refusal:** unused allowance is called back from the other nodes or shards. A request is refused only when none is left. That answer is kept for 1 s (proposed), so repeated requests cannot flood the nodes with call-backs.
- **Giving back:** a shard first writes the reduction to its own log. Only then does the leader of the cluster records hand that part out again. The shard repeats the notice until it is confirmed.
- **Splits and moves:** a split divides the allowance so that each half keeps at least what it uses. A move changes nothing, because the allowance is in the shard's log.
- **Lowered limits** apply to new allowances at once, and unused ones are called back.
- **Cluster admins:** administration operations of a caller with cluster admin use no allowance (REQ-019 AC5).
- **Credentials and collections without a limit** cost nothing extra.

## Options considered

- **Allowances from one place** — chosen. Limits hold across the cluster, and most requests need no extra message.
- **Each node enforces an equal share** — no messages. Rejected because a client that uses one node would get only a fraction of its limit.
- **Each node enforces the whole limit** — simplest. Rejected because it breaks REQ-019 AC1 as soon as a client uses two nodes.
- **One message for every request** — exact at all times. Rejected because it adds a round trip to each request.

## Consequences

- The first request of a limited credential on a node waits for one round trip.
- For up to 1 s after a change of that leader, requests of rate-limited credentials wait.
- A node that fails takes its unused daily allowance with it. The credential is then refused early that day, by at most 1% of its quota for each failed node.
- Near a full storage quota, puts are slower because allowance is called back.
- `ListStorageQuotas` adds up the use the shards report in their heartbeats (ADR-012), so `used` may lag by about 1 s.

## Open questions

- (smari) Confirm the 1 s of a rate allowance and of a "none left" answer, the 1% of a daily quota, and the early refusal after a node fails (proposed).
