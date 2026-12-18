---
id: GUIDE-002
type: guide
title: Operator guide and runbooks
status: draft
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-002, REQ-009, REQ-010, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  ux: [UX-002]
  changes: [CR-002]
---

## Who this is for

Operators who run an Artemis cluster. After this guide you can plan and secure nodes, form and grow a cluster, give access, set limits, watch health, and recover from node failures, lost credentials and damaged disks.

UX-002 is the full contract: every setting, operation, state and message. This guide shows how to use it. Administration operations travel over the client API, so you call them with the same tools as GUIDE-001, holding a cluster-admin credential.

## Tasks

### Plan the nodes

1. **Operating system:** run production on Linux (ADR-001). Windows and macOS are for development only, because they do not sync a directory after a rename.
2. **Disk:** give each node one data directory on a local disk, such as NVMe, with a file system that has hard links, such as ext4 or XFS. Only the user that runs Artemis may read it. Keep at least 120 GiB, so the reserve for compaction fits.
3. **Memory:** set `artemis.storage.memory-mib`, at least 1,024. By default it is half of the machine's memory; the Java heap and waiting writes come on top. The recommended total will be set from measurements of the first builds.
4. **Nodes:** run at least 3 nodes for 3 replicas, the default. Give each node a `artemis.cluster.failure-domain` label, such as its zone, when you have several. Use the same number of nodes in each domain, or the smallest domain limits capacity.
5. **Network:** open three ports on each node:

   | Port | Default | Who may reach it |
   |---|---|---|
   | Client, `artemis.client.address` | 7700 | Applications and operators |
   | Node, `artemis.cluster.address` | 7701 | Other nodes only |
   | Monitoring, `artemis.monitoring.port` | 9090 | Your monitoring hosts only. It has no credential and no TLS |

6. **Floods:** a node limits connections and handshakes from each address, but many addresses together can still fill it. Put the client port behind a firewall or load balancer that limits them, and keep a path for operators that bypasses it.

### Make certificates

1. Create a certificate authority for the cluster. Keep its private key off the nodes.
2. For each node, issue a certificate that names it in a Subject Alternative Name `urn:artemis:node:<node id>`. Add the DNS names or addresses that clients use, as usual for TLS.
3. Give each node its certificate with the chain to the authority, its private key in PKCS#8, and the authority file:

   ```yaml
   artemis:
     cluster:
       node-id: node-1
     tls:
       certificate: /etc/artemis/node-1.crt
       private-key: /etc/artemis/node-1.key
       ca: /etc/artemis/cluster-ca.crt
   ```

**Result:** nodes accept each other only with certificates of that authority, and clients connect with TLS 1.3.

### Start a one-node cluster for development

1. Leave out the three certificate settings and the seeds, and set `artemis.tls.allow-plaintext-clients: true`.
2. Set `artemis.security.initial-admin-secret` (see the next task) and start the node.

**Result:** "Plaintext enabled" in the log, then "Node ready". Never use this mode in production.

### Form a cluster and make the first credential

1. Generate a random secret of 32 to 256 printable ASCII bytes, without spaces, not starting with `artemis_`. For example: `openssl rand -base64 48`.
2. Put the same secret in `artemis.security.initial-admin-secret` on every node that forms the cluster.
3. List all of them in `artemis.cluster.seeds` on each node, with their node port addresses.
4. Start the nodes, in any order.
5. Connect with the secret as your API key. It is the credential `initial-admin`, holding cluster admin.
6. Call `CreateCredential` with `cluster_admin: true` for yourself. **Copy `secret` at once:** it is shown only once, and Artemis keeps only a hash.
7. Revoke `initial-admin` with `RevokeCredential`, and remove the setting from every node.

**Result:** `GetClusterStatus` lists every node `up`. With 3 or more nodes, no shard is under-replicated.

A node with no seeds forms a cluster of its own. Give every node seeds once the cluster has more than one node.

### Add a node

1. Issue its certificate, and start it with the address of any member in `artemis.cluster.seeds`.

**Result:** it goes `joining`, then `up`. Data moves to it until each node holds within 10% of the mean, at most `artemis.rebalance.max-rate-mib-per-s` per node, 50 MiB/s by default. Imbalances shorter than `artemis.rebalance.settle-minutes`, 5 by default, move nothing.

### Check cluster health

1. Call `GetClusterStatus`.

**Result:** each node with its state, replicas and data size; and the counts of shards that are under-replicated, unavailable or damaged, with up to 1,000 of them named. `cluster_records` says whether the cluster's own records have a majority.

### Monitor and trace

1. Scrape `/metrics` on the monitoring port of every node, in Prometheus format. The metrics are listed in DES-011.
2. Point load balancers and orchestrators at `/health/ready` for readiness, and `/health/live` for liveness.
3. Collect each node's standard output: one JSON line per event, with `request_id` on every line of a request.
4. To trace, set `artemis.observability.trace-endpoint` to an OTLP collector over `https`, and `artemis.observability.trace-sample-rate`, 0.01 by default.

**Result:** to follow a slow request, search the logs of all nodes for its `request_id`, then its trace.

- Families named `artemis_cluster_*` and `artemis_rebalance_moves` appear only on the node that leads the cluster's records. Take the maximum over all nodes, not the sum.
- When the cluster's records lose their majority, every node reports not ready. A load balancer then sends nothing anywhere. Reach a node directly for `GetClusterStatus` and `RemoveNode`.

### Manage access

1. Create credentials with `CreateCredential`, with permissions on collections, or cluster admin. Copy `secret` at once.
2. Grant and revoke with `GrantPermission` and `RevokePermission`. A collection's `admin` may do this for that collection.
3. Revoke a credential with `RevokeCredential`.

**Result:** every change is in force on every node within 10 s. Revoking the last cluster admin is refused with `LAST_CLUSTER_ADMIN`.

### Set limits

1. `SetRateLimit` and `SetRequestQuota` per credential; `SetStorageQuota` per collection, in records or bytes. A value of 0 removes a limit.
2. Read them back with `ListCredentials` and `ListStorageQuotas`.

**Result:** daily quotas reset at 00:00 UTC. Limits never refuse a cluster admin's administration.

### Choose durability

1. Keep `artemis.storage.sync-policy: per-write`, the default, unless you accept losing data on a power loss.
2. With `interval`, `artemis.storage.sync-interval-ms` sets the interval, 10 ms by default, from 1 to 1,000.

**Result:** "Node ready" names the policy. Under `interval`, a process crash loses nothing, but **a power loss can lose up to one interval of acknowledged writes on that node** (REQ-009 AC7). A write is lost only when every replica that held it loses power within that interval. Spread replicas over failure domains with separate power to make that unlikely.

### Decommission a node

1. Call `DecommissionNode` with its id.
2. Call it again to follow `replicas_remaining`, until `safe_to_remove: true` and the log says "Decommission done".
3. Stop the node, and clear its data directory before it is used again.

**Result:** no shard has fewer replicas during the move. `CancelDecommission` stops it while the node is `leaving`. With too few other nodes up, it is refused with `DECOMMISSION_WOULD_UNDER_REPLICATE`.

### Ride out a node failure

Nothing is needed at first. Shards whose leader was on the node accept writes again within 10 s. After 30 s the node is `down`, and its replicas are rebuilt on other nodes within a minute.

1. Restart the node if you can. It returns through `joining` to `up`.
2. If no node can take its replicas, "No re-replication target" is logged; add a node.

### Remove a dead node

1. Make sure the node is really off and will not come back. A network fault can make a running node look `down`; removing nodes on both sides of a split network leaves two clusters.
2. Call `RemoveNode` with its id. When no acknowledged write can be lost, it is removed and its shards accept writes again.
3. Otherwise you get `REMOVAL_WOULD_LOSE_DATA` with the shards at risk and a `confirmation`. Bringing back one of the listed down nodes is better than going on.
4. To go on anyway, call `RemoveNode` again with that `confirmation`. Each listed shard continues from its most complete healthy replica, or starts empty.
5. Keep every removed node off, or clear its data directory before it starts. One that reaches the cluster stops by itself, with "Former member returns".

Without a majority of the cluster's records, `GetClusterStatus` and `RemoveNode` still work on a node you reach directly, with a cluster admin or the recovery secret.

### Recover a lost cluster admin

1. Generate a new random secret, put it in `artemis.security.recovery-admin-secret` on one node, and restart it.
2. Use the secret as your API key. The log says "Cluster admin recovered" and names the credential `recovered-admin-{n}`.
3. Create your own credential, revoke the recovered one, and remove the setting.

**Result:** the recovery is in the audit log. If too few nodes are up, the log says "Recovery waiting"; the secret then allows `GetClusterStatus` and `RemoveNode` on that node until the credential can be made. A secret works only once. Anyone who can change a node's configuration and restart it can do this, so protect those files like a cluster-admin secret.

### Rotate certificates

1. To change the authority, first add the new authority to `artemis.tls.ca` on every node, keeping the old one.
2. Replace each node's certificate and key files. The node reads them within 10 s, without a restart, and logs "Certificate reloaded".
3. Once every node uses a certificate of the new authority, remove the old authority from the file.

**Result:** no request fails. The log warns once a day from 30 days before a certificate ends; after it ends the node reports not ready.

### Review the audit log

1. Call `ReadAuditLog` with `since` and `until`, and optionally `identity` and `operation`.
2. Follow `next_cursor` for more.

**Result:** who changed what, failed logins and refusals, kept for 90 days (`artemis.audit.retention-days`). Floods appear as combined events with a `count`.

### Restart after a crash

1. Start the node again.

**Result:** each shard recovers its log, then "Node ready". Damage is repaired from another replica ("Damage found, repairing"). A shard with no healthy replica stays offline ("Damage found, no replica").

### Start again when the cluster's records are lost

If no copy of the cluster's own records is whole, a removal is refused and the cluster cannot go on.

1. Keep the old data directories as they are.
2. Form a new cluster with new data directories, as above.
3. Load the data into it again from your source of truth.

## When something fails

Every message of UX-002 names its fix. The ones below need more than the message says.

| Message or code | What it means | What to do |
|---|---|---|
| Unknown setting, Invalid setting value, Invalid secret, Node id missing | A setting is wrong; the node does not start | Fix the named setting and restart |
| Certificate setting missing, Certificate unreadable at start, Certificate expired at start, Certificate not yet valid, Certificate of another authority, Key does not match, Certificate names no node, Node id does not match | The node's certificate files are wrong | Fix the named file, as in "Make certificates", and restart |
| Data directory in use | Another process holds the directory | Stop it, or use another directory |
| No hard links | The file system cannot split shards | Use ext4, XFS or another with hard links |
| Unknown file version | The files were written by another version | Start that version; nothing was changed |
| Distance check failed | The processor or Java runtime computes wrong results | Check the machine and runtime; do not run this node |
| Join failed, Peer refused | Wrong address, or a certificate of another authority | Check seeds and certificates |
| Node belongs to another cluster | The node formed its own cluster | Set its seeds, clear its data directory, restart |
| Former member returns | The node was removed | Clear its data directory to join as a new node |
| Disk low | Below the reserve; this node's shard leaders hand over or refuse puts | Free space or add a node; deletes still work |
| Disk full | No writes on this node | Free space or add a node at once |
| Damage found, no replica | A shard's only copies are damaged | Bring back a node that held it, or drop the collection and load it again |
| No re-replication target | Shards stay under-replicated | Add a node |
| Node down | A node is unreachable for 30 s | Restart it, or remove it if it will not return |
| Recovery refused | 10 credentials with an operator-chosen secret exist | Revoke one, then restart |
| Recovery secret already used | The setting was used before | Remove it, or set a new value |
| Certificate reload failed, Authority dropped | A new file is wrong or cut short | Copy the file again; the node keeps its current certificate |
| Certificate expires soon, Certificate expired | The node's certificate ends | Replace it, as in "Rotate certificates" |
| Log lines dropped, Traces dropped | The log collector or trace endpoint is too slow | Check the collector or endpoint |
| Trace endpoint not encrypted | Traces go over plain `http` | Use `https`, unless the collector runs on the same host |
| Shard metrics left out | More than 5,000 replicas on one node | Totals still work; add nodes to spread replicas |
| `NODE_NOT_DOWN` | The node is not `down` | Wait 30 s after it stopped, or decommission a running node |
| `NODE_NOT_UP` | The node is not `up` | Wait until a joining node is up; remove a down one |
| `DECOMMISSION_WOULD_UNDER_REPLICATE` | Too few other nodes are up | Bring up or add nodes first |
| `REMOVAL_WOULD_LOSE_DATA` | Removing could lose acknowledged writes | Bring back a listed node; or confirm, as in "Remove a dead node" |
| `LAST_CLUSTER_ADMIN` | No cluster admin would remain | Give another credential cluster admin first |
| `TIMEOUT` on `CreateCredential` | The credential may exist, and its secret is lost | List credentials, revoke the one with that name, create it again |
| `UNAVAILABLE` on every node | The cluster's records have no majority | Reach a node directly; check status; bring nodes back or remove dead ones |
