#!/usr/bin/env python3
"""Offline single-command validator for Aria narrative-v1 design deliverables.

Usage:
  .venv/bin/python design/narrative-v1/validation/run_validation.py
  .venv/bin/python design/narrative-v1/validation/run_validation.py --mode foundation
  .venv/bin/python design/narrative-v1/validation/run_validation.py --mode full

Zero external packages (Python 3.12 stdlib only). Nonzero exit code on any failure.
Writes recorded reports to:
  - design/narrative-v1/validation/reports/validation_report.json
  - design/narrative-v1/validation/reports/validation_report.md
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import sys
from pathlib import Path
from typing import Any

# Ensure sibling imports work regardless of CWD
VALIDATION_DIR = Path(__file__).resolve().parent
if str(VALIDATION_DIR) not in sys.path:
    sys.path.insert(0, str(VALIDATION_DIR))

from graph_and_state import (  # noqa: E402
    ExtractedRecord,
    check_adapter_mapping_coverage,
    check_playable_slice_integrity,
    check_prompt_author_only_secrets,
    check_prompt_file_budget_regression,
    compute_unique_inventory,
    extract_records_from_document,
    load_schema_constraints,
    run_all_graph_and_state_checks,
)
from scenario_runner import run_all_acceptance_suites  # noqa: E402
from schema_checker import Draft202012Validator, SchemaRegistry, ValidationError  # noqa: E402

WAVE_2_PLUS_DIRS: tuple[str, ...] = (
    "characters",
    "prologue",
    "quests",
    "relationships",
    "romance",
    "mortality",
    "party",
    "survival",
    "interactions",
    "animations",
    "life",
    "dialogue",
    "dynamic",
    "audio",
    "slice",
)


def infer_schema_for_file(rel_path: Path, doc: Any) -> str | None:
    """Deterministically bind a narrative-v1 content JSON file to its Draft 2020-12 schema."""
    if isinstance(doc, dict) and isinstance(doc.get("$schema"), str):
        base = doc["$schema"].rsplit("/", 1)[-1]
        if base.endswith(".schema.json"):
            return base

    parts = [p.lower() for p in rel_path.parts]
    fname = rel_path.name.lower()

    if parts[0] == "world" or "world_lore" in fname:
        return "world_lore.schema.json"
    if parts[0] == "prologue" or parts[0] == "quests":
        return "quest_node.schema.json"
    if parts[0] == "characters":
        if any(tok in fname for tok in ("quest", "chapter", "side_quest", "node")):
            return "quest_node.schema.json"
        return "character.schema.json"
    if parts[0] in ("relationships", "romance"):
        return "relationship_romance.schema.json"
    if parts[0] in ("mortality", "survival"):
        return "mortality_survival.schema.json"
    if parts[0] == "party":
        return "party_protocol.schema.json"
    if parts[0] in ("interactions", "life"):
        return "interaction_life.schema.json"
    if parts[0] == "animations":
        return "animation.schema.json"
    if parts[0] == "dialogue":
        return "dialogue_event.schema.json"
    if parts[0] == "dynamic":
        return "dynamic_memory.schema.json"
    if parts[0] == "audio":
        return "audio_cue.schema.json"

    # Fallback inference from record_kind or keys
    if isinstance(doc, dict):
        if {"eras", "factions", "secrets"} <= set(doc.keys()):
            return "world_lore.schema.json"
        rk = str(doc.get("record_kind", "")).lower()
        kind_map = {
            "world_era": "world_lore.schema.json",
            "world_faction": "world_lore.schema.json",
            "world_lore": "world_lore.schema.json",
            "world_document": "world_lore.schema.json",
            "world_secret": "world_lore.schema.json",
            "character": "character.schema.json",
            "quest_node": "quest_node.schema.json",
            "dialogue_event": "dialogue_event.schema.json",
            "relationship_romance": "relationship_romance.schema.json",
            "mortality_survival": "mortality_survival.schema.json",
            "party_protocol": "party_protocol.schema.json",
            "interaction_life": "interaction_life.schema.json",
            "animation": "animation.schema.json",
            "dynamic_memory": "dynamic_memory.schema.json",
            "audio_cue": "audio_cue.schema.json",
        }
        if rk in kind_map:
            return kind_map[rk]
    return None


def discover_production_json_files(design_root: Path) -> list[Path]:
    """Find all production content JSON files under design_root (excluding schemas/ and validation/)."""
    files: list[Path] = []
    for path in sorted(design_root.rglob("*.json")):
        rel = path.relative_to(design_root)
        top = rel.parts[0] if rel.parts else ""
        if top in ("schemas", "validation", "reviews"):
            continue
        if rel.name.upper() == "MANIFEST.JSON":
            continue
        files.append(path)
    return files


def detect_mode(design_root: Path, requested_mode: str) -> str:
    if requested_mode in ("foundation", "full"):
        return requested_mode
    # Auto mode: full if any Wave 2+ JSON content exists, else foundation
    for subdir in WAVE_2_PLUS_DIRS:
        candidate = design_root / subdir
        if candidate.exists() and any(candidate.rglob("*.json")):
            return "full"
    return "foundation"


def validate_schema_examples(
    schemas_dir: Path,
    registry: SchemaRegistry,
    validator: Draft202012Validator,
) -> dict[str, Any]:
    """Verify valid_*.json pass and invalid_*.json fail against their target schemas."""
    examples_dir = schemas_dir / "examples"
    results: list[dict[str, Any]] = []
    all_ok = True

    if not examples_dir.exists():
        return {"present": False, "passed": True, "examples": []}

    for path in sorted(examples_dir.glob("*.json")):
        stem = path.stem  # e.g. valid_quest_node or invalid_quest_node
        expect_valid = stem.startswith("valid_")
        expect_invalid = stem.startswith("invalid_")
        if not (expect_valid or expect_invalid):
            continue
        domain_part = stem.split("_", 1)[1]
        schema_name = f"{domain_part}.schema.json"
        schema_doc = registry.get_schema_by_name(schema_name)
        if schema_doc is None:
            all_ok = False
            results.append(
                {
                    "file": str(path),
                    "schema": schema_name,
                    "expected": "valid" if expect_valid else "invalid",
                    "passed": False,
                    "error_count": 1,
                    "detail": f"Target schema {schema_name} not found",
                }
            )
            continue

        try:
            instance = json.loads(path.read_text(encoding="utf-8"))
        except Exception as exc:  # noqa: BLE001
            all_ok = False
            results.append(
                {
                    "file": str(path),
                    "schema": schema_name,
                    "expected": "valid" if expect_valid else "invalid",
                    "passed": False,
                    "error_count": 1,
                    "detail": f"JSON parse error: {exc}",
                }
            )
            continue

        errs = validator.validate(instance, schema_doc, file_label=str(path))
        ok = (len(errs) == 0) if expect_valid else (len(errs) > 0)
        if not ok:
            all_ok = False
        results.append(
            {
                "file": str(path),
                "schema": schema_name,
                "expected": "valid" if expect_valid else "invalid",
                "passed": ok,
                "error_count": len(errs),
                "sample_errors": [e.to_dict() for e in errs[:3]],
            }
        )

    return {"present": True, "passed": all_ok, "examples": results}


def run_negative_fixtures(
    neg_dir: Path,
    registry: SchemaRegistry,
    validator: Draft202012Validator,
    constraints: dict[str, Any],
) -> dict[str, Any]:
    """Run every deliberately broken negative fixture and prove each defect is caught."""
    manifest_path = neg_dir / "manifest.json"
    if not manifest_path.exists():
        return {
            "passed": False,
            "total": 0,
            "caught": 0,
            "missed": 0,
            "error": f"Missing negative fixture manifest: {manifest_path}",
            "fixtures": [],
        }

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    entries = manifest.get("fixtures", [])
    fixture_results: list[dict[str, Any]] = []
    caught_count = 0

    for entry in entries:
        fname = entry["file"]
        fpath = neg_dir / fname
        expected_validator = entry["expected_validator"]
        expected_codes = set(entry.get("expected_codes", []))
        schema_name = entry.get("schema")
        desc = entry.get("description", "")

        if not fpath.exists():
            fixture_results.append(
                {
                    "file": fname,
                    "description": desc,
                    "expected_validator": expected_validator,
                    "expected_codes": sorted(expected_codes),
                    "caught": False,
                    "detail": f"Fixture file missing: {fpath}",
                }
            )
            continue

        if expected_validator == "slice_integrity":
            # Negative fixture is a Markdown slice document referencing missing IDs / mismatched beat timestamps
            dummy_anims = [
                ExtractedRecord(
                    record_id="anim.shared.wax_letter_open",
                    data={"record_kind": "animation", "timing_beats": [{"beat_index": 1, "timestamp_ms": 650}]},
                    source_file="fixture_stub",
                    json_path="$",
                )
            ]
            sl_findings, _ = check_playable_slice_integrity(
                fpath,
                known_ids={"anim.shared.wax_letter_open", "char.aria"},
                records=dummy_anims,
            )
            detected_codes = [f.code for f in sl_findings]
            prioritized = [f.message for f in sl_findings if not expected_codes or f.code in expected_codes]
            sample_messages = (prioritized or [f.message for f in sl_findings])[:5]
        elif expected_validator == "adapter_mapping_coverage":
            am_findings, _ = check_adapter_mapping_coverage(fpath)
            detected_codes = [f.code for f in am_findings]
            prioritized = [f.message for f in am_findings if not expected_codes or f.code in expected_codes]
            sample_messages = (prioritized or [f.message for f in am_findings])[:5]
        elif expected_validator == "prompt_secret_scan":
            pr_findings, _ = check_prompt_author_only_secrets([fpath])
            detected_codes = [f.code for f in pr_findings]
            prioritized = [f.message for f in pr_findings if not expected_codes or f.code in expected_codes]
            sample_messages = (prioritized or [f.message for f in pr_findings])[:5]
        elif expected_validator == "prompt_budget_guard":
            pb_findings, _ = check_prompt_file_budget_regression(fpath)
            detected_codes = [f.code for f in pb_findings]
            prioritized = [f.message for f in pb_findings if not expected_codes or f.code in expected_codes]
            sample_messages = (prioritized or [f.message for f in pb_findings])[:5]
        else:
            doc = json.loads(fpath.read_text(encoding="utf-8"))
            if expected_validator == "schema_checker":
                target_schema = registry.get_schema_by_name(schema_name) if schema_name else None
                if target_schema is None:
                    # Use inline schema in manifest fallback if Wave 1 schema not yet present
                    inline_schema = entry.get("fallback_inline_schema")
                    if inline_schema:
                        target_schema = registry.register_document(inline_schema, uri=f"urn:aria:fixture:{fname}")
                if target_schema is not None:
                    errs = validator.validate(doc, target_schema, file_label=str(fpath))
                    detected_codes = [e.keyword for e in errs]
                    sample_messages = [e.message for e in errs[:5]]
            elif expected_validator == "unique_inventory":
                recs = extract_records_from_document(doc, str(fpath))
                inv = compute_unique_inventory(recs)
                if inv["total_excluded_duplicates"] > 0:
                    detected_codes = [d["reason"] for d in inv["excluded_details"]]
                    sample_messages = [
                        f"Excluded {inv['total_excluded_duplicates']} duplicate/cosmetic swap(s) out of {inv['total_raw_records']} raw records"
                    ]
            else:
                recs = extract_records_from_document(doc, str(fpath))
                gs_res = run_all_graph_and_state_checks(
                    recs,
                    mode="full",
                    strict_refs=True,
                    registered_props=frozenset(constraints["registered_props"]),
                    allowed_prefixes=tuple(constraints["allowed_prefixes"]),
                    allowed_predicate_ops=frozenset(constraints["allowed_predicate_ops"]),
                    allowed_effect_ops=frozenset(constraints["allowed_effect_ops"]),
                )
                err_findings = [f for f in gs_res["findings"] if f["severity"] == "error"]
                detected_codes = [f["code"] for f in err_findings]
                prioritized = [f["message"] for f in err_findings if not expected_codes or f["code"] in expected_codes]
                sample_messages = (prioritized or [f["message"] for f in err_findings])[:5]

        matched = sorted(set(detected_codes) & expected_codes) if expected_codes else detected_codes
        is_caught = len(matched) > 0
        if is_caught:
            caught_count += 1

        fixture_results.append(
            {
                "file": fname,
                "description": desc,
                "expected_validator": expected_validator,
                "expected_codes": sorted(expected_codes),
                "detected_codes": sorted(set(detected_codes)),
                "matched_codes": matched,
                "caught": is_caught,
                "sample_messages": sample_messages,
            }
        )

    total = len(entries)
    missed = total - caught_count
    return {
        "passed": total > 0 and missed == 0,
        "total": total,
        "caught": caught_count,
        "missed": missed,
        "fixtures": fixture_results,
    }


def render_markdown_report(report: dict[str, Any]) -> str:
    """Render concise, auditable Markdown validation report."""
    lines: list[str] = []
    status_badge = "PASS" if report["overall_passed"] else "FAIL"
    lines.append(f"# Aria Narrative-v1 Offline Validation Report (`{status_badge}`)")
    lines.append("")
    lines.append(f"- **Timestamp (UTC)**: `{report['timestamp_utc']}`")
    lines.append(f"- **Command**: `{report['command']}`")
    lines.append(f"- **Mode**: `{report['mode']}` (requested: `{report['requested_mode']}`)")
    lines.append(f"- **Exit Code**: `{report['exit_code']}`")
    lines.append(f"- **Python**: `{report['python_version']}` (stdlib only, zero external packages)")
    lines.append("")

    # Summary table
    lines.append("## 1. Gate Summary")
    lines.append("")
    lines.append("| Gate | Status | Details |")
    lines.append("|---|---|---|")
    si = report["schema_integrity"]
    lines.append(
        f"| Schema Integrity (Draft 2020-12) | {'PASS' if si['passed'] else 'FAIL'} | "
        f"{si['schemas_checked']} schemas checked, {si['error_count']} error(s) |"
    )
    se = report["schema_examples"]
    lines.append(
        f"| Schema Valid/Invalid Examples | {'PASS' if se['passed'] else 'FAIL'} | "
        f"{len(se['examples'])} example(s) verified |"
    )
    ps = report["production_schema_validation"]
    lines.append(
        f"| Production Content Schema Validation | {'PASS' if ps['passed'] else 'FAIL'} | "
        f"{ps['files_checked']} file(s) checked, {ps['error_count']} error(s) |"
    )
    pg = report["production_graph_and_state"]
    lines.append(
        f"| Production Graph/State/Safety/Privacy | {'PASS' if pg['passed'] else 'FAIL'} | "
        f"{pg['record_count']} record(s), {pg['error_count']} error(s), {pg['warning_count']} warning(s), "
        f"{len(pg['deferred_cross_wave_refs'])} deferred cross-wave ref(s) |"
    )
    pm = report["positive_mini_corpus"]
    lines.append(
        f"| Positive Mini-Corpus Graph/State Fixture | {'PASS' if pm['passed'] else 'FAIL'} | "
        f"{pm['record_count']} record(s), {pm['error_count']} error(s) |"
    )
    nf = report["negative_fixtures"]
    lines.append(
        f"| Deliberately Broken Negative Fixtures | {'PASS' if nf['passed'] else 'FAIL'} | "
        f"{nf['caught']}/{nf['total']} defect fixture(s) caught |"
    )
    sc = report["scenario_suites"]
    lines.append(
        f"| Executable Acceptance Suites (1-6) | {'PASS' if sc['passed'] else 'FAIL'} | "
        f"{sc['passed_cases']}/{sc['total_cases']} deterministic cases passed |"
    )
    lines.append("")

    # Wave 5 cross-domain audit summary in report
    w5 = pg.get("wave5_cross_domain_audits", {})
    if any(isinstance(v, dict) and v.get("present") for v in w5.values()):
        lines.append("## 1b. Wave 5 Cross-Domain Deep Audit Summary")
        lines.append("")
        lines.append("| Cross-Domain Audit | Status | Metrics |")
        lines.append("|---|---|---|")
        dq = w5.get("dialogue_quality", {})
        if dq.get("present"):
            comp_str = ", ".join(
                f"{k.split('.')[-1]}={v['unique_lines']}(sil:{v['silence_beats']},——:{v.get('em_dash_lines', 0)}/{v.get('non_empty_line_count', 0)})"
                for k, v in dq.get("by_companion", {}).items()
            )
            dq_ok = (
                dq.get("cliche_hits", 0) == 0
                and dq.get("bubble_violations", 0) == 0
                and dq.get("em_dash_violations", 0) == 0
                and all(
                    v.get("meets_150_target") and v.get("meets_silence_target") and v.get("meets_em_dash_threshold", True)
                    for v in dq.get("by_companion", {}).values()
                )
            )
            lines.append(
                f"| Per-Companion Dialogue Quality | {'PASS' if dq_ok else 'FAIL'} | "
                f"{comp_str}; clichés={dq.get('cliche_hits', 0)}, bubble_violations={dq.get('bubble_violations', 0)}, em_dash_violations={dq.get('em_dash_violations', 0)} |"
            )
        aa = w5.get("anim_audio_bidirectional_sync", {})
        if aa.get("present"):
            lines.append(
                f"| Animations <-> Audio Hit-Point Sync | {'PASS' if aa.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{aa['anim_count']} anims, {aa['audio_count']} cues, "
                f"{aa['anim_to_audio_links_checked']} fwd / {aa['audio_to_anim_links_checked']} rev links, "
                f"{aa['error_count']} error(s) |"
            )
        il = w5.get("interaction_life_separation", {})
        if il.get("present"):
            lines.append(
                f"| Interactions <-> Life Separation | {'PASS' if il.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{il['interaction_count']} inter, {il['life_count']} life, overlap={il['id_overlap_count']}, "
                f"{il['error_count']} error(s) |"
            )
        dy = w5.get("dynamic_zero_mod_and_epistemic", {})
        if dy.get("present"):
            lines.append(
                f"| Dynamic Zero-Mod & Epistemic Provenance | {'PASS' if dy.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{dy['template_count']} templates, {dy['memory_count']} memory callbacks, {dy['error_count']} error(s) |"
            )
        sl = w5.get("playable_slice_integrity", {})
        if sl.get("present"):
            lines.append(
                f"| PLAYABLE_SLICE.md ID & Beat Sync | {'PASS' if sl.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{sl['cited_ids_count']} expanded IDs ({sl['missing_ids_count']} missing), "
                f"{sl['beat_citations_checked']} beat timestamps verified |"
            )
        psl = w5.get("prologue_spoiler_leaks", {})
        if psl.get("present"):
            lines.append(
                f"| Prologue 360/13 & 360/12 Spoiler Guard | {'PASS' if psl.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{psl['prologue_records_checked']} prologue node(s) checked, {psl['error_count']} error(s) |"
            )
        fwj = w5.get("fourth_wall_jargon", {})
        if fwj.get("present"):
            lines.append(
                f"| Player-Facing Fourth-Wall Jargon Guard | {'PASS' if fwj.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{fwj['fields_checked']} field(s) checked, {fwj['error_count']} error(s) |"
            )
        cgo = w5.get("canonical_grief_opt_out", {})
        if cgo.get("present"):
            lines.append(
                f"| Canonical Grief Opt-Out Cross-Module Parity | {'PASS' if cgo.get('error_count', 0) == 0 else 'FAIL'} | "
                f"deprecated={cgo['deprecated_hits']}, mort={cgo['mortality_canonical_refs']}, "
                f"dlg={cgo['dialogue_canonical_refs']}(multi={cgo['multi_silence_gated']}), "
                f"dyn={cgo['dynamic_canonical_refs']}, {cgo['error_count']} error(s) |"
            )
        amc = w5.get("adapter_mapping_coverage", {})
        if amc.get("present"):
            lines.append(
                f"| Adapter Mapping (v1.3.0-java-j1 & v1.2.0) | {'PASS' if amc.get('error_count', 0) == 0 else 'FAIL'} | "
                f"target={amc.get('target_version')}, J1={amc.get('j1_symbols_covered')}/{amc.get('j1_symbols_required')}, "
                f"v1.2.0={amc.get('v12_symbols_covered')}/{amc.get('v12_symbols_required')}, {amc.get('error_count', 0)} error(s) |"
            )
        pss = w5.get("prompt_secret_scan", {})
        if pss.get("present"):
            lines.append(
                f"| Companion Prompts Author-Only Secret Guard | {'PASS' if pss.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{pss.get('files_checked', 0)} file(s) checked ({pss.get('missing_files', 0)} missing), {pss.get('error_count', 0)} error(s) |"
            )
        pbg = w5.get("prompt_budget_guard", {})
        if pbg.get("present"):
            bstr = ", ".join(
                f"{k}={v['4_skills_raw_chars']}/{pbg.get('max_chars', 8000)}"
                for k, v in pbg.get("by_companion", {}).items()
            )
            lines.append(
                f"| Companion PromptLoader 8000-Char Budget Guard | {'PASS' if pbg.get('error_count', 0) == 0 else 'FAIL'} | "
                f"{bstr} (4 skills, 0 truncated), {pbg.get('error_count', 0)} error(s) |"
            )
        lines.append("")

    # Production errors section (always numbered cleanly)
    lines.append("## 2. Production Defects Found")
    lines.append("")
    if ps["error_count"] > 0 or pg["error_count"] > 0 or si["error_count"] > 0:
        for err in si.get("errors", [])[:20]:
            lines.append(f"- **[SCHEMA INTEGRITY]** `{err['file']}` `{err['schema_path']}`: {err['message']}")
        for f_res in ps.get("files", []):
            for err in f_res.get("errors", [])[:20]:
                lines.append(f"- **[SCHEMA]** `{err['file']}` `{err['path']}` ({err['keyword']}): {err['message']}")
        for finding in pg.get("findings", []):
            if finding["severity"] == "error":
                lines.append(
                    f"- **[{finding['check']}/{finding['code']}]** `{finding['record_id']}` at `{finding['path']}`: {finding['message']}"
                )
    else:
        lines.append("- None (`0` schema integrity errors, `0` production schema errors, `0` production graph/state/safety/privacy errors).")
    lines.append("")

    # Negative fixtures proof table
    lines.append("## 3. Negative Fixture Proof Matrix")
    lines.append("")
    lines.append("| Fixture | Validator | Expected Defect Code(s) | Caught? | Sample Detection |")
    lines.append("|---|---|---|---|---|")
    for fx in nf["fixtures"]:
        sample = fx.get("sample_messages", [""])[0].replace("|", "\\|")[:110] if fx.get("sample_messages") else fx.get("detail", "")
        lines.append(
            f"| `{fx['file']}` | `{fx['expected_validator']}` | `{', '.join(fx['expected_codes'])}` | "
            f"{'CAUGHT' if fx['caught'] else 'MISSED'} | {sample} |"
        )
    lines.append("")

    # 6 Acceptance suites breakdown
    lines.append("## 4. Executable Acceptance Suites (ACCEPTANCE.md 1-6)")
    lines.append("")
    lines.append("| Suite | Passed | Failed | Total |")
    lines.append("|---|---:|---:|---:|")
    for s_name, s_data in sc["suites"].items():
        lines.append(f"| `{s_name}` | {s_data['passed']} | {s_data['failed']} | {s_data['total']} |")
    lines.append("")

    # Modeled Call Budget Table
    lines.append("## 5. Modeled Inference Call Budget Table (Non-Measured Architectural Bounds)")
    lines.append("")
    lines.append("> **Disclaimer**: " + sc["coverage_limits"]["call_budget_disclaimer"])
    lines.append("")
    lines.append("| Interaction Class | Cost Class | Max Calls/Turn | Per-Tick Calls | Speakers | Offline Fallback |")
    lines.append("|---|---|---:|---:|---|---|")
    for row in sc["call_budget_table"]:
        lines.append(
            f"| `{row['interaction_class']}` | `{row['cost_class']}` | {row['max_llm_calls_per_turn']} | "
            f"{row['per_tick_calls']} | {row['speakers_invoked']} | `{row['offline_fallback']}` |"
        )
    lines.append("")

    # Unique inventory counters
    inv = pg["inventory"]
    lines.append("## 6. Production Unique Inventory Audit")
    lines.append("")
    lines.append(
        f"- **Total Raw Records**: `{inv['total_raw_records']}` | "
        f"**Total Unique Records**: `{inv['total_unique_records']}` | "
        f"**Excluded Duplicates/Cosmetic Swaps**: `{inv['total_excluded_duplicates']}`"
    )
    lines.append("")
    lines.append("| Category | Raw | Unique | Excluded | Acceptance Target | Remaining Gap |")
    lines.append("|---|---:|---:|---:|---:|---:|")
    for cat, stats in inv["by_category"].items():
        if stats["raw_count"] == 0 and stats["acceptance_target"] is None:
            continue
        tgt = "-" if stats["acceptance_target"] is None else str(stats["acceptance_target"])
        lines.append(
            f"| `{cat}` | {stats['raw_count']} | {stats['unique_count']} | "
            f"{stats['excluded_duplicates']} | {tgt} | {stats['remaining_gap']} |"
        )
    lines.append("")

    # Explicit coverage limits
    cov = sc["coverage_limits"]
    lines.append("## 7. Explicit Coverage Limits & Uncovered States")
    lines.append("")
    lines.append("### Automatically Verified")
    for item in cov["automatically_verified"]:
        lines.append(f"- {item}")
    lines.append("")
    lines.append("### NOT Covered / Requires Live Runtime or Subjective Review")
    for item in cov["not_covered_or_uncovered_states"]:
        lines.append(f"- {item}")
    lines.append("")

    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Aria narrative-v1 offline validator")
    parser.add_argument(
        "--mode",
        choices=("auto", "foundation", "full"),
        default="auto",
        help="Validation mode: foundation (Wave 1), full (Waves 2-5), or auto-detect (default)",
    )
    parser.add_argument(
        "--design-root",
        type=Path,
        default=VALIDATION_DIR.parent,
        help="Path to design/narrative-v1 directory",
    )
    parser.add_argument(
        "--report-dir",
        type=Path,
        default=VALIDATION_DIR / "reports",
        help="Directory to write validation_report.json and validation_report.md",
    )
    parser.add_argument(
        "--verbose",
        action="store_true",
        help="Print detailed findings to stdout",
    )
    args = parser.parse_args(argv)

    design_root = args.design_root.resolve()
    schemas_dir = design_root / "schemas"
    fixtures_dir = VALIDATION_DIR / "fixtures"
    pos_dir = fixtures_dir / "positive"
    neg_dir = fixtures_dir / "negative"
    reports_dir = args.report_dir.resolve()
    reports_dir.mkdir(parents=True, exist_ok=True)

    resolved_mode = detect_mode(design_root, args.mode)

    # 1. Load schemas & run schema integrity self-check
    registry = SchemaRegistry(schemas_dir if schemas_dir.exists() else None)
    validator = Draft202012Validator(registry)
    schema_integrity_errors: list[ValidationError] = []
    loaded_schemas = registry.list_schemas()
    for sc in loaded_schemas:
        schema_integrity_errors.extend(validator.verify_schema_integrity(sc))

    schema_integrity_report = {
        "passed": len(schema_integrity_errors) == 0 and (len(loaded_schemas) > 0 if schemas_dir.exists() else True),
        "schemas_checked": len(loaded_schemas),
        "schema_files": sorted(str(s.path.name) for s in loaded_schemas if s.path),
        "error_count": len(schema_integrity_errors),
        "errors": [e.to_dict() for e in schema_integrity_errors],
    }

    # Load dynamic constraints from common.schema.json & id_manifest.json
    constraints = load_schema_constraints(schemas_dir)

    # 2. Validate schema valid_/invalid_ examples
    schema_examples_report = validate_schema_examples(schemas_dir, registry, validator)

    # 3. Validate all production content JSON files against their mapped schemas
    prod_files = discover_production_json_files(design_root)
    prod_schema_results: list[dict[str, Any]] = []
    prod_schema_error_count = 0
    prod_records: list[ExtractedRecord] = []
    loaded_domains: set[str] = set()

    for fpath in prod_files:
        rel = fpath.relative_to(design_root)
        loaded_domains.add(rel.parts[0])
        try:
            doc = json.loads(fpath.read_text(encoding="utf-8"))
        except Exception as exc:  # noqa: BLE001
            prod_schema_error_count += 1
            prod_schema_results.append(
                {
                    "file": str(rel),
                    "schema": None,
                    "passed": False,
                    "error_count": 1,
                    "errors": [
                        {
                            "file": str(fpath),
                            "path": "$",
                            "schema_path": "#",
                            "keyword": "json_parse",
                            "message": f"JSON parse error: {exc}",
                        }
                    ],
                }
            )
            continue

        prod_records.extend(extract_records_from_document(doc, str(rel)))
        schema_name = infer_schema_for_file(rel, doc)
        loaded_schema = registry.get_schema_by_name(schema_name) if schema_name else None
        if schema_name is None:
            prod_schema_error_count += 1
            prod_schema_results.append(
                {
                    "file": str(rel),
                    "schema": None,
                    "passed": False,
                    "error_count": 1,
                    "errors": [
                        {
                            "file": str(fpath),
                            "path": "$",
                            "schema_path": "#",
                            "keyword": "schema_binding",
                            "message": f"No schema binding mapped for {rel}",
                        }
                    ],
                }
            )
            continue
        if loaded_schema is None:
            prod_schema_error_count += 1
            prod_schema_results.append(
                {
                    "file": str(rel),
                    "schema": schema_name,
                    "passed": False,
                    "error_count": 1,
                    "errors": [
                        {
                            "file": str(fpath),
                            "path": "$",
                            "schema_path": "#",
                            "keyword": "schema_missing",
                            "message": f"Required schema {schema_name} missing under {schemas_dir}",
                        }
                    ],
                }
            )
            continue

        errs = validator.validate(doc, loaded_schema, file_label=str(rel))
        prod_schema_error_count += len(errs)
        prod_schema_results.append(
            {
                "file": str(rel),
                "schema": schema_name,
                "passed": len(errs) == 0,
                "error_count": len(errs),
                "errors": [e.to_dict() for e in errs],
            }
        )

    prod_schema_report = {
        "passed": prod_schema_error_count == 0,
        "files_checked": len(prod_files),
        "error_count": prod_schema_error_count,
        "files": prod_schema_results,
    }

    # 4. Run graph, state, safety, privacy, fallback, idempotency, Wave 5 cross-domain & inventory checks
    slice_path = design_root / "slice" / "PLAYABLE_SLICE.md"
    adapter_mapping_path = schemas_dir / "adapter_mapping.json"
    characters_dir = design_root / "characters"
    prod_gs = run_all_graph_and_state_checks(
        prod_records,
        mode=resolved_mode,
        strict_refs=(resolved_mode == "full"),
        registered_props=frozenset(constraints["registered_props"]),
        allowed_prefixes=tuple(constraints["allowed_prefixes"]),
        allowed_predicate_ops=frozenset(constraints["allowed_predicate_ops"]),
        allowed_effect_ops=frozenset(constraints["allowed_effect_ops"]),
        slice_path=slice_path if resolved_mode == "full" else None,
        adapter_mapping_path=adapter_mapping_path if (resolved_mode == "full" or adapter_mapping_path.exists()) else None,
        characters_dir=characters_dir if resolved_mode == "full" else None,
    )
    prod_gs["record_count"] = len(prod_records)

    # 5. Run positive mini-corpus fixture through graph_and_state (strict_refs=True)
    pos_corpus_path = pos_dir / "pos_mini_corpus.json"
    if pos_corpus_path.exists():
        pos_doc = json.loads(pos_corpus_path.read_text(encoding="utf-8"))
        pos_recs = extract_records_from_document(pos_doc, str(pos_corpus_path.name))
        pos_gs = run_all_graph_and_state_checks(
            pos_recs,
            mode="full",
            strict_refs=True,
            registered_props=frozenset(constraints["registered_props"]),
            allowed_prefixes=tuple(constraints["allowed_prefixes"]),
            allowed_predicate_ops=frozenset(constraints["allowed_predicate_ops"]),
            allowed_effect_ops=frozenset(constraints["allowed_effect_ops"]),
        )
        pos_gs["record_count"] = len(pos_recs)
    else:
        pos_gs = {"passed": False, "record_count": 0, "error_count": 1, "findings": [{"message": "Missing pos_mini_corpus.json"}]}

    # 6. Run deliberately broken negative fixtures
    neg_report = run_negative_fixtures(neg_dir, registry, validator, constraints)

    # 7. Run all 6 ACCEPTANCE.md deterministic scenario suites (+ Wave 5 live production traversal in full mode)
    suites_report = run_all_acceptance_suites(
        pos_dir,
        mode=resolved_mode,
        loaded_domains=sorted(loaded_domains),
        design_root=design_root,
    )

    overall_passed = (
        schema_integrity_report["passed"]
        and schema_examples_report["passed"]
        and prod_schema_report["passed"]
        and prod_gs["passed"]
        and pos_gs["passed"]
        and neg_report["passed"]
        and suites_report["passed"]
    )
    exit_code = 0 if overall_passed else 1

    cmd_str = ".venv/bin/python design/narrative-v1/validation/run_validation.py"
    if args.mode != "auto":
        cmd_str += f" --mode {args.mode}"

    full_report: dict[str, Any] = {
        "overall_passed": overall_passed,
        "exit_code": exit_code,
        "timestamp_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "command": cmd_str,
        "requested_mode": args.mode,
        "mode": resolved_mode,
        "python_version": sys.version.split()[0],
        "design_root": str(design_root),
        "schema_integrity": schema_integrity_report,
        "schema_examples": schema_examples_report,
        "production_schema_validation": prod_schema_report,
        "production_graph_and_state": prod_gs,
        "positive_mini_corpus": pos_gs,
        "negative_fixtures": neg_report,
        "scenario_suites": suites_report,
    }

    json_out = reports_dir / "validation_report.json"
    md_out = reports_dir / "validation_report.md"
    json_out.write_text(json.dumps(full_report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    md_out.write_text(render_markdown_report(full_report) + "\n", encoding="utf-8")

    # Crisp stdout summary
    print(f"=== Aria Narrative-v1 Validator [{resolved_mode}] : {'PASS' if overall_passed else 'FAIL'} (exit={exit_code}) ===")
    print(f"  Schemas checked      : {schema_integrity_report['schemas_checked']} (errors={schema_integrity_report['error_count']})")
    print(f"  Schema examples      : {len(schema_examples_report['examples'])} (passed={schema_examples_report['passed']})")
    print(f"  Production JSON files: {prod_schema_report['files_checked']} (schema_errors={prod_schema_report['error_count']})")
    print(f"  Production records   : {prod_gs['record_count']} (graph_state_errors={prod_gs['error_count']}, warnings={prod_gs['warning_count']}, deferred_refs={len(prod_gs['deferred_cross_wave_refs'])})")
    print(f"  Positive mini-corpus : {pos_gs['record_count']} records (errors={pos_gs['error_count']})")
    print(f"  Negative fixtures    : {neg_report['caught']}/{neg_report['total']} defects caught")
    print(f"  Acceptance suites 1-6: {suites_report['passed_cases']}/{suites_report['total_cases']} cases passed")
    print(f"  Reports written      : {json_out} , {md_out}")

    if args.verbose or not overall_passed:
        if schema_integrity_errors:
            print("\n[Schema Integrity Errors]")
            for e in schema_integrity_errors[:15]:
                print(f"  - {e.file} {e.schema_path}: {e.message}")
        if prod_schema_error_count:
            print("\n[Production Schema Errors]")
            for fr in prod_schema_results:
                for e in fr["errors"][:15]:
                    print(f"  - {e['file']} {e['path']} ({e['keyword']}): {e['message']}")
        if prod_gs["error_count"]:
            print("\n[Production Graph/State Errors]")
            for f in prod_gs["findings"]:
                if f["severity"] == "error":
                    print(f"  - [{f['check']}/{f['code']}] {f['record_id']} @ {f['path']}: {f['message']}")
        if not pos_gs["passed"]:
            print("\n[Positive Mini-Corpus Errors]")
            for f in pos_gs.get("findings", []):
                if f.get("severity") == "error":
                    print(f"  - [{f['check']}/{f['code']}] {f['record_id']}: {f['message']}")
        if not neg_report["passed"]:
            print("\n[Missed Negative Fixtures]")
            for fx in neg_report["fixtures"]:
                if not fx["caught"]:
                    print(f"  - {fx['file']}: expected {fx['expected_codes']}, detected {fx.get('detected_codes')}")
        if not suites_report["passed"]:
            print("\n[Failed Scenario Cases]")
            for s_data in suites_report["suites"].values():
                for case in s_data["cases"]:
                    if not case["passed"]:
                        print(f"  - {case['suite']}::{case['case_id']}: {case['summary']}")

    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
