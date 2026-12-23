# AGENTS.md — how agents work in the Artemis repository

Every change in this repository goes through the knowledge loop: requirements, designs, guides and code alike. The procedures are in the `knowledge-loop` skill (Claude Code: `~/.claude/skills/knowledge-loop/`); this file holds the rules for this repository and wins over the skill.

If a rule here conflicts with a request, stop and ask smari.

## People

- **Owner and sole approver:** smari. Approvals happen only on smari's explicit instruction in the conversation.
- The learning workflow (`.learning/`, learner-written Core components) was retired in CR-001. Agents design and build every component through the loop.

## Working predictably

- **Start from the record.** Read the CR and its linked items before any work. Never ask the owner to repeat what a file says.
- **Stay in scope.** Do only what the CR describes; anything else becomes a note in the CR or a new CR.
- **Ask, don't guess.** One specific question, then wait. Never invent an id, number, name or fact. A number you propose is marked "(proposed)" and listed under Open questions.
- **Follow what exists.** Use the templates, wording and code patterns already in the repository (STD-003).
- **Keep documents consistent.** After changing anything others depend on, sync linked items.
- **Report the same way every time:** the CR, its stage, what changed, what is next, what waits on the owner.

## The loop

```
change request → impact assessment → entry stage → author → review → fix (loop) → approval → merge → testing → done
```

Small fixes (a typo, a broken link) can skip the CR; say so in the commit message.

## Entry stage

| Highest layer affected | `pipeline` | `entry_stage` | `entry_step` |
|---|---|---|---|
| Requirement | PIPE-001 | product | |
| Architecture | PIPE-001 | pre-development | architecture |
| Design | PIPE-001 | pre-development | design |
| Implementation only | PIPE-002 | development | |
| Configuration or content | PIPE-001 | development | |

PIPE-002 has no pre-development stage: a bug fix or refactor writes its implementation plan in the CR at the start of development, and adds a regression case to the affected test specification before code. If it turns out to change a requirement or a design, it escalates to PIPE-001 at that layer and keeps its owner.

**Protected areas** enter no lower than Design, because a mistake there loses data, serves wrong data or breaks trust:

- On-disk formats and the durable write and recovery path: the record encoding (`RecordCodec`), write-ahead log, segment files, manifest, snapshots.
- Replication and consensus: Raft, replica membership changes, the apply path.
- Cluster topology: the metadata service, the shard map, rebalancing moves.
- Security: authentication, authorization, encryption, audit.
- Client and inter-node wire protocols: framing and decoding of bytes from the network.

## Stages

| Stage | You produce | Review lenses | Approval |
|---|---|---|---|
| Intake | CR with impact assessment and entry stage | requirement-fit | none |
| Product | `REQ-` with acceptance criteria; a `UX-` interface specification for every client- or operator-facing feature; `PRD-` changes | requirement-fit | smari |
| Pre-development | `ARCH-` and `ADR-` changes, `DES-`, a `TST-` for every feature and component, a `GUIDE-` for every client- or operator-facing feature, implementation plan in the CR | requirement-fit, architecture-standards, security, reliability | smari |
| Development | Code and the specified tests | requirement-fit, architecture-standards, security, reliability | merge by smari |
| Testing | `./gradlew build` results (CI once it exists) checked against the test specifications | gaps become new CRs | none |
| Release | Not active until Artemis has a release process; releasing goes to smari | — | smari |

Artemis has no graphical UI. Its interface specifications (`UX-`) cover the query language, the client API, the administration API and operator commands: requests, responses, states and exact error codes and messages.

## Policies

**Moves on by itself** when every lens reports no blocking findings and the validator passes.

**Always goes to smari:**

- Setting any item to `approved`, `superseded` or `deprecated`.
- Changes to `knowledge/product.yaml`, `knowledge/pipelines/`, `knowledge/_templates/`, `tools/kb/` or this file.
- Changes to the `knowledge-loop` skill (`~/.claude/skills/knowledge-loop/`). It lives outside this repository and holds the procedures this file relies on, so a change to it is raised with smari, not made silently.
- Code in a protected area.
- A finding you disagree with after two rounds, or a requirement you find unclear or contradictory.
- Merging a branch into `master`, deleting branches, adding a remote.
- Releasing.

**Limits.** Knowledge artifacts: two review rounds per stage; if round 2 raises blocking findings, even ones you then fix, set `handoff` and stop. Code: three attempts per failing check. Two bounces between the same stages: stop and ask.

**Reviews** run in a fresh context: a subagent given only the review packet (the skill's `references/review.md`). smari allowed subagent reviewers on 2026-12-15.

## Commits and merges

- Branch from `master`: `cr-<number>-<slug>` for the CR's first stage; later stages `cr-<number>-<slug>-<stage>` from `master` after the previous stage merges.
- The repository has no remote. A stage or a development change is handed over as a merge request in the conversation: branch, commits, what to check. smari merges with `git merge --no-ff <branch>` on `master`. If a remote is added, merge requests become pull requests.
- Do not branch from another CR's unmerged branch unless the CR cannot wait; then name the dependency under **Dependencies** in the CR and rebase when it merges.
- Commit messages say what changed and why, and name the CR.
- Validate before every commit that touches `knowledge/`: `python tools/kb/validate.py knowledge`.

## Code rules

- Build and test: `./gradlew build` (Windows: `gradlew.bat build`) must pass. Java 25, Micronaut 5, on GraalVM VM mode.
- Follow ARCH-001, the ADRs and the standards (STD-003 for Java). Needing something they do not allow is a design change.
- Every product code change traces to a requirement: list the REQ ids in the merge request and add the paths to the requirement's `links.code`. Adding a path to `links.code` or `links.tests` keeps an approved item approved, as a back-link does (STD-002); the CR lists it. Tooling for the knowledge loop under `tools/` traces to its CR instead.
- Implement the tests the test specification defines; each cites its case and criterion, for example `// TST-001 U-3, REQ-002 AC4`.
- No secrets, credentials or real user data in the repository.

## Extra review lens: reliability

Grounded in: the durability, replication, consistency and failure-handling requirements; ARCH-001; the ADRs and designs for storage, replication and topology.

- **Durability.** Can an acknowledged write be lost on a process crash, a power loss or a torn write? Is every fsync and atomic rename where the design says, and is recovery specified for each crash point?
- **Corruption.** Is every byte read from disk or the network checked (length, checksum, bounds) before use? Does corrupt input fail with a checked error instead of wrong data or an unbounded allocation?
- **Concurrency.** Is shared state published safely (Java Memory Model)? Are reads during writes, flushes and compaction specified and tested? No lock held across I/O without a stated reason.
- **Consistency.** Does every read and write path match the consistency the requirements promise? Is the replicated apply path deterministic, so every replica reaches the same state from the same log?
- **Failure handling.** Does every remote call have a timeout, a retry policy and idempotency stated? What does the caller see when a node, a shard or a quorum is unavailable?
- **Test specifications.** Is there a case for each crash point, each concurrency hazard and each failure mode the design names?
