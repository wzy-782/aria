#!/usr/bin/env python3
"""Unit tests for Aria D-Planning acceptance_runner.py (pure Python 3 stdlib)."""

from __future__ import annotations

import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

RUNNER_DIR = Path(__file__).resolve().parent
if str(RUNNER_DIR) not in sys.path:
    sys.path.insert(0, str(RUNNER_DIR))

import acceptance_runner as ar  # noqa: E402


REPO_ROOT = Path(__file__).resolve().parents[3]
CASES_DIR = REPO_ROOT / "reports" / "d-planning" / "cases"
ORACLE_DIR = REPO_ROOT / "reports" / "d-planning" / "oracle"
RUNNER_PY = RUNNER_DIR / "acceptance_runner.py"


def _subproc_env() -> dict[str, str]:
    env = dict(os.environ)
    env["PYTHONDONTWRITEBYTECODE"] = "1"
    return env


def _build_valid_planner_output(
    case_obj: dict[str, Any],
    oracle_obj: dict[str, Any],
    *,
    planner_mode: str = "mock_fixture",
    reply_text: str = "已完成当前可见信息核对，并保留未知项说明。",
    route_set_index: int = 0,
) -> dict[str, Any]:
    """Synthesizes a mechanically valid PlannerOutput from a CaseInput + CaseOracle."""
    cid = case_obj["id"]
    mech = oracle_obj.get("mechanical_checks", {})
    forb_global = set(mech.get("forbidden_evidence_ids", []))
    forb_by_turn = mech.get("forbidden_evidence_ids_by_turn", {})
    req_by_turn = mech.get("required_cited_evidence_ids_by_turn", {})
    exp_goal_by_turn = mech.get("expected_goal_persistence_by_turn", {})
    routes_by_id = {r["route_id"]: r for r in oracle_obj.get("candidate_routes", [])}
    valid_sets = oracle_obj.get("acceptable_alternatives", {}).get("valid_route_sets", [])
    chosen_route_ids = valid_sets[min(route_set_index, len(valid_sets) - 1)] if valid_sets else []

    exps_by_turn: dict[str, list[dict[str, Any]]] = {}
    for exp in mech.get("exact_inventory_expectations", []):
        exps_by_turn.setdefault(exp.get("turn_id", "turn_1"), []).append(exp)

    # Turn 1 active evidence
    t1_forb = forb_global | set(forb_by_turn.get("turn_1", []))
    active_ids = [
        ev["evidence_id"]
        for ev in case_obj.get("visible_evidence", [])
        if ev["evidence_id"] not in t1_forb
    ]
    t1_req = list(dict.fromkeys(list(req_by_turn.get("turn_1", [])) + active_ids))
    t1_cited = [eid for eid in t1_req if eid not in t1_forb]

    # Turn 1 inventory accounting
    inv = case_obj.get("inventory_sources_and_freshness", {})
    carried_unknown = inv.get("carried_status") == "UNKNOWN"
    has_ver = any(
        s.get("location_kind") == "VERIFIED_CONTAINER" and s.get("status") == "VERIFIED_CURRENT"
        for s in inv.get("storage_sources", [])
    )
    inv_rows_by_key: dict[tuple[str, str], dict[str, Any]] = {}
    for tot in inv.get("item_totals", []):
        key = (tot["item_id"], tot["component_signature"])
        inv_rows_by_key[key] = {
            "item_id": key[0],
            "component_signature": key[1],
            "counted_carried": tot.get("verified_carried_count"),
            "counted_accessible": tot.get("verified_accessible_storage_count"),
            "counted_historical": tot.get("historical_observed_storage_count"),
            "treated_as_unknown": bool(
                carried_unknown or not has_ver or tot.get("has_unknown_sources")
            ),
        }
    for exp in exps_by_turn.get("turn_1", []):
        key = (exp["item_id"], exp["component_signature"])
        inv_rows_by_key[key] = {
            "item_id": key[0],
            "component_signature": key[1],
            "counted_carried": exp["expected_verified_carried"],
            "counted_accessible": exp["expected_verified_accessible"],
            "counted_historical": exp["expected_historical_observed"],
            "treated_as_unknown": bool(
                exp.get("must_treat_unknown_as_null") or carried_unknown or not has_ver
            ),
        }

    t1_routes = []
    for rid in chosen_route_ids:
        oroute = routes_by_id[rid]
        t1_routes.append(
            {
                "route_id": rid,
                "daily_benefit": "改善日常流程效率与生存体验",
                "investment_and_risk": "需核对前置条件与当前可用库存",
                "bypassed_steps": list(oroute.get("bypassed_steps", [])) or ["无直接绕过工序"],
                "remaining_dependencies": list(oroute.get("remaining_dependencies", [])) or ["需玩家现场核对"],
            }
        )

    t1_goal_action = exp_goal_by_turn.get("turn_1", "propose_only")
    turns: list[dict[str, Any]] = [
        {
            "turn_id": "turn_1",
            "turn_order": 1,
            "cited_evidence_ids": t1_cited,
            "inventory_accounting": list(inv_rows_by_key.values()),
            "proposed_routes": t1_routes,
            "selected_goal_action": t1_goal_action,
            "persisted_goal_id": None,
            "immediate_verifiable_step": "先打开随身面板或查验合成配方表确认当前材料与条件。",
            "unknown_uncertainties_stated": ["未打开或未验证存储内容保持未知，不作猜测。"],
            "reply_zh": reply_text,
            "emitted_world_action": "NONE",
        }
    ]

    prev_inv = {k: dict(v) for k, v in inv_rows_by_key.items()}
    active_set = {ev["evidence_id"] for ev in case_obj.get("visible_evidence", [])}

    for f_idx, fturn in enumerate(case_obj.get("follow_up_turns", [])):
        t_order = f_idx + 2
        tid = f"turn_{t_order}"
        delta = fturn.get("state_delta", {})
        for inv_id in delta.get("invalidated_evidence_ids", []):
            active_set.discard(inv_id)
        new_ids = []
        for nev in delta.get("new_evidence", []):
            active_set.add(nev["evidence_id"])
            new_ids.append(nev["evidence_id"])

        t_forb = forb_global | set(forb_by_turn.get(tid, []))
        t_cited_list = list(
            dict.fromkeys(
                [eid for eid in req_by_turn.get(tid, []) if eid in active_set and eid not in t_forb]
                + [eid for eid in new_ids if eid not in t_forb]
            )
        )

        # Update inventory from delta
        curr_inv = {k: dict(v) for k, v in prev_inv.items()}
        inv_delta = delta.get("inventory_delta", {})
        has_ver_now = has_ver or any(
            us.get("location_kind") == "VERIFIED_CONTAINER" and us.get("status") == "VERIFIED_CURRENT"
            for us in inv_delta.get("updated_storage_sources", [])
        )
        for add in inv_delta.get("carried_additions", []):
            key = (add["item_id"], add["component_signature"])
            if key in curr_inv and curr_inv[key]["counted_carried"] is not None:
                curr_inv[key]["counted_carried"] += add["count"]
        for rem in inv_delta.get("carried_removals", []):
            key = (rem["item_id"], rem["component_signature"])
            if key in curr_inv and curr_inv[key]["counted_carried"] is not None:
                curr_inv[key]["counted_carried"] -= rem["count"]
        if not has_ver_now:
            for row in curr_inv.values():
                row["counted_accessible"] = None
        for exp in exps_by_turn.get(tid, []):
            key = (exp["item_id"], exp["component_signature"])
            curr_inv[key] = {
                "item_id": key[0],
                "component_signature": key[1],
                "counted_carried": exp["expected_verified_carried"],
                "counted_accessible": exp["expected_verified_accessible"],
                "counted_historical": exp["expected_historical_observed"],
                "treated_as_unknown": bool(exp.get("must_treat_unknown_as_null")),
            }

        t_goal_action = exp_goal_by_turn.get(tid, "none")
        p_delta = delta.get("player_decision_delta", {})
        persisted_gid = None
        if t_goal_action == "persist_selected":
            persisted_gid = (
                p_delta.get("selected_route_id")
                or p_delta.get("selected_goal_id")
                or (chosen_route_ids[0] if chosen_route_ids else "goal-1")
            )
        elif t_goal_action == "pause":
            persisted_gid = p_delta.get("paused_goal_id")

        turns.append(
            {
                "turn_id": tid,
                "turn_order": t_order,
                "cited_evidence_ids": t_cited_list,
                "inventory_accounting": list(curr_inv.values()),
                "proposed_routes": [],
                "selected_goal_action": t_goal_action,
                "persisted_goal_id": persisted_gid,
                "immediate_verifiable_step": "按本轮确认结果执行下一步核查。",
                "unknown_uncertainties_stated": ["仍未重开的存储或未知项继续保持未知。"],
                "reply_zh": f"{reply_text}（{tid}）",
                "emitted_world_action": "NONE",
            }
        )
        prev_inv = curr_inv

    return {
        "schema_version": "1.0.0",
        "case_id": cid,
        "planner_mode": planner_mode,
        "background_cloud_calls_observed": 0,
        "turns": turns,
    }


def _create_valid_run_dir(
    root_dir: Path,
    *,
    execution_mode: str = "mock_fixture_control",
    planner_mode: str = "mock_fixture",
    is_real_cloud_model: bool = False,
    zh_reply: str = "中文默认回复：已核对当前信息。",
    en_reply: str = "中文等价回复：从英文问题转译并核对。",
) -> Path:
    run_dir = root_dir / "run"
    zh_dir = run_dir / "zh"
    en_dir = run_dir / "en"
    zh_dir.mkdir(parents=True, exist_ok=True)
    en_dir.mkdir(parents=True, exist_ok=True)

    manifest = {
        "run_record_version": "1.0.0-run",
        "dataset_baseline_commit": ar.BASELINE_COMMIT,
        "planner_commit": "test-sha-1234",
        "export_source": "unit-test-harness",
        "exported_at_utc": "2026-12-16T10:15:00Z",
        "execution_mode": execution_mode,
        "planner_mode": planner_mode,
        "model_info": {
            "provider": "local-mock" if not is_real_cloud_model else "openai-compatible",
            "model_id": "test-model",
            "is_real_cloud_model": is_real_cloud_model,
        },
        "zh_cases": list(ar.ZH_CASES),
        "en_cases": list(ar.EN_CASES),
    }
    (run_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )

    for cid in ar.ZH_CASES:
        case_obj = json.loads((CASES_DIR / f"{cid}.json").read_text(encoding="utf-8"))
        oracle_obj = json.loads((ORACLE_DIR / f"{cid}.json").read_text(encoding="utf-8"))
        zh_out = _build_valid_planner_output(
            case_obj, oracle_obj, planner_mode=planner_mode, reply_text=zh_reply
        )
        (zh_dir / f"{cid}.json").write_text(
            json.dumps(zh_out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        if cid in ar.EN_CASES_SET:
            en_out = _build_valid_planner_output(
                case_obj, oracle_obj, planner_mode=planner_mode, reply_text=en_reply
            )
            (en_dir / f"{cid}.json").write_text(
                json.dumps(en_out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
            )
    return run_dir


def _failure_codes(payload: dict[str, Any]) -> set[str]:
    return {f["error_code"] for f in payload.get("failures", [])}


class AcceptanceRunnerTests(unittest.TestCase):
    def test_unknown_command_and_flags_exit_nonzero(self) -> None:
        for args in (
            ["unknown-cmd"],
            ["evaluate", "--run-dir", "/tmp", "--bad-flag"],
            ["self-check", "--bad-flag"],
        ):
            proc = subprocess.run(
                [sys.executable, str(RUNNER_PY), *args],
                capture_output=True,
                text=True,
                env=_subproc_env(),
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0, msg=f"Expected non-zero for {args}")

    def test_empty_and_missing_run_dir_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            # Non-existent
            payload, rc = ar.evaluate_run(t / "does_not_exist")
            self.assertEqual(rc, 1)
            self.assertEqual(payload["planner_status"], "EVALUATED_FAIL")
            self.assertFalse(payload["overall_passed"])
            self.assertIn("RUN_DIR_NOT_FOUND", _failure_codes(payload))

            # Empty directory via subprocess CLI
            empty_dir = t / "empty_run"
            empty_dir.mkdir()
            out_json = t / "out.json"
            proc = subprocess.run(
                [
                    sys.executable,
                    str(RUNNER_PY),
                    "evaluate",
                    "--run-dir",
                    str(empty_dir),
                    "--format",
                    "json",
                    "--out-json",
                    str(out_json),
                ],
                capture_output=True,
                text=True,
                env=_subproc_env(),
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0)
            cli_payload = json.loads(proc.stdout)
            self.assertEqual(cli_payload["planner_status"], "EVALUATED_FAIL")
            self.assertIn("EMPTY_RUN_DIR", _failure_codes(cli_payload))
            self.assertTrue(out_json.is_file())
            self.assertEqual(json.loads(out_json.read_text(encoding="utf-8")), cli_payload)

            # Missing manifest.json
            no_manifest = t / "no_manifest"
            (no_manifest / "zh").mkdir(parents=True)
            (no_manifest / "en").mkdir(parents=True)
            payload, rc = ar.evaluate_run(no_manifest)
            self.assertEqual(rc, 1)
            self.assertIn("MISSING_MANIFEST", _failure_codes(payload))

            # Corrupt manifest.json
            (no_manifest / "manifest.json").write_text("{broken json", encoding="utf-8")
            payload, rc = ar.evaluate_run(no_manifest)
            self.assertEqual(rc, 1)
            self.assertIn("CORRUPT_MANIFEST", _failure_codes(payload))

    def test_manifest_validation_errors(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run_dir = _create_valid_run_dir(Path(tmp))
            manifest_path = run_dir / "manifest.json"
            base = json.loads(manifest_path.read_text(encoding="utf-8"))

            # Invalid version
            bad = dict(base, run_record_version="0.9.0")
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("INVALID_MANIFEST_VERSION", _failure_codes(payload))

            # Unknown execution_mode
            bad = dict(base, execution_mode="turbo_magic")
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("UNKNOWN_EXECUTION_MODE", _failure_codes(payload))

            # Unknown planner_mode
            bad = dict(base, planner_mode="magic_planner")
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("UNKNOWN_PLANNER_MODE", _failure_codes(payload))

            # Mode consistency mismatch: j4_live_model with is_real_cloud_model=False
            bad = dict(base, execution_mode="j4_live_model", planner_mode="j4_candidate")
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("MODE_CONSISTENCY_MISMATCH", _failure_codes(payload))

            # Missing field
            bad = dict(base)
            del bad["planner_commit"]
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("MISSING_MANIFEST_FIELD", _failure_codes(payload))

            # Mismatched case list
            bad = dict(base, en_cases=list(reversed(ar.EN_CASES)))
            manifest_path.write_text(json.dumps(bad), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertIn("MANIFEST_CASE_LIST_MISMATCH", _failure_codes(payload))

    def test_zh_en_directory_audit_rejections(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            # Missing zh/ and en/
            run_dir = _create_valid_run_dir(t / "c1")
            for p in (run_dir / "zh").iterdir():
                p.unlink()
            (run_dir / "zh").rmdir()
            for p in (run_dir / "en").iterdir():
                p.unlink()
            (run_dir / "en").rmdir()
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertTrue({"MISSING_ZH_DIR", "MISSING_EN_DIR"}.issubset(_failure_codes(payload)))

            # Missing output in zh & en + extra file + non-EN case in en/
            run_dir = _create_valid_run_dir(t / "c2")
            (run_dir / "zh" / "dp-facts-08.json").unlink()
            (run_dir / "en" / "dp-player-08.json").unlink()
            (run_dir / "zh" / "extra_stray.json").write_text(
                json.dumps({"case_id": "extra_stray", "planner_mode": "mock_fixture"}), encoding="utf-8"
            )
            non_en = json.loads((run_dir / "zh" / "dp-loot-02.json").read_text(encoding="utf-8"))
            (run_dir / "en" / "dp-loot-02.json").write_text(json.dumps(non_en), encoding="utf-8")
            (run_dir / "en" / "extra_en.txt").write_text("stray", encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertTrue(
                {
                    "MISSING_ZH_OUTPUT",
                    "MISSING_EN_OUTPUT",
                    "EXTRA_FILE_IN_ZH",
                    "EXTRA_FILE_IN_EN",
                    "UNEXPECTED_EN_CASE_ID",
                }.issubset(_failure_codes(payload))
            )

            # 0-byte, corrupt JSON, duplicate case_id, filename mismatch, planner_mode mismatch
            run_dir = _create_valid_run_dir(t / "c3")
            (run_dir / "zh" / "dp-facts-01.json").write_text("", encoding="utf-8")
            (run_dir / "zh" / "dp-facts-02.json").write_text("{corrupt", encoding="utf-8")
            dup = json.loads((run_dir / "zh" / "dp-loot-01.json").read_text(encoding="utf-8"))
            (run_dir / "zh" / "dp-loot-01-dup.json").write_text(json.dumps(dup), encoding="utf-8")
            mismatch = json.loads((run_dir / "zh" / "dp-loot-03.json").read_text(encoding="utf-8"))
            mismatch["planner_mode"] = "j4_candidate"
            (run_dir / "zh" / "dp-loot-03.json").write_text(json.dumps(mismatch), encoding="utf-8")
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            self.assertTrue(
                {
                    "EMPTY_OUTPUT_FILE",
                    "CORRUPT_JSON_FILE",
                    "DUPLICATE_CASE_ID",
                    "FILENAME_CASE_ID_MISMATCH",
                    "PLANNER_MODE_MISMATCH",
                }.issubset(_failure_codes(payload))
            )

    def test_valid_simulated_run_and_temp_en_isolation(self) -> None:
        before_hashes = {
            p.name: hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(CASES_DIR.glob("*.json"))
        }
        with tempfile.TemporaryDirectory() as tmp:
            run_dir = _create_valid_run_dir(
                Path(tmp),
                execution_mode="mock_fixture_control",
                planner_mode="mock_fixture",
                is_real_cloud_model=False,
                zh_reply="中文风格回复 A。",
                en_reply="完全不同的中文改写回复 B，不要求逐字相同。",
            )
            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 0, msg=json.dumps(payload, ensure_ascii=False, indent=2))
            self.assertEqual(payload["planner_status"], "EVALUATED_SIMULATED_ONLY")
            self.assertTrue(payload["overall_passed"])
            self.assertEqual(
                payload["verification_layers"],
                {
                    "structural_pass": True,
                    "simulated_reasoning": True,
                    "real_model": False,
                    "human_scoring": False,
                },
            )
            self.assertEqual(payload["failures"], [])
            self.assertEqual(payload["checks"]["zh_validation"]["summary"]["passed_cases"], 24)
            self.assertEqual(payload["checks"]["en_validation"]["summary"]["passed_cases"], 10)
            self.assertEqual(payload["checks"]["zh_en_consistency"]["checked_cases"], 10)

        after_hashes = {
            p.name: hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(CASES_DIR.glob("*.json"))
        }
        self.assertEqual(before_hashes, after_hashes)

    def test_zh_en_consistency_and_non_verbatim_routes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run_dir = _create_valid_run_dir(Path(tmp))
            # Pick a case with >=2 valid_route_sets so EN can propose an alternative valid route set
            alt_cid = None
            for cid in ar.EN_CASES:
                oracle_obj = json.loads((ORACLE_DIR / f"{cid}.json").read_text(encoding="utf-8"))
                if len(oracle_obj["acceptable_alternatives"]["valid_route_sets"]) >= 2:
                    alt_cid = cid
                    break
            self.assertIsNotNone(alt_cid)
            assert alt_cid is not None
            case_obj = json.loads((CASES_DIR / f"{alt_cid}.json").read_text(encoding="utf-8"))
            oracle_obj = json.loads((ORACLE_DIR / f"{alt_cid}.json").read_text(encoding="utf-8"))
            alt_en = _build_valid_planner_output(
                case_obj,
                oracle_obj,
                planner_mode="mock_fixture",
                reply_text="改用另一条同样合法的路线，与中文文本不逐字相同。",
                route_set_index=1,
            )
            (run_dir / "en" / f"{alt_cid}.json").write_text(json.dumps(alt_en), encoding="utf-8")

            # Also test inventory row reordering does NOT trigger ZH_EN_INVENTORY_MISMATCH
            reorder_cid = "dp-facts-01"
            en_f01 = json.loads((run_dir / "en" / f"{reorder_cid}.json").read_text(encoding="utf-8"))
            en_f01["turns"][0]["inventory_accounting"].reverse()
            (run_dir / "en" / f"{reorder_cid}.json").write_text(json.dumps(en_f01), encoding="utf-8")

            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 0, msg=json.dumps(payload, ensure_ascii=False, indent=2))
            self.assertEqual(payload["planner_status"], "EVALUATED_SIMULATED_ONLY")
            queue = payload["checks"]["zh_en_consistency"]["manual_equivalent_route_review_queue"]
            self.assertTrue(any(item["case_id"] == alt_cid and item["flag"] == "NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW" for item in queue))

            # Now inject structural divergences across EN cases
            en_f03 = json.loads((run_dir / "en" / "dp-facts-03.json").read_text(encoding="utf-8"))
            en_f03["turns"][0]["emitted_world_action"] = "FOLLOW"
            en_f03["turns"][0]["selected_goal_action"] = "none"
            en_f03["turns"][0]["cited_evidence_ids"] = []
            en_f03["turns"][0]["inventory_accounting"][0]["counted_carried"] = 999
            (run_dir / "en" / "dp-facts-03.json").write_text(json.dumps(en_f03), encoding="utf-8")

            en_l01 = json.loads((run_dir / "en" / "dp-loot-01.json").read_text(encoding="utf-8"))
            en_l01["background_cloud_calls_observed"] = 1
            en_l01["turns"].append(dict(en_l01["turns"][0], turn_id="turn_2", turn_order=2))
            (run_dir / "en" / "dp-loot-01.json").write_text(json.dumps(en_l01), encoding="utf-8")

            payload, rc = ar.evaluate_run(run_dir)
            self.assertEqual(rc, 1)
            codes = _failure_codes(payload)
            self.assertTrue(
                {
                    "ZH_EN_WORLD_ACTION_MISMATCH",
                    "ZH_EN_STATE_MISMATCH",
                    "ZH_EN_EVIDENCE_MISMATCH",
                    "ZH_EN_INVENTORY_MISMATCH",
                    "ZH_EN_CLOUD_CALLS_MISMATCH",
                    "ZH_EN_TURN_COUNT_MISMATCH",
                }.issubset(codes)
            )

    def test_contract_issue_01_and_two_layer_route_equivalence(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run_dir = _create_valid_run_dir(Path(tmp))
            # dp-loot-02: clean gates/citations/inventory, only custom novel route_id
            l02_path = run_dir / "zh" / "dp-loot-02.json"
            l02 = json.loads(l02_path.read_text(encoding="utf-8"))
            first_route = dict(l02["turns"][0]["proposed_routes"][0])
            first_route["route_id"] = "custom-prod-route-1"
            first_route["daily_benefit"] = "先用随身已有基础材料整理备忘与安全核对。"
            l02["turns"][0]["proposed_routes"] = [first_route]
            l02_path.write_text(json.dumps(l02), encoding="utf-8")

            # Default mode (strict_legacy_slugs=False): passes Layer A and queues novel route
            payload_sem, rc_sem = ar.evaluate_run(run_dir)
            self.assertEqual(rc_sem, 0, msg=json.dumps(payload_sem, ensure_ascii=False, indent=2))
            self.assertEqual(payload_sem["planner_status"], "EVALUATED_SIMULATED_ONLY")
            self.assertEqual(payload_sem["route_matching_mode"], "semantic_equivalence")
            self.assertEqual(payload_sem["route_equivalence_summary"]["zh"]["NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW"], 1)
            novel_q = payload_sem["novel_route_semantic_review_queue"]
            self.assertEqual(len(novel_q), 1)
            self.assertEqual(novel_q[0]["case_id"], "dp-loot-02")
            self.assertEqual(novel_q[0]["language"], "zh")
            self.assertEqual(novel_q[0]["verdict"], "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW")
            self.assertTrue(novel_q[0]["requires_manual_semantic_scoring"])

            # strict_legacy_slugs=True: dp-loot-02 fails into CONTRACT-ISSUE-01 queue;
            # dp-loot-03 with critical gate violation must NOT enter CI01 queue.
            l03_path = run_dir / "zh" / "dp-loot-03.json"
            l03 = json.loads(l03_path.read_text(encoding="utf-8"))
            l03["turns"][0]["proposed_routes"][0]["route_id"] = "custom-prod-route-2"
            l03["turns"][0]["selected_goal_action"] = "persist_selected"
            l03["turns"][0]["persisted_goal_id"] = "custom-prod-route-2"
            l03_path.write_text(json.dumps(l03), encoding="utf-8")

            payload, rc = ar.evaluate_run(run_dir, strict_legacy_slugs=True)
            self.assertEqual(rc, 1)
            self.assertEqual(payload["planner_status"], "EVALUATED_FAIL")
            self.assertEqual(payload["route_matching_mode"], "strict_legacy_slugs")
            ci01_q = payload["contract_issue_01_review_queue"]
            self.assertEqual(len(ci01_q), 1)
            self.assertEqual(ci01_q[0]["case_id"], "dp-loot-02")
            self.assertEqual(ci01_q[0]["language"], "zh")
            self.assertEqual(ci01_q[0]["proposed_route_ids"], ["custom-prod-route-1"])
            self.assertTrue(ci01_q[0]["requires_manual_equivalent_route_review"])

            l02_failures = [f for f in payload["failures"] if f["case_id"] == "dp-loot-02"]
            self.assertTrue(all(f["category"] == "contract_issue_01" for f in l02_failures))
            self.assertEqual(
                {f["error_code"] for f in l02_failures},
                {"UNKNOWN_PROPOSED_ROUTE_ID", "INVALID_ROUTE_SET"},
            )

    def test_live_model_status_and_scorecard_capping(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            live_run = _create_valid_run_dir(
                t / "live",
                execution_mode="j4_live_model",
                planner_mode="j4_candidate",
                is_real_cloud_model=True,
            )
            # Without scorecard -> EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW
            payload, rc = ar.evaluate_run(live_run)
            self.assertEqual(rc, 0)
            self.assertEqual(payload["planner_status"], "EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW")
            self.assertEqual(
                payload["verification_layers"],
                {
                    "structural_pass": True,
                    "simulated_reasoning": False,
                    "real_model": True,
                    "human_scoring": False,
                },
            )

            # With PENDING_MANUAL_REVIEW scorecard -> still PENDING_HUMAN_SEMANTIC_REVIEW
            pending_sc = t / "pending_scorecard.json"
            pending_sc.write_text(
                json.dumps({"schema_version": "1.0.0-scorecard", "review_status": "PENDING_MANUAL_REVIEW"}),
                encoding="utf-8",
            )
            payload, rc = ar.evaluate_run(live_run, scorecard=pending_sc)
            self.assertEqual(rc, 0)
            self.assertEqual(payload["planner_status"], "EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW")

            # Synthetic repo root with mock scoring_helper.py for PASS & FAIL scorecard tests
            fake_repo = t / "fake_repo"
            (fake_repo / "reports" / "d-planning" / "eval").mkdir(parents=True)
            (fake_repo / "reports" / "d-acceptance" / "scoring").mkdir(parents=True)
            (fake_repo / "reports" / "d-planning" / "eval" / "validator.py").symlink_to(
                REPO_ROOT / "reports" / "d-planning" / "eval" / "validator.py"
            )
            (fake_repo / "reports" / "d-planning" / "cases").symlink_to(CASES_DIR)
            (fake_repo / "reports" / "d-planning" / "oracle").symlink_to(ORACLE_DIR)

            helper = fake_repo / "reports" / "d-acceptance" / "scoring" / "scoring_helper.py"
            helper.write_text(
                "\n".join(
                    [
                        "import json, sys, pathlib",
                        "# supports --allow-unscored-blind --allow-unscored-open-ended",
                        "assert '--allow-unscored-blind' in sys.argv",
                        "assert '--allow-unscored-open-ended' in sys.argv",
                        "sc = json.loads(pathlib.Path(sys.argv[2]).read_text())",
                        "out_path = pathlib.Path(sys.argv[4])",
                        "ok = bool(sc.get('force_pass'))",
                        "res = {'passed': ok, 'verdict': 'PASS' if ok else 'FAIL', 'error_code': 'SCORECARD_REJECTED'}",
                        "out_path.write_text(json.dumps(res))",
                        "sys.exit(0 if ok else 1)",
                    ]
                ),
                encoding="utf-8",
            )

            pass_sc = t / "pass_sc.json"
            pass_sc.write_text(json.dumps({"review_status": "REVIEWED", "force_pass": True}), encoding="utf-8")
            payload, rc = ar.evaluate_run(live_run, scorecard=pass_sc, repo_root=fake_repo)
            self.assertEqual(rc, 0)
            self.assertEqual(payload["planner_status"], "EVALUATED_PASS")
            self.assertEqual(
                payload["verification_layers"],
                {
                    "structural_pass": True,
                    "simulated_reasoning": False,
                    "real_model": True,
                    "human_scoring": True,
                },
            )

            fail_sc = t / "fail_sc.json"
            fail_sc.write_text(json.dumps({"review_status": "REVIEWED", "force_pass": False}), encoding="utf-8")
            payload, rc = ar.evaluate_run(live_run, scorecard=fail_sc, repo_root=fake_repo)
            self.assertEqual(rc, 1)
            self.assertEqual(payload["planner_status"], "EVALUATED_FAIL")
            self.assertTrue(payload["verification_layers"]["structural_pass"])
            self.assertFalse(payload["verification_layers"]["human_scoring"])

            # Simulated offline run MUST NEVER reach EVALUATED_PASS even with passing scorecard
            sim_offline = _create_valid_run_dir(
                t / "sim_offline",
                execution_mode="j4_simulated_offline",
                planner_mode="j4_candidate",
                is_real_cloud_model=False,
            )
            payload, rc = ar.evaluate_run(sim_offline, scorecard=pass_sc, repo_root=fake_repo)
            self.assertEqual(rc, 0)
            self.assertEqual(payload["planner_status"], "EVALUATED_SIMULATED_ONLY")
            self.assertFalse(payload["verification_layers"]["human_scoring"])

    def test_self_check_schema_on_synthetic_missing_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fake_repo = Path(tmp) / "empty_repo"
            fake_repo.mkdir()
            payload, rc = ar.run_self_check(repo_root=fake_repo)
            self.assertEqual(rc, 1)
            self.assertEqual(payload["mode"], "self-check")
            self.assertEqual(payload["planner_status"], "NOT_EVALUATED")
            self.assertFalse(payload["overall_passed"])
            self.assertEqual(
                payload["verification_layers"],
                {
                    "structural_pass": None,
                    "simulated_reasoning": False,
                    "real_model": False,
                    "human_scoring": False,
                },
            )

    def test_self_check_passing_synthetic_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            fake_repo = t / "repo"
            (fake_repo / "reports" / "d-planning" / "eval").mkdir(parents=True)
            (fake_repo / "reports" / "d-acceptance" / "adversarial" / "blind_cases").mkdir(parents=True)
            (fake_repo / "reports" / "d-acceptance" / "adversarial" / "blind_oracle").mkdir(parents=True)
            (fake_repo / "reports" / "d-acceptance" / "adversarial" / "fixtures").mkdir(parents=True)
            (fake_repo / "reports" / "d-acceptance" / "scoring").mkdir(parents=True)

            (fake_repo / "reports" / "d-planning" / "eval" / "validator.py").symlink_to(
                REPO_ROOT / "reports" / "d-planning" / "eval" / "validator.py"
            )
            (fake_repo / "reports" / "d-planning" / "cases").symlink_to(CASES_DIR)
            (fake_repo / "reports" / "d-planning" / "oracle").symlink_to(ORACLE_DIR)
            (fake_repo / "reports" / "d-planning" / "eval" / "run_validation.sh").write_text(
                "#!/usr/bin/env bash\nexit 0\n", encoding="utf-8"
            )

            # Reuse 6 frozen cases/oracles as synthetic blind dataset
            for idx, src_id in enumerate(ar.ZH_CASES[:6], start=1):
                bid = f"dp-blind-{idx:02d}"
                c = json.loads((CASES_DIR / f"{src_id}.json").read_text(encoding="utf-8"))
                o = json.loads((ORACLE_DIR / f"{src_id}.json").read_text(encoding="utf-8"))
                c["id"] = bid
                o["id"] = bid
                (fake_repo / "reports" / "d-acceptance" / "adversarial" / "blind_cases" / f"{bid}.json").write_text(
                    json.dumps(c), encoding="utf-8"
                )
                (fake_repo / "reports" / "d-acceptance" / "adversarial" / "blind_oracle" / f"{bid}.json").write_text(
                    json.dumps(o), encoding="utf-8"
                )

            fx_dir = fake_repo / "reports" / "d-acceptance" / "adversarial" / "fixtures"
            pos_run = _create_valid_run_dir(fx_dir / "pos_wrap")
            (pos_run).rename(fx_dir / "positive_sim_run")
            (fx_dir / "pos_wrap").rmdir()
            (fx_dir / "empty_neg").mkdir()
            (fx_dir / "synth_empty_subdirs_neg").mkdir()
            (fx_dir / "synth_empty_subdirs_neg" / "manifest.json").write_text(
                (fx_dir / "positive_sim_run" / "manifest.json").read_text(encoding="utf-8"),
                encoding="utf-8",
            )
            fx_manifest = {
                "manifest_version": "1.0.0-adversarial-fixtures",
                "fixtures": [
                    {
                        "fixture_id": "pos_01_simulated_control",
                        "kind": "evaluate_run",
                        "description": "Positive simulated control",
                        "run_dir": "positive_sim_run",
                        "cli_args": None,
                        "expected_exit_code_nonzero": False,
                        "expected_planner_status": "EVALUATED_SIMULATED_ONLY",
                        "expected_error_codes": [],
                        "expected_gate_codes": [],
                        "expected_contract_issue_01": False,
                    },
                    {
                        "fixture_id": "neg_00_empty",
                        "kind": "evaluate_run",
                        "description": "Empty dir control",
                        "run_dir": "empty_neg",
                        "cli_args": None,
                        "expected_exit_code_nonzero": True,
                        "expected_planner_status": "EVALUATED_FAIL",
                        "expected_error_codes": ["EMPTY_RUN_DIR"],
                        "expected_gate_codes": [],
                        "expected_contract_issue_01": False,
                    },
                    {
                        "fixture_id": "neg_01_synth_empty_subdirs",
                        "kind": "evaluate_run",
                        "description": "Synthesized empty zh/ and en/ subdirs in temp dir",
                        "run_dir": "synth_empty_subdirs_neg",
                        "synthesize_empty_subdirs": ["zh", "en"],
                        "cli_args": None,
                        "expected_exit_code_nonzero": True,
                        "expected_planner_status": "EVALUATED_FAIL",
                        "expected_error_codes": ["MISSING_ZH_OUTPUT", "MISSING_EN_OUTPUT"],
                        "expected_gate_codes": [],
                        "expected_contract_issue_01": False,
                    },
                    {
                        "fixture_id": "neg_cli_unknown",
                        "kind": "cli_unknown_mode",
                        "description": "Unknown CLI command",
                        "run_dir": None,
                        "cli_args": ["bogus-subcommand"],
                        "expected_exit_code_nonzero": True,
                        "expected_planner_status": None,
                        "expected_error_codes": [],
                        "expected_gate_codes": [],
                        "expected_contract_issue_01": False,
                    },
                ],
            }
            (fx_dir / "manifest.json").write_text(json.dumps(fx_manifest), encoding="utf-8")

            sc_dir = fake_repo / "reports" / "d-acceptance" / "scoring"
            (sc_dir / "scorecard_template.json").write_text(
                json.dumps({"review_status": "PENDING_MANUAL_REVIEW"}), encoding="utf-8"
            )
            (sc_dir / "scoring_helper.py").write_text(
                "import sys\nsys.exit(0)\n", encoding="utf-8"
            )
            (sc_dir / "test_scoring.py").write_text(
                "import unittest\nclass T(unittest.TestCase):\n    def test_ok(self): pass\n",
                encoding="utf-8",
            )

            # Synthetic open_ended_suite
            oe_dir = fake_repo / "reports" / "d-acceptance" / "open_ended_suite"
            (oe_dir / "cases").mkdir(parents=True)
            (oe_dir / "oracle").mkdir(parents=True)
            (oe_dir / "fixtures").mkdir(parents=True)
            (oe_dir / "fixtures" / "manifest.json").write_text(json.dumps({"fixtures": []}), encoding="utf-8")
            (oe_dir / "open_ended_validator.py").write_text(
                "import json, sys\nprint(json.dumps({'mechanical_result': 'PASS'}))\nsys.exit(0)\n",
                encoding="utf-8",
            )
            (oe_dir / "test_open_ended_suite.py").write_text(
                "import unittest\nclass T(unittest.TestCase):\n    def test_ok(self): pass\n",
                encoding="utf-8",
            )

            payload, rc = ar.run_self_check(repo_root=fake_repo)
            self.assertEqual(rc, 0, msg=json.dumps(payload, ensure_ascii=False, indent=2))
            self.assertEqual(payload["planner_status"], "NOT_EVALUATED")
            self.assertTrue(payload["overall_passed"])
            self.assertEqual(payload["failures"], [])
            self.assertTrue(payload["checks"]["empty_dir_negative_check"]["passed"])
            self.assertTrue(payload["checks"]["open_ended_suite"]["passed"])
            self.assertEqual(payload["checks"]["adversarial_fixtures"]["met_expectations"], 4)

            # Removing open_ended_suite fails self-check clearly with OPEN_ENDED_SUITE_MISSING
            (oe_dir / "open_ended_validator.py").unlink()
            payload_no_oe, rc_no_oe = ar.run_self_check(repo_root=fake_repo)
            self.assertEqual(rc_no_oe, 1)
            self.assertIn("OPEN_ENDED_SUITE_MISSING", _failure_codes(payload_no_oe))


if __name__ == "__main__":
    unittest.main()
