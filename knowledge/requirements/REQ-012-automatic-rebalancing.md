---
id: REQ-012
type: requirement
title: Automatic rebalancing
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-003, ADR-005, ADR-006, ADR-007, ADR-008, ADR-011, ADR-012, ADR-016]
  requirements: [REQ-009, REQ-010, REQ-011, REQ-014, REQ-016]
  designs: [ARCH-001, DES-001, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-012, PRD-001]
  ux: [UX-002]
  test_specs: [TST-001, TST-004, TST-005, TST-007, TST-008, TST-009, TST-010, TST-012, TST-014]
  guides: [GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-004, CR-006, CR-013]
  code: [storage/src/main/java/io/artemis/storage/ShardStore.java, storage/src/main/java/io/artemis/storage/Snapshot.java, storage/src/main/java/io/artemis/storage/SnapshotFile.java, storage/src/main/java/io/artemis/storage/SnapshotTarget.java, storage/src/main/java/io/artemis/storage/SegmentCheck.java]
  tests: [storage/src/test/java/io/artemis/storage/SnapshotTest.java]
acceptance:
  - AC1: When a node joins, shard replicas move to it until every node's data size is within 10% (proposed) of the cluster mean, with no operator action, finishing within the time needed to move that data at the throttle rate (AC4) plus 10 minutes (proposed); this applies from 10 shard replicas per node (proposed), below which one replica can outweigh the tolerance, and when failure domains have different numbers of nodes it applies among the nodes of each domain (REQ-011 AC10)
  - AC2: When a node has been unreachable for 30 s (proposed) it is marked down, and within 1 minute after that (proposed) each shard that lost a replica starts getting a new one on another node, when one is available, until it is back at the configured number of replicas
  - AC3: When the operator decommissions a node, its replicas move to other nodes before the node is reported safe to remove, and no shard has fewer replicas during the move than before it; the node stays a member until its last replica has moved, and then stops being one
  - AC4: Data movement is throttled to a configurable rate, 50 MiB/s per node by default (proposed)
  - AC5: During rebalancing, client p99 latency stays within 2 times (proposed) its steady-state value
  - AC6: An imbalance that lasts less than 5 minutes (proposed, configurable) triggers no moves
  - AC7: No acknowledged write is lost and no client request fails solely because its shard is moving
  - AC8: Decommissioning a node is refused when fewer other members are up than the configured number of replicas; the error says how many are up and how many are needed
  - AC9: The operator can remove a member that is down; removal goes ahead without confirmation only when no acknowledged write can be lost by it, and it does go ahead when the replicas that remain are up, undamaged and hold every acknowledged write, as in a cluster of two that lost one node
  - AC10: When an acknowledged write could be lost, or Artemis cannot rule it out, removal is refused, changes nothing, and lists the shards at risk, their collections and the other down nodes that hold copies of them; the operator can force it by confirming that list
  - AC11: A node that was decommissioned or removed serves no request if it comes back and can reach a current member, and cannot rejoin until its old data is cleared (proposed)
  - AC12: The cluster's own records (members, collections, credentials, permissions, limits) are replicated and follow AC9 and AC10 like a shard; a node that cannot reach a majority of them, also one that has just restarted, still answers cluster status and node removal, for a credential that holds cluster admin in the latest records it has (proposed) or for the unused recovery secret in its configuration (REQ-016 AC7)
  - AC13: The operator can cancel a decommission until the node is safe to remove (proposed); the node then takes replicas again
  - AC14: 'A forced removal settles the listed shards completely: each continues from its most complete healthy replica that is up, or starts empty when there is none, and its copies on all down nodes are given up, so removing those nodes later loses nothing more of these shards'
  - AC15: After a removal, confirmed or not, every shard that had a replica on the removed node accepts writes again
---

## Why

Operators should not place shards by hand. When the cluster grows, shrinks or loses a node, it must restore balance and redundancy by itself (spec.md sections 1, 2 and 6.8).

## What

Artemis watches membership and shard sizes and moves, adds or removes replicas to keep data balanced and every shard at its replication factor.

## Known limit

Nodes removed while the cluster's records had no majority can return together, be a majority of the old members and reach no current member. They cannot know of the removal and may serve their old data until they reach one (AC11). smari accepted this on 2026-12-16. Operators avoid it by keeping removed nodes switched off or clearing their data.

## Out of scope

- Load-based (queries per second) balancing; v1 balances data size (see Open questions).
- Heterogeneous node capacities.

## Open questions

- (smari) Confirm the balance tolerance, finishing time and smallest size (AC1), the 30 s and 1 minute limits (AC2), the 50 MiB/s rate (AC4), the 2 times latency limit (AC5) and the 5 minute settling time (AC6), all proposed.
- (smari) Confirm that a node that left cannot return with its old data (AC11, proposed) and that a decommission can be cancelled (AC13, proposed).
- (smari) A node that cannot reach a majority of the cluster's records accepts a cluster admin from the latest records it has, for status and removal only (AC12, proposed). It cannot tell an outage from a network split, so a cluster admin revoked meanwhile could still remove nodes there, and removals on both sides of a split would leave two separate clusters. Without this rule the operator could not repair a real outage. Confirm.
- (smari) Should v1 also rebalance hot shards by query load? spec/08 mentions hot spots.
