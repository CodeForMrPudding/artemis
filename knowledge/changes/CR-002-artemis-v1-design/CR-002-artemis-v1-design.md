---
id: CR-002
type: change
title: Design Artemis in the knowledge base, for v1 and later features
status: draft
owner: smari
created: 2026-12-15
requested_by: smari
pipeline: PIPE-001
entry_stage: product
entry_step:
stage: development
handoff:
links:
  requirements: [REQ-001, REQ-002, REQ-003, REQ-004, REQ-005, REQ-006, REQ-007, REQ-008, REQ-009, REQ-010, REQ-011, REQ-012, REQ-013, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020, REQ-021, REQ-022, REQ-023, REQ-024, REQ-025, REQ-026, REQ-027, REQ-028]
  decisions: [ADR-001, ADR-002, ADR-003, ADR-004, ADR-005, ADR-006, ADR-007, ADR-008, ADR-009, ADR-010, ADR-011, ADR-012, ADR-013, ADR-014, ADR-015, ADR-016, ADR-017, ADR-018, ADR-019, ADR-020]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-003, TST-004, TST-005, TST-006, TST-007, TST-008, TST-009, TST-010, TST-011, TST-012, TST-013, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: [STD-003]
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-001, CR-003, CR-004]
  code: [tools/index-trial/IndexTrial.java, tools/log-model/log_model.py, tools/math-trial/MathTrial.java, tools/records-model/records_model.py, tools/recovery-model/RecoveryModel.java, tools/storage-model/storage_model.py]
  tests: []
---

## Request

smari, 2026-12-15: "Apply it [the knowledge loop] to build Artemis. We will fully design it first for future features as well as the code we have now."

Learning mode is retired (CR-001), so the design covers every component at full depth, including the storage internals that were learner-owned.

Source material, all at commit `deee400`:

- `spec.md`: goals, non-goals, data model, query model, the 12 modules and their interactions, open questions.
- `spec/01` to `spec/12`: per-module purpose, responsibilities, dependencies, open questions.
- `.learning/journal.md`: codec requirements smari added on 2026-10-28 (CPU-efficient, fully off-heap, native endianness); the pending recommendation of explicit little-endian and encoding into caller-owned off-heap memory, which smari has not decided (CR-001 Impact assessment); the proposed log-structured storage substrate (components C1 to C7); the planned test harness and crash simulator (kill mid-write, truncated and corrupted files); collection configuration and payload deferred in code; native image needing Visual Studio Build Tools on Windows.
- Existing code in `storage/` and `node/`.

## Impact assessment

Everything is new; the knowledge base holds only CR-001's policy and standards.

**Product stage (this CR, now):**

| Item | What changes |
|---|---|
| PRD-001 | New. Product concept from `spec.md` sections 1 to 4: users, data model, capability map with milestones, principles, non-goals, what exists today |
| REQ-001 to REQ-021 | New. v1 behavior from `spec.md` goals and module responsibilities |
| REQ-022 | New. Record payload, v1 (`spec.md` section 3); deferred in code today |
| REQ-023 to REQ-028 | New. Later features: encryption at rest, multi-tenancy, cross-region replication, custom metrics, embedding provider hook, merging small shards |
| UX-001 | New. Query language and client API: grammar, structured requests, states, error catalogue |
| UX-002 | New. Cluster operation: node configuration, administration operations, monitoring endpoints, states, operator messages |
| Existing code | Traced, not changed: `Key`, `Vector`, `VectorRecord`, `StorageEngine` (REQ-002); `StorageEngine`, `CloseableIterator` (REQ-003); `RecordCodec`, `CorruptRecordException`, `StorageConfiguration` (REQ-009); `node` application, `application.yml`, `StorageConfiguration` (REQ-014); `logback.xml` (REQ-015). `RecordCodecTest` is linked to REQ-009 but is `@Disabled` until the codec is built |
| `spec.md`, `spec/` | Not changed here. Superseded by PRD-001 and the REQs once smari approves them, and by ARCH-001, the ADRs and the DES items at pre-development; a later CR removes them |

**Entry stage:** product, PIPE-001, because the change defines product behavior (requirements and interfaces) where none is recorded yet.

**Interface specifications and guides for later features.** REQ-023 to REQ-028 (milestone `later`) are client- or operator-facing but get no UX specification or guide now. Their interfaces depend on v1 decisions not yet made (index, authentication, wire protocol), so they are written by the CR that schedules each feature; until then their acceptance criteria are the record.

**Proposed values.** Many acceptance criteria carry numbers marked "(proposed)": limits, timeouts and performance targets `spec.md` does not give. Each is listed under its item's Open questions for smari to confirm or change at approval.

**Pre-development stage (planned, written after product approval):**

| Planned item | Content | Recommendation to decide at pre-development |
|---|---|---|
| ARCH-001 | Architecture from `spec.md` sections 5 to 7: modules, boundaries, interactions, request paths, deployment | — |
| ADR-001 | Runtime: Java 25, Micronaut 5, GraalVM native image | Record as built |
| ADR-002 | What is built in this repository | No embedded vector-search engine is fixed by `spec.md` section 1; storage engine built here versus embedded is open (spec/05). Recommendation: build it here |
| ADR-003 | Storage substrate | Log-structured: write-ahead log, memtable, immutable segments, manifest, compaction (journal proposal) |
| ADR-004 | Persisted byte order and memory | smari decides: smari asked for native endianness; the journal recommends explicit little-endian (the same bytes on x86 and ARM, safe to ship between nodes). Off-heap through the Foreign Function and Memory API either way |
| ADR-005 | Replication: one Raft group per shard (Multi-Raft) | Record from `spec.md` section 6.7 |
| ADR-006 | Raft implementation | Open (spec/07: from scratch or an adapted library). Recommendation: written here |
| ADR-007 | Metadata service on its own Raft group | Record from `spec.md` section 6.9 |
| ADR-008 | v1 partitioning | Hash of key; similarity-aware partitioning later (spec/06) |
| ADR-009 | v1 approximate index | HNSW with exact search as the fallback and correctness baseline (spec/04) |
| ADR-010 | Client wire protocol | Open: gRPC, HTTP+JSON or both (REQ-008 open question) |
| ADR-011 | Inter-node transport and serialization | Open (spec/10) |
| ADR-012 | Membership and failure detection | Open: SWIM-style gossip or heartbeats through the metadata service (spec/08) |
| ADR-013 | Client authentication mechanism | Open: API keys, mutual TLS or tokens (REQ-016) |
| ADR-014 | Vector kernels | Open: Java Vector API (incubator) or scalar code the compiler vectorizes; native image support decides |
| ADR-015 | Observability libraries | Open: Micrometer and OpenTelemetry, or others (REQ-015) |
| ADR-016 | Write-ahead log and Raft log | Open (spec.md section 6.5, spec/05): one log serving both, or Raft log applied into a separate storage log; and how long each is kept. Protected area |
| ADR-017 | Index build timing | Open (spec/04): synchronous on write, or background with exact search over records not yet indexed. Drives the cost of strong search (REQ-013 AC2) |
| ADR-018 | Where audit events are stored | Added on 2026-12-16; no other planned item covered it. Recommendation: an internal replicated shard |
| ADR-019 | How limits hold across nodes and shards | Added on 2026-12-16 from review round 1. Recommendation: allowances handed out by the cluster records' leader |
| ADR-020 | How files are read: into a block cache, not mapped | Added on 2026-12-17. In a native image a failed read in mapped memory ends the whole process, which ADR-003 rules out |
| REQ-011 | Changed: AC5 allows the timeout error for a write that was already under way | Returns to `draft`; approved again with this stage |
| REQ-012, REQ-015, REQ-018, REQ-020, UX-002, STD-003 | Changed: returning nodes (REQ-012 AC11), readiness, node identity, audit floods, the settings ADR-010, ADR-011, ADR-015 and DES-005 need, messages about disks and files, and which module reads which settings (STD-003 rule 7) | Return to `draft`; approved again with this stage |
| PRD-001 | Changed: storage and Raft are built here, no longer open; merging shards is a later feature | Returns to `draft`; approved again with this stage |
| REQ-010, REQ-028 | Merging small shards moves from REQ-010 AC4 to the new REQ-028, milestone `later` | REQ-010 returns to `draft`; both approved with this stage |
| DES-007 | Replication, written first because it holds the recovery steps | Checked by `tools/recovery-model/RecoveryModel.java` |
| DES-005, DES-013 | Storage, and the record format it builds on | Written on 2026-12-17, reviewed together. `tools/log-model/log_model.py` checks the rule for interrupted writes, and `tools/storage-model/storage_model.py` how flush, compaction, split and crashes work together |
| UX-001 | Changed: limits on numbers and conditions in statements, codes for `effort` with `exact` and for `consistency`, and token kinds in syntax errors (from the review of DES-002) | Returns to `draft`; approved again with this stage |
| ADR-001 | Changed: Linux is the platform for production | From the review of DES-005 |
| DES-003, DES-011 | Distances and exact top-k; metrics, logs, traces and health endpoints | Written on 2026-12-17 and 2026-12-18, reviewed together. `tools/math-trial/MathTrial.java` checks that every register width gives the same bits, and the error bound that ADR-014 asks for |
| UX-001, DES-002 | Changed: scores are float64 (DES-003) | UX-001 is already back in `draft` |
| REQ-020 | Changed: AC10 allows a refusal answered `COLLECTION_NOT_FOUND` to be counted while the local audit file fails | Already back in `draft`; approved again with this stage |
| DES-001, DES-012 | Client API and the node; credentials, permissions and certificates | Written on 2026-12-17, reviewed together |
| DES-006, DES-002 | Shard map and splits; queries | Written on 2026-12-17, reviewed together |
| DES-010, DES-008 | Messages between nodes; membership, placement and node removal | Written on 2026-12-17, reviewed together |
| DES-004, DES-009 | Index and search inside a shard; cluster records | Written on 2026-12-17, reviewed together. `tools/index-trial/IndexTrial.java` measured what DES-004 proposes, and `tools/records-model/records_model.py` checks the removal steps of DES-009 |
| ADR-009, ADR-014, ADR-017 | Changed: graphs are built and walked on copies with one byte for each component (proposed) | From the trial: graphs on full vectors cannot keep up with REQ-021 AC3 |
| ADR-007, ADR-018 | Changed: a second clock for leases; late audit events | From DES-009 |
| DES-001 to DES-012 | One design per module of `spec.md` section 6, each with interfaces, data model, failure handling, performance budgets | — |
| DES-013 | Record binary format and codec (`RecordCodec`), from the journal's codec requirements | — |
| TST-001 to TST-014 | One test specification for each design, TST-001 to TST-013 with the numbers of DES-001 to DES-013, and TST-014 for the whole cluster (smari, 2026-12-18). Every v1 criterion maps to at least one case. TST-005 specifies the journal's crash simulator (kill mid-write, truncated and corrupted files) to verify REQ-009 AC1 to AC4. Written and reviewed in four groups: TST-013, 005, 003, 004; TST-007, 009, 010, 008; TST-006, 002, 001, 012; TST-011, 014 | — |
| GUIDE-001 | Client developer guide, from UX-001 | — |
| GUIDE-002 | Operator guide and runbooks, from UX-002, including the data-loss window of interval sync (REQ-009 AC7) | — |
| PLAN-001 | Delivery order inside v1 (PRD-001 open question) | — |
| Implementation plan | In this CR, ordered by PLAN-001 | — |

**Links added to approved items.** REQ-001 to REQ-027, UX-001 and STD-003 got back-links to ARCH-001 and the decisions on 2026-12-16. Except for the items listed as changed above, their content is the same and they stay `approved` (STD-002).

**Questions from the test specifications,** decided by smari on 2026-12-18 (see Decisions):

- REQ-021 sets a recall target for cosine only. TST-004 F-4 measures recall of `dot` and `manhattan` with skewed magnitudes and reports it, without a pass mark. Should they get a target?
- The crash simulator draws 1,000 combinations from the seed beyond the exhaustive ones (TST-005, proposed). Confirm.
- UX-002 has no start-up message for a certificate that is expired, not yet valid, of another authority, or whose key does not match. TST-012 expects "Certificate unreadable at start" naming the reason. Should UX-002 get messages of their own?
- The test specifications measure timing with 100,000 comparisons of each class and a limit of 1% between medians (proposed). Confirm.
- GUIDE-002 gives the minimum of `artemis.storage.memory-mib`, but no recommended total for a node. DES-005 leaves that to measurements of the first builds (PLAN-001 step 0 and checkpoint A); GUIDE-002 gets it then.

**Points the designs must settle**, found in product review and too detailed for requirements:

- How Artemis knows that a removal can lose no acknowledged write (REQ-012 AC9). Settled in DES-007 and DES-008. Counting the replicas that are down is not enough: a healthy replica may have lost its last writes to a power loss under interval sync, may have been rebuilt from a replica that was behind, or may not have caught up after an earlier removal (REQ-011 AC2; ADR-006, ADR-016).
- The steps for replicas that may have lost data, so that every statement of ADR-016 holds. Rules 1 to 7 of ADR-016 at commit `6055065` are the starting point. They fail in the cases B3-B1 and B3-B2, and B3-A1, A2, A7 and A8 name four more to cover (DES-007).
- The program that checks those steps: what it explores, its limits, and how to run it. It lives under `tools/` and traces to this CR (DES-007).
- The sector tags and recorded positions of the log, so that an interrupted write is told from damage (ADR-016). Settled in DES-005.
- How the cluster records keep reports of damaged replicas, and how a starting node gets them back (DES-007 step 3). Settled in DES-009.
- Connections: a receiver drops everything from earlier connections of a restarted node (DES-007 step 4). Settled in DES-010.
- Which caches exist, so that the hit rates of REQ-015 AC1 measure something. Settled: DES-005 names the caches, DES-011 the metrics.
- How replicas report a disk that is low, and which replica a leader then hands over to (DES-005, DES-007). Settled: the node heartbeat of DES-010 carries it.
- The leader's node computes the hash of a key itself (DES-013), and `query` sends a search again to the halves of a shard that was split meanwhile (DES-007). Settled in DES-006 and DES-002.
- The content of an audit event, and the entry that removes events by age (DES-005, DES-013). Settled in DES-009.
- Distances between codes (DES-004; DES-003), and reading the metadata of results from the replicas that found them (DES-004; DES-002). Settled in DES-003 and DES-002.
- The id of the second shard is written to the cluster records before a split (DES-009). Settled in DES-006.
- How two nodes given up by a forced removal, which look like a majority of the old cluster when they return together, learn of the removal and stop. Only the gap smari accepted may remain (REQ-012 AC11 and its known limit; ADR-005, ADR-007). Settled in DES-009.
- A down node that was not removed itself, but whose copies of some shards were given up by a forced removal, may return; it must not serve those copies (REQ-012 AC14; ADR-005, ADR-007). Settled in DES-009 by the epoch.
- Every member keeps a copy of the cluster's own records, so they never start empty while a member is left; and what happens when they are damaged with no healthy copy (REQ-012 AC12, AC14; ADR-007). Settled in DES-009.
- How a shard, or the cluster's own records, changes its replicas when the old set has no majority (REQ-012 AC9, AC10; ADR-005, ADR-006, ADR-007). Settled in DES-009 for the cluster's records; DES-008 for shards.
- How nodes started together with each other's addresses form one cluster and not several (REQ-014 AC2; ADR-007, ADR-012). Settled in DES-009.
- How every node learns of a dropped and recreated collection before it can apply an old permission (REQ-017 AC7; ADR-007). Settled in DES-009.

**Development:** each module is built through its own CR after this design is approved, entering at development and following PLAN-001.

## Decisions

Made by smari on 2026-12-15, in conversation, on the questions rounds 2 to 4 raised.

| Question | Decision | Recorded in |
|---|---|---|
| What does a caller with no permission on a collection see? (UX-B2) | Not-found, the same as for a missing collection. Callers with partial or complete access must have an interface to see what they can access | REQ-017 AC3, AC5; REQ-001 AC5, AC9, AC10; UX-001 flow F9 |
| Do permissions survive a dropped collection? (UX-B2) | No, dropping removes them | REQ-017 AC7 |
| Replicas when there are fewer nodes than configured (R-B4) | The smaller of configured and members, counting members that are down | REQ-011 AC8, AC9; REQ-014 AC1 |
| Does cluster admin include collection permissions? (UX-B1) | Yes, all of them | REQ-017 AC6 |
| Can the last cluster admin be revoked? (UX-B3) | No, it is refused | REQ-017 AC8; UX-002 `LAST_CLUSTER_ADMIN` |
| A search on a metric with no index (R-B3) | Runs in exact mode and says so | REQ-005 AC6; REQ-004 AC8 |
| A search while shards are down (R-B2) | Fails by default; partial results when the request asks | REQ-011 AC6, AC7 |
| When is a node ready? (R-B2) | Once each of its shards is recovered or reported offline | REQ-015 AC4 |
| Can a dead node be removed? (follows from counting members while down) | Yes. Normal removal when the remaining replicas are certain to hold every acknowledged write, which covers a two-node cluster; otherwise a separate forced removal that lists the shards that may lose writes and needs confirmation (R3-B2) | REQ-012 AC9, AC10, AC14, AC15; UX-002 flow O14 |
| Can a cluster shrink below the configured number of replicas? | No, decommissioning is refused | REQ-012 AC8 |
| How are health and metrics served? | On their own port, with no credential and no collection names or data. The port number 9090 is still proposed | REQ-015 AC5 |
| Fewer failure domains than replicas (R3-B4) | The number of replicas wins; spread evenly and report shards whose replicas share a domain | REQ-011 AC10 |
| The only cluster-admin secret is lost | Recovery through a node's configuration, always audited | REQ-016 AC7; UX-002 flow O15 |
| An admin secret is lost while too few nodes are up to recover it (R4-B2) | The recovery secret itself authorises status and node removal on its node during the outage | REQ-016 AC9; REQ-012 AC12; UX-002 flows O14, O15 |
| Failure domains with different numbers of nodes (R4-B3) | The spread over domains wins over even data; the smallest domain limits capacity | REQ-011 AC10; REQ-012 AC1; REQ-010 AC2 |
| What does a node do that cannot confirm credentials? | It stops serving after 10 s, also when the whole cluster's records have no majority | REQ-016 AC2, AC8 |
| Review after the two-round limit | One more full round (round 4), then one reviewer on the changes only (round 5) | Reviews |

Made by smari on 2026-12-16, in conversation, with the approval of the product stage.

| Question | Decision | Recorded in |
|---|---|---|
| Metadata types and filters in v1 | Text values, filtered by equality joined with AND; number and range filters can come later | REQ-002; REQ-006 AC3 |
| Default search consistency | Strong; a request can ask for bounded, up to 1 s stale | REQ-013 AC2, AC3 |
| Interval sync in v1 | Yes, with sync on every write as the default | REQ-009 AC5, AC7 |
| Recall, latency and write targets | Accepted as starting targets; nothing is measured yet | REQ-021 AC1 to AC3 |
| Can the configured number of replicas change after the cluster forms? | No, not in v1 | UX-002 `artemis.cluster.replication-factor` |
| A node without a majority of the cluster's records | Accepts a cluster admin from its latest records, for status and node removal only | REQ-012 AC12 |
| Storage quota per collection | Kept | REQ-019 AC2 |
| Every other value marked "(proposed)" in the approved items | Accepted as written. The mark in their text now records where a value came from, not that it is open | PRD-001, REQ-001 to REQ-027, UX-001, UX-002 |
| Not in v1 | Result paging, rebalancing by query load, changing a collection's metric after creation, TLS on the metrics port, auditing successful reads, an operator command-line tool | Open questions of REQ-004, REQ-012, REQ-001, REQ-018, REQ-020, UX-002 |
| Left to pre-development | Client wire protocol (ADR-010), credential type (ADR-013), index settings (ADR-009), building storage and Raft here (ADR-002, ADR-006) | Planned items above |
| Open questions of REQ-023 to REQ-027 | Wait for the CR that schedules each feature | REQ-023 to REQ-027 |

Made by smari on 2026-12-16, in conversation, at the start of pre-development.

| Question | Decision | Recorded in |
|---|---|---|
| Byte order on disk and between nodes | Little-endian | ADR-004 |
| Storage engine and Raft: built here or libraries? | Both built here | ADR-002, ADR-006; PRD-001 |
| Client protocol in v1 | gRPC only | ADR-010 |
| Client credentials in v1 | API keys | ADR-013 |

Made by smari on 2026-12-16, in conversation, on the questions round 1 of the architecture step raised.

| Question | Decision | Recorded in |
|---|---|---|
| How is a flood of failed logins recorded? | The first ones each minute one by one, then combined with a count | ADR-018; REQ-020 AC4 |
| Is a running node ready while it cannot confirm the cluster's records? | No | ADR-015; REQ-015 AC6; UX-002 |
| Does each node's certificate name that node? | Yes | ADR-011; REQ-018 AC6; UX-002 `artemis.cluster.node-id` |
| May a node that never returns take its last failed logins and denials with it? | Yes; administration changes are never lost | ADR-018; REQ-020 AC8 |

Made by smari on 2026-12-16, in conversation, on the hand-off after round 2 of the architecture step.

| Question | Decision | Recorded in |
|---|---|---|
| Removed nodes that return together and reach no current member (B2-B4) | Accept that they may serve old data | REQ-012 AC11; ADR-007; UX-002 flow O14 |
| Proposed fixes for B2-B1, B2-B2, B2-B3 and A2-B1 | Approved | ADR-016; ADR-003, ADR-009, ADR-017 |
| Review after the two-round limit | One more full round, round 3 | Reviews |

Made by smari on 2026-12-16, in conversation, on the hand-off after round 3 of the architecture step.

| Question | Decision | Recorded in |
|---|---|---|
| Where do the recovery rules for replicas that lost data live? | ADR-016 states what must hold; DES-007 gives the steps, after a program has checked them | ADR-016; points the designs must settle |
| Proposed fixes for B3-B1, B3-B2 and A3-B1, and the advisories | Approved | Reviews |
| Review of these fixes | One reviewer on the changes only, round 4, then the designs | Reviews |
| A disk that loses data it confirmed, and a disk too broken to record its failure (D7A-B1) | Both remaining cases accepted. A second sync for each write, and never trusting a replica after a crash, were offered and not chosen (2026-12-16) | ADR-016 accepted assumptions; DES-007 known limits |
| Who checks the fixes of round 4? | The reviewers of DES-007, with R4-B1 and R4-A1 to R4-A8 on their list | Reviews |

Made by smari on 2026-12-16, in conversation, on the hand-off after round 2 of DES-007.

| Question | Decision | Recorded in |
|---|---|---|
| Merging small shards in v1? | No, it moves to a later version. Searches on a collection that shrank take longer, which is acceptable for now | REQ-028; REQ-010; PRD-001; ADR-005 |
| How are the fixes checked? | The checking program also covers changes of replicas, then one more full review round, round 3 | DES-007; Reviews |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 3 of DES-007.

| Question | Decision | Recorded in |
|---|---|---|
| Who checks the fixes of round 3? | The reviewers of DES-005 and DES-013, with D7B3-B1, D7A3-A1 to A6 and D7B3-A1 to A6 on their list | Reviews |
| Does the accepted limit on disks that lose confirmed data include damage on another replica, and the loss of a change of replicas or a split? | Yes, both | ADR-016 accepted assumptions; DES-007 known limits |
| Which error does a write get that was in the log when the majority was lost? | The timeout error with `outcome_unknown`; every later write gets the unavailable error | REQ-011 AC5; DES-007 |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 2 of DES-005 and DES-013.

| Question | Decision | Recorded in |
|---|---|---|
| Who checks the fixes of round 2? | The reviewers of DES-004 and DES-009, with S2-A1 to A7 and S2-B1 to B11 on their list | Reviews |
| Are files mapped into memory or read into a cache of our own? | Read into a cache | ADR-020 |
| On which platforms does production run? | Linux only; Windows and macOS are for development | ADR-001 |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 2 of DES-004 and DES-009.

| Question | Decision | Recorded in |
|---|---|---|
| Who checks the fixes of round 2? | The reviewers of DES-010 and DES-008, with D9-2-B1 to B12 and D4-2-A1 to A4 on their list | Reviews |
| Which designs come next? | DES-010, then DES-008 | Impact assessment |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 2 of DES-010 and DES-008.

| Question | Decision | Recorded in |
|---|---|---|
| Who checks the fixes of round 2? | The reviewers of DES-006 and DES-002, with T2-B1 to B14 and T2-A1 to A5 on their list | Reviews |
| May `metadata` and `cluster` use `transport`? | Yes | ARCH-001 |
| Which designs come next? | DES-006, then DES-002 | Impact assessment |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 2 of DES-006 and DES-002.

| Question | Decision | Recorded in |
|---|---|---|
| Who checks the fixes of round 2? | The reviewers of DES-001 and DES-012, with Q2-B1 to B14 and Q2-A1 to A5 on their list | Reviews |
| Which designs come next? | DES-001 and DES-012, then DES-003 and DES-011 | Impact assessment |

Made by smari on 2026-12-17, in conversation, on the hand-off after round 2 of DES-001 and DES-012.

| Question | Decision | Recorded in |
|---|---|---|
| May a refusal answered `COLLECTION_NOT_FOUND` be counted instead of written while the local audit file fails? | Yes; REQ-020 names the exception | REQ-020 AC1, AC10; DES-001; DES-009 |
| Who checks the fixes of round 2? | The reviewers of DES-003 and DES-011, with P2-B1 to B9 and P2-A2 to A7 on their list | Reviews |
| Which designs come next? | DES-003 and DES-011, the last two; then test specifications, guides and the implementation plan | Impact assessment |

Made by smari on 2026-12-18, in conversation, after DES-003 and DES-011 passed round 2.

| Question | Decision | Recorded in |
|---|---|---|
| How are the test specifications divided? | One for each design, and one for the whole cluster. TST-001 to TST-013 follow the numbers of DES-001 to DES-013; TST-014 covers the flows of UX-001 and UX-002 across nodes, the crash simulator and the benchmarks of REQ-021 | Impact assessment |

Made by smari on 2026-12-18, in conversation, on the hand-off after round 2 of the test specifications.

| Question | Decision | Recorded in |
|---|---|---|
| How are the round-2 fixes of groups 2, 3 and 4 checked? | One reviewer for each group on the changes only, round 3 | Reviews |
| The rest of the advisories of group 2 | Fixed before that review | TST-007, 008, 009, 010 |
| A recall target for `dot` and `manhattan` | None in v1; measured and reported | TST-004 F-4 |
| The crash simulator's 1,000 random combinations | Accepted | TST-005 |
| Start-up messages for certificate faults | One message in UX-002 for each: expired, not yet valid, another authority, a key that does not match | UX-002; DES-001; TST-012 U-10 |
| Timing: 100,000 comparisons of each class, medians within 1% | Accepted | TST-001 S-1; TST-012 U-4, U-6 |
| What comes next | GUIDE-001, GUIDE-002, PLAN-001 and the implementation plan | Impact assessment |

Made by smari on 2026-12-18, in conversation, with the approval of the pre-development stage.

| Question | Decision | Recorded in |
|---|---|---|
| Values marked "(proposed)" in the items of this stage | Accepted as written. The mark in their text now records where a value came from, not that it is open | ARCH-001, ADR-001 to ADR-020, DES-001 to DES-013, TST-001 to TST-014, GUIDE-001, GUIDE-002, PLAN-001 |
| A refusal of a caller without access takes longer than a missing name, because it writes an audit event | Accepted | DES-001 |
| REQ-002 AC11 for very small shards | Met from shards of 10 MiB on | DES-005 |
| Spreading leaders over the nodes | Yes | DES-008 |
| A member that lost its data directory | Rejoins and is filled again without an operator | DES-009 |
| Slowing failed logins | Not in v1; they are audited, and operators generate secrets (GUIDE-002) | DES-012 |
| An address setting for the monitoring port | Not in v1; operators keep the port on a private network (GUIDE-002) | DES-011 |
| PLAN-001 | The order and five checkpoints as written; no release of checkpoint C before v1 | PLAN-001 |
| The one fix of round 3 that no reviewer saw (L3-R1) | Accepted with the stage | Reviews |
| Where the reference cluster runs | Open until checkpoint E | ARCH-001 |

**Questions these decisions close in approved items.** Their text is unchanged, so they stay `approved`: REQ-008 (HTTP and JSON beside gRPC: no, ADR-010), REQ-016 (credentials that carry a secret: yes, ADR-013), REQ-001 and UX-001 (index settings: ADR-009).

## Dependencies

None open. CR-001 (adopt the knowledge loop) merged into `master` on 2026-12-15, and this branch is rebased on it.

## Implementation plan

This CR writes no product code. Development builds v1 in the order of PLAN-001, each step as its own CR under PIPE-002 (AGENTS.md). Each development CR implements the cases that PLAN-001 assigns to its step, cites each case in its tests (`// TST-005 C-3, REQ-009 AC2`), and adds its paths to the requirements' `links.code`. `gradlew.bat build` passes at every merge.

| Step | Development CR | Files touched | Test cases | How to verify locally |
|---|---|---|---|---|
| 0 | Proofs in a native image | A trial under `tools/`, tracing to its CR; `node/build.gradle.kts` (Vector API on, shared arenas off, ADR-004) | The proofs of PLAN-001, recorded in its CR | `gradlew.bat nativeCompile`, then the trial in the image |
| 1 | Record format | `storage`: `RecordCodec`, `RecordView`, `Payload`, `VectorRecord`; the disabled `RecordCodecTest` enabled | TST-013, except F-1, F-2, I-2, I-3 | `gradlew.bat :storage:test` |
| 2 | Distances | New module `math` | TST-003, except I-2 | `gradlew.bat :math:test`, with `--add-modules jdk.incubator.vector` |
| 3 | Observability, after step 2 | New module `observability`; `node`'s `logback.xml` | TST-011, except the cases PLAN-001 moves to step 13; TST-003 I-2 | `gradlew.bat :observability:test` |
| 4 | Storage | `storage`: `Storage`, `ShardLog`, `ShardStore`, views, block cache, crash simulator; `StorageEngine` replaced, and `node` kept building | TST-005; TST-013 F-1, F-2, I-2, I-3; the cost of the block cache (ADR-020) | `gradlew.bat build`; the two checkers one case at a time |
| 5 | Index | New module `index` | TST-004, except U-22; the 30-minute gate of ADR-017 | `gradlew.bat :index:test`; the gate on the reference machine |
| 6 | Security | New module `security` | TST-012, except I-1, I-2, F-1, F-2 | `gradlew.bat :security:test` |
| 7 | Transport | New module `transport` | TST-010, except I-1, F-1, F-2; TST-012 I-2 | `gradlew.bat :transport:test` |
| 8 | Replication | New module `replication`, with the simulator of ADR-006 | TST-007, except I-3 to I-5; TST-010 I-1 | `gradlew.bat :replication:test`; `RecoveryModel.java` one case at a time |
| 9 | Cluster records | New module `metadata` | TST-009, except F-1 to F-3; TST-007 I-3; TST-010 F-1, F-2 | `gradlew.bat :metadata:test`; `records_model.py` one case at a time |
| 10 | Shard map | New module `cluster` | TST-006, except U-5, F-1 to F-3, I-2 | `gradlew.bat :cluster:test` |
| 11 | Membership | `cluster`, extended | TST-008, except F-1 to F-3; TST-006 I-2 | `gradlew.bat :cluster:test` |
| 12 | Queries | New module `query` | TST-002, except I-1; TST-004 U-22; TST-007 I-4 | `gradlew.bat :query:test` |
| 13 | Client API and node | New module `api`; `node` | TST-001; TST-009 F-1 to F-3; TST-012 I-1, F-1, F-2; TST-011 I-1, I-3, F-1 to F-3 and the rest of I-2; TST-006 U-5, F-1 to F-3; TST-008 F-1 to F-3 | `gradlew.bat build`, and the native image |
| 14 | The whole cluster | Test harness for clusters, the history checker, benchmarks | TST-014; TST-007 I-5; TST-002 I-1 | The test cluster, then the reference cluster |

Every case of TST-001 to TST-014 belongs to exactly one step.

**Risky steps and their rollback.** A merged step is rolled back with `git revert` of its merge, together with the steps that depend on it. Steps 1, 4 to 11 and 13 change protected areas, so smari merges them (AGENTS.md).

| Step | Risk | Rollback |
|---|---|---|
| 0 | A proof fails | No module depends on it yet; reopen the decision before the step that needs it |
| 4 | The on-disk format is wrong | No data exists before v1; change the format version and rebuild (ARCH-001) |
| 5 | Building graphs falls behind the gate of ADR-017 | Reopen ADR-009 before step 8 starts |
| 7 | The wire format between nodes is wrong | No cluster runs before checkpoint D; change the message version (ARCH-001) |
| 8, 9 | Replication or the records lose a write | The merge waits for the checkers and the simulator; after a merge, revert it |
| 13 | The native image of the whole node fails | Keep the virtual machine build working; fix the image before checkpoint C |

**Out of this plan:** the later features REQ-023 to REQ-028, each scheduled by its own CR, and releases, which have no process yet (AGENTS.md).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | REQ-023 to REQ-027 are user-facing but have no UX specification, and the CR does not say why | AGENTS.md Stages | blocking | Fixed: CR says their UX specifications and guides are written by the CR that schedules each feature |
| 1 | product | requirement-fit | PRD-001 states storage and consensus are built in-house; spec/05 and spec/07 leave that open; ADR-002 cited the wrong source | spec.md section 1; spec/05; spec/07; STD-001 rule 6 | blocking | Fixed: PRD-001 limits the fact to vector search, marks the rest proposed with an Open question; ADR-002 and ADR-006 rows re-cited |
| 1 | product | requirement-fit | REQ-004 AC10 (deleted records never appear) contradicts bounded search (REQ-013 AC3) | REQ-004; REQ-013 | blocking | Fixed: moved into REQ-013 AC2, which owns strong search; REQ-004 AC10 is now the sharded exact-search criterion and AC11 states the mode |
| 1 | product | requirement-fit | Create and drop collection placed in both client and administration interfaces, with no permission for creating a collection that does not exist | REQ-001, REQ-007, REQ-008, REQ-014, REQ-017, REQ-020 | blocking | Fixed: structured client-API requests needing cluster admin (REQ-001 AC9, proposed); REQ-007, REQ-014 AC6, REQ-017 AC1 aligned; both UX operation tables name the permission per operation |
| 1 | product | requirement-fit | About 15 values and behaviors with no source and no "(proposed)" mark | lenses.md (invented facts); STD-001 rule 6 | blocking | Fixed: each marked "(proposed)" in its criterion and listed under Open questions; REQ-006 AC4 names the spec/02 conflict |
| 1 | product | requirement-fit | Storage quota per collection has no source; spec/01's per-client request quotas are missing | spec/01 | blocking | Fixed: REQ-019 AC3 adds request quotas per credential (proposed period); the storage quota is marked proposed with an Open question |
| 1 | product | requirement-fit | Compound criteria in several requirements | STD-001 rule 5 | advisory | Partly fixed: REQ-004 AC7, REQ-010 AC3, REQ-011 AC6, REQ-012 AC4, REQ-018 AC1 split. Dismissed for REQ-001 AC1, AC6, REQ-002 AC3, REQ-016 AC3: each pairs an outcome with its own failure branch and stays one test |
| 1 | product | requirement-fit | Missing numbers or definitions (node capacity, split disruption, convergence times, sync interval, recall monotonicity, later-item lags) | STD-001 rules 3, 5 | advisory | Fixed: each given a definition or a proposed number |
| 1 | product | requirement-fit | Tension between failover and "keeps serving", and between moves and splits | REQ-010, REQ-011, REQ-012 | advisory | Fixed: REQ-011 AC3 serves again after failover; splits and merges cause no failures, only up to 1 s of delay |
| 1 | product | requirement-fit | Missing scope: space reclaim, overload, writes to absent collections, response size, cache metric, audit retention, GPU | spec/03, 04, 05, 10, 11 | advisory | Fixed: REQ-002 AC10, AC11; REQ-008 AC7, AC8; REQ-015 AC1; REQ-020 AC3; GPU under Out of scope in REQ-005 and REQ-021 |
| 1 | product | requirement-fit | "Development mode" undefined | STD-001 rule 2 | advisory | Fixed: defined once in REQ-018 AC1; REQ-016 AC6 keeps authentication in it |
| 1 | product | requirement-fit | REQ-008 and REQ-013 state placement ("any node", "any replica") | STD-001 rule 4 | advisory | Fixed: "any instance that serves the client API"; bounded search no longer names replicas |
| 1 | product | requirement-fit | Facts stated twice (REQ-003 AC4, REQ-016 AC3, REQ-017 AC4) | STD-001 rule 7 | advisory | Fixed: they now point to REQ-013 AC1 and REQ-020 AC1. Dismissed for REQ-001 AC7, which applies AC2 to a case a reader would otherwise ask about |
| 1 | product | requirement-fit | Principle 3 claims mode is always reported, with no criterion; "fast" | STD-001 rule 3 | advisory | Fixed: REQ-004 AC11; Users table cites REQ-021 |
| 1 | product | requirement-fit | REQ-001 cites REQ-019 without a link | STD-002 | advisory | Fixed: linked both ways |
| 1 | intake | requirement-fit | No planned item for the write-ahead log and Raft log relationship, or for index build timing | spec.md section 6.5; spec/04; spec/05 | advisory | Fixed: ADR-016 and ADR-017 planned |
| 1 | intake | requirement-fit | `CloseableIterator` and `logback.xml` untraced; disabled test linked; "superseded now" | STD-002 | advisory | Fixed: traced to REQ-003 and REQ-015; disabled test noted; "once approved" |
| 1 | product | requirement-fit | UX: developer-visible criteria in no flow (REQ-007, REQ-008, REQ-013 AC1, REQ-017 AC3, REQ-022 AC3) | lenses.md UX | blocking | Fixed: flow F7 for statements; other criteria added to F3, F6, F8, F9; float32 rounding rule stated |
| 1 | product | requirement-fit | UX: REQ-021 AC4 recall setting has no field | REQ-021 AC4 | blocking | Fixed: `search_effort` per collection, `effort` per search, `WITH EFFORT n` (proposed) |
| 1 | product | requirement-fit | UX: only search states its consistency level | REQ-013 AC4 | blocking | Fixed: `Get` returns `consistency`; REQ-013 AC4 says writes have none |
| 1 | product | requirement-fit | UX: permission per operation undefined; create and drop placement contradicts REQ-007 | REQ-007; REQ-014 AC6; REQ-017 AC1 | blocking | Fixed with the matching requirement finding above |
| 1 | product | requirement-fit | UX: no way to obtain the first credential; development mode and authentication unclear | REQ-016 AC1 | blocking | Fixed: REQ-016 AC5 and AC6; UX-002 flow O0 and `artemis.security.initial-admin-secret` (proposed) |
| 1 | product | requirement-fit | UX: missing surfaces and unexplained empty or in-progress states | lenses.md UX | blocking | Fixed: every operation and endpoint has a row; each "not applicable" says why |
| 1 | product | requirement-fit | UX: implied errors without codes (malformed fields, admin argument errors, start-up and certificate failures) | REQ-008 AC3 | blocking | Fixed: `INVALID_ARGUMENT` with `field`, common errors listed for admin operations, log messages for invalid values and certificate failures |
| 1 | product | requirement-fit | UX: `METADATA_TOO_LARGE` gives no limits | REQ-002 AC7 | blocking | Fixed: three exact messages with the limits |
| 1 | product | requirement-fit | UX: messages without an action | authoring.md | blocking | Fixed: every listed message names what to do |
| 1 | product | requirement-fit | UX advisories: grammar gaps, request field shapes, proposed markings, admin table markings, retry semantics of create and drop, readiness per shard, no re-replication target, metric names, audit values, configuration defaults and scope, criteria with no surface, `INVALID_TOP_K` wording | UX-001; UX-002 | advisory | Fixed, except readiness per shard and removing a dead node, which are Open questions for smari |
| 2 | all | requirement-fit | Round-1 fixes verified by two fresh reviewers: all resolved except finding 5 (proposed values not all listed under Open questions) and the dismissals for REQ-001 AC1 and REQ-016 AC3, which the reviewer rejects | review.md step 4 | — | Recorded |
| 2 | intake | requirement-fit | Intake passes; only advisory A11: the journal's planned crash simulator (kill mid-write, truncated and corrupted files) is not in the source list or a planned item | CR-001 Impact assessment | advisory | Fixed: crash simulator added to the source list and to the storage test specification |
| 2 | product | requirement-fit | R-B1: about 14 values marked "(proposed)" are not listed under their item's Open questions (REQ-007, 009, 010, 014, 015, 016, 017, 021, 022, 024); REQ-015 and REQ-017 have no Open questions section; the CR's claim that every value is listed is false | AGENTS.md "Ask, don't guess"; STD-001 rule 6 | blocking | Fixed: every proposed criterion is cited by number under its item's Open questions, checked by a script over all 27 requirements |
| 2 | product | requirement-fit | R-B2: REQ-011 AC6 (search fails during an outage by default) and REQ-015 AC4 (ready = joined and shards recovered) settle questions spec/02 and spec/11 leave open, unmarked | spec/02; spec/11; STD-001 rule 6 | blocking | Fixed from smari's decisions |
| 2 | product | requirement-fit | R-B3: REQ-004 AC8 (non-exact search is approximate) contradicts REQ-005 AC6 (metric with no index is answered exactly); UX-001 repeats the clash | REQ-004; REQ-005 | blocking | Fixed from smari's decision |
| 2 | product | requirement-fit | R-B4: a one-node cluster (REQ-014 AC1) cannot meet 3 replicas on distinct nodes with majority writes (REQ-011 AC1, AC2); the effective replication factor is undefined | REQ-011; REQ-014 | blocking | Fixed from smari's decision |
| 2 | product | requirement-fit | UX-B1: whether `cluster` admin includes collection permissions, and how a collection's creator gets write, is undefined | REQ-017 AC1, AC3; REQ-001 AC9 | blocking | Fixed from smari's decision |
| 2 | product | requirement-fit | UX-B2: permission is checked before existence, so absent collections give `PERMISSION_DENIED` instead of collection-not-found; whether grants survive a drop is undefined | REQ-001 AC6; REQ-002 AC10; REQ-003 AC3 | blocking | Fixed from smari's decision; the chart in UX-001 shows the order of checks |
| 2 | product | requirement-fit | UX-B3: nothing stops revoking the last cluster-admin credential, which locks the cluster; the `ListCredentials` empty-state claim is false | REQ-016 AC5; REQ-014 AC6 | blocking | Fixed from smari's decision |
| 2 | product | requirement-fit | UX-B4: "a secret of at least 32 bytes" (UX-002 O0) is not marked proposed | STD-001 rule 6 | blocking | Fixed: marked proposed and listed under Open questions |
| 2 | product | requirement-fit | 12 advisories on requirements (compound criteria, approximate-mode completeness in REQ-004 AC2, permission terms, audit list and priority, missing failure cases, secret-based credentials assumed before ADR-013, reference hardware, PRD milestone wording, change note placement, precision) and 16 on interface specs (audit retention setting, endpoint security, trace export, state reasons, message actions, grammar terminals and offset unit, optional metric vs spec, retry semantics, partial results on slow shards, runtime damage and plaintext refusal outcomes, quota reset, audit outcomes and paging, node state diagram, O0 wording, environment variable scope, REQ-008 to UX-002 link, secret notice field) | review reports, round 2 | advisory | Fixed, with these answers raised as Open questions instead of settled: response-time differences (REQ-017), TLS on the monitoring port (REQ-018), credentials that carry a secret (REQ-016). Trace export is left to ADR-015 |
| 3 | all | requirement-fit | Round-2 fixes verified by two fresh reviewers: all resolved, except that the last clause of REQ-017 AC1 reopened UX-B2 (R3-B1) and the node state diagram was incomplete (R3-B10) | review.md step 4 | — | Recorded |
| 3 | product | requirement-fit | R3-B1: REQ-017 AC1 gives permission-denied for dropping an absent collection and AC5 gives not-found for a hidden one, which reveals the hidden one | REQ-017 AC5; REQ-001 AC6 | blocking | Fixed: AC10 covers only operations that do not act on an existing collection |
| 3 | product | requirement-fit | R3-B2: a two-node cluster that loses a node for good can never write again, because removal needs a majority | REQ-012 AC9; REQ-011 AC5, AC8 | blocking | Fixed from smari's decision: REQ-012 AC9, AC10, AC12 |
| 3 | product | requirement-fit | R3-B3: the majority is counted from the target number of replicas, so adding a node stops writes until its copy finishes | REQ-011 AC2, AC8, AC9 | blocking | Fixed: the majority is of current replicas, and a new one counts once it holds all the data |
| 3 | product | requirement-fit | R3-B4: 3 replicas on 3 nodes in 2 failure domains cannot satisfy both rules | REQ-011 AC1, AC8 | blocking | Fixed from smari's decision: REQ-011 AC10 |
| 3 | product | requirement-fit | R3-B5: "every acknowledged write" after a restart contradicts the interval policy; "durable" is undefined | REQ-009 AC2, AC7; REQ-011 AC2 | blocking | Fixed: REQ-009 AC9 defines durable per policy; AC2, REQ-002 AC8 and REQ-011 AC2 use it |
| 3 | product | requirement-fit | R3-B6: `cluster` is a legal collection name, so a grant on it is the same as cluster admin | REQ-001 AC3; REQ-017 AC1, AC6 | blocking | Fixed: `cluster_admin` is its own field everywhere |
| 3 | product | requirement-fit | R3-B7: `CreateCredential` can grant on a collection that does not exist | REQ-017 AC7 | blocking | Fixed: refused with `COLLECTION_NOT_FOUND`, and no credential is created |
| 3 | product | requirement-fit | R3-B8: common errors leave out the limit codes and `UNAVAILABLE` | REQ-019 AC1, AC3; REQ-008 AC3 | blocking | Fixed: added; operations that need cluster admin are exempt from limits (REQ-019 AC5, proposed) |
| 3 | product | requirement-fit | R3-B9: nothing says what a node without certificates does | REQ-018 AC1, AC3; REQ-014 AC1 | blocking | Fixed: REQ-018 AC5 (proposed) and a start-up message |
| 3 | product | requirement-fit | R3-B10: a node that dies while joining or leaving is never `down`, so it cannot be removed; a node with an offline shard stays `joining` | REQ-012 AC2, AC9; REQ-015 AC4 | blocking | Fixed: diagram, `NODE_NOT_UP` and `NODE_NOT_DOWN` |
| 3 | product | requirement-fit | 13 advisories on requirements and 13 on interface specifications | review reports, round 3 | advisory | Fixed, except: response time that could reveal a hidden collection, and TLS on the monitoring port, stay Open questions |
| 4 | all | requirement-fit | Round-3 fixes verified by two fresh reviewers: all ten resolved for the case raised; gaps left by R3-B2 and R3-B4 are the findings below | review.md step 4 | — | Recorded |
| 4 | product | requirement-fit | R4-B1: removal counts only replicas that are down or damaged, so it can call a removal safe and lose an acknowledged write: after interval-sync loss, after a rebuild from a replica that was behind, or when several nodes are removed in turn | REQ-012 AC9; REQ-011 AC2; owner decision on dead nodes | blocking | Fixed: REQ-012 AC9, AC10, AC14 and AC15 state the outcome, not a count; how to determine it is a design point |
| 4 | product | requirement-fit | R4-B2: with the admin secret lost and no majority for the cluster's records, recovery and removal wait for each other | REQ-016 AC7; REQ-012 AC12 | blocking | Fixed from smari's decision: REQ-016 AC9, REQ-012 AC12 |
| 4 | product | requirement-fit | R4-B3: even spread over failure domains contradicts even data and the capacity target when domains have different sizes | REQ-011 AC10; REQ-012 AC1; REQ-010 AC2 | blocking | Fixed from smari's decision |
| 4 | product | requirement-fit | R4-B4: every collection is split over several nodes, yet small neighbouring shards merge | REQ-010 AC1, AC4 | blocking | Fixed: AC1 applies above the split threshold |
| 4 | product | requirement-fit | R4-B5: `SetStorageQuota` on a collection without access is not-found in UX-001 and permission-denied in UX-002 | REQ-017 AC5, AC10 | blocking | Fixed: UX-002 follows the collection check |
| 4 | product | requirement-fit | R4-B6: the invalid-value message writes a too-short admin secret to the log | REQ-016 AC3 | blocking | Fixed: separate message without the value |
| 4 | product | requirement-fit | 10 advisories on requirements and 13 on interface specifications | review reports, round 4 | advisory | Fixed or added to the design points. Dismissed: splitting REQ-012 AC12, REQ-014 AC8 and REQ-016 AC7 into one outcome each, because the parts are only meaningful together and the test specification can number them |
| 5 | all | requirement-fit | Round-4 fixes verified by one fresh reviewer, on the changes since round 4 only: all six resolved. No blocking findings; the product stage passes | review.md step 6 | — | Recorded |
| 5 | product | requirement-fit | R5-A1: UX-002 gives `cluster records have no majority` as a reason for not ready, while the design points leave that open for a running node | REQ-015 AC4 | advisory | Fixed: the reason applies to a node that has not joined since it started; the running node stays a design point |
| 5 | product | requirement-fit | R5-A2: UX-001 sends every request to `UNAVAILABLE` when a node cannot confirm credentials, without the status and removal exception | REQ-012 AC12 | advisory | Fixed: exception stated under the diagram |
| 5 | product | requirement-fit | R5-A3: when a recovery secret counts as used is not defined | REQ-016 AC7, AC9 | advisory | Fixed: from the creation of the credential |
| 5 | product | requirement-fit | R5-A4: UX-002 caps the shards named in status at 1000; REQ-014 AC9 has no cap | REQ-014 AC9 | advisory | Fixed: cap in AC9 (proposed) and `problem_shards_truncated` |
| 5 | product | requirement-fit | R5-A5: `unavailable_shards` leaves out damaged replicas | REQ-014 AC8 | advisory | Fixed |
| 5 | product | requirement-fit | R5-A6: 10 s is settled in REQ-016 AC2 but proposed in REQ-017 AC2 | REQ-017 AC2 | advisory | Mark kept, because smari's decision covers confirming credentials, not permission changes; the Open question now says so |
| 5 | product | requirement-fit | R5-A7: no design point for the return of a node whose copies were given up by a forced removal | REQ-012 AC14 | advisory | Fixed: design point added |
| 1 | pre-development, architecture | reliability | B-B1: A replica rebuilt from one that was behind could still vote and help elect a leader without an acknowledged write | REQ-011 AC2; ADR-016 | blocking | Fixed: ADR-016 covers every replica that lost, discarded or replaced its log, under any sync policy; a rebuild copies only from the leader |
| 1 | pre-development, architecture | reliability | B-B2: Recovery could apply log entries that were never committed, so replicas would differ | ADR-005; REQ-009 AC2 | blocking | Fixed: ADR-016 applies only up to the recorded commit position; ADR-003 says the same of segments |
| 1 | pre-development, architecture | security | B-B3: A removed node keeps a valid certificate and could read data from other nodes | REQ-012 AC11; REQ-018 AC3 | blocking | Fixed: ADR-011 checks membership on every call and gives members a number that is never reused; REQ-018 AC6; ARCH-001 |
| 1 | pre-development, architecture | security | B-B4: Failed logins could fill the disk | REQ-020 AC1 | blocking | Fixed from smari's decision: ADR-018, REQ-020 AC4, AC5; `count` in UX-002 |
| 1 | pre-development, architecture | requirement-fit | A-B1: With the gRPC deadline alone, the client never gets `TIMEOUT` with its fields; oversized requests get a bare status | REQ-008 AC4, AC5; UX-001 | blocking | Fixed: ADR-010 uses `deadline_ms` with a later gRPC deadline, and the server checks the length itself |
| 1 | pre-development, architecture | architecture-standards | A-B2: ADR-001 limits configuration to `node` and `api`, against STD-003 rule 7 and the existing code | STD-003 rule 7 | blocking | Fixed: ADR-001 allows configuration records in every module |
| 1 | pre-development, architecture | architecture-standards | A-B3: SipHash is not in the JDK, so ADR-008 would break the rule against own cryptography | ADR-002 | blocking | Fixed: ADR-008 uses HMAC-SHA-256 from the JDK |
| 1 | pre-development, architecture | requirement-fit | A-B4: Nothing decides how limits hold across nodes and shards | REQ-019 | blocking | Fixed: new ADR-019 and rows in ARCH-001 |
| 1 | pre-development, architecture | security, reliability | B-A1 to B-A8: lease confirmation, returning replicas, proof of a complete log, stale heartbeat notes, secret hashing, mapped reads and memory, comparing seeds, port settings | review report, round 1 | advisory | Fixed in ADR-003, 004, 005, 007, 012, 013, 015, 016, UX-002. Partly dismissed: a slow hash for operator secrets, because every request checks its key; connection and stream limits go to DES-001 |
| 1 | pre-development, architecture | requirement-fit, architecture-standards | A-A1 to A-A13: routing module, compaction hook, node id, client TLS, filter switch-over, measurement gate, merge steps, deployment and later features, missing links, long sentences, native-image checks, audit record type, memory bound | review report, round 1 | advisory | Fixed in ARCH-001 and the ADRs named |
| 2 | pre-development, architecture | all | Round-1 fixes verified by two fresh reviewers: all eight blocking findings resolved as raised. A-A10 (long sentences), B-A2 and B-A3 are only partly resolved; B-A2 and B-A3 continue in the findings below | review.md step 4 | — | Recorded |
| 2 | pre-development, architecture | reliability | B2-B1: a replica that is killed while it rebuilds can pass the proof of a complete log, vote again and help lose an acknowledged write | REQ-011 AC2; ADR-016 | blocking | Fixed: ADR-016 rule 2, a mark on disk that overrides every proof |
| 2 | pre-development, architecture | reliability | B2-B2: a rebuilt replica counts again from a commit position that may lag, so a new leader can let it count too early | REQ-011 AC2, AC3; ADR-016 | blocking | Fixed: ADR-016 rule 5, a new entry of the leader's own term |
| 2 | pre-development, architecture | reliability | B2-B3: with two replicas, the damaged one votes under the exception and can then never count again | REQ-009 AC4; ADR-016 | blocking | Fixed: ADR-016 rule 6 says when such a replica counts again |
| 2 | pre-development, architecture | reliability, security | B2-B4: after a forced removal, two removed nodes that return together are a majority of the old cluster records and can serve old data | REQ-012 AC11, AC14; ADR-005, ADR-007 | blocking | Fixed from smari's decision: records epoch in ADR-007; the remaining gap is in REQ-012 AC11 and UX-002 O14 |
| 2 | pre-development, architecture | requirement-fit, architecture-standards | A2-B1: ARCH-001 says graphs are never copied, ADR-003 makes them part of a snapshot; without them a new replica searches slowly and may slow writes | REQ-011 AC9; REQ-012 AC5; REQ-021 AC2 | blocking | Fixed: snapshots carry the graphs (ADR-003, ADR-009), and only the leader slows writes (ADR-017) |
| 2 | pre-development, architecture | requirement-fit, architecture-standards | A2-A1 to A2-A14: interfaces for lease, membership and allowance; removal without a majority that needs no confirmation; diagram edges; owner of each setting prefix; first leader after a split; audit path of refused changes; proposed mark on 1 s and REQ-019 AC5; audit growth over all nodes; credential id format; flows for the changed criteria; splitting them; long sentences; development mode; order of the size check | review report, round 2 | advisory | Fixed in ARCH-001, the ADRs, REQ-015, REQ-018, REQ-020, UX-002 and STD-003 |
| 2 | pre-development, architecture | security, reliability | B2-A1 to B2-A9: sync policy of the previous run; telling a torn entry from damage; a leader without a lease; allowances across splits, merges and moves; audit growth; what an unconfirmed node accepts; id and message limits; how voters report; certificate reload | review report, round 2 | advisory | Fixed in ARCH-001, the ADRs, REQ-015, REQ-018, REQ-020, UX-002 and STD-003 |
| 3 | pre-development, architecture | all | Round-2 fixes verified by two fresh reviewers: B2-B1, B2-B4 and A2-B1 resolved; B2-B2 and B2-B3 resolved except for the case in B3-B1; some advisories partly resolved | review.md step 4 | — | Recorded |
| 3 | pre-development, architecture | reliability | B3-B1: with two replicas, when the other one already leads, no election starts, so a repaired replica never counts again and writes stay blocked | REQ-009 AC4; REQ-011 AC8; ADR-016, ADR-006 | blocking | Fixed: ADR-006 makes such a leader step down; ADR-016 statement 5 requires recovery to end in this case |
| 3 | pre-development, architecture | reliability | B3-B2: after a power loss on every replica, rule 7 chooses a leader but leaves all replicas marked incomplete, so nothing can be written; a one-node cluster too | REQ-009 AC2, AC7; REQ-014 AC1; ADR-016 | blocking | Fixed: ADR-016 statement 5 covers it; DES-007 gives the step, checked by the program |
| 3 | pre-development, architecture | architecture-standards | A3-B1: CR-002 changes STD-003, but the two do not link each other | STD-002 | blocking | Fixed |
| 3 | pre-development, architecture | security, reliability | B3-A1 to B3-A10: when the sync policy record is synced; a cut tail that was confirmed; remembering a removal; whom a starting node asks; a failed handover; day end, repeated notices and call-backs of allowances; rules for the cluster records and for new groups; a failed sync; waiting events after a removal; largest API key | review report, round 3 | advisory | Fixed, or listed under the points the designs must settle |
| 3 | pre-development, architecture | requirement-fit, architecture-standards | A3-A1 to A3-A19: order of checks in ARCH-001; settings used by lower modules; readiness interface; ports in development mode; what a full audit queue refuses; wording against REQ-020 AC7; how searches know which replicas are ready; fields of the event for the rest; ids of operator-chosen credentials; criteria with several outcomes; an unsupported claim in ADR-016; key reads; long sentences; cache metric without a cache; calls before membership; answered questions still open in approved items; a wrong criterion number in this CR; ranges of the index settings | review report, round 3 | advisory | Fixed, or listed under the points the designs must settle |
| 4 | pre-development, architecture | all | Round-3 fixes verified by one fresh reviewer, on the changes only: B3-B2 and A3-B1 resolved, B3-B1 partly (R4-A2), advisories resolved or deferred to a named design point, except those below | review.md step 4 | — | Recorded |
| 4 | pre-development, architecture | reliability | R4-B1: ADR-016 statement 4 can be read as the sync policy set after a restart, so a switch from interval to per-write sync would hide lost writes | REQ-011 AC2; REQ-009 AC7, AC9; ADR-016 | blocking | Fixed, not yet reviewed: the policy used before the restart decides |
| 4 | pre-development, architecture | all | R4-A1 to R4-A8: exception missing in statement 2; which replicas a leader needs; two wrong or outdated references; unclear wording of REQ-020 AC7; how a removed node is told; exceptions missing in UX-002; path of the graph counts | review report, round 4 | advisory | Fixed, not yet reviewed |
| — | pre-development, design | — | Before the review of DES-007, the checking program passed all its cases. It had found two faults in earlier versions of the recovery steps; DES-007 names both. ADR-016 statement 2 changed with them: an incomplete replica may take part in an election in which every current replica votes | ADR-016; DES-007 | — | Recorded |
| 5 | pre-development, architecture | all | Round-4 fixes verified by the two reviewers of DES-007: R4-B1 and R4-A1 to R4-A8 all resolved | review.md step 4 | — | Recorded |
| 1 | pre-development, design | all | D7A-B1: DES-007 lists two ways to lose an acknowledged write unnoticed that no decision allows | ADR-016 statements 1, 3 | blocking | Fixed: the steps now tell interrupted writes from damage and report failures to other nodes; smari accepted what remains |
| 1 | pre-development, design | architecture-standards | D7A-B2: the interfaces for the right to serve and the storage allowance, and the log entries for allowances, are not defined | ARCH-001; ADR-019 | blocking | Fixed: two tables |
| 1 | pre-development, design | requirement-fit | D7A-B3: reads and strong searches have no error for a shard without a majority | REQ-011 AC5 | blocking | Fixed: `NoMajority`, and a table that maps every error to UX-001 |
| 1 | pre-development, design | reliability | D7B-B1: a replica that lost its term could confirm a read for a leader that was replaced | REQ-013 AC1, AC2 | blocking | Fixed: only whole replicas count for every majority; the program now checks reads |
| 1 | pre-development, design | reliability | D7B-B2: the merge depends on local state, and both shards could accept writes for the same range | ADR-005; REQ-010 AC4 | blocking | Fixed: `Absorb` only after every node reported, and the first decision in A's log counts |
| 1 | pre-development, design | all | D7A-A1 to A9 and D7B-A1 to A8: error mapping, order of sending and syncing, merge and split failures, membership from the log, handing over, criteria in the testing table, what the program does not cover, order of writes to disk, loss numbers, checks on messages, wording | review reports, round 1 | advisory | Fixed. No new variant for step 8, because `broken-marks-kept` already leaves it out. Dismissed: a variant for old confirmations, because connections keep their order, so the model cannot produce them |
| 2 | pre-development, design | all | DES-007 round-1 fixes verified by two fresh reviewers: D7A-B1, D7A-B2, D7A-B3, D7B-B1 resolved, and D7B-B2 for its schedule; D7A-A1, A3 and A6 not resolved, some advisories partly | review.md step 4 | — | Recorded |
| 2 | pre-development, design | requirement-fit | D7A2-B1: a write that waits when leadership is lost returns `UNAVAILABLE` with `outcome_unknown`, which UX-001 defines only for `TIMEOUT` | UX-001 | blocking | Fixed: `TIMEOUT` with `outcome_unknown` |
| 2 | pre-development, design | requirement-fit | D7A2-B2: a new replica starts `damaged` and must ask every current replica for its term, so it can never replace a dead one | REQ-012 AC9, AC15; REQ-011 AC9 | blocking | Fixed: a new replica has the mark `new` and skips the question. The program checks that a dead replica can be replaced |
| 2 | pre-development, design | requirement-fit | D7A2-B3: the log of a frozen shard has no entry that ends the freeze, and a cancelled merge can fail requests | REQ-010 AC4; ADR-005 | blocking | Settled by smari's decision: no merging in v1 |
| 2 | pre-development, design | reliability | D7B2-B1: a replica that loses its data after it reported for a merge applies `Absorb` without the other shard's data and still counts as whole; changes of replicas during a merge are not refused | ADR-016 statements 2, 3, 6; REQ-011 AC2 | blocking | Settled by smari's decision: no merging in v1 |
| 2 | pre-development, design | all | D7A2-A1 to A11 and D7B2-A1 to A10: order of sending and syncing in one table; call-back and fields of allowances; shards named in errors; missing criteria; where a replica learns its set after total loss; which replica continues after a removal; unmarked numbers; sync of the old log before the new `run` field; handing over against the question before an election; snapshots taken after a split; loss number of new replicas; `continueFrom` and the set in the log; wording of a known limit; how the program is described; batching of questions | review reports, round 2 | advisory | Fixed. The points about merging are settled by smari's decision |
| — | pre-development, design | — | The extended program found one gap that no review had found: what a replica does when a new leader contradicts an entry it already applied | DES-007 step 11 | — | Fixed |
| — | pre-development, design | — | The extended program found a second gap: a learner could hold a longer log than every voter that was left, so no leader could be elected | DES-007 Changing replicas, step 1 | — | Fixed |
| 3 | pre-development, design | all | DES-007 round-2 fixes verified by two fresh reviewers: all resolved or settled by moving merging, except one unmarked number (D7A3-A3) | review.md step 4 | — | Recorded |
| 3 | pre-development, design | reliability | D7B3-B1: under interval sync, a power loss on all nodes can erase a split that was applied, so two groups own the same keys | REQ-009 AC7; ADR-016 statement 3 | blocking | Fixed, not yet reviewed: `Split` is synced at once. The same gap for `AllowanceReturned`, found while fixing, is closed the same way |
| 3 | pre-development, design | requirement-fit, architecture-standards | D7A3-A1 to A6: two references to the moved criterion; REQ-028 missing in the impact table; an unmarked number; which error a write in the log gets; no time limit on handing over; scope of a replica number | review report, round 3 | advisory | Fixed, not yet reviewed |
| 3 | pre-development, design | reliability, security | D7B3-A1 to A6: when a replica is `new`; reads on followers missing in "not covered"; order of the last steps of a change; time limit on handing over; who may ask for an election; sync of the raised term | review report, round 3 | advisory | Fixed, not yet reviewed |
| 4 | pre-development, design | all | DES-007 round-3 fixes verified by the two reviewers of DES-005 and DES-013: all resolved, except D7B3-A3 partly. No step wrote the final set of a change to the cluster records; now fixed | review.md step 4 | — | Recorded |
| 1 | pre-development, design | reliability | S1-B1: DES-005 does not say which marks and counts a manifest holds when a compaction writes it. After a crash, counts could stay wrong on one replica | ADR-016 statement 6; REQ-019 AC2 | blocking | Fixed, not yet reviewed: every manifest describes its flushed position |
| 1 | pre-development, design | reliability | S1-B2: a write behind `Split` in the log can be confirmed and then never found | REQ-002 AC8, AC3; REQ-010 AC3 | blocking | Fixed, not yet reviewed: the leader refuses it, and applying it has no effect |
| 1 | pre-development, design | requirement-fit | S1-A1: about 13 numbers in DES-005 and ADR-020 have no "(proposed)" mark | lenses.md (invented facts) | blocking | Fixed, not yet reviewed: marked and listed under Open questions |
| 1 | pre-development, design | reliability, security | S1-B3 to B16: views during a flush; order of snapshot and `clear`; leftover log files; a second replica that exists; how a replica is created; when damaged data is deleted; file size after a start; held blocks and open files; smallest memory; tests for a failing disk; size of a manifest; trust in hashes; checksums across files; rules for each kind | review report, round 1 | advisory | Fixed, not yet reviewed. B14 another way: the leader's node computes the hash |
| 1 | pre-development, design | requirement-fit, architecture-standards | S1-A2 to A15: missing interfaces; report and errors for replication; one meaning of a full disk; leftovers in ADR-004 and ADR-020; references and test rows; who throttles; error for a wrong dimension; small disks; heap use of the codec; the model and the sector assumption; Windows; checksums past the cache; cost of a replace | review report, round 1 | advisory | Fixed, not yet reviewed. The model is now in `tools/log-model/` |
| — | pre-development, design | — | Found while fixing S1-B2: a search that waits while a split is applied would return only half of the shard | DES-007 Reading; REQ-004 AC10 | — | Fixed, not yet reviewed: the epoch is checked again at the position read |
| 2 | pre-development, design | all | Round-1 fixes of DES-005 and DES-013 verified by two fresh reviewers: resolved, except S1-B6 not, and S1-A6, A9, A11, S1-B3 and D7B3-A3 partly. These continue below | review.md step 4 | — | Recorded |
| 2 | pre-development, design | architecture-standards | S2-A1: DES-013 lets sorting metadata use the heap, while ADR-004 says encoding allocates nothing | ADR-004 | blocking | Fixed, not yet reviewed: both say the same |
| 2 | pre-development, design | reliability | S2-B1: a split that finds the second replica skips the flush, yet records everything as flushed. Writes are then lost after the next crash | REQ-009 AC2; ADR-016 | blocking | Fixed, not yet reviewed: the flush always runs. The checker shows that this needs a refill after the split, not only a crash |
| 2 | pre-development, design | reliability | S2-B2: views do not say that rows outside the shard's range are invisible, so a deleted record can come back after a split | REQ-002 AC3; REQ-010 AC3 | blocking | Fixed, not yet reviewed: the range is part of visibility |
| 2 | pre-development, design | reliability | S2-B3: when a leader fails between the final entry of a change and its step in the cluster records, nobody finishes it | REQ-012 AC3, AC7; DES-007 | blocking | Fixed, not yet reviewed: each leader brings the cluster records up to date |
| 2 | pre-development, design | requirement-fit, architecture-standards | S2-A2 to A7: who calls `check`; what counts in a memtable; two unlisted numbers; checksums when sending; room for encryption; size of a test and source of two measurements | review report, round 2 | advisory | Fixed, not yet reviewed |
| 2 | pre-development, design | reliability, security | S2-B4 to B11: last page of a log file; rows outside the range in compaction; numbers after `clear`; publishing marks; retry of `apply`; open log files and cost of a start; content checks of a snapshot; limits of the log model | review report, round 2 | advisory | Fixed, not yet reviewed. Dismissed: followers computing the hash again (B9), because the same code would repeat the same mistake, and checksums already cover changed bytes |
| — | pre-development, design | — | Before review, `tools/records-model/records_model.py` found three faults in the first steps of DES-009 for removing nodes without a majority: promises that ran out, a withdrawn request that erased older promises, and a group that started before its members joined it. It also showed two rules to be unnecessary, which were left out | DES-009 | — | Fixed |
| — | pre-development, design | — | `tools/index-trial/IndexTrial.java` showed that graphs on full vectors cannot keep up with REQ-021 AC3, the risk that ADR-017 named | ADR-009, ADR-017; DES-004 | — | DES-004 builds and walks graphs on codes (proposed) |
| 3 | pre-development, design | all | DES-005 and DES-013 round-2 fixes verified by the reviewers of DES-004 and DES-009: all resolved, S2-A2 partly (A1 below) and S2-B3 mostly (B10 below). The dismissal of S2-B9 was accepted | review.md step 4 | — | Recorded |
| 1 | pre-development, design | architecture-standards | D4-A1: DES-007 checks the hash of an entry against the shard's range, which rejects every audit event | ADR-018; DES-013 | blocking | Fixed, not yet reviewed: `order` is a hash or a time |
| 1 | pre-development, design | requirement-fit | D4-A2: a search task may cut off a record whose score ties with its last one | REQ-004 AC6, AC7, AC10 | blocking | Fixed, not yet reviewed: tasks keep every tie |
| 1 | pre-development, design | reliability, security | D9-B1: a wrong clock on the leader of an audit shard removes recent events | REQ-020 AC3 | blocking | Fixed, not yet reviewed: cluster time from the voters' clocks, and limits on applying |
| 1 | pre-development, design | reliability | D9-B2: leader changes and "at least one request" pass rate limits; an earlier day resets daily quotas | REQ-019 AC1, AC3; ADR-019 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | security, reliability | D9-B3: any node certificate can send a promise that stops a healthy cluster | ADR-011; ARCH-001 Security | blocking | Fixed, not yet reviewed: only current members, only without a lease, promises run out and are then refused. Checked by the program |
| 1 | pre-development, design | reliability | D9-B4: a node that lost its directory repeats start numbers, so its messages are dropped and audit ids repeat | REQ-020 AC1; DES-007 step 4 | blocking | Fixed, not yet reviewed: the records keep the highest start number |
| 1 | pre-development, design | requirement-fit, architecture-standards | D4-A3 to A13: magnitudes in codes; L of a dot product graph; memory for building; measured and unmeasured numbers; budgets; several graphs and ADR-009; criteria for floods, quotas and results; what the checker leaves out; exceptions; module boundaries; manhattan codes | review report, round 1 | advisory | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability, security | D9-B5 to B14: lease margin; order of forming; member numbers; limits of the checker; failing audit file; voters of the records group; building memory; zero vectors; checks of index files; ties | review report, round 1 | advisory | Fixed, not yet reviewed |
| — | pre-development, design | — | While fixing D9-B3, the checker found a schedule in which a promise ran out. The check had been made too early, when the request went on, not when its members joined | DES-009 | — | Checker corrected |
| 2 | pre-development, design | all | DES-004 and DES-009 round-1 fixes verified by two fresh reviewers: resolved, or partly where the findings below continue | review.md step 4 | — | Recorded |
| 2 | pre-development, design | reliability | D9-2-B1: a removal whose group never started counts as the newest records. A repeated request then calls itself safe and loses a change of the old group | REQ-012 AC9, AC10, AC14 | blocking | Fixed, not yet reviewed: such a member answers with its records before. The checker could not reach the schedule, because it treated such a group as working; corrected, it finds the fault and passes the fix |
| 2 | pre-development, design | reliability | D9-2-B2: the day of daily quotas could jump far ahead and block every quota for years; cluster time had no rule for few answers | REQ-019 AC1, AC3 | blocking | Fixed, not yet reviewed: one day at most per command, answers younger than 5 s, lower middle |
| 2 | pre-development, design | requirement-fit, architecture-standards | D4-2-A1 to A4: floods per node with refused administration requests; checked exceptions in DES-004; manhattan graphs after a merge; links to designs not yet written | review report, round 2 | advisory | Fixed, except A4: DES-002, DES-003, DES-006, DES-008 and DES-010 do not exist yet, so the links follow when they are written |
| 2 | pre-development, design | reliability, security | D9-2-B3 to B12: start numbers without a majority; times of events; first lower end; quota cap and ADR-019; lost counts; who withdraws; ties without end; magnitudes that overflow; levels of links; age of clock answers | review report, round 2 | advisory | Fixed, not yet reviewed |
| 3 | pre-development, design | all | DES-004 and DES-009 round-2 fixes verified by the reviewers of DES-010 and DES-008: all resolved, except D9-2-B1 partly (T1-B6 below). The dismissal of D4-2-A4 was accepted | review.md step 4 | — | Recorded |
| 1 | pre-development, design | architecture-standards | T1-A1: `metadata` and `cluster` send messages through `transport`, which ARCH-001 does not allow them | ARCH-001 | blocking | Fixed, not yet reviewed: ARCH-001 lets both use `transport`; no cycle arises |
| 1 | pre-development, design | requirement-fit | T1-A2: no message brings readiness of replicas to every node, as ADR-012 and ADR-017 need | ADR-012; ADR-017 | blocking | Fixed, not yet reviewed: the lease answer carries the changes of a readiness table |
| 1 | pre-development, design | requirement-fit | T1-A3: a rebalancing move may put two replicas of a shard in one failure domain | REQ-011 AC10 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability, security | T1-B1: `Hello` needs a cluster id and member number, so a new node cannot form or join | ADR-011; REQ-014 AC1 to AC3 | blocking | Fixed, not yet reviewed: a `Hello` with the node id only |
| 1 | pre-development, design | security, reliability | T1-B2: sizes for each call are checked only after gRPC has read the whole message, so strangers can fill memory | ADR-011; lenses.md security | blocking | Fixed, not yet reviewed: limits on calls and connections, stated memory |
| 1 | pre-development, design | reliability | T1-B3: a slow follower fills the shared window of HTTP/2 and holds up heartbeats | REQ-011 AC4 | blocking | Fixed, not yet reviewed: entries get a connection of their own; ADR-011 follows |
| 1 | pre-development, design | reliability | T1-B4: the confirmation of a removal includes the records version, which always moves | REQ-012 AC10 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability | T1-B5: what a removal still has to do is not in the records, and the wait for leases has no start | REQ-012 AC14, AC15 | blocking | Fixed, not yet reviewed: plan `continue` |
| 1 | pre-development, design | reliability | T1-B6: no member can tell whether a group started, which the fix of D9-2-B1 needs | REQ-012 AC9, AC10, AC14 | blocking | Fixed, not yet reviewed: only the chosen member, which writes the start, answers with its records before. The checker already modelled this |
| 1 | pre-development, design | all | T1-A4 to A10 and T1-A7 to A17 of the second reviewer: messages for `cluster`; status fields and states as UX-002; removing surplus replicas; tests; leaders; links; backoff; mass down marking; plans per shard; caps on copies; repeats and queues; numbers that jump; renewal; envelope sizes; cluster time after a new leader | review reports, round 1 | advisory | Fixed, not yet reviewed. Leaders stay an open question for smari. Links to designs not yet written follow later |
| 2 | pre-development, design | all | DES-010 and DES-008 round-1 fixes verified by two fresh reviewers: resolved, or partly where the findings below continue | review.md step 4 | — | Recorded |
| 2 | pre-development, design | reliability | T2-B1: on Control, one group with a full queue stops the reader, and heartbeats of all other groups wait behind it | REQ-011 AC4 | blocking | Fixed, not yet reviewed: Control never stops reading; such a message is dropped, and Raft repeats it |
| 2 | pre-development, design | security, reliability | T2-B2: before `Hello` there is no limit on connections, size or time | ADR-011; lenses.md security | blocking | Fixed, not yet reviewed: 4 KiB within 5 s, 16 connections, 32 handshakes |
| 2 | pre-development, design | reliability | T2-B3: the hold on marking many nodes down never ends, so their replicas are never replaced and they cannot be removed | REQ-012 AC2, AC9 | blocking | Fixed, not yet reviewed: after 5 minutes they are marked down anyway |
| 2 | pre-development, design | all | T2-A1 to A5 and T2-B4 to B14: wording of the domain rule; owner of the readiness table; the voters' notes; problem shards; criteria; transfer of records; readiness versions across leaders; adding an authority; start numbers that jump; what the confirmation holds; durability of the chosen member's state; limits for the whole node; repeats of calls; a new member's checks; cancelled plans; tests | review reports, round 2 | advisory | Fixed, not yet reviewed |
| 3 | pre-development, design | all | DES-010 and DES-008 round-2 fixes verified by the reviewers of DES-006 and DES-002: resolved, except T2-B1 and T2-B2 partly (Q1-B9, B10) and T2-B8 to B10 partly (Q1-B18) | review.md step 4 | — | Recorded |
| 1 | pre-development, design | architecture-standards | Q1-A1: `query` encodes entries, but may not use `storage` | ARCH-001 | blocking | Fixed, not yet reviewed: `replication` encodes |
| 1 | pre-development, design | requirement-fit, reliability | Q1-A2, Q1-B2: shards return every tie, which is unbounded and not needed | REQ-004 AC6, AC10; REQ-008 AC7 | blocking | Fixed, not yet reviewed: each shard returns its first k by score and key; vectors and payloads are fetched for the final k |
| 1 | pre-development, design | requirement-fit | Q1-A3: some checks name no error code | UX-001 | blocking | Fixed, not yet reviewed; UX-001 changed |
| 1 | pre-development, design | requirement-fit, reliability | Q1-A4, Q1-B7: writes and reads have no limit that answers `OVERLOADED` | REQ-008 AC8 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | requirement-fit, reliability | Q1-A5, Q1-B3: a write whose connection broke after sending ended as `UNAVAILABLE` | REQ-011 AC5; UX-001 | blocking | Fixed, not yet reviewed: `NotSent` and `AnswerLost` in DES-010, and rules at the deadline |
| 1 | pre-development, design | architecture-standards, reliability | Q1-A6, Q1-B6: DES-006 and DES-007 disagreed on who chooses the new shard's id and epochs | DES-007; DES-009 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability | Q1-B1: a bounded search on a replica behind the split returns keys of the other half too | REQ-004 AC10; REQ-013 AC3 | blocking | Fixed, not yet reviewed: any other epoch gives `StaleEpoch` |
| 1 | pre-development, design | security | Q1-B4: a repeat could write into a new collection of the same name | REQ-017 AC7 | blocking | Fixed, not yet reviewed: requests carry the collection id |
| 1 | pre-development, design | reliability | Q1-B5: a replica of a new shard could confirm a write before its creation was noted | REQ-011 AC2; ADR-016 | blocking | Fixed, not yet reviewed: it takes part only after the note |
| 1 | pre-development, design | security | Q1-B8: hostile statements: long numbers, huge integers, many conditions, text in errors | lenses.md security | blocking | Fixed, not yet reviewed; UX-001 changed |
| 1 | pre-development, design | reliability | Q1-B9: node-wide limits of DES-010 stopped Control again | REQ-011 AC4 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | security, reliability | Q1-B10: a stalled TLS handshake held its slot without end | ADR-011 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | all | Q1-A7 to A12 and Q1-B11 to B18: plan `split`; leader in the readiness table; deadline rules; unmapped errors; last range; capacity; waits for the map; drops and plans; shards without a point; rebuilding the map; source of the secret; reserve at the deadline; tests; DES-009 confirmation and order; fetches of records | review reports, round 1 | advisory | Fixed, not yet reviewed |
| 2 | pre-development, design | all | DES-006 and DES-002 round-1 fixes verified by two fresh reviewers: resolved, or partly where the findings below continue | review.md step 4 | — | Recorded |
| 2 | pre-development, design | reliability | Q2-B1: a write whose earlier attempt lost its answer could end as `UNAVAILABLE` | REQ-011 AC5; UX-001 | blocking | Fixed, not yet reviewed: one flag for the whole request |
| 2 | pre-development, design | reliability | Q2-B2: a shard whose nodes are down is not recognised as failing, and its requests fill the node | REQ-008 AC8 | blocking | Fixed, not yet reviewed: every failed attempt counts; 1,000 requests per shard at most |
| 2 | pre-development, design | security, reliability | Q2-B3: strangers can take every slot that a member who connects again needs | ADR-011; REQ-011 AC4 | blocking | Fixed, not yet reviewed: members' addresses are counted apart |
| 2 | pre-development, design | reliability | Q2-B4: the wait for the map can pass the 1 s of REQ-010 AC3 | REQ-010 AC3 | blocking | Fixed, not yet reviewed: the records leader is asked after 50 ms |
| 2 | pre-development, design | reliability | Q2-B5: the node cannot know the size of the answer before it fetches; no error for a replica's answer over the limit | REQ-008 AC7 | blocking | Fixed, not yet reviewed |
| 2 | pre-development, design | security | Q2-B6: search ids of two nodes can collide at a replica; kept views have no limit | lenses.md security | blocking | Fixed, not yet reviewed |
| 2 | pre-development, design | all | Q2-A1 to A5 and Q2-B7 to B14: the flag of a write; one table for all errors; same error for filters in both forms; the day of a shard without a point; source of shard ids; equal epochs; reserved calls and `fetch` in DES-010; shared waits; deadline in DES-010; logs without keys; repeats after an expired view | review reports, round 2 | advisory | Fixed, not yet reviewed |
| 3 | pre-development, design | all | DES-006 and DES-002 round-2 fixes verified by the reviewers of DES-001 and DES-012: resolved, except Q2-A4 and Q2-B8 partly and Q2-B13 not, all three fixed now | review.md step 4 | — | Recorded |
| 1 | pre-development, design | requirement-fit, reliability | P1-A1, P1-B2: the client port opens only after the replicas, so status and node removal cannot be reached while a restarted node recovers | REQ-012 AC12; UX-002 | blocking | Fixed, not yet reviewed: limited mode from the start |
| 1 | pre-development, design | requirement-fit | P1-A2: the rule for cluster admin missed operations that name a collection not yet existing; mixed operations not classified | REQ-017 AC10 | blocking | Fixed, not yet reviewed: a table of classes |
| 1 | pre-development, design | requirement-fit | P1-A3: request id and salt size unmarked; ADR-013 cited wrongly | lenses.md (invented facts) | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability | P1-B1: a lease lost after the commit of a write turned its answer into `UNAVAILABLE` | REQ-011 AC5; DES-002 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | security | P1-B3: a used recovery secret still worked without a lease | REQ-012 AC12; REQ-016 AC7 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | security | P1-B4: with the audit file unwritable, a caller without access could tell whether a collection exists | REQ-017 AC5 | blocking | Fixed, not yet reviewed. The timing difference that remains goes to smari |
| 1 | pre-development, design | security, reliability | P1-B5: the client port had no limits on handshakes, headers and HTTP/2 abuse | lenses.md security | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability | P1-B6: DES-001 and DES-002 gave different limits; bodies were not counted before reading | REQ-008 AC8 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | all | P1-A4 to A10 and P1-A1 to A11 of the second reviewer: audit of hidden collections; recovery identity; status codes and deadlines; settings owners; tests; secret format; lookup and comparison; `Query`; reload and expiry; secrets in memory; start-up rows and shutdown; development mode; failed logins; tiny deadlines and views | review reports, round 1 | advisory | Fixed, not yet reviewed. Slowing failed logins goes to smari |
| 2 | pre-development, design | all | DES-001 and DES-012 round-1 fixes verified by two fresh reviewers: resolved, or partly where the findings below continue | review.md step 4 | — | Recorded |
| 2 | pre-development, design | requirement-fit | P2-A1: keeping `COLLECTION_NOT_FOUND` when the audit file fails makes an exception to REQ-020 AC1 that it does not allow | REQ-020 AC1; REQ-017 AC5 | blocking | smari decided on 2026-12-17: REQ-020 AC10 names the exception |
| 2 | pre-development, design | security, reliability | P2-B1: handshake slots have no limit for one address | REQ-008 AC8 | blocking | Fixed, not yet reviewed: 8 for one address |
| 2 | pre-development, design | reliability | P2-B2: an administration change that committed was answered `UNAVAILABLE` after the lease ended, which loses a new credential's secret | REQ-008 AC3 | blocking | Fixed, not yet reviewed: a result that came back is answered |
| 2 | pre-development, design | all | P2-A2 to A7 and P2-B3 to B9: secret rule in UX-002; cap of operator credentials; second check in limited mode; readiness states; development mode with seeds; criteria and records; bodies per credential; floods from many addresses; authority files; expiry in readiness; start-up signals; `BadStart` | review reports, round 2 | advisory | Fixed, not yet reviewed. UX-002 changed. Floods from many addresses are left to a firewall, as GUIDE-002 will say |
| 3 | pre-development, design | all | DES-001 and DES-012 round-2 fixes verified by the reviewers of DES-003 and DES-011: resolved, except P2-B5 and P2-B7 partly (O1-A9) and the timer for `certificate expired` (O1-B4), both fixed now. The records of P2-A7 are the settings records in DES-012 | review.md step 4 | — | Recorded |
| 1 | pre-development, design | architecture-standards | O1-A1: `artemis_cluster_members` used states that the members do not have | DES-008; UX-002; STD-001 rule 2 | blocking | Fixed, not yet reviewed: `joining`, `up`, `down`, `leaving` |
| 1 | pre-development, design | requirement-fit | O1-A2: numbers of DES-011 without "(proposed)" or an open question | AGENTS.md "Ask, don't guess" | blocking | Fixed, not yet reviewed |
| 1 | pre-development, design | reliability | O1-B1: the log queue was limited by lines only, so it could hold hundreds of MiB | AGENTS.md reliability lens | blocking | Fixed, not yet reviewed: 16 MiB, lines cut to about 80 KiB, counted in the heap |
| 1 | pre-development, design | all | O1-A3 to A14 and O1-B2 to B12: plan kinds; health bodies in UX-002; number of series; replica states; context keys in DES-010; `node` field; certificate messages in UX-002; the `l2` derivation; tests of DES-003; ties past the limit; DES-009 rows for AC10; budgets with margin; gauges without I/O; writing the queue out at the end; the expiry timer; messages of library exceptions; limits of the monitoring port; the trace endpoint; known answers at start; scales at the edges; fallbacks caused by a query; registers wider than 512 bits | review reports, round 1 | advisory | Fixed, not yet reviewed. UX-002 and DES-001 gain "Distance check failed"; DES-010 checks the context keys. The address of the monitoring port goes to smari |
| 2 | pre-development, design | all | DES-003 and DES-011 round-1 fixes verified by two fresh reviewers: resolved, except O1-A11, O1-B5, O1-B6, O1-B9 and O1-B10 partly, which the findings below continue | review.md step 4 | — | Recorded |
| 2 | pre-development, design | all | O2-A1 to A8 and O2-B1 to B4: the check at start may test only uncompiled code; messages of exceptions, also of causes; the encoder only in `observability`; tests of settings, binding and gauges; messages of UX-002 for traces, series and dropped lines; the cost of a fallback; buckets of the histogram and edges in tests; the connection handler of the monitoring port; one render at a time; encoding on the writer thread | review reports, round 2 | advisory | Fixed, not reviewed: the check runs again every 10 minutes; `error` keeps no messages; UX-002 gains four messages. Both reviewers passed round 2 |
| 1 | pre-development, test specifications | all | DES-003 and DES-011 round-2 advisory fixes checked by the reviewers of TST-013, 005, 003 and 004: resolved, except the 10-minute check in TST-003 and the line "Log lines dropped" in DES-011 partly | review.md step 4 | — | Recorded. TST-003 now tests the check; when DES-011 writes "Log lines dropped" is still open |
| 1 | pre-development, test specifications | reliability, requirement-fit | T1-B1, B7, A1: TST-005 named the crash points and log operations of DES-005 without a case and expected result for each; the crash simulator was not specified enough to build | AGENTS.md reliability lens; DES-005 | blocking | Fixed, not yet reviewed: TST-005 rewritten, crash points C-1 to C-20, model rules, mutants M-1 to M-10 |
| 1 | pre-development, test specifications | reliability | T1-B2 to B5, B8, B13, A2: no cases for `createReplica`, `clear`, log files and their deletion, three damage cases, failing reads, open files, `trash/`, lifetimes of views and memory, readers without locks, entries outside the range, interval sync under a power cut | DES-005; REQ-009 AC7; REQ-010 AC3 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, test specifications | security | T1-B6, B10: lengths from disk, snapshots and index files were not tested for allocation before the check, nor accepted at their limits | AGENTS.md security lens; ARCH-001 Security | blocking | Fixed, not yet reviewed: allocated bytes counted, positive cases at each limit |
| 1 | pre-development, test specifications | reliability | T1-B9, B11, B12: no cases for the check every 10 minutes and switching under load (TST-003); building on several threads, the order of jobs, damage under a running search and failed builds (TST-004) | DES-003; DES-004 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, test specifications | requirement-fit | T1-A3: no case for recall of `dot` and `manhattan` with skewed magnitudes | DES-004 Testing; REQ-004 AC8 | blocking | Fixed, not yet reviewed: recall measured and reported; REQ-021 has no target for them, so smari is asked for one |
| 1 | pre-development, test specifications | all | T1-A4 to A14 and the advisories of the second reviewer: REQ-021 AC3 claimed by TST-003; weak mappings; parts of a shard; other kinds in TST-013; `StorageEngine` named; messages that belong to other modules; budgets; `ShardStore.check`; names from senders; permissions; links; commands of the checkers; extra bytes after an entry | review reports, round 1 | advisory | Fixed, not yet reviewed. DES-013 now says the size of an entry must equal the bytes given |
| 2 | pre-development, test specifications | all | Round-1 fixes of TST-013, 005, 003 and 004 verified by two fresh reviewers: all resolved | review.md step 4 | — | Recorded |
| 2 | pre-development, test specifications | all | T2-A1 to A12 and T2-B1 to B5: limits of compaction exactly at 15% and 30%; reports of opening; failed manifest renames; entries synced at once under interval; the log-entry cache; pages and blocks in the wrong place; layout and key lookup; `FULL`; wrong use; a settable clock; sizes in TST-013; constructors; allocation in `math`; the measure of errors; large magnitudes; filters without lists; read errors; the closing group; file numbers at start; reads while the log is written; two failures of the check split | review reports, round 2 | advisory | Fixed, not reviewed. Both reviewers passed round 2; TST-013, 005, 003 and 004 are `proposed` |
| 1 | pre-development, test specifications | reliability | U1-B1, B4: crash points missing in TST-007 (`Replicas` synced at once, steps 5, 6 and 9, a failed sync) and in TST-009 (identity at forming, promises, "group not started", start numbers, `removed`, `node/reports`) | AGENTS.md reliability lens; DES-007; DES-009 | blocking | Fixed, not yet reviewed: TST-007 C-9 to C-13, TST-009 I-4 |
| 1 | pre-development, test specifications | reliability | U1-B2: the rules of a split in DES-007 had no expected result | DES-007 Split, Reading; REQ-010 AC3 | blocking | Fixed, not yet reviewed: TST-007 U-12 to U-12d |
| 1 | pre-development, test specifications | reliability, security, requirement-fit | U1-B3, U1-A1: the removal rules that the records checker does not cover had no case in the real code | DES-009 Removing nodes without a majority; REQ-012 AC12, AC14 | blocking | Fixed, not yet reviewed: TST-009 U-16 (a) to (j), mapped to the broken cases |
| 1 | pre-development, test specifications | reliability | U1-B5, B6, B7: lease and `RightToServe.check` without exact times and rows; the audit range under a wrong clock; the 10 s wait of removal step 4 | DES-009; DES-008; ADR-005; REQ-020 | blocking | Fixed, not yet reviewed: TST-009 U-17 to U-19, TST-008 U-7a to U-7d |
| 1 | pre-development, test specifications | security, requirement-fit | U1-B8, B9, U1-A4: the membership checks and the limits before `Hello` were not tested row by row, at their limits | DES-010 Identity, Membership checks, Sizes; REQ-018 AC7 | blocking | Fixed, not yet reviewed: TST-010 U-3a to U-3c, U-4 to U-4b |
| 1 | pre-development, test specifications | requirement-fit | U1-A2, A3, A5: REQ-018 AC5 claimed by TST-009 without a case; REQ-020 AC7 not measured; the rules of rebalancing untested | REQ-018 AC5; REQ-020 AC7; REQ-012 AC1 | blocking | Fixed, not yet reviewed: pointed to TST-001 and TST-012; TST-009 P-5; TST-008 U-5a |
| 1 | pre-development, test specifications | all | U1-A6 to A20 and U1-A1 to A8 of the second reviewer: coverage rows and case ids; exact codes of UX-002; use cases O3 and O5; elections, handing over and changes of replicas; checker commands; errors and metric labels; per-group checks; reopening, retries, TLS and ALPN; proposed values; links | review reports, round 1 | advisory | Fixed, not yet reviewed. DES-010's open question now says 16 handshakes, as its table does |
| 1 | pre-development, test specifications | reliability, requirement-fit | W1-B1 to B5, W1-A2: TST-014 ran only part of TST-007's crash points; its history checker was not specified; no case for two leaders of one shard, clock steps, pauses and partial partitions, or the loss of a majority of a shard and of the records | AGENTS.md reliability lens; REQ-011 AC2, AC5 to AC7; REQ-013; ARCH-001 Failure handling | blocking | Fixed, not yet reviewed: TST-014 rewritten with the history checker (H-1 to H-6) and I-1 to I-9 |
| 1 | pre-development, test specifications | requirement-fit | W1-A1: the use cases of TST-014 named no states or codes | UX-001; UX-002 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, test specifications | reliability, security | W1-B6 to B8: TST-011 had no concurrency cases, no case with the trace endpoint down under load, and no case that client input cannot add series | DES-011 | blocking | Fixed, not yet reviewed: U-7a, U-7b, I-3, S-4 |
| 2 | pre-development, test specifications | all | Round-1 fixes of TST-007, 009, 010 and 008 verified by two fresh reviewers: resolved, except U1-B4 and U1-B5 partly, which U2-B2 and U2-B3 continue | review.md step 4 | — | Recorded |
| 2 | pre-development, test specifications | security | U2-B1: no case for the receiver refusing a `Hello` whose node id differs from the certificate | REQ-018 AC6; DES-010 Identity | blocking | Fixed, not reviewed: TST-010 U-3d |
| 2 | pre-development, test specifications | reliability | U2-B2: lease and promise cases without exact pairs of times around each limit | DES-009 Serving lease, Removing nodes; REQ-016 AC2 | blocking | Fixed, not reviewed: TST-009 U-16 (a), (b), (j), U-18 to U-18e |
| 2 | pre-development, test specifications | reliability | U2-B3: three writes of DES-009 without a crash point: a denial in `audit/`, a withdrawal note, a takeover in step 6 | AGENTS.md reliability lens; DES-009 | blocking | Fixed, not reviewed: TST-009 I-4 (g) to (i) |
| 2 | pre-development, test specifications | all | U2-A1 to A11 and the 18 advisories of the second reviewer: boundary pairs of times and sizes; deleting the data; reads that share a heartbeat; the confirmation's parts; changing replicas; ADR-016 statements; links | review reports, round 2 | advisory | Partly fixed, not reviewed: deleting the data (TST-009 U-21), boundary pairs, the confirmation's parts, links. The rest goes to smari with the hand-off |
| 1 | pre-development, test specifications | reliability, security | V1-B1 to B17: TST-006 crash points of a new collection, repeated split steps, routing during rebuilds; TST-002 parser limits and allocation, deadline boundaries, the write flag, one case for each answer of a failing shard, kept views, the node's limits; TST-001 reservations always freed, every connection limit at and past its value, shutdown steps; TST-012 timing with a method, reload checks, lease boundaries, secrets in memory | AGENTS.md lenses; DES-006, DES-002, DES-001, DES-012 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, test specifications | requirement-fit | V1-A1, A2: coverage rows of TST-002 naming cases that do not test the criterion; the node's limits of DES-002 without a case | DES-002; REQ-004 AC2, REQ-005 AC5, AC6, REQ-006 AC6; REQ-008 AC8 | blocking | Fixed, not yet reviewed: F-5, U-26, rows pointing to TST-003 and TST-004 |
| 1 | pre-development, test specifications | all | V1-A3 to A16 and V1-A1 to A10 of the second reviewer | review reports, round 1 | advisory | Fixed, not yet reviewed. UX-002 lacks start-up messages for several certificate faults; asked of smari |
| 2 | pre-development, test specifications | all | Round-1 fixes of TST-006, 002, 001 and 012 verified by two fresh reviewers: all resolved | review.md step 4 | — | Recorded |
| 2 | pre-development, test specifications | requirement-fit, security | V2-B1, V2-A1: TST-012 U-5 refused operator secrets starting with `ARTEMIS_` in upper case, a rule that DES-012 and UX-002 do not have | DES-012; UX-002 "Invalid secret" | blocking | Fixed, not reviewed: such a secret is accepted, and a case checks it |
| 2 | pre-development, test specifications | all | V2-A1 to A6 and V2-A2 to A10 of the second reviewer: coverage rows; a replica created late; the secret in a heap dump; the allocation figure; values of 100 characters; connection counters freed; timing does not decide; `fetch` too large; the node that took a request stops; the leader unreachable | review reports, round 2 | advisory | Fixed, not reviewed |
| 2 | pre-development, test specifications | all | Round-1 fixes of TST-011 and TST-014 verified by a fresh reviewer: all resolved | review.md step 4 | — | Recorded |
| 2 | pre-development, test specifications | reliability, requirement-fit | W2-C1: TST-014 I-3 killed the leader during a split yet expected no failed request, which a correct build would fail | REQ-010 AC3; REQ-011 AC4 | blocking | Fixed, not reviewed: I-3 without a kill, I-3a with one |
| 2 | pre-development, test specifications | all | W2-C2 to C9: interval sync in H-5; rebuilt replicas; REQ-010 AC1; more steps of flows; values at the limit; 431; the log queue at its limits; text in settings | review report, round 2 | advisory | Fixed, not reviewed |
| 3 | pre-development, test specifications | all | Round-2 fixes and the further advisories of groups 2, 3 and 4 checked by one reviewer for each group on the changes only, as smari allowed: all resolved, no blocking findings | review.md step 4 | — | Recorded |
| 1 | pre-development, plan | requirement-fit, reliability | L1-P1: some cases need modules of later steps, so a step could not implement its whole specification | authoring.md (every case maps to a step) | blocking | Fixed, not yet reviewed: PLAN-001 "Which step runs a case", and the plan's table |
| 1 | pre-development, plan | requirement-fit | L1-P2: checkpoint D claimed cases of TST-014, which step 14 builds | PLAN-001 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, plan | all | L1-P3 to P10: observability first; step 0 before storage and transport; micronaut-grpc in step 0; the gates of ADR-017 and ADR-020; one module for both `cluster` steps; step 0's trace and the ADRs' wording; rollback by revert; checkers one at a time | review report, round 1 | advisory | Fixed, not yet reviewed. Steps renumbered 0 to 14 |
| 2 | pre-development, guides | all | Round-1 fixes of GUIDE-001 and GUIDE-002 verified by two fresh reviewers: resolved, except the two runbooks, which G2-B1 and G2-B2 continue | review.md step 4 | — | Recorded |
| 2 | pre-development, guides | security | G2-B1: the stolen-certificate runbook did not remove the old authority from clients, which would send their keys to a server with the stolen certificate | DES-010 Trust; DES-012; REQ-018 | blocking | Fixed, not reviewed: removed from nodes and clients at once, with the reason |
| 2 | pre-development, guides | reliability | G2-B2: the failing-disk runbook had no precondition, so replacing disks could destroy the last complete copy | DES-009; REQ-009 AC4 | blocking | Fixed, not reviewed: status check first, one node at a time |
| 2 | pre-development, guides | requirement-fit | G2-A1, A2: rebuilding promised to finish within a minute; the "Node removed" line promised names it does not hold | REQ-012 AC2; UX-002 | blocking | Fixed, not reviewed |
| 2 | pre-development, guides | all | G2-A3 to A9 and the advisories of the second reviewer: event names, the stolen-certificate steps and removal, the same seeds, rebalancing conditions, Windows, readiness reasons and `shards_sharing_domain`, long sentences, configuration unchanged, audit before and after, client connections within the hour | review reports, round 2 | advisory | Fixed, not reviewed |
| 2 | pre-development, plan | requirement-fit | L2-P1 to P4: TST-013 F-1 and F-2, TST-006 U-5 and F-1 to F-3, part of TST-011 I-2, and TST-002 I-1 were still at steps that cannot run them | authoring.md | blocking | Fixed, not reviewed: moved to steps 4, 13 and 14 |
| 2 | pre-development, plan | all | L2-P5 to P8: TST-008 F-1 to F-3 to step 13; TST-003 I-2 at step 3; rollback with dependent steps; protected areas merged by smari | review report, round 2 | advisory | Fixed, not reviewed |
| 3 | pre-development, guides | all | Round-2 fixes of the guides checked by one reviewer on the changes, as smari allowed: all resolved, no blocking findings; one advisory, a missing readiness reason, fixed | review.md step 4 | — | Recorded. GUIDE-001 and GUIDE-002 are `proposed` |
| 3 | pre-development, plan | reliability | L3-R1: step 3 ran TST-003 I-2, which uses `math`, without needing step 2 | PLAN-001 | blocking | Fixed, not reviewed: step 3 needs 0 and 2. Goes to smari with the request to approve the stage |
| 3 | pre-development, plan | all | L3-R2, R3: steps 5 and 13 are protected too; step 12 runs its cases on nodes in one process | review report, round 3 | advisory | Fixed |
| 1 | pre-development, guides | requirement-fit | G1-A1: GUIDE-001 did not tell developers to raise the client's message size to 64 MiB | ADR-010 Consequences; REQ-008 AC7 | blocking | Fixed, not yet reviewed |
| 1 | pre-development, guides | requirement-fit, security | G1-A2, G1-B1: GUIDE-002 did not say that a stolen node certificate needs a new authority | ADR-011; DES-012 Security | blocking | Fixed, not yet reviewed: a runbook of its own |
| 1 | pre-development, guides | requirement-fit, reliability | G1-A3, G1-B3: GUIDE-002 did not tell operators to replace a failing disk | ADR-016 accepted assumptions | blocking | Fixed, not yet reviewed: a runbook of its own |
| 1 | pre-development, guides | reliability, security | G1-B2: changing the authority had no order for clients and nodes, and no waits | REQ-018 AC4; DES-012 Reload | blocking | Fixed, not yet reviewed: four ordered steps with their waits |
| 1 | pre-development, guides | all | G1-A4 to A12 and G1-A1 to A9 of the second reviewer: durability as REQ-009 AC7 says it; forced removal; settings fixed at formation; decommission; messages and codes; certificates in use for an hour; audit operations; metrics; nodes that serve; durability under the sync policy; retries of unknown outcomes; keys and configuration files; the monitoring port; starting again; the first credential | review reports, round 1 | advisory | Fixed, not yet reviewed. The recommended memory of a node waits for measurements; asked of smari |
| 3 | pre-development, test specifications | all | X3-A1 to A7: a message for a certificate that names no node; DES-012 names the message of each check; DES-011 says how a bad metric name is refused; the timing case of TST-001 reports and does not decide; coverage rows of REQ-009 AC4 and REQ-021 AC3; a fragment in TST-007 S-1 | review reports, round 3 | advisory | Fixed. UX-002 gains "Certificate names no node". All fourteen test specifications are `proposed` |
| 1 | pre-development, test specifications | all | W1-A1 to A10 of the second reviewer and W1-A3 to A12: limits at and past their values, invalid text, the trust store, the port's order at start and stop, exact counts, spans of writes and reads, families without a trigger, design rules without a case, links | review reports, round 1 | advisory | Fixed, not yet reviewed |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| product | PRD-001, REQ-001 to REQ-027, UX-001, UX-002 | smari | 2026-12-16 | in conversation; as written at commit `dfc6c93`, with the decisions of that date |
| pre-development | ARCH-001, ADR-001 to ADR-020, DES-001 to DES-013, TST-001 to TST-014, GUIDE-001, GUIDE-002, PLAN-001 and the implementation plan; again after changes: PRD-001, REQ-010, REQ-011, REQ-012, REQ-015, REQ-018, REQ-020, REQ-028, UX-001, UX-002, STD-003 | smari | 2026-12-18 | in conversation; as written at commit `7a49122`, with the decisions of that date |

## Hand-off

**2026-12-18, to smari: request to approve the pre-development stage.** Every item the stage requires exists and has been reviewed. Round 3 passed for the guides; for the plan it raised one blocking finding, L3-R1, a one-cell fix in PLAN-001 that no reviewer has seen.

To approve, with the decisions below (smari):

| Kind | Items | State |
|---|---|---|
| Architecture | ARCH-001, ADR-001 to ADR-020 | `draft` |
| Designs | DES-001 to DES-013 | DES-003, DES-011 `proposed`; the others `draft` after hand-offs |
| Test specifications | TST-001 to TST-014 | `proposed` |
| Guides | GUIDE-001, GUIDE-002 | `proposed` |
| Plan | PLAN-001, and the implementation plan in this CR | `draft` |
| Approved again after changes | PRD-001, REQ-010, REQ-011, REQ-012, REQ-015, REQ-018, REQ-020, REQ-028, UX-001, UX-002, STD-003 | `draft` |

Open decisions in these items, with the recommendation:

1. **Values marked (proposed)** in the items above, 76 to confirm: accept them as written, as at the product stage (recommended).
2. **Timing of refusals** (DES-001): a denial may take a few milliseconds longer than a missing name, because it writes an audit event. Accept (recommended).
3. **REQ-002 AC11** (DES-005): meet the 40% fall from shards of 10 MiB on (recommended).
4. **Spreading leaders** over the nodes (DES-008): yes (recommended).
5. **A member that lost its data directory** rejoins and is filled again without an operator (DES-009): yes (recommended).
6. **Slowing failed logins** (DES-012): not in v1; they are audited, and GUIDE-002 tells operators to generate secrets (recommended).
7. **An address setting for the monitoring port** (DES-011): not in v1; GUIDE-002 tells operators to keep it on a private network (recommended).
8. **PLAN-001:** the order and five checkpoints as written, and no release of checkpoint C before v1 (recommended).
9. **The reference cluster** of REQ-021 (ARCH-001, DES-003): where it runs is needed only by checkpoint E, so it can stay open.

smari approved the stage, with every recommendation, the same day.

**Merge request.** Branch `cr-002-artemis-v1-design-pre-development` into `master`, by `git merge --no-ff`. It changes only `knowledge/` and `tools/` (the four model checkers and the two trials); no product code. Check: `python tools/kb/validate.py knowledge` passes.

History, newest first:

**2026-12-18, to smari, after round 2 of the guides and of the plan.** Every planned item of pre-development now exists. GUIDE-001, GUIDE-002, PLAN-001 and the implementation plan each raised blocking findings in round 2, so the two-round limit applies:

| Items | Round 2 | State |
|---|---|---|
| GUIDE-001, GUIDE-002 | 4 blocking: the stolen-certificate runbook left the old authority on clients; the failing-disk runbook had no precondition; a promise that rebuilding finishes within a minute; a log line said to name shards it does not hold | Fixed, with the advisories |
| PLAN-001 and the implementation plan | 4 blocking: five test cases at steps that cannot run them yet | Fixed: moved to the steps that can, with the advisories |

No reviewer has seen these fixes. The fourteen test specifications passed round 3 and are `proposed`.

Asked of smari:

1. **Review.** One reviewer for the guides and one for the plan, on the changes only, as round 3 (recommended)? Then the request to approve the stage.
2. **PLAN-001:** confirm the order and its five checkpoints (recommended), and whether checkpoint C, a one-node cluster, is released to anyone before v1 (recommended: no).

smari answered "continue" the same day: round 3 runs. The questions on PLAN-001 stay open until the request to approve the stage.

**2026-12-18, to smari, after round 2 of the test specifications.** TST-013, 005, 003 and 004 passed round 2 and are `proposed`. The other three groups raised blocking findings in round 2, so the two-round limit applies to them:

| Group | Round 2 | State |
|---|---|---|
| TST-007, 009, 010, 008 | 3 blocking: the receiver's `Hello` check, exact pairs of times for leases and promises, three crash points of the records (U2-B1 to B3) | Fixed on branch `cr-002-artemis-v1-design-pre-development`; part of the advisories fixed |
| TST-006, 002, 001, 012 | 1 blocking: an upper-case `ARTEMIS_` prefix refused without a rule for it (V2-B1) | Fixed, with the advisories |
| TST-011, 014 | 1 blocking: a split with a killed leader expected no failed request (W2-C1) | Fixed, with the advisories |

No reviewer has seen these fixes. Every one of the 170 v1 criteria maps to at least one case.

Asked of smari:

1. **Review.** One reviewer for each of the three groups on the changes only, as round 3 (recommended), or accept the fixes as they are?
2. **Advisories of group 2.** Fix the rest of them before that review (recommended): more exact pairs of times and sizes, reads that share a heartbeat, the table of what fails when replicas change, and a statement-by-statement list for ADR-016.
3. **Open questions from the test specifications,** listed under Impact assessment:
   - a recall target for `dot` and `manhattan`: none in v1, measured and reported (recommended);
   - the crash simulator's 1,000 random combinations: accept (recommended);
   - start-up messages in UX-002 for a certificate that is expired, not yet valid, of another authority, or whose key does not match: add one message for each (recommended);
   - timing measured with 100,000 comparisons of each class, medians within 1%: accept (recommended).
4. **Next.** After that, GUIDE-001, GUIDE-002, PLAN-001 and the implementation plan in this CR (recommended).

smari accepted all four recommendations the same day.

**2026-12-17, to smari, after round 2 of DES-001 and DES-012.** Three blocking findings, so the two-round limit applies. P2-B1 and P2-B2 are fixed on branch `cr-002-artemis-v1-design-pre-development`, with the advisories, and no reviewer has seen these fixes. P2-A1 is a conflict between two requirements.

Asked of smari:

1. **REQ-017 AC5 against REQ-020 AC1.** When a node cannot write its local audit file, may a refusal that answers `COLLECTION_NOT_FOUND` be counted instead of written, and REQ-020 AC1 name that exception (recommended)? Otherwise the answer `UNAVAILABLE` tells such a caller that the collection exists.
2. **Review.** The reviewers of the next designs check these fixes too (recommended), or a separate review first?
3. **Next designs.** DES-003 (distances) and DES-011 (observability), the last two designs (recommended)? Then the test specifications, the guides and the implementation plan.

smari accepted all three recommendations the same day.

**2026-12-17, to smari, after round 2 of DES-006 and DES-002.** Six blocking findings, Q2-B1 to B6, so the two-round limit applies. All are fixed on branch `cr-002-artemis-v1-design-pre-development`, with the advisories, and no reviewer has seen these fixes. The requirement-fit and architecture-standards reviewer passed round 2.

Asked of smari:

1. **Review.** The reviewers of the next designs check these fixes too (recommended), or a separate review first?
2. **Next designs.** DES-001 (client API and node) and DES-012 (security), which the designs so far rely on for authentication and limits (recommended); then DES-003 (distances) and DES-011 (observability)?

smari accepted both recommendations the same day.

**2026-12-17, to smari, after round 2 of DES-010 and DES-008.** Three blocking findings, T2-B1 to B3, so the two-round limit applies. All are fixed on branch `cr-002-artemis-v1-design-pre-development`, with the advisories, and no reviewer has seen these fixes. The requirement-fit and architecture-standards reviewer passed round 2.

Asked of smari:

1. **Review.** The reviewers of the next designs check these fixes too (recommended), or a separate review first?
2. **ARCH-001.** May `metadata` and `cluster` use `transport` (recommended)? Both send messages between nodes, and no cycle arises.
3. **Next designs.** DES-006 (shard map and splits) and DES-002 (queries), which settle the open points that the designs so far leave to them (recommended), or another order?

smari accepted all three recommendations the same day.

**2026-12-17, to smari, after round 2 of DES-004 and DES-009.** Two blocking findings, D9-2-B1 and D9-2-B2, so the two-round limit applies. Both are fixed on branch `cr-002-artemis-v1-design-pre-development`, with the advisories, and no reviewer has seen these fixes. The requirement-fit and architecture-standards reviewer passed round 2.

Asked of smari:

1. **Review.** The reviewers of the next designs check these fixes too (recommended), or a separate review first?
2. **Next designs.** DES-007 depends on DES-010 (messages between nodes) and DES-008 (cluster), which also settle the open points of DES-009. Write DES-010 and DES-008 next (recommended), or another order?

smari accepted both recommendations the same day.

**2026-12-17, to smari, after round 2 of DES-005 and DES-013.** Four blocking findings, S2-A1 and S2-B1 to B3, so the two-round limit applies. All are fixed on branch `cr-002-artemis-v1-design-pre-development`, with the advisories, and no reviewer has seen these fixes. Two of them are about flush and split after a crash. A new program, `tools/storage-model/storage_model.py`, now tries every order of those steps and found no failure in the corrected design.

Asked of smari:

1. **Review.** The reviewers of the next designs, DES-004 (index) and DES-009 (cluster records), check these fixes too (recommended), or a separate review first?
2. **Reading files.** Is ADR-020 right: a cache of our own instead of mapped files (recommended)? The storage and index designs depend on it.
3. **Platform.** Is Linux the only platform for production, with Windows and macOS for development (recommended, ADR-001)?

smari accepted all three recommendations the same day.

**2026-12-16, to smari, after round 3 of DES-007.** One blocking finding, D7B3-B1, and twelve advisories. All are fixed on branch `cr-002-artemis-v1-design-pre-development`, and no reviewer has seen these fixes. The extra round was the one smari allowed, so the limit applies again.

smari accepted all three recommendations on 2026-12-17. Asked of smari:

1. **Review.** One reviewer checks these changes together with the next designs, DES-005 and DES-013 (recommended), or a separate review first?
2. **Disks that lose confirmed data.** Does the accepted limit include that damage on another replica adds up with it, and that the lost data may be a change of replicas or a split (recommended)?
3. **REQ-011 AC5.** May a write that was in the log when the majority was lost get the timeout error with `outcome_unknown` (recommended)?

**2026-12-16, to smari, after round 2 of DES-007.** Four blocking findings, so the two-round limit applies. Branch `cr-002-artemis-v1-design-pre-development`. All four are in parts that the checking program does not cover.

| Finding | Proposed fix |
|---|---|
| D7A2-B1 | Return `TIMEOUT` with `outcome_unknown`, as UX-001 already defines |
| D7A2-B2 | A new replica has never voted, so it does not ask for terms. It becomes whole at the leader's barrier |
| D7A2-B3 | If merging stays: an `Unfreeze` entry in the frozen shard's log, and a limit of 1 s on the freeze |
| D7B2-B1 | If merging stays: a replica that applies `Absorb` without the other shard's data marks itself `damaged`. Replica changes, splits and other merges on both shards are refused until the outcome is known |

smari moved merging to a later version the same day, and approved the fixes and the checks. Asked of smari:

1. **Merging.** Move merging small shards (REQ-010 AC4) from v1 to later (recommended), or keep it in v1? Without it, a collection that shrinks a lot keeps more shards than it needs, and its searches contact more of them.
2. **Review.** Extend the checking program to changes of replicas, and to merges if they stay. Then one more full round (recommended)?

**2026-12-16, to smari, after round 4 of the architecture step.** One blocking finding, R4-B1, in a sentence of ADR-016 rewritten after round 3. It and the eight advisories are fixed on branch `cr-002-artemis-v1-design-pre-development`, and no reviewer has seen these fixes. Asked of smari: go on to the designs, with these fixes checked in the review of DES-007 (recommended), or run another review first? smari chose to go on the same day.

Before that:

**2026-12-16, to smari, after round 3 of the architecture step.** The extra round raised three blocking findings. smari approved the fixes and both recommendations the same day.

| Finding | Proposed fix |
|---|---|
| B3-B1 | A leader that cannot reach a majority of counting replicas steps down, which starts the election the rules need |
| B3-B2 | The leader chosen after a power loss on every replica is the new starting point: it counts at once, and the others count when they hold its log |
| A3-B1 | Link STD-003 and CR-002 both ways |

Each round found a fault in the recovery rules of ADR-016, which describe a detailed protocol in prose. Asked of smari:

1. **Where the rules live.** Let ADR-016 state only the decision and what must hold, and move the steps to DES-007 (recommended)? A small program then tries every order of crashes, restarts and lost messages for one to three replicas before DES-007 goes to review.
2. **Review.** After the fixes, one reviewer on the changes only, and then the designs (recommended)?

Before that:

**2026-12-16, to smari.** Round 2 of the architecture step raised five blocking findings, so the two-round limit applied (AGENTS.md "Limits"). smari answered the same day: the gap in B2-B4 is accepted, the proposed fixes are approved, and one more full round follows.

| Finding | Proposed fix |
|---|---|
| B2-B1 | "May have lost data" is a mark on disk, synced before any log is dropped or replaced. It overrides every proof and is cleared only when the replica counts again |
| B2-B2 | The replica counts once the leader has committed an entry of its own term after the replica returned, and the replica holds it |
| B2-B3 | When a leader was chosen with the replica's vote under the exception, the replica counts once it holds that leader's whole log as of its election |
| A2-B1 | Snapshots carry the graphs that exist. Searches prefer replicas whose graphs are ready, and a replica still copying never slows writes |
| B2-B4 | The cluster records get an epoch that each forced removal raises. A node that starts asks every member it knows, and stops if any of them has a newer epoch |

Asked of smari:

1. **B2-B4.** If the returning nodes cannot reach any current member, they cannot know that they were removed, and they serve. Accept that and say so in REQ-012 AC11 (recommended), or make a restarted node wait until every member it knows has answered, so that one dead node stops restarted nodes from serving?
2. **Review.** Allow one more full round after the fixes (recommended), or review the changes only?

Earlier, in the product stage:

- **2026-12-15, to smari.** Round 2 of the product stage raised 8 blocking findings, six of them product decisions (AGENTS.md "Limits"). smari decided them the same day (see Decisions). The answers and the round-2 advisories were applied, and round 3 reviewed them.
- **2026-12-15, to smari again.** Round 3 raised 10 blocking findings, most of them in text added after round 2. smari decided the open points and allowed one more full round, round 4.
- **2026-12-15, to smari a third time.** Round 4 raised 6 blocking findings. smari decided the open points and asked for one reviewer on the changes only, round 5. Findings about how a mechanism works go to the design points. Round 5 passed on 2026-12-16 with no blocking findings.
- The criteria of REQ-004 were renumbered in round 1, while the item was a draft: the old AC7 became AC7 and AC8, the old AC8 and AC9 became AC9 and AC10, and the old AC10 moved to REQ-013 AC2.

## Outcome
