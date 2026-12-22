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
stage: pre-development
handoff:
links:
  requirements: [REQ-009, REQ-011, REQ-014, REQ-015, REQ-016, REQ-017, REQ-019, REQ-021, REQ-024, REQ-010, REQ-012, REQ-013, REQ-023, REQ-025]
  decisions: [ADR-001, ADR-007, ADR-023, ADR-019, ADR-020]
  designs: [ARCH-001, PRD-001, DES-008, DES-010, DES-005, DES-007, DES-009, DES-011]
  ux: [UX-002]
  test_specs: [TST-014, TST-007, TST-009]
  guides: [GUIDE-002]
  standards: []
  plans: [PLAN-001]
  pipelines: []
  changes: [CR-004]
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

## Dependencies

None to branch: this CR branches from `master`. CR-005, not yet merged, changes several of the files this CR adds back-links to: REQ-009, REQ-014, REQ-021, UX-002, GUIDE-002, PLAN-001, DES-007 and CR-004. Their `changes:` lines will conflict, so whichever CR merges second is rebased on `master` and keeps both links.

## Implementation plan

Filled in at pre-development.

## Open questions

Each has a recommendation, for smari to accept or change.

1. (smari) **Provider and machine type.** Recommended: one provider first, with a machine that has the memory of today's reference node and half its cores: AWS `i4i.4xlarge` (proposed). It has 16 virtual processors, which are 8 cores with 2 threads each, 128 GiB and one local NVMe disk of 3,750 GB (AWS documentation, checked 2026-12-22). Other providers follow once it is met.
2. (smari) **What "top tier for the hardware" means.** Recommended: the same promise as AC5 and AC6, more searches and faster loading per processor than each compared system, all run by us on the same virtual machines. "Per processor" there counts virtual processors, as the provider sells them. Plus AC2's p99 of 2 ms, measured as now inside the node that receives the search, with all three machines in one zone. The count of virtual processors, and these criteria, apply to the cloud reference cluster only; the reference cluster keeps its terms.
3. (smari) **Zones.** Recommended: the targets hold with all three machines in one zone. With the three spread over three zones, one replica in each, a cluster loses no acknowledged write when a zone is lost, and serves again after failover, as REQ-011 AC3 promises for one node. Searches then meet a looser target at p99, inside the receiving node as AC2 measures it, because its shard leaders may sit in other zones. The number is set at pre-development once measured (proposed).
4. (smari) **Disks.** Recommended: the targets hold on local NVMe. Network disks, such as AWS EBS, are supported and durable, with a lower write target, set once measured (proposed) and named in the report.
   - A local NVMe disk of a cloud machine is instance storage. Its data is lost when the machine is stopped or its host fails, though not on a restart. Three replicas on three machines, in distinct failure domains, keep every acknowledged write through the loss of one (REQ-011 AC3); the lost replica is copied again (AC9).
   - Stopping every machine of a cluster at once would lose its data. GUIDE-002 must say so, and how to stop a cluster safely.
5. (smari) **The database service, later.** Recommended: PRD-001 names it as a later direction, with no criteria yet. Designs made now keep four things open:
   - each customer's data could be told apart in every name, limit and metric;
   - everything an operator does could be done by a program, through the administration API;
   - use could be measured for each customer, for billing;
   - a cluster for each customer, or one shared by many (REQ-024), would both still be possible.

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

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|
| product | REQ-021, REQ-009, PRD-001 | smari | 2026-12-22 | in conversation: "I approve the product stage", answering the request that named these three, with the numbers marked proposed left open; round 2 passed with no blocking findings |

## Hand-off

## Outcome
