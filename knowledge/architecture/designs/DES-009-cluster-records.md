---
id: DES-009
type: design
title: Cluster records
status: approved
owner: smari
created: 2026-12-17
links:
  ux: [UX-001, UX-002]
  requirements: [REQ-001, REQ-009, REQ-011, REQ-012, REQ-014, REQ-015, REQ-016, REQ-017, REQ-018, REQ-019, REQ-020]
  decisions: [ADR-006, ADR-007, ADR-008, ADR-010, ADR-011, ADR-012, ADR-013, ADR-018, ADR-019]
  designs: [ARCH-001, DES-001, DES-005, DES-006, DES-007, DES-008, DES-010, DES-011, DES-012, DES-013]
  standards: [STD-003]
  plans: [PLAN-001]
  test_specs: [TST-009]
  changes: [CR-002, CR-004, CR-006]
  code: [tools/records-model/records_model.py]
  tests: []
---

## Purpose

The `metadata` module keeps the cluster's own records: members, collections, shards, credentials, permissions, limits and audit events. Every node has a full copy, and one Raft group decides every change. The module also gives each node the right to serve, forms a cluster, and repairs the records when nodes are lost.

| Criteria | Part of this design |
|---|---|
| REQ-001 AC1 to AC10; REQ-017 AC7 | Changes, Changes that every node must know |
| REQ-014 AC1 to AC3; REQ-018 AC5, AC7 | Start of a node |
| REQ-014 AC4, AC8, AC9 | What the records hold (the numbers come from DES-008) |
| REQ-016 AC1 to AC9 | Credentials |
| REQ-017 AC1 to AC12 | Credentials: permissions |
| REQ-012 AC9 to AC12, AC14, AC15 | Removing nodes without a majority |
| REQ-019 AC1 to AC4 | Allowances |
| REQ-020 AC1 to AC10 | Audit events |
| REQ-015 AC4, AC6 | Serving lease |

**Words used here:**

| Word | Meaning |
|---|---|
| Records group | The Raft group of the cluster records. It uses `replication` like a shard, with shard id 0 |
| Copy | What one node has applied of the records |
| Version | The position of the last applied entry |
| Records epoch | A number that rises with every removal made without a majority (ADR-007) |
| Member number | Given to a node when it joins, and never used again |
| Steady clock | A clock of the machine that is never set (`System.nanoTime`) |

## Design

### Parts

```mermaid
flowchart LR
    A[api, cluster] -- changes --> G[RecordsGroup]
    G --> R[replication]
    R -- applied entries --> C[RecordsCopy]
    L[ServingLease] --> G
    W[Allowances] --> G
    U[AuditLog] --> G
    U --> R
    B[ClusterStart] --> G
    X[api, query, replication, transport] -- lookups --> C
```

| Part | Job |
|---|---|
| `RecordsGroup` | Sends a change to the leader and waits for the result |
| `RecordsCopy` | The records in memory. Lookups never leave the node |
| `ServingLease` | Whether this node may serve now |
| `Allowances` | Hands out parts of limits on the leader, and keeps the node's own |
| `AuditLog` | Writes, copies and reads audit events |
| `ClusterStart` | Forms or joins a cluster, and asks the questions of a starting node |

### Operations

| Operation | Input | Result | Errors |
|---|---|---|---|
| `RecordsCopy.now` | — | An unchanging picture of the records with its version | — |
| `RecordsGroup.change` | Command, versions it was based on, audit event, deadline | Version after the change, and the command's result | `Conflict`, `Refused` with a reason, `NoMajority`, `TooManyWaitingEvents`, `OutcomeUnknown` |
| `RecordsGroup.changeEverywhere` | The same | The same, once every serving node knows the change | The same |
| `RecordsGroup.leading` | A listener | Called when this node starts and stops leading, with the term | — |
| `ServingLease.remaining` | — | Time that is left, or nothing | — |
| `CredentialLookup` | Credential id; or none | The stored record of that credential with its permissions; the credentials whose secret an operator chose; the used recovery secrets. `security` compares (DES-012) | — |
| `MemberLookup.member` | Node id, member number | Current, removed or unknown | — |
| `RightToServe.check` | Shard, epoch | See DES-007 | — |
| `StorageAllowance.request`, `returned` | See DES-007 | See DES-007 | — |
| `Allowances.take` | Credential | Allowed, or when to try again | `NoMajority` |
| `AuditLog.record` | Event of a denial or failed login | — | `IOException` |
| `AuditLog.read` | Time window, filters, limit, cursor | Events in order of time | `NoMajority`, `DeadlinePassed` |
| `RecordsRemoval.remove` | Nodes, confirmation | Shards at risk, or done. `cluster` calls it for `RemoveNode` (DES-008) | `Refused`, `NotAllAnswered` |

The names without `Exception` are expected outcomes, so they are checked exceptions, as in DES-007.

### What the records hold

| Record | Fields |
|---|---|
| Cluster | Random 128-bit cluster id, records epoch, configured replicas, next number for members, collections and shards (the counters that DES-006 and DES-008 use) |
| Member | Number, node id, address, failure domain, state (UX-002), highest start number |
| Collection | Id, name, dimension, metric, effort, index settings, secret for the key hash (ADR-008), storage quota |
| Shard | Id, collection id, range of the hash, epoch, replicas with number, member and role, next replica number, work in progress, and the time before which no split is tried (DES-006) |
| Damage report | Shard, replica number, loss number (DES-007) |
| Credential | Id, name, time of creation, salt, hash, whether an operator chose the secret, cluster admin, permissions by collection id |
| Used recovery secret | Salt and hash |
| Limit | Credential, requests per second, requests per day, daily allowance handed out today |
| Storage allowance | Collection, shard, what it was given |
| Waiting audit event | Event of a change, until the audit shard has it |

- Each record knows the version of its last change.
- Numbers and ids of members, collections, shards and replicas only rise. A member number below the next one that no member has belongs to a removed node.
- Commands, records and events are messages of Protocol Buffers, the library ADR-010 already brings. They are fields inside the log entries and the manifest, which have their own version and checksum (DES-005).
- The copy lives on the Java heap as objects that never change. A command builds new objects for what it touches and then replaces one reference. Readers need no lock.
- The records are the state that `storage` keeps in the manifest. Its limit is 64 MiB (DES-005). At 48 MiB (proposed), new collections and credentials are refused as `UNAVAILABLE`, and the node logs why. About 100,000 shards and 10,000 credentials fit (estimate).

### Changes

1. Any node accepts an administration request, checks its permission and builds a command. The command names each record it read, with its version.
2. The node sends it to the leader, which adds it to the log of the records group.
3. When the entry is applied, every copy checks it in the same way: all versions still match, and the rules of the command hold. Otherwise it changes nothing, and its result is `Conflict` or `Refused`.
4. The leader answers with the result. After `Conflict` the node reads again and repeats, until the deadline.

**Rules that are checked when applied,** so that two requests at the same time cannot pass together:

- A collection name and a credential name exist only once (REQ-001 AC2).
- At least one credential keeps cluster admin (REQ-017 AC8).
- The first credential is made only while there is none (REQ-016 AC5), and each recovery secret makes one credential (REQ-016 AC7).
- A storage allowance never brings a collection over its quota.
- A permission names a collection id that exists.
- A node id belongs to at most one member.

**Applying is deterministic.** A command carries every time, random number, hash and new id it needs. The leader fills in the time.

**A lost answer:** the node gets `OutcomeUnknown` when the leader fails before it answers, or the deadline passes. UX-001 and UX-002 say what the client sees.

### Changes that every node must know

Creating or dropping a collection, and creating a credential, succeed only when each serving node knows it (REQ-001 AC8). `changeEverywhere` waits after the commit:

- Each member confirms the position it has applied when it answers the leader's entries.
- The leader waits for each member until it has applied the change. It stops waiting when 10 s have passed since it last confirmed that member's lease. From then on that member serves nobody until it has caught up.
- A new leader does not know the leases of its predecessor. It counts 10 s for every member from its own election.

**Dropping a collection** removes its record, its shards, its permissions and its quota in one command. A new collection with the same name has a new id, so no old permission fits it (REQ-017 AC7).

**Deleting the data:** a node deletes a replica directory only when its copy was confirmed after it noticed, and one of these is true:

- The records say that the collection was dropped: its shard id was given out before, and the shard is gone.
- The records list the shard with a higher epoch, and without this replica number.

The second half of a split is never taken for a dropped shard. Its id is written to the records before the split starts (DES-006).

### Serving lease

1. Each node asks the leader every second to confirm its copy (proposed). The question travels with the heartbeat (ADR-012).
2. The leader proves with a majority that it still leads, by a round of heartbeats sent after the question arrived, or under a read lease of its own. It has one only where `artemis.replication.lease-reads` allows it, by the rule of DES-007; on a virtual machine at `auto` it sends a round. Questions that arrive before that round is sent share it. It answers with its latest committed position and the cluster time (see Allowances). A new leader answers only after its first entry of DES-007 is committed.
3. When the node has applied that position, its lease lasts 9 s (proposed) from the moment it sent the question. The leader counts 10 s on its steady clock only. The second between them covers clocks that run at different speeds, and short pauses.
4. The node checks the lease when a request starts, and again before it answers.
5. **A node without read leases** (DES-007, ADR-023) also confirms its copy for each request, because its clocks may have stood still.
   - When a request starts, the node asks the leader as in step 1, at once. Only a question sent after the request arrived counts; the periodic question of step 1, already sent, does not. Requests that arrive before a question is sent share it.
   - A request whose credential fails against the node's copy is refused at once, with no question. At most 2 questions of a node are in flight (proposed); a request beyond that joins the next unsent one. The leader's rounds follow the cap of DES-007.
   - A key read or search runs meanwhile, and its answer waits for the confirmation. A write or a change waits for it before it is sent on.
   - When the node has applied the named position, it checks the request again against that copy: credential, collection name to id, right to serve and permission. A request that fails now gets the answer and the audit event it would have got at the start (REQ-020). A read that already ran is discarded, and nothing of it is returned. Audit events are written once, when the answer is given, after this check.
   - A confirmation not done by the request's deadline ends as `UNAVAILABLE`, as a request without a lease does (REQ-016 AC8).
   - The confirmation also renews the lease of step 3.
   - Cluster status, node removal and the recovery secret are the exceptions, as for the lease itself (REQ-012 AC12).

**Two clocks.** A lease of a node ends when its steady clock or its clock of the day says that 9 s have passed. The steady clock of a virtual machine may stand still while the machine is suspended, and the second clock notices that. A clock that is set forward only ends the lease early.

**`RightToServe.check`** answers from the copy:

| The records say | Answer |
|---|---|
| No lease | Refused |
| The shard is unknown | Refused |
| Higher epoch than the request | Refused |
| The same epoch | Allowed if the replica is listed |
| Lower epoch, but the same number of forced removals | Allowed. The shard has made a change that the records will learn (DES-007) |
| Lower epoch, with fewer forced removals | Refused |

**The epoch of a shard has two parts:** the number of forced removals, then the number of changes since. It is compared in this order. An epoch after a forced removal is therefore higher than any that the replicas left behind can reach.

### Voters of the records group

The group has as many voters as shards have replicas (REQ-011 AC8). The leader keeps it so by the change of replicas in DES-007:

- A member joins as a learner and stays one until a voter is needed.
- When a voter is marked down or leaves, the leader replaces it by a learner that is up. It takes one from a failure domain with the fewest voters.
- While fewer members are up than voters are needed, the voter that is down stays in the set.
- The group changes its own voters by DES-007, but steps 3 and 5 there are already done by its own log. Step 4 follows step 2 at once.

### Start of a node

```mermaid
stateDiagram-v2
    [*] --> Identity: read node/identity
    Identity --> Asking: has a member number
    Identity --> Seeds: has none
    Seeds --> Joining: a seed knows a cluster
    Seeds --> Forming: every seed has none, same set, smallest id
    Seeds --> Seeds: otherwise, ask again
    Forming --> Serving
    Joining --> Asking: has a member number
    Asking --> Serving: majority answered, no newer records epoch
    Asking --> Stopped: no longer a member
```

**`node/identity`** holds the cluster id, node id, member number, highest records epoch the node knows, and whether it was removed. It is written like every small file of DES-005. `node/reports` holds damage reports of other nodes that the records do not have yet.

**Seeds.** A node without an identity asks every seed, again each second (proposed):

| Answers | What it does |
|---|---|
| A seed belongs to a cluster | Joins it |
| All seeds answer that they have none, each names the same set of nodes, and this node has the smallest id | Forms the cluster |
| Anything else | Waits and asks again |

- **Forming** builds a records group with this node as the only voter, under a temporary name. Then it writes the identity with member number 1. A node with an identity therefore always has its group. Nobody else can form one, because all compare the same set. The other nodes find the cluster at their next question and join.
- **A node without seeds** forms a cluster of one at once (REQ-014 AC1).
- **Joining:** the leader adds the member with a new number, and with the event `node.join`. The node writes its identity, receives the records as a learner, and is `up` once its shards are ready.

**A member that lost its data directory** has no identity, but the cluster knows its node id as a current member. It gets its old member number back, and the answer says that it had data. The node then treats every replica that the records list for it as `damaged` (DES-007 step 1), also its copy of the records. If it was a voter, it does not vote before it counts again.

- If the cluster still hears from a node with this id, the join is refused with the reason `node id in use`.
- A node id that was removed joins as a new member with a new number.
- A node that has no seeds forms a new cluster instead, because it cannot know of the old one. When a member of another cluster that lists its node id calls it, it stops with the message of UX-002. GUIDE-002 tells operators to give every node seeds once the cluster has more than one.

**The questions of a starting node** (ADR-007) go to all members it last knew and to its seeds. The answers carry the records epoch, whether the node is still a member, and all damage reports about it. Every node answers, also from `node/reports`. The node goes on when a majority of the members has answered, counting itself. Each other one must have answered or been silent for 5 s.

**Damage reports.** A replica that could not write its mark tells every node it reaches (DES-007 step 3). Each writes the report to `node/reports` and syncs it before it answers. The leader moves it into the records as soon as it can. A report is dropped when the replica counts again, or no longer exists.

**Start number.** Each start of a node raises it by one in its identity file. Before it serves, the node writes the new number to its member record. A node that lost its directory gets the number from the records with its join answer, and goes on above it. Connections carry it, so others recognise messages from before the restart (DES-010). Numbers therefore never repeat for a member while the records have a majority. A node may start without one, so ids of audit events also hold a random number of the start.

### Removing nodes without a majority

When the records group has a majority, removing a node is a normal change, and DES-008 settles its shards. Without a majority, the node that gets `RemoveNode` does this itself (REQ-012 AC12):

1. **Ask.** It asks every member for its copy of the records: term and last position of its log, mark, records epoch, and the same for its replicas of every shard. A member that does not answer within 5 s counts as not up (proposed).
   - The member chosen in step 4 answers with the records it had before, as long as its group has not started. It alone knows that, because it writes the group's first entry once all members have taken over. It syncs its records before, and the fact that the group has not started, in its identity file, so a restart keeps them. Both end when that first entry is committed. The member first sees it committed, then syncs its identity file without them, and only then deletes the records before. Every other member answers with the records it took over. A group that never started therefore never counts as the newest records.
   - Only answers of members that the newest records among the answers list are used. The others were removed, and are told so.
2. **Judge.** It decides with the rule of DES-007 whether the records, or any shard, could lose a write. If so, and the request has no matching `confirmation`, it refuses with the list (UX-002). Nothing has changed.
   - The `confirmation` is a hash of the records epoch, the nodes to remove and the other nodes that are down. For each shard at risk it holds the epoch, whether it starts empty, and the replica it continues from, as in DES-008. Any change in these gives another value.
3. **Promise.** It picks a new records epoch: one above the highest it heard, with its own member number as the second part. Every member that answered syncs a promise for this number in its identity file, and reports its state again as in step 1.
   - A member accepts these messages only from a current member in its own copy (ADR-011). It promises only when it has itself had no lease for 10 s. A member whose group works therefore refuses, and neither a stranger nor a mistaken operator can stop a healthy cluster.
   - A member keeps every promise that is still open, and takes part only in the epoch of its highest one. It refuses to promise a lower number.
   - A chosen member whose group never started drops those records when it promises, and goes back to its records before.
   - If one member does not promise, or any state differs from step 1, the removal stops. The node writes down that it will never use this number, and tells the others. Each drops this one promise and keeps the rest. Only the node whose member number is the second part of the epoch may withdraw it. The operator gets `NotAllAnswered` and tries again.
   - A promise that has not led to working records within 60 s runs out (proposed). The member refuses that epoch from then on, and never takes over its records. A slow request can therefore not start a group later, because step 6 needs every member that promised.
4. **Continue.** The asking node first checks that every promise is still open. The copy with the most complete log continues as the only voter, by `continueFrom` of DES-007. All members that are up are asked, because learners have copies too. `damaged` and `new` copies are never chosen.
5. **Write.** Its first command removes the nodes and gives up their copies of the listed shards. It names for each shard the replica to continue from, and contains the audit event.
6. **Take over.** Every member that promised takes over these records, unless it has promised a higher epoch since. A member never takes over records that lack an entry of its own log. The new group confirms nothing else, and the removal does not report success, before all of them have. Voters are added again after that.

**Two requests at the same time** have different epochs. Step 6 decides between them: a member that took over one group can no longer serve the other, and a group that a member refused never starts. The program below checks this, also for requests that saw different members.

**The checker.** `tools/records-model/records_model.py` tries every order of these steps for two to four members. Members stop and return, promises run out, and a request's node may stop halfway. Raft is abstracted to "a majority of voters confirms". Results of 2026-12-17:

| Case | Requests, stops, returns | States | Result |
|---|---|---|---|
| `two-members` | 3, 4, 4 | 76,612, all | No failure |
| `three-members` | 3, 4, 2 | 4,266,078, all | No failure |
| `three-members-two-voters` | 2, 3, 2 | 1,489,820, all | No failure |
| `four-members-three-voters` | 2, 3, 2 | 5,814,535, all | No failure |

- Six cases named `broken-...` each leave out one rule of the steps above, and the program finds a failure in every one.
- The program found four faults in earlier versions of these steps. One was a group that never started and still counted as the newest records, which review round 2 found and the program then showed. The others were promises that ran out without being refused, a withdrawn request that erased older promises, and a group that started before its members had joined it.
- **Not covered:** damaged, new and unproven copies, shards, leases, timeouts, lost directories and the confirmation. Answers arrive all at once, a crash falls between two steps, and Raft is only "a majority of voters is up". The simulator of ADR-006 covers these with the real code. The program checks safety, not that a removal finishes, so it does not test two rules that keep removals going: a member of a working group refuses to promise, and only members of the newest records answer.
- States are told apart by a 64-bit number, so two could be mistaken for one. With 12 million states the chance is about 1 in 270,000.

**Nodes that were not asked,** because they were cut off, meet the new records epoch later:

- A node that the new records list takes over those records. It stops serving the shard copies that were given up, because their epoch is higher.
- A node that they do not list writes `removed` in its identity file, syncs it, and stops with the message of UX-002. It refuses to start again until its data is cleared.

If no copy of the records is `whole` or `unproven`, the removal is refused, and the cluster cannot go on. GUIDE-002 says how to start a new cluster and load the data again.

### Credentials

**Lookup.** The node splits the API key (ADR-013), finds the credential by its id and compares the hash. A key of another form is compared with the credentials whose secret an operator chose, at most 10 (DES-012). A recovery that would make an eleventh is refused, and the node logs "Recovery refused" of UX-002. All comparisons take the same time for a right and a wrong secret. Without a lease nothing is looked up, and the request is refused as `UNAVAILABLE` (REQ-016 AC8).

**Permissions** are part of the credential in the copy, so one lookup gives both. Cluster admin includes everything, and collection admin includes read and write. A change or a revoked credential counts on every node within 10 s, because no lease is older than that (REQ-016 AC2, REQ-017 AC2).

**First credential.** A node that has `artemis.security.initial-admin-secret` and sees no credential in its confirmed copy sends the salt and hash of that secret. The first command to be applied wins, and the others change nothing.

**Recovery.** A node compares its recovery secret with the used ones in its copy. If it is new, it sends salt and hash, together with the version of the list of used secrets. The command fails if that list has changed, and the node compares again. The secret itself never leaves the node.

**Without a majority,** `GetClusterStatus` and `RemoveNode` accept a cluster admin from the latest copy, or the recovery secret of this node (REQ-012 AC12, REQ-016 AC9). Nothing else is served.

### Allowances

ADR-019 decides the method. Administration by a cluster admin uses no allowance (REQ-019 AC5). This is how the leader keeps its promises:

| Limit | Given | Kept in |
|---|---|---|
| Requests per second | For 1 s, counted from the question. The leader divides the limit among the nodes that ask, by what each used in the last second. Shares are whole requests and add up to at most the limit; a node that gets none waits 1 s. A new leader proves that it leads and waits 1 s before it gives any (ADR-019) | Memory of the leader |
| Requests per day | 1% of the quota, at least one. The command names the day by cluster time. Applying it takes the recorded day when the named one is earlier, and at most the recorded day plus one when it is later. What is handed out on one day never passes the quota | The records |
| Storage | What the shard asks for, or 1% of the quota up to 64 MiB, whichever is more (proposed). In records or in bytes, as the quota is set (REQ-019 AC2) | The records, then the shard's log |

**The readiness table** of DES-010 is kept by the leader in memory and built from the node heartbeats. Its version names the leader's term, so a new leader's table is fetched whole.

**Cluster time** never goes back. Commands carry it, so the records hold its last value, and a new leader starts from there. It is the middle value of the clocks of the day that the voters report with their answers, the leader's included. Only answers younger than 5 s count (proposed). With an even number the lower middle counts. With fewer answers than a majority, cluster time goes on from its last value by the leader's steady clock. It names the day of daily quotas and the age of old audit events. One wrong clock therefore changes neither. Lease answers carry it, so every node knows it.

- **Requests per second:** in any period of T seconds, at most T + 1 seconds' worth of requests pass. An allowance may be used just before the next one.
- **Storage:** the leader first writes what it gives to the records, then the shard writes `AllowanceGranted`. When the second step is lost, the shard asks again with the same id and gets the same answer.
- **Calling back:** the leader asks the shards for what they do not use. It writes `returned` to the records before it gives that to another one.
- **Split:** one command replaces the allowance of the shard by those of its halves, with the numbers from the entry `Split`.
- **New quota on a collection with data:** each shard first gets what it already uses, even when that is more than the quota. Puts are refused until enough is deleted.

### Audit events

**Content of an event:** time, node, identity, client address, operation, target, outcome and count (UX-002). The time is cluster time as the node last learnt it, plus its steady clock since. An event older than the oldest audit range is stored at its lower end. `storage` keeps it as an entry of kind `event` (DES-013). Its order is the time in milliseconds, and its key is the event id.

| Event | Id | Way to the audit shard |
|---|---|---|
| A change | Records epoch and position of its command | In the same command as the change. The leader copies it and then drops it from the records |
| A denial or failed login | Member number, start number, a random 64-bit number of the start, and a counter | Written to `audit/` and synced before the client gets its answer. A background task sends it and then deletes it |

- An id never repeats, so an event that is sent twice is stored once.
- **Combining floods** (REQ-020 AC4): on each node and in each minute, the first 100 denials, failed logins and refused administration requests become events one by one. Further ones are counted by client address and operation, in at most 100 events, and one more event counts the rest. These become events within 1 s after the minute ends. A node that fails loses the counts of its current minute, as REQ-020 AC8 allows.
- **Changes** reach the audit shard within 1 s while it is available (REQ-020 AC7). The leader copies them as soon as they are committed.
- **When `audit/` cannot be written,** the request gets `UNAVAILABLE` instead of its denial, so a denial is never answered without its event. The one exception is a refusal answered with `COLLECTION_NOT_FOUND`: it keeps that answer and is counted in memory, so it does not reveal that the collection exists (DES-001; REQ-020 AC10).
- **Local file:** up to 256 MiB in files of 16 MiB (proposed), each with the group format of DES-005. Beyond that, the node counts in one event for each operation.
- **10,000 waiting events** in the records stop further changes (ADR-018). Revoking a credential, recovery and node removal still work.

**Audit shards** are ordinary shards of an internal collection that no client can name. Each covers a range of time instead of hashes. When the newest passes the split threshold, `cluster` ends its range at the current time and adds a shard for later events (DES-006). An event that arrives late goes to the shard of its time.

**Removing old events:** once an hour (proposed), the leader of each audit shard adds an entry. It raises the lower end of the range to 90 days before cluster time, or the configured age. The first lower end is the time the cluster was formed. The leader moves it by no more than its steady clock has measured since the last entry, plus 1 hour (proposed). Applying it refuses a lower end that moves back, or more than 1 day (proposed) past the previous one. A wrong clock can therefore never remove recent events in one step. A shard whose range ends before that is removed from the records.

**Reading** asks the leaders of all audit shards that overlap the window. It adds the events that still wait in the records, and merges by time and id. The cursor holds the last time and id.

## Constraints

- ADR-007, ADR-012, ADR-013, ADR-018 and ADR-019 decide the structure.
- DES-007 for Raft, recovery and changes of replicas. DES-005 for files.
- DES-008 decides when a node is down, where replicas go, and what happens to shards. This module stores the result.
- STD-003 for code.

## Security

- **Secrets:** only salt and hash of a credential are stored. The secret for key hashes of each collection is stored in the clear, like the data it protects. Neither appears in a log, an event or an error (REQ-016 AC3).
- **Who may change records:** `api` checks the permission before a command is built. The leader accepts commands only from current members (ADR-011), so one stolen node certificate can change everything (ARCH-001).
- **Questions from strangers:** a node that is not a member may only ask for a cluster, compare seeds and ask to join. It may also ask the question of a starting node. Answers to these contain no collection, credential or shard.
- **Joining:** a certificate of the cluster authority is enough. Each join is an audit event.
- **Data from other nodes:** every command has at most 1 MiB, and every field has the limits of UX-001 and UX-002. The records arrive as a snapshot, checked as DES-005 describes.
- **Audit:** every change carries its event in the same entry, so none can be missing (REQ-020 AC5). Text that a client chose, such as an unknown operation, is cut to 256 bytes (proposed).

## Failure handling

| Failure | What happens | What the caller sees |
|---|---|---|
| The leader of the records group fails | Another is elected within 5 s. Leases last longer than that | Lookups go on; a change waits, or ends as `OutcomeUnknown` |
| No majority | Leases run out after 10 s, and the nodes report not ready | `UNAVAILABLE`, except status and node removal |
| A node is cut off | Its lease ends, and it serves nobody | `UNAVAILABLE` from that node |
| Two changes meet | One is applied, the other gets `Conflict` and is repeated | Nothing, or the refusal |
| Damaged copy on one node | It is filled again from the leader (DES-007) | `UNAVAILABLE` from that node until then |
| All copies damaged | The cluster stays offline | `UNAVAILABLE` |
| A clock of the day is wrong | Cluster time and the limits on applying keep the day and the audit range. With one voter, or one of two, a wrong clock moves the day by at most one day for each command | Nothing with three or more voters. Otherwise quotas may reset early |
| Audit shard unavailable | Events wait in the records and in local files | `UNAVAILABLE` for changes after 10,000 events |
| The node with the forming cluster fails before others join | It has its identity and goes on after its restart. The others keep asking | Not ready: `seeds unreachable` |
| The asking node fails during a removal | Before step 4 nothing has changed, but the members wait. After it, the new records epoch counts once every member has taken it over. Repeating the request on any node finishes the rest, and drops a group that can no longer start | `NotAllAnswered`, shown as `UNAVAILABLE`; or success after a repeat |

Every command can be repeated: versions, ids and names make the second one change nothing.

## Performance

| What | Budget (all proposed) |
|---|---|
| Lookup of credential and permission | 5 µs at p95 |
| `RightToServe.check` | 1 µs at p95 |
| A change, committed and applied | 20 ms at p95 |
| Creating a collection while all nodes are up | 200 ms at p95 |
| The same just after a node failed | 10 s |
| Load on the leader for 100 nodes | 100 questions per second, with one proof for those that arrive together |
| A denial written to the local file | 5 ms at p95; events that arrive together share one sync |

## Testing

| What | Criteria | How |
|---|---|---|
| Rules of each command | REQ-001 AC2 to AC7; REQ-016 AC5, AC7; REQ-017 AC7, AC8 | Each command against copies in memory; pairs of commands in both orders |
| Same result everywhere | ADR-007 | Random commands from a seed on three copies, one of them started again from a manifest |
| Changes everywhere | REQ-001 AC8; REQ-017 AC7 | Create, drop and create again with one node cut off at each moment. No node ever serves the old state after success |
| Lease | REQ-016 AC2, AC8; REQ-015 AC6; REQ-017 AC2 | Simulated clocks that stand still, jump and drift; leader changes at each step |
| Forming and joining | REQ-014 AC1 to AC3; REQ-018 AC5, AC7 | 1 to 5 nodes started in every order, with crashes while forming, different seeds and lost messages. There is never more than one cluster |
| Lost data directory | REQ-009 AC4; REQ-012 AC2 | A voter starts with an empty directory; no acknowledged change is lost |
| Removal without a majority | REQ-012 AC9 to AC12, AC14, AC15 | The simulator of ADR-006: 2 to 5 nodes, two removals at once, a crash after each step, nodes that return one by one and together |
| Credentials | REQ-016 AC1 to AC4, AC6, AC9; REQ-017 AC1 to AC6, AC9 to AC12 | Each permission against each operation; timing of right and wrong secrets; search for secrets in logs and files |
| Allowances | REQ-019 AC1 to AC4 | Many nodes against one limit, with leader changes; the sum never passes the limit as stated above |
| Audit | REQ-020 AC1 to AC10; REQ-017 AC4 | Each operation gives its event; floods; a full local file; crashes between copying and dropping; removal by age. With `audit/` unwritable, a caller without access gets `COLLECTION_NOT_FOUND`, the same as for a missing name, and the refusal is counted |
| Budgets | — | Benchmarks with 100,000 shards and 10,000 credentials |

## Open questions

- (smari) A member that lost its data directory gets its member number back and is filled again, with no operator action (proposed). Or should the operator remove it first?
- (smari) Confirm the numbers for the records (proposed): a limit of 48 MiB, and texts cut to 256 bytes.
- (smari) Confirm the times for leases and removals (proposed): a lease of 9 s on the node, and 60 s until a promise runs out.
- (smari) Confirm the numbers for cluster time and old events (proposed): answers younger than 5 s, and 1 hour more than the steady clock.
- (smari) Confirm also (proposed): 1 day as the largest step of the audit range, a lease question and a question to seeds each second, 5 s for answers to a removal, and removal of old events each hour.
- (smari) Confirm the storage allowance of 1% up to 64 MiB, and files of 16 MiB for local audit events (proposed).
- (smari) Confirm the performance budgets (proposed).
