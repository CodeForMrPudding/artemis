---
id: UX-002
type: ux
title: Cluster operation — interface specification
status: draft
owner: smari
created: 2026-12-15
links:
  requirements: [REQ-002, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  designs: [PRD-001]
  test_specs: []
  guides: []
  changes: [CR-002]
---

## Users and goals

An **operator** runs an Artemis cluster. They form it, grow and shrink it, keep it secure, and find out quickly what is wrong when something fails. They work through node configuration files, the administration operations, and the metrics, logs and health endpoints that their monitoring tools read.

Administration operations travel over the same client API as data operations (REQ-008), on the same instances (proposed; spec/01 leaves the security of admin endpoints open), and need cluster admin (REQ-014 AC6). Setting names and allowed ranges, operation names, fields, endpoint paths, audit operation names, messages and error codes in this document are proposed; once approved they are a stable contract.

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| O0 Bootstrap the first credential | Operator starts a new cluster for the first time | Operator holds a working cluster-admin credential and can create others | REQ-016 AC1, AC5, AC6 |
| O1 Start a one-node cluster | Operator starts one node with no seeds | Node ready and serving every operation; plaintext warning logged if development mode is on | REQ-014 AC1, AC7; REQ-018 AC1, AC2; REQ-015 AC4; REQ-016 AC6 |
| O2 Form a cluster | Operator starts 2 or more nodes with each other's addresses | Status shows every node `up`, and how many shards are under-replicated: none from 3 nodes on, with the default of 3 replicas | REQ-014 AC2, AC4; REQ-011 AC1, AC8, AC9 |
| O3 Add a node | Operator starts a node with any existing node's address | Node `up`; data rebalanced within the tolerance | REQ-014 AC3; REQ-011 AC9; REQ-012 AC1, AC4, AC5, AC6, AC7; REQ-010 AC1, AC2 |
| O4 Check cluster health | Operator or monitoring polls status | Operator sees node states, data sizes (including space reclaimed after deletes) and under-replicated shards | REQ-014 AC4; REQ-011 AC1, AC9; REQ-002 AC11 |
| O5 Decommission a node | Operator wants to remove a node | Status says the node is safe to remove, or the request is refused because too few nodes would remain | REQ-014 AC5; REQ-012 AC3, AC7, AC8 |
| O6 Ride out a node failure | A node stops responding | Replicas restored on other nodes, or shards reported under-replicated when no node can take them; failed node shown `down` | REQ-012 AC2; REQ-011 AC3, AC4, AC5, AC8 |
| O14 Remove a dead node | A `down` node will not return | Node gone from status, or removal refused because data could be lost | REQ-012 AC9; REQ-011 AC8 |
| O7 Restart after a crash | A node process or host restarts | Node ready after recovery; damage reported and repaired from replicas | REQ-009 AC1, AC2, AC3, AC4, AC6, AC8; REQ-015 AC4 |
| O8 Set durability | Operator chooses a sync policy | Node runs with the chosen policy, named in its start-up log | REQ-009 AC5, AC7 |
| O9 Manage access | Operator creates, lists or revokes a credential, or changes permissions | Change in force on every node, or refused because it would remove the last cluster admin | REQ-016 AC2, AC3, AC4; REQ-017 AC1, AC2, AC6, AC8, AC9; REQ-014 AC6 |
| O10 Set limits | Operator sets or checks a rate limit, a request quota or a storage quota | Limit enforced and shown when read back | REQ-019 AC1, AC2, AC3, AC4 |
| O11 Review the audit log | Operator investigates who did what | Matching audit events listed | REQ-020 AC1, AC2, AC3; REQ-016 AC3; REQ-017 AC4, AC5 |
| O12 Monitor and trace | Monitoring scrapes metrics or an operator follows a slow request | Metrics, logs and trace for the request found by its request id | REQ-015 AC1, AC2, AC3, AC5; REQ-008 AC2 |
| O13 Rotate certificates | A certificate nears expiry | Every node uses the new certificate; no restart of the cluster | REQ-018 AC3, AC4 |

Criteria with no operator surface are verified by the test specifications instead: REQ-009 AC1 and AC2 beyond what O7 shows, REQ-010 AC3 to AC6, REQ-011 AC2, REQ-021 AC1 to AC3.

```mermaid
stateDiagram-v2
    [*] --> joining: node starts with seeds, or restarts as a member
    [*] --> up: first node of a one-node cluster
    joining --> up: joined and shards recovered
    joining --> [*]: join refused (logged on the node)
    up --> down: unreachable 30 s
    down --> up: reachable again
    up --> leaving: decommission
    leaving --> [*]: safe to remove
    down --> [*]: removed as dead
```

**O0 in steps.**

1. Put a secret of at least 32 bytes (proposed) in `artemis.security.initial-admin-secret`, with the same value on every node that forms the cluster. A shorter one stops start-up with the invalid-value message.
2. Start the nodes. While the cluster has no credential, it creates `initial-admin`, holding cluster admin, from that secret.
3. Create your own cluster-admin credential (O9), then revoke `initial-admin`. Revoking it first is refused with `LAST_CLUSTER_ADMIN`.
4. Remove the setting. Once a credential exists the setting has no effect, and leaving it out is normal.

A cluster with no credential and no such setting refuses every request with `UNAUTHENTICATED` and logs why; setting it and restarting a node fixes that.

## Surfaces

### Node configuration

Settings come from the node's `application.yml` and environment variables, where `ARTEMIS_STORAGE_DATA_DIR` sets `artemis.storage.data-dir` (Micronaut's mapping). An unknown setting under `artemis.` in the configuration file, or an invalid value from either source, stops start-up (REQ-014 AC7). Unknown `ARTEMIS_` environment variables are only logged, because unrelated tools may set them, and other prefixes, such as `micronaut.`, are not checked. `artemis.storage.data-dir` exists today; the others are proposed.

| Setting | Default | Meaning |
|---|---|---|
| `artemis.storage.data-dir` | `data` in `StorageConfiguration`; the node's `application.yml` sets `./data` | Directory for this node's data |
| `artemis.storage.sync-policy` | `per-write` | `per-write` or `interval` (REQ-009 AC5) |
| `artemis.storage.sync-interval-ms` | `10` | Interval between syncs under `interval`, 1 to 1000 (REQ-009 AC5, AC7) |
| `artemis.cluster.seeds` | empty | Addresses of existing nodes; empty on every node forms a one-node cluster |
| `artemis.cluster.failure-domain` | empty | Label such as a zone; replicas spread across labels (REQ-011 AC1) |
| `artemis.cluster.replication-factor` | `3` | Configured replicas per shard, an odd number from 1 to 7. Read once, when the cluster forms; afterwards a node with a different value logs a warning and uses the cluster's. With fewer members than this, shards have one replica per member (REQ-011 AC8) |
| `artemis.rebalance.max-rate-mib-per-s` | `50` | Data movement limit per node (REQ-012 AC4) |
| `artemis.rebalance.settle-minutes` | `5` | How long an imbalance must last before moves start (REQ-012 AC6) |
| `artemis.security.initial-admin-secret` | none | Secret for the first credential (O0, REQ-016 AC5) |
| `artemis.tls.certificate`, `artemis.tls.private-key`, `artemis.tls.ca` | none | Node certificate, key and cluster authority; re-read when the files change (REQ-018 AC4) |
| `artemis.audit.retention-days` | `90` | How long audit events are kept, 1 or more (REQ-020 AC3) |
| `artemis.monitoring.port` | `9090` | Port for the health and metrics endpoints (REQ-015 AC5) |
| `artemis.tls.allow-plaintext-clients` | `false` | Development mode: plaintext client connections allowed (REQ-018 AC1) |
| `artemis.observability.trace-sample-rate` | `0.01` | Fraction of requests traced, 0 to 1 (REQ-015 AC3). Where traces are sent is set with the observability decision (ADR-015) |

### Administration operations

All need cluster admin, except that `admin` on a collection also allows `GrantPermission` and `RevokePermission` on that collection (REQ-014 AC6, proposed). Collection create, describe, list and drop are in UX-001, and so are the rules for what a caller with partial, full or no access to a collection sees.

| Operation | Request fields | Success response fields |
|---|---|---|
| `GetClusterStatus` | — | `nodes[]`: `id`, `address`, `state` (`joining`, `up`, `down`, `leaving`), `failure_domain`, `replica_count`, `data_bytes`; `shard_count`, `configured_replicas`, `effective_replicas`, `under_replicated_shards` (below the configured number), `offline_shards`, `rebalance`: `moves_in_progress`, `bytes_remaining` |
| `DecommissionNode` | `node_id` | `node_id`, `replicas_remaining`, `safe_to_remove` |
| `RemoveNode` | `node_id` of a `down` node | — |
| `CreateCredential` | `name`, `permissions[]` of `{target, permission}` | `credential_id`, `secret` (shown once) |
| `ListCredentials` | — | `credentials[]`: `credential_id`, `name`, `created`, `permissions[]`, `requests_per_second`, `requests_per_day` (0 when not set); never secrets |
| `RevokeCredential` | `credential_id` | — |
| `GrantPermission`, `RevokePermission` | `credential_id`, `target` (collection name or `cluster`), `permission` (`read`, `write`, `admin`) | — |
| `SetRateLimit` | `credential_id`, `requests_per_second` (0 removes it) | — |
| `SetRequestQuota` | `credential_id`, `requests_per_day` (0 removes it) | — |
| `SetStorageQuota` | `collection`, exactly one of `max_records` or `max_bytes` (0 removes it) | — |
| `ListStorageQuotas` | — | `quotas[]`: `collection`, `max_records` or `max_bytes`, `used` |
| `ReadAuditLog` | `since`, `until`, `identity` (optional), `operation` (optional), `limit` (optional, 1 to 1000, default 100), `cursor` (optional) | `events[]`: `time`, `identity`, `client_address`, `operation`, `target`, `outcome`; `next_cursor` when there are more |

Audit `operation` values: `collection.create`, `collection.drop`, `node.join`, `node.decommission`, `node.remove`, `credential.create`, `credential.revoke`, `permission.grant`, `permission.revoke`, `limit.set`, `quota.set`, `auth.failed`, `permission.denied`. For `auth.failed`, `identity` is the credential id the request presented, or `unknown` when none could be read. `outcome` is `success`, `refused` (permission, validation or a rule such as the last cluster admin) or `failed`. A request answered `COLLECTION_NOT_FOUND` because the caller has no access is recorded as `permission.denied`, so operators can tell it from a wrong name (REQ-017 AC4). Reading status, lists or the audit log changes nothing and is not audited (REQ-020 AC1).

### Endpoints for monitoring

| Endpoint | Returns |
|---|---|
| `/health/live` | 200 while the process runs (REQ-015 AC4) |
| `/health/ready` | 200 once the node has joined and each of its shards is recovered or reported offline; 503 with the reason before that (REQ-015 AC4) |
| `/metrics` | Metrics in Prometheus text format, with the families REQ-015 AC1 lists; metric names and log field names are set in the observability design (planned in CR-002) |

The endpoints listen on `artemis.monitoring.port`, need no credential and use no TLS. They show shard ids but never collection names, keys or data (REQ-015 AC5, proposed).

## States

Administration operations are synchronous: the response arrives once the change is recorded, or at the deadline. Long-running work (rebalancing, decommissioning) is followed by calling status again.

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `GetClusterStatus` | One node, no collections: `shard_count: 0` | `rebalance.moves_in_progress` above 0 while data moves | Common errors | Full member list |
| `DecommissionNode` | Not applicable: acts on one node | `safe_to_remove: false` with `replicas_remaining`; call again to follow progress | `DECOMMISSION_WOULD_UNDER_REPLICATE`, `NODE_NOT_FOUND` | `safe_to_remove: true` |
| `RemoveNode` | Not applicable: acts on one node | Waits until recorded; status then shows replicas being rebuilt | `NODE_NOT_FOUND`, `NODE_NOT_DOWN`, `REMOVAL_WOULD_LOSE_DATA` | Empty body; the node is gone from status |
| `CreateCredential` | Not applicable: creates something | Waits until every node knows the credential | `INVALID_PERMISSION`, `INVALID_ARGUMENT` | Secret returned once |
| `ListCredentials` | Never empty: calling it takes a cluster-admin credential, and the last one cannot be revoked (REQ-017 AC8) | Waits for the read only | Common errors | Every credential, no secrets |
| `RevokeCredential` | Not applicable: acts on one credential | Waits until recorded; every node rejects it within 10 s (REQ-016 AC2) | `CREDENTIAL_NOT_FOUND`, `LAST_CLUSTER_ADMIN` | Empty body |
| `GrantPermission`, `RevokePermission` | Revoking a permission the credential does not hold succeeds and changes nothing | Waits until recorded; in force on every node within 10 s (REQ-017 AC2) | `CREDENTIAL_NOT_FOUND`, `COLLECTION_NOT_FOUND`, `INVALID_PERMISSION`, and for a revoke `LAST_CLUSTER_ADMIN` | Empty body |
| `SetRateLimit`, `SetRequestQuota` | 0 removes the limit | Waits until recorded | `CREDENTIAL_NOT_FOUND`, `INVALID_ARGUMENT` (negative value) | Empty body |
| `SetStorageQuota` | 0 removes the quota | Waits until recorded | `COLLECTION_NOT_FOUND`, `INVALID_ARGUMENT` (negative, or both or neither of `max_records` and `max_bytes`) | Empty body |
| `ListStorageQuotas` | `quotas: []` when none is set | Waits for the read only | Common errors | Every quota in force with its use |
| `ReadAuditLog` | `events: []` for a window with no events | Waits for the read only | `INVALID_ARGUMENT` (`since` after `until`, or a bad `limit` or `cursor`) | Events in time order, one page at a time |
| `/health/live` | Not applicable: always has an answer | Not applicable: answers at once | No response means the process is not running | 200 |
| `/health/ready` | 200 on a node that holds no shards | 503 `recovering shards: {n} of {total} done` | 503 `not joined: {reason}` | 200; the body lists shards that are offline because they are damaged with no healthy replica |
| `/metrics` | Families with no samples yet appear with no values | Not applicable: answers at once | No response means the process is not running | Metrics text |
| Node start-up | A new data directory starts with no shards | Log line per shard recovered | Start-up stops with the setting or file named (messages below) | `Node {id} ready` log line |
| Node down (O6) | A node that held no replicas leaves nothing to rebuild | `under_replicated_shards` falls as replicas are rebuilt | No node can take the replicas: shards stay under-replicated and the log says so | `under_replicated_shards: 0` |
| Certificate rotation (O13) | Not applicable: unchanged files cause nothing | The node re-reads changed files at once | Load failure logged; the node keeps its current certificate | New certificate logged with its expiry |

Common errors for every administration operation, from UX-001: `UNAUTHENTICATED`, `PERMISSION_DENIED`, `INVALID_ARGUMENT`, `OVERLOADED`, `TIMEOUT`, `INTERNAL`.

**Timeouts.** An administration operation that changes something carries `outcome_unknown: true` on `TIMEOUT`. Repeating it is safe, except `CreateCredential`: a first attempt may have made a credential whose secret nobody saw. List the credentials, revoke any you did not receive, and create a new one.

## Content

**Log messages:**

| Event | Message |
|---|---|
| Unknown setting | `Unknown setting '{name}' in {source}. Remove it or check its spelling, then restart.` |
| Invalid setting value | `Setting '{name}' has invalid value '{value}': {rule}. Fix it, then restart.` |
| No first credential | `No credential exists and artemis.security.initial-admin-secret is not set. Set it and restart; every request is refused until then.` |
| Unknown environment variable | `Environment variable {name} matches no Artemis setting and is ignored. Check its spelling if you meant to set one.` |
| Replication factor differs | `artemis.cluster.replication-factor is {value} on this node, but the cluster uses {cluster_value}; using {cluster_value}. Make the setting match.` |
| Plaintext enabled | `Development mode: plaintext client connections are enabled. Do not use this setting in production.` |
| Node ready | `Node {id} ready: sync policy {policy}, client TLS {on/off}, {shards} shards.` |
| Damage found, repairing | `Shard {shard} is damaged at {file} offset {offset}; recovering it from node {node}.` |
| Damage found, no replica | `Shard {shard} is damaged at {file} offset {offset} and no healthy replica exists; the shard stays offline. Bring back a node that held a replica of it.` |
| Peer refused | `Refused connection from {address}: its certificate is not signed by the cluster authority. Check the peer's certificate against artemis.tls.ca.` |
| Certificate unreadable at start | `Cannot read {setting} at {file}: {reason}. Fix the path or file permissions, then restart.` |
| Certificate reloaded | `Loaded new certificate from {file}; valid until {date}.` |
| Certificate reload failed | `Could not load the new certificate from {file}: {reason}. The node keeps its current certificate; fix the file and it is read again.` |
| Node down | `Node {id} unreachable for {seconds} s; marked down. Re-replicating {n} shards. Restart the node, or remove it if it will not return.` |
| No re-replication target | `No node can take replicas of {n} shards; they stay under-replicated. Add a node.` |
| Node removed | `Node {id} was removed from the cluster. It cannot rejoin with its old data; clear its data directory first.` |
| Decommission done | `Node {id} holds no replicas and is safe to remove.` |

**Administration errors**, in addition to the common errors:

| Code | Retryable | Message |
|---|---|---|
| `NODE_NOT_FOUND` | no | Node '{id}' is not a member of this cluster. Check the id in the cluster status. |
| `DECOMMISSION_WOULD_UNDER_REPLICATE` | no | Node {id} cannot be decommissioned: {n} other nodes are up and {rf} are needed for {rf} replicas. Add a node first. |
| `NODE_NOT_DOWN` | no | Node {id} is {state}, not down. Decommission it instead. |
| `REMOVAL_WOULD_LOSE_DATA` | no | Removing node {id} could lose acknowledged writes: {n} shards have no majority of replicas up. Bring back a node that holds them first. |
| `LAST_CLUSTER_ADMIN` | no | This would leave the cluster with no cluster admin. Give another credential admin on cluster first. |
| `CREDENTIAL_NOT_FOUND` | no | Credential '{id}' does not exist or is already revoked. List credentials to find the right id. |
| `INVALID_PERMISSION` | no | Permission '{permission}' on '{target}' is invalid. Use read, write or admin on a collection, or admin on cluster. |

`CreateCredential` returns `secret` only once. The operator guide (GUIDE-002, planned) tells the operator to copy it at once, because Artemis stores only a hash.

## Accessibility

- Status, credentials, audit events and errors are structured fields with stable names, so scripts and monitoring never parse text.
- Logs are one JSON event per line with `request_id` where there is one (REQ-015 AC2).
- Node states are words (`up`, `down`), never only a colour or an icon in any tool built on top.
- Every error and failure log message names the fix.

## Open questions

- (smari) Is a command-line tool for operators wanted in v1, wrapping these operations? This specification assumes the API alone.
- (smari) Confirm the setting names, defaults and allowed ranges, endpoint paths and port 9090, operation names, audit operation and outcome values, and the 32-byte minimum for the initial secret (all proposed).
- (smari) Credentials and permissions are managed through this API (proposed), not configuration files, except the first credential (O0).
- (smari) Unknown settings stop start-up only in the configuration file; unknown `ARTEMIS_` environment variables are logged (proposed). Confirm.
- (smari) Removing a dead node (O14, REQ-012 AC9) is proposed. Confirm.
