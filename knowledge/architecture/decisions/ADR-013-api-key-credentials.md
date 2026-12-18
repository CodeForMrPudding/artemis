---
id: ADR-013
type: decision
title: Authenticate clients with API keys
status: approved
owner: smari
created: 2026-12-16
decided: 2026-12-18
links:
  ux: [UX-002]
  requirements: [REQ-016, REQ-017, REQ-018, REQ-020]
  decisions: [ADR-007, ADR-010]
  designs: [ARCH-001, DES-001, DES-009, DES-012]
  standards: []
  plans: []
  changes: [CR-002]
---

## Context

Every client request needs a valid credential (REQ-016 AC1). REQ-016 AC3 to AC5, AC7 and AC9 assume that a credential carries a secret, and leave the mechanism to this decision.

## Decision

A client proves its identity with an API key sent in the `authorization` metadata of each gRPC request. smari chose this on 2026-12-16.

- **Form:** `artemis_<credential id>_<secret>`. The id is 16 random characters from `a` to `z` and `2` to `7` (proposed). The secret is 32 random bytes from the JDK's secure generator in base64url. The key is split at its first two underscores, because a secret may contain more. The id lets a failed attempt be audited without its secret (REQ-020). A presented id that breaks the id format is recorded as `unknown`.
- **Storage:** the cluster records keep a random salt and the SHA-256 hash of salt and secret. Comparison takes the same time whether or not it matches.
- **Operator-chosen secrets** (first admin and recovery, REQ-016 AC5, AC7) are sent as they are. They carry no id, so they are compared with the few credentials made that way. The cluster still gives such a credential an id, for listing and revoking it.
- **Length:** a key longer than 256 bytes (proposed) is refused before it is hashed.
- **Every request is checked** against the node's own copy of the cluster records, so a revoked key fails within 10 s (ADR-007).

## Options considered

- **API keys** — chosen. They match the approved requirements, and clients need no extra setup.
- **Client certificates** — no secret is sent. Rejected because operators would run certificate issue and renewal for every client, and five criteria of REQ-016 would change.
- **Signed tokens from an identity provider** — short-lived. Rejected because it needs an external service, which REQ-016 puts out of scope.

## Consequences

- A fast hash is safe only because generated secrets have 256 random bits. An operator-chosen secret can be weak, so GUIDE-002 tells operators to generate it randomly and to revoke it after setup (UX-002 flow O0). A slow hash was rejected because every request checks its key.
- A key works for whoever holds it. In development mode (REQ-018 AC1) it crosses the network unencrypted.
- Changing a key means creating a second credential, moving clients to it and revoking the first.

## Open questions

- (smari) Confirm the format of the credential id and the 256-byte limit (proposed).
