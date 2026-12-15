#!/usr/bin/env python3
"""Self-verification for design/narrative-v1/life/companion_life.json.

Usage (from repo root):
    .venv/bin/python design/narrative-v1/life/tools/verify_life.py

Read-only. Runs:
  1. schema_checker on the bundle and on every record individually (interaction_life.schema.json)
  2. graph_and_state on the whole production corpus with strict_refs=True, filtered to life.* findings
  3. unique inventory for life_reactions (unique_count, excluded_duplicates)
  4. life-specific invariants (world protection, zero LLM, bark length, registered props/anim/audio,
     no duplicate descriptions/barks, category coverage, slice anchors present)
"""
from __future__ import annotations

import json
import sys
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
DESIGN_ROOT = HERE.parent.parent
VALIDATION = DESIGN_ROOT / "validation"
sys.path.insert(0, str(VALIDATION))

from schema_checker import Draft202012Validator, SchemaRegistry  # noqa: E402
from graph_and_state import (  # noqa: E402
    compute_unique_inventory,
    extract_records_from_document,
    load_schema_constraints,
    run_all_graph_and_state_checks,
)
from run_validation import discover_production_json_files  # noqa: E402

LIFE_FILE = DESIGN_ROOT / "life" / "companion_life.json"
SLICE_ANCHORS = [
    "life.camp.rain_return_dry_out",
    "life.camp.fire_tending_silence",
    "life.camp.post_rescue_recovery",
    "life.afk.breathing_room_zero_cloud",
]
CATEGORIES = [
    "home_room", "camp_routine", "weather_reaction", "optional_season_reaction", "first_discovery",
    "long_mining_trip", "fishing", "sleep_night", "afk_idle", "ordinary_day_beat", "hazard_notice",
]


def main() -> int:
    failures: list[str] = []
    registry = SchemaRegistry(DESIGN_ROOT / "schemas")
    validator = Draft202012Validator(registry)
    schema = registry.get_schema_by_name("interaction_life.schema.json")
    doc = json.loads(LIFE_FILE.read_text(encoding="utf-8"))

    bundle_errs = validator.validate(doc, schema, file_label=str(LIFE_FILE))
    rec_errs = 0
    for rec in doc["records"]:
        errs = validator.validate(rec, schema, file_label=rec["id"])
        rec_errs += len(errs)
        for e in errs[:3]:
            failures.append(f"schema {rec['id']}: {e}")
    print(f"[1] schema bundle errors={len(bundle_errs)} per-record errors={rec_errs} records={len(doc['records'])}")
    for e in bundle_errs[:10]:
        failures.append(f"schema bundle: {e}")

    constraints = load_schema_constraints(DESIGN_ROOT / "schemas")
    records = []
    for p in discover_production_json_files(DESIGN_ROOT):
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as exc:  # noqa: BLE001
            failures.append(f"parse {p}: {exc}")
            continue
        records.extend(extract_records_from_document(d, str(p.relative_to(DESIGN_ROOT))))
    res = run_all_graph_and_state_checks(
        records, mode="full", strict_refs=True,
        registered_props=frozenset(constraints["registered_props"]),
    )
    life_findings = [f for f in res["findings"] if str(f.get("record_id", "")).startswith("life.") or "life/" in str(f.get("file", ""))]
    print(f"[2] corpus graph_and_state strict_refs=True: passed={res['passed']} errors={res['error_count']} "
          f"warnings={res['warning_count']} corpus_records={len(records)} life_findings={len(life_findings)}")
    for f in life_findings:
        failures.append(f"graph {f}")

    inv = compute_unique_inventory(records)["by_category"].get("life_reactions", {})
    print(f"[3] life_reactions inventory: {json.dumps(inv)}")
    if inv.get("unique_count", 0) < 100 or inv.get("excluded_duplicates", 1) != 0:
        failures.append(f"inventory below target or duplicates: {inv}")

    known = {r.record_id for r in records} | set(constraints["registered_props"])
    props = set(constraints["registered_props"])
    descs, barks, cats = Counter(), Counter(), Counter()
    null_anim = null_audio = 0
    for rec in doc["records"]:
        b = rec["behavior"]
        wp = rec["world_protection"]
        if wp["modifies_player_builds"] or wp["modifies_player_storage"]:
            failures.append(f"{rec['id']}: world protection violated")
        if not (b["local_only"] and b["zero_llm_calls"] and rec["cost_class"] == "local_zero_cost"):
            failures.append(f"{rec['id']}: not local zero-cost")
        if rec["trigger_context"]["requires_third_party_mod"]:
            failures.append(f"{rec['id']}: requires mod")
        bark = b.get("optional_bark_zh")
        if bark:
            barks[bark] += 1
            if len(bark) > 48 or "\n" in bark:
                failures.append(f"{rec['id']}: bark >48 or multiline")
            if rec["l10n_key"] is None:
                failures.append(f"{rec['id']}: visible bark without l10n_key")
        if b["prefers_silence"] and bark:
            failures.append(f"{rec['id']}: prefers_silence but has bark")
        pid = rec["prop_usage"]["primary_prop_id"]
        if pid is not None and pid not in props:
            failures.append(f"{rec['id']}: unregistered prop {pid}")
        for key in ("anim_ref", "audio_ref"):
            v = b.get(key)
            if v is None:
                if key == "anim_ref":
                    null_anim += 1
                else:
                    null_audio += 1
            elif v not in known:
                failures.append(f"{rec['id']}: unregistered {key} {v}")
        descs[b["routine_description_zh"]] += 1
        cats[rec["category"]] += 1
        if b["duration_seconds_min"] > b["duration_seconds_max"]:
            failures.append(f"{rec['id']}: duration min>max")
    dup_desc = [d for d, n in descs.items() if n > 1]
    dup_bark = [d for d, n in barks.items() if n > 1]
    if dup_desc:
        failures.append(f"duplicate descriptions: {len(dup_desc)}")
    if dup_bark:
        failures.append(f"duplicate barks: {dup_bark}")
    missing_cats = [c for c in CATEGORIES if cats[c] == 0]
    if missing_cats:
        failures.append(f"missing categories: {missing_cats}")
    ids = {r["id"] for r in doc["records"]}
    missing_anchor = [a for a in SLICE_ANCHORS if a not in ids]
    if missing_anchor:
        failures.append(f"missing slice anchors: {missing_anchor}")
    print(f"[4] categories={dict(cats)}")
    print(f"    silent={sum(1 for r in doc['records'] if r['behavior']['prefers_silence'])} barks={sum(barks.values())} "
          f"unique_barks={len(barks)} null_anim={null_anim} null_audio={null_audio} dup_desc={len(dup_desc)}")
    print(f"    slice anchors present={len(SLICE_ANCHORS) - len(missing_anchor)}/{len(SLICE_ANCHORS)}")

    if failures:
        print(f"FAIL ({len(failures)})")
        for f in failures[:50]:
            print("  -", f)
        return 1
    print("ALL_LIFE_CHECKS_PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
