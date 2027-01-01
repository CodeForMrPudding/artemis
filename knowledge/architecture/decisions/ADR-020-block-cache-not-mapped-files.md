---
id: ADR-020
type: decision
title: Read files into a block cache instead of mapping them
status: approved
owner: smari
created: 2026-12-17
decided: 2026-12-22
links:
  ux: [UX-002]
  requirements: [REQ-009, REQ-015, REQ-021, REQ-023]
  decisions: [ADR-001, ADR-003, ADR-004, ADR-009, ADR-021]
  designs: [ARCH-001, DES-003, DES-005]
  standards: []
  plans: []
  changes: [CR-002, CR-003, CR-004, CR-005, CR-006, CR-013]
---

## Context

Damaged data on one shard must never stop the node or reach a client (REQ-009 AC3, AC8). Earlier drafts of ADR-003 and ADR-004 mapped segment files into memory and promised that a failed read becomes an error for that shard.

A native image cannot keep that promise. When the disk fails to deliver a mapped page, the operating system sends the signal `SIGBUS`. The runtime of a native image answers it by ending the process (GraalVM 25.0.4 source, `PosixSubstrateSegfaultHandler.java`, checked on 2026-12-17). The Java virtual machine throws an error instead. The native image was the delivery form when this was decided; since CR-004 it is the virtual machine (ADR-001), and the second gap below still rules out mapping.

Mapping has a second gap. The operating system may drop a page and read it again later, and Artemis does not notice. Damage that appears in between would pass unchecked.

## Decision

Artemis reads files with ordinary read calls into a block cache of its own, and maps no file. smari chose this on 2026-12-17.

- The cache is one area of off-heap memory for the whole node, divided into blocks of 64 KiB (proposed). Its size is part of `artemis.storage.memory-mib` (UX-002).
- Every block is checked against its checksum each time it comes from the disk.
- A read that fails twice is an `IOException` for the caller, and damage for that one shard. DES-005 says which failures are not damage.
- The cache counts hits and misses, which gives the cache hit rate of REQ-015 AC1.
- **What a search uses stays in memory instead (CR-004).** The codes, links and full vectors of each shard's live graph (ADR-021) are read once, with the same checks, into memory of their own. Searches never hold or release blocks for them. Records, payloads, metadata and the rest still go through the block cache.

DES-005 gives the details.

## Options considered

- **Block cache** — chosen. Errors stay within one shard, every byte from disk is checked, and memory use has a known limit.
- **Mapped files** — no cache to write, and a little less work for each access. Rejected because one bad sector would stop the whole node.
- **Mapped files with a signal handler of our own** — keeps mapping. Rejected because a native image has no supported way to continue after the signal.
- **Load whole segments into memory** — simplest and fastest. Rejected because a node could then hold no more data than memory. CR-004 keeps only what search needs in memory, and falls back to the cache when it does not fit (ADR-021).

## Consequences

- A search pays nothing for the cache while its shard's vectors fit in memory (ADR-021). Otherwise each full vector it scores first finds its block in the cache and holds it, at some tens of nanoseconds each.
- The operating system may keep a second copy of a block in its own cache. It gives that memory back when programs need it.
- Operators get one more setting, the memory for storage.
- A miss reads 64 KiB, also for one vector of 3 KiB. Searches of a shard whose full vectors stay on disk are therefore slower (ADR-021).
- Deleting a file frees its disk space as soon as its last reader is done. ADR-004 no longer depends on the garbage collector for that.
- Encryption at rest (REQ-023) can decrypt each block as it enters the cache.

## Open questions

- (smari) Confirm blocks of 64 KiB (proposed). The size is part of the file format. Smaller blocks read less for one vector, and larger ones waste less space at their end.
