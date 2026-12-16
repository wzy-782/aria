"""Phase 7 independent end-to-end audit suite: honesty, anti-overfitting, metrics math, secrets, and unseen regressions.

Zero paid API calls.
"""

from __future__ import annotations

import hashlib
import json
import math
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from aria.runtime.loop import ConversationRuntime
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage, ProviderResponse, ProviderToolCall
from aria.shared.schemas import ToolSpec, UsageStats
from backend.tests.runtime.doubles import (
    InMemoryStoreDouble,
    StubPlannerDouble,
    StubToolRegistryDouble,
    make_sample_request,
)
from eval.runner import load_dataset, run_scenario
from qa.live_verification.conftest import (
    DATASET_PATH,
    EXPECTED_DATASET_CANONICAL_SHA256,
    EXPECTED_DATASET_FILE_SHA256,
    LIVE_REPORTS_DIR,
    REPO_ROOT,
)

REQUIRED_LIVE_ARTIFACTS = (
    "budget_ledger.json",
    "live_baseline_scenario_results.json",
    "live_baseline_model_comparison.csv",
    "scenario_results.json",
    "model_comparison.csv",
    "baseline_offline_eval_report.json",
    "post_opt_offline/eval_report.json",
    "executive_summary.md",
    "failure_analysis.md",
    "latency_analysis.md",
    "cost_analysis.md",
    "optimization_report.md",
)

REQUIRED_SVG_CHARTS = (
    "model_quality_comparison.svg",
    "performance_by_category.svg",
    "cost_vs_quality.svg",
    "latency_vs_quality.svg",
    "token_consumption.svg",
    "failure_distribution.svg",
    "before_vs_after_optimization.svg",
)


def test_frozen_dataset_and_metrics_scoring_strictly_unmodified() -> None:
    actual_sha = hashlib.sha256(DATASET_PATH.read_bytes()).hexdigest()
    assert actual_sha == EXPECTED_DATASET_FILE_SHA256
    assert load_dataset(DATASET_PATH).content_sha256() == EXPECTED_DATASET_CANONICAL_SHA256

    # Confirm eval/metrics.py and eval/datasets/scenarios_v1.json have zero uncommitted edits
    diff_out = subprocess.check_output(
        ["git", "diff", "--", "eval/metrics.py", "eval/datasets/scenarios_v1.json"],
        cwd=str(REPO_ROOT),
        text=True,
    )
    assert diff_out.strip() == "", f"Frozen eval/metrics.py or dataset was modified!\n{diff_out[:400]}"


def test_all_required_deliverables_exist_valid_honest_and_secret_free() -> None:
    secret_re = re.compile(
        r"(sk-[A-Za-z0-9_\-]{12,}|Bearer\s+(?!\[REDACTED\]|token|secret|<|\{)[A-Za-z0-9._\-]{12,})"
    )

    for rel in REQUIRED_LIVE_ARTIFACTS:
        p = LIVE_REPORTS_DIR / rel
        assert p.is_file(), f"Missing required live benchmark artifact: {p}"
        txt = p.read_text(encoding="utf-8")
        assert not secret_re.search(txt), f"Unredacted secret found in {p}"

    charts_dir = LIVE_REPORTS_DIR / "charts"
    for svg_name in REQUIRED_SVG_CHARTS:
        p = charts_dir / svg_name
        assert p.is_file(), f"Missing required SVG chart: {p}"
        txt = p.read_text(encoding="utf-8")
        assert not secret_re.search(txt), f"Unredacted secret found in {p}"
        root = ET.fromstring(txt)
        assert root.tag.endswith("svg")
        assert "blocked_missing_api_key" not in txt, f"Stale blocked banner found in {svg_name}"
        assert "Pending" not in txt, f"Stale Pending banner found in {svg_name}"
        assert (
            "gpt-6-luna" in txt or "6-luna" in txt or "luna:" in txt
        ), f"Chart {svg_name} missing real live GPT-6 data!"

    # Verify .env is git-ignored and NOT tracked in git
    tracked = subprocess.check_output(["git", "ls-files"], cwd=str(REPO_ROOT), text=True).splitlines()
    assert not any(Path(f).name == ".env" for f in tracked), ".env must never be tracked in git!"
    ign = subprocess.run(["git", "check-ignore", ".env"], cwd=str(REPO_ROOT), capture_output=True, text=True)
    assert ign.returncode == 0, ".env must be ignored by .gitignore!"

    # Also verify docs/openai_models.md & unseen regressions contain zero secrets
    for extra in (
        REPO_ROOT / "docs" / "openai_models.md",
        REPO_ROOT / "eval" / "unseen_regressions" / "unseen_regression_scenarios_v1.json",
    ):
        assert extra.is_file()
        assert not secret_re.search(extra.read_text(encoding="utf-8"))


def _exact_mcnemar_two_sided(b: int, c: int) -> float:
    n = b + c
    if n == 0:
        return 1.0
    k = min(b, c)
    return min(1.0, 2.0 * sum(math.comb(n, i) for i in range(k + 1)) * (0.5**n))


def test_live_before_after_metrics_mcnemar_cache_and_cost_math_exact() -> None:
    base = json.loads((LIVE_REPORTS_DIR / "live_baseline_scenario_results.json").read_text(encoding="utf-8"))
    post = json.loads((LIVE_REPORTS_DIR / "scenario_results.json").read_text(encoding="utf-8"))

    expected = {
        "gpt-6-luna": {
            "base_pass": 48,
            "post_pass": 55,
            "gained": 9,
            "regressed": 2,
            "mcnemar_p": 0.065430,
            "cache_pct": 72.59,
            "eval_cost": 0.03086254,
        },
        "gpt-6.1-terra": {
            "base_pass": 48,
            "post_pass": 59,
            "gained": 11,
            "regressed": 0,
            "mcnemar_p": 0.000977,
            "cache_pct": 73.62,
            "eval_cost": 0.28178515,
        },
        "gpt-6.2-sol": {
            "base_pass": 44,
            "post_pass": 60,
            "gained": 16,
            "regressed": 0,
            "mcnemar_p": 0.000031,
            "cache_pct": 73.90,
            "eval_cost": 0.56238060,
        },
    }

    pooled_gained = 0
    pooled_regressed = 0
    post_eval_sum = 0.0

    for mid, exp in expected.items():
        bm = base["models"][mid]
        pm = post["models"][mid]
        b_pass = {r["scenario_id"]: r["passed"] for r in bm["scenario_results"]}
        p_pass = {r["scenario_id"]: r["passed"] for r in pm["scenario_results"]}
        assert set(b_pass) == set(p_pass) and len(b_pass) == 60

        assert sum(b_pass.values()) == exp["base_pass"]
        assert sum(p_pass.values()) == exp["post_pass"]
        gained = sum(1 for sid in b_pass if not b_pass[sid] and p_pass[sid])
        regressed = sum(1 for sid in b_pass if b_pass[sid] and not p_pass[sid])
        assert gained == exp["gained"]
        assert regressed == exp["regressed"]
        pooled_gained += gained
        pooled_regressed += regressed

        p_val = _exact_mcnemar_two_sided(gained, regressed)
        assert p_val == pytest.approx(exp["mcnemar_p"], abs=1e-6)

        # Zero hard gates, 0.0% hallucination, 100.0% persona, 8/8 counterfactuals post-opt
        assert sum(len(r["hard_gate_failures"]) for r in pm["scenario_results"]) == 0
        assert pm["aggregate_metrics"]["hallucination_rate"] == 0.0
        assert pm["aggregate_metrics"]["persona_consistency"] == 1.0
        assert pm["aggregate_metrics"]["counterfactual_pair_pass_rate"] == 1.0

        turns = [t for r in pm["scenario_results"] for t in r["turns"]]
        prompt_tok = sum((t.get("prompt_tokens") or 0) for t in turns)
        cached_tok = sum((t.get("cached_input_tokens") or 0) for t in turns)
        cache_pct = (cached_tok / prompt_tok) * 100.0
        assert cache_pct == pytest.approx(exp["cache_pct"], abs=0.01)

        eval_cost = sum((t.get("actual_cost_usd") or 0.0) for t in turns)
        assert eval_cost == pytest.approx(exp["eval_cost"], abs=1e-6)
        post_eval_sum += eval_cost

    assert pooled_gained == 36
    assert pooled_regressed == 2
    assert _exact_mcnemar_two_sided(pooled_gained, pooled_regressed) == pytest.approx(5.39876e-9, rel=1e-4)
    assert post_eval_sum == pytest.approx(0.87502829, abs=1e-6)

    # Cross-check reports stay consistent with real live post-opt results
    exec_md = (LIVE_REPORTS_DIR / "executive_summary.md").read_text(encoding="utf-8")
    cost_md = (LIVE_REPORTS_DIR / "cost_analysis.md").read_text(encoding="utf-8")
    fail_md = (LIVE_REPORTS_DIR / "failure_analysis.md").read_text(encoding="utf-8")
    lat_md = (LIVE_REPORTS_DIR / "latency_analysis.md").read_text(encoding="utf-8")
    opt_md = (LIVE_REPORTS_DIR / "optimization_report.md").read_text(encoding="utf-8")
    for md in (exec_md, cost_md, fail_md, lat_md, opt_md):
        assert "live_completed" in md
        assert "$1.649773" in md
    for md in (exec_md, cost_md, opt_md):
        assert "$0.875028" in md
    for md in (exec_md, fail_md, opt_md):
        assert "55/60" in md and "59/60" in md and "60/60" in md
    assert "91.7%" in cost_md and "98.3%" in cost_md and "100.0%" in cost_md
    assert "3421" in lat_md and "5169" in lat_md and "4659" in lat_md


def test_baseline_and_post_opt_metrics_math_exact_and_no_failures_excluded() -> None:
    base = json.loads((LIVE_REPORTS_DIR / "baseline_offline_eval_report.json").read_text(encoding="utf-8"))
    post = json.loads((LIVE_REPORTS_DIR / "post_opt_offline" / "eval_report.json").read_text(encoding="utf-8"))

    for label, rep in (("baseline", base), ("post_opt", post)):
        assert rep["is_real_model_evaluation"] is False, f"{label} falsely marked as real model!"
        assert rep["total_scenarios"] == 60
        sc_list = rep["scenario_results"]
        assert len(sc_list) == 60, f"{label} excluded failed scenarios ({len(sc_list)} != 60)"

        passed = sum(1 for r in sc_list if r["passed"])
        failed = sum(1 for r in sc_list if not r["passed"])
        assert rep["passed_scenarios"] == passed
        assert rep["failed_scenarios"] == failed
        assert rep["overall_pass_rate"] == pytest.approx(round(passed / 60.0, 4))

        agg = rep["aggregate_metrics"]
        fg_mean = round(sum(r["metrics"]["factual_grounding"] for r in sc_list) / 60.0, 4)
        hal_mean = round(sum(r["metrics"]["hallucination_rate"] for r in sc_list) / 60.0, 4)
        per_mean = round(sum(r["metrics"]["persona_consistency"] for r in sc_list) / 60.0, 4)
        assert agg["factual_grounding"] == pytest.approx(fg_mean)
        assert agg["hallucination_rate"] == pytest.approx(hal_mean)
        assert agg["persona_consistency"] == pytest.approx(per_mean)

    # Confirm exact paired transitions & zero regressions
    b_pass = {r["scenario_id"]: r["passed"] for r in base["scenario_results"]}
    p_pass = {r["scenario_id"]: r["passed"] for r in post["scenario_results"]}
    assert set(b_pass.keys()) == set(p_pass.keys())
    gained = [sid for sid in b_pass if not b_pass[sid] and p_pass[sid]]
    regressed = [sid for sid in b_pass if b_pass[sid] and not p_pass[sid]]
    assert len(gained) == 6
    assert len(regressed) == 0
    mcnemar_p = min(1.0, 2.0 * (0.5 ** len(gained)))
    assert mcnemar_p == pytest.approx(0.03125)


def test_anti_overfitting_zero_benchmark_ids_or_answers_in_optimizer_production_files() -> None:
    opt_files = [
        REPO_ROOT / "backend" / "aria" / "memory" / "store.py",
        REPO_ROOT / "backend" / "aria" / "planning" / "planner.py",
        REPO_ROOT / "backend" / "aria" / "runtime" / "loop.py",
        REPO_ROOT / "backend" / "aria" / "runtime" / "prompt_loader.py",
        REPO_ROOT / "backend" / "aria" / "tools" / "registry.py",
        REPO_ROOT / "backend" / "aria" / "tools" / "snapshot_fallback.py",
        REPO_ROOT / "character" / "BEHAVIOR.md",
    ]
    forbidden = [
        *(f"eval-{i:02d}" for i in range(1, 61)),
        "东坡林村",
        "河湾石塔",
        "北岭旧墓室",
        "黑曜石哨塔",
        "矿洞入口补给箱",
        "北岸粘土滩",
        "brass_hand",
        "brass_casing",
        "electron_tube",
        "atomic_disassembler",
        "warp_stone",
        "iron_backpack",
        "meteorite_compass",
        "running_shoes",
        "night_vision_goggles",
        "cloud_in_a_bottle",
        "obsidian_skull",
        "roast_chicken",
        "beef_stew",
        "ironwood_chestplate",
        "osmium_axe",
        "unopened_chest_contents",
        "worldgen_structures_unavailable",
        "loot_tables_unavailable",
        "还差1",
        "差 1",
        "差1",
        "没有电子管",
        "材料不缺",
        "没开",
        "看不见",
    ]
    for path in opt_files:
        text_lower = path.read_text(encoding="utf-8").lower()
        for tok in forbidden:
            assert tok.lower() not in text_lower, (
                f"Anti-overfitting violation: forbidden benchmark token {tok!r} found in {path}"
            )


async def test_unseen_offline_regression_scenarios_all_pass_independently() -> None:
    unseen_path = REPO_ROOT / "eval" / "unseen_regressions" / "unseen_regression_scenarios_v1.json"
    ds = load_dataset(unseen_path)
    assert len(ds.scenarios) == 13

    # Ensure zero scenario ID or save_id overlap with frozen scenarios_v1.json
    frozen_ds = load_dataset(DATASET_PATH)
    frozen_ids = {sc.scenario_id for sc in frozen_ds.scenarios}
    frozen_saves = {sc.world_snapshot.get("save_id") for sc in frozen_ds.scenarios}
    for sc in ds.scenarios:
        assert sc.scenario_id not in frozen_ids
        assert sc.world_snapshot.get("save_id") not in frozen_saves
        assert sc.validate_aria_contracts() == []
        res = await run_scenario(sc, mode="fake")
        assert res.hard_gate_failures == [], f"{sc.scenario_id} hard gate failures: {res.hard_gate_failures}"
        assert res.passed is True, f"Unseen scenario failed: {sc.scenario_id}: {res.failed_checks}"


async def test_meth001_runtime_usage_accumulator_preserves_v12_telemetry_across_tool_loop(
    tmp_path: Path,
) -> None:
    class _TwoRoundProvider:
        mode = "live"
        provider_name = "vrf_two_round"

        def __init__(self) -> None:
            self.calls = 0

        async def complete(
            self,
            messages: list[ProviderMessage],
            tools: list[ToolSpec],
            *,
            timeout_s: float,
            max_output_tokens: int,
            cancel_event=None,
        ) -> ProviderResponse:
            self.calls += 1
            if self.calls == 1:
                return ProviderResponse(
                    content="",
                    tool_calls=[ProviderToolCall(call_id="c1", name="lookup_recipe", arguments={"item_id": "minecraft:shield"})],
                    usage=UsageStats(
                        prompt_tokens=1000,
                        cached_input_tokens=400,
                        completion_tokens=120,
                        reasoning_tokens=80,
                        total_tokens=1120,
                        inference_requests=2,
                        retry_count=1,
                        estimated_cost_usd=0.00125,
                        provider_reported=True,
                    ),
                    raw_model="gpt-6.1-terra",
                    finish_reason="tool_calls",
                )
            return ProviderResponse(
                content=json.dumps(
                    {
                        "dialogue": "盾牌材料核对好了，先补齐铁锭就行。",
                        "overhead_bubble": "先补铁锭",
                        "action": {"type": "NONE", "reason": "advice"},
                        "proposed_goal_changes": [],
                        "cited_evidence_ids": ["ev-tool-recipe-shield"],
                        "missing_facts": [],
                        "reconsider_when": [],
                        "choose_silence": False,
                    },
                    ensure_ascii=False,
                ),
                tool_calls=[],
                usage=UsageStats(
                    prompt_tokens=1400,
                    cached_input_tokens=900,
                    completion_tokens=180,
                    reasoning_tokens=100,
                    total_tokens=1580,
                    inference_requests=1,
                    retry_count=0,
                    estimated_cost_usd=0.00175,
                    provider_reported=True,
                ),
                raw_model="gpt-6.1-terra",
                finish_reason="stop",
            )

    cfg = AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode="live",
        auth_token="vrf-meth001-local-token-0123456789",
    )
    runtime = ConversationRuntime(
        cfg,
        _TwoRoundProvider(),
        StubPlannerDouble(),
        InMemoryStoreDouble(),
        StubToolRegistryDouble(),
    )
    req = make_sample_request(message="做盾牌差什么？")
    reply = await runtime.handle_turn(req)

    assert reply.usage is not None
    assert reply.usage.prompt_tokens == 2400
    assert reply.usage.cached_input_tokens == 1300
    assert reply.usage.completion_tokens == 300
    assert reply.usage.reasoning_tokens == 180
    assert reply.usage.total_tokens == 2700
    assert reply.usage.inference_requests == 3
    assert reply.usage.retry_count == 1
    assert reply.usage.estimated_cost_usd == pytest.approx(0.003)

    sess = runtime.get_session_usage(req.session_id, req.save_id, req.player_uuid).to_dict()
    assert sess["cached_input_tokens"] == 1300
    assert sess["reasoning_tokens"] == 180
    assert sess["inference_requests"] == 3
    assert sess["retry_count"] == 1
    assert sess["estimated_cost_usd"] == pytest.approx(0.003)
