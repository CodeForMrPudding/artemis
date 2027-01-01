---
id: TST-013
type: test-spec
title: Record format and codec — test specification
status: approved
owner: smari
created: 2026-12-18
links:
  plans: [PLAN-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-005, REQ-009, REQ-019, REQ-022]
  designs: [DES-013]
  ux: []
  changes: [CR-002, CR-004, CR-007, CR-013, CR-014]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/RecordViewTest.java, storage/src/test/java/io/artemis/storage/PayloadTest.java, storage/src/test/java/io/artemis/storage/VectorRecordTest.java, storage/src/test/java/io/artemis/storage/RecordCodecBenchmark.java, storage/src/test/resources/io/artemis/storage/records/, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java]
---

## Scope

The binary format of DES-013 and its codec: `RecordCodec`, `RecordView`, and the changes to `VectorRecord` and the new `Payload`. The format is a protected area (AGENTS.md), so every rule of its layout has a case.

Today's `RecordCodecTest` is disabled until the codec is built (CR-002 Impact assessment); the change that builds it implements these cases. The flows of UX-001 that store and read records are in TST-014.

## Coverage

| Acceptance criterion | Cases |
|---|---|
| REQ-001 AC4 | U-3, U-12 |
| REQ-002 AC1 | U-1, F-1 |
| REQ-002 AC2 | F-2 |
| REQ-002 AC4 | U-2, F-3 |
| REQ-002 AC6 | U-6, U-12 |
| REQ-002 AC7 | U-4, U-12, F-3 |
| REQ-003 AC1 | U-1, F-1 |
| REQ-005 AC4 | U-9 |
| REQ-009 AC3 | U-12, U-13, I-3 |
| REQ-019 AC2 | U-8, I-1 |
| REQ-022 AC1 | U-1, U-5, F-1, F-3 |

## Unit

| Case | Component | Checks | Expected |
|---|---|---|---|
| U-1 | `encodePut`, `encodeDelete`, `encodeEvent`, `open`, `toRecord` | Random records from a fixed seed. Each size at its smallest valid value, the next one up, and its limit, with 0 where it is allowed; components −0.0, the smallest float32 above 0, and the largest float32; payload absent and payload empty | Decoding gives every bit back. A delete holds only its key; an event has its time as `order` and its content as payload. An empty payload stays different from no payload. Encoding the same record twice gives the same bytes |
| U-2 | `Key`, `VectorRecord` | Keys of 0, 1, 1,024 and 1,025 bytes | 1 and 1,024 are accepted. The others throw `IllegalArgumentException` with the length and the limit, as STD-003 rule 3 says |
| U-3 | `VectorRecord`, `check` | Dimensions 0, 1, 4,096 and 4,097 | 1 and 4,096 are accepted; the others are refused with the range |
| U-4 | `VectorRecord` | 64 and 65 fields; names of 128 and 129 bytes; values of 1,024 and 1,025 bytes | The first of each pair is accepted; the second is refused with a message such as `metadata has 65 fields, max is 64` |
| U-4a | `VectorRecord` constructors | The shorter constructors of today, and one with a payload | Both work; the payload is an `Optional<Payload>`, empty for the shorter ones |
| U-5 | `Payload` | 1,048,576 and 1,048,577 bytes | The first is accepted, the second refused with the limit |
| U-6 | `VectorRecord` | NaN, +∞ and −∞ as the first, a middle and the last component, and two of them in one vector | Refused, naming the position of the first one |
| U-7 | `VectorRecord`, `check` | A name or value with half of a surrogate pair; bytes with overlong forms, CESU-8 forms, 0xC0 and 0xFF | Refused like another bad value |
| U-8 | `sizeOf` | Each kind, with sizes that make each filler 0 to 7 bytes; the largest entry | `sizeOf` equals the formula of DES-013 and the bytes written. The largest is 1,140,000 |
| U-9 | `encodePut` | Magnitude of random vectors, of vectors of zeros, and of vectors with components near the largest float32 | Equal to the squares added in float64 in order from component 0. Exactly 0 for zeros; never infinite |
| U-10 | `encodePut` | The same metadata given in different orders | The bytes are equal, with names sorted as unsigned bytes |
| U-11 | All | One file of expected bytes for each kind, kept in the repository | `encode` writes exactly these bytes, and `open` reads them back (ADR-004) |
| U-12 | `check` | One entry for each rule of Layout, for each of the three kinds: kind, each flag bit, each size past its limit, a size that must be 0, `fieldCount` or `metadataSize` that does not match, names unsorted or repeated, filler not zero, a component not finite, a wrong magnitude, text that is not UTF-8 | Each throws `CorruptRecordException` naming the rule and the offset |
| U-13 | `check`, `open` | Every single bit of an entry of each kind flipped; every shorter length; one to eight extra bytes | `check` fails, or the result is another valid entry. Extra bytes are refused, because the size must equal the bytes given. No read goes past the memory given |
| U-14 | `open` against `check` | Entries that break only the rules that `open` does not check | `open` accepts them and `check` refuses them, as the table of DES-013 says |
| U-15 | `RecordView.metadataValue` | A field that exists, one that does not, a name that is the start of another; metadata damaged after `open` | The value, nothing, nothing; `CorruptRecordException` |
| U-16 | `RecordView.toRecord` | Change the memory after `toRecord`; damage it before | The record does not change; `CorruptRecordException` |
| U-17 | `encodePut` | A target too small by one byte; targets at each multiple of 8; reading at addresses that are not | `IllegalArgumentException` for the first; the others work |
| U-18 | `RecordView` | Eight threads read one view at once | All read the same values |

## Functional

| Case | Acceptance criterion | Steps | Expected |
|---|---|---|---|
| F-1 | REQ-002 AC1; REQ-003 AC1; REQ-022 AC1 | Put records with metadata and payloads through `ShardStore.apply`, then read each with `get` (DES-005) | Key, vector bits, metadata and payload are the same |
| F-2 | REQ-002 AC2 | Through `ShardStore`, put a record with fields `a` and `b`, then a record under the same key with field `c` only | The read gives `c` only, and the second vector |
| F-3 | REQ-002 AC4, AC7; REQ-022 AC1 | Create records past each limit through the value types | Each message names the field, the size and the limit (STD-003 rule 3) |

## Integration

| Case | Components or systems | Checks | Expected |
|---|---|---|---|
| I-1 | Codec on x86 and ARM, on the Java virtual machine | The files of U-11, and U-1 and U-9 from the same seed | The same bytes, sizes and magnitudes everywhere |
| I-2 | Codec and `ShardStore.check` (DES-005) | An entry from another node with the wrong dimension, or a kind that does not fit the shard | Refused; nothing enters the log |
| I-3 | Codec and a block of DES-005 | A block whose checksum is right but whose entry breaks a rule | `CorruptRecordException`, which storage treats as damage |

## Security

The codec reads bytes from disk and from other nodes. It holds client data, but checks no access itself; `api` does that first.

| Case | Threat or control | Checks | Expected |
|---|---|---|---|
| S-1 | Client data in errors | Entries with marker bytes in key, metadata and payload, broken in each way of U-12 | No message contains a marker; messages name field, size and offset |
| S-2 | Sizes from untrusted bytes | Every size field at its largest value, and sizes whose sum passes 2³² | Refused before any part is read; no overflow |
| S-3 | Allocation from unchecked sizes | U-13 and S-2 while counting allocated bytes | Nothing is allocated from a size before it is checked |

## Performance

Budgets of DES-013 (proposed), for 768 dimensions, a key of 20 bytes and 100 bytes of metadata.

| Case | Budget | Load | Expected |
|---|---|---|---|
| P-1 | `encodePut` 2 µs at p95 | One thread, 1 million records, Java virtual machine | Within the budget |
| P-2 | `check` 2 µs at p95 | The same | Within the budget |
| P-3 | `open` 100 ns at p95 | The same | Within the budget |
| P-4 | 0 bytes on the heap for `open` and `check`; for `encodePut`, 0 without metadata and at most 4 times its size with it | The same, counting allocated bytes | Within the budget |

## Use cases

Not applicable: the codec has no flow of its own. TST-014 covers the put and get flows of UX-001 from end to end.

## Test data and environments

- Random records from fixed seeds, and the files of expected bytes of U-11 under the test resources of `storage`.
- An x86 and an ARM machine for I-1.
- No real data and no secrets.
