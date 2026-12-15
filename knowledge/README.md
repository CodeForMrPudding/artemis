# Artemis knowledge base

This folder holds what we are building, why, and how: requirements, decisions, designs, test specifications, guides and change requests. Every change goes through the loop in [AGENTS.md](../AGENTS.md).

## Layout

```
knowledge/
├── product.yaml          # policy: owner, required artifacts, test levels, lenses, gates, milestones, id prefixes
├── product/
│   ├── PRD-###-*.md      # product definition
│   └── ux/               # UX-### — interface specifications (UI, API, CLI, query language)
├── requirements/         # REQ-### — one file per requirement, with acceptance criteria
├── architecture/
│   ├── ARCH-001-*.md     # architecture overview
│   ├── decisions/        # ADR-### — architecture decision records
│   └── designs/          # DES-### — designs and specs, one per component
├── testing/              # TST-### — test specifications
├── guides/               # GUIDE-### — user guides and runbooks
├── plans/                # PLAN-### — delivery plans
├── standards/            # STD-### — writing, ids and links, code conventions
├── pipelines/            # PIPE-### — pipeline definitions (YAML)
├── changes/              # CR-###-slug/ — one folder per change request
└── _templates/           # templates for new items
```

Folders are created with their first item.

## Front matter

```yaml
---
id: REQ-001                # stable, unique, never reused; the filename starts with it
type: requirement          # requirement | decision | design | ux | test-spec | plan | pipeline | standard | guide | change
title: Short title in plain words
status: draft              # draft | proposed | approved | superseded | deprecated
owner: smari
created: YYYY-MM-DD
priority: must             # requirements only: must | should | could
milestone: unscheduled     # requirements only: a value from product.yaml milestones
links:                     # by id, both ways (STD-002); code and tests hold repository paths
  decisions: []
  designs: []
  code: []
  tests: []
acceptance:                # requirements only
  - AC1: One observable, testable outcome
---
```

## Checking it

`python tools/kb/validate.py knowledge` checks front matter, ids and prefixes, two-way links, change requests, test specification sections, required artifacts, lenses, gates and milestones. Run it before every commit that touches this folder.

## IDs in use

| Prefix | Type | Location |
|---|---|---|
| `REQ-` | Requirement | `requirements/` |
| `UX-` | Interface specification | `product/ux/` |
| `PRD-` | Product definition | `product/` |
| `ARCH-` | Architecture overview | `architecture/` |
| `ADR-` | Architecture decision | `architecture/decisions/` |
| `DES-` | Design or spec | `architecture/designs/` |
| `TST-` | Test specification | `testing/` |
| `GUIDE-` | User guide or runbook | `guides/` |
| `PLAN-` | Plan | `plans/` |
| `STD-` | Standard | `standards/` |
| `PIPE-` | Pipeline | `pipelines/` |
| `CR-` | Change request | `changes/CR-###-slug/` |
