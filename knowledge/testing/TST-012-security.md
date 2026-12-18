---
id: TST-012
type: test-spec
title: Credentials, permissions and certificates — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-012, REQ-014, REQ-016, REQ-017, REQ-018, REQ-020]
  designs: [DES-012]
  ux: [UX-001, UX-002]
  changes: [CR-002]
  tests: []
---

## Scope

The `security` module of DES-012: API keys, secrets an operator chooses, permissions, lookup through the copy of the records, certificates and TLS, and secrets in memory. Security is a protected area (AGENTS.md); every control has a positive and a negative case.

Storing credentials is in TST-009; the order of checks and limited mode in TST-001.

Values that the design marks (proposed) stay proposed here, and change with it.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-012 AC12 | U-6 |
| REQ-014 AC6 | U-7 |
| REQ-016 AC1 | U-1, U-2 |
| REQ-016 AC2 | U-9, F-1 |
| REQ-016 AC3 | S-1, U-15 |
| REQ-016 AC4 | U-3, U-4, S-2 |
| REQ-016 AC5 | U-5, UC-1 |
| REQ-016 AC7 | U-5, U-6, UC-2 |
| REQ-016 AC8 | U-9 |
| REQ-016 AC9 | U-6, UC-2 |
| REQ-017 AC1 | U-7 |
| REQ-017 AC2 | F-1 |
| REQ-017 AC3 | U-7 |
| REQ-017 AC5 | U-7 |
| REQ-017 AC6 | U-7 |
| REQ-017 AC7 | F-1 |
| REQ-017 AC9 | U-7 |
| REQ-017 AC10 | U-7 |
| REQ-017 AC11 | U-7 |
| REQ-017 AC12 | U-7 |
| REQ-018 AC1 | U-14; plaintext and development mode in TST-001 U-16 and F-2 |
| REQ-018 AC3 | U-10, U-14, I-2, S-4 |
| REQ-018 AC4 | U-12, U-12a, F-2 |
| REQ-018 AC5 | U-11 |
| REQ-018 AC6 | U-10 |
| REQ-020 AC2 | S-1 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `ApiKeys.parse` | A valid key; a wrong secret; an id of the wrong form; a missing prefix; a value of 256 and 257 bytes; underscores in the secret; a secret that is not base64url or not 32 bytes | The id and secret; `Unauthenticated` with the reason, and the audit identity of UX-002, `unknown` for an unreadable id; over 256 bytes refused first; a value without the prefix treated as an operator-chosen secret |
| U-2 | `ApiKeys.newSecret` | Many new secrets | 32 random bytes each, in base64url without padding; no two equal |
| U-3 | `ApiKeys.hash` | Known secrets and salts | SHA-256 over the 16-byte salt and the secret, as ADR-013 says; the stored record holds salt and hash only |
| U-4 | `ApiKeys.matches`, timing | Classes: right secret, wrong secret, malformed secret, unknown id, and a value without the prefix | The right result for each; 100,000 comparisons of each class, interleaved in random order on one idle core; the medians differ by less than 1% (smari, 2026-12-18) between every pair of classes |
| U-5 | Secrets an operator chooses | For both `initial-admin-secret` and `recovery-admin-secret`: settings of 31, 32, 256 and 257 bytes; with a space, a newline, a control character, DEL, non-ASCII bytes, the prefix `artemis_`; and 32 bytes starting with `ARTEMIS_` | 32, 256 and the `ARTEMIS_` value accepted, since only `artemis_` is refused; the others stop start-up with "Invalid secret", which states the rule and never the value |
| U-6 | Comparing operator secrets | 0, 1 and 10 such credentials, the match first, last or absent, with a hook that counts comparisons; an 11th recovery; the recovery secret without a majority, used, and revoked | Every credential compared each time, as the hook shows, and the time the same as U-4 measures; the 11th refused with "Recovery refused"; without a majority the secret allows status and removal only, with "Recovery waiting" logged; a used one logs "Recovery secret already used" and is refused |
| U-7 | `Permissions.check` | Every operation of UX-001 and UX-002 against every kind of caller: none, read, write, admin on the collection or another, cluster admin; collections created later | The order of DES-012: `PERMISSION_DENIED` naming `cluster_admin` before any name for class A; `COLLECTION_NOT_FOUND` without permission and `PERMISSION_DENIED` naming the one needed for class B; class C allowed. The inclusions of the table, also for later collections |
| U-8 | The table in code | The table of operations in `Permissions` against the table of DES-001 and UX-001 and UX-002 | Equal |
| U-9 | Lookup | On a simulated clock: without a lease; in limited mode; a lease 8.9 s and 9 s old; a credential revoked and a permission changed, checked 9.9 s and 10 s later on every node | `UNAVAILABLE` without a lease and at 9 s, except limited mode; served at 8.9 s; at 10 s the change works on every node |
| U-10 | Certificate checks at start | Files that cannot be read; a key not in PKCS#8; a certificate of another authority, expired, not yet valid, without `urn:artemis:node:<id>`, naming another node id; a key that does not match | Each stops start-up with its message of UX-002: "Certificate unreadable at start" for unreadable files and a key not in PKCS#8; "Certificate of another authority"; "Certificate expired at start"; "Certificate not yet valid"; "Certificate names no node" for a missing node name; "Node id does not match" for another node id; "Key does not match" |
| U-11 | Missing files | Each of the three settings missing, outside development mode and in it | "Certificate setting missing", except the one case of DES-001 |
| U-12 | Reload | A file replaced, noticed within 10 s; a file copied slowly; a handshake during the change; an authority file that drops a valid authority | Used once the same in two reads 1 s apart; no handshake mixes old and new; "Certificate reloaded"; the dropped authority is used and warned with "Authority dropped" |
| U-12a | Reload that fails | Each check of U-10 failing at reload; the same failure at 59 and 60 minutes; another failure | The current set stays; "Certificate reload failed" at once, again only after an hour, and at once for a different failure |
| U-13 | Expiry | A certificate 31, 30 and 1 days before its end, and after it | "Certificate expires soon" once a day from 30 days; after the end, "Certificate expired" each minute, readiness 503, and the metric shows when it ended |
| U-14 | `TlsContexts` | Client port and node port; TLS 1.2 on each; the node port without a client certificate | TLS 1.3 only; mutual on the node port; always the current certificate; the others refused |
| U-15 | Secrets in memory | Secrets passed through `security`; `toString` and exception messages of every type that holds a secret, key, hash or salt | Each byte array is zero after use; `toString` shows only kind and length; no exception message holds the value |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-016 AC2; REQ-017 AC2, AC7 | Revoke a credential, change a permission and drop a collection during load on three nodes | Refused or changed on every node within 10 s; the new collection of the same name has no old permission |
| F-2 | REQ-018 AC4 | Replace the certificate files on each node in turn during load | No request fails |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | `security`, `api` and `metadata` | Every operation with each kind of credential through the order of checks | The results of U-7, with audit events of DES-009 |
| I-2 | `security` and `transport` | Node certificates refused at the handshake | As TST-010 U-1 |

## Security

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | No secret leaks | Search logs, metrics, events, errors and the answers of `ListCredentials` of a full test run for every secret, hash, salt and private key used | None found |
| S-2 | Copies in memory | A heap dump after a collection | No copy of a secret that `security` keeps |
| S-3 | Guessing | Many failed logins with operator-chosen secrets | Each audited as REQ-020 AC4 says; not slowed down (DES-012 Open questions) |
| S-4 | A stolen node certificate | A certificate of a removed node; a new authority | Refused once removed; all connections close with the new authority |

## Performance

Budgets of DES-012 (proposed), at p95.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | Parsing, looking up and checking an API key 5 µs; deciding a permission 1 µs | Requests from all threads | Within the budgets |
| P-2 | Comparing an operator-chosen secret with 10 such credentials in 20 µs | Repeated logins | Within the budget |
| P-3 | A TLS handshake on the client port in 2 ms of one core | New connections | Within the budget |

## Use cases

| Case | Use case | Steps | Expected |
|---|---|---|---|
| UC-1 | UX-002 O0 First credential | Start a new cluster with `artemis.security.initial-admin-secret` | The first cluster admin works with that secret |
| UC-2 | UX-002 O15 Recover a lost cluster admin | With a majority, then without one | A new cluster admin, audited; without a majority, the secret allows status and removal only |

## Test data and environments

- Test authorities and certificates made for each run: valid, expired, of another authority, without the node name, with a key that does not match.
- Test secrets made for each run; never real ones.
- Three nodes in one test process for F- cases.
