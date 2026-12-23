---
id: GUIDE-002
type: guide
title: Operator guide and runbooks
status: proposed
owner: smari
created: 2026-12-18
links:
  requirements: [REQ-002, REQ-009, REQ-010, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  ux: [UX-002]
  changes: [CR-002, CR-004, CR-005, CR-006]
---

## Who this is for

Operators who run an Artemis cluster. After this guide you can plan and secure nodes, form and grow a cluster, give access, set limits, watch health, and recover from node failures, lost credentials and damaged disks.

UX-002 is the full contract: every setting, operation, state and message. This guide shows how to use it. Administration operations travel over the client API, so you call them with the same tools as GUIDE-001, holding a cluster-admin credential.

## Tasks

### Plan the nodes

1. **Operating system and Java:** run production on Linux, with the Java virtual machine of Oracle GraalVM 25 (ADR-001). Windows and macOS are for development only; Windows cannot sync a directory after a rename.
2. **Disk:** give each node one data directory on a local disk, such as NVMe, with a file system that has hard links, such as ext4 or XFS. Only the user that runs Artemis may read it. Keep at least 120 GiB, so the reserve for compaction fits. Data on disk is not encrypted in v1; use disk encryption where you need it.
3. **Memory:** set `artemis.storage.memory-mib`, at least 1,024. By default it is three quarters of the machine's memory. The Java heap and waiting writes come on top: keep the start script's options, and give the heap 4 GiB by setting `JAVA_OPTS=-Xmx4g` (proposed). The start script also raises Java's limit of memory outside the heap (`-XX:MaxDirectMemorySize`); do not lower it in `JAVA_OPTS`, or a node with a larger `artemis.storage.memory-mib` does not start. A node started without the start script, with `java -jar` or in a container, needs `-XX:MaxDirectMemorySize=64t` given by hand. Use machines of at least 32 GiB: on smaller ones, lower `artemis.storage.memory-mib` so that it, the heap and 2 GiB more fit.
   - Searches are fastest when every replica's graph fits: about 4 KiB for each vector of 768 dimensions, times the replicas on the node. With 3 nodes and 3 replicas, each node holds every vector once.
   - When it does not fit, searches get slower, and `artemis_index_vectors_on_disk` shows which shards keep vectors on disk.
4. **Nodes:** run at least 3 nodes for 3 replicas, the default. Set `artemis.cluster.replication-factor` before the cluster forms: it is read once then and never changes. Give each node a `artemis.cluster.failure-domain` label, such as its zone, when you have several. Use the same number of nodes in each domain, or the smallest domain limits capacity.
5. **Network:** open three ports on each node:

   | Port | Default | Who may reach it |
   |---|---|---|
   | Client, `artemis.client.address` | 7700 | Applications and operators |
   | Node, `artemis.cluster.address` | 7701 | Other nodes only |
   | Monitoring, `artemis.monitoring.port` | 9090 | Your monitoring hosts and load balancers only. It has no credential and no TLS, and shows node ids, shard ids and counts; keep it on a private network |

6. **Floods:** a node limits connections and handshakes from each address, but many addresses together can still fill it. Put the client port behind a firewall or load balancer that limits them, and keep a path for operators that bypasses it.

### Run on cloud virtual machines

The targets of REQ-021 are measured on three AWS `i4i.4xlarge` machines (AC8 to AC12, proposed). Each has 16 virtual processors, 128 GiB and a local NVMe disk.

1. **Local disks are instance storage.** Their data survives a reboot, but not a stop, nor the failure of the host (REQ-009 AC10). Durability then rests on the replicas:
   - keep the configuration, the certificates and the start script on the machine's root volume, which is not instance storage. Only `artemis.storage.data-dir` goes on the local disk;
   - keep each machine's private address across a stop, or update the seeds of the others;
   - never stop more than one machine at a time; reboot instead of stopping when you only need a restart;
   - keep the machines on distinct hosts, for example with a placement group of the `spread` kind.
2. **A machine whose local disk comes back empty,** after a stop or a new host:
   1. Check that the empty directory is mounted where `artemis.storage.data-dir` points.
   2. Start the node with its configuration unchanged: the same node id, certificate and seeds. It rejoins under its id and gets its member number back, with no command (DES-009). Its replicas count as damaged and are copied again from the others.
   3. Wait until it is `up` and `under_replicated_shards` and `damaged_shards` are 0 before you touch the next machine.
   - If you already removed the node with `RemoveNode`, it cannot rejoin under its id; join it as a new node instead.
3. **Stopping the whole cluster.** v1 has no backup (REQ-009), so on instance storage no full stop is safe: every copy would be lost. Reboot the machines one at a time instead. A cluster that must survive a full stop runs on network disks (step 6).
4. **Losing a zone.** With all three machines in one zone, losing that zone can lose acknowledged writes (REQ-009 AC10). Spread them over three zones when that matters more than the faster searches of one zone.
5. **Zones.** Set `artemis.cluster.failure-domain` to each machine's zone. With one machine in each of three zones, the loss of a zone loses no acknowledged write (REQ-021 AC12). Searches are faster with all three in one zone (AC8) than spread (AC10), since leaders sit in other zones.
6. **Network disks,** such as AWS EBS, are supported and durable, survive a stop, and load more slowly (AC11). Use the type with the lowest sync latency your budget allows.
7. **Clients** reach a node in their own zone first, for example through a load balancer that prefers the zone.
8. **Clocks and leases.** Keep `artemis.replication.lease-reads` at `auto`: on a virtual machine each strong read is confirmed with a majority, alongside the search, and so is the node's copy of the cluster records. The node logs at start whether it counts itself as virtual, and the list of vendors it knows; check that line on a new provider. Set `on` only if your provider documents that a machine's clocks keep counting while it is paused for maintenance or moved. Run your provider's time service, for example Amazon Time Sync through `chrony`.

### Make certificates

1. Create a certificate authority for the cluster. Keep its private key off the nodes.
2. For each node, issue a certificate that names it in a Subject Alternative Name `urn:artemis:node:<node id>`. Add the DNS names or addresses that clients use, as usual for TLS.
3. Give each node its certificate with the chain to the authority, its private key in PKCS#8, and the authority file. Only the user that runs Artemis may read the key and the configuration files, which also hold secrets:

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
3. On each node, set `artemis.cluster.node-id` to the id in its certificate, and list all the nodes in `artemis.cluster.seeds`, with their node port addresses. Use the same seed list on every node. Set `artemis.cluster.advertised-address` when other nodes reach this one at another address than its host name.
4. Start the nodes, in any order.
5. Connect with the secret as your API key. It is the credential `initial-admin`, holding cluster admin.
6. Call `CreateCredential` with `cluster_admin: true` for yourself. **Copy `secret` at once:** it is shown only once, and Artemis keeps only a hash. On `TIMEOUT`, follow the `CreateCredential` row of "When something fails".
7. Check the new credential with `GetMyPermissions`.
8. Revoke `initial-admin` with `RevokeCredential`. Remove the setting from every node, and from shell history and deployment tools.

**Result:** `GetClusterStatus` lists every node `up`. With 3 or more nodes, no shard is under-replicated.

A node with no seeds forms a cluster of its own. Give every node seeds once the cluster has more than one node.

### Add a node

1. Issue its certificate, set `artemis.cluster.node-id` to its id, and start it with the address of any member in `artemis.cluster.seeds`.

**Result:** it goes `joining`, then `up`. Data moves to it until each node holds within 10% of the mean, from 10 shard replicas per node on, and within each failure domain when the domains differ in size. It moves at most `artemis.rebalance.max-rate-mib-per-s` per node, 50 MiB/s by default. Imbalances shorter than `artemis.rebalance.settle-minutes`, 5 by default, move nothing.

### Check cluster health

1. Call `GetClusterStatus`.

**Result:**

- each node with its state, replicas and data size;
- the counts of shards that are under-replicated, unavailable or damaged, with up to 1,000 of them named;
- `shards_sharing_domain`, the shards whose replicas share a failure domain;
- `cluster_records`, whether the cluster's own records have a majority.

### Monitor and trace

1. Scrape `/metrics` on the monitoring port of every node, in Prometheus format. Watch at least `artemis_requests_total` and `artemis_request_duration_seconds` by operation and code, `artemis_replicas` by state, `artemis_disk_state`, `artemis_lease_valid` and `artemis_node_ready`.
   For search speed, also watch `artemis_index_tail_rows`, `artemis_writes_held_seconds`, `artemis_index_vectors_on_disk`, `artemis_reads_without_lease_total` and `artemis_search_hedges_total`. DES-011 lists every metric.
2. Point load balancers and orchestrators at `/health/ready` for readiness, and `/health/live` for liveness.
3. Collect each node's standard output: one JSON line per event, with `request_id` on every line of a request. The quoted names in this guide, such as "Node ready", are the value of a line's `event` field; its `message` holds the full text.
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

**Result:** "Node ready" names the policy. Under `interval`, a process crash loses nothing, but **a single-node power loss can lose at most the writes that node acknowledged during the last sync interval** (REQ-009 AC7). Spread replicas over failure domains with separate power.

After a power loss under `interval`, a replica cannot prove its log is whole and does not count until it catches up (ADR-016). When many nodes lose power at once, a shard may wait until all its replicas return; remove a node that never returns, as in "Remove a dead node".

### Decommission a node

1. Call `DecommissionNode` with its id.
2. Call it again to follow `replicas_remaining`, until `safe_to_remove: true` and the log says "Decommission done".
3. Stop the node, and clear its data directory before it is used again.

**Result:** no shard has fewer replicas during the move.

- `CancelDecommission` stops it while the node is `leaving`.
- With too few other nodes up, it is refused with `DECOMMISSION_WOULD_UNDER_REPLICATE`.
- When `waiting_reason` is set, no node can take the rest: bring up or add a node, or cancel.
- A node that goes down while leaving returns `up`, with "Decommission cancelled by an outage"; request it again.

### Ride out a node failure

Nothing is needed at first. Shards whose leader was on the node accept writes again within 10 s. After 30 s the node is `down`. Within a minute after that, each shard that lost a replica starts getting a new one on another node. Follow `under_replicated_shards` in `GetClusterStatus` until it is 0.

1. Restart the node if you can. It returns through `joining` to `up`.
2. If no node can take its replicas, "No re-replication target" is logged; add a node.

### Remove a dead node

1. Make sure the node is really off and will not come back. A network fault can make a running node look `down`; removing nodes on both sides of a split network leaves two clusters.
2. Call `RemoveNode` with its id. When no acknowledged write can be lost, it is removed and its shards accept writes again.
3. Otherwise you get `REMOVAL_WOULD_LOSE_DATA` with the shards at risk and a `confirmation`. Bringing back one of the listed down nodes is better than going on.
4. To go on anyway, call `RemoveNode` again with that `confirmation`. Each listed shard continues from its most complete healthy replica, or starts empty. Its copies on every `down` node are given up, also on nodes not removed yet. If the list has changed meanwhile, the call is refused again with the new list. `cluster_records_at_risk` says when the cluster's own records may lose changes too.
5. Repeat for each other dead node.
6. Keep every removed node off, or clear its data directory before it starts. One that reaches the cluster stops by itself, with "Former member returns". Several removed nodes that return together and cannot reach the cluster may serve their old data.

Without a majority of the cluster's records, `GetClusterStatus` and `RemoveNode` still work on a node you reach directly, with a cluster admin or the recovery secret.

### Recover a lost cluster admin

1. Generate a new random secret, put it in `artemis.security.recovery-admin-secret` on one node, and restart it.
2. Use the secret as your API key. The log says "Cluster admin recovered" and names the credential `recovered-admin-{n}`.
3. Create your own credential, revoke the recovered one, and remove the setting.

**Result:** the recovery is in the audit log.

- If too few nodes are up, the log says "Recovery waiting". The secret then allows `GetClusterStatus` and `RemoveNode` on that node until the credential can be made.
- A secret works only once.
- Anyone who can change a node's configuration and restart it can do this, so protect those files like a cluster-admin secret.

### Rotate certificates

To renew certificates from the same authority, replace each node's certificate and key files. The node reads them within 10 s, without a restart, and logs "Certificate reloaded".

To change the authority:

1. Make every client trust both the old and the new authority.
2. Add the new authority to `artemis.tls.ca` on every node, keeping the old one. Wait until every node has logged "Certificate reloaded", and none "Certificate reload failed".
3. Replace the certificate and key of one node at a time, with ones from the new authority. Wait for "Certificate reloaded" on each before the next.
4. When every node uses the new authority, wait at least 1 hour, then remove the old authority from the file on every node and from the clients.

**Result:**

- No restart. New connections use the new certificate at once.
- An open client connection keeps the old certificate until it closes, at most 1 hour later.
- Removing the old authority closes at once the connections between nodes that still depend on it; client connections end within the hour.
- The log warns once a day from 30 days before a certificate ends; after it ends the node reports not ready.

### Replace the authority after a stolen certificate

A stolen node certificate and key can join the cluster as a new member, also after you removed that node and cleared its data. Only a new authority stops them.

Act without delay: until the nodes drop the old authority, the stolen certificate keeps the power of a node.

1. Read `node.join` events with `ReadAuditLog`, to see whether the stolen certificate joined.
2. Make a new authority and new certificates for every node.
3. Follow steps 1 to 3 of "Rotate certificates".
4. As soon as every node uses the new authority, remove the old one from every node and from every client. Skip the hour of waiting: a client that still trusts the old authority would accept a server that shows the stolen certificate, and send it its API key.
5. Read `node.join` events again. A node that joined with the stolen certificate is refused once the old authority is gone, and is `down` 30 s later; then remove it with `RemoveNode`.

### Replace a failing disk

A disk that reports write or sync errors, or I/O errors, is replaced, not reused. If it failed so badly that a replica could not record its damage, and later works again, Artemis would trust that replica (ADR-016).

Replace one node's disk at a time. Emptying a node destroys its copies, and they may be the only complete ones.

1. Call `GetClusterStatus`. Go on only when no shard is under-replicated, unavailable or damaged, apart from this node's own replicas. Otherwise bring the other nodes back first, or decommission this node while its disk can still be read.
2. Stop the node.
3. Replace the disk, and give the node an empty data directory.
4. Start the node with its configuration unchanged: the same node id, certificate and seeds. If you already removed the node with `RemoveNode`, it cannot rejoin under its id; join it as a new node instead.
5. Wait until the node is `up` and `under_replicated_shards` is 0 before you replace the next disk.

**Result:** the node rejoins under its id. Its replicas count as damaged and are rebuilt from the other replicas.

### Review the audit log

1. Call `ReadAuditLog` with `since` and `until`, and optionally `identity` and `operation`.
2. Follow `next_cursor` for more.

**Result:** who changed what, failed logins and refusals, kept for 90 days (`artemis.audit.retention-days`). Floods appear as combined events with a `count`. Look for `auth.failed` and `permission.denied`; a request answered `COLLECTION_NOT_FOUND` because of missing access is recorded as `permission.denied`. UX-002 lists every `operation` value.

### Restart after a crash

1. Start the node again.

**Result:** each shard recovers its log, then "Node ready". Damage is repaired from another replica ("Damage found, repairing"). A shard with no healthy replica stays offline ("Damage found, no replica").

### Start again when the cluster's records are lost

If no copy of the cluster's own records is whole, a removal is refused and the cluster cannot go on.

1. Stop every old node, and keep its data directory as it is. Never start an old node again while the new cluster runs.
2. Form a new cluster with new data directories, as above.
3. Load the data into it again from your source of truth.

## When something fails

Every message of UX-002 names its fix. The ones below need more than the message says.

| Message or code | What it means | What to do |
|---|---|---|
| Unknown setting, Invalid setting value, Invalid secret, Node id missing | A setting is wrong; the node does not start | Fix the named setting and restart |
| No first credential | Every request gets `UNAUTHENTICATED` | Set `artemis.security.initial-admin-secret` and restart a node |
| Replication factor differs | The node's setting differs from the cluster's, which is fixed | Make the setting match; the cluster's value is used |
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
| Puts slow down or end in `TIMEOUT`, while `artemis_writes_held_seconds` rises | The search graph cannot keep up with writes, so shard leaders hold new writes until it catches up (ADR-022) | Spread the load over time, or add nodes. `artemis_index_tail_rows` falls back once it catches up |
| Readiness says `warming up` | The node is preparing its compiled code after a start, for at most 10 s | Wait; it then reports ready or names the next reason |
| Recovery refused | 10 credentials with an operator-chosen secret exist | Revoke one, then restart |
| Recovery secret already used | The setting was used before | Remove it, or set a new value |
| Certificate reload failed, Authority dropped | A new file is wrong or cut short | Copy the file again; the node keeps its current certificate |
| Certificate expires soon, Certificate expired | The node's certificate ends | Replace it, as in "Rotate certificates" |
| Log lines dropped, Traces dropped | The log collector or trace endpoint is too slow | Check the collector or endpoint |
| Trace endpoint not encrypted | Traces go over plain `http` | Use `https`, unless the collector runs on the same host |
| Shard metrics left out | More than 5,000 replicas on one node | Totals still work; add nodes to spread replicas |
| `NODE_NOT_DOWN` | The node is not `down` | Wait 30 s after it stopped, or decommission a running node |
| `NODE_NOT_UP` | The node is not `up` | Wait until a joining node is up; remove a down one |
| Decommission cancelled by an outage | The node went down while leaving and came back | Request the decommission again |
| Node removed | A removal finished; a forced one gives the number of shards that may have lost writes | The collections are in the `shards_at_risk` of your `RemoveNode` call; check them against your source of truth |
| `/health/ready` answers 503 | The reason says why the node is not ready: `seeds unreachable`, `certificate refused`, `node id in use`, `no longer a member`, `cluster records have no majority`, `not serving: cluster records cannot be confirmed`, `recovering shards: n of total done`, `shutting down` or `certificate expired` | Check the seeds and network; the certificate; whether another node runs with this id; whether the node was removed; the other nodes; wait for recovery; or replace the certificate |
| `NODE_NOT_FOUND`, `CREDENTIAL_NOT_FOUND`, `CREDENTIAL_EXISTS`, `INVALID_PERMISSION` | A wrong node id, credential id, name or permission | Check it with `GetClusterStatus` or `ListCredentials` |
| Write or sync errors, I/O errors of a disk | The disk is failing | Replace it, as in "Replace a failing disk" |
| `DECOMMISSION_WOULD_UNDER_REPLICATE` | Too few other nodes are up | Bring up or add nodes first |
| `REMOVAL_WOULD_LOSE_DATA` | Removing could lose acknowledged writes | Bring back a listed node; or confirm, as in "Remove a dead node" |
| `LAST_CLUSTER_ADMIN` | No cluster admin would remain | Give another credential cluster admin first |
| `TIMEOUT` on `CreateCredential` | The credential may exist, and its secret is lost | List credentials, revoke the one with that name, create it again |
| `UNAVAILABLE` on every node | The cluster's records have no majority | Reach a node directly; check status; bring nodes back or remove dead ones |
