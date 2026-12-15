#!/usr/bin/env python3
"""Validate a knowledge base laid out for the knowledge loop: front matter, types and ID prefixes,
unique IDs, two-way links, change requests, UX and test specs, required artifacts per stage,
pipeline lenses, gates, agents and approvers, and requirement milestones.

Usage: python tools/kb/validate.py [knowledge_dir]

Types and their ID prefixes come from `id_prefixes` in product.yaml; stages come from the
pipelines. Markdown files must have front matter (README.md and _templates/ are exempt).
Derived from Hodyn's tools/kb/validate.py.
"""
import glob
import os
import re
import sys

import yaml

REQUIRED = ["id", "type", "title", "status", "owner"]
STATUSES = {"draft", "proposed", "approved", "superseded", "deprecated"}
DEFAULT_PREFIXES = {
    "requirement": "REQ", "decision": "ADR", "change": "CR", "pipeline": "PIPE",
    "design": ["DES", "PRD", "ARCH"], "plan": "PLAN", "guide": "GUIDE", "standard": "STD",
    "ux": "UX", "test-spec": "TST",
}
# STD-002: link kind -> the item type it points to; code and tests hold repository paths.
LINK_KINDS = {
    "requirements": "requirement", "decisions": "decision", "designs": "design", "ux": "ux",
    "test_specs": "test-spec", "guides": "guide", "standards": "standard", "plans": "plan",
    "changes": "change", "pipelines": "pipeline",
}
KIND_FOR_TYPE = {t: k for k, t in LINK_KINDS.items()}
UNCHECKED_LINK_KINDS = {"code", "tests"}
POLICY_KEYS = ["milestones", "mandatory_gates", "gates_available", "agents_available", "approvers",
               "lenses_available", "required_artifacts", "test_levels"]


def load_policy(root):
    """Returns (policy, errors); a missing or malformed product.yaml is reported, not raised."""
    path = os.path.join(root, "product.yaml")
    if not os.path.exists(path):
        return {}, []
    try:
        policy = yaml.safe_load(open(path, encoding="utf-8"))
    except yaml.YAMLError as exc:
        return {}, [f"{path}: not valid YAML ({exc})"]
    if not isinstance(policy, dict):
        return {}, [f"{path}: must be a YAML mapping of policy keys"]
    return policy, []


def type_prefixes(policy):
    raw = policy.get("id_prefixes") or DEFAULT_PREFIXES
    return {t: tuple(p) if isinstance(p, list) else (p,) for t, p in raw.items()}


def load_items(root, prefixes):
    items, errors = {}, []
    for path in sorted(glob.glob(os.path.join(root, "**", "*"), recursive=True)):
        if os.path.isdir(path) or f"{os.sep}_templates{os.sep}" in path:
            continue
        if path.endswith(".md"):
            text = open(path, encoding="utf-8").read()
            if not text.startswith("---"):
                if os.path.basename(path) != "README.md":
                    errors.append(f"{path}: knowledge file has no front matter (add it from knowledge/_templates/)")
                continue
            m = re.match(r"^---\r?\n(.*?)\r?\n---\r?\n", text, re.S)
            if not m:
                errors.append(f"{path}: front matter is not closed with ---")
                continue
            try:
                meta = yaml.safe_load(m.group(1))
            except yaml.YAMLError as exc:
                errors.append(f"{path}: front matter is not valid YAML ({exc})")
                continue
            if not isinstance(meta, dict):
                errors.append(f"{path}: front matter must be a YAML mapping of fields")
                continue
            meta["_body"] = text[m.end():]
        elif path.endswith((".yaml", ".yml")):
            try:
                meta = yaml.safe_load(open(path, encoding="utf-8"))
            except yaml.YAMLError as exc:
                errors.append(f"{path}: not valid YAML ({exc})")
                continue
            if not isinstance(meta, dict) or "id" not in meta:
                if f"{os.sep}pipelines{os.sep}" in path:
                    errors.append(f"{path}: pipeline file has no id; every file in pipelines/ is a pipeline")
                continue  # product.yaml and other config
        else:
            continue
        for field in REQUIRED:
            if field not in meta:
                errors.append(f"{path}: missing required field '{field}'")
        if meta.get("status") and meta["status"] not in STATUSES:
            errors.append(f"{path}: unknown status '{meta['status']}'")
        item_type, item_id = meta.get("type"), meta.get("id")
        if item_type and item_type not in prefixes:
            errors.append(f"{path}: unknown type '{item_type}' (id_prefixes in product.yaml)")
        elif item_type and not any(str(item_id).startswith(f"{p}-") for p in prefixes[item_type]):
            errors.append(f"{path}: id '{item_id}' does not use the prefix for type '{item_type}' ({', '.join(prefixes[item_type])})")
        if item_id in items:
            errors.append(f"duplicate id {item_id}: {path} and {items[item_id][0]}")
        if item_id and not os.path.basename(path).startswith(f"{item_id}-"):
            errors.append(f"{path}: filename must start with '{item_id}-'")
        if meta.get("status") == "superseded" and not meta.get("superseded_by"):
            errors.append(f"{item_id}: status superseded needs superseded_by")
        items[item_id] = (path, meta)
    return items, errors


def check_links(items):
    errors = []
    for item_id, (path, meta) in items.items():
        for kind, targets in (meta.get("links") or {}).items():
            if kind in UNCHECKED_LINK_KINDS:
                continue
            if kind not in LINK_KINDS:
                errors.append(f"{item_id}: unknown link kind '{kind}' (STD-002 lists the kinds)")
                continue
            for target in targets or []:
                if target not in items:
                    errors.append(f"{item_id}: link {kind} -> {target} does not resolve")
                elif items[target][1].get("type") != LINK_KINDS[kind]:
                    errors.append(f"{item_id}: {target} is a {items[target][1].get('type')}, not listed under '{kind}'")
        for ref in ("amends", "superseded_by"):
            if meta.get(ref) and meta[ref] not in items:
                errors.append(f"{item_id}: {ref} -> {meta[ref]} does not resolve")
        seen = set()
        for ac in meta.get("acceptance") or []:
            if not isinstance(ac, dict) or len(ac) != 1 or not re.fullmatch(r"AC\d+", next(iter(ac))):
                errors.append(f"{item_id}: acceptance entry must be 'ACn: text', got {ac!r}")
                continue
            key = next(iter(ac))
            if key in seen:
                errors.append(f"{item_id}: acceptance criterion {key} appears twice")
            seen.add(key)
    return errors


def missing_back_links(items):
    """STD-002: links go both ways."""
    missing = []
    for item_id, (path, meta) in items.items():
        back_kind = KIND_FOR_TYPE.get(meta.get("type"))
        for kind, targets in (meta.get("links") or {}).items():
            if kind not in LINK_KINDS or not back_kind:
                continue
            for target in targets or []:
                if target in items:
                    target_links = items[target][1].get("links") or {}
                    if item_id not in (target_links.get(back_kind) or []):
                        missing.append(f"{target} does not link back to {item_id} under '{back_kind}'")
    return missing


def check_change_requests(items):
    """Change requests name a pipeline that exists and stages that pipeline has."""
    errors = []
    for item_id, (path, meta) in items.items():
        if meta.get("type") != "change":
            continue
        pipeline = meta.get("pipeline")
        stages = None
        if not pipeline:
            errors.append(f"{item_id}: change request must name a pipeline")
        elif pipeline not in items:
            errors.append(f"{item_id}: pipeline {pipeline} does not resolve")
        else:
            stages = {st.get("id") for st in items[pipeline][1].get("stages") or []} | {"done"}
        for field in ("entry_stage", "stage"):
            value = meta.get(field)
            if stages is not None and value not in stages:
                errors.append(f"{item_id}: {field} '{value}' is not a stage of {pipeline} ({sorted(stages)})")
        if meta.get("entry_stage") == "intake":
            errors.append(f"{item_id}: entry_stage is where work enters after intake, not 'intake'")
    return errors


def check_specs(items, policy):
    """UX and test specs link the requirements they serve; test specs have every level's section."""
    sections = [lvl.capitalize() for lvl in policy.get("test_levels") or []] + ["Use cases"]
    errors = []
    for item_id, (path, meta) in items.items():
        if meta.get("type") not in ("ux", "test-spec"):
            continue
        if not (meta.get("links") or {}).get("requirements"):
            errors.append(f"{item_id}: must link at least one requirement")
        if meta.get("type") == "test-spec":
            headings = {h.strip() for h in re.findall(r"^##\s+(.+)$", meta.get("_body", ""), re.M)}
            for section in sections:
                if section not in headings:
                    errors.append(f"{item_id}: test spec is missing the '## {section}' section")
    return errors


def check_pipelines(items, policy, prefixes):
    """Pipelines produce the required artifacts and name only lenses, gates, agents and approvers
    the policy provides; they keep the mandatory gates. Requirement milestones use allowed values."""
    errors = [f"product.yaml: policy key '{key}' is missing or empty" for key in POLICY_KEYS if not policy.get(key)]
    required = policy.get("required_artifacts") or {}
    known = set(prefixes) | {"code", "tests"}
    lenses = set(policy.get("lenses_available") or [])
    gates_available = set(policy.get("gates_available") or [])
    agents = set(policy.get("agents_available") or []) | {"org-default"}
    approvers = policy.get("approvers") or {}
    mandatory = policy.get("mandatory_gates") or {}
    milestones = set(policy.get("milestones") or [])
    for stage_id, gates in mandatory.items():
        for gate in gates:
            if approvers and gate not in approvers:
                errors.append(f"product.yaml: mandatory gate '{gate}' has no entry in approvers")
    for item_id, (path, meta) in items.items():
        if meta.get("type") == "requirement" and milestones and meta.get("milestone") not in milestones:
            errors.append(f"{item_id}: milestone '{meta.get('milestone')}' is not one of {sorted(milestones)} (product.yaml)")
        if meta.get("type") != "pipeline":
            continue
        stages = {st.get("id"): st for st in meta.get("stages") or []}
        for sid, st in stages.items():
            produces = set(st.get("produces") or [])
            for kind in sorted(produces - known):
                errors.append(f"{item_id}: stage '{sid}' produces unknown artifact '{kind}'")
            for kind in required.get(sid, []):
                if kind not in produces:
                    errors.append(f"{item_id}: stage '{sid}' must produce '{kind}' (required_artifacts in product.yaml)")
            for lens in (st.get("review") or {}).get("lenses") or []:
                if lens not in lenses:
                    errors.append(f"{item_id}: stage '{sid}' uses lens '{lens}', which is not in lenses_available")
            for gate in st.get("gates") or []:
                if gate not in gates_available:
                    errors.append(f"{item_id}: stage '{sid}' uses gate '{gate}', which is not in gates_available")
            if st.get("agent") and st["agent"] not in agents:
                errors.append(f"{item_id}: stage '{sid}' uses agent '{st['agent']}', which is not in agents_available")
            if st.get("approval") and st["approval"] not in approvers:
                errors.append(f"{item_id}: stage '{sid}' approval '{st['approval']}' has no entry in approvers")
        for sid, gates in mandatory.items():
            if sid not in stages:
                errors.append(f"{item_id}: has no '{sid}' stage, which holds mandatory gates {gates}")
                continue
            for gate in gates:
                if gate not in (stages[sid].get("gates") or []):
                    errors.append(f"{item_id}: stage '{sid}' must keep gate '{gate}' (mandatory_gates in product.yaml)")
    return errors


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    root = args[0] if args else "knowledge"
    policy, errors = load_policy(root)
    prefixes = type_prefixes(policy)
    items, item_errors = load_items(root, prefixes)
    errors += item_errors
    errors += check_links(items)
    errors += check_change_requests(items)
    errors += check_specs(items, policy)
    errors += check_pipelines(items, policy, prefixes)
    errors += [f"{w} (STD-002: links go both ways)" for w in missing_back_links(items)]
    print(f"{len(items)} knowledge items checked in {root}/")
    for e in errors:
        print(f"ERROR {e}")
    if errors:
        print(f"{len(errors)} error(s)")
        sys.exit(1)
    print("OK")


if __name__ == "__main__":
    main()
