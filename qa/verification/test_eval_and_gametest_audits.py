"""Independent contract, honesty, anti-overfitting, and math audits for @gametest and @evaluation."""

from __future__ import annotations

import csv
import json
import subprocess
import sys
import zipfile
from pathlib import Path
from typing import Any

import pytest

from aria.shared.schemas import WorldSnapshot

from .conftest import REPO_ROOT

REQUIRED_EVAL_SCENARIO_FIELDS = {
    "scenario_id",
    "category",
    "title",
    "pack_id",
    "counterfactual_group",
    "world_snapshot",
    "available_tools_and_evidence",
    "adventure_history",
    "player_preferences",
    "conversation_history",
    "turns",
    "expected_factual_constraints",
    "acceptable_recommendations",
    "prohibited_unsupported_claims",
    "rubric",
}


# ---------------------------------------------------------------------------
# L3 Real Minecraft GameTest Independent Audit (@gametest)
# ---------------------------------------------------------------------------


def test_gametest_reports_exist_and_conform_to_contract() -> None:
    report_dir = REPO_ROOT / "reports" / "gametest"
    json_path = report_dir / "gametest_report.json"
    csv_path = report_dir / "gametest_report.csv"
    md_path = report_dir / "summary.md"
    mod_inv_path = report_dir / "mod_inventory.json"

    for p in (json_path, csv_path, md_path, mod_inv_path):
        assert p.exists(), f"Missing required @gametest report artifact: {p.relative_to(REPO_ROOT)}"
        assert p.stat().st_size > 20, f"Report artifact appears empty: {p.relative_to(REPO_ROOT)}"

    data = json.loads(json_path.read_text(encoding="utf-8"))
    assert data.get("execution_mode") == "real_minecraft_gametest", (
        f"GameTest execution_mode must be 'real_minecraft_gametest', got {data.get('execution_mode')!r}"
    )
    assert str(data.get("minecraft_version", "")).startswith("1.21.1")
    assert str(data.get("neoforge_version", "")).startswith("21.1")
    assert str(data.get("java_version", "")).startswith("21"), f"Expected Java 21, got {data.get('java_version')!r}"
    assert str(data.get("javac_version", "")).startswith("21"), f"Expected javac 21, got {data.get('javac_version')!r}"
    assert data.get("timestamp_utc")

    # Loaded mods must be real (must include minecraft + aria + at least 1 real 3rd-party mod)
    loaded_mods = data.get("loaded_mods")
    assert isinstance(loaded_mods, list) and len(loaded_mods) >= 3, (
        f"Expected minecraft + aria + real third-party mod(s) in loaded_mods, got: {loaded_mods}"
    )
    loaded_ids = {m["mod_id"] for m in loaded_mods if isinstance(m, dict) and "mod_id" in m}
    assert "minecraft" in loaded_ids, "minecraft missing from loaded_mods"
    non_core = loaded_ids - {"minecraft", "neoforge", "aria"}
    assert len(non_core) >= 1, f"No real third-party mods loaded in GameTest! loaded_ids={sorted(loaded_ids)}"
    for m in loaded_mods:
        for req_k in ("mod_id", "name", "version", "license", "source"):
            assert req_k in m and m[req_k], f"loaded_mods entry missing {req_k!r}: {m}"

    # Verify unavailable_or_skipped_mods and mcinsight_status structure
    assert isinstance(data.get("unavailable_or_skipped_mods"), list)
    mcinsight = data.get("mcinsight_status")
    assert isinstance(mcinsight, dict)
    for k in ("available", "verified_in_gametest", "detail"):
        assert k in mcinsight, f"mcinsight_status missing {k!r}"

    # Verify explicit denominators
    denoms = data.get("denominators")
    assert isinstance(denoms, dict) and len(denoms) >= 3
    assert int(denoms.get("registered_items_total", 0)) >= 1200, (
        f"Real Minecraft 1.21.1 + mods must have >=1200 registered items; got {denoms.get('registered_items_total')}. "
        "Suspected synthetic fixture instead of real BuiltInRegistries.ITEM!"
    )

    # Verify summary & per-mod breakdown mathematical consistency
    summary = data.get("summary")
    assert isinstance(summary, dict)
    for req_k in (
        "total_registered_items",
        "successfully_tested_items",
        "unsupported_items",
        "failed_item_ids",
        "recognition_coverage",
        "attribute_coverage",
        "recipe_coverage",
        "serialization_failures",
        "failure_categories",
    ):
        assert req_k in summary, f"summary missing required key {req_k!r}"

    per_mod = data.get("per_mod_breakdown")
    assert isinstance(per_mod, dict) and "minecraft" in per_mod
    assert int(per_mod["minecraft"]["total_registered_items"]) >= 1200, (
        f"Vanilla minecraft registry in 1.21.1 has ~1300+ items; got {per_mod['minecraft']['total_registered_items']}"
    )

    sum_registered = sum(int(m["total_registered_items"]) for m in per_mod.values())
    assert sum_registered == int(summary["total_registered_items"]), (
        f"per_mod_breakdown sum ({sum_registered}) != summary.total_registered_items ({summary['total_registered_items']})"
    )
    assert int(summary["total_registered_items"]) == int(denoms["registered_items_total"])

    sum_tested = sum(int(m["successfully_tested_items"]) for m in per_mod.values())
    assert sum_tested == int(summary["successfully_tested_items"]), (
        f"per_mod successfully_tested sum ({sum_tested}) != summary ({summary['successfully_tested_items']})"
    )

    # Check coverage bounds [0.0, 1.0]
    for cov_key in ("recognition_coverage", "attribute_coverage", "recipe_coverage"):
        val = float(summary[cov_key])
        assert 0.0 <= val <= 1.0, f"summary.{cov_key} out of [0, 1]: {val}"

    # Verify no synthetic test namespace leaked into GameTest registry report
    synthetic_suspects = {"zephyria", "starloom", "voidtech", "embercraft", "runeforge", "chronosmith", "fake_mod"}
    leaked = synthetic_suspects & set(per_mod.keys())
    assert not leaked, f"Synthetic namespaces found inside real_minecraft_gametest report: {leaked}"

    # Verify CSV parses cleanly and has rows matching per_mod_breakdown
    with csv_path.open("r", encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    assert len(rows) >= len(per_mod), (
        f"CSV has fewer rows ({len(rows)}) than per_mod_breakdown entries ({len(per_mod)})"
    )


def test_distributable_mod_jar_has_no_third_party_mods_or_gametest_bloat() -> None:
    """Aria's built mod JAR must remain slim and NEVER redistribute third-party mod JARs or API keys."""
    libs_dir = REPO_ROOT / "mod" / "build" / "libs"
    if not libs_dir.exists():
        pytest.skip("mod/build/libs not built yet")
    jars = [p for p in libs_dir.glob("aria-neoforge-*.jar") if "sources" not in p.name]
    if not jars:
        pytest.skip("No aria-neoforge JAR found in mod/build/libs")

    jar_path = sorted(jars)[-1]
    assert jar_path.stat().st_size < 2_000_000, f"Mod JAR unexpectedly large ({jar_path.stat().st_size}B); possible bundled dep!"
    with zipfile.ZipFile(jar_path, "r") as zf:
        names = zf.namelist()
    embedded_jars = [n for n in names if n.endswith(".jar")]
    assert not embedded_jars, f"Third-party JAR(s) bundled inside Aria JAR: {embedded_jars}"
    third_party_pkgs = [
        n
        for n in names
        if any(
            n.startswith(prefix)
            for prefix in (
                "top/theillusivec4/curios/",
                "artifacts/",
                "mekanism/",
                "com/simibubi/create/",
                "dev/shadowsoffire/",
            )
        )
    ]
    assert not third_party_pkgs, f"Third-party mod classes leaked into Aria JAR: {third_party_pkgs[:5]}"


# ---------------------------------------------------------------------------
# L4 Behavioral Evaluation Dataset, Metric, and Honesty Audit (@evaluation)
# ---------------------------------------------------------------------------


def _load_eval_scenarios() -> list[dict[str, Any]]:
    ds_path = REPO_ROOT / "eval" / "datasets" / "scenarios_v1.json"
    assert ds_path.exists(), "Missing eval/datasets/scenarios_v1.json"
    raw = json.loads(ds_path.read_text(encoding="utf-8"))
    if isinstance(raw, list):
        return raw
    if isinstance(raw, dict) and isinstance(raw.get("scenarios"), list):
        return raw["scenarios"]
    raise AssertionError("eval/datasets/scenarios_v1.json must be a list or {scenarios: [...]}")


def test_eval_dataset_size_20_categories_counterfactuals_and_real_world_snapshot_schema() -> None:
    scenarios = _load_eval_scenarios()
    assert len(scenarios) >= 50, f"Dataset requires >= 50 diverse scenarios, got {len(scenarios)}"

    ids = [s.get("scenario_id") for s in scenarios]
    assert len(set(ids)) == len(ids), "Duplicate scenario_id found in scenarios_v1.json!"

    categories: dict[str, int] = {}
    cf_groups: dict[str, list[dict[str, Any]]] = {}
    multi_turn_count = 0

    for idx, sc in enumerate(scenarios):
        missing = REQUIRED_EVAL_SCENARIO_FIELDS - set(sc.keys())
        assert not missing, f"Scenario #{idx} ({sc.get('scenario_id')}) missing contract fields: {sorted(missing)}"

        cat = str(sc["category"]).strip()
        assert cat, f"Empty category in {sc['scenario_id']}"
        categories[cat] = categories.get(cat, 0) + 1

        # Every world_snapshot MUST validate against REAL Aria WorldSnapshot Pydantic schema!
        ws = WorldSnapshot.model_validate(sc["world_snapshot"])
        assert ws.save_id and ws.session_id and ws.player_uuid

        turns = sc["turns"]
        assert isinstance(turns, list) and len(turns) >= 1, f"Empty turns in {sc['scenario_id']}"
        if len(turns) >= 2:
            multi_turn_count += 1

        cfg = sc.get("counterfactual_group")
        if cfg:
            cf_groups.setdefault(str(cfg), []).append(sc)

    assert len(categories) >= 20, (
        f"Dataset must cover all 20 required categories; only found {len(categories)}: {sorted(categories.keys())}"
    )
    underrepresented = {k: v for k, v in categories.items() if v < 2}
    assert not underrepresented, f"Every category should have >=2 distinct scenarios; found <2: {underrepresented}"
    assert multi_turn_count >= 10, f"Expected substantial multi-turn scenarios (>=10), got {multi_turn_count}"

    # Verify counterfactual groups have >=2 scenarios on the SAME pack_id with genuinely DIFFERENT snapshots
    valid_cf_groups = 0
    for grp, members in cf_groups.items():
        if len(members) >= 2:
            pack_ids = {m["pack_id"] for m in members}
            assert len(pack_ids) == 1, (
                f"Counterfactual group {grp!r} must share identical pack_id; got {pack_ids}"
            )
            snaps = [json.dumps(m["world_snapshot"], sort_keys=True, ensure_ascii=False) for m in members]
            assert len(set(snaps)) == len(snaps), (
                f"Counterfactual group {grp!r} has duplicate identical world_snapshots!"
            )
            valid_cf_groups += 1
    assert valid_cf_groups >= 3, f"Expected >=3 valid counterfactual groups, got {valid_cf_groups}"


def test_eval_dry_run_report_honesty_and_no_invented_tokens_or_costs() -> None:
    report_dir = REPO_ROOT / "reports" / "evaluation"
    json_path = report_dir / "eval_report.json"
    csv_path = report_dir / "eval_report.csv"
    md_path = report_dir / "summary.md"

    for p in (json_path, csv_path, md_path):
        assert p.exists(), f"Missing @evaluation artifact: {p.relative_to(REPO_ROOT)}"
        assert p.stat().st_size > 20

    report = json.loads(json_path.read_text(encoding="utf-8"))
    assert report.get("is_real_model_evaluation") is False, (
        "CRITICAL HONESTY VIOLATION: dry-run report MUST set is_real_model_evaluation: false!"
    )
    assert report.get("evaluation_mode") == "offline_dry_run", (
        f"Expected evaluation_mode='offline_dry_run', got {report.get('evaluation_mode')!r}"
    )

    # Ensure token counts and inference cost are NOT invented when provider does not report them
    agg = report.get("aggregate_metrics") or report.get("summary") or {}
    if "estimated_inference_cost_usd" in agg:
        assert agg["estimated_inference_cost_usd"] is None, (
            f"Dry-run report invented non-null cost: {agg['estimated_inference_cost_usd']!r}"
        )

    # Ensure Markdown summary loudly states it is an offline dry-run, NOT a real LLM score
    md_text = md_path.read_text(encoding="utf-8").lower()
    assert any(tok in md_text for tok in ("offline_dry_run", "dry-run", "dry run", "not a real", "非真实")), (
        "reports/evaluation/summary.md must clearly state this is an offline dry-run, not real cloud LLM evaluation!"
    )

    with csv_path.open("r", encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    assert len(rows) >= 50, f"eval_report.csv should contain >=50 scenario rows, got {len(rows)}"


def test_eval_cli_refuses_accidental_paid_live_calls_without_live_flag_and_key() -> None:
    """Running eval.cli run without --live or without API key MUST exit non-zero without touching the network."""
    cli_path = REPO_ROOT / "eval" / "cli.py"
    assert cli_path.exists(), "Missing eval/cli.py"

    env = {"PATH": "/usr/bin:/bin", "PYTHONPATH": f"{REPO_ROOT / 'backend'}:{REPO_ROOT}"}
    # 1. Missing --live flag
    p1 = subprocess.run(
        [
            sys.executable,
            "-m",
            "eval.cli",
            "run",
            "--model",
            "gpt-4.1-mini",
            "--endpoint",
            "https://api.example.invalid/v1",
            "--api-key-env",
            "ARIA_VERIFIER_MISSING_KEY",
        ],
        cwd=REPO_ROOT,
        env=env,
        capture_output=True,
        text=True,
        timeout=20,
    )
    assert p1.returncode != 0, f"eval.cli run succeeded without --live! stdout={p1.stdout} stderr={p1.stderr}"

    # 2. With --live but missing API key env var
    p2 = subprocess.run(
        [
            sys.executable,
            "-m",
            "eval.cli",
            "run",
            "--model",
            "gpt-4.1-mini",
            "--endpoint",
            "https://api.example.invalid/v1",
            "--api-key-env",
            "ARIA_VERIFIER_MISSING_KEY",
            "--live",
        ],
        cwd=REPO_ROOT,
        env=env,
        capture_output=True,
        text=True,
        timeout=20,
    )
    assert p2.returncode != 0, f"eval.cli run --live succeeded with missing API key! stdout={p2.stdout} stderr={p2.stderr}"
