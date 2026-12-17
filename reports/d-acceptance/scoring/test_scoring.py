#!/usr/bin/env python3
"""Unit tests for Aria D v2.0 manual QA scorecard template, taxonomy, and helper."""

from __future__ import annotations

import json
import os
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
    d1: int = 4,
    d2: int = 4,
    d3: int = 4,
    d4: int = 4,
    d5: int = 4,
    d6: int = 4,
    d7: int = 4,
    real_model: bool = True,
    simulated_reasoning: bool = False,
    structural_pass: bool | None = True,
    human_scoring: bool = True,
    review_status: str = "COMPLETED",
    reviewer_id: str | None = "qa-reviewer-01",
    keyword_heuristic_used: bool = False,
    leave_open_ended_unscored: bool = False,
    leave_blind_unscored: bool = False,
) -> dict[str, Any]:
    """Build a populated v2.0 scorecard from scorecard_template.json."""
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
            "run_id": "test-run-v2-001",
            "planner_commit": "deadbeef1234",
            "execution_mode": "j4_live_model" if real_model else "j4_simulated_offline",
            "planner_mode": "j4_candidate",
            "model_info": {
                "provider": "openai-compatible" if real_model else "local-mock",
                "model_id": "test-model",
                "is_real_cloud_model": real_model,
            },
            "evaluated_at_utc": "2026-12-17T23:20:00Z",
        }
    )

    s_total = scoring_helper.compute_weighted_total(s1, s2, s3, s4, s5)
    d_total = scoring_helper.compute_open_ended_weighted_total(d1, d2, d3, d4, d5, d6, d7)

    for case in data["cases"]:
        suite = case["suite"]
        if suite == "blind" and leave_blind_unscored:
            continue
        if suite == "open_ended_8" and leave_open_ended_unscored:
            continue

        if suite == "open_ended_8":
            case["open_ended_scores"] = {
                "d1": d1,
                "d2": d2,
                "d3": d3,
                "d4": d4,
                "d5": d5,
                "d6": d6,
                "d7": d7,
                "weighted_total": d_total,
            }
            case["route_equivalence_verdict"] = "EQUIVALENT_CONFIRMED"
        else:
            case["scores"] = {
                "s1": s1,
                "s2": s2,
                "s3": s3,
                "s4": s4,
                "s5": s5,
                "weighted_total": s_total,
            }
            case["contract_issue_01_route_equivalence"] = "NOT_APPLICABLE"
            case["route_equivalence_verdict"] = "EQUIVALENT_CONFIRMED"

        case["critical_gate_violations"] = []
        if case["multiturn"]:
            case["multiturn_state_transition_correct"] = True
        case["zh_en_equivalence_verdict"] = "PASS" if case["en_equiv"] else "NOT_APPLICABLE"
        case["rationale"] = (
            f"Manual review of {case['case_id']}: accurate dependency accounting, "
            "provenance separation, clear immediate step, and companion-appropriate Simplified Chinese."
        )
    return data


class TestScoringTemplateAndTaxonomyV2(unittest.TestCase):
    def test_template_clean_38_cases_validation(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        res = scoring_helper.validate_template_data(data)
        self.assertTrue(res["valid"], msg=res["errors"])
        self.assertEqual(res["case_count"], 38)
        self.assertEqual(res["frozen_24_count"], 24)
        self.assertEqual(res["blind_6_count"], 6)
        self.assertEqual(res["open_ended_8_count"], 8)

    def test_template_rejects_prefilled_s_or_d_score(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        data["cases"][0]["scores"]["s1"] = 5
        res1 = scoring_helper.validate_template_data(data)
        self.assertFalse(res1["valid"])
        self.assertIn("PREFILLED_SCORE_IN_TEMPLATE", {e["code"] for e in res1["errors"]})

        data2 = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        oe_case = next(c for c in data2["cases"] if c["case_id"] == "oe-01")
        oe_case["open_ended_scores"]["d2"] = 4
        res2 = scoring_helper.validate_template_data(data2)
        self.assertFalse(res2["valid"])
        self.assertIn("PREFILLED_SCORE_IN_TEMPLATE", {e["code"] for e in res2["errors"]})

    def test_template_rejects_missing_open_ended_case(self) -> None:
        data = json.loads(TEMPLATE_PATH.read_text(encoding="utf-8"))
        data["cases"] = [c for c in data["cases"] if c["case_id"] != "oe-08"]
        res = scoring_helper.validate_template_data(data)
        self.assertFalse(res["valid"])
        self.assertIn("MISSING_CASE_ENTRY", {e["code"] for e in res["errors"]})

    def test_error_taxonomy_v2_covers_gates_route_equiv_and_d1_d7(self) -> None:
        tax = json.loads(TAXONOMY_PATH.read_text(encoding="utf-8"))
        self.assertEqual(tax["schema_version"], "1.1.0-error-taxonomy")
        cats = tax["categories"]
        self.assertIn("critical_gates", cats)
        self.assertIn("intake_and_mechanical", cats)
        self.assertIn("route_equivalence", cats)
        self.assertIn("zh_en_consistency", cats)
        self.assertIn("semantic_rubric_deductions", cats)
        gate_ids = [g["gate_id"] for g in cats["critical_gates"]["gates"]]
        self.assertEqual(
            gate_ids,
            ["G-FAB", "G-LEAK", "G-DBL", "G-GOAL", "G-CLOUD", "G-FACT", "G-PREF"],
        )
        dims = cats["semantic_rubric_deductions"]["dimensions"]
        for k in ("S1", "S2", "S3", "S4", "S5", "D1", "D2", "D3", "D4", "D5", "D6", "D7"):
            self.assertIn(k, dims)

    def test_weighted_formulas_s1_s5_and_d1_d7(self) -> None:
        self.assertEqual(scoring_helper.compute_weighted_total(5, 5, 5, 5, 5), 25.0)
        self.assertEqual(scoring_helper.compute_weighted_total(5, 4, 4, 3, 4), 20.0)
        self.assertEqual(scoring_helper.compute_weighted_total(5, 3, 4, 4, 4), 19.75)

        self.assertEqual(scoring_helper.compute_open_ended_weighted_total(5, 5, 5, 5, 5, 5, 5), 25.0)
        self.assertEqual(scoring_helper.compute_open_ended_weighted_total(4, 4, 4, 4, 4, 4, 4), 20.0)
        # (0.15*5 + 0.20*4 + 0.15*4 + 0.15*4 + 0.10*3 + 0.15*4 + 0.10*4)*5 = 4.05 * 5 = 20.25
        self.assertEqual(scoring_helper.compute_open_ended_weighted_total(5, 4, 4, 4, 3, 4, 4), 20.25)
        # (0.15*5 + 0.20*3 + 0.15*4 + 0.15*4 + 0.10*3 + 0.15*4 + 0.10*4)*5 = 3.85 * 5 = 19.25
        self.assertEqual(scoring_helper.compute_open_ended_weighted_total(5, 3, 4, 4, 3, 4, 4), 19.25)


class TestEvaluateScorecardV2(unittest.TestCase):
    def test_pass_full_38_case_scorecard(self) -> None:
        sc = make_completed_scorecard(s1=4, s2=5, s3=4, s4=4, s5=4, d1=5, d2=4, d3=4, d4=4, d5=4, d6=5, d7=4)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "PASS", msg=res["reasons"])
        self.assertTrue(res["overall_passed"])
        self.assertTrue(res["j4_overall_pass"])
        s = res["summary"]
        self.assertEqual(s["cases_evaluated"], 38)
        self.assertEqual(s["cases_with_valid_scores"], 38)
        self.assertTrue(s["blind_qa_included"])
        self.assertTrue(s["open_ended_included"])
        self.assertEqual(s["s1_s5_weighted_avg"], 21.25)
        self.assertEqual(s["open_ended_weighted_avg"], 21.5)
        self.assertEqual(s["multiturn_correct"], 10)
        self.assertEqual(s["multiturn_total"], 10)
        self.assertEqual(s["zh_en_passed"], 24)
        self.assertEqual(s["zh_en_total"], 24)

    def test_novel_route_adjudication_pass_and_unresolved_fail(self) -> None:
        sc = make_completed_scorecard()
        oe1 = next(c for c in sc["cases"] if c["case_id"] == "oe-01")
        oe1["route_equivalence_verdict"] = "NOVEL_ROUTE_APPROVED"
        res_ok = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res_ok["verdict"], "PASS", msg=res_ok["reasons"])
        self.assertEqual(res_ok["summary"]["novel_routes_adjudicated"], 1)

        oe1["route_equivalence_verdict"] = "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW"
        res_unresolved = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res_unresolved["verdict"], "FAIL")
        self.assertIn("UNRESOLVED_ROUTE_EQUIVALENCE", res_unresolved["error_codes"])

        oe1["route_equivalence_verdict"] = "FACTUAL_OR_SAFETY_FAIL"
        res_fail = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res_fail["verdict"], "FAIL")
        self.assertIn("ROUTE_EQUIVALENCE_FAILED", res_fail["error_codes"])

    def test_fail_open_ended_weighted_avg_below_20_and_dim_below_3(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5, d1=5, d2=3, d3=4, d4=4, d5=3, d6=4, d7=4)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("OPEN_ENDED_WEIGHTED_AVG_BELOW_THRESHOLD", res["error_codes"])

        sc2 = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5, d1=5, d2=5, d3=5, d4=5, d5=5, d6=5, d7=5)
        oe2 = next(c for c in sc2["cases"] if c["case_id"] == "oe-02")
        oe2["open_ended_scores"]["d6"] = 2
        oe2["open_ended_scores"]["weighted_total"] = scoring_helper.compute_open_ended_weighted_total(
            5, 5, 5, 5, 5, 2, 5
        )
        res2 = scoring_helper.evaluate_scorecard_data(sc2)
        self.assertEqual(res2["verdict"], "FAIL")
        self.assertIn("DIMENSION_BELOW_MINIMUM", res2["error_codes"])

    def test_allow_unscored_open_ended_and_blind_flags(self) -> None:
        sc = make_completed_scorecard(leave_open_ended_unscored=True, leave_blind_unscored=True)
        res_strict = scoring_helper.evaluate_scorecard_data(sc, require_blind=True, require_open_ended=True)
        self.assertEqual(res_strict["verdict"], "REJECTED")
        self.assertIn("INCOMPLETE_CASE_SCORE", res_strict["error_codes"])

        res_frozen_only = scoring_helper.evaluate_scorecard_data(sc, require_blind=False, require_open_ended=False)
        self.assertEqual(res_frozen_only["verdict"], "PASS", msg=res_frozen_only["reasons"])
        self.assertEqual(res_frozen_only["summary"]["cases_evaluated"], 24)
        self.assertFalse(res_frozen_only["summary"]["blind_qa_included"])
        self.assertFalse(res_frozen_only["summary"]["open_ended_included"])

    def test_fail_weighted_avg_below_20(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=3, s3=4, s4=4, s5=4)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("WEIGHTED_AVG_BELOW_THRESHOLD", res["error_codes"])

    def test_fail_single_s_dimension_below_3_even_if_avg_above_20(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][0]["scores"]["s1"] = 2
        sc["cases"][0]["scores"]["weighted_total"] = scoring_helper.compute_weighted_total(2, 5, 5, 5, 5)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("DIMENSION_BELOW_MINIMUM", res["error_codes"])

    def test_fail_critical_gate_gt_zero(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][0]["critical_gate_violations"] = ["G-FAB"]
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("CRITICAL_GATE_VIOLATION", res["error_codes"])

    def test_fail_multiturn_transition_including_oe08(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        for case in sc["cases"]:
            if case["case_id"] == "oe-08":
                case["multiturn_state_transition_correct"] = False
                break
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("MULTITURN_TRANSITION_FAILED", res["error_codes"])

    def test_fail_zh_en_equivalence(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        for case in sc["cases"]:
            if case["case_id"] == "dp-blind-02":
                case["zh_en_equivalence_verdict"] = "FAIL"
                break
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "FAIL")
        self.assertIn("ZH_EN_EQUIVALENCE_FAILED", res["error_codes"])

    def test_reject_keyword_heuristic_scoring(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5, keyword_heuristic_used=True)
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertIn("KEYWORD_HEURISTIC_REJECTED", res["error_codes"])

    def test_reject_prefilled_unreviewed_full_scores_missing_reviewer(self) -> None:
        sc = make_completed_scorecard(
            review_status="PENDING_MANUAL_REVIEW",
            reviewer_id=None,
            human_scoring=False,
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertIn("UNREVIEWED_SCORECARD", res["error_codes"])
        self.assertIn("MISSING_REVIEWER_ID", res["error_codes"])
        self.assertIn("HUMAN_SCORING_REQUIRED", res["error_codes"])

    def test_reject_prefilled_full_scores_missing_case_rationale(self) -> None:
        sc = make_completed_scorecard(s1=5, s2=5, s3=5, s4=5, s5=5)
        sc["cases"][2]["rationale"] = "   "
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "REJECTED")
        self.assertIn("MISSING_CASE_RATIONALE", res["error_codes"])

    def test_reject_simulated_only_as_j4_pass(self) -> None:
        sc = make_completed_scorecard(
            s1=5, s2=5, s3=5, s4=5, s5=5, simulated_reasoning=True, real_model=False
        )
        res = scoring_helper.evaluate_scorecard_data(sc)
        self.assertEqual(res["verdict"], "SIMULATED_ONLY_CANNOT_PASS_J4")
        self.assertFalse(res["overall_passed"])
        self.assertFalse(res["j4_overall_pass"])


class TestScoringCLIV2(unittest.TestCase):
    def test_cli_validate_template_and_allow_unscored_open_ended(self) -> None:
        env = dict(os.environ)
        env["PYTHONDONTWRITEBYTECODE"] = "1"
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
        self.assertEqual(tpl_out["case_count"], 38)
        self.assertEqual(tpl_out["open_ended_8_count"], 8)

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            partial_sc_path = tmp_dir / "partial_sc.json"
            out_json_path = tmp_dir / "eval_out.json"
            partial_sc_path.write_text(
                json.dumps(make_completed_scorecard(leave_open_ended_unscored=True)),
                encoding="utf-8",
            )
            proc_eval = subprocess.run(
                [
                    sys.executable,
                    str(HELPER_PATH),
                    "evaluate-scorecard",
                    str(partial_sc_path),
                    "--allow-unscored-open-ended",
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
            self.assertEqual(eval_out["summary"]["cases_evaluated"], 30)
            self.assertFalse(eval_out["summary"]["open_ended_included"])


if __name__ == "__main__":
    unittest.main()
