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
stage: intake
handoff:
links:
  requirements: [REQ-009, REQ-011, REQ-014, REQ-015, REQ-016, REQ-017, REQ-019, REQ-021, REQ-024]
  decisions: [ADR-001, ADR-007, ADR-023]
  designs: [ARCH-001, PRD-001, DES-008, DES-010]
  ux: [UX-002]
  test_specs: [TST-014]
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
- the machines may sit in different zones of a data centre, a network hop of about a millisecond;
- other tenants share the host, and the provider may pause a machine to move it.

**Product stage, changed here:**

| Item | What changes |
|---|---|
| REQ-021 | New criteria for a cloud reference cluster: the same comparison with the compared systems, run by us on the same virtual machines. Terms for the provider, machine type, zones and disks (Open questions 1 to 4) |
| PRD-001 | The database service as a later direction: who would build it, and what designs made now must keep open (question 5) |
| REQ-024 | Checked: multi-tenancy is already a later requirement. A database service may need it, or a cluster for each customer instead (question 5) |
| REQ-011 | Checked: failure domains (AC10) can be zones. Whether a cloud cluster must survive the loss of a zone (question 3) |
| REQ-009 | Checked: durability holds on network disks, since a write is acknowledged only once synced; what changes is the speed |
| REQ-014, REQ-015, REQ-016, REQ-017, REQ-019 | Checked, likely unchanged now. They are what a database service builds on: automation through the administration API, metering, identities, rights and limits for each customer (question 5) |

**Planned for pre-development,** once the targets are set:

| Item | What it may reopen |
|---|---|
| ARCH-001, DES-010 | The budget of 0.4 ms for the network at p99 assumes one data centre. A hop between zones costs more, so leaders and searches may need to stay in the client's zone |
| DES-008 | Placement across zones, and leaders near the clients |
| ADR-023, ADR-007 | Leases on virtual machines, whose clocks can pause when the provider moves them |
| ADR-001 | The virtual machine of Java on shared hosts: processors, memory and pauses |
| GUIDE-002, UX-002 | Machine types, disks and zones for operators |
| TST-014 | Runs on the cloud reference cluster |
| PLAN-001 | Where cloud runs fit in the delivery order |

**Entry stage:** product, under PIPE-001, because the change adds acceptance criteria to REQ-021 and a direction to PRD-001.

**What does not apply:** no code changes in this CR's product stage. The database service itself is out of scope: this CR records it so that designs keep it open.

## Dependencies

None to branch: this CR branches from `master`. CR-005, not yet merged, adds a back-link to REQ-021 on a line this CR also changes, so whichever merges second is rebased on `master`.

## Implementation plan

Filled in at pre-development.

## Open questions

Each has a recommendation, for smari to accept or change.

1. (smari) **Provider and machine type.** Recommended: one provider first, with a machine close to today's reference node: AWS `i4i.4xlarge` (proposed). It has 16 virtual processors, which are 8 cores with 2 threads each, 128 GiB and one local NVMe disk of 3,750 GB (AWS documentation, checked 2026-12-22). Other providers follow once it is met.
2. (smari) **What "top tier for the hardware" means.** Recommended: the same promise as AC5 and AC6, more searches and faster loading per processor than each compared system, all run by us on the same virtual machines. "Per processor" there counts virtual processors, as the provider sells them. Plus AC2's p99 of 2 ms inside the server, when client and replicas share a zone.
3. (smari) **Zones.** Recommended: the targets hold with all three machines in one zone. With the three spread over three zones, a cluster survives the loss of a zone, and searches meet a looser target at p99 (proposed), set at pre-development once measured.
4. (smari) **Disks.** Recommended: the targets hold on local NVMe. Network disks, such as AWS EBS, are supported and durable, with a lower write target, named in the report.
5. (smari) **The database service, later.** Recommended: PRD-001 names it as a later direction, with no criteria yet. Designs made now keep four things open:
   - each customer's data could be told apart in every name, limit and metric;
   - everything an operator does could be done by a program, through the administration API;
   - use could be measured for each customer, for billing;
   - a cluster for each customer, or one shared by many (REQ-024), would both still be possible.

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
