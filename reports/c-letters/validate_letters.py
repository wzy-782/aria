#!/usr/bin/env python3
"""Dual-root validator for merged Aria v2 narrative materials (11 base + 6 additions).

Resolves reports/c-narrative/v2-index.json against --narrative-root and
reports/c-letters/v2-index.additions.json against --additions-root without
mutating existing relative paths in either index.

NOTE: Mechanical script validation does NOT prove in-game delivery or cabinet
runtime behavior is implemented.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass
import json
from pathlib import Path
import re
import sys
from typing import Any

REQUIRED_FIELDS = (
    "id",
    "file",
    "anchor",
    "audience",
    "series",
    "order",
    "requires_received",
    "source_sections",
)
ALLOWED_AUDIENCES = ("shared", "aria", "ember", "lyra")
COMPANION_SAVES = ("aria", "ember", "lyra")
EXPECTED_POLICY = {
    "player_read_or_reply_required_for_delivery": False,
    "skippable_without_penalty": True,
    "physical_item_rewards": False,
    "single_companion_per_save": True,
}
FORBIDDEN_READ_DEPS = (
    "requires_read",
    "requires_reply",
    "requires_replied",
    "read_required",
    "reply_required",
)
BANNED_PLAYER_TERMS = (
    "星图协会",
    "第417",
    "第 417",
    "417号",
    "艾德里安",
    "塞琳",
    "卡斯珀",
    "索伦",
    "奥利维亚",
    "维克多",
    "诺兰",
    "赫拉克勒斯",
    "守夜人",
    "跨门",
    "托马斯",
    "埃德温",
    "银印",
    "第四座城",
    "六年通函",
    "返程名额",
)
HAN_RE = re.compile(r"[\u4e00-\u9fff]")
STAGE_DIR_RE = re.compile(r"\*[^*\n]{1,30}\*")


@dataclass(frozen=True)
class LoadedEntry:
    """One indexed narrative entry paired with the root that resolves its relative path."""

    source_kind: str
    root: Path
    data: dict[str, Any]


def count_han(text: str) -> int:
    """Count CJK Unified Ideograph characters in text."""
    return len(HAN_RE.findall(text))


def strip_markdown_quote(text: str) -> str:
    """Remove leading blockquote '>' markers and outer whitespace."""
    lines = []
    for raw in text.splitlines():
        cleaned = re.sub(r"^\s*>\s?", "", raw).rstrip()
        lines.append(cleaned)
    return "\n".join(lines).strip()


def resolve_under_root(root: Path, rel_path: str) -> Path:
    """Resolve rel_path strictly under root, rejecting traversal outside root."""
    candidate = (root / rel_path).resolve()
    root_resolved = root.resolve()
    if candidate != root_resolved and root_resolved not in candidate.parents:
        raise ValueError(f"path escapes root {root_resolved}: {rel_path}")
    return candidate


def resolve_input_dir(explicit: str | None, repo_root: Path) -> Path | None:
    """Find the read-only design module directory from explicit flag or standard sibling paths."""
    if explicit is not None:
        p = Path(explicit).resolve()
        return p if p.is_dir() else None
    for candidate in (
        repo_root / "input",
        repo_root.parent / "input",
        repo_root.parent / "scratch" / "c-letters-input",
    ):
        if candidate.is_dir():
            return candidate.resolve()
    return None


def load_index(index_path: Path, expected_count: int | None = None) -> dict[str, Any]:
    """Load an index JSON file and validate top-level policy flags."""
    if not index_path.is_file():
        raise FileNotFoundError(f"missing index file: {index_path}")
    data = json.loads(index_path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"{index_path}: top-level JSON must be an object")

    policy = data.get("delivery_policy")
    if policy != EXPECTED_POLICY:
        raise ValueError(
            f"{index_path}: delivery_policy mismatch: expected {EXPECTED_POLICY}, got {policy}"
        )

    materials = data.get("materials")
    if not isinstance(materials, list):
        raise ValueError(f"{index_path}: 'materials' must be a list")
    if expected_count is not None and len(materials) != expected_count:
        raise ValueError(
            f"{index_path}: expected {expected_count} entries, found {len(materials)}"
        )
    return data


def validate_entry_schema(entry: LoadedEntry, errors: list[str]) -> None:
    """Validate required fields, forbidden read/reply keys, types, and path/anchor existence."""
    d = entry.data
    eid = d.get("id", "<missing-id>")

    for key in REQUIRED_FIELDS:
        if key not in d:
            errors.append(f"[{entry.source_kind}:{eid}] missing required field '{key}'")

    for bad_key in FORBIDDEN_READ_DEPS:
        if bad_key in d:
            errors.append(f"[{entry.source_kind}:{eid}] forbidden field '{bad_key}'")

    if not isinstance(d.get("id"), str) or not d["id"].strip():
        errors.append(f"[{entry.source_kind}:{eid}] 'id' must be a non-empty string")
    if not isinstance(d.get("file"), str) or not d["file"].strip():
        errors.append(f"[{entry.source_kind}:{eid}] 'file' must be a non-empty string")
        return
    if not isinstance(d.get("anchor"), str) or not d["anchor"].strip():
        errors.append(f"[{entry.source_kind}:{eid}] 'anchor' must be a non-empty string")
    if d.get("audience") not in ALLOWED_AUDIENCES:
        errors.append(
            f"[{entry.source_kind}:{eid}] invalid audience '{d.get('audience')}', expected one of {ALLOWED_AUDIENCES}"
        )
    if not isinstance(d.get("series"), str) or not d["series"].strip():
        errors.append(f"[{entry.source_kind}:{eid}] 'series' must be a non-empty string")
    if not isinstance(d.get("order"), int) or isinstance(d.get("order"), bool) or d["order"] < 1:
        errors.append(f"[{entry.source_kind}:{eid}] 'order' must be an integer >= 1")
    if not isinstance(d.get("requires_received"), list) or not all(
        isinstance(x, str) for x in d["requires_received"]
    ):
        errors.append(f"[{entry.source_kind}:{eid}] 'requires_received' must be a string list")
    if not isinstance(d.get("source_sections"), list) or not d["source_sections"]:
        errors.append(f"[{entry.source_kind}:{eid}] 'source_sections' must be a non-empty list")

    try:
        target = resolve_under_root(entry.root, d["file"])
    except ValueError as exc:
        errors.append(f"[{entry.source_kind}:{eid}] {exc}")
        return

    if not target.is_file():
        errors.append(f"[{entry.source_kind}:{eid}] target file not found under {entry.root}: {d['file']}")
        return

    text = target.read_text(encoding="utf-8")
    anchor_tag = f'<a id="{d.get("anchor", "")}"></a>'
    count = text.count(anchor_tag)
    if count != 1:
        errors.append(
            f"[{entry.source_kind}:{eid}] expected 1 anchor {anchor_tag} in {d['file']}, found {count}"
        )


def validate_graph_and_series(entries: list[LoadedEntry], errors: list[str]) -> dict[str, LoadedEntry]:
    """Validate unique IDs, contiguous series orders, audience isolation, and DAG acyclicity."""
    by_id: dict[str, LoadedEntry] = {}
    by_series: dict[str, list[LoadedEntry]] = defaultdict(list)

    for entry in entries:
        eid = entry.data.get("id")
        if isinstance(eid, str):
            if eid in by_id:
                errors.append(f"duplicate material id across roots: {eid}")
            else:
                by_id[eid] = entry
        series = entry.data.get("series")
        if isinstance(series, str):
            by_series[series].append(entry)

    for series, members in sorted(by_series.items()):
        audiences = {m.data.get("audience") for m in members}
        if len(audiences) != 1:
            errors.append(f"series '{series}' mixes audiences: {sorted(audiences)}")
        orders = [m.data.get("order") for m in members]
        if len(orders) != len(set(orders)):
            errors.append(f"series '{series}' has duplicate order values: {orders}")
        if sorted(orders) != list(range(1, len(members) + 1)):
            errors.append(
                f"series '{series}' order values must be contiguous 1..{len(members)}, got {sorted(orders)}"
            )

    for entry in entries:
        d = entry.data
        eid = d.get("id", "<unknown>")
        aud = d.get("audience")
        for dep in d.get("requires_received", []):
            if dep == eid:
                errors.append(f"[{eid}] self-dependency in requires_received")
                continue
            dep_entry = by_id.get(dep)
            if dep_entry is None:
                errors.append(f"[{eid}] missing requires_received target '{dep}'")
                continue
            dep_aud = dep_entry.data.get("audience")
            if aud == "shared" and dep_aud != "shared":
                errors.append(
                    f"[{eid}] shared material cannot depend on companion-specific '{dep}' ({dep_aud})"
                )
            elif aud in COMPANION_SAVES and dep_aud not in ("shared", aud):
                errors.append(
                    f"[{eid}] audience '{aud}' cannot depend on '{dep}' (audience '{dep_aud}')"
                )
            if dep_entry.data.get("series") == d.get("series"):
                if dep_entry.data.get("order", 0) >= d.get("order", 0):
                    errors.append(
                        f"[{eid}] same-series dependency '{dep}' must have strictly smaller order"
                    )

    # DFS cycle check across requires_received graph.
    state: dict[str, int] = {}  # 0=unvisited, 1=visiting, 2=done

    def dfs(node: str, trail: list[str]) -> None:
        st = state.get(node, 0)
        if st == 1:
            errors.append(f"cycle detected in requires_received: {' -> '.join(trail + [node])}")
            return
        if st == 2:
            return
        state[node] = 1
        for dep in by_id[node].data.get("requires_received", []):
            if dep in by_id:
                dfs(dep, trail + [node])
        state[node] = 2

    for eid in by_id:
        if state.get(eid, 0) == 0:
            dfs(eid, [])

    return by_id


def check_source_sections(entries: list[LoadedEntry], input_dir: Path | None, errors: list[str], warnings: list[str]) -> None:
    """Verify source_sections files and headings against the read-only input directory."""
    if input_dir is None:
        warnings.append("input/ directory not located; source_sections heading check skipped")
        return

    heading_cache: dict[Path, list[str]] = {}
    for entry in entries:
        eid = entry.data.get("id", "<unknown>")
        for ref in entry.data.get("source_sections", []):
            if "#" not in ref:
                errors.append(f"[{eid}] source_sections entry missing '#': {ref}")
                continue
            raw_path, section = ref.split("#", 1)
            rel_name = raw_path[len("input/"):] if raw_path.startswith("input/") else raw_path
            target = (input_dir / rel_name).resolve()
            if not target.is_file():
                errors.append(f"[{eid}] source_sections file missing: {target}")
                continue
            if target not in heading_cache:
                heading_cache[target] = [
                    line.lstrip("#").strip()
                    for line in target.read_text(encoding="utf-8").splitlines()
                    if line.lstrip().startswith("#")
                ]
            pattern = re.compile(rf"^{re.escape(section)}(?:[\s　]|$)")
            if not any(pattern.match(h) for h in heading_cache[target]):
                errors.append(f"[{eid}] source_sections anchor '#{section}' not found in {rel_name}")


def extract_entry_block(md_text: str, anchor: str) -> str | None:
    """Slice one material block from <a id='anchor'></a> to the next anchor or EOF."""
    tag = f'<a id="{anchor}"></a>'
    start = md_text.find(tag)
    if start == -1:
        return None
    next_anchor = md_text.find('<a id="', start + len(tag))
    return md_text[start:] if next_anchor == -1 else md_text[start:next_anchor]


def extract_subsection(block: str, header_prefix: str) -> str | None:
    """Extract markdown subsection text from '### <header_prefix>...' up to next '### ' or EOF."""
    m = re.search(rf"^###\s+{re.escape(header_prefix)}[^\n]*\n", block, flags=re.MULTILINE)
    if not m:
        return None
    rest = block[m.end():]
    next_h = re.search(r"^###\s+", rest, flags=re.MULTILINE)
    return rest if next_h is None else rest[: next_h.start()]


def validate_addition_prose(entries: list[LoadedEntry], errors: list[str]) -> list[dict[str, Any]]:
    """Validate word counts, short comments, Q&A blocks, and banned terms on the 6 new letters."""
    metrics: list[dict[str, Any]] = []
    for entry in entries:
        d = entry.data
        eid = d["id"]
        target = resolve_under_root(entry.root, d["file"])
        block = extract_entry_block(target.read_text(encoding="utf-8"), d["anchor"])
        if block is None:
            errors.append(f"[{eid}] failed to extract block for anchor {d['anchor']}")
            continue

        body_raw = extract_subsection(block, "可直读正文")
        if body_raw is None:
            errors.append(f"[{eid}] missing '### 可直读正文' section")
            continue
        body_clean = strip_markdown_quote(body_raw)
        han_count = count_han(body_clean)
        non_ws = len(re.sub(r"\s+", "", body_clean))
        if not (150 <= han_count <= 350):
            errors.append(
                f"[{eid}] body Han character count {han_count} outside [150, 350]"
            )

        comment_section = extract_subsection(block, "艾莉娅可选短评") or extract_subsection(
            block, "莉拉可选短评"
        )
        if comment_section is None:
            errors.append(f"[{eid}] missing optional short comment section")
            comment_stripped = ""
        else:
            quote_lines = [
                strip_markdown_quote(line)
                for line in comment_section.splitlines()
                if line.lstrip().startswith(">")
            ]
            comment_quote = "".join(quote_lines).strip()
            comment_stripped = comment_quote.strip("「」“”\"' ")
            if not (5 <= len(comment_stripped) <= 20):
                errors.append(
                    f"[{eid}] short comment length {len(comment_stripped)} outside [5, 20]: {comment_quote}"
                )

        qa_section = extract_subsection(block, "玩家追问示例")
        if qa_section is None:
            errors.append(f"[{eid}] missing '### 玩家追问示例' section")
            qa_quote = ""
        else:
            q_match = re.search(r"\*\*玩家主动追问\*\*[：:]", qa_section)
            ans_lines = [
                strip_markdown_quote(line)
                for line in qa_section.splitlines()
                if line.lstrip().startswith(">")
            ]
            qa_quote = "\n".join(ans_lines).strip()
            if not q_match or not qa_quote:
                errors.append(f"[{eid}] Q&A section missing question or companion reply quote")

        player_facing = "\n".join([body_clean, comment_stripped, qa_section or ""])
        for term in BANNED_PLAYER_TERMS:
            if term in player_facing:
                errors.append(f"[{eid}] forbidden term '{term}' found in player-facing text")
        stage_hits = STAGE_DIR_RE.findall(body_clean + "\n" + comment_stripped + "\n" + qa_quote)
        if stage_hits:
            errors.append(f"[{eid}] stage-direction italics detected in player prose: {stage_hits}")

        metrics.append(
            {
                "id": eid,
                "han_count": han_count,
                "non_ws_count": non_ws,
                "comment_len": len(comment_stripped),
                "comment": comment_stripped,
            }
        )
    return metrics


def per_save_deliverables(entries: list[LoadedEntry]) -> dict[str, dict[str, Any]]:
    """Compute exact deliverable entry IDs per single-companion save."""
    shared_ids = [e.data["id"] for e in entries if e.data.get("audience") == "shared"]
    report: dict[str, dict[str, Any]] = {}
    for companion in COMPANION_SAVES:
        private_ids = [e.data["id"] for e in entries if e.data.get("audience") == companion]
        all_ids = shared_ids + private_ids
        report[companion] = {
            "shared": shared_ids,
            "private": private_ids,
            "total": len(all_ids),
            "all": all_ids,
        }
    return report


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    """Parse CLI arguments."""
    script_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--narrative-root",
        default=str((script_dir.parent / "c-narrative").resolve()),
        help="Root directory holding c-narrative/v2-index.json and its relative files",
    )
    parser.add_argument(
        "--additions-root",
        default=str(script_dir),
        help="Root directory holding c-letters/v2-index.additions.json and its relative files",
    )
    parser.add_argument(
        "--input-dir",
        default=None,
        help="Optional path to read-only Aria-Module-00..06 directory",
    )
    parser.add_argument(
        "--strict-inputs",
        action="store_true",
        help="Fail if the read-only input/ module directory cannot be found",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Emit machine-readable validation summary as JSON",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    """Run dual-root index, DAG, prose, and per-save isolation checks."""
    args = parse_args(argv)
    narrative_root = Path(args.narrative_root).resolve()
    additions_root = Path(args.additions_root).resolve()
    repo_root = additions_root.parent.parent
    input_dir = resolve_input_dir(args.input_dir, repo_root)

    errors: list[str] = []
    warnings: list[str] = []

    if args.strict_inputs and input_dir is None:
        errors.append("strict-inputs requested, but input/ module directory was not found")

    try:
        base_index = load_index(narrative_root / "v2-index.json", expected_count=11)
        add_index = load_index(additions_root / "v2-index.additions.json", expected_count=6)
    except (FileNotFoundError, ValueError, json.JSONDecodeError) as exc:
        print(f"VALIDATION FAILED: {exc}", file=sys.stderr)
        return 1

    base_entries = [
        LoadedEntry("c-narrative", narrative_root, item) for item in base_index["materials"]
    ]
    add_entries = [
        LoadedEntry("c-letters", additions_root, item) for item in add_index["materials"]
    ]
    merged = base_entries + add_entries

    if len(merged) != 17:
        errors.append(f"expected 17 merged materials, got {len(merged)}")

    for entry in merged:
        validate_entry_schema(entry, errors)

    validate_graph_and_series(merged, errors)
    check_source_sections(merged, input_dir, errors, warnings)
    prose_metrics = validate_addition_prose(add_entries, errors)
    deliverables = per_save_deliverables(merged)

    for companion, info in deliverables.items():
        if len(info["shared"]) != 8 or len(info["private"]) != 3 or info["total"] != 11:
            errors.append(
                f"save '{companion}' expected 8 shared + 3 private = 11 materials, "
                f"got {len(info['shared'])} + {len(info['private'])} = {info['total']}"
            )

    summary = {
        "status": "PASS" if not errors else "FAIL",
        "narrative_root": str(narrative_root),
        "additions_root": str(additions_root),
        "input_dir": str(input_dir) if input_dir else None,
        "counts": {"base": len(base_entries), "additions": len(add_entries), "merged": len(merged)},
        "prose_metrics": prose_metrics,
        "per_save_deliverables": deliverables,
        "warnings": warnings,
        "errors": errors,
        "disclaimer": (
            "Mechanical script checks schema, dual-root resolution, DAG acyclicity, "
            "per-save visibility, and prose bounds only; it does NOT prove in-game delivery is implemented."
        ),
    }

    if args.json:
        print(json.dumps(summary, ensure_ascii=False, indent=2))
    else:
        print(f"Status: {summary['status']}")
        print(f"Base root:      {narrative_root} ({len(base_entries)} entries)")
        print(f"Additions root: {additions_root} ({len(add_entries)} entries)")
        print(f"Input dir:      {input_dir or 'NOT FOUND (heading check skipped)'}")
        print(f"Merged total:   {len(merged)} entries")
        print("\nPer-save deliverable matrix (8 shared + 3 private = 11 per save):")
        for companion in COMPANION_SAVES:
            info = deliverables[companion]
            print(
                f"  - {companion}: total={info['total']} | shared={info['shared']} | private={info['private']}"
            )
        print("\nNew private letters prose check:")
        for m in prose_metrics:
            print(
                f"  - {m['id']}: body_han={m['han_count']} (non_ws={m['non_ws_count']}), "
                f"comment_len={m['comment_len']} 「{m['comment']}」"
            )
        if warnings:
            print("\nWarnings:")
            for w in warnings:
                print(f"  - {w}")
        if errors:
            print("\nErrors:")
            for e in errors:
                print(f"  - {e}")
        print(f"\nDisclaimer: {summary['disclaimer']}")

    return 0 if not errors else 1


if __name__ == "__main__":
    raise SystemExit(main())
