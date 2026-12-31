---
id: DES-013
type: design
title: Record format and codec
status: approved
owner: smari
created: 2026-12-17
links:
  ux: [UX-001]
  requirements: [REQ-001, REQ-002, REQ-003, REQ-005, REQ-009, REQ-019, REQ-021, REQ-022]
  decisions: [ADR-003, ADR-004, ADR-008, ADR-011, ADR-014, ADR-018]
  designs: [ARCH-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-009, DES-010]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-013]
  changes: [CR-002, CR-004, CR-005, CR-007, CR-013]
  code: [storage/src/main/java/io/artemis/storage/RecordCodec.java, storage/src/main/java/io/artemis/storage/RecordView.java, storage/src/main/java/io/artemis/storage/Payload.java, storage/src/main/java/io/artemis/storage/VectorRecord.java, storage/src/main/java/io/artemis/storage/Utf8.java, storage/src/main/java/io/artemis/storage/Key.java, storage/src/main/java/io/artemis/storage/Vector.java]
  tests: [storage/src/test/java/io/artemis/storage/RecordCodecTest.java, storage/src/test/java/io/artemis/storage/RecordViewTest.java, storage/src/test/java/io/artemis/storage/PayloadTest.java, storage/src/test/java/io/artemis/storage/VectorRecordTest.java, storage/src/test/java/io/artemis/storage/RecordCodecBenchmark.java, storage/src/test/resources/io/artemis/storage/records/, storage/src/test/java/io/artemis/storage/ShardStoreTest.java, storage/src/test/java/io/artemis/storage/SegmentTest.java]
---

## Purpose

One binary format holds a record wherever Artemis stores or sends it: in log entries, in memory, in segments and between nodes. The codec writes and reads that format in memory outside the Java heap.

| Criteria | Part of this design |
|---|---|
| REQ-002 AC1, AC2; REQ-003 AC1; REQ-022 AC1 | Format, "What comes back" |
| REQ-002 AC4, AC6, AC7; REQ-022 AC1 | Limits |
| REQ-001 AC4 | `dimension` under Layout |
| REQ-005 AC4 | `magnitude` under Layout |
| REQ-009 AC3 | `open` and `check` under Java interface |
| REQ-019 AC2 | Size of a record |

smari asked on 2026-10-28 for a codec that is fast, works outside the heap and uses the byte order of the processor. ADR-004 settled the byte order as little-endian.

## Design

### Three kinds of entry

| Kind | Holds | Used by |
|---|---|---|
| 1 `put` | A whole record | Collections |
| 2 `delete` | A key, and nothing else | Collections |
| 3 `event` | The id of an audit event as the key, and its content as the payload | The audit shard (ADR-018) |

All three have the same layout, so the log and the storage engine treat them alike. DES-009 defines the content of an event.

### Layout

An entry is a header of 32 bytes and five parts in this order. All numbers are little-endian. Whole numbers have no sign.

| Offset | Bytes | Field | Allowed values |
|---|---|---|---|
| 0 | 1 | `kind` | 1, 2 or 3 |
| 1 | 1 | `flags` | Bit 0 is set when there is a payload, also an empty one. All other bits are 0, and bit 0 is 0 for a `delete` |
| 2 | 2 | `keySize` | 1 to 1,024 |
| 4 | 2 | `dimension` | 1 to 4,096 for a `put`, 0 for the other kinds |
| 6 | 2 | `fieldCount` | 0 to 64 for a `put`, 0 for the other kinds |
| 8 | 4 | `metadataSize` | 0 to 73,984; 0 for the other kinds |
| 12 | 4 | `payloadSize` | 0 to 1,048,576; 0 for a `delete`, and when flag bit 0 is not set |
| 16 | 8 | `order` | Hash of the key (ADR-008), or the time of an event in milliseconds since 1970 in UTC |
| 24 | 8 | `magnitude` | Float64, see below; 0 for the other kinds |
| 32 | 4 × `dimension` | Vector | Float32 components, all finite |
| | 0 or 4 | Filler | Zeros, up to a multiple of 8 |
| | `keySize` | Key | Any bytes |
| | `metadataSize` | Metadata | See below |
| | `payloadSize` | Payload | Any bytes |
| | 0 to 7 | Filler | Zeros, up to a multiple of 8 |

**The header and the parts after the vector** are called the rest of the record. A segment stores the vectors apart from the rest (ADR-003). Because both end at a multiple of 8, the parts fit together again without any change.

**`order`** decides where an entry lies in a segment. Entries are sorted by `order`, then by key as unsigned bytes. The node of the shard's leader computes the hash itself when it builds the entry, and never takes it from another node (DES-006). From there it travels with the entry.

**`magnitude`** is the square root of the sum of all squared components. The codec adds the squares in float64, one after the other from component 0, so every node gets the same bits. Float64 can hold the sum for every float32 vector, so it never overflows. A cosine search divides by it (ADR-014), and 0 means that the vector is all zeros (REQ-005 AC4).

**Metadata** is a list of fields, sorted by name as unsigned bytes. No name appears twice. Equal metadata therefore always has equal bytes.

| Bytes | Field | Allowed values |
|---|---|---|
| 2 | `nameSize` | 0 to 128 |
| 2 | `valueSize` | 0 to 1,024 |
| `nameSize` | Name | UTF-8 |
| `valueSize` | Value | UTF-8 |

**The format has no version number of its own.** The file or message that contains an entry has one (ARCH-001), and it also fixes this format. There is no checksum either. Log entries and file blocks carry one (DES-005), and messages between nodes are protected by TLS (ADR-011).

### Size of a record

The size follows from the header alone:

`size = 32 + up8(4 × dimension) + up8(keySize + metadataSize + payloadSize)`

Here `up8` rounds up to the next multiple of 8. The largest entry has 1,140,000 bytes. **This size is what a storage quota in bytes counts** (REQ-019 AC2). It is the same on every replica, and independent of segments, graphs and free space.

### What comes back

Decoding gives exactly what was encoded:

- Every float32 keeps its bits, also −0.0 and very small numbers.
- Keys and payloads are copied as they are. An empty payload stays different from no payload.
- Names and values of metadata keep their UTF-8 bytes. Artemis does not normalise text.

### Java interface

`RecordCodec` and `RecordView` are in `io.artemis.storage`. They replace the two methods of today's `RecordCodec`, which use `byte[]`.

| Operation | Input | Result | Errors |
|---|---|---|---|
| `RecordCodec.sizeOf` | `VectorRecord` | Size in bytes | — |
| `RecordCodec.encodePut` | `VectorRecord`, hash, target memory, offset | Number of bytes written | `IllegalArgumentException` when the target is too small |
| `RecordCodec.encodeDelete` | `Key`, hash, target memory, offset | as above | as above |
| `RecordCodec.encodeEvent` | Event id, time, content, target memory, offset | as above | as above |
| `RecordCodec.check` | Memory, offset, number of bytes | Nothing; every rule of this design holds | `CorruptRecordException` |
| `RecordCodec.open` | Memory, offset, number of bytes | `RecordView` | `CorruptRecordException` |
| `RecordView` accessors | — | Each header field, and each part as a slice of the same memory | — |
| `RecordView.metadataValue` | Field name as UTF-8 bytes | Its value as a slice, or nothing | `CorruptRecordException` |
| `RecordView.toRecord` | — | `VectorRecord` with its own copies | `CorruptRecordException` |

- The caller owns the memory. `open`, `check` and the accessors of `RecordView` create no objects that reach the heap.
- `encodePut` creates none either for the vector, the key and the payload. Sorting the metadata needs the names and values as UTF-8 bytes, and these are short-lived objects.
- The target may start at any multiple of 8. Reading works at any address.
- A `RecordView` is valid as long as its memory is. It has no lock and can be used by several threads. For a record in the block cache that is while its reader holds the block (DES-005), and for one in a shard's search data while the search holds the graph (DES-004). A view read after its arena is closed throws instead of returning bytes (ADR-004).

**`open` is quick and `check` is complete:**

| Operation | What it checks | Used for |
|---|---|---|
| `open` | Kind, flags, each size against its limit, and that the size of the entry equals the bytes given | Bytes whose checksum has just been verified |
| `check` | All of that. Also finite components, the magnitude, UTF-8, sorted and unique field names, and zeros in filler and unused fields. The fields must fill `metadataSize` exactly, and their number must be `fieldCount` | Entries from another node, before they enter the log |

**Changes to the value types:**

- `VectorRecord` gets a fourth part, `payload`, as an `Optional<Payload>`. The shorter constructors stay. `Payload` is a new immutable type like `Key`.
- `VectorRecord` checks the limits of REQ-002 AC7 when it is created, and `Payload` the limit of REQ-022 AC1. The messages follow STD-003 rule 3, for example `metadata has 70 fields, max is 64`.
- Text that cannot be written as UTF-8, such as half of a surrogate pair, is refused in the same way.

### Limits

The limits are those of the requirements, and each is checked twice. The value types check them for a client's request, and `check` does for entries from other nodes.

Whether a vector has the dimension of its collection (REQ-002 AC5) is not visible to the codec. `query` checks that for the client. `ShardStore.check` checks it again before the entry enters the log, and also that the kind fits the shard (DES-005).

## Constraints

- ADR-004: little-endian, outside the heap, and no allocation for vector, key and payload while encoding.
- ADR-008: the hash and the order on disk.
- STD-003 for code. Decoding errors are checked exceptions (rule 4).

## Security

- **Data:** keys, vectors, metadata and payloads are client data. Error messages name the field, its size and the offset. They never contain key bytes, metadata or payload.
- **Untrusted bytes:** every size is compared with its limit, and the sum with the bytes that are there, before any part is read. Sums use 64-bit numbers, so they cannot overflow. Nothing is allocated from a size that was not checked.
- **Hash:** a wrong one would give a key two records that live side by side. Therefore only the leader's node computes it. Followers take it from the log, as they take every entry.
- No access check or audit happens here. `api` does both before a record is encoded.

## Failure handling

| Failure | What the codec does | What the caller does |
|---|---|---|
| A rule is broken in bytes from another node | `CorruptRecordException` naming rule and offset | Refuses the entry; nothing enters the log |
| A rule is broken in bytes from disk whose checksum is right | The same | Treats it as damage (DES-005). Either memory failed or there is an error in Artemis |
| A value breaks a limit while a record is created | `IllegalArgumentException` with value and limit | `api` has checked before, so the client normally sees the error of UX-001 |

The codec keeps no state, so every call can be repeated.

## Performance

Budgets for a record of 768 dimensions, a key of 20 bytes and 100 bytes of metadata, 3,224 bytes in all (all proposed):

| Operation | Budget at p95 |
|---|---|
| `encodePut` | 2 µs, of which the magnitude takes about 0.6 µs (measured once on a development machine with a Java virtual machine, 2026-12-17) |
| `check` | 2 µs |
| `open` | 100 ns |
| Memory on the heap for `open` and `check` | 0 bytes |
| Memory on the heap for `encodePut` | 0 bytes without metadata; with it, at most 4 times its size |

At 5,000 puts per second (REQ-021 AC3), encoding and checking take 2% of one core.

## Testing

| What | Criteria | How |
|---|---|---|
| Any valid record comes back unchanged | REQ-002 AC1, AC2; REQ-003 AC1; REQ-022 AC1 | Random records from a seed, with each size at 0, 1 and its limit, and with −0.0 and the smallest and largest float32 |
| Limits | REQ-001 AC4; REQ-002 AC4, AC6, AC7; REQ-022 AC1 | One case at each limit and one just past it |
| The bytes are fixed | ADR-004 | Files with expected bytes in the repository, one for each kind, read and written on x86 and ARM |
| Changed bytes | REQ-009 AC3 | Every single bit flipped, and every shorter length. `check` fails or the result is another valid entry; it never reads outside the memory |
| Rules for each kind | REQ-002 AC7 | One refused entry for each rule under Layout, for all three kinds |
| Same size and magnitude everywhere | REQ-019 AC2; REQ-005 AC4 | Formula against the written bytes; magnitude on x86 and ARM, and 0 exactly for all-zero vectors |
| Memory on the heap, and the budgets | — | A benchmark that also counts allocated bytes |

## Open questions

- (smari) Confirm that a storage quota in bytes counts the encoded size. It includes vector, key, metadata, payload and the 32 bytes of the header. It does not count replicas or search graphs (proposed).
- (smari) Confirm the budgets (proposed).
