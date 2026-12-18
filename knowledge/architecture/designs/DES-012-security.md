---
id: DES-012
type: design
title: Credentials, permissions and certificates
status: draft
owner: smari
created: 2026-12-17
links:
  ux: [UX-001, UX-002]
  requirements: [REQ-014, REQ-016, REQ-017, REQ-018, REQ-020]
  decisions: [ADR-002, ADR-010, ADR-011, ADR-013]
  designs: [ARCH-001, DES-001, DES-007, DES-009, DES-010]
  standards: [STD-003]
  plans: []
  test_specs: []
  changes: [CR-002]
  code: []
  tests: []
---

## Purpose

The `security` module holds the rules for credentials, permissions and certificates. It has no state of its own: credentials live in the cluster records (DES-009), certificates in files the operator supplies. Other modules call it to check a key, decide a permission, or build a TLS context.

| Criteria | Part of this design |
|---|---|
| REQ-016 AC1, AC3, AC4 | API keys |
| REQ-016 AC5, AC7, AC9 | Secrets an operator chooses |
| REQ-016 AC2, AC8 | Lookup (the 10 s come from the lease of DES-009) |
| REQ-017 AC1, AC3, AC5, AC6, AC9 to AC12 | Permissions |
| REQ-018 AC1, AC3 to AC6 | Certificates and TLS |

## Design

### Parts

| Part | Job |
|---|---|
| `ApiKeys` | Parses an API key, makes new secrets, hashes and compares them |
| `Permissions` | Decides whether a caller may do an operation, and which error it gets |
| `Certificates` | Loads, checks and reloads the node's certificate, key and authorities |
| `TlsContexts` | Builds the TLS settings for the client port and the node port |
| `CredentialLookup` | Declared here, implemented by `metadata` (ARCH-001): find a credential by id, and list those whose secret an operator chose |

`security` uses no other module (ARCH-001). It uses the cryptography of the JDK only (ADR-002).

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `ApiKeys.parse` | The `authorization` value of a request | Credential id and secret, or "operator-chosen secret" | `Unauthenticated` with the reason, for the audit event |
| `ApiKeys.newSecret` | — | 32 random bytes and their text form | — |
| `ApiKeys.hash` | Secret, salt | 32-byte hash | — |
| `ApiKeys.matches` | Secret, salt, hash | Yes or no, in the same time either way | — |
| `Permissions.check` | Identity, operation, collection id or none | Allowed, or the error of UX-001 | — |
| `Certificates.current` | — | The node's certificate, key, authorities and node id | — |
| `TlsContexts.client`, `TlsContexts.node` | — | TLS settings for each port, always from the current certificate | — |

The errors are expected outcomes, so they are checked exceptions, as in DES-007.

### API keys

ADR-013 decides the form: `artemis_<credential id>_<secret>`.

| Step | Rule |
|---|---|
| Length | A value over 256 bytes is refused before anything else (ADR-013) |
| Split | At the first two underscores. The prefix must be `artemis` |
| Credential id | 16 characters from `a` to `z` and `2` to `7` (ADR-013). Another form means "id not readable"; the audit event names `unknown` (UX-002) |
| Secret | base64url without padding, decoded to 32 bytes. Another form fails like a wrong secret |
| A value without the prefix | Treated as an operator-chosen secret (below) |

**Hash.** SHA-256 over the 16-byte salt and the secret (ADR-013). The hash and salt are stored in the records; the secret never is (REQ-016 AC4).

**Comparing.** `MessageDigest.isEqual` compares in a time that does not depend on where the bytes differ. A credential id that does not exist is compared with a fixed dummy hash. A wrong id and a wrong secret therefore take the same time. Neither the id nor the reason reaches the client, who gets `UNAUTHENTICATED` either way (UX-001).

**New secrets** come from the JDK's `SecureRandom`, on the node that builds the command to create the credential (DES-009). The secret is in the answer once, and nowhere else.

### Secrets an operator chooses

The first credential and recovery use a secret from a setting (REQ-016 AC5, AC7; UX-002 flows O0, O15).

- The setting is checked at start-up: 32 to 256 bytes, or start-up stops with the message "Invalid secret" of UX-002, which never shows the value.
- The node keeps only its salt and hash in memory, and sends these, never the secret (DES-009).
- A request that presents such a secret is compared with every credential of that kind in the copy. There are at most a few: the first one and recovered ones that were not revoked. Each comparison takes the same time.
- Without a majority, the recovery secret of this node allows status and node removal (REQ-016 AC9). It is compared with the hash of the setting.

### Permissions

The identity of a request is its credential with the permissions from the copy (DES-009), or the recovery secret. `Permissions.check` decides in this order, which UX-001 fixes:

1. **Operations that need cluster admin and act on no collection:** `PERMISSION_DENIED` naming `cluster_admin`, before any name is looked up (REQ-017 AC10).
2. **Operations on one collection:** a caller with no permission on it gets `COLLECTION_NOT_FOUND`, exactly as for a collection that does not exist (REQ-017 AC5). A caller with some permission but not the one needed gets `PERMISSION_DENIED` naming it (REQ-017 AC1).
3. **Operations on no collection that every credential may call** (`ListCollections`, `GetMyPermissions`): allowed.

| Permission held | Includes |
|---|---|
| Cluster admin | Every permission on every collection, also later ones (REQ-017 AC6) |
| `admin` on a collection | `read` and `write` on it (REQ-017 AC9), `ListPermissions` on it (REQ-017 AC12), and granting or revoking permissions on it (REQ-014 AC6) |
| `write` | Put and delete |
| `read` | Get, search, describe |

The table of operations and the permission each needs is the one of UX-001 and UX-002; `Permissions` holds it as code, one entry for each operation, and a test compares the two.

### Lookup

`api` looks up the credential in the node's own copy of the records through `CredentialLookup` (DES-009). Without a lease, the lookup is not done and the request gets `UNAVAILABLE` (REQ-016 AC8). The lease is at most 9 s old, so a revoked credential or a changed permission works nowhere after 10 s (REQ-016 AC2, REQ-017 AC2).

A dropped collection takes its permissions with it, and a new one has another id (DES-009), so no old permission applies to it (REQ-017 AC7).

### Certificates and TLS

| File (UX-002) | Content |
|---|---|
| `artemis.tls.certificate` | The node's certificate, followed by the certificates between it and the authority |
| `artemis.tls.private-key` | Its private key, PKCS#8 |
| `artemis.tls.ca` | One or more authorities of the cluster |

**Checks at start and at each reload:**

- The files can be read and parsed, and the key belongs to the certificate.
- The certificate is valid now and is signed by one of the authorities.
- It names the node in a Subject Alternative Name `urn:artemis:node:<node id>` (DES-010), and that id equals `artemis.cluster.node-id`. Otherwise start-up stops with the message "Node id does not match" of UX-002 (REQ-018 AC6).
- For clients, the certificate also needs the DNS names or addresses that clients use, as usual for TLS. GUIDE-002 says how to make such a certificate.

A missing file stops start-up with the message "Certificate setting missing", except in development mode (REQ-018 AC5).

**Reload** (REQ-018 AC4): the node reads the files again every 10 s (proposed) and when they change. A set that passes the checks is used for new connections, and the message "Certificate reloaded" is logged. A set that fails is logged with "Certificate reload failed", and the current one stays. DES-010 says what happens to connections between nodes. Client connections keep their certificate until they close.

**Expiry:** the node logs a warning each day from 30 days before its certificate ends (proposed), and the metric of DES-011 shows the days left.

| Port | TLS |
|---|---|
| Client | TLS 1.3, the node's certificate; clients need no certificate (ADR-010). In development mode, plaintext is accepted too, and start-up logs the message "Plaintext enabled" (REQ-018 AC1, AC2) |
| Node | TLS 1.3, mutual, as DES-010 says (REQ-018 AC3) |

Only the cipher suites of TLS 1.3 that the JDK enables by default are used.

### Secrets in memory

- A secret read from a setting or a request is kept as bytes, not as a `String`. Its array is filled with zeros after use. Java may still have made copies, so this limits but does not end its life in memory.
- `toString` of every type that holds a secret, key or hash shows only its kind and length (REQ-016 AC3).
- Logs, metrics, audit events and errors never contain a secret, a hash, a salt or a private key (REQ-016 AC3, REQ-020 AC2).

## Constraints

- ADR-002 (cryptography of the JDK only), ADR-011, ADR-013.
- UX-001 and UX-002 for permissions, settings and messages.
- STD-003 for code.

## Security

This design is the security of Artemis; its own risks are these:

- **Fast hash:** SHA-256 is safe for generated secrets with 256 random bits. An operator-chosen secret can be weak, so GUIDE-002 tells operators to generate it randomly and to revoke its credential after setup (ADR-013).
- **Timing:** comparisons take the same time, and a missing id is compared too.
- **Who can hold cluster admin:** anyone who can change a node's configuration and restart it, through the recovery secret (REQ-016 AC7). UX-002 tells operators to protect those files.
- **A stolen node certificate** gives a node's full power (ARCH-001). The remedy is removal and a new authority.

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| Wrong, unknown or malformed key | Audit event of a failed login (DES-009) | `UNAUTHENTICATED` |
| No lease | No lookup | `UNAVAILABLE` (UX-001) |
| Certificate files invalid at start | Start-up stops with the message of UX-002 | The operator sees it in the log |
| Certificate files invalid at reload | The current certificate stays; logged | Nothing |
| `SecureRandom` blocks at start | The JDK's default source does not block on Linux | Nothing |

## Performance

| What | Budget at p95 (all proposed) |
|---|---|
| Parsing, looking up and checking an API key | 5 µs |
| Deciding a permission | 1 µs |
| Comparing an operator-chosen secret, with up to 10 such credentials | 20 µs |
| A TLS handshake on the client port | 2 ms of one core |

## Testing

| What | Criteria | How |
|---|---|---|
| Keys | REQ-016 AC1, AC4 | Valid, wrong secret, wrong id, malformed, over 256 bytes, underscores in the secret: each gives the expected result and audit identity |
| Timing | REQ-016 AC4 | Many comparisons of right and wrong secrets and ids: no difference beyond noise |
| No secret leaks | REQ-016 AC3; REQ-020 AC2 | Search logs, metrics, events, errors and heap dumps of a test run for every secret used |
| Permissions | REQ-017 AC1, AC3, AC5, AC6, AC9 to AC12; REQ-014 AC6 | Every operation of UX-001 and UX-002 against every kind of caller; the table in code against the table in UX |
| Revocation | REQ-016 AC2; REQ-017 AC2, AC7 | Revoke, change and drop during load: refused everywhere within 10 s |
| First credential and recovery | REQ-016 AC5, AC7, AC9 | Flows O0 and O15 of UX-002, with and without a majority |
| Certificates | REQ-018 AC1, AC3 to AC6 | Missing, expired, wrong authority, wrong node id, key that does not match, replaced while running, development mode |

## Open questions

- (smari) Confirm the numbers (proposed): files read every 10 s, a warning from 30 days before expiry, and the budgets.
