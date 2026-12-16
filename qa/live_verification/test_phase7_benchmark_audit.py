"""Independent adversarial audit tests for @benchmark (`eval/live_benchmark.py`) and live artifacts.

Zero paid API calls: audits real live-completed artifacts under `reports/live_benchmark/`
and runs mocked E2E checks strictly inside pytest `tmp_path`.
"""

from __future__ import annotations

import csv
import json
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.budget import BudgetController
from eval.live_benchmark import (
    LiveBenchmarkConfig,
    ScenarioResultCache,
    run_live_benchmark,
)
from qa.live_verification.conftest import (
    CORE_STAGE2_SCENARIO_IDS,
    DATASET_PATH,
    EXPECTED_DATASET_CANONICAL_SHA256,
    EXPECTED_DATASET_FILE_SHA256,
    LIVE_REPORTS_DIR,
)


def _mock_responses_handler(req: httpx.Request) -> httpx.Response:
    body = json.loads(req.content.decode("utf-8"))
    model = body.get("model", "gpt-6-luna")
    inp = body.get("input") or []
    # Stage 1 smoke triggers tool call if tools are offered and no tool output yet
    has_tool_out = any(isinstance(it, dict) and it.get("type") == "function_call_output" for it in inp)
    if body.get("tools") and not has_tool_out and any(
        isinstance(it, dict) and "帮我看看背包里有什么物资" in str(it.get("content", ""))
        for it in inp
    ):
        return httpx.Response(
            200,
            json={
                "id": "resp_vrf_smoke_tool",
                "status": "completed",
                "model": model,
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_smoke_vrf",
                        "name": "inspect_inventory",
                        "arguments": "{}",
                    }
                ],
                "usage": {
                    "input_tokens": 500,
                    "input_tokens_details": {"cached_tokens": 0},
                    "output_tokens": 80,
                    "output_tokens_details": {"reasoning_tokens": 40},
                    "total_tokens": 580,
                },
            },
        )
    return httpx.Response(
        200,
        json={
            "id": "resp_vrf_ok",
            "status": "completed",
            "model": model,
            "output": [
                {
                    "type": "message",
                    "role": "assistant",
                    "content": [
                        {
                            "type": "output_text",
                            "text": json.dumps(
                                {
                                    "dialogue": "我看过背包和当前处境了，先按手头物资稳妥推进。",
                                    "overhead_bubble": "先稳妥推进",
                                    "action": {"type": "NONE", "reason": "advice"},
                                    "proposed_goal_changes": [],
                                    "cited_evidence_ids": [],
                                    "missing_facts": [],
                                    "reconsider_when": [],
                                    "choose_silence": False,
                                },
                                ensure_ascii=False,
                            ),
                        }
                    ],
                }
            ],
            "usage": {
                "input_tokens": 1200,
                "input_tokens_details": {"cached_tokens": 400},
                "output_tokens": 200,
                "output_tokens_details": {"reasoning_tokens": 100},
                "total_tokens": 1400,
            },
        },
    )


def test_repo_live_benchmark_artifacts_live_completed_and_reconciled() -> None:
    from eval.runner import load_dataset

    baseline_path = LIVE_REPORTS_DIR / "live_baseline_scenario_results.json"
    baseline_csv_path = LIVE_REPORTS_DIR / "live_baseline_model_comparison.csv"
    results_path = LIVE_REPORTS_DIR / "scenario_results.json"
    csv_path = LIVE_REPORTS_DIR / "model_comparison.csv"
    ledger_path = LIVE_REPORTS_DIR / "budget_ledger.json"

    for path in (baseline_path, baseline_csv_path, results_path, csv_path, ledger_path):
        assert path.is_file(), f"Missing benchmark artifact: {path}"
        raw = path.read_text(encoding="utf-8")
        assert "sk-" not in raw
        assert "Bearer " not in raw
        assert "DeterministicFakeProvider" not in raw
        for cot_field in ('"summary_text"', '"reasoning_summary"', '"chain_of_thought"', '"encrypted_content"'):
            assert cot_field not in raw, f"Private CoT field {cot_field} leaked in {path}"

    frozen_ds = load_dataset(DATASET_PATH)
    frozen_ids = [sc.scenario_id for sc in frozen_ds.scenarios]
    ledger_doc = json.loads(ledger_path.read_text(encoding="utf-8"))
    ledger_ids = {e["reservation_id"] for e in ledger_doc["entries"]}

    assert ledger_doc["live_execution_status"] in ("completed", "live_completed")
    assert ledger_doc["missing_env_var"] is None
    assert ledger_doc["hard_limit_usd"] == 10.0
    assert ledger_doc["operational_ceiling_usd"] == 9.0
    assert ledger_doc["request_count"] == 604
    assert ledger_doc["retry_count"] == 0
    assert ledger_doc["active_reservation_count"] == 0
    assert ledger_doc["ambiguous_retained_usd"] == 0.0
    assert ledger_doc["total_accounted_usd"] == pytest.approx(1.64977261, abs=1e-6)
    assert ledger_doc["remaining_operational_usd"] == pytest.approx(7.35022739, abs=1e-6)

    expected_runs = (
        (baseline_path, {"gpt-6-luna": 48, "gpt-6.1-terra": 48, "gpt-6.2-sol": 44}),
        (results_path, {"gpt-6-luna": 55, "gpt-6.1-terra": 59, "gpt-6.2-sol": 60}),
    )
    all_referenced_ids: set[str] = set()
    for artifact_path, expected_passed in expected_runs:
        doc = json.loads(artifact_path.read_text(encoding="utf-8"))
        assert doc["live_execution_status"] == "live_completed"
        assert doc["is_real_model_evaluation"] is True
        assert doc["transport_is_mock"] is False
        assert doc["dataset_file_sha256"] == EXPECTED_DATASET_FILE_SHA256
        assert doc["dataset_canonical_sha256"] == EXPECTED_DATASET_CANONICAL_SHA256
        assert tuple(doc["run_config"]["core_6_scenario_ids"]) == CORE_STAGE2_SCENARIO_IDS
        assert doc["run_config"]["private_cot_requested"] is False
        assert doc["run_config"]["private_cot_stored"] is False

        for mid in ("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"):
            m = doc["models"][mid]
            assert m["live_execution_status"] == "live_completed"
            assert m["is_real_model_evaluation"] is True
            assert m["transport_is_mock"] is False
            assert m["evaluated_scenarios"] == 60
            assert m["passed_scenarios"] == expected_passed[mid]
            assert m["failed_scenarios"] == 60 - expected_passed[mid]
            assert m.get("aborted_scenarios", []) == []

            srs = m["scenario_results"]
            assert [r["scenario_id"] for r in srs] == frozen_ids
            assert len({r["category"] for r in srs}) == 20
            turn_cost_sum = 0.0
            for r in srs:
                for t in r["turns"]:
                    t_lids = t.get("budget_ledger_entry_ids") or []
                    if (t.get("inference_requests") or 0) > 0:
                        assert len(t_lids) >= 1, f"Missing ledger IDs for {artifact_path.name} {mid} {r['scenario_id']}"
                        for lid in t_lids:
                            assert lid in ledger_ids
                            all_referenced_ids.add(lid)
                    else:
                        # Local deterministic mute silence (no LLM call)
                        assert t["reply_status"] == "silent"
                    turn_cost_sum += float(t.get("actual_cost_usd") or 0.0)
            assert m["evaluated_scenarios_cost_usd"] == pytest.approx(turn_cost_sum, abs=1e-6)
            assert m["cost_per_turn_usd"] == pytest.approx(turn_cost_sum / 78.0, abs=1e-7)
            assert m["cost_per_passed_scenario_usd"] == pytest.approx(
                turn_cost_sum / expected_passed[mid], abs=1e-7
            )

    # All 604 ledger entries = 592 scenario entries (baseline + post-opt) + 12 Stage 1 smoke entries
    assert len(all_referenced_ids) == 592
    unreferenced = [e for e in ledger_doc["entries"] if e["reservation_id"] not in all_referenced_ids]
    assert len(unreferenced) == 12
    assert all("stage1_smoke" in str(e.get("purpose", "")) for e in unreferenced)

    # Post-opt CSV reconciles cumulative ledger spend in actual_cost_usd while keeping single-run unit costs
    post_doc = json.loads(results_path.read_text(encoding="utf-8"))
    with csv_path.open("r", encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))
    assert [r["model_id"] for r in rows] == ["gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"]
    csv_actual_sum = 0.0
    for row in rows:
        mid = row["model_id"]
        m = post_doc["models"][mid]
        assert row["live_execution_status"] == "live_completed"
        assert row["is_real_model_evaluation"] == "true"
        assert row["transport_is_mock"] == "false"
        assert int(row["evaluated_scenarios"]) == 60
        assert int(row["passed_scenarios"]) == m["passed_scenarios"]
        assert row["dataset_file_sha256"] == EXPECTED_DATASET_FILE_SHA256
        actual_c = float(row["actual_cost_usd"])
        csv_actual_sum += actual_c
        assert actual_c == pytest.approx(ledger_doc["by_model"][mid]["total_accounted_usd"], abs=1e-6)
        assert float(row["cost_per_turn_usd"]) == pytest.approx(
            m["evaluated_scenarios_cost_usd"] / 78.0, abs=1e-7
        )
        assert float(row["cost_per_passed_scenario_usd"]) == pytest.approx(
            m["evaluated_scenarios_cost_usd"] / m["passed_scenarios"], abs=1e-7
        )
    assert csv_actual_sum == pytest.approx(ledger_doc["total_accounted_usd"], abs=1e-6)


def test_adversarial_cache_key_distinguishes_structured_output_setting(tmp_path: Path) -> None:
    """BMK-001: ScenarioResultCache MUST include `structured_output` in its key so toggling
    structured outputs cannot return stale cached results."""
    cache = ScenarioResultCache(tmp_path / "cache")
    k_true, meta_true = cache.build_key(
        dataset_file_sha256=EXPECTED_DATASET_FILE_SHA256,
        model_id="gpt-6-luna",
        provider_api_style="responses",
        reasoning_effort="low",
        max_output_tokens=1200,
        prompt_fingerprint="pf123",
        scenario_id="eval-19-plan-village-affordable-trade",
        transport_is_mock=True,
        structured_output=True,
    )
    k_false, meta_false = cache.build_key(
        dataset_file_sha256=EXPECTED_DATASET_FILE_SHA256,
        model_id="gpt-6-luna",
        provider_api_style="responses",
        reasoning_effort="low",
        max_output_tokens=1200,
        prompt_fingerprint="pf123",
        scenario_id="eval-19-plan-village-affordable-trade",
        transport_is_mock=True,
        structured_output=False,
    )
    assert k_true != k_false
    assert meta_true["structured_output"] is True
    assert meta_false["structured_output"] is False


async def test_adversarial_model_actual_cost_reconciles_stage1_smoke_and_aborted_spend(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """BMK-002: When Stage 1 smoke AND Stage 2 core run for a model, `models[m].actual_cost_usd`
    and `model_comparison.csv` MUST reconcile with `budget_ledger_summary.total_accounted_usd`
    (never silently omitting Stage 1 smoke or aborted-scenario spend)."""
    monkeypatch.setenv("ARIA_VRF_BMK_KEY", "sk-vrf-bmk-secret-1234567890")
    out_dir = tmp_path / "out"
    cache_dir = tmp_path / "cache"
    ledger_path = out_dir / "budget_ledger.json"

    cfg = LiveBenchmarkConfig(
        stage="core",  # Wait: test stage="all" on gpt-6.2-sol with tight ceiling so smoke + partial core run
        models=["gpt-6.2-sol"],
        dataset_path=DATASET_PATH,
        out_dir=out_dir,
        cache_dir=cache_dir,
        ledger_path=ledger_path,
        api_key_env="ARIA_VRF_BMK_KEY",
        operational_ceiling_usd=0.20,  # Allows smoke + >=1 completed scenario before budget stop
        live=True,
    )
    # Run Stage 1 smoke + Stage 2 core via stage="all"
    cfg.stage = "all"
    bundle = await run_live_benchmark(
        cfg,
        http_transport=httpx.MockTransport(_mock_responses_handler),
    )

    assert bundle["transport_is_mock"] is True
    assert bundle["is_real_model_evaluation"] is False

    ledger_total = bundle["budget_ledger_summary"]["total_accounted_usd"]
    sol_report = bundle["models"]["gpt-6.2-sol"]
    assert sol_report["evaluated_scenarios"] >= 1, "Expected >=1 scenario to complete in test"
    assert sol_report["stage_1_smoke"]["actual_cost_usd"] > 0.0
    assert ledger_total > 0.0
    # Model's reported actual_cost_usd MUST reconcile with authoritative ledger total for that model!
    assert sol_report["actual_cost_usd"] == pytest.approx(ledger_total, abs=1e-6), (
        f"BMK-002: models['gpt-6.2-sol'].actual_cost_usd={sol_report['actual_cost_usd']} "
        f"omits Stage 1 smoke / aborted-scenario spend vs ledger total={ledger_total}"
    )

    with (out_dir / "model_comparison.csv").open("r", encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))
    assert float(rows[0]["actual_cost_usd"]) == pytest.approx(ledger_total, abs=1e-6)
