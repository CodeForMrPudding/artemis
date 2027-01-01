---
id: UX-002
type: ux
title: Cluster operation — interface specification
status: approved
owner: smari
created: 2026-12-15
links:
  decisions: [ADR-010, ADR-011, ADR-012, ADR-013, ADR-020]
  requirements: [REQ-002, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021]
  designs: [ARCH-001, DES-001, DES-003, DES-005, DES-008, DES-009, DES-010, DES-011, DES-012, PRD-001]
  test_specs: [TST-001, TST-003, TST-005, TST-006, TST-007, TST-008, TST-009, TST-010, TST-011, TST-012, TST-014]
  guides: [GUIDE-002]
  changes: [CR-002, CR-004, CR-005, CR-006, CR-008, CR-010, CR-013]
---

## Users and goals

An **operator** runs an Artemis cluster. They form it, grow and shrink it, keep it secure, and find out quickly what is wrong when something fails. They work through node configuration files, the administration operations, and the metrics, logs and health endpoints that their monitoring tools read.

Administration operations travel over the same client API as data operations (REQ-008), on the same instances (proposed; spec/01 leaves the security of admin endpoints open), and need cluster admin (REQ-014 AC6). Setting names and allowed ranges, operation names, fields, endpoint paths, audit operation names, messages and error codes in this document are proposed; once approved they are a stable contract.

## Flows

| Flow | Starts when | Ends when | Acceptance criteria |
|---|---|---|---|
| O0 Bootstrap the first credential | Operator starts a new cluster for the first time | Operator holds a working cluster-admin credential and can create others | REQ-016 AC1, AC5, AC6 |
| O1 Start a one-node cluster | Operator starts one node with no seeds | Node ready and serving every operation, given certificates or development mode; plaintext warning logged in development mode | REQ-014 AC1, AC7; REQ-018 AC1, AC2, AC5, AC6; REQ-015 AC4; REQ-016 AC6 |
| O2 Form a cluster | Operator starts 2 or more nodes with each other's addresses | Status shows every node `up`, how many shards have replicas sharing a failure domain, and how many shards are under-replicated: none from 3 nodes on, with the default of 3 replicas | REQ-014 AC2, AC4, AC8; REQ-011 AC1, AC8, AC9, AC10 |
| O3 Add a node | Operator starts a node with any existing node's address | Node `up`; data rebalanced within the tolerance | REQ-014 AC3; REQ-018 AC3, AC6, AC7; REQ-011 AC9; REQ-012 AC1, AC4, AC5, AC6, AC7; REQ-010 AC1, AC2 |
| O4 Check cluster health | Operator or monitoring polls status | Operator sees node states, data sizes (including space reclaimed after deletes), and which shards are under-replicated, unavailable or damaged | REQ-014 AC4, AC8, AC9; REQ-011 AC1, AC9, AC10; REQ-002 AC11 |
| O5 Decommission a node | Operator wants to remove a node | Repeating the request says the node is safe to remove; or it is refused because too few nodes would remain; or the operator cancels it | REQ-014 AC5; REQ-012 AC3, AC7, AC8, AC11, AC13 |
| O6 Ride out a node failure | A node stops responding | Replicas restored on other nodes, or shards reported under-replicated when no node can take them; failed node shown `down` | REQ-012 AC2; REQ-011 AC3, AC4, AC5, AC8 |
| O14 Remove a dead node | A `down` node will not return | Node gone from status and its shards accepting writes again; or the shards that could lose writes listed, and the removal forced or dropped | REQ-012 AC9, AC10, AC11, AC12, AC14, AC15; REQ-011 AC8 |
| O15 Recover a lost cluster admin | No one holds a working cluster-admin secret | Operator holds a new cluster-admin credential; the recovery is in the audit log | REQ-016 AC7, AC9; REQ-012 AC12; REQ-020 AC1 |
| O7 Restart after a crash | A node process or host restarts | Node ready after recovery; damage reported and repaired from replicas | REQ-009 AC1, AC2, AC3, AC4, AC6, AC8, AC9; REQ-015 AC4 |
| O8 Set durability | Operator chooses a sync policy | Node runs with the chosen policy, named in its start-up log | REQ-009 AC5, AC7, AC9 |
| O9 Manage access | Operator creates, lists or revokes a credential, or changes permissions | Change in force on every node, or refused because it would remove the last cluster admin | REQ-016 AC2, AC3, AC4; REQ-017 AC1, AC2, AC6, AC8, AC9, AC10, AC12; REQ-014 AC6 |
| O10 Set limits | Operator sets or checks a rate limit, a request quota or a storage quota | Limit enforced and shown when read back | REQ-019 AC1, AC2, AC3, AC4, AC5 |
| O11 Review the audit log | Operator investigates who did what | Matching audit events listed | REQ-020 AC1 to AC9; REQ-016 AC3; REQ-017 AC4, AC5 |
| O12 Monitor and trace | Monitoring scrapes metrics or an operator follows a slow request | Metrics, logs and trace for the request found by its request id | REQ-015 AC1, AC2, AC3, AC5, AC6; REQ-008 AC2 |
| O13 Rotate certificates | A certificate nears expiry | Every node uses the new certificate; no restart of the cluster | REQ-018 AC3, AC4 |

Criteria with no operator surface are verified by the test specifications instead: REQ-009 AC1 and AC2 beyond what O7 shows, REQ-010 AC3, AC5 and AC6, REQ-011 AC2, REQ-021 AC1 to AC3.

```mermaid
stateDiagram-v2
    [*] --> joining: node starts with seeds, or restarts as a member
    [*] --> up: first node of a one-node cluster
    joining --> up: joined, each shard recovered or reported offline
    joining --> [*]: join refused (logged on the node)
    up --> down: unreachable 30 s
    joining --> down: unreachable 30 s
    leaving --> down: unreachable 30 s
    down --> joining: reachable again
    up --> leaving: decommission
    leaving --> up: decommission cancelled
    leaving --> [*]: last replica moved, safe to remove
    down --> [*]: removed
```

A node that went down while leaving comes back through `joining` to `up`, and its decommission is cancelled; request it again if it is still wanted.

**O0 in steps.**

1. Put a secret of 32 to 256 bytes (proposed) in `artemis.security.initial-admin-secret`, with the same value on every node that forms the cluster. Another length stops start-up with the invalid-secret message, which never shows the value (REQ-016 AC3).
2. Start the nodes. While the cluster has no credential, it creates `initial-admin`, holding cluster admin, from that secret.
3. Create your own cluster-admin credential (O9), then revoke `initial-admin`. Revoking it first is refused with `LAST_CLUSTER_ADMIN`.
4. Remove the setting. Once a credential exists the setting has no effect, and leaving it out is normal.

A cluster with no credential and no such setting refuses every request with `UNAUTHENTICATED` and logs why; setting it and restarting a node fixes that.

**O14 in steps.**

1. Make sure the node is really off and will not come back. A network fault can make a running node look `down`, and removing nodes on both sides of a split network leaves two separate clusters.
2. Call `RemoveNode` with the node's id. When no acknowledged write can be lost, the node leaves the cluster and the shards it held accept writes again (REQ-012 AC9, AC15). That is the usual case when one node died, also in a cluster of two.
3. Otherwise the call is refused with `REMOVAL_WOULD_LOSE_DATA` and nothing has changed. The error lists the shards at risk with their collections, the other `down` nodes that hold copies of them, and a `confirmation` value (REQ-012 AC10). Bringing any of those nodes back is better than going on.
4. To go on, call `RemoveNode` again with that `confirmation`. Each listed shard continues from its most complete healthy replica that is up, or starts empty when there is none, and its copies on every `down` node are given up, also on nodes not removed yet (REQ-012 AC14). If the list has changed since, the call is refused again with the new list.
5. Repeat for each other dead node. Shards already settled in step 4 lose nothing more; a dead node may still hold other shards at risk, which are then listed.
6. Keep every removed node switched off, or clear its data directory before it starts again. A removed node that reaches the cluster stops by itself. Several that return together and cannot reach it may serve their old data (REQ-012 AC11).

A node that cannot reach a majority of the cluster's records answers `UNAVAILABLE` to everything else, but `GetClusterStatus` and `RemoveNode` still work there, also just after a restart. They accept a cluster admin, or the recovery secret of O15 in place of a credential (REQ-012 AC12).

**O15 in steps.**

1. Put a new secret of 32 to 256 bytes (proposed) in `artemis.security.recovery-admin-secret` on one node and restart it.
2. The cluster creates a credential named `recovered-admin-{n}`, holding cluster admin, from that secret. If too few nodes are up to create it, the node logs that recovery is waiting; send the secret itself as the credential to that node to read the status and remove dead nodes (O14). The credential is created as soon as the records can be changed (REQ-016 AC9).
3. Use it to create your own credential (O9), revoke it and remove the setting.

The same value never works twice, so a forgotten setting does not bring a revoked credential back. Anyone who can edit a node's configuration and restart it can do this: protect the node's files as you would a cluster-admin secret.

## Surfaces

### Node configuration

Settings come from the node's `application.yml` and environment variables, where `ARTEMIS_STORAGE_DATA_DIR` sets `artemis.storage.data-dir` (Micronaut's mapping). An unknown setting under `artemis.` in the configuration file, or an invalid value from either source, stops start-up (REQ-014 AC7). Unknown `ARTEMIS_` environment variables are only logged, because unrelated tools may set them, and other prefixes, such as `micronaut.`, are not checked. `artemis.storage.data-dir` exists today; the others are proposed.

| Setting | Default | Meaning |
|---|---|---|
| `artemis.storage.data-dir` | `data` in `StorageConfiguration`; the node's `application.yml` sets `./data` | Directory for this node's data |
| `artemis.storage.sync-policy` | `per-write` | `per-write` or `interval` (REQ-009 AC5) |
| `artemis.storage.sync-interval-ms` | `10` | Interval between syncs under `interval`, 1 to 1000 (REQ-009 AC5, AC7) |
| `artemis.storage.memory-mib` | three quarters of the machine's memory | Memory for recent writes, for data read from disk, and for the search graphs of the node's shards; 1024 or more. The node needs the Java heap and waiting writes on top of it (DES-005). Start the node with its start script, which raises Java's limit of direct memory; without it, pass `-XX:MaxDirectMemorySize` yourself, or the node does not start (ADR-004) |
| `artemis.client.address` | `0.0.0.0:7700` | Address and port for clients (ADR-010) |
| `artemis.cluster.node-id` | none; `node-1` for a one-node cluster in development mode | Name of this node, unique in the cluster: 1 to 64 ASCII letters, digits, '_' or '-', starting with a letter (REQ-018 AC6) |
| `artemis.cluster.address` | `0.0.0.0:7701` | Address and port for other nodes (ADR-011) |
| `artemis.cluster.advertised-address` | the host name with the port of `artemis.cluster.address` | Address that other nodes use to reach this node |
| `artemis.cluster.seeds` | empty | Addresses of existing nodes; a node with no seeds and no earlier membership forms its own one-node cluster |
| `artemis.cluster.failure-domain` | empty | Label such as a zone; replicas are spread as evenly as possible over the labels (REQ-011 AC10). Searches prefer replicas with the node's own label (DES-002) |
| `artemis.replication.lease-reads` | `auto` | `auto`, `on` or `off`. `auto` lets leaders answer under a lease on a physical machine only; a virtual machine confirms each read with a majority instead (ADR-023). Set `on` only where the machine's clocks keep counting while the provider pauses it. Any other value stops start-up with "Invalid setting value" |
| `artemis.cluster.replication-factor` | `3` | Configured replicas per shard, an odd number from 1 to 7. Read once, when the cluster forms, and fixed from then on (proposed); afterwards a node with a different value logs a warning and uses the cluster's. With fewer members than this, shards have one replica per member (REQ-011 AC8) |
| `artemis.rebalance.max-rate-mib-per-s` | `50` | Data movement limit per node (REQ-012 AC4) |
| `artemis.rebalance.settle-minutes` | `5` | How long an imbalance must last before moves start (REQ-012 AC6) |
| `artemis.security.initial-admin-secret` | none | Secret for the first credential, 32 to 256 bytes (O0, REQ-016 AC5) |
| `artemis.security.recovery-admin-secret` | none | Secret for a new cluster-admin credential when all others are lost, 32 to 256 bytes (O15, REQ-016 AC7) |
| `artemis.tls.certificate`, `artemis.tls.private-key`, `artemis.tls.ca` | none | Node certificate, key and cluster authority. Required, except for a one-node cluster in development mode (REQ-018 AC5); re-read when the files change (REQ-018 AC4) |
| `artemis.audit.retention-days` | `90` | How long audit events are kept, 1 or more (REQ-020 AC3) |
| `artemis.monitoring.port` | `9090` | Port for the health and metrics endpoints (REQ-015 AC5) |
| `artemis.tls.allow-plaintext-clients` | `false` | Development mode: plaintext client connections allowed (REQ-018 AC1). Node-to-node traffic is always encrypted (REQ-018 AC3) |
| `artemis.observability.trace-sample-rate` | `0.01` | Fraction of requests traced, 0 to 1 (REQ-015 AC3). |
| `artemis.observability.trace-endpoint` | empty | Address that receives traces by OTLP; empty sends none (ADR-015) |

`artemis.cluster.node-id` must match the node id in the node's certificate (REQ-018 AC6) and cannot change once the node has data.

### Administration operations

All need cluster admin, except that `admin` on a collection also allows `GrantPermission` and `RevokePermission` with that `collection` (REQ-014 AC6, proposed). Those calls and `SetStorageQuota` act on one collection and follow the collection check of UX-001: no permission on it gives `COLLECTION_NOT_FOUND`, and some but not enough gives `PERMISSION_DENIED` (REQ-017 AC1, AC5). All others answer `PERMISSION_DENIED` to a caller without cluster admin before looking up any name (REQ-017 AC10). Collection create, describe, list and drop are in UX-001, and so are the rules for what a caller with partial, full or no access to a collection sees.

| Operation | Request fields | Success response fields |
|---|---|---|
| `GetClusterStatus` | — | `nodes[]`: `id`, `address`, `state` (`joining`, `up`, `down`, `leaving`), `failure_domain`, `lease_reads` (`on` or `off`, as the node chose at start), `replica_count`, `data_bytes`; `shard_count`, `configured_replicas`, `effective_replicas`, `under_replicated_shards` (fewer replicas than configured), `unavailable_shards` (no majority of replicas up and undamaged, so no writes), `damaged_shards` (a replica offline because it is damaged), `shards_sharing_domain`, `problem_shards[]` (each under-replicated, unavailable or damaged shard: `shard`, `collection`, `nodes[]`, `problems[]`; at most 1000), `problem_shards_truncated` (true when there are more), `cluster_records` (`ok`, or `no_majority`), `rebalance`: `moves_in_progress`, `bytes_remaining` |
| `DecommissionNode` | `node_id` | `node_id`, `replicas_remaining`, `safe_to_remove`, `waiting_reason` (empty while it makes progress) |
| `CancelDecommission` | `node_id` of a `leaving` node | — |
| `RemoveNode` | `node_id` of a `down` node, `confirmation` (optional, from a refused call) | `shards_at_risk[]` and `cluster_records_at_risk` as confirmed; empty and false when nothing could be lost |
| `CreateCredential` | `name` (unique; same rule as a collection name), `cluster_admin` (default false), `permissions[]` of `{collection, permission}` (optional) | `credential_id` (16 characters, ADR-013), `secret` (shown once): the whole API key to send |
| `ListCredentials` | — | `credentials[]`: `credential_id`, `name`, `created`, `cluster_admin`, `permissions[]` of `{collection, permission}`, `requests_per_second`, `requests_per_day` (0 when not set); never secrets |
| `RevokeCredential` | `credential_id` | — |
| `GrantPermission`, `RevokePermission` | `credential_id`, and either `collection` with `permission` (`read`, `write`, `admin`), or `cluster_admin: true` | — |
| `SetRateLimit` | `credential_id`, `requests_per_second` (0 removes it) | — |
| `SetRequestQuota` | `credential_id`, `requests_per_day` (0 removes it) | — |
| `SetStorageQuota` | `collection`, exactly one of `max_records` or `max_bytes` (0 removes it) | — |
| `ListStorageQuotas` | — | `quotas[]`: `collection`, `max_records` or `max_bytes`, `used` |
| `ReadAuditLog` | `since`, `until`, `identity` (optional), `operation` (optional), `limit` (optional, 1 to 1000, default 100), `cursor` (optional) | `events[]`: `time`, `identity`, `client_address`, `operation`, `target`, `outcome`, `count` (1, or the number of events combined into one, REQ-020 AC4); `next_cursor` when there are more |

Audit `operation` values: `collection.create`, `collection.drop`, `node.join`, `node.decommission`, `node.decommission_cancel`, `node.remove`, `node.remove_forced`, `credential.create`, `credential.recover`, `credential.revoke`, `permission.grant`, `permission.revoke`, `limit.set`, `quota.set`, `auth.failed`, `permission.denied`. For events with no caller (`node.join`, and creating the first or a recovered credential) `identity` is the node id; for a removal made with the recovery secret it is `recovery:{node id}`. For `auth.failed`, `identity` is the credential id the request presented, or `unknown` when none could be read. `outcome` is `success`, `refused` (permission, validation or a rule such as the last cluster admin) or `failed`. A request answered `COLLECTION_NOT_FOUND` because the caller has no access is recorded as `permission.denied`, so operators can tell it from a wrong name (REQ-017 AC4). Reading status, lists or the audit log changes nothing and is not audited (REQ-020 AC1). A combined event (REQ-020 AC4, AC6) has `count` above 1 and the time of its first failure. Its `identity` and `target` are `multiple` when they differ, and so are `client_address` and `operation` in the event for the rest.

### Endpoints for monitoring

| Endpoint | Returns |
|---|---|
| `/health/live` | 200 with `{"status":"live"}` while the process runs (REQ-015 AC4) |
| `/health/ready` | 200 once the node has joined and each of its shards is recovered or reported offline, with `{"status":"ready","offline_shards":[…]}`. Before that, and while the node cannot confirm the cluster's records, 503 with `{"status":"not ready","reason":"…"}` (REQ-015 AC4, AC6) |
| `/metrics` | Metrics in Prometheus text format, with the families REQ-015 AC1 lists; metric names and log field names are set in DES-011 |

Every other path answers 404, and every method but `GET` 405. The endpoints listen on `artemis.monitoring.port`, need no credential and use no TLS. They show shard ids but never collection names, keys or data (REQ-015 AC5).

## States

Administration operations are synchronous: the response arrives once the change is recorded, or at the deadline. Long-running work (rebalancing, decommissioning) is followed by calling status again.

| Surface | Empty | In progress | Error | Success |
|---|---|---|---|---|
| `GetClusterStatus` | One node, no collections: `shard_count: 0` | `rebalance.moves_in_progress` above 0 while data moves | Common errors | Full member list |
| `DecommissionNode` | Not applicable: acts on one node | `safe_to_remove: false` with `replicas_remaining`; call again to follow progress. `waiting_reason` is set when no node can take the rest: bring up or add a node, or cancel | `DECOMMISSION_WOULD_UNDER_REPLICATE`, `NODE_NOT_FOUND`, `NODE_NOT_UP` | `safe_to_remove: true`, also when repeated after the node has left status |
| `CancelDecommission` | Cancelling for a node that is `up` succeeds and changes nothing | Waits until recorded | `NODE_NOT_FOUND` (also once the node has left), `NODE_NOT_UP` | Empty body; the node is `up` again |
| `RemoveNode` | Not applicable: acts on one node | Waits until recorded; status then shows replicas being rebuilt, or shards under-replicated when no node can take them | `NODE_NOT_FOUND`, `NODE_NOT_DOWN`, `REMOVAL_WOULD_LOSE_DATA` | The node is gone from status, and the shards it held accept writes |
| `CreateCredential` | Not applicable: creates something | Waits until every node that serves requests knows the credential | `CREDENTIAL_EXISTS`, `COLLECTION_NOT_FOUND` when a collection in `permissions` does not exist, `INVALID_PERMISSION`, `INVALID_ARGUMENT`; no credential is created | Secret returned once |
| `ListCredentials` | Never empty: calling it takes a cluster-admin credential, and the last one cannot be revoked (REQ-017 AC8) | Waits for the read only | Common errors | Every credential, no secrets |
| `RevokeCredential` | Not applicable: acts on one credential | Waits until recorded; every node rejects it within 10 s (REQ-016 AC2) | `CREDENTIAL_NOT_FOUND`, `LAST_CLUSTER_ADMIN` | Empty body |
| `GrantPermission`, `RevokePermission` | Revoking a permission that was not granted succeeds and changes nothing. Access that comes with collection `admin` or cluster admin stays until that is revoked | Waits until recorded; in force on every node within 10 s (REQ-017 AC2) | `CREDENTIAL_NOT_FOUND`, `COLLECTION_NOT_FOUND`, `INVALID_PERMISSION`, and for a revoke `LAST_CLUSTER_ADMIN` | Empty body |
| `SetRateLimit`, `SetRequestQuota` | 0 removes the limit | Waits until recorded | `CREDENTIAL_NOT_FOUND`, `INVALID_ARGUMENT` (negative value) | Empty body |
| `SetStorageQuota` | 0 removes the quota | Waits until recorded | `COLLECTION_NOT_FOUND`, `INVALID_ARGUMENT` (negative, or both or neither of `max_records` and `max_bytes`) | Empty body |
| `ListStorageQuotas` | `quotas: []` when none is set | Waits for the read only | Common errors | Every quota in force with its use |
| `ReadAuditLog` | `events: []` for a window with no events | Waits for the read only | `INVALID_ARGUMENT` (`since` after `until`, or a bad `limit` or `cursor`); `UNAVAILABLE` while audit storage has no majority | Events in time order, one page at a time |
| `/health/live` | Not applicable: always has an answer | Not applicable: answers at once | No response means the process is not running | 200 |
| `/health/ready` | 200 on a node that holds no shards, once its warm-up is done | 503 `warming up`, then `recovering shards: {n} of {total} done` | 503 `not joined: {reason}`, the reason being `seeds unreachable`, `certificate refused`, `node id in use`, `no longer a member` or `cluster records have no majority`; 503 `not serving: cluster records cannot be confirmed` on a node that had joined. `GetClusterStatus` and `RemoveNode` still work there (O14). 503 `shutting down` while the node stops, and 503 `certificate expired` | 200; the body lists, by shard id, shards that are offline because they are damaged with no healthy replica |
| `/metrics` | Families with no samples yet appear with no values | Not applicable: answers at once | No response means the process is not running | Metrics text |
| Node start-up | A new data directory starts with no shards | Log line per shard recovered | Start-up stops with the setting or file named (messages below) | `Node {id} ready` log line |
| Node start-up with an empty data directory, for a node id the cluster knows as a member | The node rejoins under its id with its member number, with no command (DES-009); `GetClusterStatus` shows it `up`, and its replicas in `damaged_shards` and `under_replicated_shards` until they are copied again | Log line per replica copied | As for any start | `Node {id} ready` |
| Node down (O6) | A node that held no replicas leaves nothing to rebuild | `under_replicated_shards` falls as replicas are rebuilt | No node can take the replicas: shards stay under-replicated and the log says so | `under_replicated_shards: 0` |
| Certificate rotation (O13) | Not applicable: unchanged files cause nothing | The node re-reads changed files at once | Load failure logged; the node keeps its current certificate | New certificate logged with its expiry |

Every administration operation can also return the common errors of UX-001. A caller who holds cluster admin never gets `RATE_LIMITED` or `REQUEST_QUOTA_EXCEEDED` here (REQ-019 AC5). `UNAVAILABLE` means that too few nodes are up to confirm or record the change, or that 10,000 audit events wait to be stored. The second case never stops `RevokeCredential`, `RemoveNode` or the recovery of O15 (REQ-020 AC9). Nothing was changed.

**Timeouts.** An administration operation that changes something carries `outcome_unknown: true` on `TIMEOUT`. Repeating it is safe, except `CreateCredential`, whose `TIMEOUT` has `retryable: false` and its own message below: a first attempt may have made a credential whose secret nobody saw. List the credentials, revoke any you did not receive, and create a new one.

## Content

**Log messages:**

| Event | Message |
|---|---|
| Unknown setting | `Unknown setting '{name}' in {source}. Remove it or check its spelling, then restart.` |
| Invalid setting value | `Setting '{name}' has invalid value '{value}': {rule}. Fix it, then restart.` |
| Invalid secret | `Setting '{name}' is invalid: it must be 32 to 256 bytes of printable ASCII without spaces, and must not start with artemis_. Fix it, then restart.` Used for both `*-secret` settings; their values are never logged |
| Recovery refused | `artemis.security.recovery-admin-secret was not used: 10 credentials with an operator-chosen secret exist. Revoke one, then restart.` |
| No first credential | `No credential exists and artemis.security.initial-admin-secret is not set. Set it and restart; every request is refused until then.` |
| Unknown environment variable | `Environment variable {name} matches no Artemis setting and is ignored. Check its spelling if you meant to set one.` |
| Replication factor differs | `artemis.cluster.replication-factor is {value} on this node, but the cluster uses {cluster_value}; using {cluster_value}. Make the setting match.` |
| Plaintext enabled | `Development mode: plaintext client connections are enabled. Do not use this setting in production.` |
| Node ready | `Node {id} ready: sync policy {policy}, client TLS {on/off}, {shards} shards.` |
| Damage found, repairing | `Shard {shard} is damaged at {file} offset {offset}; recovering it from node {node}.` |
| Damage found, no replica | `Shard {shard} is damaged at {file} offset {offset} and no healthy replica exists; the shard stays offline. Bring back a node that held a replica of it, or drop the collection and load it again.` |
| Data directory in use | `Data directory {data_dir} is used by another process. Stop that process, or set artemis.storage.data-dir to another directory, then restart.` |
| Unknown file version | `{file} has format version {version}, but this node knows only {known}. Start the version of Artemis that wrote it. No data was changed.` |
| No hard links | `The file system of {data_dir} does not support hard links, which Artemis needs. Use one that does, such as ext4, XFS or NTFS, then restart.` |
| Disk low | `The disk of {data_dir} has {free} free; below {reserve}, this node takes no puts for shards it leads. Free space, or add a node.` |
| Disk full | `The disk of {data_dir} has {free} free; below {limit}, this node takes no writes. Free space, or add a node.` |
| Disk has space again | `The disk of {data_dir} has {free} free; this node takes writes again.` |
| Peer refused | `Refused connection from {address}: its certificate is not signed by the cluster authority. Check the peer's certificate against artemis.tls.ca.` |
| Node id missing | `artemis.cluster.node-id is not set. Set it to the node id in this node's certificate, then restart.` |
| Node id does not match | `artemis.cluster.node-id is '{id}', but {source} names node '{other_id}'. Make them match, then restart.` where the source is the certificate or the data directory |
| Certificate setting missing | `{setting} is not set. A node needs its certificate, private key and certificate authority. Set it and restart. Only a one-node development cluster can run without: set artemis.tls.allow-plaintext-clients to true and remove artemis.cluster.seeds.` |
| Join failed | `Could not join the cluster through {address}: {reason}. Retrying. Check the address and that this node's certificate is signed by the cluster authority.` |
| Certificate unreadable at start | `Cannot read {setting} at {file}: {reason}. Fix the path or file permissions, then restart.` |
| Certificate expired at start | `The node certificate in {file} ended on {date}. Replace it with a valid one, then restart.` |
| Certificate not yet valid | `The node certificate in {file} is valid only from {date}. Check this machine's clock or the certificate, then restart.` |
| Certificate of another authority | `The node certificate in {file} is not signed by an authority in artemis.tls.ca. Use a certificate of the cluster authority, then restart.` |
| Key does not match | `The private key in {file} does not belong to the certificate in {certificate}. Supply the matching key, then restart.` |
| Certificate names no node | `The node certificate in {file} names no node: it has no name urn:artemis:node:<id>. Add the name for this node, then restart.` |
| Certificate reloaded | `Loaded new certificate from {file}; valid until {date}.` |
| Certificate reload failed | `Could not load the new certificate from {file}: {reason}. The node keeps its current certificate; fix the file and it is read again.` Logged at most once an hour while the same failure lasts |
| Authority dropped | `The new authority file {file} no longer holds the authority {subject}, which is still valid. It is used; if the file was cut short, copy it again.` |
| Certificate expires soon | `The node certificate in {file} ends on {date}, in {days} days. Replace the file; the node reads it without a restart.` Logged once a day from 30 days before the end |
| Certificate expired | `The node certificate in {file} ended on {date}. Peers and clients refuse it, and the node reports not ready. Replace the file.` Logged once a minute |
| Distance check failed | `The distance functions gave wrong results on this machine: {detail}. Check the processor and the Java runtime, then restart.` |
| Trace endpoint not encrypted | `artemis.observability.trace-endpoint uses http, so traces are sent without encryption. Use https unless the collector runs on this host.` |
| Shard metrics left out | `This node holds {replicas} replicas, more than {limit}; metrics by shard are left out and only totals are shown.` Logged once a day |
| Log lines dropped | `{count} log lines were dropped in the last minute because the log output was too slow. Check the log collector.` Logged at most once a minute |
| Traces dropped | `{count} spans were dropped in the last minute: {reason}. Check the trace endpoint.` Logged at most once a minute |
| Node down | `Node {id} unreachable for {seconds} s; marked down. Re-replicating {n} shards. Restart the node, or remove it if it will not return.` |
| No re-replication target | `No node can take replicas of {n} shards; they stay under-replicated. Add a node.` |
| Node removed (logged by the cluster) | `Node {id} was removed from the cluster; {n} shards may have lost acknowledged writes.` (the second part only when forced) |
| Decommission cancelled by an outage | `Node {id} went down while leaving and has returned; its decommission is cancelled. Request it again if you still want it.` |
| Recovery waiting | `artemis.security.recovery-admin-secret is set, but too few nodes are up to create the credential. Until then the secret itself works on this node for the cluster status and for removing dead nodes.` |
| Former member returns (logged on that node, which stops) | `This node is no longer a member of the cluster. To join again as a new node, clear {data_dir} and restart.` |
| Node belongs to another cluster (logged on that node, which stops) | `Node {address} lists this node as a member of cluster {id}, but this node formed a cluster of its own. To join that cluster, set artemis.cluster.seeds, clear {data_dir} and restart.` |
| Cluster admin recovered | `Created cluster-admin credential {name} from artemis.security.recovery-admin-secret. Remove the setting.` |
| Recovery secret already used | `artemis.security.recovery-admin-secret has been used before and is ignored. Remove it, or set a new value.` |
| Decommission done | `Node {id} holds no replicas and is safe to remove.` |

**Administration errors**, in addition to the common errors:

| Code | Retryable | Message | Extra fields |
|---|---|---|---|
| `NODE_NOT_FOUND` | no | Node '{id}' is not a member of this cluster. Check the id in the cluster status. | |
| `DECOMMISSION_WOULD_UNDER_REPLICATE` | no | Node {id} cannot be decommissioned: {n} other nodes are up, and {rf} are needed for {rf} replicas. Bring up or add {missing} more first. | `nodes_up`, `nodes_needed` |
| `NODE_NOT_UP` | no | Node {id} is {state}; this needs a node that is running and has joined. If it is down and will not return, remove it; if it is joining, wait until it is up. | `state` |
| `NODE_NOT_DOWN` | no | Node {id} is {state}; only a node that is down can be removed. If it has just stopped, wait 30 s and try again. If it is running and you want it out of the cluster, decommission it. | `state` |
| `REMOVAL_WOULD_LOSE_DATA` | no | Removing node {id} could lose acknowledged writes in {n} shards. Bring back node {id} or one of the other down nodes listed, if you can. To go on anyway, repeat the request with this confirmation; the listed shards then give up their copies on every down node. | `shards_at_risk[]` of `{shard, collection, starts_empty}`, `other_down_nodes[]`, `cluster_records_at_risk` (true when the cluster's own records could lose changes), `confirmation` |
| `LAST_CLUSTER_ADMIN` | no | This would leave the cluster with no cluster admin. Give another credential cluster admin first. | |
| `CREDENTIAL_NOT_FOUND` | no | Credential '{id}' does not exist or is already revoked. Check the id: a cluster admin can list credentials, and its holder sees it in GetMyPermissions. | |
| `CREDENTIAL_EXISTS` | no | A credential named '{name}' already exists. Use another name, or revoke it first. | |
| `TIMEOUT` on `CreateCredential` | no | The request passed its deadline of {deadline_ms} ms, and the credential may exist. List the credentials, revoke the one named '{name}' if it is there, then create it again. | `outcome_unknown` |
| `INVALID_PERMISSION` | no | Permission '{permission}' is invalid. Give a collection with read, write or admin, or cluster_admin, but not both. | |

`CreateCredential` returns `secret` only once. The operator guide (GUIDE-002) tells the operator to copy it at once, because Artemis stores only a hash.

## Accessibility

- Status, credentials, audit events and errors are structured fields with stable names, so scripts and monitoring never parse text.
- Logs are one JSON event per line with `request_id` where there is one (REQ-015 AC2).
- Node states are words (`up`, `down`), never only a colour or an icon in any tool built on top.
- Every error and failure log message names the fix.

## Open questions

- (smari) Confirm ports 7700 and 7701 (proposed).
- (smari) Confirm `artemis.storage.memory-mib`, with three quarters of the machine's memory as default and 1024 as minimum (proposed). Search graphs live in it since CR-004.
- (smari) Is a command-line tool for operators wanted in v1, wrapping these operations? This specification assumes the API alone.
- (smari) Confirm the setting names, defaults and allowed ranges, endpoint paths and port 9090, operation names, audit operation and outcome values, and the length of 32 to 256 bytes for the initial and recovery secrets (all proposed).
- (smari) Credentials and permissions are managed through this API (proposed), not configuration files, except the first credential (O0) and recovery (O15).
- (smari) Unknown settings stop start-up only in the configuration file; unknown `ARTEMIS_` environment variables are logged (proposed). Confirm.
- (smari) The configured number of replicas cannot change after the cluster forms (proposed). Should v1 allow changing it?
- (smari) A node that goes down while leaving has its decommission cancelled when it returns (proposed). Confirm.
