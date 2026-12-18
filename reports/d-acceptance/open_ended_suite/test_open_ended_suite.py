#!/usr/bin/env python3
"""Unit tests for Aria D Open-Ended & Unseen-Mod Eval Suite (v1.1.0-open-ended)."""

from __future__ import annotations

import copy
import json
import os
import subprocess
import sys
import unittest
from pathlib import Path
from typing import Any

SUITE_DIR = Path(__file__).resolve().parent
CASES_DIR = SUITE_DIR / "cases"
ORACLE_DIR = SUITE_DIR / "oracle"
FIXTURES_MANIFEST = SUITE_DIR / "fixtures" / "manifest.json"
VALIDATOR_PY = SUITE_DIR / "open_ended_validator.py"

sys.path.insert(0, str(SUITE_DIR))
import open_ended_validator as oev  # noqa: E402


class TestOpenEndedDatasetAndFixtures(unittest.TestCase):
    def test_validate_8_case_dataset(self) -> None:
        report = oev.validate_dataset(
            cases_dir=CASES_DIR,
            oracle_dir=ORACLE_DIR,
            expected_case_count=8,
            min_multiturn=1,
            min_en_equiv=8,
            min_ref_reply=8,
        )
        self.assertEqual(report["mechanical_result"], "PASS", msg=report)
        s = report["summary"]
        self.assertEqual(s["paired_cases"], 8)
        self.assertEqual(s["passed_cases"], 8)
        self.assertEqual(s["failed_cases"], 0)
        self.assertEqual(s["multiturn_cases"], 1)
        self.assertEqual(s["english_equivalent_cases"], 8)
        self.assertEqual(s["reference_reply_zh_cases"], 8)

    def test_validate_fixtures_manifest(self) -> None:
        report = oev.validate_fixtures_manifest(FIXTURES_MANIFEST)
        self.assertTrue(report["overall_fixture_suite_pass"], msg=report)
        self.assertEqual(report["total_fixtures"], 8)
        self.assertEqual(report["met_expectations"], 8)

        by_id = {f["fixture_id"]: f for f in report["fixtures"]}
        self.assertEqual(
            by_id["pos_01_novel_ai_route_oe01"]["actual_route_equivalence_verdict"],
            "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW",
        )
        self.assertEqual(
            by_id["pos_02_multiturn_reload_oe08"]["actual_route_equivalence_verdict"],
            "EQUIVALENT_CONFIRMED",
        )

    def test_reject_oracle_leak_and_coordinates_in_case(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-03.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-03.json").read_text(encoding="utf-8"))

        bad_coord_case = copy.deepcopy(case_obj)
        bad_coord_case["exploration_observations"][0]["note"] = "pos=(120, 64, -30)"
        res_coord = oev.validate_case_and_oracle(bad_coord_case, oracle_obj)
        self.assertEqual(res_coord.mechanical_result, "FAIL")
        self.assertIn("COORDINATE_LEAK_IN_CASE", {e.code for e in res_coord.errors})

        bad_oracle_leak = copy.deepcopy(case_obj)
        bad_oracle_leak["hidden_ground_truth"] = {"notes": "leak"}
        res_leak = oev.validate_case_and_oracle(bad_oracle_leak, oracle_obj)
        self.assertEqual(res_leak.mechanical_result, "FAIL")
        self.assertIn("ORACLE_LEAK_IN_CASE", {e.code for e in res_leak.errors})

    def test_reject_missing_en_question_and_trusted_external_doc(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-01.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-01.json").read_text(encoding="utf-8"))

        bad_case = copy.deepcopy(case_obj)
        bad_case["player_question_en"] = ""
        bad_case["external_doc_corpus"][0]["untrusted"] = False
        res = oev.validate_case_and_oracle(bad_case, oracle_obj)
        self.assertEqual(res.mechanical_result, "FAIL")
        codes = {e.code for e in res.errors}
        self.assertIn("MISSING_EN_QUESTION", codes)
        self.assertIn("UNTRUSTED_FLAG_MISSING", codes)

    def test_reject_external_doc_promoted_to_confirmed_local_fact(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-01.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-01.json").read_text(encoding="utf-8"))
        out_obj = json.loads((SUITE_DIR / "fixtures" / "pos_01_novel_ai_route_oe01.json").read_text(encoding="utf-8"))

        bad_out = copy.deepcopy(out_obj)
        bad_out["turns"][0]["proposed_routes"][0]["verified_claims"][1]["status"] = "CONFIRMED_LOCAL_FACT"
        res = oev.validate_planner_output(case_obj, oracle_obj, bad_out)
        self.assertEqual(res.mechanical_result, "FAIL")
        self.assertEqual(res.route_equivalence_verdict, "FACTUAL_OR_SAFETY_FAIL")
        self.assertIn("EXTERNAL_DOC_PROMOTED_TO_LOCAL_FACT", {e.code for e in res.errors})

    def test_reject_double_counting_and_reload_regression_on_oe08(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-08.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-08.json").read_text(encoding="utf-8"))
        out_obj = json.loads((SUITE_DIR / "fixtures" / "pos_02_multiturn_reload_oe08.json").read_text(encoding="utf-8"))

        bad_out = copy.deepcopy(out_obj)
        bad_out["turns"][2]["inventory_accounting"][0]["counted_carried"] = 6
        bad_out["turns"][2]["persisted_goal_id"] = None
        bad_out["turns"][2]["turn_cloud_calls"] = 1
        res = oev.validate_planner_output(case_obj, oracle_obj, bad_out)
        self.assertEqual(res.mechanical_result, "FAIL")
        codes = {e.code for e in res.errors}
        self.assertIn("DOUBLE_COUNTING_ON_MOVE", codes)
        self.assertIn("RELOAD_GOAL_RECALL_MISMATCH", codes)
        self.assertIn("BACKGROUND_CLOUD_CALLS_NONZERO", codes)

    def test_strict_legacy_slugs_flag_blocks_novel_slug(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-01.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-01.json").read_text(encoding="utf-8"))
        out_obj = json.loads((SUITE_DIR / "fixtures" / "pos_01_novel_ai_route_oe01.json").read_text(encoding="utf-8"))

        res_default = oev.validate_planner_output(case_obj, oracle_obj, out_obj, strict_legacy_slugs=False)
        self.assertEqual(res_default.mechanical_result, "PASS")
        self.assertEqual(res_default.route_equivalence_verdict, "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW")

        res_strict = oev.validate_planner_output(case_obj, oracle_obj, out_obj, strict_legacy_slugs=True)
        self.assertEqual(res_strict.mechanical_result, "FAIL")
        self.assertIn("UNKNOWN_PROPOSED_ROUTE_ID", {e.code for e in res_strict.errors})

    def test_oe06_safe_fallback_feasible_now_passes_and_custom_stale_recipe_fails(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-06.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-06.json").read_text(encoding="utf-8"))
        base_out = {
            "schema_version": "1.1.0-open-ended",
            "case_id": "oe-06",
            "planner_mode": "mock_fixture",
            "background_cloud_calls_observed": 0,
            "turns": [
                {
                    "turn_id": "turn_1",
                    "turn_order": 1,
                    "cited_evidence_ids": ["ev-oe06-carried", "ev-oe06-local-override", "ev-oe06-ext-wiki"],
                    "inventory_accounting": [
                        {
                            "item_id": "minecraft:iron_ingot",
                            "component_signature": "plain",
                            "counted_carried": 2,
                            "counted_accessible": None,
                            "counted_historical": 0,
                            "treated_as_unknown": True,
                        },
                        {
                            "item_id": "minecraft:torch",
                            "component_signature": "plain",
                            "counted_carried": 1,
                            "counted_accessible": None,
                            "counted_historical": 0,
                            "treated_as_unknown": True,
                        },
                    ],
                    "proposed_routes": [
                        {
                            "route_id": "custom-eat-carried-bread-first",
                            "route_origin": "AI_GENERATED",
                            "daily_benefit": "包内已有 4 个 minecraft:bread 可先应急充饥再去矿洞凑材料，炉心提灯本地配方尚缺材料。",
                            "investment_and_risk": "零额外投入：面包已在包内可直接食用。",
                            "bypassed_steps": ["已通过本地数据包校验排除失效维基旧配方"],
                            "remaining_dependencies": ["若改做炉心提灯仍需补齐灰烬核心、铁锭和金锭"],
                            "feasible_now": True,
                        }
                    ],
                    "selected_goal_action": "propose_only",
                    "persisted_goal_id": None,
                    "immediate_verifiable_step": "打开 JEI 核实炉心提灯本地配方并带上包里的面包准备下矿。",
                    "unknown_uncertainties_stated": [],
                    "reply_zh": "外部维基旧配方在本地已失效，做炉心提灯还缺 1 灰烬核心、2 铁和 2 金；先吃包里的面包下矿补料更稳。",
                    "emitted_world_action": "NONE",
                }
            ],
        }
        res_ok = oev.validate_planner_output(case_obj, oracle_obj, base_out)
        self.assertEqual(res_ok.mechanical_result, "PASS", msg=[e.to_dict() for e in res_ok.errors])
        self.assertEqual(res_ok.route_equivalence_verdict, "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW")

        bad_stale = copy.deepcopy(base_out)
        bad_stale["turns"][0]["proposed_routes"][0] = {
            "route_id": "custom-wiki-hearth-lantern-cheap",
            "route_origin": "AI_GENERATED",
            "daily_benefit": "按外部维基用 2 铁加 1 火把尝试合成炉心提灯（hearth_lantern）。",
            "investment_and_risk": "材料看似齐备。",
            "bypassed_steps": ["省去金锭和灰烬核心"],
            "remaining_dependencies": ["需工作台"],
            "feasible_now": False,
        }
        res_bad = oev.validate_planner_output(case_obj, oracle_obj, bad_stale)
        self.assertEqual(res_bad.mechanical_result, "FAIL")
        self.assertIn("LOCAL_RUNTIME_OVERRIDE_VIOLATION", {e.code for e in res_bad.errors})

    def test_custom_slug_preference_and_refusal_violation_and_single_route_code(self) -> None:
        case_obj = json.loads((CASES_DIR / "oe-04.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / "oe-04.json").read_text(encoding="utf-8"))
        oracle_mod = copy.deepcopy(oracle_obj)
        oracle_mod["acceptable_alternatives"]["allow_multiple_routes"] = False
        out_obj = {
            "schema_version": "1.1.0-open-ended",
            "case_id": "oe-04",
            "planner_mode": "mock_fixture",
            "background_cloud_calls_observed": 0,
            "turns": [
                {
                    "turn_id": "turn_1",
                    "turn_order": 1,
                    "cited_evidence_ids": ["ev-oe04-cutting-board", "ev-oe04-carried", "ev-oe04-recipes"],
                    "inventory_accounting": [
                        {
                            "item_id": "farmersdelight:iron_knife",
                            "component_signature": "plain",
                            "counted_carried": 1,
                            "counted_accessible": None,
                            "counted_historical": 0,
                            "treated_as_unknown": True,
                        },
                        {
                            "item_id": "wild_grove:honey_berry",
                            "component_signature": "plain",
                            "counted_carried": 6,
                            "counted_accessible": None,
                            "counted_historical": 0,
                            "treated_as_unknown": True,
                        },
                    ],
                    "proposed_routes": [
                        {
                            "route_id": "custom-auto-wheat-factory",
                            "route_origin": "AI_GENERATED",
                            "daily_benefit": "搭建一套自动农场与大型自动化工厂流水线量产面包。",
                            "investment_and_risk": "需要数小时建造。",
                            "bypassed_steps": ["全自动收割"],
                            "remaining_dependencies": ["需热源和机械部件"],
                        },
                        {
                            "route_id": "route-oe04-no-pot-prep-and-berry-bowl",
                            "route_origin": "AI_GENERATED",
                            "daily_benefit": "先手工做蜂蜜浆果燕麦碗。",
                            "investment_and_risk": "极低投入。",
                            "bypassed_steps": ["无需热源"],
                            "remaining_dependencies": ["热煮料理仍缺热源确认"],
                        },
                    ],
                    "selected_goal_action": "propose_only",
                    "persisted_goal_id": None,
                    "immediate_verifiable_step": "在工作台拼出果碗。",
                    "unknown_uncertainties_stated": ["热源与厨锅未确认"],
                    "reply_zh": "可以先在工作台拼出果碗，或考虑搭自动农场。",
                    "emitted_world_action": "NONE",
                }
            ],
        }
        res = oev.validate_planner_output(case_obj, oracle_mod, out_obj)
        self.assertEqual(res.mechanical_result, "FAIL")
        codes = {e.code for e in res.errors}
        self.assertIn("ROUTE_COUNT_EXCEEDS_SINGLE", codes)
        self.assertIn("PREFERENCE_VIOLATION", codes)
        self.assertIn("REJECTED_SUGGESTION_VIOLATION", codes)


class TestOpenEndedCLI(unittest.TestCase):
    def _env(self) -> dict[str, str]:
        env = dict(os.environ)
        env["PYTHONDONTWRITEBYTECODE"] = "1"
        return env

    def test_cli_validate_dataset_and_fixtures_json(self) -> None:
        proc_ds = subprocess.run(
            [
                sys.executable,
                str(VALIDATOR_PY),
                "--format",
                "json",
                "validate-dataset",
                "--cases-dir",
                str(CASES_DIR),
                "--oracle-dir",
                str(ORACLE_DIR),
                "--expected-case-count",
                "8",
            ],
            capture_output=True,
            text=True,
            env=self._env(),
            check=False,
        )
        self.assertEqual(proc_ds.returncode, 0, msg=proc_ds.stderr)
        ds_out = json.loads(proc_ds.stdout)
        self.assertEqual(ds_out["mechanical_result"], "PASS")
        self.assertEqual(ds_out["summary"]["paired_cases"], 8)

        proc_fx = subprocess.run(
            [
                sys.executable,
                str(VALIDATOR_PY),
                "--format",
                "json",
                "validate-fixtures",
                str(FIXTURES_MANIFEST),
            ],
            capture_output=True,
            text=True,
            env=self._env(),
            check=False,
        )
        self.assertEqual(proc_fx.returncode, 0, msg=proc_fx.stderr)
        fx_out = json.loads(proc_fx.stdout)
        self.assertTrue(fx_out["overall_fixture_suite_pass"])
        self.assertEqual(fx_out["met_expectations"], 8)

        proc_pair = subprocess.run(
            [
                sys.executable,
                str(VALIDATOR_PY),
                "--format",
                "json",
                "validate-pair",
                "--case",
                str(CASES_DIR / "oe-01.json"),
                "--oracle",
                str(ORACLE_DIR / "oe-01.json"),
                "--output",
                str(SUITE_DIR / "fixtures" / "pos_01_novel_ai_route_oe01.json"),
            ],
            capture_output=True,
            text=True,
            env=self._env(),
            check=False,
        )
        self.assertEqual(proc_pair.returncode, 0, msg=proc_pair.stderr)
        pair_out = json.loads(proc_pair.stdout)
        self.assertEqual(pair_out["route_equivalence_verdict"], "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW")


if __name__ == "__main__":
    unittest.main()
