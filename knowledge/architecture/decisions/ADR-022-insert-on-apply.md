---
id: ADR-022
type: decision
title: Insert new records into the graph right after apply and scan the small rest
status: approved
owner: smari
created: 2026-12-21
decided: 2026-12-22
links:
  test_specs: [TST-004]
  requirements: [REQ-004, REQ-011, REQ-013, REQ-015, REQ-021]
  decisions: [ADR-005, ADR-009, ADR-017, ADR-021, ADR-023, ADR-012]
  designs: [ARCH-001, DES-004, DES-005, DES-007, DES-011, DES-002, DES-010]
  standards: []
  plans: [PLAN-001]
  changes: [CR-004]
---

## Context

A strong search must see every acknowledged write (REQ-013 AC2). REQ-021 AC7 holds the search p99 within 4 ms while data loads at half the rate of AC6.

ADR-017 builds graphs in the background and scans up to 200,000 rows without a graph exactly. DES-004 puts that at 25 ms at p95, six times the new target.

## Decision

The shard's leader inserts each applied put into the live graph (ADR-021) on its index threads, in the order of apply. A write never waits for its insert, and the few rows not yet inserted are scanned on codes.

- **Codes at apply.** Every replica computes a row's code when it applies the put. That takes about 1 µs (estimate), so the rows not yet in the graph can be scanned on codes.
- **The tail** is every row from the watermark on. On the leader, the watermark is the lowest row whose insert has not finished. On a follower, it is the first row that no applied link batch covers.
- **A search** scans the tail on codes, then scores the best on full vectors, like a walk. A row found both ways counts once (DES-004).
- **The leader's tail stays under 4,096 rows (proposed).** At the limit, new writes wait before they enter the log, until the tail is below it. Writes never fail for this reason, and the wait counts against their deadline.
- **A leader with a long tail,** after a restart or a split, hands over to a whole replica with a short tail when one exists (DES-007). Otherwise its strong searches stay correct but slower until it catches up.
- **Threads.** The index threads are the cores less two (proposed); searches have their own threads (ARCH-001).
- **Followers** never slow writes. Batches every 1,000 rows keep their tail near the leader's. A follower whose tail passes 4,096 rows reports it, and `query` hedges to it last (DES-002).
- The length of the tail is a metric (REQ-015 AC1).

This replaces ADR-017 once smari approves it.

## Options considered

- **Insert right after apply, with a small tail** — chosen. A search scans at most a few thousand codes, and writes stay off the critical path of building.
- **Insert before the acknowledgement** — no tail at all. Rejected: every write would wait for a walk of about 0.5 ms (estimate), and followers would too.
- **Background build with a large tail (ADR-017)** — writes never wait. Rejected: a tail of 200,000 rows costs 25 ms.

## Consequences

- Loading is as fast as the leaders can build graphs. AC6 therefore measures building, and PLAN-001 measures it first.
- Scanning 4,096 codes takes about 0.2 ms on one thread at 40 ns each (estimate), inside the budget of ARCH-001.
- Compaction never waits for building, so ADR-017's limits of 200,000 and 400,000 rows go away.
- A burst of writes larger than the build rate waits at the leader instead of growing the tail.

## Open questions

- (smari) Confirm the tail limit of 4,096 rows and the index threads at the cores less two (proposed).
