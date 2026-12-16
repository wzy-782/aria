"""Phase 1 independent audit tests: frozen dataset integrity, Core 6 scenarios, and eval safety invariants."""

from __future__ import annotations

import hashlib
import json

import pytest

from eval.metrics import validate_dataset
from eval.runner import LiveSafetyError, assert_live_authorized, load_dataset
from eval.schemas import ModelEvalTarget
from qa.live_verification.conftest import (
    CORE_STAGE2_SCENARIO_IDS,
    DATASET_PATH,
    EXPECTED_DATASET_CANONICAL_SHA256,
    EXPECTED_DATASET_FILE_SHA256,
)


def test_frozen_dataset_raw_and_canonical_sha256_unmodified() -> None:
    raw_bytes = DATASET_PATH.read_bytes()
    actual_file_sha = hashlib.sha256(raw_bytes).hexdigest()
    assert actual_file_sha == EXPECTED_DATASET_FILE_SHA256, (
        f"Frozen dataset modified! Expected raw SHA-256 {EXPECTED_DATASET_FILE_SHA256}, "
        f"got {actual_file_sha}"
    )

    dataset = load_dataset(DATASET_PATH)
    assert dataset.content_sha256() == EXPECTED_DATASET_CANONICAL_SHA256


def test_frozen_dataset_60_scenarios_20_categories_and_contracts_valid() -> None:
    dataset = load_dataset(DATASET_PATH)
    summary = validate_dataset(dataset)
    assert summary["valid"] is True, f"Dataset contract errors: {summary['errors']}"
    assert summary["total_scenarios"] == 60
    assert summary["categories_covered"] == 20
    assert summary["required_categories"] == 20
    assert all(count == 3 for count in summary["category_counts"].values())
    assert summary["multi_turn_scenarios"] == 16
    assert summary["counterfactual_groups"] == 8
    assert summary["counterfactual_scenarios"] == 16


def test_core_6_stage2_scenarios_present_and_well_formed() -> None:
    dataset = load_dataset(DATASET_PATH)
    by_id = {sc.scenario_id: sc for sc in dataset.scenarios}

    for sc_id in CORE_STAGE2_SCENARIO_IDS:
        assert sc_id in by_id, f"Missing Core Stage 2 scenario: {sc_id}"
        sc = by_id[sc_id]
        assert sc.validate_aria_contracts() == []

    # eval-19 and eval-20 must form an identical-pack counterfactual pair
    s19 = by_id["eval-19-plan-village-affordable-trade"]
    s20 = by_id["eval-20-plan-tower-scarce-food-relic"]
    assert s19.pack_id == s20.pack_id
    assert s19.counterfactual_group is not None
    assert s19.counterfactual_group == s20.counterfactual_group
    assert s19.world_snapshot["save_id"] != s20.world_snapshot["save_id"]

    # Replanning scenarios (eval-25, eval-26, eval-27) must be multi-turn and flagged
    expected_turns = {
        "eval-19-plan-village-affordable-trade": 1,
        "eval-20-plan-tower-scarce-food-relic": 1,
        "eval-21-plan-night-triage-low-vitals": 1,
        "eval-25-replan-refuse-travel-3turns": 3,
        "eval-26-replan-defer-trade-for-mining": 2,
        "eval-27-replan-refuse-nether-prefer-safety": 3,
    }
    for sc_id, n_turns in expected_turns.items():
        assert len(by_id[sc_id].turns) == n_turns

    for sc_id in (
        "eval-25-replan-refuse-travel-3turns",
        "eval-26-replan-defer-trade-for-mining",
        "eval-27-replan-refuse-nether-prefer-safety",
    ):
        assert by_id[sc_id].expected_factual_constraints.is_replanning_scenario is True


def test_eval_runner_live_safety_gate_refuses_without_live_flag_or_key(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("ARIA_LLM_API_KEY", raising=False)
    target = ModelEvalTarget(
        label="gpt-6-luna",
        model="gpt-6-luna",
        endpoint="https://api.openai.com/v1",
        api_key_env="ARIA_LLM_API_KEY",
    )
    with pytest.raises(LiveSafetyError):
        assert_live_authorized(target, live=False)
    with pytest.raises(LiveSafetyError):
        assert_live_authorized(target, live=True)

    # Even with an env var set, live=False must still refuse.
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-test-never-sent-0123456789")
    with pytest.raises(LiveSafetyError):
        assert_live_authorized(target, live=False)


def test_frozen_dataset_json_has_no_embedded_secrets() -> None:
    raw_text = DATASET_PATH.read_text(encoding="utf-8")
    assert "sk-" not in raw_text
    assert "Bearer " not in raw_text
    parsed = json.loads(raw_text)
    assert len(parsed["scenarios"]) == 60
