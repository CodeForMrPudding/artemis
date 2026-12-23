---
id: REQ-017
type: requirement
title: Authorization
status: approved
owner: smari
created: 2026-12-15
priority: must
milestone: v1
links:
  decisions: [ADR-007, ADR-013, ADR-018]
  requirements: [REQ-001, REQ-014, REQ-016, REQ-020, REQ-024]
  designs: [ARCH-001, DES-001, DES-002, DES-009, DES-012, PRD-001]
  ux: [UX-001, UX-002]
  test_specs: [TST-001, TST-002, TST-009, TST-012, TST-014]
  guides: [GUIDE-001, GUIDE-002]
  standards: []
  plans: []
  pipelines: []
  changes: [CR-002, CR-006]
  code: []
  tests: []
acceptance:
  - AC1: Permissions are read, write or admin on one collection, and cluster admin; a caller who holds some permission on a collection but not the one a request needs is rejected with permission-denied, which names the missing permission, and nothing is executed
  - AC2: A permission change takes effect within 10 s (proposed) on every node that serves requests (REQ-016 AC8)
  - AC3: 'A collection is visible to every caller who holds any permission on it: listing returns exactly the visible collections, and the caller can describe each one and see which permissions they hold on it'
  - AC4: Permission denials are audited as REQ-020 AC1 defines, including requests answered with collection-not-found because the caller holds no permission (AC5)
  - AC5: 'A request acting on a collection on which the caller holds no permission gets the same collection-not-found response as one naming a collection that does not exist: the same code, message and fields, decided before anything else in the request is checked against the collection'
  - AC6: Cluster admin includes read, write and admin on every collection, including collections created later
  - AC7: Dropping a collection removes every permission granted on it; a new collection with the same name starts with none on every node from the moment it exists, without the delay AC2 allows
  - AC8: Revoking a credential or a permission is refused, changing nothing, when it would leave the cluster with no credential holding cluster admin, also when several such requests arrive at the same time
  - AC9: Admin on a collection includes read and write on it (proposed)
  - AC10: An operation that needs cluster admin and does not act on an existing collection, such as creating a collection or a credential, is rejected with permission-denied for every caller without cluster admin, before any name in the request is looked up
  - AC11: Every caller can read their own permissions, including whether they hold cluster admin
  - AC12: A caller with admin on a collection can list which credentials hold a permission on it (proposed)
---

## Why

Different applications and people sharing a cluster need different access, and administration must be restricted (spec.md section 6.12).

## What

Each authenticated identity holds permissions per collection, or cluster admin, checked on every request. UX-001 and UX-002 name the permission each operation needs. Callers with partial or complete access see what they can do; callers with none cannot tell a collection exists.

## Out of scope

- Record-level permissions.
- Tenant isolation: REQ-024.
- Hiding a collection's existence through response time (see Open questions).

## Open questions

- (smari) Confirm the 10 s limit for permission changes (AC2, proposed; the same as the limit already decided for revoked credentials, REQ-016 AC2), that admin on a collection includes read and write (AC9, proposed) and that collection admins can list who holds permissions on it (AC12, proposed).
- (smari) Not-found responses are identical in content (AC5), but a careful caller might still tell the two cases apart by response time. Is that acceptable in v1 (proposed)?
