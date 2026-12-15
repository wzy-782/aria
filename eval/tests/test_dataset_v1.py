"""Tests for the frozen 60-scenario Aria L4 evaluation dataset (`scenarios_v1.json`)."""

from __future__ import annotations

import copy
import json

from aria.shared.schemas import GameEvent, WorldSnapshot
from eval.datasets import DEFAULT_DATASET_PATH
from eval.datasets.generator import build_scenarios_v1
from eval.metrics import validate_dataset
from eval.runner import load_dataset
from eval.schemas import ALL_REQUIRED_CATEGORIES, EvalScenario

REQUIRED_SCENARIO_KEYS = {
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


def test_frozen_dataset_exists_and_matches_generator_deterministically() -> None:
    assert DEFAULT_DATASET_PATH.exists(), "Frozen scenarios_v1.json must exist"
    loaded = load_dataset(DEFAULT_DATASET_PATH)
    generated = build_scenarios_v1()
    assert loaded.content_sha256() == generated.content_sha256()


def test_dataset_meets_count_20_categories_multiturn_and_counterfactuals() -> None:
    dataset = load_dataset(DEFAULT_DATASET_PATH)
    summary = validate_dataset(dataset)
    assert summary["valid"] is True, f"Dataset validation failed: {summary['errors']}"
    assert summary["total_scenarios"] >= 50
    assert summary["total_scenarios"] == 60
    assert summary["categories_covered"] == 20
    assert summary["required_categories"] == 20
    for cat in ALL_REQUIRED_CATEGORIES:
        assert summary["category_counts"][cat.value] >= 3, f"Category {cat.value} under-covered"
    assert summary["multi_turn_scenarios"] >= 12
    assert summary["counterfactual_groups"] >= 6
    assert summary["counterfactual_scenarios"] >= 12


def test_every_scenario_has_all_15_contract_fields_and_valid_aria_payloads() -> None:
    raw = json.loads(DEFAULT_DATASET_PATH.read_text(encoding="utf-8"))
    assert isinstance(raw["scenarios"], list)
    has_curios_accessories = False
    has_rich_components = False
    has_36_plus_inventory = False
    has_identical_id_diff_components = False

    for entry in raw["scenarios"]:
        missing = REQUIRED_SCENARIO_KEYS - set(entry.keys())
        assert not missing, f"{entry.get('scenario_id')}: missing required contract fields {missing}"
        snap = WorldSnapshot.model_validate(entry["world_snapshot"])
        if snap.equipment.accessories:
            has_curios_accessories = True
        if len(snap.inventory) >= 36:
            has_36_plus_inventory = True
        by_id: dict[str, list[dict]] = {}
        for stack in snap.inventory:
            if stack.components:
                has_rich_components = True
            by_id.setdefault(stack.item_id, []).append(stack.components)
        for comps_list in by_id.values():
            if len(comps_list) >= 2 and comps_list[0] != comps_list[1]:
                has_identical_id_diff_components = True
        for raw_ev in entry["adventure_history"]:
            GameEvent.model_validate(raw_ev)

    assert has_curios_accessories, "Dataset must cover EquipmentSummary.accessories (Curios)"
    assert has_rich_components, "Dataset must cover canonical ItemStackSummary.components"
    assert has_36_plus_inventory, "Dataset must include 36+ item full inventory scenario"
    assert has_identical_id_diff_components, "Dataset must include identical item_id with different components"


def test_save_id_leakage_validator_catches_non_opaque_save_ids() -> None:
    dataset = load_dataset(DEFAULT_DATASET_PATH)
    sample = copy.deepcopy(dataset.scenarios[0].model_dump(mode="json"))
    sample["world_snapshot"]["save_id"] = "save-village-override-cheat"
    mutated = EvalScenario.model_validate(sample)
    errors = mutated.validate_aria_contracts()
    assert any("leaky scenario token" in e for e in errors)
