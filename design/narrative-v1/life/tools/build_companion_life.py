#!/usr/bin/env python3
"""Build design/narrative-v1/life/companion_life.json from the authored data modules.

Usage (from repo root):
    .venv/bin/python design/narrative-v1/life/tools/build_companion_life.py

Only reads design/narrative-v1/**.json to discover registered anim.*/audio.* IDs, and only
writes design/narrative-v1/life/companion_life.json. Any anim_ref/audio_ref that is not yet
registered on disk is set to null (schema-legal, 0 broken refs) and reported on stdout.
"""
from __future__ import annotations

import json
import os
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
LIFE_DIR = HERE.parent
DESIGN_ROOT = LIFE_DIR.parent
sys.path.insert(0, str(HERE))

from life_helpers import C, NC, ANY  # noqa: E402
import data_home_camp  # noqa: E402
import data_weather_season_discovery  # noqa: E402
import data_mining_fishing_night  # noqa: E402
import data_afk_day_hazard  # noqa: E402

ID_RE = re.compile(r"^[a-z0-9_]+(\.[a-z0-9_]+)+$")


def registered_ids() -> set[str]:
    ids: set[str] = set()

    def walk(o):
        if isinstance(o, dict):
            i = o.get("id")
            if isinstance(i, str) and ID_RE.match(i):
                ids.add(i)
            for v in o.values():
                walk(v)
        elif isinstance(o, list):
            for v in o:
                walk(v)

    for root, _dirs, files in os.walk(DESIGN_ROOT):
        rp = Path(root)
        parts = set(rp.relative_to(DESIGN_ROOT).parts)
        if parts & {"fixtures", "examples", "reports", "life"}:
            continue
        for f in files:
            if f.endswith(".json"):
                try:
                    walk(json.loads((rp / f).read_text(encoding="utf-8")))
                except (json.JSONDecodeError, UnicodeDecodeError):
                    pass
    manifest = DESIGN_ROOT / "schemas" / "id_manifest.json"
    for p in json.loads(manifest.read_text(encoding="utf-8")).get("registered_props", []):
        ids.add(p["id"])
    return ids


def witness(scope_spec: str | None, comps: list[str]) -> dict:
    if scope_spec and scope_spec.startswith("private:"):
        who = C[scope_spec.split(":", 1)[1]]
        return {
            "scope": "companion_private",
            "allowed_knowers": [who],
            "excluded_companions": [c for c in C.values() if c != who],
            "shareable_in_group_banter": False,
            "requires_explicit_disclosure": True,
        }
    return {
        "scope": "party_present",
        "allowed_knowers": ["player", "present_party"],
        "shareable_in_group_banter": True,
        "requires_explicit_disclosure": False,
    }


def build_record(r: dict, known: set[str], unbound: list[str]) -> dict:
    comps = [C[ch] for ch in r["comps"]]
    alive = [{"op": "alive", "companion": c, "expected": True} for c in comps]
    state_preds = [NC, alive[0] if len(alive) == 1 else ANY(*alive)]
    state_preds += r.get("gate", [])
    trig = list(r["trig"]) + [{"op": "cooldown_ready", "cooldown_key": r["id"]}]

    anim = r.get("anim")
    audio = r.get("audio")
    if anim and anim not in known:
        unbound.append(f"{r['id']}: anim {anim}")
        anim = None
    if audio and audio not in known:
        unbound.append(f"{r['id']}: audio {audio}")
        audio = None
    deps = [d for d in r.get("deps", [])]
    missing = [d for d in deps if d not in known]
    if missing:
        raise SystemExit(f"{r['id']}: unresolved dependencies {missing}")

    fb_mode, fb_behavior = r["fb"]
    bark = r.get("bark")
    if bark is not None:
        assert len(bark) <= 48 and "\n" not in bark, f"bark too long: {r['id']} ({len(bark)})"
    suffix = r["id"][len("life."):]
    rec = {
        "id": r["id"],
        "record_kind": "environmental_routine",
        "version": "1.0.0",
        "l10n_key": f"aria.narrative.life.{suffix}" if bark else None,
        "owner": "@companion-life",
        "priority": r.get("pri", "P1"),
        "dependencies": deps,
        "state_predicates": state_preds,
        "outcome_or_purpose": r["out"],
        "source_of_truth": {
            "authority": "local_game_deterministic",
            "epistemic_layer": "save_observed",
            "persistence_store": "entity_nbt" if r.get("persist") else "ephemeral_session",
            "llm_may_mutate_state": False,
            "notes": "Ambient routine selected by the local life scheduler (rank 86-100); cooldown keyed by record id; never writes world blocks or containers.",
        },
        "fallback": {
            "mode": fb_mode,
            "behavior": fb_behavior,
            "fallback_ref_id": None,
            "fallback_line_zh": bark,
            "offline_safe": True,
        },
        "cost_class": "local_zero_cost",
        "epistemic_layer": "save_observed",
        "witness_scope": witness(r.get("scope"), comps),
        "title_zh": r["title"],
        "category": r["cat"],
        "applicable_companions": comps,
        "trigger_context": {
            "predicates": trig,
            "optional_mod_tags": r.get("mods", []),
            "requires_third_party_mod": False,
        },
        "prop_usage": {
            "primary_prop_id": r.get("prop"),
            "prop_owner": r["owner"],
            "graceful_substitute_zh": r["sub"],
        },
        "world_protection": {"modifies_player_builds": False, "modifies_player_storage": False},
        "behavior": {
            "duration_seconds_min": r["dur"][0],
            "duration_seconds_max": r["dur"][1],
            "local_only": True,
            "zero_llm_calls": True,
            "anim_ref": anim,
            "audio_ref": audio,
            "optional_bark_zh": bark,
            "prefers_silence": r["sil"],
            "routine_description_zh": r["desc"],
        },
    }
    return rec


def main() -> int:
    known = registered_ids()
    all_src = (
        data_home_camp.RECORDS
        + data_weather_season_discovery.RECORDS
        + data_mining_fishing_night.RECORDS
        + data_afk_day_hazard.RECORDS
    )
    seen: set[str] = set()
    unbound: list[str] = []
    records = []
    for r in all_src:
        if r["id"] in seen:
            raise SystemExit(f"duplicate id {r['id']}")
        seen.add(r["id"])
        records.append(build_record(r, known, unbound))
    bundle = {
        "schema_version": "1.0.0",
        "collection_id": "life.collection.companion_life_v1",
        "records": records,
    }
    out = LIFE_DIR / "companion_life.json"
    out.write_text(json.dumps(bundle, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    cats: dict[str, int] = {}
    for rec in records:
        cats[rec["category"]] = cats.get(rec["category"], 0) + 1
    print(f"wrote {out} records={len(records)}")
    print("by category:", json.dumps(cats, ensure_ascii=False))
    silent = sum(1 for rec in records if rec["behavior"]["prefers_silence"])
    print(f"prefers_silence={silent} with_bark={sum(1 for rec in records if rec['behavior']['optional_bark_zh'])}")
    if unbound:
        print(f"unbound refs nulled ({len(unbound)}):")
        for u in unbound:
            print("  ", u)
    else:
        print("all anim/audio refs bound to registered IDs")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
