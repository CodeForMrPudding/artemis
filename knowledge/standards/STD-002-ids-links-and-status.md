---
id: STD-002
type: standard
title: IDs, links and status lifecycle
status: proposed
owner: smari
created: 2026-12-15
lens: architecture-standards
links:
  changes: [CR-001]
---

## Rule

**IDs**

- The id is `<PREFIX>-<three digits>`, using the prefix for the type in the Links table below. New designs use `DES`; `PRD` and `ARCH` are kept for the core product and architecture documents. The next id is the highest existing number for that prefix plus one, found with `ls`, including items with status `superseded` or `deprecated`.
- IDs are never reused or renumbered. The filename is `<id>-<slug>.md`, the slug in lowercase words joined by hyphens.

**Links**

- Links go in front matter `links`, by id, never by path. The exceptions are `code` and `tests`, which hold repository paths.
- The link kind is named after the type of the item linked to:

  | Kind | Links to type | Prefixes |
  |---|---|---|
  | `requirements` | requirement | REQ |
  | `decisions` | decision | ADR |
  | `designs` | design | DES, PRD, ARCH |
  | `ux` | ux | UX |
  | `test_specs` | test-spec | TST |
  | `guides` | guide | GUIDE |
  | `standards` | standard | STD |
  | `plans` | plan | PLAN |
  | `changes` | change | CR |
  | `pipelines` | pipeline | PIPE |
  | `code`, `tests` | repository paths | — |

- Links go both ways. When item A links to item B, B links back to A under the kind for A's type. Example: UX-001 lists REQ-004 under `requirements`, so REQ-004 lists UX-001 under `ux`.
- A change request links every item it creates or changes.
- Prose mentions an item by id the first time in each section, for example "similarity search (REQ-004)".

**Status lifecycle**

| Status | Meaning | Who sets it |
|---|---|---|
| `draft` | Being written; may change freely | Author (agent or person) |
| `proposed` | Review passed; waiting for approval | Author, after review has no blocking findings |
| `approved` | Agreed; the baseline others build on | The owner decides; an agent records it (knowledge-loop, approve) |
| `superseded` | Replaced; `superseded_by` names the replacement | The owner decides; an agent records it (knowledge-loop, approve) |
| `deprecated` | No longer applies, with no replacement | The owner decides; an agent records it (knowledge-loop, approve) |

- An `approved` item changes only through a change request.
- Any edit to an approved item's content sets it back to `draft`. It returns to `proposed` when review passes, and the change request lists it for approval.
- One exception: adding a back-link to `links` keeps the item `approved`. The change request lists the added link.
- A change request's own status is separate from its `stage` (`intake` to `done`). It stays `draft` while open. After merge, the owner's instruction sets it to `approved`.

## Why

Agents find, link and update items by id. Consistent ids and two-way links let impact assessment and sync find every affected item. A clear lifecycle stops agents from approving their own work.

## Examples

Follows the rule:

```
# REQ-006 front matter
links:
  requirements: [REQ-004]     # and REQ-004 lists REQ-006 back
```

Breaks the rule:

```
links:
  requirements: [../requirements/REQ-004-similarity-search.md]
```
