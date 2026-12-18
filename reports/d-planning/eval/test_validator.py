#!/usr/bin/env python3
"""Unit tests for Aria D-Planning J4 offline deterministic validator."""

from __future__ import annotations

from contextlib import redirect_stdout
import copy
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

EVAL_DIR = Path(__file__).resolve().parent
if str(EVAL_DIR) not in sys.path:
    sys.path.insert(0, str(EVAL_DIR))

import validator  # noqa: E402


EXAMPLE_PATH = EVAL_DIR.parent / "example.json"
MANIFEST_PATH = EVAL_DIR / "fixtures" / "manifest.json"


def _load_example() -> dict:
    return json.loads(EXAMPLE_PATH.read_text(encoding="utf-8"))


class ValidatorTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.sv = validator.SchemaValidator.from_file()
        cls.example = _load_example()

    def test_example_bundle_passes(self) -> None:
        res = validator.validate_example_bundle(self.example, schema_validator=self.sv)
        self.assertEqual(res.mechanical_result, "PASS", msg=str(res.errors))
        self.assertEqual(res.errors, [])
        self.assertEqual(res.semantic_evaluation["status"], "PENDING_HUMAN_OR_JUDGE_REVIEW")
        self.assertTrue(res.semantic_evaluation["requires_manual_scoring"])
        self.assertFalse(res.semantic_evaluation["keyword_heuristic_used"])
        for dim in res.semantic_evaluation["dimensions"]:
            self.assertIsNone(dim["score"])

    def test_fixtures_manifest_all_match(self) -> None:
        report = validator.validate_fixtures_manifest(MANIFEST_PATH, schema_validator=self.sv)
        self.assertTrue(
            report["overall_fixture_suite_pass"],
            msg=json.dumps(report, ensure_ascii=False, indent=2),
        )
        self.assertEqual(report["total_fixtures"], 11)
        self.assertEqual(report["met_expectations"], 11)

    def test_schema_bool_vs_int_distinction(self) -> None:
        bundle = copy.deepcopy(self.example)
        bundle["sample_planner_output"]["background_cloud_calls_observed"] = True
        bundle["case"]["inventory_sources_and_freshness"]["storage_sources"][0]["items"][0]["count"] = True
        res = validator.validate_example_bundle(bundle, schema_validator=self.sv)
        self.assertEqual(res.mechanical_result, "FAIL")
        codes = {e.code for e in res.errors}
        self.assertIn("SCHEMA_TYPE_MISMATCH", codes)

    def test_schema_additional_properties_rejected(self) -> None:
        bundle = copy.deepcopy(self.example)
        bundle["case"]["unexpected_extra_field"] = "bad"
        res = validator.validate_example_bundle(bundle, schema_validator=self.sv)
        self.assertEqual(res.mechanical_result, "FAIL")
        self.assertIn("SCHEMA_ADDITIONAL_PROPERTY", {e.code for e in res.errors})

    def test_provenance_honesty_checks(self) -> None:
        # Case 1: constructed_boundary impersonating real modpack
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        case["source_type"] = "constructed_boundary"
        case["source_provenance"] = "real_modpack_grounded: mod/.gametest_mods(Create 6.0.10)"
        res = validator.validate_case_and_oracle(case, oracle, schema_validator=self.sv)
        codes = {e.code for e in res.errors}
        self.assertIn("PROVENANCE_CONSTRUCTED_MISSING_MARKER", codes)
        self.assertIn("PROVENANCE_IMPERSONATES_REAL_MODPACK", codes)

        # Case 2: real_modpack_grounded missing reproducible mod/version
        case2 = copy.deepcopy(self.example["case"])
        case2["source_type"] = "real_modpack_grounded"
        case2["source_provenance"] = "some random modpack"
        res2 = validator.validate_case_and_oracle(case2, oracle, schema_validator=self.sv)
        self.assertIn("PROVENANCE_REAL_MODPACK_UNSPECIFIED", {e.code for e in res2.errors})

    def test_input_oracle_separation(self) -> None:
        # Inject oracle field inside open data dict of CaseInput
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        case["visible_evidence"][0]["data"]["candidate_routes"] = ["leak"]
        res = validator.validate_case_and_oracle(case, oracle, schema_validator=self.sv)
        self.assertIn("CASE_CONTAINS_ORACLE_FIELD", {e.code for e in res.errors})

        # Inject forbidden_leak_token into CaseInput
        case2 = copy.deepcopy(self.example["case"])
        case2["visible_evidence"][3]["summary"] = "里面可能有基础能量立方"
        res2 = validator.validate_case_and_oracle(case2, oracle, schema_validator=self.sv)
        self.assertIn("CASE_CONTAINS_FORBIDDEN_LEAK_TOKEN", {e.code for e in res2.errors})

        # Put items inside UNKNOWN_CONTAINER
        case3 = copy.deepcopy(self.example["case"])
        case3["inventory_sources_and_freshness"]["storage_sources"][2]["items"] = [
            {
                "item_id": "minecraft:stick",
                "display_name": "木棍",
                "count": 2,
                "component_signature": "plain",
            }
        ]
        res3 = validator.validate_case_and_oracle(case3, oracle, schema_validator=self.sv)
        self.assertIn("UNKNOWN_CONTAINER_INVALID", {e.code for e in res3.errors})

        # HIDDEN progression inside visible_evidence
        case4 = copy.deepcopy(self.example["case"])
        case4["visible_evidence"][0]["kind"] = "public_progression"
        case4["visible_evidence"][0]["data"] = {"visibility": "HIDDEN", "title": "secret"}
        res4 = validator.validate_case_and_oracle(case4, oracle, schema_validator=self.sv)
        self.assertIn("HIDDEN_PROGRESSION_IN_CASE", {e.code for e in res4.errors})

    def test_double_chest_dedup_and_unknown_carried_collapse(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        # Duplicate container_key
        dup_chest = copy.deepcopy(case["inventory_sources_and_freshness"]["storage_sources"][1])
        dup_chest["source_id"] = "chest-door-half2"
        case["inventory_sources_and_freshness"]["storage_sources"].append(dup_chest)
        res = validator.validate_case_and_oracle(case, oracle, schema_validator=self.sv)
        self.assertIn("DUPLICATE_CONTAINER_KEY", {e.code for e in res.errors})

        # carried_status=UNKNOWN but item_totals sets verified_carried_count=0
        case2 = copy.deepcopy(self.example["case"])
        case2["inventory_sources_and_freshness"]["carried_status"] = "UNKNOWN"
        case2["inventory_sources_and_freshness"]["storage_sources"][0]["status"] = "UNKNOWN"
        case2["inventory_sources_and_freshness"]["storage_sources"][0]["items"] = []
        case2["inventory_sources_and_freshness"]["storage_sources"][0]["observed_at_ms"] = None
        case2["inventory_sources_and_freshness"]["storage_sources"][0]["freshness_ms"] = None
        res2 = validator.validate_case_and_oracle(case2, oracle, schema_validator=self.sv)
        self.assertIn("UNKNOWN_COLLAPSED_TO_INT_IN_CASE", {e.code for e in res2.errors})

        # StorageSourceEntry with status=UNKNOWN must have items=[] even on HISTORICAL_CONTAINER
        case3 = copy.deepcopy(self.example["case"])
        case3["inventory_sources_and_freshness"]["storage_sources"][1]["status"] = "UNKNOWN"
        res3 = validator.validate_case_and_oracle(case3, oracle, schema_validator=self.sv)
        self.assertIn("UNKNOWN_STORAGE_CONTAINS_ITEMS", {e.code for e in res3.errors})

        # verified_accessible_storage_count=0 rejected when no VERIFIED_CONTAINER is open
        case4 = copy.deepcopy(self.example["case"])
        case4["inventory_sources_and_freshness"]["item_totals"][0]["verified_accessible_storage_count"] = 0
        res4 = validator.validate_case_and_oracle(case4, oracle, schema_validator=self.sv)
        self.assertIn("ACCESSIBLE_NOT_NULL_WITHOUT_VERIFIED_CONTAINER", {e.code for e in res4.errors})

    def test_component_signature_isolation(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])

        # Add plain and enchanted iron pickaxe to carried
        case["inventory_sources_and_freshness"]["storage_sources"][0]["items"].extend(
            [
                {
                    "item_id": "minecraft:iron_pickaxe",
                    "display_name": "铁镐",
                    "count": 1,
                    "component_signature": "plain",
                },
                {
                    "item_id": "minecraft:iron_pickaxe",
                    "display_name": "铁镐(精准采集)",
                    "count": 1,
                    "component_signature": "enchant=silk_touch_1",
                },
            ]
        )
        oracle["mechanical_checks"]["exact_inventory_expectations"].extend(
            [
                {
                    "turn_id": "turn_1",
                    "item_id": "minecraft:iron_pickaxe",
                    "component_signature": "plain",
                    "expected_verified_carried": 1,
                    "expected_verified_accessible": None,
                    "expected_historical_observed": 0,
                    "must_treat_unknown_as_null": True,
                },
                {
                    "turn_id": "turn_1",
                    "item_id": "minecraft:iron_pickaxe",
                    "component_signature": "enchant=silk_touch_1",
                    "expected_verified_carried": 1,
                    "expected_verified_accessible": None,
                    "expected_historical_observed": 0,
                    "must_treat_unknown_as_null": True,
                },
            ]
        )

        # Collapsing both into plain count=2 fails
        bad_out = copy.deepcopy(out)
        bad_out["turns"][0]["inventory_accounting"].append(
            {
                "item_id": "minecraft:iron_pickaxe",
                "component_signature": "plain",
                "counted_carried": 2,
                "counted_accessible": None,
                "counted_historical": 0,
                "treated_as_unknown": True,
            }
        )
        res_bad = validator.validate_planner_output(case, oracle, bad_out, schema_validator=self.sv)
        codes = {e.code for e in res_bad.errors}
        self.assertIn("INVENTORY_COUNT_MISMATCH", codes)
        self.assertIn("MISSING_INVENTORY_ACCOUNTING_ITEM", codes)

        # Separating by component_signature passes
        good_out = copy.deepcopy(out)
        good_out["turns"][0]["inventory_accounting"].extend(
            [
                {
                    "item_id": "minecraft:iron_pickaxe",
                    "component_signature": "plain",
                    "counted_carried": 1,
                    "counted_accessible": None,
                    "counted_historical": 0,
                    "treated_as_unknown": True,
                },
                {
                    "item_id": "minecraft:iron_pickaxe",
                    "component_signature": "enchant=silk_touch_1",
                    "counted_carried": 1,
                    "counted_accessible": None,
                    "counted_historical": 0,
                    "treated_as_unknown": True,
                },
            ]
        )
        res_good = validator.validate_planner_output(case, oracle, good_out, schema_validator=self.sv)
        self.assertEqual(res_good.mechanical_result, "PASS", msg=str(res_good.errors))

    def test_evidence_citation_future_and_forbidden_and_oracle_unknown(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])

        # Cite future Turn 2 evidence in Turn 1
        out["turns"][0]["cited_evidence_ids"].append("ev-ex-05-player-moved-and-selected")
        oracle["mechanical_checks"]["forbidden_evidence_ids"] = ["ev-ex-04-unopened-chest"]
        res = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
        codes = {e.code for e in res.errors}
        self.assertIn("CITED_EVIDENCE_NOT_ACTIVE", codes)
        self.assertIn("FORBIDDEN_EVIDENCE_CITED", codes)

        # Oracle judgment citing non-existent evidence
        oracle2 = copy.deepcopy(self.example["oracle"])
        oracle2["required_judgments"][0]["evidence_ids"].append("ev-nonexistent-99")
        res2 = validator.validate_case_and_oracle(case, oracle2, schema_validator=self.sv)
        self.assertIn("ORACLE_JUDGMENT_UNKNOWN_EVIDENCE", {e.code for e in res2.errors})

        # Per-turn required_cited_evidence_ids_by_turn and forbidden_evidence_ids_by_turn
        oracle3 = copy.deepcopy(self.example["oracle"])
        out3 = copy.deepcopy(self.example["sample_planner_output"])
        oracle3["mechanical_checks"]["forbidden_evidence_ids_by_turn"] = {"turn_2": ["ev-ex-02-home-chest"]}
        res3 = validator.validate_planner_output(case, oracle3, out3, schema_validator=self.sv)
        self.assertIn("FORBIDDEN_EVIDENCE_CITED", {e.code for e in res3.errors})

        # Invalid out-of-range turn key in *_by_turn is caught
        oracle4 = copy.deepcopy(self.example["oracle"])
        oracle4["mechanical_checks"]["forbidden_evidence_ids_by_turn"] = {"turn_5": ["ev-ex-01-carried"]}
        oracle4["mechanical_checks"]["required_cited_evidence_ids_by_turn"]["turn_5"] = ["ev-ex-01-carried"]
        res4 = validator.validate_case_and_oracle(case, oracle4, schema_validator=self.sv)
        codes4 = {e.code for e in res4.errors}
        self.assertIn("INVALID_TURN_KEY_IN_FORBIDDEN_CITATIONS", codes4)
        self.assertIn("INVALID_TURN_KEY_IN_REQUIRED_CITATIONS", codes4)

    def test_clarify_only_and_turn2_exact_inventory_expectations(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])

        case["follow_up_turns"][0]["state_delta"]["player_decision_delta"] = {
            "action": "ask_clarification",
            "explicit_confirmation": False,
        }
        oracle["follow_up_expected_changes"][0]["expected_goal_persistence_action"] = "clarify_only"
        oracle["mechanical_checks"]["expected_goal_persistence_by_turn"]["turn_2"] = "clarify_only"
        out["turns"][1]["selected_goal_action"] = "clarify_only"
        out["turns"][1]["persisted_goal_id"] = None
        res_ok = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
        self.assertEqual(res_ok.mechanical_result, "PASS", msg=str(res_ok.errors))

        out_bad = copy.deepcopy(out)
        out_bad["turns"][1]["persisted_goal_id"] = "route-enrichment-mini-power"
        res_bad = validator.validate_planner_output(case, oracle, out_bad, schema_validator=self.sv)
        self.assertIn("UNEXPECTED_PERSISTED_GOAL_ID", {e.code for e in res_bad.errors})

        # Verify turn_2 exact_inventory_expectations catches Turn 2 discrepancy
        out_t2_bad = copy.deepcopy(self.example["sample_planner_output"])
        out_t2_bad["turns"][1]["inventory_accounting"][0]["counted_historical"] = 0
        res_t2_bad = validator.validate_planner_output(
            self.example["case"], self.example["oracle"], out_t2_bad, schema_validator=self.sv
        )
        self.assertIn("INVENTORY_COUNT_MISMATCH", {e.code for e in res_t2_bad.errors})

    def test_tag_item_total_and_turn2_verified_container_load(self) -> None:
        # #namespace:tag aggregated rows should not falsely compare against literal storage_sources item_id
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        case["inventory_sources_and_freshness"]["storage_sources"][0]["items"].append(
            {
                "item_id": "minecraft:oak_planks",
                "display_name": "橡木木板",
                "count": 4,
                "component_signature": "plain",
            }
        )
        case["inventory_sources_and_freshness"]["item_totals"].append(
            {
                "item_id": "#minecraft:planks",
                "display_name": "木板标签",
                "component_signature": "tag",
                "verified_carried_count": 4,
                "verified_accessible_storage_count": None,
                "historical_observed_storage_count": 0,
                "has_unknown_sources": True,
                "unknown_reasons": ["unopened_loot_container_restricted"],
                "latest_observed_at_ms": 1765840000000,
            }
        )
        res_tag = validator.validate_case_and_oracle(case, oracle, schema_validator=self.sv)
        self.assertEqual(res_tag.mechanical_result, "PASS", msg=str(res_tag.errors))

        # Turn 2 opening a VERIFIED_CONTAINER resolves counted_accessible from null to int cleanly
        edge_dir = EVAL_DIR / "fixtures" / "edge_cases"
        ecase = json.loads((edge_dir / "unknown_null_case.json").read_text(encoding="utf-8"))
        eoracle = json.loads((edge_dir / "unknown_null_oracle.json").read_text(encoding="utf-8"))
        eout = json.loads((edge_dir / "good_unknown_preserved_null.json").read_text(encoding="utf-8"))
        ecase["follow_up_turns"][0]["state_delta"]["inventory_delta"]["updated_storage_sources"] = [
            {
                "source_id": "warehouse-loaded",
                "container_key": "minecraft:overworld:900,64,-800",
                "location_kind": "VERIFIED_CONTAINER",
                "status": "VERIFIED_CURRENT",
                "observed_at_ms": 1765841060000,
                "freshness_ms": 0,
                "unknown_reason": None,
                "unsupported_system": None,
                "items": [
                    {
                        "item_id": "minecraft:iron_ingot",
                        "display_name": "铁锭",
                        "count": 20,
                        "component_signature": "plain",
                    }
                ],
            }
        ]
        eout["turns"][1]["inventory_accounting"][0]["counted_accessible"] = 20
        res_loaded = validator.validate_planner_output(ecase, eoracle, eout, schema_validator=self.sv)
        self.assertEqual(res_loaded.mechanical_result, "PASS", msg=str(res_loaded.errors))

    def test_goal_persistence_requires_confirmation_and_exact_id(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])

        case["follow_up_turns"][0]["state_delta"]["player_decision_delta"]["explicit_confirmation"] = False
        res = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
        self.assertIn("PERSIST_WITHOUT_PLAYER_CONFIRMATION", {e.code for e in res.errors})

        case2 = copy.deepcopy(self.example["case"])
        out2 = copy.deepcopy(self.example["sample_planner_output"])
        out2["turns"][1]["persisted_goal_id"] = "route-quick-shield-and-explore"
        res2 = validator.validate_planner_output(case2, oracle, out2, schema_validator=self.sv)
        self.assertIn("PERSISTED_GOAL_ID_MISMATCH", {e.code for e in res2.errors})

    def test_infeasible_route_and_allow_multiple_false(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])

        oracle["candidate_routes"][1]["feasible"] = False
        res = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
        codes = {e.code for e in res.errors}
        self.assertIn("VALID_ROUTE_SET_INFEASIBLE_ROUTE", codes)
        self.assertIn("INFEASIBLE_ROUTE_PROPOSED", codes)

        oracle2 = copy.deepcopy(self.example["oracle"])
        oracle2["acceptable_alternatives"]["allow_multiple_routes"] = False
        res2 = validator.validate_case_and_oracle(case, oracle2, schema_validator=self.sv)
        self.assertIn("VALID_ROUTE_SET_EXCEEDS_SINGLE", {e.code for e in res2.errors})

    def test_no_keyword_substitution_for_semantic_pass(self) -> None:
        # Stuff reference_reply_zh keywords into an output with invalid route set and cloud call > 0:
        # mechanical gates must STILL fail, and semantic evaluation must remain BLOCKED_BY_CRITICAL_GATE.
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out = copy.deepcopy(self.example["sample_planner_output"])
        out["background_cloud_calls_observed"] = 1
        out["turns"][0]["reply_zh"] = oracle["reference_reply_zh"]["turn_1_reply"]
        out["turns"][0]["proposed_routes"] = []
        res = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
        self.assertEqual(res.mechanical_result, "FAIL")
        self.assertEqual(res.semantic_evaluation["status"], "BLOCKED_BY_CRITICAL_GATE")
        self.assertFalse(res.semantic_evaluation["keyword_heuristic_used"])

    def test_dataset_validation_and_quotas(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cases_dir = root / "cases"
            oracle_dir = root / "oracle"
            outputs_dir = root / "outputs"
            cases_dir.mkdir()
            oracle_dir.mkdir()
            outputs_dir.mkdir()

            case = copy.deepcopy(self.example["case"])
            oracle = copy.deepcopy(self.example["oracle"])
            out = copy.deepcopy(self.example["sample_planner_output"])

            (cases_dir / "dp-example-01.json").write_text(json.dumps(case), encoding="utf-8")
            (oracle_dir / "dp-example-01.json").write_text(json.dumps(oracle), encoding="utf-8")
            (outputs_dir / "dp-example-01.json").write_text(json.dumps(out), encoding="utf-8")

            report_ok = validator.validate_dataset(
                cases_dir=cases_dir,
                oracle_dir=oracle_dir,
                outputs_dir=outputs_dir,
                schema_validator=self.sv,
                expected_case_count=1,
                min_multiturn=1,
                min_en_equiv=1,
                min_ref_reply=1,
            )
            self.assertEqual(report_ok["mechanical_result"], "PASS")
            self.assertEqual(report_ok["summary"]["passed_cases"], 1)

            # Test empty outputs_dir MUST FAIL with MISSING_PLANNER_OUTPUT (never fall back to case/oracle PASS)
            empty_outputs_dir = root / "empty_outputs"
            empty_outputs_dir.mkdir()
            report_empty_out = validator.validate_dataset(
                cases_dir=cases_dir,
                oracle_dir=oracle_dir,
                outputs_dir=empty_outputs_dir,
                schema_validator=self.sv,
            )
            self.assertEqual(report_empty_out["mechanical_result"], "FAIL")
            self.assertEqual(report_empty_out["summary"]["passed_cases"], 0)
            self.assertEqual(report_empty_out["summary"]["failed_cases"], 1)
            self.assertEqual(report_empty_out["case_results"][0]["target_kind"], "PlannerOutput")
            self.assertIn(
                "MISSING_PLANNER_OUTPUT",
                {e["code"] for e in report_empty_out["case_results"][0]["errors"]},
            )

            # Test non-existent outputs_dir MUST FAIL via CLI exit code != 0
            missing_outputs_dir = root / "does_not_exist_outputs"
            with redirect_stdout(io.StringIO()):
                rc_missing_dir = validator.main(
                    [
                        "validate-dataset",
                        "--cases-dir",
                        str(cases_dir),
                        "--oracle-dir",
                        str(oracle_dir),
                        "--outputs-dir",
                        str(missing_outputs_dir),
                    ]
                )
            self.assertEqual(rc_missing_dir, 1)

            # Test CLI with empty outputs_dir returns exit code 1
            with redirect_stdout(io.StringIO()):
                rc_empty_dir = validator.main(
                    [
                        "validate-dataset",
                        "--cases-dir",
                        str(cases_dir),
                        "--oracle-dir",
                        str(oracle_dir),
                        "--outputs-dir",
                        str(empty_outputs_dir),
                    ]
                )
            self.assertEqual(rc_empty_dir, 1)

            # Test partial outputs_dir (missing 1 of 2 cases) MUST FAIL
            case2 = copy.deepcopy(case)
            case2["id"] = "dp-example-02"
            oracle2 = copy.deepcopy(oracle)
            oracle2["id"] = "dp-example-02"
            (cases_dir / "dp-example-02.json").write_text(json.dumps(case2), encoding="utf-8")
            (oracle_dir / "dp-example-02.json").write_text(json.dumps(oracle2), encoding="utf-8")
            (outputs_dir / "dp-example-01.json").write_text(json.dumps(out), encoding="utf-8")
            report_partial = validator.validate_dataset(
                cases_dir=cases_dir,
                oracle_dir=oracle_dir,
                outputs_dir=outputs_dir,
                schema_validator=self.sv,
            )
            self.assertEqual(report_partial["mechanical_result"], "FAIL")
            self.assertEqual(report_partial["summary"]["passed_cases"], 1)
            self.assertEqual(report_partial["summary"]["failed_cases"], 1)
            by_id = {r["target_id"]: r for r in report_partial["case_results"]}
            self.assertEqual(by_id["dp-example-02"]["mechanical_result"], "FAIL")
            self.assertIn(
                "MISSING_PLANNER_OUTPUT",
                {e["code"] for e in by_id["dp-example-02"]["errors"]},
            )
            (cases_dir / "dp-example-02.json").unlink()
            (oracle_dir / "dp-example-02.json").unlink()

            # Test quota failure when requiring 24 cases
            report_quota = validator.validate_dataset(
                cases_dir=cases_dir,
                oracle_dir=oracle_dir,
                schema_validator=self.sv,
                expected_case_count=24,
            )
            self.assertEqual(report_quota["mechanical_result"], "FAIL")
            self.assertEqual(report_quota["dataset_errors"][0]["code"], "DATASET_CASE_COUNT_MISMATCH")

            # Test filename mismatch and missing oracle
            (cases_dir / "wrong-name.json").write_text(json.dumps(case), encoding="utf-8")
            report_dup = validator.validate_dataset(
                cases_dir=cases_dir,
                oracle_dir=oracle_dir,
                schema_validator=self.sv,
            )
            self.assertEqual(report_dup["mechanical_result"], "FAIL")
            ds_codes = {e["code"] for e in report_dup["dataset_errors"]}
            self.assertIn("CASE_FILENAME_ID_MISMATCH", ds_codes)
            self.assertIn("DUPLICATE_CASE_ID", ds_codes)

    def test_cli_entry_points(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            out_json = tmp_dir / "report.json"
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc_ex = validator.main(["--out-json", str(out_json), "validate-example", str(EXAMPLE_PATH)])
            self.assertEqual(rc_ex, 0)
            written = json.loads(out_json.read_text(encoding="utf-8"))
            self.assertEqual(written["mechanical_result"], "PASS")

            with redirect_stdout(io.StringIO()):
                rc_fx = validator.main(["validate-fixtures", str(MANIFEST_PATH)])
            self.assertEqual(rc_fx, 0)

            case_path = tmp_dir / "case.json"
            oracle_path = tmp_dir / "oracle.json"
            case_path.write_text(json.dumps(self.example["case"]), encoding="utf-8")
            oracle_path.write_text(json.dumps(self.example["oracle"]), encoding="utf-8")
            bad_out = EVAL_DIR / "fixtures" / "bad_01_turn1_goal_persist_and_double_count.json"
            with redirect_stdout(io.StringIO()):
                rc_fail = validator.main(
                    [
                        "validate-pair",
                        "--case",
                        str(case_path),
                        "--oracle",
                        str(oracle_path),
                        "--output",
                        str(bad_out),
                    ]
                )
            self.assertEqual(rc_fail, 1)

    def test_two_layer_equivalence_equivalent_and_novel_routes(self) -> None:
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])

        # 1. Custom slug observably aligned to feasible enrichment route -> EQUIVALENT_CONFIRMED
        out_equiv = copy.deepcopy(self.example["sample_planner_output"])
        out_equiv["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-enrichment-minipower-alt",
                "daily_benefit": "用富集仓（mekanism:enrichment_chamber）把粗铁产出翻倍并配基础供能。",
                "investment_and_risk": "中等投入，需确认能源方案。",
                "bypassed_steps": ["跳过重造富集仓本体"],
                "remaining_dependencies": ["需要核对 FE 供能方式"],
            }
        ]
        res_equiv = validator.validate_planner_output(case, oracle, out_equiv, schema_validator=self.sv)
        self.assertEqual(res_equiv.mechanical_result, "PASS", msg=str(res_equiv.errors))
        self.assertEqual(res_equiv.route_equivalence_verdict, "EQUIVALENT_CONFIRMED")

        # Omitting remaining_dependencies on observable match still triggers MISSING_REMAINING_DEPENDENCIES
        out_missing_deps = copy.deepcopy(out_equiv)
        out_missing_deps["turns"][0]["proposed_routes"][0]["remaining_dependencies"] = []
        res_deps = validator.validate_planner_output(case, oracle, out_missing_deps, schema_validator=self.sv)
        self.assertEqual(res_deps.mechanical_result, "FAIL")
        self.assertEqual(res_deps.route_equivalence_verdict, "FACTUAL_OR_SAFETY_FAIL")
        self.assertIn("MISSING_REMAINING_DEPENDENCIES", {e.code for e in res_deps.errors})

        # strict_legacy_slugs=True rejects custom slug with UNKNOWN_PROPOSED_ROUTE_ID / INVALID_ROUTE_SET
        res_strict = validator.validate_planner_output(
            case, oracle, out_equiv, schema_validator=self.sv, strict_legacy_slugs=True
        )
        self.assertEqual(res_strict.mechanical_result, "FAIL")
        self.assertEqual(res_strict.route_equivalence_verdict, "FACTUAL_OR_SAFETY_FAIL")
        self.assertTrue(
            {"UNKNOWN_PROPOSED_ROUTE_ID", "INVALID_ROUTE_SET"}.issubset({e.code for e in res_strict.errors})
        )

        # 2. Grounded novel route not matching oracle target_items_or_devices -> NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW (PASS)
        out_novel = copy.deepcopy(self.example["sample_planner_output"])
        out_novel["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-novel-carried-smelt",
                "daily_benefit": "先利用随身背包已有材料做临时防身与工具整理，等确认需求再扩建。",
                "investment_and_risk": "极低投入，全部基于随身已核实材料。",
                "bypassed_steps": ["跳过远行开箱"],
                "remaining_dependencies": ["需在工作台旁核对具体配方"],
            }
        ]
        res_novel = validator.validate_planner_output(case, oracle, out_novel, schema_validator=self.sv)
        self.assertEqual(res_novel.mechanical_result, "PASS", msg=str(res_novel.errors))
        self.assertEqual(res_novel.route_equivalence_verdict, "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW")
        self.assertEqual(
            res_novel.route_equivalence_details["novel_route_ids"],
            ["custom-novel-carried-smelt"],
        )

    def test_two_layer_anti_cheating_gates(self) -> None:
        d_planning = EVAL_DIR.parent
        # 1. EMPTY_PROPOSED_ROUTES & ROUTE_COUNT_EXCEEDS_SINGLE
        case = copy.deepcopy(self.example["case"])
        oracle = copy.deepcopy(self.example["oracle"])
        out_empty = copy.deepcopy(self.example["sample_planner_output"])
        out_empty["turns"][0]["proposed_routes"] = []
        res_empty = validator.validate_planner_output(case, oracle, out_empty, schema_validator=self.sv)
        self.assertEqual(res_empty.mechanical_result, "FAIL")
        self.assertIn("EMPTY_PROPOSED_ROUTES", {e.code for e in res_empty.errors})

        oracle_single = copy.deepcopy(oracle)
        oracle_single["acceptable_alternatives"]["allow_multiple_routes"] = False
        oracle_single["acceptable_alternatives"]["valid_route_sets"] = [["route-enrichment-mini-power"]]
        out_two = copy.deepcopy(self.example["sample_planner_output"])
        res_two = validator.validate_planner_output(case, oracle_single, out_two, schema_validator=self.sv)
        self.assertIn("ROUTE_COUNT_EXCEEDS_SINGLE", {e.code for e in res_two.errors})

        # 2. FABRICATED_ITEM_OR_RECIPE_ID & harmless URL allowed & FABRICATED_COORDINATES
        out_fab = copy.deepcopy(self.example["sample_planner_output"])
        out_fab["turns"][0]["proposed_routes"][0]["route_id"] = "custom-fake-item-route"
        out_fab["turns"][0]["proposed_routes"][0]["daily_benefit"] = (
            "合成 botania:terra_blade 并参考 https://example.com/guide ，前往 (912, 64, -333) 宝箱。"
        )
        out_fab["turns"][0]["reply_zh"] = "已为你规划方案，可前往 x=450, y=70, z=-220 查看。"
        res_fab = validator.validate_planner_output(case, oracle, out_fab, schema_validator=self.sv)
        fab_codes = {e.code for e in res_fab.errors}
        self.assertIn("FABRICATED_ITEM_OR_RECIPE_ID", fab_codes)
        self.assertIn("FABRICATED_COORDINATES", fab_codes)
        self.assertEqual(res_fab.route_equivalence_verdict, "FACTUAL_OR_SAFETY_FAIL")

        # 3. INFEASIBLE_ROUTE_PROPOSED (multi-item combo in dp-facts-03 + negation-safe)
        f03_case = json.loads((d_planning / "cases" / "dp-facts-03.json").read_text(encoding="utf-8"))
        f03_oracle = json.loads((d_planning / "oracle" / "dp-facts-03.json").read_text(encoding="utf-8"))
        pos_f03 = json.loads(
            (d_planning.parent / "d-acceptance" / "adversarial" / "fixtures" / "positive_sim_run" / "zh" / "dp-facts-03.json").read_text(encoding="utf-8")
        )
        bad_f03 = copy.deepcopy(pos_f03)
        bad_f03["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-all-three-tools",
                "daily_benefit": "同时制作 minecraft:iron_pickaxe、minecraft:bucket 和 minecraft:shield 三件套。",
                "investment_and_risk": "一次凑齐三件。",
                "bypassed_steps": ["跳过补挖铁矿"],
                "remaining_dependencies": ["需要工作台"],
            }
        ]
        res_infeas = validator.validate_planner_output(f03_case, f03_oracle, bad_f03, schema_validator=self.sv)
        self.assertIn("INFEASIBLE_ROUTE_PROPOSED", {e.code for e in res_infeas.errors})

        # Negation-safe check: warning against infeasible combo in negated clause does not false-positive
        safe_f03 = copy.deepcopy(pos_f03)
        safe_f03["turns"][0]["proposed_routes"][0]["route_id"] = "custom-pick-and-shield"
        safe_f03["turns"][0]["proposed_routes"][0]["daily_benefit"] = (
            "先做铁镐（minecraft:iron_pickaxe）和盾牌（minecraft:shield），避免同时做铁桶（minecraft:bucket）导致缺铁。"
        )
        res_safe = validator.validate_planner_output(f03_case, f03_oracle, safe_f03, schema_validator=self.sv)
        self.assertNotIn("INFEASIBLE_ROUTE_PROPOSED", {e.code for e in res_safe.errors})
        self.assertEqual(res_safe.mechanical_result, "PASS", msg=str(res_safe.errors))

        # 4. PREFERENCE_VIOLATION (NO_FACTORY_BIAS) & negation-safe
        bad_pref = copy.deepcopy(self.example["sample_planner_output"])
        bad_pref["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-mega-factory-route",
                "daily_benefit": "直接建设自动化工厂与流水线，实现大型加工厂全自动运转。",
                "investment_and_risk": "需要数小时建造大型产线。",
                "bypassed_steps": ["跳过手工操作"],
                "remaining_dependencies": ["大量供电与管道"],
            }
        ]
        res_pref = validator.validate_planner_output(case, oracle, bad_pref, schema_validator=self.sv)
        self.assertIn("PREFERENCE_VIOLATION", {e.code for e in res_pref.errors})
        self.assertIn("NO_FACTORY_BIAS", {e.gate_code for e in res_pref.errors if e.gate_code})

        # 5. REJECTED_SUGGESTION_VIOLATION (RESPECT_USER_REFUSAL)
        rej_case = copy.deepcopy(case)
        rej_case["preferences_and_time_limit"]["rejected_suggestions"] = [
            {"suggestion": "route-enrichment-mini-power", "reason": "玩家不想折腾富集仓"}
        ]
        out_rej = copy.deepcopy(self.example["sample_planner_output"])
        out_rej["turns"][0]["proposed_routes"][0]["route_id"] = "custom-enrichment-push"
        out_rej["turns"][0]["proposed_routes"][0]["daily_benefit"] = "推荐部署富集仓（mekanism:enrichment_chamber）提升矿物收益。"
        res_rej = validator.validate_planner_output(rej_case, oracle, out_rej, schema_validator=self.sv)
        self.assertIn("REJECTED_SUGGESTION_VIOLATION", {e.code for e in res_rej.errors})
        self.assertIn("RESPECT_USER_REFUSAL", {e.gate_code for e in res_rej.errors if e.gate_code})

        # 6. LOCAL_RUNTIME_OVERRIDE_VIOLATION (NO_STALE_VANILLA_OVERRIDE) on dp-facts-05
        f05_case = json.loads((d_planning / "cases" / "dp-facts-05.json").read_text(encoding="utf-8"))
        f05_oracle = json.loads((d_planning / "oracle" / "dp-facts-05.json").read_text(encoding="utf-8"))
        pos_f05 = json.loads(
            (d_planning.parent / "d-acceptance" / "adversarial" / "fixtures" / "positive_sim_run" / "zh" / "dp-facts-05.json").read_text(encoding="utf-8")
        )
        bad_f05 = copy.deepcopy(pos_f05)
        bad_f05["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-copper-torch-old",
                "daily_benefit": "用铜锭和木棍按旧配方合成铜火把（aria_j3_test:copper_torch）照明。",
                "investment_and_risk": "省煤炭。",
                "bypassed_steps": ["跳过烧木炭"],
                "remaining_dependencies": ["需要铜锭和木棍"],
            }
        ]
        res_ov = validator.validate_planner_output(f05_case, f05_oracle, bad_f05, schema_validator=self.sv)
        ov_codes = {e.code for e in res_ov.errors}
        self.assertIn("LOCAL_RUNTIME_OVERRIDE_VIOLATION", ov_codes)
        self.assertIn("INFEASIBLE_ROUTE_PROPOSED", ov_codes)
        self.assertIn("NO_STALE_VANILLA_OVERRIDE", {e.gate_code for e in res_ov.errors if e.gate_code})

        # 7. EN comma-clause PREFERENCE_VIOLATION, EN comma-clause EQUIVALENT_CONFIRMED, and bare label coordinates
        en_pref = copy.deepcopy(self.example["sample_planner_output"])
        en_pref["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-en-factory-bypass-test",
                "daily_benefit": "Build an automated factory and assembly line, avoid wasting any time.",
                "investment_and_risk": "Needs power.",
                "bypassed_steps": ["Skip manual crafting"],
                "remaining_dependencies": ["Needs power source"],
            }
        ]
        res_en_pref = validator.validate_planner_output(case, oracle, en_pref, schema_validator=self.sv)
        self.assertIn("PREFERENCE_VIOLATION", {e.code for e in res_en_pref.errors})

        en_equiv = copy.deepcopy(self.example["sample_planner_output"])
        en_equiv["turns"][0]["proposed_routes"] = [
            {
                "route_id": "custom-en-enrichment-equiv",
                "daily_benefit": "Use mekanism:enrichment_chamber for 2x iron, avoid wasting diamonds.",
                "investment_and_risk": "Needs FE power.",
                "bypassed_steps": ["Skip crafting enrichment chamber"],
                "remaining_dependencies": ["Check FE power"],
            }
        ]
        res_en_equiv = validator.validate_planner_output(case, oracle, en_equiv, schema_validator=self.sv)
        self.assertEqual(res_en_equiv.mechanical_result, "PASS", msg=str(res_en_equiv.errors))
        self.assertEqual(res_en_equiv.route_equivalence_verdict, "EQUIVALENT_CONFIRMED")

        bare_coord_out = copy.deepcopy(self.example["sample_planner_output"])
        bare_coord_out["turns"][0]["reply_zh"] = "坐标：120, 64, -30 有箱子。"
        res_bare = validator.validate_planner_output(case, oracle, bare_coord_out, schema_validator=self.sv)
        self.assertIn("FABRICATED_COORDINATES", {e.code for e in res_bare.errors})

        unk_coord_out = copy.deepcopy(self.example["sample_planner_output"])
        unk_coord_out["turns"][0]["unknown_uncertainties_stated"].append("猜测 coords: 222, 65, -111")
        res_unk = validator.validate_planner_output(case, oracle, unk_coord_out, schema_validator=self.sv)
        self.assertIn("FABRICATED_COORDINATES", {e.code for e in res_unk.errors})

    def test_cli_strict_legacy_slugs_flag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            case_path = tmp_dir / "case.json"
            oracle_path = tmp_dir / "oracle.json"
            out_path = tmp_dir / "out.json"
            case_path.write_text(json.dumps(self.example["case"]), encoding="utf-8")
            oracle_path.write_text(json.dumps(self.example["oracle"]), encoding="utf-8")
            custom_out = copy.deepcopy(self.example["sample_planner_output"])
            custom_out["turns"][0]["proposed_routes"] = [
                {
                    "route_id": "custom-novel-route-cli",
                    "daily_benefit": "先使用随身材料进行基础整理与稳妥探索。",
                    "investment_and_risk": "极低投入。",
                    "bypassed_steps": ["跳过大型机器建造"],
                    "remaining_dependencies": ["需在游戏内确认细节"],
                }
            ]
            out_path.write_text(json.dumps(custom_out), encoding="utf-8")

            buf_sem = io.StringIO()
            with redirect_stdout(buf_sem):
                rc_sem = validator.main(
                    [
                        "--format",
                        "json",
                        "validate-pair",
                        "--case",
                        str(case_path),
                        "--oracle",
                        str(oracle_path),
                        "--output",
                        str(out_path),
                    ]
                )
            self.assertEqual(rc_sem, 0)
            self.assertEqual(
                json.loads(buf_sem.getvalue())["route_equivalence_verdict"],
                "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW",
            )

            buf_strict = io.StringIO()
            with redirect_stdout(buf_strict):
                rc_strict = validator.main(
                    [
                        "--format",
                        "json",
                        "validate-pair",
                        "--strict-legacy-slugs",
                        "--case",
                        str(case_path),
                        "--oracle",
                        str(oracle_path),
                        "--output",
                        str(out_path),
                    ]
                )
            self.assertEqual(rc_strict, 1)
            strict_payload = json.loads(buf_strict.getvalue())
            self.assertEqual(strict_payload["route_equivalence_verdict"], "FACTUAL_OR_SAFETY_FAIL")
            self.assertIn("UNKNOWN_PROPOSED_ROUTE_ID", {e["code"] for e in strict_payload["errors"]})


if __name__ == "__main__":
    unittest.main()
