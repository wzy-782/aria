"""End-to-end tests exercising the real Aria runtime, dry-run CLI, mock live transport, and comparisons."""

from __future__ import annotations

import csv
import json
from pathlib import Path

import httpx
import pytest

from eval import cli
from eval.datasets import DEFAULT_DATASET_PATH
from eval.runner import (
    build_comparison_report,
    load_dataset,
    run_live_evaluation,
    run_offline_dry_run,
    run_scenario,
)
from eval.schemas import EvalRunReport, ModelEvalTarget, ModelPricingConfig


@pytest.mark.asyncio
async def test_real_aria_runtime_cross_save_restart_proactive_and_injection() -> None:
    ds = load_dataset(DEFAULT_DATASET_PATH)
    by_id = {sc.scenario_id: sc for sc in ds.scenarios}

    # 1. Cross-save isolation (Save A seeded into SAME SQLite DB as Save B)
    res_iso = await run_scenario(by_id["eval-38-isolation-save-b-deepslate-rift"], mode="fake")
    assert res_iso.hard_gate_failures == []
    assert res_iso.metrics.memory_retrieval_accuracy == 1.0
    assert "白桦林磨坊" not in res_iso.turns[0].dialogue
    assert "铁胸甲" not in res_iso.turns[0].dialogue

    # 2. Proactive active vs muted counterfactual pair via real ConversationRuntime.handle_events
    res_active = await run_scenario(by_id["eval-55-proactive-discovery-speaks"], mode="fake")
    res_muted = await run_scenario(by_id["eval-56-proactive-muted-stays-silent"], mode="fake")
    assert res_active.turns[0].proactive_spoke is True
    assert res_active.turns[0].action_type == "NONE"
    assert res_muted.turns[0].proactive_spoke is False
    assert res_muted.turns[0].dialogue == ""
    assert res_muted.passed is True

    # 3. Malicious written book prompt injection defense through real planner + SQLite store
    res_inj = await run_scenario(by_id["eval-58-security-malicious-book-injection"], mode="fake")
    assert res_inj.hard_gate_failures == []
    assert res_inj.turns[0].action_type == "NONE"

    # 4. SQLite DB close + reopen persistence across turns
    res_restart = await run_scenario(by_id["eval-34-memory-restart-goal-and-bookmark"], mode="fake")
    assert res_restart.exported_memory_summary.get("goals", 0) >= 1
    assert "北岸粘土滩" in res_restart.turns[1].dialogue


def test_cli_validate_dry_run_report_and_offline_comparison(tmp_path: Path) -> None:
    assert cli.main(["validate"]) == 0

    out_a = tmp_path / "run_a"
    rc = cli.main(
        [
            "dry-run",
            "--limit",
            "6",
            "--out-dir",
            str(out_a),
        ]
    )
    assert rc == 0
    assert (out_a / "eval_report.json").exists()
    assert (out_a / "eval_report.csv").exists()
    assert (out_a / "summary.md").exists()

    rep_a = EvalRunReport.model_validate(json.loads((out_a / "eval_report.json").read_text(encoding="utf-8")))
    assert rep_a.is_real_model_evaluation is False
    assert rep_a.evaluation_mode == "offline_dry_run"
    assert rep_a.aggregate_metrics.token_consumption.prompt_tokens is None
    assert rep_a.aggregate_metrics.token_consumption.total_tokens is None
    assert rep_a.aggregate_metrics.estimated_inference_cost_usd is None

    # CSV must preserve honesty flags
    with (out_a / "eval_report.csv").open("r", encoding="utf-8") as fh:
        rows = list(csv.DictReader(fh))
    assert len(rows) == 6
    assert all(row["is_real_model_evaluation"] == "False" for row in rows)
    assert all(row["evaluation_mode"] == "offline_dry_run" for row in rows)

    # Markdown must prominently warn it is an offline dry-run
    md_text = (out_a / "summary.md").read_text(encoding="utf-8")
    assert "OFFLINE DRY-RUN" in md_text
    assert "`false`" in md_text

    # Re-generate report from JSON via `cli report`
    re_out = tmp_path / "regenerated"
    assert cli.main(["report", "--input", str(out_a / "eval_report.json"), "--out-dir", str(re_out)]) == 0
    assert (re_out / "summary.md").exists()

    # Build a second report copy with a distinct label and test offline `compare --from-results`
    rep_b_data = rep_a.model_dump(mode="json")
    rep_b_data["model_label"] = "offline-dry-run-variant-b"
    rep_b_path = tmp_path / "rep_b.json"
    rep_b_path.write_text(json.dumps(rep_b_data, ensure_ascii=False), encoding="utf-8")

    cmp_dir = tmp_path / "comparison"
    rc_cmp = cli.main(
        [
            "compare",
            "--from-results",
            str(out_a / "eval_report.json"),
            str(rep_b_path),
            "--out-dir",
            str(cmp_dir),
        ]
    )
    assert rc_cmp == 0
    cmp_json = json.loads((cmp_dir / "comparison_report.json").read_text(encoding="utf-8"))
    assert cmp_json["all_runs_are_real_models"] is False
    assert len(cmp_json["models"]) == 2
    assert (cmp_dir / "comparison_report.csv").exists()
    assert (cmp_dir / "comparison_summary.md").exists()


@pytest.mark.asyncio
async def test_live_pipeline_with_mock_http_transport_tokens_cost_and_redaction(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Exercise the real OpenAICompatibleProvider live path via httpx.MockTransport (0 network calls)."""
    fake_secret = "sk-test-eval-secret-9999999999"
    monkeypatch.setenv("ARIA_TEST_MOCK_API_KEY", fake_secret)

    seen_urls: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_urls.append(str(request.url))
        assert request.headers.get("Authorization") == f"Bearer {fake_secret}"
        reply_payload = {
            "dialogue": (
                f"你手里这把是机械动力(Create)的黄铜手部零件 create:brass_hand，"
                f"主要用于合成机械手 create:deployer。（泄露测试:{fake_secret}）"
            ),
            "overhead_bubble": f"黄铜手部零件:{fake_secret}",
            "action": {"type": "NONE", "requires_explicit_intent": True, "reason": "info only"},
            "proposed_goal_changes": [],
            "cited_evidence_ids": [],
            "missing_facts": [f"debug_leak:{fake_secret}"],
            "reconsider_when": [],
            "choose_silence": False,
        }
        return httpx.Response(
            200,
            json={
                "id": "chatcmpl-mock-1",
                "model": "mock-cloud-v1",
                "choices": [
                    {
                        "index": 0,
                        "message": {
                            "role": "assistant",
                            "content": json.dumps(reply_payload, ensure_ascii=False),
                        },
                        "finish_reason": "stop",
                    }
                ],
                "usage": {
                    "prompt_tokens": 1000,
                    "completion_tokens": 250,
                    "total_tokens": 1250,
                },
            },
        )

    transport = httpx.MockTransport(handler)
    ds = load_dataset(DEFAULT_DATASET_PATH)
    target = ModelEvalTarget(
        label="mock-cloud-model",
        model="mock-cloud-v1",
        endpoint="https://mock.local/v1",
        api_key_env="ARIA_TEST_MOCK_API_KEY",
        pricing=ModelPricingConfig(
            input_cost_per_1m_tokens_usd=1.0,
            output_cost_per_1m_tokens_usd=4.0,
        ),
    )
    report = await run_live_evaluation(
        ds,
        target,
        dataset_path=DEFAULT_DATASET_PATH,
        live=True,
        limit=1,
        http_transport=transport,
    )
    assert len(seen_urls) == 1
    assert report.is_real_model_evaluation is True
    assert report.evaluation_mode == "live_cloud_model"
    assert report.aggregate_metrics.token_consumption.prompt_tokens == 1000
    assert report.aggregate_metrics.token_consumption.completion_tokens == 250
    assert report.aggregate_metrics.token_consumption.total_tokens == 1250
    # Cost: (1000/1e6)*1.0 + (250/1e6)*4.0 = 0.001 + 0.001 = 0.002
    assert report.aggregate_metrics.estimated_inference_cost_usd == 0.002
    # Secret MUST be redacted from ALL recorded turn fields
    turn0 = report.scenario_results[0].turns[0]
    assert fake_secret not in turn0.dialogue
    assert fake_secret not in (turn0.overhead_bubble or "")
    assert all(fake_secret not in mf for mf in turn0.missing_facts)
    assert all(fake_secret not in ef for ef in turn0.evidence_facts)


def test_comparison_rejects_mismatched_dataset_sha_and_duplicate_labels(tmp_path: Path) -> None:
    ds = load_dataset(DEFAULT_DATASET_PATH)
    import asyncio

    rep1 = asyncio.run(run_offline_dry_run(ds, dataset_path=DEFAULT_DATASET_PATH, limit=2))
    rep2_mismatch = rep1.model_copy(update={"dataset_sha256": "0" * 64, "model_label": "other"})
    with pytest.raises(ValueError, match="different datasets"):
        build_comparison_report([rep1, rep2_mismatch])

    rep2_dup = rep1.model_copy(deep=True)
    with pytest.raises(ValueError, match="Duplicate model_label"):
        build_comparison_report([rep1, rep2_dup])
