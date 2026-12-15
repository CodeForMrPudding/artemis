---
id: UX-002
type: ux
title: Cluster operation — interface specification
status: draft
owner: smari
created: 2026-12-15
links:
  requirements: [REQ-009, REQ-010, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  designs: [PRD-001]
  test_specs: []
  guides: []
  changes: [CR-002]
---

## Users and goals

An **operator** runs an Artemis cluster. They form it, grow and shrink it, keep it secure, and find out quickly what is wrong when something fails. They work through node configuration files, the administration API, and the metrics, logs and health endpoints that their monitoring tools read.

Administration operations travel over the same client API as data operations (REQ-008) but need administration permissions (REQ-014 AC6, REQ-017 AC1).

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| O1 Start a development node | Operator starts one node with no peers | Node ready and serving every operation; plaintext warning logged if enabled | REQ-014 AC1, AC7; REQ-018 AC1; REQ-015 AC4 |
| O2 Form a cluster | Operator starts 3 or 5 nodes with each other's addresses | Status shows every node `up` and no shard below its replication factor | REQ-014 AC2, AC4; REQ-011 AC1 |
| O3 Add a node | Operator starts a node with any existing node's address | Node `up`; data rebalanced within the tolerance | REQ-014 AC3; REQ-012 AC1, AC4, AC5, AC6; REQ-010 AC1, AC2 |
| O4 Check cluster health | Operator or monitoring polls status | Operator sees node states, sizes and under-replicated shards | REQ-014 AC4; REQ-010 AC3; REQ-011 AC1 |
| O5 Decommission a node | Operator wants to remove a node | Status says the node is safe to remove | REQ-014 AC5; REQ-012 AC3, AC6 |
| O6 Ride out a node failure | A node stops responding | Replicas restored on other nodes; failed node shown `down` | REQ-012 AC2; REQ-011 AC3, AC4, AC5 |
| O7 Restart after a crash | A node process or host restarts | Node ready after recovery; damage reported and repaired from replicas | REQ-009 AC1 to AC4, AC6; REQ-015 AC4 |
| O8 Set durability | Operator chooses a sync policy | Node runs with the chosen policy, named in its start-up log | REQ-009 AC5 |
| O9 Manage access | Operator creates or revokes a credential, or changes permissions | Change in force on every node | REQ-016 AC2, AC4; REQ-017 AC1, AC2; REQ-014 AC6 |
| O10 Set limits | Operator sets a rate limit or a quota | Limit enforced | REQ-019 AC1, AC2 |
| O11 Review the audit log | Operator investigates who did what | Matching audit events listed | REQ-020 AC1, AC2, AC3; REQ-016 AC3; REQ-017 AC4 |
| O12 Monitor and trace | Monitoring scrapes metrics or an operator follows a slow request | Metrics, logs and trace for the request found by its request id | REQ-015 AC1, AC2, AC3 |
| O13 Rotate certificates | A certificate nears expiry | Every node uses the new certificate; no restart of the cluster | REQ-018 AC2, AC3 |

```mermaid
stateDiagram-v2
    [*] --> joining: node starts with a seed address
    joining --> up: joined and shards recovered
    up --> down: unreachable 30 s
    down --> up: reachable again
    up --> leaving: decommission
    leaving --> [*]: safe to remove
```

## Surfaces

### Node configuration

Settings come from the node's `application.yml` and environment variables (REQ-014 AC7). `artemis.storage.data-dir` exists today (`StorageConfiguration`, default `data`); the others are proposed.

| Setting | Default | Meaning |
|---|---|---|
| `artemis.storage.data-dir` | `data` | Directory for this node's data |
| `artemis.storage.sync-policy` | `per-write` | `per-write` or `interval` (REQ-009 AC5) |
| `artemis.storage.sync-interval-ms` | `10` | Interval between syncs under `interval` |
| `artemis.cluster.seeds` | empty | Addresses of existing nodes; empty starts a one-node cluster |
| `artemis.cluster.failure-domain` | empty | Label such as a zone; replicas spread across labels (REQ-011 AC1) |
| `artemis.cluster.replication-factor` | `3` | Replicas per shard, cluster-wide |
| `artemis.rebalance.max-rate-mib-per-s` | `50` | Data movement limit per node (REQ-012 AC4) |
| `artemis.rebalance.settle-minutes` | `5` | How long an imbalance must last before moves start (REQ-012 AC5) |
| `artemis.tls.certificate`, `artemis.tls.private-key`, `artemis.tls.ca` | none | Node certificate, key and cluster authority, re-read when the files change (REQ-018 AC3) |
| `artemis.tls.allow-plaintext-clients` | `false` | Development mode (REQ-018 AC1) |
| `artemis.observability.trace-sample-rate` | `0.01` | Fraction of requests traced (REQ-015 AC3) |

### Administration operations

| Operation | Request fields | Success response fields |
|---|---|---|
| `GetClusterStatus` | — | `nodes[]`: `id`, `address`, `state` (`joining`, `up`, `down`, `leaving`), `failure_domain`, `replica_count`, `data_bytes`; `shard_count`, `under_replicated_shards`, `rebalance`: `moves_in_progress`, `bytes_remaining` |
| `DecommissionNode` | `node_id` | `node_id`, `replicas_remaining`, `safe_to_remove` |
| `CreateCredential` | `name`, `permissions[]` | `credential_id`, `secret` (shown once) |
| `RevokeCredential` | `credential_id` | — |
| `GrantPermission`, `RevokePermission` | `credential_id`, `target` (collection name or `cluster`), `permission` (`read`, `write`, `admin`) | — |
| `SetRateLimit` | `credential_id`, `requests_per_second` (0 removes it) | — |
| `SetQuota` | `collection`, `max_records` or `max_bytes` (0 removes it) | — |
| `ReadAuditLog` | `since`, `until`, `identity` (optional), `operation` (optional) | `events[]`: `time`, `identity`, `operation`, `target`, `outcome` |

### Endpoints for monitoring

| Endpoint | Returns |
|---|---|
| `/health/live` | 200 while the process runs (REQ-015 AC4) |
| `/health/ready` | 200 once the node has joined and recovered its shards; 503 with the reason before that |
| `/metrics` | Metrics in Prometheus text format (REQ-015 AC1) |

Paths are proposed.

## States

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `GetClusterStatus` | One node, no collections: `shard_count: 0` | `rebalance.moves_in_progress` above 0 while data moves | Administration errors below | Full node list |
| `DecommissionNode` | — | `safe_to_remove: false` with `replicas_remaining`; call again to follow progress | `DECOMMISSION_WOULD_UNDER_REPLICATE`, `NODE_NOT_FOUND` | `safe_to_remove: true` |
| `/health/ready` | — | 503 `recovering shards: {n} of {total} done` | 503 `shard {shard} offline: damaged, no healthy replica` | 200 |
| `CreateCredential` | — | — | `INVALID_PERMISSION` | Secret returned once |
| `ReadAuditLog` | `events: []` for a window with no events | — | Administration errors below | Events in time order |
| Node start-up | — | Log line per shard recovered | Start-up stops with the setting or file named | Log line `Node {id} ready` with sync policy and TLS mode |

## Content

**Start-up and runtime log messages** (proposed wording):

| Event | Message |
|---|---|
| Unknown setting | `Unknown setting '{name}' in {source}. Remove it or check its spelling.` |
| Plaintext enabled | `Plaintext client connections are enabled (development mode). Do not use this setting in production.` |
| Node ready | `Node {id} ready: sync policy {policy}, client TLS {on/off}, {shards} shards.` |
| Damage found, repairing | `Shard {shard} is damaged at {file} offset {offset}; recovering it from node {node}.` |
| Damage found, no replica | `Shard {shard} is damaged at {file} offset {offset} and no healthy replica exists; the shard stays offline.` |
| Peer refused | `Refused connection from {address}: its certificate is not signed by the cluster authority.` |
| Node down | `Node {id} unreachable for {seconds} s; marked down. Re-replicating {n} shards.` |
| Decommission done | `Node {id} holds no replicas and is safe to remove.` |

**Administration errors**, in addition to the common codes of UX-001 (`UNAUTHENTICATED`, `PERMISSION_DENIED`, `TIMEOUT`, `INTERNAL`):

| Code | Retryable | Message |
|---|---|---|
| `NODE_NOT_FOUND` | no | Node '{id}' is not a member of this cluster. Check the id in the cluster status. |
| `DECOMMISSION_WOULD_UNDER_REPLICATE` | no | Removing node {id} would leave shards below the replication factor {rf}: only {n} other nodes are up. Add a node first. |
| `CREDENTIAL_NOT_FOUND` | no | Credential '{id}' does not exist or is already revoked. |
| `INVALID_PERMISSION` | no | Permission '{permission}' on '{target}' is invalid. Use read, write or admin on a collection, or admin on cluster. |

`CreateCredential` shows with its secret: `Copy this secret now. Artemis stores only a hash and cannot show it again.`

## Accessibility

- Status, audit events and errors are structured fields with stable names, so scripts and monitoring never parse text.
- Logs are one JSON event per line with `request_id` where there is one (REQ-015 AC2).
- Node states are words (`up`, `down`), never only a colour or an icon in any tool built on top.
- Every error message names the fix.

## Open questions

- (smari) Is a command-line tool for operators wanted in v1, wrapping these operations? This specification assumes the API alone.
- (smari) Confirm the proposed setting names, defaults and endpoint paths.
- (smari) Should credentials and permissions be managed through this API (proposed) or through configuration files?
