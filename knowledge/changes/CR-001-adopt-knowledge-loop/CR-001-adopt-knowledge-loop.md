---
id: CR-001
type: change
title: Adopt the knowledge loop and retire learning mode
status: draft
owner: smari
created: 2026-12-15
requested_by: smari
pipeline: PIPE-001
entry_stage: development
entry_step:
stage: intake
handoff:
links:
  requirements: []
  decisions: []
  designs: []
  ux: []
  test_specs: []
  guides: []
  standards: [STD-001, STD-002, STD-003]
  plans: []
  pipelines: [PIPE-001, PIPE-002]
  changes: []
  code: [tools/kb/validate.py]
  tests: []
---

## Request

smari, 2026-12-15: "Generate yourself a skill based on this knowledge base idea that this repo [Hodyn] has and apply it to build Artemis. We will fully design it first for future features as well as the code we have now."

Answers given in the same conversation:

- Learning mode: **retire it.** Drop the `.learning/` gates; Claude designs and builds everything through the loop.
- Git: make a baseline commit of the existing tree on `master`, then work on CR branches. Nothing is pushed.
- Reviews: subagents act as the independent, fresh-context reviewers.

This CR covers adopting the loop. The design of Artemis itself is CR-002, which depends on this one.

## Impact assessment

| Item | What changes |
|---|---|
| `AGENTS.md` | New. Repository rules: owner, entry stages, protected areas, stages, policies, merge route without a remote, code rules, the `reliability` lens |
| `knowledge/product.yaml` | New. Policy: owner `smari`, required artifacts, milestones `unscheduled`, `v1`, `later`, test levels, lenses including `reliability` |
| `knowledge/README.md` | New. Layout, front matter and id prefixes |
| `knowledge/_templates/` | New. Templates for every item type, from the knowledge-loop skill |
| PIPE-001 | New. Standard pipeline; pre-development and development add the `reliability` lens |
| PIPE-002 | New. Bug fix or refactor pipeline; development adds the `reliability` lens |
| STD-001 | New. Writing style, from the knowledge-loop skill |
| STD-002 | New. IDs, links and status lifecycle, from the knowledge-loop skill |
| STD-003 | New. Java code conventions, written down from the existing storage module |
| `tools/kb/validate.py` | New. The knowledge-loop skill's validator, unchanged |
| `.learning/` | Removed. The journal and the `s2-codec` gate retire with learning mode; both stay in the baseline commit `deee400` |
| `spec.md`, `spec/` | No change here. They are the source material for CR-002 and retire when the knowledge items replace them |
| `.learning/journal.md` at `deee400` | Source material for CR-002, beyond `spec.md`: the codec requirements smari added on 2026-10-28 (CPU-efficient, fully off-heap, native endianness); the pending recommendation of explicit little-endian and encoding into caller-owned off-heap memory (`encodedSize`, `encode(record, MemorySegment, offset)`, `decode(MemorySegment, offset, length)`); the proposed log-structured storage substrate (write-ahead log, memtable, segments, manifest, compaction, snapshots; components C1 to C7); deferred collection config and payload; native image needing Visual Studio Build Tools on Windows |
| `knowledge-loop` skill (`~/.claude/skills/knowledge-loop/`) | External dependency, outside the repository and not versioned with it. Holds the procedures AGENTS.md relies on; AGENTS.md now lists changes to it as going to smari |
| `RecordCodec.java`, `RecordCodecTest.java` | No change here. Their `TODO(learner)` markers stay until the codec is built through its own CR after CR-002's design |

**Entry stage:** development, PIPE-001, because the change is configuration and content (rules, policy, templates, standards, a copied tool) inside no existing decision; it changes no product behavior.

**Not applicable:** no requirement, UX specification, design, test specification or user guide. The change adds no product behavior. Development's `code` is the copied validator; its check is running it against this knowledge base and against Hodyn's 95-item knowledge base, where it reports OK.

## Dependencies

None. Branches from `master` at the baseline commit `deee400`.

## Implementation plan

Configuration and content; no test specification needed (see Impact assessment).

1. Baseline commit of the existing tree on `master` (`deee400`); branch `cr-001-adopt-knowledge-loop`.
2. Copy the skill's templates, pipelines, standards, README and validator; fill owner and dates.
3. Write `product.yaml`, `AGENTS.md` and STD-003; add the `reliability` lens.
4. Remove `.learning/`.
5. Verify: `python tools/kb/validate.py knowledge` reports OK; `./gradlew build` is unaffected (no build file or source changed).

## Reviews

| Round | Stage | Lens | Finding | Cites | Severity | Decision |
|---|---|---|---|---|---|---|
| 1 | intake | requirement-fit | Impact assessment misses the source material in `.learning/journal.md` (codec requirements, endianness recommendation, storage substrate, native image prerequisite) | lenses.md requirement-fit (intake); bootstrap.md | blocking | Fixed: row added; CR-002 carries the points |
| 1 | intake | requirement-fit | The skill lives outside the repository, unversioned, and changes to it are not protected | CR Request | advisory | Fixed: impact row added; AGENTS.md Policies lists skill changes as going to smari |
| 1 | intake | requirement-fit | Code rule "every code change traces to a requirement" has no exemption for loop tooling | AGENTS.md Code rules | advisory | Fixed: tooling under `tools/` traces to its CR |
| 1 | development | requirement-fit | PIPE-002 plan-and-regression-first and escalation rules lost from AGENTS.md | Hodyn AGENTS.md Entry stage | advisory | Fixed: paragraph added under the entry table (also in the skill's template) |
| 1 | development | requirement-fit | Release stage in pipelines but missing from the AGENTS.md stages table | Hodyn AGENTS.md Stages | advisory | Fixed: Release row, inactive |
| 1 | development | requirement-fit | `testing: run: ci` while there is no CI | AGENTS.md Stages | advisory | Fixed: comment says the build command until CI exists; Testing row names `./gradlew build` |
| 1 | development | requirement-fit | Change-request template says `main`; the branch is `master` | AGENTS.md Commits and merges | advisory | Fixed in the repository template; the skill template now says "the main branch" |
| 1 | development | architecture-standards | STD-003 rules 1 and 2 claim conventions existing code does not follow (records cannot have private constructors; `Key.of` and `Vector.of` do not use `requireNonNull`) | bootstrap.md step 7 | blocking | Fixed: rules describe classes and records separately; `requireNonNull` stated as the form for new code |
| 1 | development | architecture-standards | STD-003 rules 4, 5 and 8 overstated (try-with-resources Javadoc, Javadoc on every public type, `NodeTest` naming) | bootstrap.md step 7 | advisory | Fixed: narrowed to the classes that follow them |
| 1 | development | security | Protected areas omit the wire protocols that decode untrusted network bytes | lenses.md security | advisory | Fixed: added to protected areas |
| 1 | development | reliability | Validator crashes on empty front matter or malformed pipeline YAML instead of reporting an error | AGENTS.md reliability (corruption) | advisory | Fixed in the skill's validator and copied here; checked with an empty-front-matter file (reports an error) |

## Approvals

| Stage | Items | Approved by | Date | How |
|---|---|---|---|---|

## Hand-off

## Outcome
