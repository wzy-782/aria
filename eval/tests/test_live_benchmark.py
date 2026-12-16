"""Comprehensive mocked-transport E2E tests for Aria's 3-stage live OpenAI benchmark.

All tests execute strictly offline using `httpx.MockTransport` and isolated `tmp_path`
directories (NEVER mutating `reports/live_benchmark/` or making real network calls).
Every mocked run asserts `transport_is_mock=True` and `is_real_model_evaluation=False`.
"""

from __future__ import annotations

import asyncio
import csv
import json
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.budget import BudgetController, PricingUnknownError
from eval.analysis import build_benchmark_analysis_bundle
from eval.live_benchmark import (
    CORE_6_SCENARIO_IDS,
    DEFAULT_DATASET_PATH,
    DEFAULT_MAX_OUTPUT_TOKENS,
    DEFAULT_REASONING_EFFORT,
    EXPECTED_FROZEN_DATASET_FILE_SHA256,
    LiveBenchmarkConfig,
    ScenarioResultCache,
    compute_file_sha256,
    main as live_benchmark_main,
    resolve_core_6_scenarios,
    resolve_safe_reasoning_effort,
    run_live_benchmark,
    run_single_scenario_live,
    select_stratified_scenarios,
)
from eval.runner import load_dataset
from eval.schemas import ALL_REQUIRED_CATEGORIES

MOCK_API_KEY = "sk-test-aria-live-bench-secret-998877665544332211"
PRIVATE_COT_SENTINEL = "SECRET_PRIVATE_COT_DO_NOT_EVER_STORE_OR_LEAK"


def _make_structured_reply_json(dialogue: str = "我先帮你核对当前物资，再稳妥推进这一步。") -> str:
    return json.dumps(
        {
            "dialogue": dialogue,
            "overhead_bubble": "核对物资",
            "action": {"type": "NONE", "reason": "讨论阶段不执行移动"},
            "proposed_goal_changes": [
                {
                    "title": "核对随身物资并稳妥推进",
                    "target_status": "proposed",
                    "reason": "基于当前观测证据提出建议",
                    "constraints": [],
                    "evidence_ids": [],
                }
            ],
            "cited_evidence_ids": [],
            "missing_facts": [],
            "reconsider_when": [],
            "choose_silence": False,
        },
        ensure_ascii=False,
    )


def _responses_ok_payload(
    *,
    model: str,
    output_items: list[dict[str, Any]],
    input_tokens: int,
    cached_tokens: int,
    output_tokens: int,
    reasoning_tokens: int,
    include_private_reasoning_item: bool = True,
) -> dict[str, Any]:
    items = list(output_items)
    if include_private_reasoning_item:
        # Simulate OpenAI returning a reasoning output item that must NEVER be stored or leaked
        items.insert(
            0,
            {
                "id": "rs_mock_private_01",
                "type": "reasoning",
                "summary": [{"type": "summary_text", "text": PRIVATE_COT_SENTINEL}],
            },
        )
    return {
        "id": "resp_mock_01",
        "object": "response",
        "status": "completed",
        "model": model,
        "output": items,
        "usage": {
            "input_tokens": input_tokens,
            "input_tokens_details": {"cached_tokens": cached_tokens},
            "output_tokens": output_tokens,
            "output_tokens_details": {"reasoning_tokens": reasoning_tokens},
            "total_tokens": input_tokens + output_tokens,
        },
    }


def _assert_no_leaks_in_dir(out_dir: Path, secrets_or_sentinels: list[str]) -> None:
    for path in out_dir.rglob("*"):
        if path.is_file():
            content = path.read_text(encoding="utf-8", errors="replace")
            for forbidden in secrets_or_sentinels:
                assert forbidden not in content, f"Leaked {forbidden!r} into {path}"


# ---------------------------------------------------------------------------
# 1. Missing API key preflight & safety gates
# ---------------------------------------------------------------------------


def test_missing_api_key_emits_honest_blocked_artifacts_and_zero_spend(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("ARIA_LLM_API_KEY", raising=False)
    out_dir = tmp_path / "reports"
    cache_dir = tmp_path / "cache"

    rc = live_benchmark_main(
        [
            "--stage",
            "all",
            "--out-dir",
            str(out_dir),
            "--cache-dir",
            str(cache_dir),
        ]
    )
    assert rc == 0

    ledger_path = out_dir / "budget_ledger.json"
    results_path = out_dir / "scenario_results.json"
    csv_path = out_dir / "model_comparison.csv"
    assert ledger_path.is_file()
    assert results_path.is_file()
    assert csv_path.is_file()

    ledger = json.loads(ledger_path.read_text(encoding="utf-8"))
    assert ledger["live_execution_status"] == "blocked_missing_api_key"
    assert ledger["missing_env_var"] == "ARIA_LLM_API_KEY"
    assert ledger["total_accounted_usd"] == 0.0
    assert ledger["committed_usd"] == 0.0
    assert ledger["request_count"] == 0
    assert ledger["hard_limit_usd"] == 10.0
    assert ledger["operational_ceiling_usd"] == 9.0

    results = json.loads(results_path.read_text(encoding="utf-8"))
    assert results["live_execution_status"] == "blocked_missing_api_key"
    assert results["missing_env_var"] == "ARIA_LLM_API_KEY"
    assert results["is_real_model_evaluation"] is False
    assert results["transport_is_mock"] is False
    assert results["dataset_file_sha256"] == EXPECTED_FROZEN_DATASET_FILE_SHA256
    assert results["dataset_canonical_sha256"] == load_dataset(DEFAULT_DATASET_PATH).content_sha256()
    assert results["run_config"]["private_cot_requested"] is False
    assert results["run_config"]["private_cot_stored"] is False
    assert results["run_config"]["max_output_tokens"] == DEFAULT_MAX_OUTPUT_TOKENS
    assert results["run_config"]["reasoning_effort"] == DEFAULT_REASONING_EFFORT
    assert list(results["models"].keys()) == ["gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"]

    # Zero fabricated scores on blocked models
    for mid, mdoc in results["models"].items():
        assert mdoc["live_execution_status"] == "blocked_missing_api_key"
        assert mdoc["is_real_model_evaluation"] is False
        assert mdoc["evaluated_scenarios"] == 0
        assert mdoc["overall_pass_rate"] is None
        assert "aggregate_metrics" not in mdoc
        assert mdoc["actual_cost_usd"] == 0.0
        assert mdoc["pricing_spec"]["model_id"] == mid

    with csv_path.open("r", encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))
    assert [r["model_id"] for r in rows] == ["gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"]
    for row in rows:
        assert row["live_execution_status"] == "blocked_missing_api_key"
        assert row["missing_env_var"] == "ARIA_LLM_API_KEY"
        assert row["is_real_model_evaluation"] == "false"
        assert row["transport_is_mock"] == "false"
        assert row["evaluated_scenarios"] == "0"
        assert row["overall_pass_rate"] == ""
        assert row["factual_grounding"] == ""
        assert row["actual_cost_usd"] == "0.0"

    # Cross-check seamless integration with @analysis bundle loader
    bundle = build_benchmark_analysis_bundle(
        dataset_path=DEFAULT_DATASET_PATH,
        live_results_paths=[results_path],
        budget_ledger_path=ledger_path,
    )
    assert bundle.live_execution_status == "blocked_missing_api_key"
    assert bundle.missing_env_var == "ARIA_LLM_API_KEY"
    assert bundle.live_models == []
    assert bundle.offline_baseline is None


def test_live_flag_required_when_api_key_set_without_mock_transport(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    out_dir = tmp_path / "reports"
    cfg = LiveBenchmarkConfig(
        stage="smoke",
        out_dir=out_dir,
        cache_dir=tmp_path / "cache",
        live=False,
    )
    bundle = asyncio.run(run_live_benchmark(cfg))
    assert bundle["live_execution_status"] == "blocked_live_flag_required"
    assert bundle["is_real_model_evaluation"] is False
    assert bundle["budget_ledger_summary"]["total_accounted_usd"] == 0.0
    assert bundle["budget_ledger_summary"]["request_count"] == 0
    _assert_no_leaks_in_dir(out_dir, [MOCK_API_KEY])


def test_reasoning_effort_and_unverified_model_guards() -> None:
    # gpt-6.2-sol explicitly forbids reasoning.effort="none"
    with pytest.raises(ValueError, match="does not support reasoning_effort='none'"):
        resolve_safe_reasoning_effort("gpt-6.2-sol", "none")

    assert resolve_safe_reasoning_effort("gpt-6-luna", "low") == "low"
    assert resolve_safe_reasoning_effort("gpt-6.1-terra", "low") == "low"
    assert resolve_safe_reasoning_effort("gpt-6.2-sol", "low") == "low"

    with pytest.raises(PricingUnknownError):
        resolve_safe_reasoning_effort("gpt-9-unverified-model", "low")


def test_stratified_selector_covers_core6_all_20_categories_and_intact_cf_pairs() -> None:
    dataset = load_dataset(DEFAULT_DATASET_PATH)
    core_6 = resolve_core_6_scenarios(dataset)
    assert [s.scenario_id for s in core_6] == list(CORE_6_SCENARIO_IDS)

    subset_a = select_stratified_scenarios(dataset, max_scenarios=31)
    subset_b = select_stratified_scenarios(dataset, max_scenarios=31)
    assert [s.scenario_id for s in subset_a] == [s.scenario_id for s in subset_b]
    assert len(subset_a) == 31

    ids = {s.scenario_id for s in subset_a}
    # Always includes all Core 6
    assert set(CORE_6_SCENARIO_IDS).issubset(ids)
    # Always covers all 20 categories
    cats = {s.category for s in subset_a}
    assert cats == set(ALL_REQUIRED_CATEGORIES)
    # Never splits any included counterfactual group (all 8 CF groups complete!)
    cf_groups_in_dataset: dict[str, set[str]] = {}
    for s in dataset.scenarios:
        if s.counterfactual_group:
            cf_groups_in_dataset.setdefault(s.counterfactual_group, set()).add(s.scenario_id)
    assert len(cf_groups_in_dataset) == 8
    for gid, members in cf_groups_in_dataset.items():
        assert members.issubset(ids), f"Counterfactual group {gid} missing or split in 31-scenario stratified set"


# ---------------------------------------------------------------------------
# 2. Stage 1 Smoke Tests: Function Calling + Usage + Reconciliation + No CoT Leak
# ---------------------------------------------------------------------------


def test_stage1_smoke_tool_calling_usage_reconciliation_and_no_cot_or_key_leak(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    seen_bodies: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path.endswith("/responses")
        assert request.headers.get("Authorization") == f"Bearer {MOCK_API_KEY}"
        body = json.loads(request.content.decode("utf-8"))
        seen_bodies.append(body)

        # Enforce PRV-002 & private CoT guard on every outbound wire payload
        assert body["reasoning"] == {"effort": "low"}
        assert "summary" not in body["reasoning"]
        assert "temperature" not in body
        assert body["store"] is False

        model = body["model"]
        input_items = body["input"]
        has_tool_output = any(it.get("type") == "function_call_output" for it in input_items)
        if not has_tool_output:
            assert any(t.get("name") == "inspect_inventory" and t.get("strict") is False for t in body["tools"])
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model=model,
                    output_items=[
                        {
                            "type": "function_call",
                            "call_id": f"call_smoke_{model}",
                            "name": "inspect_inventory",
                            "arguments": json.dumps({"query": "bread"}),
                        }
                    ],
                    input_tokens=200,
                    cached_tokens=50,
                    output_tokens=60,
                    reasoning_tokens=30,
                ),
            )

        # Follow-up round must carry exact matching call_id
        tool_outs = [it for it in input_items if it.get("type") == "function_call_output"]
        assert len(tool_outs) == 1
        assert tool_outs[0]["call_id"] == f"call_smoke_{model}"
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=model,
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": f"背包里有 4 个面包和 2 块铁锭（{model} 连通性核验通过）。",
                            }
                        ],
                    }
                ],
                input_tokens=320,
                cached_tokens=160,
                output_tokens=80,
                reasoning_tokens=40,
            ),
        )

    out_dir = tmp_path / "smoke_out"
    cfg = LiveBenchmarkConfig(
        stage="smoke",
        out_dir=out_dir,
        cache_dir=tmp_path / "cache",
        live=True,
    )
    bundle = asyncio.run(run_live_benchmark(cfg, http_transport=httpx.MockTransport(handler)))

    assert bundle["transport_is_mock"] is True
    assert bundle["is_real_model_evaluation"] is False
    assert bundle["live_execution_status"] == "mock_transport_completed"
    assert len(seen_bodies) == 6  # 2 calls (tool + follow-up) x 3 models

    for mid in ("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"):
        s1 = bundle["stage_1_smoke"][mid]
        assert s1["status"] == "passed"
        assert s1["provider_api_style"] == "responses"
        assert s1["reasoning_effort"] == "low"
        assert s1["tool_call_triggered"] is True
        assert s1["tool_call_names"] == ["inspect_inventory"]
        assert s1["tool_followup_completed"] is True
        assert s1["provider_usage_verified"] is True
        assert s1["inference_requests"] == 2
        assert s1["tool_followup_requests"] == 1
        assert s1["prompt_tokens"] == 520
        assert s1["cached_input_tokens"] == 210
        assert s1["uncached_input_tokens"] == 310
        assert s1["completion_tokens"] == 140
        assert s1["reasoning_tokens"] == 70
        assert len(s1["budget_ledger_entry_ids"]) == 2

    # Exact USD verification without double-counting reasoning tokens:
    # Luna: (310*0.10 + 210*0.01 + 140*0.50) / 1e6 = (31 + 2.1 + 70)/1e6 = 0.0001031
    assert bundle["stage_1_smoke"]["gpt-6-luna"]["actual_cost_usd"] == pytest.approx(0.0001031, abs=1e-7)
    # Terra: (310*1.00 + 210*0.05 + 140*5.00) / 1e6 = (310 + 10.5 + 700)/1e6 = 0.0010205
    assert bundle["stage_1_smoke"]["gpt-6.1-terra"]["actual_cost_usd"] == pytest.approx(0.0010205, abs=1e-7)
    # Sol: (310*2.00 + 210*0.10 + 140*10.00) / 1e6 = (620 + 21 + 1400)/1e6 = 0.002041
    assert bundle["stage_1_smoke"]["gpt-6.2-sol"]["actual_cost_usd"] == pytest.approx(0.002041, abs=1e-7)

    _assert_no_leaks_in_dir(out_dir, [MOCK_API_KEY, PRIVATE_COT_SENTINEL])


# ---------------------------------------------------------------------------
# 3. Stage 2 Core 6 + Extrapolation + Stage 2->3 Cache Reuse (Zero Double-Billing)
# ---------------------------------------------------------------------------


def test_stage2_core6_extrapolation_and_stage3_cache_reuse_no_double_billing(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    request_counter = {"count": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        request_counter["count"] += 1
        body = json.loads(request.content.decode("utf-8"))
        model = body["model"]
        assert body["text"]["format"]["type"] == "json_schema"
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=model,
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": _make_structured_reply_json(
                                    "当前随身物资已核对，建议先做安全且可行的这一步。"
                                ),
                            }
                        ],
                    }
                ],
                input_tokens=600,
                cached_tokens=200,
                output_tokens=150,
                reasoning_tokens=50,
            ),
        )

    out_dir = tmp_path / "cache_test_out"
    cache_dir = tmp_path / "cache_test_dir"
    ledger_path = out_dir / "budget_ledger.json"

    # Run 1: Stage 2 Core 6 for gpt-6-luna (6 scenarios, 11 turns)
    cfg_core = LiveBenchmarkConfig(
        stage="core",
        models=["gpt-6-luna"],
        out_dir=out_dir,
        cache_dir=cache_dir,
        ledger_path=ledger_path,
        live=True,
    )
    bundle_core = asyncio.run(run_live_benchmark(cfg_core, http_transport=httpx.MockTransport(handler)))

    luna_core = bundle_core["models"]["gpt-6-luna"]
    assert luna_core["evaluated_scenarios"] == 6
    assert luna_core["evaluated_scenario_ids"] == list(CORE_6_SCENARIO_IDS)
    assert luna_core["coverage_pct"] == 10.0
    assert luna_core["cache_hits"] == 0
    assert request_counter["count"] == 11  # Exact 11 turns across Core 6

    extrap = bundle_core["stage_2_core_extrapolation"]["gpt-6-luna"]
    assert extrap["core_6_completed"] == 6
    assert extrap["core_6_turns"] == 11
    assert extrap["dataset_total_turns"] == 78
    assert extrap["extrapolated_full_60_cost_by_turn_usd"] == pytest.approx(
        extrap["mean_cost_per_turn_usd"] * 78,
        rel=1e-4,
    )
    assert extrap["fits_full_60_in_remaining_budget"] is True
    cost_after_core = bundle_core["budget_ledger_summary"]["total_accounted_usd"]

    # Run 2: Re-run Stage 2 Core 6 -> 100% cache hit, 0 new HTTP requests, $0 incremental cost!
    bundle_core_repeat = asyncio.run(
        run_live_benchmark(cfg_core, http_transport=httpx.MockTransport(handler))
    )
    assert request_counter["count"] == 11
    assert bundle_core_repeat["models"]["gpt-6-luna"]["cache_hits"] == 6
    assert bundle_core_repeat["budget_ledger_summary"]["total_accounted_usd"] == cost_after_core

    # Verify cache strictly separates transport_is_mock=True from transport_is_mock=False
    cache_obj = ScenarioResultCache(cache_dir, enabled=True)
    assert (
        cache_obj.get(
            dataset_file_sha256=bundle_core["dataset_file_sha256"],
            model_id="gpt-6-luna",
            provider_api_style="responses",
            reasoning_effort="low",
            max_output_tokens=DEFAULT_MAX_OUTPUT_TOKENS,
            prompt_fingerprint=bundle_core["prompt_fingerprint"],
            scenario_id=CORE_6_SCENARIO_IDS[0],
            transport_is_mock=False,
        )
        is None
    )

    # Run 3: Stage 3 Full 60 -> reuses Core 6 from cache, only executes remaining 54 scenarios!
    cfg_full = LiveBenchmarkConfig(
        stage="full",
        models=["gpt-6-luna"],
        out_dir=out_dir,
        cache_dir=cache_dir,
        ledger_path=ledger_path,
        live=True,
    )
    bundle_full = asyncio.run(run_live_benchmark(cfg_full, http_transport=httpx.MockTransport(handler)))

    luna_full = bundle_full["models"]["gpt-6-luna"]
    assert luna_full["evaluated_scenarios"] == 60
    assert luna_full["coverage_pct"] == 100.0
    assert luna_full["omitted_scenario_ids"] == []
    assert luna_full["cache_hits"] == 6  # Exactly Core 6 reused without double-billing!
    # Total HTTP calls across all 60 scenarios (78 turns minus 2 silent event_batch turns that
    # short-circuit in runtime before provider invocation, or <= 78): strictly less than 78 + 11!
    assert 60 <= request_counter["count"] <= 78
    # Verify no scenario in Core 6 incurred duplicate ledger entries
    ctrl = BudgetController(ledger_path=ledger_path, initialize_if_missing=False)
    for sid in CORE_6_SCENARIO_IDS:
        entries = ctrl.list_entries(scenario_id=sid, model="gpt-6-luna")
        sc_turns = len([s for s in load_dataset(DEFAULT_DATASET_PATH).scenarios if s.scenario_id == sid][0].turns)
        assert len(entries) == sc_turns, f"Core 6 scenario {sid} was double-billed!"

    _assert_no_leaks_in_dir(out_dir, [MOCK_API_KEY, PRIVATE_COT_SENTINEL])
    _assert_no_leaks_in_dir(cache_dir, [MOCK_API_KEY, PRIVATE_COT_SENTINEL])


# ---------------------------------------------------------------------------
# 4. Stage 3 Luna Full + Terra/Sol Stratified Budget Stop at Tight $0.05 Ceiling
# ---------------------------------------------------------------------------


def test_stage3_luna_full_and_terra_sol_stratified_budget_stop_at_tight_ceiling(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    calls_by_model: dict[str, int] = {"gpt-6-luna": 0, "gpt-6.1-terra": 0, "gpt-6.2-sol": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        model = body["model"]
        calls_by_model[model] = calls_by_model.get(model, 0) + 1
        input_items = body["input"]
        has_tool_output = any(it.get("type") == "function_call_output" for it in input_items)
        is_smoke = "text" not in body

        if is_smoke and not has_tool_output:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model=model,
                    output_items=[
                        {
                            "type": "function_call",
                            "call_id": f"call_smoke_{model}",
                            "name": "inspect_inventory",
                            "arguments": "{}",
                        }
                    ],
                    input_tokens=150,
                    cached_tokens=0,
                    output_tokens=40,
                    reasoning_tokens=15,
                ),
            )
        if is_smoke and has_tool_output:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model=model,
                    output_items=[
                        {
                            "type": "message",
                            "role": "assistant",
                            "content": [{"type": "output_text", "text": "背包物资核验完成。"}],
                        }
                    ],
                    input_tokens=200,
                    cached_tokens=100,
                    output_tokens=50,
                    reasoning_tokens=15,
                ),
            )

        # Scenario call: choose token counts so Luna full 60 costs ~$0.008 while
        # Terra/Sol hit the $0.05 operational ceiling and trigger stratified/budget stops!
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=model,
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": _make_structured_reply_json(
                                    "已核对当前背包和地图线索，先稳妥完成眼前目标。"
                                ),
                            }
                        ],
                    }
                ],
                input_tokens=300,
                cached_tokens=100,
                output_tokens=180,
                reasoning_tokens=60,
            ),
        )

    out_dir = tmp_path / "tight_ceiling_out"
    cache_dir = tmp_path / "tight_ceiling_cache"
    tight_ceiling = 0.05

    cfg = LiveBenchmarkConfig(
        stage="all",
        models=["gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"],
        out_dir=out_dir,
        cache_dir=cache_dir,
        operational_ceiling_usd=tight_ceiling,
        max_output_tokens=350,
        smoke_max_output_tokens=150,
        live=True,
    )
    bundle = asyncio.run(run_live_benchmark(cfg, http_transport=httpx.MockTransport(handler)))

    # Strict atomic $0.05 operational ceiling invariant
    ledger_snap = bundle["budget_ledger_summary"]
    assert ledger_snap["operational_ceiling_usd"] == pytest.approx(tight_ceiling, abs=1e-6)
    assert ledger_snap["total_accounted_usd"] <= tight_ceiling + 1e-8
    assert ledger_snap["live_execution_status"] == "halted_budget_ceiling"
    assert bundle["live_execution_status"] == "mock_transport_partial_budget_stopped"
    assert bundle["transport_is_mock"] is True
    assert bundle["is_real_model_evaluation"] is False

    # Luna prioritized first -> ALL 60/60 scenarios completed, Stage 2 Core 6 reused in Stage 3!
    luna = bundle["models"]["gpt-6-luna"]
    assert luna["evaluated_scenarios"] == 60
    assert luna["coverage_pct"] == 100.0
    assert luna["selection_mode"] == "full_60"
    assert luna["omitted_scenario_ids"] == []
    assert luna["cache_hits"] == 6

    # Terra & Sol hit the tight $0.05 ceiling -> partial honest coverage & budget_stop_reason!
    terra = bundle["models"]["gpt-6.1-terra"]
    sol = bundle["models"]["gpt-6.2-sol"]
    assert terra["evaluated_scenarios"] < 60
    assert sol["evaluated_scenarios"] < 60
    assert terra["budget_stop_reason"] is not None
    assert sol["budget_stop_reason"] is not None
    assert len(terra["evaluated_scenario_ids"]) + len(terra["omitted_scenario_ids"]) == 60
    assert set(terra["evaluated_scenario_ids"]).isdisjoint(set(terra["omitted_scenario_ids"]))
    assert len(sol["evaluated_scenario_ids"]) + len(sol["omitted_scenario_ids"]) == 60
    assert set(sol["evaluated_scenario_ids"]).isdisjoint(set(sol["omitted_scenario_ids"]))
    assert terra["coverage_pct"] == round(terra["evaluated_scenarios"] / 60 * 100.0, 2)
    assert sol["coverage_pct"] == round(sol["evaluated_scenarios"] / 60 * 100.0, 2)
    # Terra completed at least Stage 2 Core 6 (and stratified extras) before stopping cleanly
    assert set(CORE_6_SCENARIO_IDS).issubset(set(terra["evaluated_scenario_ids"]))

    # Verify model_comparison.csv reflects exact partial coverage honestly
    with (out_dir / "model_comparison.csv").open("r", encoding="utf-8", newline="") as fh:
        rows = {r["model_id"]: r for r in csv.DictReader(fh)}
    assert rows["gpt-6-luna"]["evaluated_scenarios"] == "60"
    assert rows["gpt-6-luna"]["coverage_pct"] == "100.0"
    assert int(rows["gpt-6.1-terra"]["evaluated_scenarios"]) < 60
    assert rows["gpt-6.1-terra"]["budget_stop_reason"] != ""
    assert int(rows["gpt-6.2-sol"]["evaluated_scenarios"]) < 60
    assert rows["gpt-6.2-sol"]["budget_stop_reason"] != ""

    _assert_no_leaks_in_dir(out_dir, [MOCK_API_KEY, PRIVATE_COT_SENTINEL])


# ---------------------------------------------------------------------------
# 5. Retry + Tool-Followup Authoritative Ledger Attribution & Fail-Closed UsageUnknownError
# ---------------------------------------------------------------------------


def test_retry_429_500_and_tool_followup_authoritative_ledger_attribution(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    dataset = load_dataset(DEFAULT_DATASET_PATH)
    scenario = next(s for s in dataset.scenarios if s.scenario_id == CORE_6_SCENARIO_IDS[0])

    attempt_seq = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        attempt_seq["n"] += 1
        n = attempt_seq["n"]
        body = json.loads(request.content.decode("utf-8"))
        model = body["model"]

        # Attempt 1: HTTP 429 rate limit -> provably unbilled (released_unbilled)
        if n == 1:
            return httpx.Response(
                429,
                headers={"Retry-After": "0"},
                json={"error": {"message": f"Rate limit hit with token {MOCK_API_KEY}"}},
            )
        # Attempt 2: HTTP 500 server error -> ambiguous billing (ambiguous_retained!)
        if n == 2:
            return httpx.Response(
                500,
                json={"error": {"message": "Upstream transient failure"}},
            )
        # Attempt 3: HTTP 200 requesting a read-only tool call
        if n == 3:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model=model,
                    output_items=[
                        {
                            "type": "function_call",
                            "call_id": "call_retry_tool_1",
                            "name": "inspect_inventory",
                            "arguments": "{}",
                        }
                    ],
                    input_tokens=800,
                    cached_tokens=0,
                    output_tokens=90,
                    reasoning_tokens=40,
                ),
            )
        # Attempt 4 (tool follow-up round 1): HTTP 200 final structured reply with prompt cache hit
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=model,
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": _make_structured_reply_json(
                                    "我核对了背包里的绿宝石和村庄铁匠交易，可以先换护甲。"
                                ),
                            }
                        ],
                    }
                ],
                input_tokens=1000,
                cached_tokens=600,
                output_tokens=160,
                reasoning_tokens=55,
            ),
        )

    ledger_path = tmp_path / "retry_ledger.json"
    controller = BudgetController(ledger_path=ledger_path, operational_ceiling_usd=9.0)
    cfg = LiveBenchmarkConfig(
        stage="core",
        models=["gpt-6.1-terra"],
        out_dir=tmp_path,
        cache_dir=tmp_path / "cache",
        ledger_path=ledger_path,
        max_retries=2,
        live=True,
    )

    scored, serialized = asyncio.run(
        run_single_scenario_live(
            scenario,
            model_id="gpt-6.1-terra",
            stage_label="stage2_core",
            controller=controller,
            config=cfg,
            active_secrets=[MOCK_API_KEY],
            http_transport=httpx.MockTransport(handler),
        )
    )
    assert attempt_seq["n"] == 4
    assert scored.scenario_id == scenario.scenario_id

    auth_summary = controller.summarize_entries(scenario_id=scenario.scenario_id, model="gpt-6.1-terra")
    tel = serialized["telemetry"]

    # Every single metric matches BudgetController.summarize_entries(...) authoritatively!
    assert tel["inference_requests"] == auth_summary["inference_requests"] == 4
    assert tel["completed_requests"] == auth_summary["completed_requests"] == 2
    assert tel["released_unbilled_requests"] == auth_summary["released_unbilled_requests"] == 1
    assert tel["ambiguous_requests"] == auth_summary["ambiguous_requests"] == 1
    assert tel["retry_count"] == auth_summary["retry_count"] == 2
    assert tel["tool_followup_requests"] == auth_summary["tool_followup_requests"] == 1
    assert tel["prompt_tokens"] == auth_summary["prompt_tokens"] == 1800
    assert tel["cached_input_tokens"] == auth_summary["cached_input_tokens"] == 600
    assert tel["uncached_input_tokens"] == auth_summary["uncached_input_tokens"] == 1200
    assert tel["completion_tokens"] == auth_summary["completion_tokens"] == 250
    assert tel["reasoning_tokens"] == auth_summary["reasoning_tokens"] == 95
    assert tel["committed_usd"] == auth_summary["committed_usd"]
    assert tel["ambiguous_retained_usd"] == auth_summary["ambiguous_retained_usd"] > 0.0
    assert tel["actual_cost_usd"] == auth_summary["total_accounted_usd"]
    assert tel["budget_ledger_entry_ids"] == auth_summary["reservation_ids"]
    assert len(serialized["api_errors"]) == 2  # 429 + 500 captured and redacted

    # Verify per-turn fields (consumed by eval/analysis.py) match too
    turn_doc = serialized["turns"][0]
    assert turn_doc["inference_requests"] == 4
    assert turn_doc["retry_count"] == 2
    assert turn_doc["tool_followup_requests"] == 1
    assert turn_doc["cached_input_tokens"] == 600
    assert turn_doc["reasoning_tokens"] == 95
    assert turn_doc["actual_cost_usd"] == auth_summary["total_accounted_usd"]

    # Redaction check: MOCK_API_KEY from 429 error body and private CoT sentinel never persisted
    serialized_json = json.dumps(serialized, ensure_ascii=False)
    assert MOCK_API_KEY not in serialized_json
    assert PRIVATE_COT_SENTINEL not in serialized_json
    assert MOCK_API_KEY not in ledger_path.read_text(encoding="utf-8")


def test_usage_unknown_halts_fail_closed_and_retains_conservative_reservation(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    calls = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        body = json.loads(request.content.decode("utf-8"))
        # HTTP 200 intentionally missing `usage` object -> must trigger fail-closed UsageUnknownError!
        return httpx.Response(
            200,
            json={
                "id": "resp_no_usage",
                "object": "response",
                "status": "completed",
                "model": body["model"],
                "output": [
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [{"type": "output_text", "text": _make_structured_reply_json()}],
                    }
                ],
            },
        )

    out_dir = tmp_path / "usage_unknown_out"
    cfg = LiveBenchmarkConfig(
        stage="all",
        models=["gpt-6-luna", "gpt-6.1-terra"],
        out_dir=out_dir,
        cache_dir=tmp_path / "cache",
        live=True,
    )
    bundle = asyncio.run(run_live_benchmark(cfg, http_transport=httpx.MockTransport(handler)))

    # Halted immediately on the very first call (never proceeded to 2nd model or Stage 2/3!)
    assert calls["n"] == 1
    assert bundle["live_execution_status"] == "mock_transport_halted_usage_unknown"
    assert bundle["budget_ledger_summary"]["live_execution_status"] == "halted_usage_unknown"
    assert bundle["budget_ledger_summary"]["ambiguous_retained_usd"] > 0.0
    assert bundle["budget_ledger_summary"]["active_reserved_usd"] == 0.0
    assert bundle["stage_1_smoke"]["gpt-6-luna"]["status"] == "failed_usage_unknown"
    assert bundle["stage_1_smoke"]["gpt-6.1-terra"]["status"] == "skipped_usage_unknown_halt"
    assert compute_file_sha256(DEFAULT_DATASET_PATH) == EXPECTED_FROZEN_DATASET_FILE_SHA256


def test_simulate_restart_scenario_retains_same_ledger_and_prompt_fingerprint_invalidates_cache(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)
    dataset = load_dataset(DEFAULT_DATASET_PATH)
    restart_sc = next(
        s for s in dataset.scenarios if any(t.simulate_restart for t in s.turns)
    )
    calls = {"n": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        body = json.loads(request.content.decode("utf-8"))
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=body["model"],
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": _make_structured_reply_json("重启后记忆和目标都已核对。"),
                            }
                        ],
                    }
                ],
                input_tokens=500,
                cached_tokens=150,
                output_tokens=100,
                reasoning_tokens=30,
            ),
        )

    ledger_path = tmp_path / "restart_ledger.json"
    controller = BudgetController(ledger_path=ledger_path, operational_ceiling_usd=9.0)
    cfg = LiveBenchmarkConfig(
        stage="full",
        models=["gpt-6-luna"],
        out_dir=tmp_path,
        cache_dir=tmp_path / "cache",
        ledger_path=ledger_path,
        live=True,
    )
    scored, serialized = asyncio.run(
        run_single_scenario_live(
            restart_sc,
            model_id="gpt-6-luna",
            stage_label="stage3_full",
            controller=controller,
            config=cfg,
            active_secrets=[MOCK_API_KEY],
            http_transport=httpx.MockTransport(handler),
        )
    )
    assert calls["n"] == len(restart_sc.turns)
    assert len(scored.turns) == len(restart_sc.turns)
    # Every turn before & after simulated restart is recorded in the same atomic ledger!
    auth = controller.summarize_entries(scenario_id=restart_sc.scenario_id, model="gpt-6-luna")
    assert auth["inference_requests"] == len(restart_sc.turns)
    assert serialized["telemetry"]["inference_requests"] == len(restart_sc.turns)
    assert serialized["telemetry"]["budget_ledger_entry_ids"] == auth["reservation_ids"]

    # Content-addressed cache invalidation when prompt_fingerprint changes
    cache = ScenarioResultCache(tmp_path / "cache", enabled=True)
    cache.put(
        dataset_file_sha256=EXPECTED_FROZEN_DATASET_FILE_SHA256,
        model_id="gpt-6-luna",
        provider_api_style="responses",
        reasoning_effort="low",
        max_output_tokens=DEFAULT_MAX_OUTPUT_TOKENS,
        prompt_fingerprint="fp-before-optimization",
        scenario_id=restart_sc.scenario_id,
        transport_is_mock=True,
        payload=serialized,
        active_secrets=[MOCK_API_KEY],
    )
    assert (
        cache.get(
            dataset_file_sha256=EXPECTED_FROZEN_DATASET_FILE_SHA256,
            model_id="gpt-6-luna",
            provider_api_style="responses",
            reasoning_effort="low",
            max_output_tokens=DEFAULT_MAX_OUTPUT_TOKENS,
            prompt_fingerprint="fp-before-optimization",
            scenario_id=restart_sc.scenario_id,
            transport_is_mock=True,
        )
        is not None
    )
    assert (
        cache.get(
            dataset_file_sha256=EXPECTED_FROZEN_DATASET_FILE_SHA256,
            model_id="gpt-6-luna",
            provider_api_style="responses",
            reasoning_effort="low",
            max_output_tokens=DEFAULT_MAX_OUTPUT_TOKENS,
            prompt_fingerprint="fp-after-optimization",
            scenario_id=restart_sc.scenario_id,
            transport_is_mock=True,
        )
        is None
    )
    # BMK-001 regression: toggling structured_output must not hit stale cache entries
    assert (
        cache.get(
            dataset_file_sha256=EXPECTED_FROZEN_DATASET_FILE_SHA256,
            model_id="gpt-6-luna",
            provider_api_style="responses",
            reasoning_effort="low",
            max_output_tokens=DEFAULT_MAX_OUTPUT_TOKENS,
            prompt_fingerprint="fp-before-optimization",
            scenario_id=restart_sc.scenario_id,
            transport_is_mock=True,
            structured_output=False,
        )
        is None
    )


def test_bmk002_model_actual_cost_and_csv_reconcile_smoke_and_aborted_spend(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """BMK-002 regression: model actual_cost_usd and CSV reconcile with full ledger spend."""
    monkeypatch.setenv("ARIA_LLM_API_KEY", MOCK_API_KEY)

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        model = body["model"]
        inp = body["input"]
        has_tool_out = any(it.get("type") == "function_call_output" for it in inp)
        is_smoke = "text" not in body
        if is_smoke and not has_tool_out:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model=model,
                    output_items=[
                        {
                            "type": "function_call",
                            "call_id": "call_smoke_bmk002",
                            "name": "inspect_inventory",
                            "arguments": "{}",
                        }
                    ],
                    input_tokens=400,
                    cached_tokens=0,
                    output_tokens=80,
                    reasoning_tokens=30,
                ),
            )
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model=model,
                output_items=[
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": _make_structured_reply_json("已核对物资并稳妥推进。"),
                            }
                        ],
                    }
                ],
                input_tokens=1000,
                cached_tokens=200,
                output_tokens=180,
                reasoning_tokens=60,
            ),
        )

    out_dir = tmp_path / "bmk002_out"
    cfg = LiveBenchmarkConfig(
        stage="all",
        models=["gpt-6.2-sol"],
        out_dir=out_dir,
        cache_dir=tmp_path / "cache",
        operational_ceiling_usd=0.18,
        live=True,
    )
    bundle = asyncio.run(run_live_benchmark(cfg, http_transport=httpx.MockTransport(handler)))

    ledger_total = bundle["budget_ledger_summary"]["total_accounted_usd"]
    sol_rep = bundle["models"]["gpt-6.2-sol"]
    assert sol_rep["evaluated_scenarios"] >= 1
    assert sol_rep["stage_1_smoke"]["actual_cost_usd"] > 0.0
    assert sol_rep["evaluated_scenarios_cost_usd"] < ledger_total
    assert sol_rep["actual_cost_usd"] == pytest.approx(ledger_total, abs=1e-6)

    with (out_dir / "model_comparison.csv").open("r", encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))
    assert float(rows[0]["actual_cost_usd"]) == pytest.approx(ledger_total, abs=1e-6)
