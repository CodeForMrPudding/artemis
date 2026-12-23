---
id: CR-006
type: change
title: Top performance on cloud virtual machines, and room for a database service later
status: draft
owner: smari
created: 2026-12-22
requested_by: smari
pipeline: PIPE-001
entry_stage: product
entry_step:
stage: done
handoff:
links:
  requirements: [REQ-009, REQ-011, REQ-014, REQ-015, REQ-016, REQ-017, REQ-019, REQ-021, REQ-024, REQ-010, REQ-012, REQ-013, REQ-023, REQ-025]
  decisions: [ADR-001, ADR-007, ADR-023, ADR-019, ADR-020]
  designs: [ARCH-001, PRD-001, DES-008, DES-010, DES-005, DES-007, DES-009, DES-011, DES-002, DES-001]
  ux: [UX-002]
  test_specs: [TST-014, TST-007, TST-009, TST-002, TST-010, TST-001]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004, CR-005]
  code: []
  tests: []
---

## Request

smari, 2026-12-22: "I want to add another acceptance criteria for the project. I want to be able to run this db on a bunch of vms on cloud provider while maintaining that top tier performance for the given hardware constraints. Another one is that an external application should be able to use this database but that's for later. i.e using this database software to build a database as a service. This is for later but we need to keep this in mind while designing this."

Two parts:

1. **Now:** Artemis runs on a cluster of cloud virtual machines, and stays the fastest for the hardware it is given.
2. **Later:** Artemis can be the engine of a database service that others run. Designs made now must not rule it out.

## Impact assessment

REQ-021 measures every target on one reference cluster of three machines with local NVMe disks. A cloud cluster differs in ways that touch speed and safety:

- a virtual processor is often half a core;
- disks may be attached over the network, where each sync takes longer;
- the machines may sit in different zones of a region, a network hop that pre-development measures; it likely exceeds the budget of 0.4 ms for the network;
- other tenants share the host, and the provider may pause a machine to move it.

**Product stage, changed here:**

| Item | What changes |
|---|---|
| REQ-021 | New criteria for a cloud reference cluster: the same comparison with the compared systems, run by us on the same virtual machines. Terms for the provider, machine type, zones and disks (Open questions 1 to 4) |
| PRD-001 | The database service as a later direction: who would build it, and what designs made now must keep open (question 5) |
| REQ-024 | Checked: multi-tenancy is already a later requirement. A database service may need it, or a cluster for each customer instead (question 5) |
| REQ-011 | Checked: failure domains (AC10) can be zones, so zones need no new requirement. Whether a cloud cluster must survive the loss of a zone (question 3). A machine whose instance storage is lost comes back as a new member, and its replicas are copied again (AC9) |
| REQ-010, REQ-012 | Checked, likely unchanged: capacity per node and rebalancing already work within failure domains (REQ-010 AC2, REQ-012 AC1) |
| REQ-013 | Checked, unchanged: strong search stays the default; across zones it is what costs the hop to the leader (question 3) |
| REQ-025 | Checked, unchanged: it covers copies in other regions, later. Zones of one region are failure domains of one cluster, under REQ-011 |
| REQ-023 | Checked, unchanged now: encryption at rest is a later requirement that a database service would need (question 5) |
| REQ-009 | AC10: on instance storage, AC1, AC2 and AC9 hold for a restart only, and durability rests on the replicas; losing more than one machine at once can lose writes. On network disks durability holds as now; what changes is the speed |
| REQ-014, REQ-015, REQ-016, REQ-017, REQ-019 | Checked, likely unchanged now. They are what a database service builds on: automation through the administration API, metering, identities, rights and limits for each customer (question 5) |

**Planned for pre-development,** once the targets are set:

| Item | What it may reopen |
|---|---|
| ARCH-001, DES-010 | The budget of 0.4 ms for the network at p99 assumes one data centre. A hop between zones costs more, so leaders and searches may need to stay in the client's zone |
| DES-008 | Placement across zones, and leaders near the clients |
| ADR-023, ADR-007, DES-007, DES-009 | Leases on virtual machines, whose clocks can pause when the provider moves them: the leader lease on `System.nanoTime` with its check of 100 ms against the clock of the day (DES-007), and the node leases of 9 s and cluster time (DES-009) |
| DES-005, ADR-020 | Syncs and reads on network disks: the budgets of DES-005 assume the reference cluster |
| DES-011, ADR-019 | Metering and limits for each customer, for a database service later (question 5) |
| TST-007, TST-009 | Their cases of clock jumps and pauses, run on the cloud reference cluster |
| ADR-001 | The virtual machine of Java on shared hosts: processors, memory and pauses |
| GUIDE-002, UX-002 | Machine types, disks and zones for operators. GUIDE-002 says how to stop a cluster safely on instance storage (REQ-009 AC10). UX-002 checks how a machine whose instance storage was lost rejoins as a new member |
| ARCH-001 | Names the four things of PRD-001's Later direction as a check for every design review |
| REQ-021 | AC10 and AC11 measured; an edit is proposed if the numbers differ |
| TST-014 | Runs on the cloud reference cluster |
| PLAN-001 | Where cloud runs fit in the delivery order |

**Entry stage:** product, under PIPE-001, because the change adds acceptance criteria to REQ-021 and a direction to PRD-001.

**What does not apply:** no code changes in this CR's product stage. UX-002 gets no new operator command at product: zones are labelled as failure domains, which UX-002 already has. Machine types, disks and zones go into GUIDE-002 at pre-development. The database service itself is out of scope: this CR records it so that designs keep it open.

## Decisions

Made by smari on 2026-12-22, in conversation: "I accept all five recs, go ahead".

| Question | Decision |
|---|---|
| Provider and machine type | AWS `i4i.4xlarge` first (proposed); other providers once the targets hold |
| "Top tier for the hardware" | AC5 and AC6 per virtual processor against the compared systems on the same machines; AC2's 2 ms inside the receiving node, in one zone |
| Zones | Targets in one zone. Over three zones, a zone lost loses no acknowledged write, and searches meet a looser target, set once measured |
| Disks | Targets on local NVMe. Network disks supported, with a loading target set once measured; GUIDE-002 warns about stopping every machine at once |
| The database service | A later direction in PRD-001, with the four things designs keep open |

**At the product stage:** REQ-021 gains AC8 to AC12 and the terms of the cloud reference cluster. REQ-009 gains AC10: on instance storage, durability rests on the replicas. PRD-001 gains the service builder as a later user, principle 6 and the section Later direction.

Made by smari on 2026-12-22, in conversation, at the start of pre-development: "I accept".

| Question | Decision |
|---|---|
| Leases on virtual machines | Safe by default: `artemis.replication.lease-reads` at `auto` uses the read index on a virtual machine. An operator who knows the clocks keep counting across a pause sets `on`. A signal from the hypervisor (`vmclock`) is kept for later |
| The network across zones | 2.0 ms at p99 in ARCH-001's budget for AC10 (proposed) |
| Measuring on AWS | Pre-development designs from published figures, and keeps the numbers proposed. TST-014 measures them once smari gives access |
| A third review round at pre-development, 2026-12-23 | Allowed: "run another review round", limited to the fixes of round 2 |
| TST-014, 2026-12-23 | In the backlog: "You can put TST 14 in the backlog for now. It requires some setup". Its cloud runs, P-12 to P-16, wait for the AWS setup and have no date. PLAN-001's milestone E asks for every case of TST-014, so it changes when the backlog is taken up |

## Design (pre-development)

Research at the start of the stage changed one assumption. A lease is safe only if the leader's clocks count the time its machine was paused. Whether a virtual machine's clocks do is unsettled: kernel and QEMU developers still debate it, and nothing definite was found for AWS Nitro. Third-party tests put a round trip between AWS zones at about 0.5 to 1.6 ms.

The read index then needs to be cheap. The leader now searches while it confirms with a majority, and answers once both are done (DES-007). Within one zone the round trip is shorter than the search, so AC8's 2 ms holds without a lease.

| Item | Outcome |
|---|---|
| ADR-023 | Amended: leases only where clocks can be trusted; the read index alongside the search, in rounds started at once; the serving lease follows the same rule; the options weighed |
| DES-007 | The setting and how a node tells a virtual machine; the read index alongside the search, in rounds started at once, with one round trip at most; bounded searches ask the leader when the node has no lease |
| ARCH-001 | Budgets of the cloud reference cluster, one zone and three; PRD-001's four things as a check for every design review |
| DES-010 | A search message between zones: 2.0 ms at p99 (proposed) |
| DES-001 | `artemis.replication.*` belongs to `replication`, so the new setting is not refused as unknown |
| DES-002 | Bounded searches and hedges prefer the node's own failure domain |
| DES-005 | Syncs on network disks, measured by TST-014 |
| UX-002 | The setting `artemis.replication.lease-reads` and its error; `lease_reads` for each node in `GetClusterStatus`; a start with an empty data directory rejoins under the node's id, with no command (DES-009) |
| GUIDE-002 | A new task, Run on cloud virtual machines: instance storage, a disk that comes back empty, no safe full stop on instance storage, losing a zone, zones, network disks, clients, clocks and leases |
| TST-007 | U-28, U-29, U-30, P-6 |
| TST-009 | U-22: serving without read leases |
| TST-001 | U-12: the new setting's error |
| TST-002 | U-31 |
| TST-010 | P-5 |
| TST-014 | P-12 to P-16, run on AWS once smari gives access |
| ADR-007, DES-009 | Amended: a node without read leases confirms its copy of the cluster records for each request, in shared rounds, so a paused node cannot serve from an old copy |
| DES-008 | Checked, unchanged: failure domains already hold one replica in each zone, and leaders spread evenly over the nodes |
| ADR-001, ADR-020, DES-011, ADR-019 | Checked, unchanged: the virtual machine of Java runs the same on cloud machines; the cache does not change; metering for each customer is a later design, which PRD-001's check keeps open |
| PLAN-001 | Checked, unchanged: milestone E already asks for every case of TST-014, which now holds the cloud runs |
| REQ-021 | Unchanged: AC10 and AC11 stay proposed until TST-014 measures them |

## Dependencies

CR-005 merged on 2026-12-22 (pull request #5), and this branch was rebased on `master` after it, keeping both CRs' links. Nothing else waits.

## Implementation plan

No code in this CR: it changes requirements and designs only. The behaviours it designs are built by the steps of PLAN-001, each in its own CR, against these designs:

| Behaviour | Design | PLAN-001 step |
|---|---|---|
| The setting, leases only where clocks can be trusted, the read index alongside the search | ADR-023, DES-007 | 8, Replication |
| Serving without read leases | ADR-007, DES-009 | 9, Cluster records |
| Replicas by failure domain | DES-002 | 12, Queries |
| The setting's check and `lease_reads` in status | DES-001, UX-002 | 13, Client API and the node |
| The cloud runs P-12 to P-16 | TST-014 | 14, The whole cluster and the benchmarks |

After this stage merges, the CR is checked by the validator and moves to done, as a CR with no code does.

## Open questions

smari answered the five questions of intake (Decisions), and the three of pre-development the same day. Still for smari:

- (smari, backlog) An AWS account and the setup for TST-014 P-12 to P-16. They wait in the backlog (Decisions).
- (smari) The numbers marked proposed: the machine type, AC10's 4 ms, AC11's half rate, the cloud budgets of ARCH-001 and DES-010, about 3 ms for the records confirmation across zones, 2 rounds and 2 questions in flight, and 100 ms for a round. TST-014 measures them.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | I1-1: DES-007 and DES-009, with TST-007 and TST-009, hold the leases and clocks that pause on a virtual machine | change-requests.md step 4; ADR-023 | blocking | Fixed, verified in round 2: added to the links and the planned table |
| 1 | intake | requirement-fit | I1-2: REQ-010, REQ-012, REQ-013, REQ-023 and REQ-025 not assessed | change-requests.md step 4 | blocking | Fixed, verified in round 2: each checked, with a line on why; zones stay under REQ-011 AC10, not REQ-025 |
| 1 | intake | requirement-fit | I1-3: DES-005, ADR-020, DES-011 and ADR-019 missing | REQ-009; DES-005 | advisory | Fixed: in the planned table |
| 1 | intake | requirement-fit | I1-4: local NVMe of a cloud machine is instance storage | REQ-009; REQ-011 | advisory | Fixed: question 4 and the REQ-009 and REQ-011 rows |
| 1 | intake | requirement-fit | I1-5: question 2 tied AC2 to the client's zone; the count of virtual processors changed a term; question 3 did not say what its p99 measures | REQ-021 AC2, AC5 | advisory | Fixed: AC2 inside the receiving node; virtual processors for the cloud criteria only; question 3 measured as AC2 |
| 1 | intake | requirement-fit | I1-6: no line on UX-002 | AGENTS.md Stages | advisory | Fixed: no new operator command, since zones are failure domains |
| 1 | intake | requirement-fit | I1-7: the write target and the loss of a zone carried no number or "(proposed)" | AGENTS.md Ask, don't guess | advisory | Fixed |
| 2 | intake | requirement-fit | I2-1 to I2-3: CR-005 conflicts in more files than REQ-021; the `i4i.4xlarge` has half the reference node's cores; the hop between zones had no source | AGENTS.md; REQ-021 | advisory | Fixed. Round 2 verified I1-1 to I1-7 and passed with no blocking findings, so the CR moves to product |
| 1 | product | requirement-fit | P1-1: on instance storage REQ-009 AC1 and AC2 no longer hold for a lost host, and no requirement said so | REQ-009 AC1, AC2; PRD-001 principle 2 | blocking | Fixed, verified in round 2: REQ-009 AC10 states the limit; durability rests on the replicas; stopping every machine loses the data |
| 1 | product | requirement-fit | P1-2: losing a zone was promised only in a term, with no criterion | REQ-011 AC3; authoring.md | blocking | Fixed, verified in round 2: REQ-021 AC12 |
| 1 | product | requirement-fit | P1-3: AC10 and AC11 had no number or unit | authoring.md | advisory | Fixed: 4 ms at p99, and half the rate of AC9 for the whole cluster (proposed); pre-development measures and proposes an edit |
| 1 | product | requirement-fit | P1-4: the GUIDE-002 warning and the rejoin flow were not carried to later work | AGENTS.md Stages | advisory | Fixed: in the planned table |
| 1 | product | requirement-fit | P1-5: a paragraph of 4 sentences and a sentence of 26 words in REQ-021 | STD-001 | advisory | Fixed |
| 1 | product | requirement-fit | P1-6: the machine figures had no source in REQ-021 | lenses.md | advisory | Fixed |
| 1 | product | requirement-fit | P1-7: no lens applies PRD-001's review rule | lenses.md | advisory | Fixed: ARCH-001 names the check at pre-development, in the planned table |
| 2 | product | requirement-fit | P2-1 to P2-4: AC10 left out AC9; the loss of more than one machine; REQ-011 not linked from REQ-021; PRD-001's row said AC8 to AC11 | REQ-009 AC9; PRD-001 principle 2 | advisory | Fixed: AC10 names AC9 and the loss of more than one machine; principle 2 points to it; the link and the row. Round 2 verified P1-1 to P1-7 and passed with no blocking findings: REQ-021, REQ-009 and PRD-001 are proposed |
| 1 | pre-development | all four, reviewer A: ADR-023, DES-007, ARCH-001, DES-010, DES-002, DES-005 | PDA1-1: the confirming heartbeat was not said to start at once, so a read could wait for the 200 ms timer, and an in-flight round could not confirm it | Raft read index; REQ-021 AC8 | blocking | Fixed, verified in round 2: a round starts at once; a sent round does not count; rounds overlap, one round trip at most; the Reads row matches |
| 1 | pre-development | reviewer A | PDA1-2: the serving lease of ADR-007 fails the same way on a paused machine, so a node could serve from old cluster records | PRD-001 principle 3; REQ-016 AC8; ADR-007 | blocking | Fixed, verified in round 2: a node without read leases confirms its copy for each request, in shared rounds, and checks again after applying (ADR-007, DES-009, TST-009 U-22) |
| 1 | pre-development | reviewer A | PDA1-3 to PDA1-6: the order of waiting for C; a new leader's rule differed between ADR-023 and DES-007; no timeout for the confirmation; one hop with two values; the vendor list, containers and other systems | DES-007; ADR-023 | advisory | Fixed |
| 1 | pre-development | all four, reviewer B: UX-002, GUIDE-002, test specs, the CR | PDB1-1: GUIDE-002 did not say how to stop a whole cluster on instance storage, nor the risk of a zone lost under a one-zone cluster | REQ-009 AC10 | blocking | Fixed, verified in round 2: no full stop is safe on instance storage in v1; reboot one at a time; network disks for a cluster that must survive a full stop; the one-zone risk |
| 1 | pre-development | reviewer B | PDB1-2: the CR claimed UX-002 described the rejoin of an empty node, and it did not | AGENTS.md Stages | blocking | Fixed, verified in round 2: UX-002's start-up row for an empty data directory |
| 1 | pre-development | reviewer B | PDB1-3: "Replace a failing disk" did not fit a disk that came back empty | DES-009; GUIDE-002 | blocking | Fixed, verified in round 2: a procedure of its own, built on DES-009's lost data directory; configuration and certificates on the root volume; a stable address |
| 1 | pre-development | reviewer B | PDB1-4 to PDB1-7: the setting's error; no simulated case for a lost disk and zone; the plan named no PLAN-001 steps; U-31's criterion | DES-001; AGENTS.md | advisory | Fixed: UX-002 and TST-001 U-12; TST-007 U-30; the plan names steps 8, 9, 12, 13 and 14. U-31 stays under REQ-013 AC3, since it routes bounded searches |
| 2 | pre-development | reviewer A | PDA2-1: in DES-009 a periodic question already sent, or an older proof, could confirm a later request | DES-007; ADR-007; REQ-016 AC8 | blocking | Fixed, verified in round 3: only a question sent after the request counts; the proof is a round sent after the question arrived, or the records leader's own lease; TST-009 U-22 |
| 2 | pre-development | reviewer A | PDA2-2: DES-009 step 5 did not keep the exceptions for status, removal and the recovery secret, and gave no answer for an unreachable leader | REQ-012 AC12; REQ-016 AC8 | blocking | Fixed, verified in round 3: the exceptions kept; `UNAVAILABLE` at the deadline; U-22 |
| 2 | pre-development | reviewer A | PDA2-3 to PDA2-6: the checks again, denials and audit events; an old sentence in DES-007; no bound on rounds in flight; two hops for the records confirmation | REQ-020; DES-007; ARCH-001 | advisory | Fixed: credential, name to id, right to serve and permission, with the usual denials and events, and the lease renewed; the sentence points to Leader lease; at most 2 rounds for each shard (proposed), matched by number; about 3 ms across zones, beside the search |
| 2 | pre-development | reviewer B | PDB2-1: `artemis.replication.*` had no module in DES-001, so the setting would be refused as unknown | DES-001 Settings; AGENTS.md | blocking | Fixed, verified in round 3: a row in DES-001's settings table; DES-001 linked |
| 2 | pre-development | reviewer B | PDB2-2 to PDB2-5: the vendor list was not printed; the rejoin rests on DES-009's proposed answer; U-30's last outcome could not fail; chrony without a source | DES-007; DES-009; lenses.md | advisory | Fixed: the node logs the list and the guide says to check it; an open question below; U-30 checks that no replica claims data it lacks; chrony as an example |
| 3 | pre-development | all four, one reviewer: the round 2 fixes | PD3-1: verified PDA2-1, PDA2-2 and PDB2-1 | DES-009; DES-001 | none | No finding |
| 3 | pre-development | reliability, security, requirement-fit | PD3-2 to PD3-6: the records leader's lease and `lease-reads`; when a round ends, and two round trips at most; a flood of bad credentials and no cap on questions; one audit event at answer time; U-30's cite | ADR-023; REQ-016 AC8; REQ-020 | advisory | Fixed: the records leader follows `lease-reads`; a round ends at a majority, a higher term or 100 ms (proposed); budgets assume one search at a time, P-13 measures AC5's concurrency; bad credentials refused with no question, at most 2 questions in flight (proposed); events written once; U-30 cites DES-007 and REQ-011 AC5. Round 3 passed with no blocking findings |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| product | REQ-021, REQ-009, PRD-001 | smari | 2026-12-22 | in conversation: "I approve the product stage", answering the request that named these three, with the numbers marked proposed left open; round 2 passed with no blocking findings |
| pre-development | ARCH-001, ADR-007, ADR-023, DES-001, DES-002, DES-005, DES-007, DES-009, DES-010, UX-002, GUIDE-002, TST-001, TST-002, TST-007, TST-009, TST-010, TST-014, with the numbers marked proposed left open | smari | 2026-12-23 | in conversation: "I approve of those 17 items", answering the request that named them; round 3 passed with no blocking findings |
| after merge | DES-009, with its rejoin decided | smari | 2026-12-23 | in conversation: "I approve des 9" |

## Hand-off

**2026-12-23, closed: the stage passed.** Round 3, which smari allowed, passed with no blocking findings. Its advisory findings are fixed, and not reviewed. Every item the stage changed is now `proposed`, for smari's approval.

The earlier hand-off below is kept as the record.

**2026-12-23, to smari, after pre-development round 2.** Round 2 verified PDA1-1, PDA1-2 and PDB1-1 to PDB1-3, and raised three blocking findings, PDA2-1, PDA2-2 and PDB2-1. Each is fixed, but no reviewer has seen the fixes, so the stage stops here as AGENTS.md requires.

- **What was tried:** two rounds with two reviewers each, all four lenses. Round 1 found 6 blocking findings; round 2 verified them and found 3.
- **What is open:** the three fixes, not reviewed. They touch DES-009 (Serving lease, step 2 and step 5), DES-001 (Settings) and TST-009 U-22.
- **Branch:** `cr-006-cloud-vms-and-database-as-a-service-pre-development`; nothing is pushed.
- **Needed from smari:** a third round limited to these fixes, or approval of the stage as it stands.

## Outcome

**Pre-development,** approved by smari on 2026-12-23 and merged as pull request #8. The product stage merged as pull request #6.

- Changed and approved: REQ-021, REQ-009, PRD-001; ARCH-001, ADR-007, ADR-023, DES-001, DES-002, DES-005, DES-007, DES-009, DES-010, UX-002, GUIDE-002, TST-001, TST-002, TST-007, TST-009, TST-010, TST-014.
- No code. PLAN-001 steps 8, 9, 12, 13 and 14 build these behaviours.
- In the backlog: TST-014 P-12 to P-16, waiting for the AWS setup.

**After the merge, 2026-12-23.** smari answered DES-009's open question: a member that lost its data directory rejoins on its own, with no operator action, as UX-002 and GUIDE-002 already say. smari approved DES-009 with that change the same day. The validator passes, and the CR is done. No CRs raised.
