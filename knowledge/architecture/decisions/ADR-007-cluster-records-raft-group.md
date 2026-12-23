---
id: ADR-007
type: decision
title: Keep the cluster's own records in one dedicated Raft group
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-23
links:
  requirements: [REQ-001, REQ-011, REQ-012, REQ-014, REQ-016, REQ-017]
  decisions: [ADR-002, ADR-005, ADR-008, ADR-011, ADR-012, ADR-013, ADR-016, ADR-018, ADR-019, ADR-023]
  designs: [ARCH-001, DES-001, DES-007, DES-008, DES-009]
  standards: []
  plans: []
  changes: [CR-002, CR-006]
---

## Context

Members, collections, the shard map, credentials, permissions and limits need one source of truth that survives node failure (`spec.md` section 6.9). Requests cannot wait for consensus to look them up. Yet a created collection must be known on every serving node (REQ-001 AC8), and a revoked credential must stop working within 10 s (REQ-016 AC2).

## Decision

One Raft group, separate from all shards, holds the cluster records, and every member keeps a full copy.

- **Voters:** as many members as a shard aims for replicas (REQ-011 AC8), spread over failure domains. All other members are learners, so no member is ever without a copy.
- **Log and recovery** follow ADR-016, as for a shard.
- **Lookups** read the node's own copy. A node that routes with an old shard map is refused by the shard's epoch (ADR-005), refreshes and tries again.
- **Serving lease:** a node serves client requests only while its copy was confirmed as current less than 10 s ago (REQ-016 AC8). Confirmed means: the leader proved to a majority that it still leads, named the latest entry, and the node has applied it. The node counts from when it sent the question, and the leader itself needs the same proof. Cluster status and node removal are the exceptions (REQ-012 AC12).
- **On a node whose clocks cannot be trusted** (ADR-023, CR-006): when `artemis.replication.lease-reads` leaves the node without read leases, it does not rely on this lease alone. It confirms that its copy is current for each request, in shared rounds (DES-009). A node paused with both clocks standing still then cannot serve from an old copy.
- **Changes known everywhere:** creating or dropping a collection succeeds once each member has applied the change or its lease has run out. The leader counts 10 s from the last answer it gave that member. A new leader treats every lease as given at its own election. All of these times are measured with a clock that is never set. A node also compares the clock of the day, because the first one may stand still while a machine is suspended (DES-009).
- **Conditional changes:** every change names the version it was based on, and is refused if that has moved on. The last-cluster-admin rule (REQ-017 AC8) is checked when the change is applied, so simultaneous requests cannot pass it together.
- **Permissions** name a collection by an internal id that is never reused, so a new collection with an old name starts with none (REQ-017 AC7).

**Records epoch.** The cluster records have an epoch that rises with every node removal made without a majority (REQ-012 AC9, AC10, AC12). DES-009 says how the members agree on it.

- Every message between nodes carries it. A node that meets a newer epoch which does not list it as a member stops serving at once.
- A node that learns of its removal writes that down and syncs it. It then refuses to serve until its data is cleared, also after further restarts.
- A node that meets a newer epoch which does list it takes over those records and goes on.
- A node that starts asks every member it last knew, and its configured seeds. Every node answers this question, also one whose own copy is not confirmed. It does not serve, vote or confirm a lease until a majority of the members, counting itself, has answered and none has named a newer epoch. It also waits until each of the others has answered or has been silent for 5 s (proposed). Status and node removal work meanwhile (REQ-012 AC12).
- One gap remains, which smari accepted on 2026-12-16. Nodes removed this way can return together, be a majority of the old members, and reach no current member. They cannot know of the removal and serve their old data until they reach one (REQ-012 AC11).

**Forming a cluster (REQ-014 AC2).** A new node first asks its seeds for an existing cluster and joins it if there is one. Otherwise a cluster forms only when every seed answers that it has none, and that its seeds and itself are the same set of nodes.

Nodes are compared by the node id in their certificates (ADR-011), not by address. The node with the smallest id then forms the cluster, and the others join.

## Options considered

- **Dedicated Raft group with a copy on every member** — chosen.
- **External store such as etcd** — proven. Rejected because operators would run a second cluster, and ADR-002 builds consensus here.
- **Spreading records by gossip** — works in any outage. Rejected because nodes could disagree on who owns a shard or who is an administrator.

## Consequences

- While the group has no majority, all client requests stop after 10 s. REQ-016 AC8 accepts this.
- Creating or dropping a collection can take up to 10 s when a node has just failed, which fits the 30 s default deadline.
- A group where one seed is missing at first start does not form until that seed is up.
- DES-009 specifies repair of a damaged copy and continuing after a forced removal (CR-002, points the designs must settle).

## Open questions

- (smari) Confirm the 5 s a starting node waits for silent members (proposed).
