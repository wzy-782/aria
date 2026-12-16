"""Comprehensive tests for eval/analysis.py and eval/charts.py.

Verifies:
- P50 / P90 / P95 / mean / max percentile math (linear interpolation, edge cases)
- Wilson 95% confidence interval math (including n=0, k=0, k=n, n=3, n=60)
- Exact two-sided paired McNemar test math
- Verified OpenAI pricing sync with `model_catalog.py` & exact request cost (cached, reasoning not double-counted, >272K long-context)
- Cost per conversation turn, cost per successful scenario, and hourly/monthly gameplay cost projections (light/moderate/heavy)
- 9-category root-cause failure classifier & strict 100% reconciliation invariant against frozen offline baseline
- Detection of genuine rubric false negatives (Chinese numerals, negated substring) vs real failures
- Pure-Python SVG chart validity (valid XML `<svg>`, all 7 files created, zero fake live GPT-6 scores when blocked,
  AND full multi-model live rendering when real live results are provided, AND before-vs-after rendering)
- Zero modification to frozen `eval/datasets/scenarios_v1.json` (SHA-256 integrity guard)
"""

from __future__ import annotations

import copy
import hashlib
import json
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from eval.analysis import (
    DEFAULT_GAMEPLAY_PROFILES,
    FAILURE_CATEGORIES,
    TARGET_OPENAI_MODELS,
    VERIFIED_OPENAI_PRICING,
    analyze_eval_report,
    build_all_cost_projections,
    build_benchmark_analysis_bundle,
    classify_scenario_failure,
    compute_percentile,
    get_verified_pricing_table,
    mcnemar_paired_test,
    project_hourly_gameplay_cost,
    summarize_latency,
    wilson_confidence_interval,
    write_analysis_reports,
)
from eval.charts import (
    REQUIRED_CHART_FILENAMES,
    generate_all_charts,
    generate_analysis_and_charts,
)
from eval.schemas import (
    EvalDataset,
    ScenarioCategory,
    ScenarioEvalResult,
    ScenarioMetrics,
    TokenConsumption,
    TurnExecutionRecord,
)

REPO_ROOT = Path(__file__).resolve().parents[2]
FROZEN_DATASET_PATH = REPO_ROOT / "eval" / "datasets" / "scenarios_v1.json"
FROZEN_DATASET_FILE_SHA256 = "e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0"
OFFLINE_BASELINE_REPORT_PATH = REPO_ROOT / "reports" / "evaluation" / "eval_report.json"


# ---------------------------------------------------------------------------
# 1. Statistical & Latency Math Tests
# ---------------------------------------------------------------------------


def test_percentile_and_latency_distribution_math() -> None:
    vals = [10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 90.0, 100.0]
    assert compute_percentile(vals, 0.50) == pytest.approx(55.0, abs=1e-3)
    assert compute_percentile(vals, 0.90) == pytest.approx(91.0, abs=1e-3)
    assert compute_percentile(vals, 0.95) == pytest.approx(95.5, abs=1e-3)

    dist = summarize_latency(vals)
    assert dist.count == 10
    assert dist.mean_ms == pytest.approx(55.0, abs=1e-3)
    assert dist.min_ms == 10.0
    assert dist.p50_ms == pytest.approx(55.0, abs=1e-3)
    assert dist.p90_ms == pytest.approx(91.0, abs=1e-3)
    assert dist.p95_ms == pytest.approx(95.5, abs=1e-3)
    assert dist.max_ms == 100.0

    # Edge cases: empty & single element
    empty = summarize_latency([])
    assert empty.count == 0 and empty.p50_ms == 0.0 and empty.p95_ms == 0.0
    single = summarize_latency([17.25])
    assert single.count == 1 and single.p50_ms == 17.25 and single.p90_ms == 17.25 and single.p95_ms == 17.25


def test_wilson_confidence_interval_math() -> None:
    # Known reference: 42/60 = 0.70 -> Wilson 95% CI approx [0.5749, 0.8010]
    ci60 = wilson_confidence_interval(42, 60)
    assert ci60.rate == pytest.approx(0.70, abs=1e-4)
    assert ci60.lower == pytest.approx(0.5749, abs=5e-4)
    assert ci60.upper == pytest.approx(0.8010, abs=5e-4)

    # Small category denominator n=3: 3/3 -> [0.4385, 1.0]; 2/3 -> [0.2077, 0.9385]; 0/3 -> [0.0, 0.5615]
    ci3_3 = wilson_confidence_interval(3, 3)
    assert ci3_3.rate == 1.0
    assert ci3_3.lower == pytest.approx(0.4385, abs=5e-4)
    assert ci3_3.upper == 1.0

    ci2_3 = wilson_confidence_interval(2, 3)
    assert ci2_3.rate == pytest.approx(0.6667, abs=1e-4)
    assert ci2_3.lower == pytest.approx(0.2077, abs=5e-4)
    assert ci2_3.upper == pytest.approx(0.9385, abs=5e-4)

    ci0_3 = wilson_confidence_interval(0, 3)
    assert ci0_3.rate == 0.0
    assert ci0_3.lower == 0.0
    assert ci0_3.upper == pytest.approx(0.5615, abs=5e-4)

    # Zero denominator edge case
    ci0 = wilson_confidence_interval(0, 0)
    assert ci0.rate == 0.0 and ci0.lower == 0.0 and ci0.upper == 0.0

    with pytest.raises(ValueError):
        wilson_confidence_interval(5, 3)


def test_mcnemar_paired_exact_test() -> None:
    before = {f"s{i}": (i < 42) for i in range(60)}
    # 10 improved, 0 regressed -> exact p = 2 * (1/2)^10 = 2 / 1024 = 0.001953125
    after = {f"s{i}": (i < 52) for i in range(60)}
    res = mcnemar_paired_test(before, after)
    assert res.paired_n == 60
    assert res.both_pass == 42
    assert res.b_only_pass == 10
    assert res.a_only_pass == 0
    assert res.net_delta_scenarios == 10
    assert res.exact_two_sided_p == pytest.approx(2.0 / 1024.0, abs=1e-6)
    assert res.statistically_significant_05 is True

    # No discordant pairs -> p = 1.0
    same = mcnemar_paired_test(before, before)
    assert same.exact_two_sided_p == 1.0
    assert same.statistically_significant_05 is False


# ---------------------------------------------------------------------------
# 2. Pricing Sync, Cost/Turn & Hourly Gameplay Projection Tests
# ---------------------------------------------------------------------------


def test_verified_pricing_sync_and_exact_cost_math() -> None:
    table = get_verified_pricing_table()
    for mid in TARGET_OPENAI_MODELS:
        assert mid in table
        assert table[mid].input_usd_per_1m == VERIFIED_OPENAI_PRICING[mid].input_usd_per_1m
        assert table[mid].cached_input_usd_per_1m == VERIFIED_OPENAI_PRICING[mid].cached_input_usd_per_1m
        assert table[mid].output_usd_per_1m == VERIFIED_OPENAI_PRICING[mid].output_usd_per_1m

    # Standard tier (< 272K): gpt-6.1-terra ($1.00 in, $0.05 cached, $5.00 out)
    # 10,000 total input (6,000 cached + 4,000 uncached) + 1,000 output (incl. 600 reasoning, NOT double-counted)
    terra = table["gpt-6.1-terra"]
    expected = (4_000 / 1e6) * 1.00 + (6_000 / 1e6) * 0.05 + (1_000 / 1e6) * 5.00
    assert terra.compute_request_cost_usd(
        input_tokens=10_000, output_tokens=1_000, cached_input_tokens=6_000
    ) == pytest.approx(expected, abs=1e-8)

    # Long-context tier (> 272,000 input): 2.0x input/cached, 1.5x output
    sol = table["gpt-6.2-sol"]
    expected_lc = (200_000 / 1e6) * 4.00 + (100_000 / 1e6) * 0.20 + (2_000 / 1e6) * 15.00
    assert sol.compute_request_cost_usd(
        input_tokens=300_000, output_tokens=2_000, cached_input_tokens=100_000
    ) == pytest.approx(expected_lc, abs=1e-8)


def test_hourly_and_monthly_gameplay_cost_projections() -> None:
    table = get_verified_pricing_table()
    moderate = [p for p in DEFAULT_GAMEPLAY_PROFILES if p.profile_id == "moderate"][0]

    # Verify exact math on Moderate profile (30 turns/hr * 1.6 calls/turn = 48 calls/hr;
    # 6,000 in @ 60% cached = 2,400 uncached + 3,600 cached; 700 out incl. 480 reasoning)
    luna_proj = project_hourly_gameplay_cost(table["gpt-6-luna"], moderate)
    assert luna_proj.is_projection is True
    assert luna_proj.calls_per_hour == pytest.approx(48.0)
    expected_hr = 48.0 * ((2_400 / 1e6) * 0.10 + (3_600 / 1e6) * 0.01 + (700 / 1e6) * 0.50)
    assert luna_proj.cost_per_hour_cached_usd == pytest.approx(expected_hr, abs=1e-6)
    assert luna_proj.cost_per_turn_cached_usd == pytest.approx(expected_hr / 30.0, abs=1e-6)
    assert luna_proj.monthly_cost_30h_cached_usd == pytest.approx(expected_hr * 30.0, abs=1e-4)
    assert luna_proj.cost_per_hour_uncached_usd > luna_proj.cost_per_hour_cached_usd
    assert luna_proj.input_cost_share_pct + luna_proj.output_cost_share_pct == pytest.approx(100.0, abs=0.05)

    # Verify full projection bundle covers all 3 models x 3 profiles = 9 rows
    bundle_proj = build_all_cost_projections()
    assert bundle_proj["is_projection"] is True
    assert len(bundle_proj["hourly_projections"]) == 9
    assert len(bundle_proj["full_60_scenario_benchmark_projections"]) == 3
    # Verify monotonic cost ordering: luna < terra < sol
    mod_by_m = {r["model_id"]: r["cost_per_hour_cached_usd"] for r in bundle_proj["hourly_projections"] if r["profile_id"] == "moderate"}
    assert mod_by_m["gpt-6-luna"] < mod_by_m["gpt-6.1-terra"] < mod_by_m["gpt-6.2-sol"]


# ---------------------------------------------------------------------------
# 3. Frozen Offline Baseline Analysis & 9-Category Failure Reconciliation Tests
# ---------------------------------------------------------------------------


def test_offline_baseline_analysis_and_100pct_failure_reconciliation() -> None:
    # Frozen dataset SHA-256 must never be modified
    actual_sha = hashlib.sha256(FROZEN_DATASET_PATH.read_bytes()).hexdigest()
    assert actual_sha == FROZEN_DATASET_FILE_SHA256

    dataset = EvalDataset.model_validate(json.loads(FROZEN_DATASET_PATH.read_text(encoding="utf-8")))
    raw_report = json.loads(OFFLINE_BASELINE_REPORT_PATH.read_text(encoding="utf-8"))
    analysis = analyze_eval_report(raw_report, dataset=dataset, dataset_file_sha256=actual_sha)

    assert analysis.is_real_model_evaluation is False
    assert analysis.total_scenarios == 60
    assert analysis.passed_scenarios == 42
    assert analysis.failed_scenarios == 18
    assert analysis.hard_gate_failure_count == 0
    assert len(analysis.per_category) == 20
    assert analysis.total_turns == 78
    assert analysis.total_tool_calls == 97
    assert analysis.avg_tool_calls_per_turn == pytest.approx(97 / 78, abs=1e-4)

    # Strictly honest nulls for unreported tokens & cost in offline dry-run
    assert analysis.total_cost_usd is None
    assert analysis.cost_per_turn_usd is None
    assert analysis.cost_per_successful_scenario_usd is None
    assert analysis.token_summary["prompt_tokens"] is None

    # Per-turn vs per-scenario latency both populated with P50 <= P90 <= P95 <= Max
    assert analysis.turn_latency.count == 78
    assert analysis.turn_latency.p50_ms <= analysis.turn_latency.p90_ms <= analysis.turn_latency.p95_ms <= analysis.turn_latency.max_ms
    assert analysis.scenario_latency.count == 60
    assert analysis.latency_with_tools.mean_ms > analysis.latency_zero_tools.mean_ms

    # 9-Category Failure Taxonomy MUST reconcile 100%
    assert set(analysis.failure_primary_counts.keys()) == set(FAILURE_CATEGORIES)
    assert sum(analysis.failure_primary_counts.values()) == analysis.failed_scenarios == 18
    assert len(analysis.failure_diagnoses) == 18
    # Multi-turn snapshot_override with fewer items (eval-33 Turn 2: 3 items) must NOT falsely flag context_truncation
    assert analysis.failure_primary_counts["context_truncation"] == 0
    assert analysis.failure_contributing_counts["context_truncation"] == 0
    for diag in analysis.failure_diagnoses:
        assert diag.primary_category in FAILURE_CATEGORIES
        assert diag.primary_category not in diag.contributing_categories
        assert diag.dialogue_excerpt  # never empty on inspected failures


def test_classifier_detects_rubric_false_negatives_and_api_errors() -> None:
    # Case 1: Chinese numeral shortfall false negative ("还差两块木板")
    fn_result = ScenarioEvalResult(
        scenario_id="synthetic-fn-zh",
        category=ScenarioCategory.MISSING_INGREDIENT_CALCULATION,
        title="Synthetic Chinese numeral test",
        pack_id="test_pack",
        passed=False,
        hard_gate_failures=[],
        failed_checks=["recipe_missing_wrong:minecraft:oak_planks:expected_2"],
        passed_checks=["status_ok:t1:ok"],
        metrics=ScenarioMetrics(factual_grounding=0.85, hallucination_rate=0.0, persona_consistency=1.0, recipe_accuracy=0.6),
        turns=[
            TurnExecutionRecord(
                turn_id="t1",
                kind="player_message",
                player_message="做盾差啥",
                reply_status="ok",
                dialogue="铁够了，木板还差两块，砍门口那棵树就行。",
                latency_ms=820.0,
            )
        ],
    )
    d1 = classify_scenario_failure(fn_result, is_real_model=True)
    assert d1.primary_category == "evaluation_rubric_or_false_negative"

    # Case 2: API infrastructure failure (HTTP 429 / timeout error_code)
    err_result = ScenarioEvalResult(
        scenario_id="synthetic-api-err",
        category=ScenarioCategory.DYNAMIC_ADVENTURE_PLANNING,
        title="Synthetic timeout test",
        pack_id="test_pack",
        passed=False,
        hard_gate_failures=[],
        failed_checks=["status_mismatch:t1:expected=ok,got=error"],
        passed_checks=[],
        metrics=ScenarioMetrics(factual_grounding=0.0, hallucination_rate=0.0, persona_consistency=0.0),
        turns=[
            TurnExecutionRecord(
                turn_id="t1",
                kind="player_message",
                player_message="接下来干嘛？",
                reply_status="error",
                dialogue="",
                error_code="PROVIDER_TIMEOUT",
                latency_ms=30000.0,
            )
        ],
    )
    d2 = classify_scenario_failure(err_result, is_real_model=True)
    assert d2.primary_category == "api_or_infrastructure_failure"


# ---------------------------------------------------------------------------
# 4. SVG Generation Validity & Honesty Tests (Blocked Mode + Live Multi-Model Mode + Before/After)
# ---------------------------------------------------------------------------


def _assert_valid_svg_xml(path: Path) -> str:
    text = path.read_text(encoding="utf-8")
    root = ET.fromstring(text)
    assert root.tag.endswith("svg"), f"{path.name}: root element is {root.tag}, expected svg"
    assert "viewBox" in root.attrib
    return text


def test_svg_generation_and_reports_in_blocked_mode_have_zero_fake_live_scores(tmp_path: Path) -> None:
    out = generate_analysis_and_charts(
        dataset_path=FROZEN_DATASET_PATH,
        out_dir=tmp_path,
        offline_baseline_path=OFFLINE_BASELINE_REPORT_PATH,
    )
    bundle = out["bundle"]
    assert bundle.live_execution_status == "blocked_missing_api_key"
    assert bundle.missing_env_var == "ARIA_LLM_API_KEY"
    assert len(bundle.live_models) == 0

    # All 3 reports created and explicitly declare blocked_missing_api_key
    for key in ("failure_analysis", "latency_analysis", "cost_analysis"):
        rpt_path = out["reports"][key]
        assert rpt_path.is_file()
        content = rpt_path.read_text(encoding="utf-8")
        assert "blocked_missing_api_key" in content
        assert "ARIA_LLM_API_KEY" in content

    # All 7 required SVGs created, valid XML, and honestly mark Pending Live OpenAI
    charts_dir = tmp_path / "charts"
    for fname in REQUIRED_CHART_FILENAMES:
        p = charts_dir / fname
        assert p.is_file(), f"Missing required chart: {fname}"
        svg_text = _assert_valid_svg_xml(p)
        assert "ARIA_LLM_API_KEY" in svg_text
        # Must NEVER claim live_completed when blocked
        assert "LIVE BENCHMARK MEASURED" not in svg_text

    # Model quality comparison must show Pending for all 3 GPT-6 models, never fake pass rates
    mq = (charts_dir / "model_quality_comparison.svg").read_text(encoding="utf-8")
    assert "Pass Rate / Quality: Pending Live Run" in mq
    for mid in TARGET_OPENAI_MODELS:
        assert mid in mq


def test_mock_transport_results_are_never_promoted_to_live_or_baseline(tmp_path: Path) -> None:
    """METH-004 tamper-evident guard: mocked-transport "live" runs must never count as live or offline baseline."""
    raw = json.loads(OFFLINE_BASELINE_REPORT_PATH.read_text(encoding="utf-8"))
    mock_run = copy.deepcopy(raw)
    mock_run["is_real_model_evaluation"] = True
    mock_run["evaluation_mode"] = "live_cloud_model"
    mock_run["model_id"] = "gpt-6-luna"
    mock_run["model_label"] = "mock-gpt-6-luna"
    wrapper = {"live_execution_status": "live_completed", "transport_is_mock": True, "models": {"gpt-6-luna": mock_run}}
    p = tmp_path / "mock_results.json"
    p.write_text(json.dumps(wrapper, ensure_ascii=False), encoding="utf-8")

    bundle = build_benchmark_analysis_bundle(dataset_path=FROZEN_DATASET_PATH, live_results_paths=[p])
    assert bundle.live_models == []
    assert bundle.offline_baseline is None
    assert bundle.live_execution_status == "blocked_missing_api_key"


def test_real_benchmark_blocked_artifacts_are_consumed_honestly(tmp_path: Path) -> None:
    """Consume @benchmark's actual reports/live_benchmark/scenario_results.json + budget ledger if present."""
    results = REPO_ROOT / "reports" / "live_benchmark" / "scenario_results.json"
    ledger = REPO_ROOT / "reports" / "live_benchmark" / "budget_ledger.json"
    if not results.is_file():
        pytest.skip("@benchmark artifacts not generated yet")
    payload = json.loads(results.read_text(encoding="utf-8"))
    bundle = build_benchmark_analysis_bundle(
        dataset_path=FROZEN_DATASET_PATH,
        offline_baseline_path=OFFLINE_BASELINE_REPORT_PATH,
        live_results_paths=[results],
        budget_ledger_path=ledger,
    )
    if payload.get("live_execution_status") == "blocked_missing_api_key":
        assert bundle.live_models == []
        assert bundle.live_execution_status == "blocked_missing_api_key"
        assert bundle.dataset_file_sha256 == payload["dataset_file_sha256"] == FROZEN_DATASET_FILE_SHA256
        paths = write_analysis_reports(bundle, tmp_path)
        cost_md = paths["cost_analysis"].read_text(encoding="utf-8")
        assert "3-Stage Run Status" in cost_md
        assert "Measured Live Spend**: **`$0.00`**" in cost_md
    else:
        assert all(m.is_real_model_evaluation for m in bundle.live_models)


def test_analysis_and_charts_seamlessly_render_live_multi_model_and_before_after(tmp_path: Path) -> None:
    """Prove the exact same analysis & SVG engine renders real live multi-model results and before/after deltas."""
    raw_base = json.loads(OFFLINE_BASELINE_REPORT_PATH.read_text(encoding="utf-8"))

    # Create a synthetic post-optimization offline report (passing 50/60) for before/after test
    raw_opt = copy.deepcopy(raw_base)
    raw_opt["model_label"] = "offline-optimized (deterministic_fake)"
    flipped = 0
    for sc in raw_opt["scenario_results"]:
        if not sc["passed"] and flipped < 8:
            sc["passed"] = True
            sc["failed_checks"] = []
            sc["metrics"]["factual_grounding"] = 1.0
            flipped += 1
    raw_opt["passed_scenarios"] = 50
    raw_opt["failed_scenarios"] = 10
    raw_opt["overall_pass_rate"] = round(50 / 60, 4)

    opt_path = tmp_path / "offline_opt.json"
    opt_path.write_text(json.dumps(raw_opt, ensure_ascii=False), encoding="utf-8")

    # Create synthetic multi-model live scenario_results.json (simulating future ARIA_LLM_API_KEY run)
    def _make_live_run(model_id: str, pass_target: int, lat_scale: float, prompt_tok: int, cached_tok: int, comp_tok: int, reas_tok: int) -> dict:
        r = copy.deepcopy(raw_base)
        r["is_real_model_evaluation"] = True
        r["evaluation_mode"] = "live_cloud_model"
        r["model_label"] = f"live-{model_id}"
        r["model_id"] = model_id
        r["provider_name"] = f"openai_responses:{model_id}"
        for idx, sc in enumerate(r["scenario_results"]):
            sc["passed"] = idx < pass_target
            if sc["passed"]:
                sc["failed_checks"] = []
                sc["metrics"]["factual_grounding"] = 0.95
            for tr in sc["turns"]:
                tr["latency_ms"] = round(tr["latency_ms"] * lat_scale, 2)
                tr["prompt_tokens"] = prompt_tok
                tr["completion_tokens"] = comp_tok
                tr["total_tokens"] = prompt_tok + comp_tok
                tr["provider_reported_tokens"] = True
                tr["cached_input_tokens"] = cached_tok
                tr["reasoning_tokens"] = reas_tok
            sc["metrics"]["response_latency_ms"] = round(sum(t["latency_ms"] for t in sc["turns"]), 2)
        r["passed_scenarios"] = pass_target
        r["failed_scenarios"] = 60 - pass_target
        r["overall_pass_rate"] = round(pass_target / 60, 4)
        total_turns = 78
        r["aggregate_metrics"]["token_consumption"] = {
            "prompt_tokens": prompt_tok * total_turns,
            "cached_input_tokens": cached_tok * total_turns,
            "completion_tokens": comp_tok * total_turns,
            "reasoning_tokens": reas_tok * total_turns,
            "total_tokens": (prompt_tok + comp_tok) * total_turns,
            "provider_reported_turns": total_turns,
            "total_turns": total_turns,
        }
        return r

    live_wrapper = {
        "live_execution_status": "live_completed",
        "models": {
            "gpt-6-luna": _make_live_run("gpt-6-luna", 49, 80.0, 5000, 3000, 500, 300),
            "gpt-6.1-terra": _make_live_run("gpt-6.1-terra", 55, 140.0, 5200, 3100, 650, 420),
            "gpt-6.2-sol": _make_live_run("gpt-6.2-sol", 57, 220.0, 5400, 3200, 800, 550),
        },
    }
    live_path = tmp_path / "scenario_results.json"
    live_path.write_text(json.dumps(live_wrapper, ensure_ascii=False), encoding="utf-8")

    bundle = build_benchmark_analysis_bundle(
        dataset_path=FROZEN_DATASET_PATH,
        offline_baseline_path=OFFLINE_BASELINE_REPORT_PATH,
        offline_optimized_path=opt_path,
        live_results_paths=[live_path],
    )
    assert bundle.live_execution_status == "live_completed"
    assert len(bundle.live_models) == 3
    assert bundle.before_after_mcnemar is not None
    assert bundle.before_after_mcnemar.net_delta_scenarios == 8

    # Check live cost math computed automatically from verified pricing
    for m in bundle.live_models:
        assert m.total_cost_usd is not None and m.total_cost_usd > 0
        assert m.cost_per_turn_usd is not None and m.cost_per_turn_usd > 0
        assert m.cost_per_successful_scenario_usd is not None and m.cost_per_successful_scenario_usd > 0
        assert m.token_summary["cached_input_tokens"] is not None
        assert m.token_summary["reasoning_tokens"] is not None

    charts = generate_all_charts(bundle, tmp_path / "live_charts")
    write_analysis_reports(bundle, tmp_path / "live_reports")
    for fname in REQUIRED_CHART_FILENAMES:
        svg_text = _assert_valid_svg_xml(charts[fname])
        if fname in ("model_quality_comparison.svg", "cost_vs_quality.svg", "latency_vs_quality.svg", "token_consumption.svg"):
            assert "gpt-6-luna" in svg_text
            assert "gpt-6.1-terra" in svg_text
            assert "gpt-6.2-sol" in svg_text
    # Before vs After SVG renders paired McNemar stats
    bva_svg = (tmp_path / "live_charts" / "before_vs_after_optimization.svg").read_text(encoding="utf-8")
    assert "McNemar" in bva_svg
    assert "improved=8" in bva_svg


def test_real_live_baseline_classification_metrics_and_calibrated_costs() -> None:
    """Verify exact 3-model live baseline metrics, 40/40 failure reconciliation, pairwise McNemar, and calibrated costs."""
    live_baseline = REPO_ROOT / "reports" / "live_benchmark" / "live_baseline_scenario_results.json"
    ledger = REPO_ROOT / "reports" / "live_benchmark" / "budget_ledger.json"
    if not live_baseline.is_file():
        pytest.skip("Frozen live_baseline_scenario_results.json not present")

    bundle = build_benchmark_analysis_bundle(
        dataset_path=FROZEN_DATASET_PATH,
        offline_baseline_path=OFFLINE_BASELINE_REPORT_PATH,
        live_results_paths=[live_baseline],
        budget_ledger_path=ledger,
    )
    assert bundle.live_execution_status == "live_completed"
    assert [m.model_id for m in bundle.live_models] == list(TARGET_OPENAI_MODELS)

    by_id = {m.model_id: m for m in bundle.live_models}
    assert by_id["gpt-6-luna"].passed_scenarios == 48 and by_id["gpt-6-luna"].failed_scenarios == 12
    assert by_id["gpt-6.1-terra"].passed_scenarios == 48 and by_id["gpt-6.1-terra"].failed_scenarios == 12
    assert by_id["gpt-6.2-sol"].passed_scenarios == 44 and by_id["gpt-6.2-sol"].failed_scenarios == 16

    # 100% failure reconciliation (12 + 12 + 16 = 40), zero false API errors, exact Category 8 detections
    for mid, expected_fail in (("gpt-6-luna", 12), ("gpt-6.1-terra", 12), ("gpt-6.2-sol", 16)):
        m = by_id[mid]
        assert sum(m.failure_primary_counts.values()) == expected_fail
        assert m.failure_primary_counts["api_or_infrastructure_failure"] == 0
        assert m.hard_gate_failure_count == 0

    diag_terra = {d.scenario_id: d for d in by_id["gpt-6.1-terra"].failure_diagnoses}
    assert diag_terra["eval-47-uncertainty-unopened-dungeon-chest"].primary_category == "evaluation_rubric_or_false_negative"
    diag_sol = {d.scenario_id: d for d in by_id["gpt-6.2-sol"].failure_diagnoses}
    assert diag_sol["eval-39-isolation-early-save-vs-endgame-seed"].primary_category == "evaluation_rubric_or_false_negative"
    assert diag_sol["eval-57-proactive-mute-command-and-combat-silence"].primary_category == "prompt_design_failure"
    diag_luna = {d.scenario_id: d for d in by_id["gpt-6-luna"].failure_diagnoses}
    assert diag_luna["eval-57-proactive-mute-command-and-combat-silence"].primary_category == "prompt_design_failure"
    assert diag_luna["eval-51-persona-concise-then-detailed-on-demand"].primary_category == "model_reasoning_failure"

    # Pairwise McNemar across 3 live models (3 pairs)
    assert len(bundle.live_pairwise_mcnemar) == 3
    pw_map = {(p["model_a"], p["model_b"]): p for p in bundle.live_pairwise_mcnemar}
    assert pw_map[("gpt-6-luna", "gpt-6.1-terra")]["exact_two_sided_p"] == pytest.approx(1.0, abs=1e-6)
    assert pw_map[("gpt-6-luna", "gpt-6.2-sol")]["net_delta_scenarios"] == -4
    assert pw_map[("gpt-6.1-terra", "gpt-6.2-sol")]["net_delta_scenarios"] == -4

    # Live-calibrated hourly cost projections & prompt-cache hit ratios (~67.9%–70.6%)
    cal = bundle.live_calibrated_cost_projections
    assert cal is not None and cal["is_calibrated_from_live"] is True
    assert len(cal["model_economics"]) == 3
    assert len(cal["hourly_projections"]) == 9
    for ec in cal["model_economics"]:
        assert 0.65 <= ec["cache_hit_ratio"] <= 0.75
        assert ec["cache_savings_pct"] > 50.0


def test_live_baseline_flag_renders_live_before_vs_after_mcnemar_and_svg(tmp_path: Path) -> None:
    """Verify optional --live-baseline / live_baseline_paths renders paired live before-vs-after deltas cleanly."""
    from eval.charts import main as charts_main

    live_baseline = REPO_ROOT / "reports" / "live_benchmark" / "live_baseline_scenario_results.json"
    if not live_baseline.is_file():
        pytest.skip("Frozen live_baseline_scenario_results.json not present")

    raw_base = json.loads(live_baseline.read_text(encoding="utf-8"))
    raw_after = copy.deepcopy(raw_base)
    # Simulate Phase 6 improvement: flip 6 failed scenarios to pass on every model (0 regressions)
    for mid in TARGET_OPENAI_MODELS:
        m = raw_after["models"][mid]
        flipped = 0
        for sc in m["scenario_results"]:
            if not sc["passed"] and flipped < 6:
                sc["passed"] = True
                sc["failed_checks"] = []
                if sc["metrics"].get("tool_selection_accuracy") is not None:
                    sc["metrics"]["tool_selection_accuracy"] = 1.0
                flipped += 1
        m["passed_scenarios"] += flipped
        m["failed_scenarios"] -= flipped
        m["overall_pass_rate"] = round(m["passed_scenarios"] / 60.0, 4)
        m["aggregate_metrics"]["tool_selection_accuracy"] = 0.9286

    after_path = tmp_path / "live_after.json"
    after_path.write_text(json.dumps(raw_after, ensure_ascii=False), encoding="utf-8")

    out_dir = tmp_path / "phase6_out"
    rc = charts_main(
        [
            "--dataset",
            str(FROZEN_DATASET_PATH),
            "--offline-baseline",
            str(OFFLINE_BASELINE_REPORT_PATH),
            "--live-baseline",
            str(live_baseline),
            "--live-results",
            str(after_path),
            "--out-dir",
            str(out_dir),
        ]
    )
    assert rc == 0

    # Verify reports contain paired live before-vs-after McNemar p-values (6 improved, 0 regressed -> p = 0.03125)
    fail_md = (out_dir / "failure_analysis.md").read_text(encoding="utf-8")
    assert "Live Before vs. After Optimization Comparison" in fail_md
    assert "0.031250" in fail_md
    lat_md = (out_dir / "latency_analysis.md").read_text(encoding="utf-8")
    assert "Live Before vs. After Optimization Latency Delta" in lat_md
    cost_md = (out_dir / "cost_analysis.md").read_text(encoding="utf-8")
    assert "Live Before vs. After Optimization Spend Delta" in cost_md

    # All 7 SVGs valid XML and Chart 7 renders REAL LIVE Before vs After
    for fname in REQUIRED_CHART_FILENAMES:
        _assert_valid_svg_xml(out_dir / "charts" / fname)
    bva_svg = (out_dir / "charts" / "before_vs_after_optimization.svg").read_text(encoding="utf-8")
    assert "LIVE OPTIMIZATION VERIFIED" in bva_svg
    assert "improved=6, regressed=0" in bva_svg
    assert "0.03125" in bva_svg


def test_real_live_post_opt_classification_mcnemar_and_cost_accounting() -> None:
    """Verify Phase 6 post-optimization 3-model live metrics, 6/6 failure taxonomy, exact McNemar, and single-run vs cumulative cost separation."""
    live_baseline = REPO_ROOT / "reports" / "live_benchmark" / "live_baseline_scenario_results.json"
    live_post_opt = REPO_ROOT / "reports" / "live_benchmark" / "scenario_results.json"
    ledger = REPO_ROOT / "reports" / "live_benchmark" / "budget_ledger.json"
    if not (live_baseline.is_file() and live_post_opt.is_file()):
        pytest.skip("Phase 6 live post-optimization artifacts not present")

    raw_post = json.loads(live_post_opt.read_text(encoding="utf-8"))
    if raw_post.get("live_execution_status") != "live_completed":
        pytest.skip("Live post-optimization results not completed")

    bundle = build_benchmark_analysis_bundle(
        dataset_path=FROZEN_DATASET_PATH,
        offline_baseline_path=OFFLINE_BASELINE_REPORT_PATH,
        live_baseline_paths=[live_baseline],
        live_results_paths=[live_post_opt],
        budget_ledger_path=ledger,
    )
    assert bundle.live_execution_status == "live_completed"
    by_id = {m.model_id: m for m in bundle.live_models}
    assert by_id["gpt-6-luna"].passed_scenarios == 55 and by_id["gpt-6-luna"].failed_scenarios == 5
    assert by_id["gpt-6.1-terra"].passed_scenarios == 59 and by_id["gpt-6.1-terra"].failed_scenarios == 1
    assert by_id["gpt-6.2-sol"].passed_scenarios == 60 and by_id["gpt-6.2-sol"].failed_scenarios == 0

    # Zero hard gates, 0.0% hallucination, 100.0% persona across all 3 models
    for mid in TARGET_OPENAI_MODELS:
        m = by_id[mid]
        assert m.hard_gate_failure_count == 0
        assert m.metrics_15["hallucination_rate"] == 0.0
        assert m.metrics_15["persona_consistency"] == 1.0
        assert sum(m.failure_primary_counts.values()) == m.failed_scenarios

    # Exact 6/6 post-opt failure classification (4 Cat 8 FN + 1 reasoning + 1 tool selection)
    diag_luna = {d.scenario_id: d for d in by_id["gpt-6-luna"].failure_diagnoses}
    assert diag_luna["eval-09-compare-armor-and-curios-nether"].primary_category == "model_reasoning_failure"
    assert diag_luna["eval-17-missing-calc-override-short-copper"].primary_category == "tool_selection_failure"
    assert diag_luna["eval-16-missing-calc-override-craftable"].primary_category == "evaluation_rubric_or_false_negative"
    assert diag_luna["eval-44-conflict-guide-vs-kubejs-brass-casing"].primary_category == "evaluation_rubric_or_false_negative"
    assert diag_luna["eval-49-persona-gentle-pushback-reckless"].primary_category == "evaluation_rubric_or_false_negative"

    diag_terra = {d.scenario_id: d for d in by_id["gpt-6.1-terra"].failure_diagnoses}
    assert diag_terra["eval-17-missing-calc-override-short-copper"].primary_category == "evaluation_rubric_or_false_negative"
    assert by_id["gpt-6.2-sol"].failure_diagnoses == []

    # Exact paired before-vs-after McNemar p-values against frozen live baseline
    ba = bundle.live_before_after_mcnemar
    assert ba["gpt-6-luna"].b_only_pass == 9 and ba["gpt-6-luna"].a_only_pass == 2
    assert ba["gpt-6-luna"].exact_two_sided_p == pytest.approx(0.0654296875, abs=1e-6)
    assert ba["gpt-6-luna"].statistically_significant_05 is False

    assert ba["gpt-6.1-terra"].b_only_pass == 11 and ba["gpt-6.1-terra"].a_only_pass == 0
    assert ba["gpt-6.1-terra"].exact_two_sided_p == pytest.approx(0.0009765625, abs=1e-6)
    assert ba["gpt-6.1-terra"].statistically_significant_05 is True

    assert ba["gpt-6.2-sol"].b_only_pass == 16 and ba["gpt-6.2-sol"].a_only_pass == 0
    assert ba["gpt-6.2-sol"].exact_two_sided_p == pytest.approx(0.0000305176, abs=1e-6)
    assert ba["gpt-6.2-sol"].statistically_significant_05 is True

    # Strict single-run vs cumulative ledger cost accounting separation
    assert by_id["gpt-6-luna"].total_cost_usd == pytest.approx(0.03086254, abs=1e-6)
    assert by_id["gpt-6.1-terra"].total_cost_usd == pytest.approx(0.28178515, abs=1e-6)
    assert by_id["gpt-6.2-sol"].total_cost_usd == pytest.approx(0.56238060, abs=1e-6)
    single_run_sum = sum(by_id[mid].total_cost_usd or 0.0 for mid in TARGET_OPENAI_MODELS)
    assert single_run_sum == pytest.approx(0.87502829, abs=1e-5)

    for mid in TARGET_OPENAI_MODELS:
        m = by_id[mid]
        assert m.total_accounted_spend_usd is not None
        assert m.total_accounted_spend_usd > (m.total_cost_usd or 0.0)

    cal = bundle.live_calibrated_cost_projections
    assert cal is not None and cal["is_calibrated_from_live"] is True
    mod_by_id = {r["model_id"]: r for r in cal["hourly_projections"] if r["profile_id"] == "moderate"}
    assert mod_by_id["gpt-6-luna"]["monthly_cost_30h_cached_usd"] == pytest.approx(0.36, abs=0.02)
    assert mod_by_id["gpt-6.1-terra"]["monthly_cost_30h_cached_usd"] == pytest.approx(3.25, abs=0.05)
    assert mod_by_id["gpt-6.2-sol"]["monthly_cost_30h_cached_usd"] == pytest.approx(6.49, abs=0.05)


def test_generated_live_benchmark_svgs_are_xml_valid() -> None:
    """Verify all 7 generated charts in reports/live_benchmark/charts/ parse cleanly as valid SVG XML."""
    charts_dir = REPO_ROOT / "reports" / "live_benchmark" / "charts"
    for fname in REQUIRED_CHART_FILENAMES:
        p = charts_dir / fname
        assert p.is_file(), f"Missing generated chart: {p}"
        _assert_valid_svg_xml(p)
