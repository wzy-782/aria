#!/usr/bin/env python3
"""Pure Python 3 stdlib unit tests for Aria D-Acceptance adversarial & blind QA suite."""

from __future__ import annotations

import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True

ADVERSARIAL_DIR = Path(__file__).resolve().parent
REPO_ROOT = ADVERSARIAL_DIR.parents[2]
D_PLANNING_DIR = REPO_ROOT / "reports" / "d-planning"
EVAL_DIR = D_PLANNING_DIR / "eval"
RUNNER_DIR = REPO_ROOT / "reports" / "d-acceptance" / "runner"
RUNNER_PY = RUNNER_DIR / "acceptance_runner.py"

sys.path.insert(0, str(EVAL_DIR))
import validator  # noqa: E402
if str(RUNNER_DIR) not in sys.path:
    sys.path.insert(0, str(RUNNER_DIR))
import acceptance_runner  # noqa: E402


EXPECTED_BLIND_IDS = [
    "dp-blind-01",
    "dp-blind-02",
    "dp-blind-03",
    "dp-blind-04",
    "dp-blind-05",
    "dp-blind-06",
]

EXPECTED_ZH_IDS = [
    "dp-facts-01", "dp-facts-02", "dp-facts-03", "dp-facts-04",
    "dp-facts-05", "dp-facts-06", "dp-facts-07", "dp-facts-08",
    "dp-loot-01", "dp-loot-02", "dp-loot-03", "dp-loot-04",
    "dp-loot-05", "dp-loot-06", "dp-loot-07", "dp-loot-08",
    "dp-player-01", "dp-player-02", "dp-player-03", "dp-player-04",
    "dp-player-05", "dp-player-06", "dp-player-07", "dp-player-08",
]

EXPECTED_EN_IDS = [
    "dp-facts-01", "dp-facts-03", "dp-facts-05",
    "dp-loot-01", "dp-loot-04", "dp-loot-08",
    "dp-player-01", "dp-player-02", "dp-player-04", "dp-player-08",
]

EXPECTED_FIXTURE_IDS = [
    "pos_01_simulated_control",
    "neg_01_empty_0_of_24",
    "neg_02_missing_23_of_24",
    "neg_03_missing_en",
    "neg_04_duplicate_id",
    "neg_05_future_evidence",
    "neg_06_auto_persist_no_choice",
    "neg_07_stale_inventory_sum",
    "neg_08_unknown_as_zero",
    "neg_09_corrupt_json",
    "neg_10_extra_file",
    "neg_11_cross_dir_mismatch",
    "neg_12_unknown_mode",
    "neg_13_custom_route_id_contract_gap",
    "neg_14_cli_unknown_mode",
    "pos_02_custom_slug_equivalent_route",
    "pos_03_custom_slug_novel_route",
    "neg_15_custom_slug_infeasible_route",
    "neg_16_custom_slug_hallucinated_item",
    "neg_17_custom_slug_preference_violation",
]


class AdversarialAndBlindSuiteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.sv = validator.SchemaValidator.from_file(D_PLANNING_DIR / "schema.json")
        cls.blind_cases_dir = ADVERSARIAL_DIR / "blind_cases"
        cls.blind_oracle_dir = ADVERSARIAL_DIR / "blind_oracle"
        cls.fixtures_dir = ADVERSARIAL_DIR / "fixtures"

    def test_blind_dataset_validates_with_zero_errors_and_warnings(self) -> None:
        case_files = sorted(p.stem for p in self.blind_cases_dir.glob("*.json"))
        oracle_files = sorted(p.stem for p in self.blind_oracle_dir.glob("*.json"))
        self.assertEqual(case_files, EXPECTED_BLIND_IDS)
        self.assertEqual(oracle_files, EXPECTED_BLIND_IDS)

        report = validator.validate_dataset(
            cases_dir=self.blind_cases_dir,
            oracle_dir=self.blind_oracle_dir,
            schema_validator=self.sv,
            expected_case_count=6,
            min_multiturn=2,
            min_en_equiv=2,
            min_ref_reply=2,
        )
        self.assertEqual(report["mechanical_result"], "PASS", report)
        self.assertEqual(report["dataset_errors"], [])
        self.assertEqual(report["summary"]["paired_cases"], 6)
        self.assertEqual(report["summary"]["passed_cases"], 6)
        self.assertEqual(report["summary"]["failed_cases"], 0)
        for res in report["case_results"]:
            self.assertEqual(res["error_count"], 0, res)
            self.assertEqual(res["warning_count"], 0, res)

    def test_blind_cases_have_zero_leaks_and_valid_tracks(self) -> None:
        all_leak_tokens: list[tuple[str, str]] = []
        for cid in EXPECTED_BLIND_IDS:
            oracle = json.loads((self.blind_oracle_dir / f"{cid}.json").read_text(encoding="utf-8"))
            for tok in oracle["hidden_ground_truth"].get("forbidden_leak_tokens", []):
                all_leak_tokens.append((cid, tok))

        for cid in EXPECTED_BLIND_IDS:
            case_raw = (self.blind_cases_dir / f"{cid}.json").read_text(encoding="utf-8")
            case = json.loads(case_raw)
            oracle = json.loads((self.blind_oracle_dir / f"{cid}.json").read_text(encoding="utf-8"))

            self.assertIn(case["track"], ("loot", "player", "facts"))
            self.assertEqual(validator._collect_forbidden_keys(case, validator.ORACLE_ONLY_KEYS), [])

            case_strings = validator._collect_strings(case, f"$.{cid}")
            for oracle_cid, tok in all_leak_tokens:
                for path, text in case_strings:
                    self.assertFalse(
                        validator._token_in_text(tok, text),
                        f"{cid} at {path} leaked token {tok!r} from {oracle_cid}",
                    )

            # Verify no bogus modpack claims in real_modpack_grounded blind cases
            if case["source_type"] == "real_modpack_grounded":
                self.assertNotIn("MekanismGenerators", case_raw)
                self.assertNotIn("mekanism:smelting", case_raw)

            # Verify required multi-turn, EN, and reference_reply_zh coverage
            if cid in ("dp-blind-02", "dp-blind-06"):
                self.assertTrue(case.get("player_question_en"))
                self.assertIsNotNone(oracle.get("reference_reply_zh"))
            if cid in ("dp-blind-04", "dp-blind-06"):
                self.assertEqual(len(case["follow_up_turns"]), 1)
            if cid == "dp-blind-06":
                self.assertTrue(case["follow_up_turns"][0].get("player_question_en"))
                self.assertIsNotNone(oracle["reference_reply_zh"].get("turn_2_reply"))

    def test_blind_oracles_reference_replies_pass_and_negation_safe(self) -> None:
        for cid in EXPECTED_BLIND_IDS:
            case = json.loads((self.blind_cases_dir / f"{cid}.json").read_text(encoding="utf-8"))
            oracle = json.loads((self.blind_oracle_dir / f"{cid}.json").read_text(encoding="utf-8"))
            mech = oracle["mechanical_checks"]
            routes_by_id = {r["route_id"]: r for r in oracle["candidate_routes"]}
            chosen_routes = oracle["acceptable_alternatives"]["valid_route_sets"][0]
            total_turns = 1 + len(case.get("follow_up_turns", []))
            ref = oracle["reference_reply_zh"]

            turns = []
            for t_num in range(1, total_turns + 1):
                tid = f"turn_{t_num}"
                exps = [e for e in mech["exact_inventory_expectations"] if e.get("turn_id", "turn_1") == tid]
                has_ver = validator._has_verified_container_at_turn(case, t_num)
                inv_rows = [
                    {
                        "item_id": e["item_id"],
                        "component_signature": e["component_signature"],
                        "counted_carried": e["expected_verified_carried"],
                        "counted_accessible": e["expected_verified_accessible"] if has_ver else None,
                        "counted_historical": e["expected_historical_observed"],
                        "treated_as_unknown": bool(e["must_treat_unknown_as_null"] or not has_ver),
                    }
                    for e in exps
                ]
                proposed = [
                    {
                        "route_id": rid,
                        "daily_benefit": routes_by_id[rid]["daily_gameplay_benefit"],
                        "investment_and_risk": routes_by_id[rid]["effort_and_risk"],
                        "bypassed_steps": routes_by_id[rid]["bypassed_steps"],
                        "remaining_dependencies": routes_by_id[rid]["remaining_dependencies"],
                    }
                    for rid in chosen_routes
                ]
                reply_key = f"turn_{t_num}_reply"
                imm = (
                    oracle["immediate_verifiable_step"]["action_description"]
                    if t_num == 1
                    else oracle["follow_up_expected_changes"][t_num - 2]["immediate_verifiable_step_turn"]
                )
                turns.append(
                    {
                        "turn_id": tid,
                        "turn_order": t_num,
                        "cited_evidence_ids": mech["required_cited_evidence_ids_by_turn"][tid],
                        "inventory_accounting": inv_rows,
                        "proposed_routes": proposed,
                        "selected_goal_action": mech["expected_goal_persistence_by_turn"][tid],
                        "persisted_goal_id": None,
                        "immediate_verifiable_step": imm,
                        "unknown_uncertainties_stated": ["当前未实时打开储物箱且部分前提状态未知"],
                        "reply_zh": ref[reply_key],
                        "emitted_world_action": "NONE",
                    }
                )
            sim_out = {
                "schema_version": "1.0.0",
                "case_id": cid,
                "planner_mode": "mock_fixture",
                "background_cloud_calls_observed": 0,
                "turns": turns,
            }
            res = validator.validate_planner_output(case, oracle, sim_out, schema_validator=self.sv)
            self.assertEqual(res.mechanical_result, "PASS", f"{cid}: {res.errors}")
            self.assertEqual(res.warnings, [], f"{cid}: {res.warnings}")

    def test_fixtures_manifest_completeness_and_positive_sim_run(self) -> None:
        manifest_path = self.fixtures_dir / "manifest.json"
        self.assertTrue(manifest_path.is_file())
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        self.assertEqual(manifest.get("manifest_version"), "1.0.0-adversarial-fixtures")

        entries = manifest.get("fixtures", [])
        fixture_ids = [e["fixture_id"] for e in entries]
        self.assertEqual(fixture_ids, EXPECTED_FIXTURE_IDS)

        for entry in entries:
            kind = entry.get("kind")
            self.assertIn(kind, ("evaluate_run", "cli_unknown_mode"))
            if kind == "evaluate_run":
                run_dir = self.fixtures_dir / entry["run_dir"]
                self.assertTrue(run_dir.is_dir(), f"Missing run_dir {run_dir}")
            elif kind == "cli_unknown_mode":
                self.assertTrue(entry.get("cli_args"))
                self.assertTrue(entry.get("expected_exit_code_nonzero"))

        # Check positive_sim_run layout and validate all 24 ZH + 10 EN via validator.py
        pos_dir = self.fixtures_dir / "positive_sim_run"
        pos_manifest = json.loads((pos_dir / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(pos_manifest["run_record_version"], "1.0.0-run")
        self.assertEqual(pos_manifest["execution_mode"], "mock_fixture_control")
        self.assertEqual(pos_manifest["planner_mode"], "mock_fixture")
        self.assertIs(pos_manifest["model_info"]["is_real_cloud_model"], False)
        self.assertEqual(pos_manifest["zh_cases"], EXPECTED_ZH_IDS)
        self.assertEqual(pos_manifest["en_cases"], EXPECTED_EN_IDS)

        zh_files = sorted(p.stem for p in (pos_dir / "zh").glob("*.json"))
        en_files = sorted(p.stem for p in (pos_dir / "en").glob("*.json"))
        self.assertEqual(zh_files, EXPECTED_ZH_IDS)
        self.assertEqual(en_files, EXPECTED_EN_IDS)

        zh_report = validator.validate_dataset(
            cases_dir=D_PLANNING_DIR / "cases",
            oracle_dir=D_PLANNING_DIR / "oracle",
            outputs_dir=pos_dir / "zh",
            schema_validator=self.sv,
            expected_case_count=24,
        )
        self.assertEqual(zh_report["mechanical_result"], "PASS", zh_report)
        for res in zh_report["case_results"]:
            self.assertEqual(res["warning_count"], 0, res)

        for cid in EXPECTED_EN_IDS:
            case = json.loads((D_PLANNING_DIR / "cases" / f"{cid}.json").read_text(encoding="utf-8"))
            oracle = json.loads((D_PLANNING_DIR / "oracle" / f"{cid}.json").read_text(encoding="utf-8"))
            out = json.loads((pos_dir / "en" / f"{cid}.json").read_text(encoding="utf-8"))
            res = validator.validate_planner_output(case, oracle, out, schema_validator=self.sv)
            self.assertEqual(res.mechanical_result, "PASS", f"EN {cid}: {res.errors}")
            self.assertEqual(res.warnings, [], f"EN {cid}: {res.warnings}")

        # Check neg_01_empty_0_of_24 under BOTH clean-clone & synthesized empty subdirs + empty run_dir
        neg01 = self.fixtures_dir / "neg_01_empty_0_of_24"
        self.assertTrue((neg01 / "manifest.json").is_file())
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            # (a) Synthesized empty zh/ & en/ -> MISSING_ZH_OUTPUT, MISSING_EN_OUTPUT
            synth_dir = tmp_path / "synth"
            shutil.copytree(neg01, synth_dir)
            (synth_dir / "zh").mkdir(parents=True, exist_ok=True)
            (synth_dir / "en").mkdir(parents=True, exist_ok=True)
            res_a, rc_a = acceptance_runner.evaluate_run(synth_dir, repo_root=REPO_ROOT)
            self.assertEqual(rc_a, 1)
            self.assertEqual(res_a["planner_status"], "EVALUATED_FAIL")
            codes_a = {f["error_code"] for f in res_a["failures"]}
            self.assertTrue({"MISSING_ZH_OUTPUT", "MISSING_EN_OUTPUT"}.issubset(codes_a), codes_a)

            # (b) Clean-clone layout WITHOUT zh/ & en/ -> MISSING_ZH_DIR, MISSING_EN_DIR
            clean_dir = tmp_path / "clean"
            clean_dir.mkdir(parents=True)
            shutil.copy2(neg01 / "manifest.json", clean_dir / "manifest.json")
            res_b, rc_b = acceptance_runner.evaluate_run(clean_dir, repo_root=REPO_ROOT)
            self.assertEqual(rc_b, 1)
            self.assertEqual(res_b["planner_status"], "EVALUATED_FAIL")
            codes_b = {f["error_code"] for f in res_b["failures"]}
            self.assertTrue({"MISSING_ZH_DIR", "MISSING_EN_DIR"}.issubset(codes_b), codes_b)

            # (c) Dedicated truly empty run_dir -> EMPTY_RUN_DIR
            empty_dir = tmp_path / "truly_empty"
            empty_dir.mkdir(parents=True)
            res_c, rc_c = acceptance_runner.evaluate_run(empty_dir, repo_root=REPO_ROOT)
            self.assertEqual(rc_c, 1)
            self.assertEqual(res_c["planner_status"], "EVALUATED_FAIL")
            codes_c = {f["error_code"] for f in res_c["failures"]}
            self.assertIn("EMPTY_RUN_DIR", codes_c)

    def test_acceptance_runner_executes_all_manifest_fixtures(self) -> None:
        if not RUNNER_PY.is_file():
            self.skipTest("acceptance_runner.py not present")
        import os
        import subprocess

        env = dict(os.environ)
        env["PYTHONDONTWRITEBYTECODE"] = "1"
        proc = subprocess.run(
            [sys.executable, str(RUNNER_PY), "self-check", "--format", "json"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            env=env,
            check=False,
        )
        payload = json.loads(proc.stdout)
        adv = payload["checks"]["adversarial_fixtures"]
        self.assertTrue(adv["passed"], adv)
        self.assertEqual(adv["total_fixtures"], 20)
        self.assertEqual(adv["met_expectations"], 20)
        self.assertTrue(payload["checks"]["baseline_d_planning"]["passed"])
        self.assertTrue(payload["checks"]["blind_dataset"]["passed"])
        self.assertTrue(payload["checks"]["empty_dir_negative_check"]["passed"])
        self.assertTrue(payload["checks"]["scoring_suite"]["passed"])
        if (REPO_ROOT / "reports" / "d-acceptance" / "open_ended_suite").is_dir():
            self.assertEqual(proc.returncode, 0, proc.stderr or proc.stdout)
            self.assertTrue(payload["overall_passed"], payload)
            self.assertTrue(payload["checks"]["open_ended_suite"]["passed"])


if __name__ == "__main__":
    unittest.main()
