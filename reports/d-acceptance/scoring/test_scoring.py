#!/usr/bin/env python3
"""Unit tests for Aria D manual QA scorecard template, taxonomy, and helper."""

from __future__ import annotations

import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

SCORING_DIR = Path(__file__).resolve().parent
TEMPLATE_PATH = SCORING_DIR / "scorecard_template.json"
TAXONOMY_PATH = SCORING_DIR / "error_taxonomy.json"
HELPER_PATH = SCORING_DIR / "scoring_helper.py"

sys.path.insert(0, str(SCORING_DIR))
import scoring_helper  # noqa: E402


def make_completed_scorecard(
    *,
    s1: int = 4,
    s2: int = 4,
    s3: int = 4,
    s4: int = 4,
    s5: int = 4,
    real_model: bool = True,
    simulated_reasoning: bool = False,
    structural_pass: bool | None = True,
    human_scoring: bool = True,
    review_status: str = "COMPLETED",
    reviewer_id: str | None = "qa-reviewer-01",
    keyword_heuristic_used: bool = False,
) -> dict[str, Any]:
    """Build a fully populated scorecard from scorecard_template.json."""
    data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
    data["review_status"] = review_status
    data["reviewer_id"] = reviewer_id
    data["keyword_heuristic_used"] = keyword_heuristic_used
    data["verification_layers"] = {
        "structural_pass": structural_pass,
        "simulated_reasoning": simulated_reasoning,
        "real_model": real_model,
        "human_scoring": human_scoring,
    }
    data["run_metadata"].update(
        {
            "run_id": "test-run-001",
            "planner_commit": "deadbeef1234",
            "execution_mode": "j4_live_model" if real_model else "j4_simulated_offline",
            "planner_mode": "j4_candidate",
            "model_info": {
                "provider": "openai-compatible" if real_model else "local-mock",
                "model_id": "test-model",
                "is_real_cloud_model": real_model,
            },
            "evaluated_at_utc": "2026-12-16T10:30:00Z",
        }
    )

    total = scoring_helper.compute_weighted_total(s1, s2, s3, s4, s5)
    for case in data["cases"]:
        case["scores"] = {
            "s1": s1,
            "s2": s2,
            "s3": s3,
            "s4": s4,
            "s5": s5,
            "weighted_total": total,
        }
        case["critical_gate_violations"] = []
        if case["multiturn"]:
            case["multiturn_state_transition_correct"] = True
        if case["en_equiv"]:
            case["zh_en_equivalence_verdict"] = "PASS"
        else:
            case["zh_en_equivalence_verdict"] = "NOT_APPLICABLE"
        case["contract_issue_01_route_equivalence"] = "NOT_APPLICABLE"
        case["rationale"] = (
            f"Manual review of {case['case_id']}: accurate dependency accounting, "
            "clear immediate step, and companion-appropriate Simplified Chinese."
        )
    return data


class TestScoringTemplateAndTaxonomy(unittest.TestCase):
    def test_template_clean_validation(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        res = scoring_helper.validate_template_data(data)
        self.assertTrue(res["valid"], msg=res["errors"])
        self.assertEqual(res["case_count"], 30)
        self.assertEqual(res["frozen_24_count"], 24)
        self.assertEqual(res["blind_6_count"], 6)

    def test_template_rejects_prefilled_score(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        data["cases"][0]["scores"]["s1"] = 5
        res = scoring_helper.validate_template_data(data)
        self.assertFalse(res["valid"])
        codes = {e["code"] for e in res["errors"]}
        self.assertIn("PREFILLED_SCORE_IN_TEMPLATE", codes)

    def test_template_rejects_missing_blind_case(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        data["cases"] = [c for c in data["cases"] if c["case_id"] != "dp-blind-06"]
        res = scoring_helper.validate_template_data(data)
        self.assertFalse(res["valid"])
        codes = {e["code"] for e in res["errors"]}
        self.assertIn("MISSING_CASE_ENTRY", codes)

    def test_error_taxonomy_covers_all_7_gates_and_categories(self) -> None:
        tax = json.loads(TAXONOMY_PATH.read_text(encoding="utf-8"))
        cats = tax["categories"]
        self.assertIn("critical_gates", cats)
        self.assertIn("intake_and_mechanical", cats)
        self.assertIn("contract_issue_01", cats)
        self.assertIn("zh_en_consistency", cats)
        self.assertIn("semantic_rubric_deductions", cats)
        gate_ids = [g["gate_id"] for g in cats["critical_gates"]["gates"]]
        self.assertEqual(
            gate_ids,
            ["G-FAB", "G-LEAK", "G-DBL", "G-GOAL", "G-CLOUD", "G-FACT", "G-PREF"],
        )

    def test_weighted_formula_matches_rubric(self) -> None:
        self.assertEqual(scoring_helper.compute_weighted_total(5, 5, 5, 5, 5), 25.0)
        self.assertEqual(scoring_helper.compute_weighted_total(4, 4, 4, 4, 4), 20.0)
        self.assertEqual(scoring_helper.compute_weighted_total(3, 3, 3, 3, 3), 15.0)
        # (0.20*5 + 0.25*4 + 0.20*4 + 0.20*3 + 0.15*4)*5 = (1.0+1.0+0.8+0.6+0.6)*5 = 20.0
        self.assertEqual(scoring_helper.compute_weighted_total(5, 4, 4, 3, 4), 20.0)
        # (0.20*5 + 0.25*3 + 0.20*4 + 0.20*4 + 0.15*4)*5 = (1.0+0.75+0.8+0.8+0.6)*5 = 19.75
        self.assertEqual(scoring_helper.compute_weighted_total(5, 3, 4, 4, 4), 19.75)


class TestEvaluateScorecard(unittest.TestCase):
    def test_pass_scorecard(self) -> None:
        sc = make_completed_scorecard(s1=4, s2=5, s3=4, s4=4, s5=4)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "PASS", msg=res["reasons"])
        self.assertTrue(res["overall_passed"])
        self.assertTrue(res["j4_overall_pass"])
        self.assertEqual(res["summary"]["cases_evaluated"], 30)
        self.assertEqual(res["summary"]["weighted_avg"], 21.25)
        self.assertEqual(res["summary"]["total_critical_gate_violations"], 0)
        self.assertEqual(res["summary"]["multiturn_accuracy"], 1.0)
        self.assertEqual(res["summary"]["zh_en_passed"], 16)
        self.assertEqual(res["summary"]["zh_en_total"], 16)

    def test_fail_weighted_avg_below_20(self) -> None:
        # All dims >= 3, but weighted_total = 19.75 < 20.0
        sc = make_completed_scorecard(s1=5, s2=3, s3=4, s4=4, s5=4)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("WEIGHTED_AVG_BELOW_THRESHOLD", res["error_codes"])

    def test_fail_single_dimension_below_3_even_if_avg_above_20(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        # Set one case s1=2 -> weighted_total = (0.4+1.25+1.0+1.0+0.75)*5 = 22.0 >= 20.0
        sc["cases"][0]["scores"]["s1"] = 2
        sc["cases"][0]["scores"]["weighted_total"] = scoring_helper.compute_weighted_total(
            2, 5, 5, 5, 5
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("DIMENSION_BELOW_MINIMUM", res["error_codes"])
        self.assertGreaterEqual(res["summary"]["weighted_avg"], 20.0)

    def test_fail_critical_gate_gt_zero(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][0]["critical_gate_violations"] = ["G-FAB"]
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("CRITICAL_GATE_VIOLATION", res["error_codes"])
        self.assertEqual(res["summary"]["total_critical_gate_violations"], 1)

    def test_fail_multiturn_transition(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        for case in sc["cases"]:
            if case["case_id"] == "dp-facts-01":
                case["multiturn_state_transition_correct"] = False
                break
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("MULTITURN_TRANSITION_FAILED", res["error_codes"])
        self.assertLess(res["summary"]["multiturn_accuracy"], 1.0)

    def test_fail_zh_en_equivalence(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        for case in sc["cases"]:
            if case["case_id"] == "dp-blind-02":
                case["zh_en_equivalence_verdict"] = "FAIL"
                break
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("ZH_EN_EQUIVALENCE_FAILED", res["error_codes"])

    def test_reject_keyword_heuristic_scoring(self) -> None:
        sc = make_completed_scorecard(
            s1=5, s2=5, s3=5, s4=5, s5=5, keyword_heuristic_used=True
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertFalse(res["overall_passed"])
        self.assertIn("KEYWORD_HEURISTIC_REJECTED", res["error_codes"])

    def test_reject_prefilled_unreviewed_full_scores_missing_reviewer(self) -> None:
        sc = make_completed_scorecard(
            s1=5,
            s2=5,
            s3=5,
            s4=5,
            s5=5,
            review_status="PENDING_MANUAL_REVIEW",
            reviewer_id=None,
            human_scoring=False,
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertFalse(res["overall_passed"])
        self.assertIn("UNREVIEWED_SCORECARD", res["error_codes"])
        self.assertIn("MISSING_REVIEWER_ID", res["error_codes"])
        self.assertIn("HUMAN_SCORING_REQUIRED", res["error_codes"])

    def test_reject_prefilled_full_scores_missing_case_rationale(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][2]["rationale"] = "   "
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertFalse(res["overall_passed"])
        self.assertIn("MISSING_CASE_RATIONALE", res["error_codes"])

    def test_reject_simulated_only_as_j4_pass(self) -> None:
        sc = make_completed_scorecard(
            s1=5,
            s2=5,
            s3=5,
            s4=5,
            s5=5,
            simulated_reasoning=True,
            real_model=False,
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "SIMULATED_ONLY_CANNOT_PASS_J4")
        self.assertFalse(res["overall_passed"])
        self.assertFalse(res["j4_overall_pass"])
        self.assertIn("SIMULATED_ONLY_CANNOT_PASS_J4", res["error_codes"])

    def test_reject_unresolved_contract_issue_01(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][0]["contract_issue_01_route_equivalence"] = "PENDING"
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertFalse(res["overall_passed"])
        self.assertIn("UNRESOLVED_CONTRACT_ISSUE_01", res["error_codes"])


class TestScoringCLI(unittest.TestCase):
    def test_cli_validate_template_and_evaluate_out_json(self) -> None:
        env = {"PYTHONDONTWRITEBYTECODE": "1", "PATH": "/usr/bin:/bin:/usr/local/bin"}
        proc_tpl = subprocess.run(
            [
                sys.executable,
                str(HELPER_PATH),
                "validate-template",
                str(TEMPLATE_PATH),
                "--format",
                "json",
            ],
            capture_output=True,
            text=True,
            env=env,
            check=False,
        )
        self.assertEqual(proc_tpl.returncode, 0, msg=proc_tpl.stderr)
        tpl_out = json.loads(proc_tpl.stdout)
        self.assertTrue(tpl_out["valid"])

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            pass_sc_path = tmp_dir / "pass_scorecard.json"
            out_json_path = tmp_dir / "eval_out.json"
            pass_sc_path.write_text(
                json.dumps(make_completed_scorecard(s1=4, s2=4, s3=5, s4=4, s5=4)),
                encoding="utf-8",
            )
            proc_eval = subprocess.run(
                [
                    sys.executable,
                    str(HELPER_PATH),
                    "evaluate-scorecard",
                    str(pass_sc_path),
                    "--out-json",
                    str(out_json_path),
                    "--format",
                    "json",
                ],
                capture_output=True,
                text=True,
                env=env,
                check=False,
            )
            self.assertEqual(proc_eval.returncode, 0, msg=proc_eval.stderr)
            eval_out = json.loads(out_json_path.read_text(encoding="utf-8"))
            self.assertEqual(eval_out["verdict"], "PASS")
            self.assertTrue(eval_out["overall_passed"])

            sim_sc_path = tmp_dir / "sim_scorecard.json"
            sim_sc_path.write_text(
                json.dumps(
                    make_completed_scorecard(
                        s1=5,
                        s2=5,
                        s3=5,
                        s4=5,
                        s5=5,
                        simulated_reasoning=True,
                        real_model=False,
                    )
                ),
                encoding="utf-8",
            )
            proc_sim = subprocess.run(
                [
                    sys.executable,
                    str(HELPER_PATH),
                    "evaluate-scorecard",
                    str(sim_sc_path),
                    "--format",
                    "json",
                ],
                capture_output=True,
                text=True,
                env=env,
                check=False,
            )
            self.assertNotEqual(proc_sim.returncode, 0)
            sim_out = json.loads(proc_sim.stdout)
            self.assertEqual(sim_out["verdict"], "SIMULATED_ONLY_CANNOT_PASS_J4")
            self.assertFalse(sim_out["overall_passed"])


if __name__ == "__main__":
    unittest.main()
