---
id: STD-001
type: standard
title: Writing style for knowledge artifacts
status: proposed
owner: smari
created: 2026-12-15
lens: architecture-standards
links:
  changes: [CR-001]
---

## Rule

Every knowledge artifact, whoever or whatever writes it, must:

1. **Lead with the point.** The first sentence of the document and of each section states the decision, result or behavior. Never "This document describes…".
2. **Use plain words.** Sentences under 25 words; paragraphs of three sentences or fewer. Define a term the first time it appears, then use the same term every time. No synonyms for the same thing.
3. **Be specific.** Numbers with units, names, dates and IDs instead of adjectives. "Responds in under 2 seconds at p95", not "fast". "REQ-004 AC2", not "the search requirement".
4. **State behavior in requirements and choices in designs.** A requirement says what the platform must do, never how. A design or decision says how, and cites the requirements it serves.
5. **Write acceptance criteria as testable outcomes.** One observable outcome per criterion, checkable by someone who did not write it. No "should", "easy", "robust", "user-friendly" or "as appropriate".
6. **Mark what is not decided.** An open point goes in an "Open questions" section as a question with an owner. Never fill a gap with a guess presented as fact.
7. **Say each fact once.** Link to the item that owns a fact instead of repeating it. If two items must state it, they state it the same way.
8. **Use tables for comparisons, lists for parallel items, prose for reasoning.** Diagrams (Mermaid) for flows and structures with more than three parts.
9. **No filler.** No introductions that restate the title, no summaries that repeat the body, no "in conclusion".
10. **Write in English, present tense, active voice.** "The worker retries the job", not "The job will be retried".

## Why

Agents and people read and write these files constantly. Consistent wording makes reviews faster, makes findings cite the right item, and keeps different agents from producing different documents for the same request.

## Examples

Follows the rule:

```
- AC2: A pipeline that names a lens the deployment does not provide fails validation with the lens name in the error
```

Breaks the rule:

```
- AC2: The system should handle invalid lenses gracefully and provide a good error experience
```
