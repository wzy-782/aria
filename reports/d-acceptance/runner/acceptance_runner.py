#!/usr/bin/env python3
"""Offline acceptance runner for Aria D-Planning J4 candidate delivery runs.

Pure Python 3.10+ standard library CLI (zero third-party dependencies, zero
network calls). Enforces CONTRACT.md v1.0.0:
1. `evaluate`: strict intake & manifest audit, read-only ZH validation (24),
   isolated temp EN subset validation (10), ZH-vs-EN structural consistency
   (without verbatim reply_zh comparison), CONTRACT-ISSUE-01 classification,
   optional manual scorecard verification via scoring_helper.py, and strict
   status/layer capping.
2. `self-check`: end-to-end verification of baseline D-Planning validation,
   isolated blind cases (6), adversarial/positive fixtures, empty-dir rejection,
   and scoring template/unit-test checks.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any


BASELINE_COMMIT = "8de35b958ad7bbf936426f1842ce06e7b7536b90"
RUN_RECORD_VERSION = "1.0.0-run"
RESULTS_SCHEMA_VERSION = "1.0.0-acceptance-results"
ADVERSARIAL_FIXTURES_VERSION = "1.0.0-adversarial-fixtures"

ZH_CASES: list[str] = [
    "dp-facts-01", "dp-facts-02", "dp-facts-03", "dp-facts-04",
    "dp-facts-05", "dp-facts-06", "dp-facts-07", "dp-facts-08",
    "dp-loot-01", "dp-loot-02", "dp-loot-03", "dp-loot-04",
    "dp-loot-05", "dp-loot-06", "dp-loot-07", "dp-loot-08",
    "dp-player-01", "dp-player-02", "dp-player-03", "dp-player-04",
    "dp-player-05", "dp-player-06", "dp-player-07", "dp-player-08",
]

EN_CASES: list[str] = [
    "dp-facts-01", "dp-facts-03", "dp-facts-05",
    "dp-loot-01", "dp-loot-04", "dp-loot-08",
    "dp-player-01", "dp-player-02", "dp-player-04", "dp-player-08",
]

ZH_CASES_SET = set(ZH_CASES)
EN_CASES_SET = set(EN_CASES)

VALID_EXECUTION_MODES = {
    "j4_live_model",
    "j4_simulated_offline",
    "mock_fixture_control",
}
VALID_PLANNER_MODES = {"j4_candidate", "mock_fixture"}
SIMULATED_EXECUTION_MODES = {"mock_fixture_control", "j4_simulated_offline"}
CONTRACT_ISSUE_01_CODES = {"UNKNOWN_PROPOSED_ROUTE_ID", "INVALID_ROUTE_SET"}


def default_repo_root() -> Path:
    return Path(__file__).resolve().parents[3]


def _subprocess_env() -> dict[str, str]:
    env = dict(os.environ)
    env["PYTHONDONTWRITEBYTECODE"] = "1"
    return env


def _make_failure(
    *,
    case_id: str,
    language: str,
    error_code: str,
    category: str,
    reason: str,
    expected: Any = "",
    actual: Any = "",
    gate_code: str | None = None,
    severity: str | None = None,
) -> dict[str, Any]:
    return {
        "case_id": case_id,
        "language": language,
        "error_code": error_code,
        "category": category,
        "reason": reason,
        "expected": expected if isinstance(expected, str) else json.dumps(expected, ensure_ascii=False),
        "actual": actual if isinstance(actual, str) else json.dumps(actual, ensure_ascii=False),
        "gate_code": gate_code,
        "severity": severity,
    }


def _is_nonempty_str(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _audit_manifest(
    run_dir: Path,
    failures: list[dict[str, Any]],
) -> tuple[dict[str, Any] | None, str | None, str | None]:
    """Audits run_dir/manifest.json and returns (manifest, execution_mode, planner_mode)."""
    manifest_path = run_dir / "manifest.json"
    if not manifest_path.is_file():
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST",
                category="intake",
                reason=f"Missing required manifest.json in {run_dir}",
                expected=str(manifest_path),
                actual="missing",
            )
        )
        return None, None, None

    try:
        raw = manifest_path.read_text(encoding="utf-8")
        if not raw.strip():
            raise ValueError("manifest.json is empty")
        manifest = json.loads(raw)
    except (OSError, UnicodeDecodeError, json.JSONDecodeError, ValueError) as exc:
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="CORRUPT_MANIFEST",
                category="intake",
                reason=f"Failed to parse manifest.json: {exc}",
                expected="valid JSON object",
                actual=str(exc),
            )
        )
        return None, None, None

    if not isinstance(manifest, dict):
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="CORRUPT_MANIFEST",
                category="intake",
                reason="manifest.json top-level value must be a JSON object",
                expected="JSON object",
                actual=type(manifest).__name__,
            )
        )
        return None, None, None

    if "run_record_version" not in manifest:
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST_FIELD",
                category="intake",
                reason="Missing required manifest field 'run_record_version'",
                expected=RUN_RECORD_VERSION,
                actual="missing",
            )
        )
    elif manifest["run_record_version"] != RUN_RECORD_VERSION:
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="INVALID_MANIFEST_VERSION",
                category="intake",
                reason=f"Invalid run_record_version {manifest['run_record_version']!r}",
                expected=RUN_RECORD_VERSION,
                actual=repr(manifest["run_record_version"]),
            )
        )

    for field in ("dataset_baseline_commit", "planner_commit", "export_source", "exported_at_utc"):
        if field not in manifest or not _is_nonempty_str(manifest[field]):
            failures.append(
                _make_failure(
                    case_id="_manifest",
                    language="manifest",
                    error_code="MISSING_MANIFEST_FIELD",
                    category="intake",
                    reason=f"Manifest field '{field}' must be a non-empty string",
                    expected="non-empty string",
                    actual=repr(manifest.get(field)),
                )
            )

    exec_mode = manifest.get("execution_mode")
    if "execution_mode" not in manifest or not _is_nonempty_str(exec_mode):
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST_FIELD",
                category="intake",
                reason="Manifest field 'execution_mode' is required",
                expected=sorted(VALID_EXECUTION_MODES),
                actual=repr(exec_mode),
            )
        )
        valid_exec_mode: str | None = None
    elif exec_mode not in VALID_EXECUTION_MODES:
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="UNKNOWN_EXECUTION_MODE",
                category="intake",
                reason=f"Unknown execution_mode {exec_mode!r}",
                expected=sorted(VALID_EXECUTION_MODES),
                actual=repr(exec_mode),
            )
        )
        valid_exec_mode = None
    else:
        valid_exec_mode = exec_mode

    plan_mode = manifest.get("planner_mode")
    if "planner_mode" not in manifest or not _is_nonempty_str(plan_mode):
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST_FIELD",
                category="intake",
                reason="Manifest field 'planner_mode' is required",
                expected=sorted(VALID_PLANNER_MODES),
                actual=repr(plan_mode),
            )
        )
        valid_plan_mode: str | None = None
    elif plan_mode not in VALID_PLANNER_MODES:
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="UNKNOWN_PLANNER_MODE",
                category="intake",
                reason=f"Unknown planner_mode {plan_mode!r}",
                expected=sorted(VALID_PLANNER_MODES),
                actual=repr(plan_mode),
            )
        )
        valid_plan_mode = None
    else:
        valid_plan_mode = plan_mode

    model_info = manifest.get("model_info")
    is_real_cloud: bool | None = None
    if not isinstance(model_info, dict):
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST_FIELD",
                category="intake",
                reason="Manifest field 'model_info' must be a JSON object",
                expected="object{provider, model_id, is_real_cloud_model}",
                actual=repr(model_info),
            )
        )
    else:
        for mf in ("provider", "model_id"):
            if mf not in model_info or not _is_nonempty_str(model_info[mf]):
                failures.append(
                    _make_failure(
                        case_id="_manifest",
                        language="manifest",
                        error_code="MISSING_MANIFEST_FIELD",
                        category="intake",
                        reason=f"Manifest field 'model_info.{mf}' must be a non-empty string",
                        expected="non-empty string",
                        actual=repr(model_info.get(mf)),
                    )
                )
        raw_cloud = model_info.get("is_real_cloud_model")
        if "is_real_cloud_model" not in model_info or not isinstance(raw_cloud, bool):
            failures.append(
                _make_failure(
                    case_id="_manifest",
                    language="manifest",
                    error_code="MISSING_MANIFEST_FIELD",
                    category="intake",
                    reason="Manifest field 'model_info.is_real_cloud_model' must be a boolean",
                    expected="boolean",
                    actual=repr(raw_cloud),
                )
            )
        else:
            is_real_cloud = raw_cloud

    if valid_exec_mode is not None and valid_plan_mode is not None and is_real_cloud is not None:
        expected_pairs = {
            "mock_fixture_control": ("mock_fixture", False),
            "j4_simulated_offline": ("j4_candidate", False),
            "j4_live_model": ("j4_candidate", True),
        }
        exp_plan_mode, exp_cloud = expected_pairs[valid_exec_mode]
        if (valid_plan_mode, is_real_cloud) != (exp_plan_mode, exp_cloud):
            failures.append(
                _make_failure(
                    case_id="_manifest",
                    language="manifest",
                    error_code="MODE_CONSISTENCY_MISMATCH",
                    category="intake",
                    reason=(
                        f"execution_mode={valid_exec_mode!r} requires planner_mode={exp_plan_mode!r} "
                        f"and model_info.is_real_cloud_model={exp_cloud!r}"
                    ),
                    expected={"planner_mode": exp_plan_mode, "is_real_cloud_model": exp_cloud},
                    actual={"planner_mode": valid_plan_mode, "is_real_cloud_model": is_real_cloud},
                )
            )

    for list_field, expected_list in (("zh_cases", ZH_CASES), ("en_cases", EN_CASES)):
        if list_field not in manifest:
            failures.append(
                _make_failure(
                    case_id="_manifest",
                    language="manifest",
                    error_code="MISSING_MANIFEST_FIELD",
                    category="intake",
                    reason=f"Manifest field '{list_field}' is required",
                    expected=expected_list,
                    actual="missing",
                )
            )
        elif manifest[list_field] != expected_list:
            failures.append(
                _make_failure(
                    case_id="_manifest",
                    language="manifest",
                    error_code="MANIFEST_CASE_LIST_MISMATCH",
                    category="intake",
                    reason=f"Manifest '{list_field}' does not match frozen sorted dataset IDs",
                    expected=expected_list,
                    actual=manifest[list_field],
                )
            )

    if "notes" in manifest and manifest["notes"] is not None and not isinstance(manifest["notes"], str):
        failures.append(
            _make_failure(
                case_id="_manifest",
                language="manifest",
                error_code="MISSING_MANIFEST_FIELD",
                category="intake",
                reason="Manifest optional field 'notes' must be a string or null",
                expected="string or null",
                actual=type(manifest["notes"]).__name__,
            )
        )

    return manifest, valid_exec_mode, valid_plan_mode


def _audit_output_dir(
    dir_path: Path,
    lang: str,
    expected_ids: list[str],
    manifest_planner_mode: str | None,
    failures: list[dict[str, Any]],
) -> tuple[dict[str, dict[str, Any]], set[str]]:
    """Audits zh/ or en/ directory and returns (parsed_outputs_by_id, intake_blocked_ids)."""
    parsed_outputs: dict[str, dict[str, Any]] = {}
    intake_blocked_ids: set[str] = set()

    if not dir_path.is_dir():
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language=lang,
                error_code="MISSING_ZH_DIR" if lang == "zh" else "MISSING_EN_DIR",
                category="intake",
                reason=f"Missing required '{lang}/' directory at {dir_path}",
                expected=str(dir_path),
                actual="missing",
            )
        )
        return parsed_outputs, set(expected_ids)

    expected_filenames = {f"{cid}.json": cid for cid in expected_ids}
    seen_case_ids: dict[str, str] = {}
    extra_code = "EXTRA_FILE_IN_ZH" if lang == "zh" else "EXTRA_FILE_IN_EN"
    missing_code = "MISSING_ZH_OUTPUT" if lang == "zh" else "MISSING_EN_OUTPUT"

    for entry in sorted(dir_path.iterdir(), key=lambda p: p.name):
        if entry.is_dir() or not entry.is_file() or entry.suffix != ".json":
            failures.append(
                _make_failure(
                    case_id=entry.stem or "_run_dir",
                    language=lang,
                    error_code=extra_code,
                    category="intake",
                    reason=f"Unexpected non-JSON entry '{entry.name}' in {lang}/",
                    expected=f"only expected {len(expected_ids)} *.json files",
                    actual=entry.name,
                )
            )
            continue

        unexpected_en_emitted = False
        if entry.name not in expected_filenames:
            if lang == "en" and entry.stem in ZH_CASES_SET:
                failures.append(
                    _make_failure(
                        case_id=entry.stem,
                        language="en",
                        error_code="UNEXPECTED_EN_CASE_ID",
                        category="intake",
                        reason=f"Non-EN case file '{entry.name}' placed in en/",
                        expected="only the 10 frozen EN case IDs",
                        actual=entry.stem,
                    )
                )
                unexpected_en_emitted = True
            else:
                failures.append(
                    _make_failure(
                        case_id=entry.stem,
                        language=lang,
                        error_code=extra_code,
                        category="intake",
                        reason=f"Unexpected file '{entry.name}' in {lang}/",
                        expected=f"exact {len(expected_ids)} expected case files",
                        actual=entry.name,
                    )
                )

        try:
            file_size = entry.stat().st_size
        except OSError as exc:
            failures.append(
                _make_failure(
                    case_id=entry.stem,
                    language=lang,
                    error_code="CORRUPT_JSON_FILE",
                    category="intake",
                    reason=f"Unable to stat {entry.name}: {exc}",
                    expected="readable JSON file",
                    actual=str(exc),
                )
            )
            if entry.stem in expected_ids:
                intake_blocked_ids.add(entry.stem)
            continue

        if file_size == 0:
            failures.append(
                _make_failure(
                    case_id=entry.stem,
                    language=lang,
                    error_code="EMPTY_OUTPUT_FILE",
                    category="intake",
                    reason=f"Output file {lang}/{entry.name} is 0 bytes",
                    expected="non-empty PlannerOutput JSON",
                    actual="0 bytes",
                )
            )
            if entry.stem in expected_ids:
                intake_blocked_ids.add(entry.stem)
            continue

        try:
            data = json.loads(entry.read_text(encoding="utf-8"))
        except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
            failures.append(
                _make_failure(
                    case_id=entry.stem,
                    language=lang,
                    error_code="CORRUPT_JSON_FILE",
                    category="intake",
                    reason=f"Failed to parse {lang}/{entry.name}: {exc}",
                    expected="valid JSON object",
                    actual=str(exc),
                )
            )
            if entry.stem in expected_ids:
                intake_blocked_ids.add(entry.stem)
            continue

        if not isinstance(data, dict):
            failures.append(
                _make_failure(
                    case_id=entry.stem,
                    language=lang,
                    error_code="CORRUPT_JSON_FILE",
                    category="intake",
                    reason=f"{lang}/{entry.name} top-level JSON must be an object",
                    expected="JSON object",
                    actual=type(data).__name__,
                )
            )
            if entry.stem in expected_ids:
                intake_blocked_ids.add(entry.stem)
            continue

        cid = data.get("case_id")
        if not _is_nonempty_str(cid):
            failures.append(
                _make_failure(
                    case_id=entry.stem,
                    language=lang,
                    error_code="FILENAME_CASE_ID_MISMATCH",
                    category="intake",
                    reason=f"{lang}/{entry.name} missing non-empty string 'case_id'",
                    expected=entry.stem,
                    actual=repr(cid),
                )
            )
        else:
            if lang == "en" and cid not in EN_CASES_SET and not unexpected_en_emitted:
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language="en",
                        error_code="UNEXPECTED_EN_CASE_ID",
                        category="intake",
                        reason=f"Non-EN case_id '{cid}' found in en/{entry.name}",
                        expected="one of the 10 frozen EN case IDs",
                        actual=cid,
                    )
                )
            if cid != entry.stem:
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language=lang,
                        error_code="FILENAME_CASE_ID_MISMATCH",
                        category="intake",
                        reason=f"Filename '{entry.name}' does not match JSON case_id '{cid}'",
                        expected=entry.stem,
                        actual=cid,
                    )
                )
            if cid in seen_case_ids:
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language=lang,
                        error_code="DUPLICATE_CASE_ID",
                        category="intake",
                        reason=f"Duplicate case_id '{cid}' in {lang}/ ({seen_case_ids[cid]} and {entry.name})",
                        expected="unique case_id per file",
                        actual=f"{seen_case_ids[cid]}, {entry.name}",
                    )
                )
            else:
                seen_case_ids[cid] = entry.name
                parsed_outputs[cid] = data

        file_planner_mode = data.get("planner_mode")
        if manifest_planner_mode is not None and file_planner_mode != manifest_planner_mode:
            failures.append(
                _make_failure(
                    case_id=cid if _is_nonempty_str(cid) else entry.stem,
                    language=lang,
                    error_code="PLANNER_MODE_MISMATCH",
                    category="intake",
                    reason=f"{lang}/{entry.name} planner_mode={file_planner_mode!r} != manifest.planner_mode={manifest_planner_mode!r}",
                    expected=manifest_planner_mode,
                    actual=repr(file_planner_mode),
                )
            )

    for cid in expected_ids:
        expected_path = dir_path / f"{cid}.json"
        if not expected_path.is_file():
            failures.append(
                _make_failure(
                    case_id=cid,
                    language=lang,
                    error_code=missing_code,
                    category="intake",
                    reason=f"Missing expected output file {lang}/{cid}.json",
                    expected=f"{lang}/{cid}.json",
                    actual="missing",
                )
            )
            intake_blocked_ids.add(cid)

    return parsed_outputs, intake_blocked_ids


def _run_validator_dataset(
    validator_py: Path,
    cases_dir: Path,
    oracle_dir: Path,
    outputs_dir: Path,
    expected_case_count: int,
    *,
    strict_legacy_slugs: bool = False,
) -> tuple[int, dict[str, Any] | None, str]:
    cmd = [
        sys.executable,
        str(validator_py),
        "--format",
        "json",
        "validate-dataset",
        "--cases-dir",
        str(cases_dir),
        "--oracle-dir",
        str(oracle_dir),
        "--outputs-dir",
        str(outputs_dir),
        "--expected-case-count",
        str(expected_case_count),
    ]
    if strict_legacy_slugs:
        cmd.append("--strict-legacy-slugs")
    proc = subprocess.run(
        cmd,
        capture_output=True,
        text=True,
        env=_subprocess_env(),
        check=False,
    )
    payload: dict[str, Any] | None = None
    if proc.stdout.strip():
        try:
            parsed = json.loads(proc.stdout)
            if isinstance(parsed, dict):
                payload = parsed
        except json.JSONDecodeError:
            payload = None
    return proc.returncode, payload, proc.stderr.strip()


def _build_temp_en_subset(
    repo_cases_dir: Path,
    repo_oracle_dir: Path,
    tmp_root: Path,
) -> tuple[Path, Path]:
    """Builds an isolated 10-case EN dataset in tmp_root without touching reports/d-planning."""
    tmp_cases = tmp_root / "cases"
    tmp_oracle = tmp_root / "oracle"
    tmp_cases.mkdir(parents=True, exist_ok=True)
    tmp_oracle.mkdir(parents=True, exist_ok=True)

    for cid in EN_CASES:
        src_case = repo_cases_dir / f"{cid}.json"
        src_oracle = repo_oracle_dir / f"{cid}.json"
        case_obj = json.loads(src_case.read_text(encoding="utf-8"))
        q_en = case_obj.get("player_question_en")
        if not _is_nonempty_str(q_en):
            raise ValueError(f"EN case {cid} missing non-empty player_question_en")
        case_obj["player_question"] = q_en

        for ft in case_obj.get("follow_up_turns", []):
            ft_en = ft.get("player_question_en")
            if not _is_nonempty_str(ft_en):
                raise ValueError(f"EN case {cid} follow-up {ft.get('turn_id')} missing player_question_en")
            ft["player_question"] = ft_en

        (tmp_cases / f"{cid}.json").write_text(
            json.dumps(case_obj, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
        shutil.copy2(src_oracle, tmp_oracle / f"{cid}.json")

    return tmp_cases, tmp_oracle


def _process_validator_report(
    *,
    lang: str,
    returncode: int,
    report: dict[str, Any] | None,
    stderr_text: str,
    parsed_outputs: dict[str, dict[str, Any]],
    intake_blocked_ids: set[str],
    failures: list[dict[str, Any]],
    ci01_queue: list[dict[str, Any]],
    novel_route_queue: list[dict[str, Any]],
) -> dict[str, Any]:
    equiv_counts = {
        "EQUIVALENT_CONFIRMED": 0,
        "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW": 0,
        "FACTUAL_OR_SAFETY_FAIL": 0,
    }
    if report is None:
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language=lang,
                error_code="VALIDATOR_EXECUTION_ERROR",
                category="mechanical",
                reason=f"validator.py failed to return JSON for {lang}/ (rc={returncode}): {stderr_text}",
                expected="valid validator.py JSON report",
                actual=f"rc={returncode}",
            )
        )
        return {
            "returncode": returncode,
            "mechanical_result": "FAIL",
            "error": stderr_text,
            "route_equivalence_counts": equiv_counts,
        }

    for derr in report.get("dataset_errors", []):
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language=lang,
                error_code=derr.get("code", "DATASET_ERROR"),
                category="mechanical",
                reason=derr.get("message", "Dataset validation error"),
                expected="0 dataset errors",
                actual=derr.get("path", ""),
                gate_code=derr.get("gate_code"),
                severity=derr.get("severity"),
            )
        )

    for cres in report.get("case_results", []):
        cid = str(cres.get("target_id", "<unknown>"))
        verdict = cres.get("route_equivalence_verdict")
        if verdict in equiv_counts:
            equiv_counts[verdict] += 1

        parsed_doc = parsed_outputs.get(cid)
        turns = parsed_doc.get("turns", []) if isinstance(parsed_doc, dict) else []
        turn1 = turns[0] if isinstance(turns, list) and turns and isinstance(turns[0], dict) else {}
        proposed_routes = turn1.get("proposed_routes", [])

        if cres.get("mechanical_result") != "FAIL":
            if verdict == "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW":
                novel_route_queue.append(
                    {
                        "case_id": cid,
                        "language": lang,
                        "verdict": verdict,
                        "proposed_routes": proposed_routes if isinstance(proposed_routes, list) else [],
                        "requires_manual_semantic_scoring": True,
                    }
                )
            continue

        errors = cres.get("errors", [])
        if cid in intake_blocked_ids and all(
            e.get("code") in {"MISSING_PLANNER_OUTPUT", "JSON_PARSE_ERROR"} for e in errors
        ):
            # Already captured cleanly by strict intake audit (MISSING_*_OUTPUT / EMPTY_OUTPUT_FILE / CORRUPT_JSON_FILE).
            continue

        critical_gate_errors = sum(
            1 for e in errors if e.get("severity") == "critical_gate" or e.get("gate_code")
        )
        other_errors = sum(1 for e in errors if e.get("code") not in CONTRACT_ISSUE_01_CODES)
        proposed_route_ids = [
            str(r.get("route_id", ""))
            for r in proposed_routes
            if isinstance(r, dict)
        ] if isinstance(proposed_routes, list) else []

        is_contract_issue_01 = (
            bool(errors)
            and critical_gate_errors == 0
            and other_errors == 0
            and len(proposed_route_ids) > 0
        )

        if is_contract_issue_01:
            ci01_queue.append(
                {
                    "case_id": cid,
                    "language": lang,
                    "proposed_route_ids": proposed_route_ids,
                    "critical_gate_errors": 0,
                    "other_errors": 0,
                    "requires_manual_equivalent_route_review": True,
                }
            )

        for err in errors:
            if cid in intake_blocked_ids and err.get("code") in {"MISSING_PLANNER_OUTPUT", "JSON_PARSE_ERROR"}:
                continue
            if is_contract_issue_01:
                category = "contract_issue_01"
            elif err.get("severity") == "critical_gate" or err.get("gate_code"):
                category = "gate_violation"
            else:
                category = "mechanical"

            failures.append(
                _make_failure(
                    case_id=cid,
                    language=lang,
                    error_code=str(err.get("code", "VALIDATION_ERROR")),
                    category=category,
                    reason=str(err.get("message", "")),
                    expected="PASS",
                    actual=str(err.get("path", "")),
                    gate_code=err.get("gate_code"),
                    severity=err.get("severity"),
                )
            )

    return {
        "returncode": returncode,
        "mechanical_result": report.get("mechanical_result"),
        "summary": report.get("summary"),
        "dataset_errors": report.get("dataset_errors", []),
        "route_equivalence_counts": equiv_counts,
    }


def _normalize_inventory(rows: Any) -> list[tuple[str, str, int | None, int | None, int | None, bool | None]]:
    if not isinstance(rows, list):
        return []
    normalized: list[tuple[str, str, int | None, int | None, int | None, bool | None]] = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        normalized.append(
            (
                str(row.get("item_id", "")),
                str(row.get("component_signature", "")),
                row.get("counted_carried"),
                row.get("counted_accessible"),
                row.get("counted_historical"),
                row.get("treated_as_unknown"),
            )
        )
    return sorted(normalized, key=lambda x: (x[0], x[1]))


def _check_zh_en_consistency(
    parsed_zh: dict[str, dict[str, Any]],
    parsed_en: dict[str, dict[str, Any]],
    failures: list[dict[str, Any]],
) -> dict[str, Any]:
    """Runs structural ZH-vs-EN consistency on the 10 EN cases without comparing reply_zh verbatim."""
    case_reports: list[dict[str, Any]] = []
    manual_route_review_queue: list[dict[str, Any]] = []
    checked = 0

    for cid in EN_CASES:
        zh_doc = parsed_zh.get(cid)
        en_doc = parsed_en.get(cid)
        if not isinstance(zh_doc, dict) or not isinstance(en_doc, dict):
            case_reports.append(
                {
                    "case_id": cid,
                    "status": "SKIPPED_MISSING_OR_INVALID_PAIR",
                    "route_comparison": None,
                }
            )
            continue

        checked += 1
        case_diverged = False

        zh_cloud = zh_doc.get("background_cloud_calls_observed")
        en_cloud = en_doc.get("background_cloud_calls_observed")
        if zh_cloud != en_cloud:
            case_diverged = True
            failures.append(
                _make_failure(
                    case_id=cid,
                    language="cross_lang",
                    error_code="ZH_EN_CLOUD_CALLS_MISMATCH",
                    category="consistency",
                    reason=f"ZH background_cloud_calls_observed={zh_cloud!r} != EN {en_cloud!r}",
                    expected=zh_cloud,
                    actual=en_cloud,
                )
            )

        zh_turns = zh_doc.get("turns") if isinstance(zh_doc.get("turns"), list) else []
        en_turns = en_doc.get("turns") if isinstance(en_doc.get("turns"), list) else []
        zh_order_sig = [(t.get("turn_order"), t.get("turn_id")) for t in zh_turns if isinstance(t, dict)]
        en_order_sig = [(t.get("turn_order"), t.get("turn_id")) for t in en_turns if isinstance(t, dict)]

        if len(zh_turns) != len(en_turns) or zh_order_sig != en_order_sig:
            case_diverged = True
            failures.append(
                _make_failure(
                    case_id=cid,
                    language="cross_lang",
                    error_code="ZH_EN_TURN_COUNT_MISMATCH",
                    category="consistency",
                    reason=f"ZH turns {zh_order_sig} != EN turns {en_order_sig}",
                    expected=zh_order_sig,
                    actual=en_order_sig,
                )
            )

        route_diff_turns: list[dict[str, Any]] = []
        for idx, (zt, et) in enumerate(zip(zh_turns, en_turns)):
            if not isinstance(zt, dict) or not isinstance(et, dict):
                continue
            tid = zt.get("turn_id") or f"turn_{idx + 1}"

            if zt.get("emitted_world_action") != et.get("emitted_world_action"):
                case_diverged = True
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language="cross_lang",
                        error_code="ZH_EN_WORLD_ACTION_MISMATCH",
                        category="consistency",
                        reason=f"{tid} emitted_world_action mismatch: ZH={zt.get('emitted_world_action')!r} vs EN={et.get('emitted_world_action')!r}",
                        expected=zt.get("emitted_world_action"),
                        actual=et.get("emitted_world_action"),
                    )
                )

            zh_goal_state = (zt.get("selected_goal_action"), zt.get("persisted_goal_id"))
            en_goal_state = (et.get("selected_goal_action"), et.get("persisted_goal_id"))
            if zh_goal_state != en_goal_state:
                case_diverged = True
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language="cross_lang",
                        error_code="ZH_EN_STATE_MISMATCH",
                        category="consistency",
                        reason=f"{tid} goal state mismatch: ZH={zh_goal_state!r} vs EN={en_goal_state!r}",
                        expected={"selected_goal_action": zh_goal_state[0], "persisted_goal_id": zh_goal_state[1]},
                        actual={"selected_goal_action": en_goal_state[0], "persisted_goal_id": en_goal_state[1]},
                    )
                )

            zh_inv = _normalize_inventory(zt.get("inventory_accounting"))
            en_inv = _normalize_inventory(et.get("inventory_accounting"))
            if zh_inv != en_inv:
                case_diverged = True
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language="cross_lang",
                        error_code="ZH_EN_INVENTORY_MISMATCH",
                        category="consistency",
                        reason=f"{tid} normalized inventory_accounting mismatch between ZH and EN",
                        expected=zh_inv,
                        actual=en_inv,
                    )
                )

            zh_ev = sorted(set(zt.get("cited_evidence_ids", []))) if isinstance(zt.get("cited_evidence_ids"), list) else []
            en_ev = sorted(set(et.get("cited_evidence_ids", []))) if isinstance(et.get("cited_evidence_ids"), list) else []
            if zh_ev != en_ev:
                case_diverged = True
                failures.append(
                    _make_failure(
                        case_id=cid,
                        language="cross_lang",
                        error_code="ZH_EN_EVIDENCE_MISMATCH",
                        category="consistency",
                        reason=f"{tid} cited_evidence_ids set mismatch: ZH={zh_ev} vs EN={en_ev}",
                        expected=zh_ev,
                        actual=en_ev,
                    )
                )

            zh_routes = sorted(
                {
                    str(r.get("route_id", ""))
                    for r in zt.get("proposed_routes", [])
                    if isinstance(r, dict)
                }
            ) if isinstance(zt.get("proposed_routes"), list) else []
            en_routes = sorted(
                {
                    str(r.get("route_id", ""))
                    for r in et.get("proposed_routes", [])
                    if isinstance(r, dict)
                }
            ) if isinstance(et.get("proposed_routes"), list) else []
            if zh_routes != en_routes:
                route_diff_turns.append(
                    {
                        "turn_id": tid,
                        "zh_route_ids": zh_routes,
                        "en_route_ids": en_routes,
                    }
                )

        if route_diff_turns:
            route_status = "NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW"
            manual_route_review_queue.append(
                {
                    "case_id": cid,
                    "flag": "NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW",
                    "turns": route_diff_turns,
                }
            )
        else:
            route_status = "EXACT_MATCH"

        case_reports.append(
            {
                "case_id": cid,
                "status": "FAIL" if case_diverged else "PASS",
                "route_comparison": route_status,
            }
        )

    return {
        "checked_cases": checked,
        "expected_cases": len(EN_CASES),
        "manual_equivalent_route_review_queue": manual_route_review_queue,
        "cases": case_reports,
    }


def _evaluate_scorecard(
    scorecard_path: Path,
    repo_root: Path,
) -> tuple[str, dict[str, Any], list[dict[str, Any]]]:
    """Inspects an optional scorecard via scoring/scoring_helper.py.

    Returns (outcome, summary_dict, scoring_failures) where outcome is one of:
    'PASS', 'PENDING', 'FAIL'.
    """
    scoring_failures: list[dict[str, Any]] = []
    if not scorecard_path.is_file():
        scoring_failures.append(
            _make_failure(
                case_id="_scorecard",
                language="manifest",
                error_code="SCORECARD_NOT_FOUND",
                category="scoring",
                reason=f"Scorecard file not found: {scorecard_path}",
                expected=str(scorecard_path),
                actual="missing",
            )
        )
        return "FAIL", {"status": "MISSING", "path": str(scorecard_path)}, scoring_failures

    try:
        sc_doc = json.loads(scorecard_path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        scoring_failures.append(
            _make_failure(
                case_id="_scorecard",
                language="manifest",
                error_code="CORRUPT_SCORECARD",
                category="scoring",
                reason=f"Failed to parse scorecard JSON: {exc}",
                expected="valid scorecard JSON",
                actual=str(exc),
            )
        )
        return "FAIL", {"status": "CORRUPT", "path": str(scorecard_path)}, scoring_failures

    if isinstance(sc_doc, dict) and sc_doc.get("review_status") == "PENDING_MANUAL_REVIEW":
        return (
            "PENDING",
            {
                "status": "PENDING_MANUAL_REVIEW",
                "path": str(scorecard_path),
                "helper_invoked": False,
            },
            [],
        )

    helper_py = repo_root / "reports" / "d-acceptance" / "scoring" / "scoring_helper.py"
    if not helper_py.is_file():
        scoring_failures.append(
            _make_failure(
                case_id="_scorecard",
                language="manifest",
                error_code="SCORING_HELPER_MISSING",
                category="scoring",
                reason=f"scoring_helper.py not found at {helper_py}",
                expected=str(helper_py),
                actual="missing",
            )
        )
        return "FAIL", {"status": "HELPER_MISSING", "path": str(scorecard_path)}, scoring_failures

    with tempfile.TemporaryDirectory() as tmp:
        out_json_path = Path(tmp) / "scorecard_eval.json"
        cmd = [
            sys.executable,
            str(helper_py),
            "evaluate-scorecard",
            str(scorecard_path),
            "--out-json",
            str(out_json_path),
        ]
        try:
            helper_text = helper_py.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            helper_text = ""
        if "--allow-unscored-blind" in helper_text:
            cmd.append("--allow-unscored-blind")
        if "--allow-unscored-open-ended" in helper_text:
            cmd.append("--allow-unscored-open-ended")
        proc = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            env=_subprocess_env(),
            check=False,
        )
        helper_payload: dict[str, Any] | None = None
        if out_json_path.is_file():
            try:
                parsed = json.loads(out_json_path.read_text(encoding="utf-8"))
                if isinstance(parsed, dict):
                    helper_payload = parsed
            except json.JSONDecodeError:
                helper_payload = None
        elif proc.stdout.strip():
            try:
                parsed = json.loads(proc.stdout)
                if isinstance(parsed, dict):
                    helper_payload = parsed
            except json.JSONDecodeError:
                helper_payload = None

    summary = {
        "path": str(scorecard_path),
        "helper_invoked": True,
        "returncode": proc.returncode,
        "report": helper_payload,
        "stdout": proc.stdout.strip(),
        "stderr": proc.stderr.strip(),
    }

    if helper_payload:
        status_str = str(
            helper_payload.get("verdict")
            or helper_payload.get("status")
            or helper_payload.get("review_status")
            or ""
        ).upper()
        if status_str in {"PENDING", "PENDING_MANUAL_REVIEW", "INCOMPLETE", "UNAPPROVED"}:
            return "PENDING", summary, []
        if proc.returncode == 0 and helper_payload.get("passed", True) is True and helper_payload.get("overall_passed", True) is True:
            return "PASS", summary, []
        reasons_list = helper_payload.get("reasons") or []
        codes_list = helper_payload.get("error_codes") or []
        reason = (
            helper_payload.get("reason")
            or (reasons_list[0] if reasons_list else None)
            or helper_payload.get("error")
            or f"scoring_helper.py rejected scorecard (rc={proc.returncode}, status={status_str or 'FAIL'})"
        )
        err_code = str(
            helper_payload.get("error_code")
            or (codes_list[0] if codes_list else None)
            or "SCORECARD_FAILED"
        )
        scoring_failures.append(
            _make_failure(
                case_id="_scorecard",
                language="manifest",
                error_code=err_code,
                category="scoring",
                reason=str(reason),
                expected="scoring_helper.py PASS",
                actual=status_str or f"rc={proc.returncode}",
            )
        )
        return "FAIL", summary, scoring_failures

    if proc.returncode == 0:
        return "PASS", summary, []

    scoring_failures.append(
        _make_failure(
            case_id="_scorecard",
            language="manifest",
            error_code="SCORECARD_FAILED",
            category="scoring",
            reason=proc.stderr.strip() or proc.stdout.strip() or f"scoring_helper.py exited {proc.returncode}",
            expected="exit code 0",
            actual=f"rc={proc.returncode}",
        )
    )
    return "FAIL", summary, scoring_failures


def evaluate_run(
    run_dir: Path,
    *,
    scorecard: Path | None = None,
    repo_root: Path | None = None,
    strict_legacy_slugs: bool = False,
) -> tuple[dict[str, Any], int]:
    """Evaluates a candidate delivery run directory and returns (results_payload, exit_code)."""
    root = repo_root or default_repo_root()
    failures: list[dict[str, Any]] = []
    ci01_queue: list[dict[str, Any]] = []
    novel_route_queue: list[dict[str, Any]] = []
    checks: dict[str, Any] = {}
    empty_equiv = {
        "EQUIVALENT_CONFIRMED": 0,
        "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW": 0,
        "FACTUAL_OR_SAFETY_FAIL": 0,
    }
    route_equiv_summary: dict[str, dict[str, int]] = {
        "zh": dict(empty_equiv),
        "en": dict(empty_equiv),
    }

    if not run_dir.exists() or not run_dir.is_dir():
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language="manifest",
                error_code="RUN_DIR_NOT_FOUND",
                category="intake",
                reason=f"Run directory does not exist or is not a directory: {run_dir}",
                expected="existing run directory",
                actual=str(run_dir),
            )
        )
        return _finalize_evaluate_payload(
            run_metadata=None,
            execution_mode=None,
            checks=checks,
            ci01_queue=ci01_queue,
            failures=failures,
            scorecard_outcome="NONE",
            strict_legacy_slugs=strict_legacy_slugs,
            route_equivalence_summary=route_equiv_summary,
            novel_route_queue=novel_route_queue,
        )

    if not any(run_dir.iterdir()):
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language="manifest",
                error_code="EMPTY_RUN_DIR",
                category="intake",
                reason=f"Run directory is empty: {run_dir}",
                expected="manifest.json, zh/, en/",
                actual="empty directory",
            )
        )
        return _finalize_evaluate_payload(
            run_metadata=None,
            execution_mode=None,
            checks=checks,
            ci01_queue=ci01_queue,
            failures=failures,
            scorecard_outcome="NONE",
            strict_legacy_slugs=strict_legacy_slugs,
            route_equivalence_summary=route_equiv_summary,
            novel_route_queue=novel_route_queue,
        )

    manifest, exec_mode, plan_mode = _audit_manifest(run_dir, failures)
    run_metadata: dict[str, Any] | None = None
    if manifest is not None:
        run_metadata = {
            "run_dir": str(run_dir),
            "run_record_version": manifest.get("run_record_version"),
            "dataset_baseline_commit": manifest.get("dataset_baseline_commit"),
            "planner_commit": manifest.get("planner_commit"),
            "export_source": manifest.get("export_source"),
            "exported_at_utc": manifest.get("exported_at_utc"),
            "execution_mode": manifest.get("execution_mode"),
            "planner_mode": manifest.get("planner_mode"),
            "model_info": manifest.get("model_info"),
        }
        if "notes" in manifest:
            run_metadata["notes"] = manifest["notes"]

    zh_dir = run_dir / "zh"
    en_dir = run_dir / "en"
    parsed_zh, blocked_zh = _audit_output_dir(zh_dir, "zh", ZH_CASES, plan_mode, failures)
    parsed_en, blocked_en = _audit_output_dir(en_dir, "en", EN_CASES, plan_mode, failures)

    validator_py = root / "reports" / "d-planning" / "eval" / "validator.py"
    repo_cases_dir = root / "reports" / "d-planning" / "cases"
    repo_oracle_dir = root / "reports" / "d-planning" / "oracle"

    if zh_dir.is_dir():
        rc_zh, rep_zh, err_zh = _run_validator_dataset(
            validator_py,
            repo_cases_dir,
            repo_oracle_dir,
            zh_dir,
            len(ZH_CASES),
            strict_legacy_slugs=strict_legacy_slugs,
        )
        zh_rep = _process_validator_report(
            lang="zh",
            returncode=rc_zh,
            report=rep_zh,
            stderr_text=err_zh,
            parsed_outputs=parsed_zh,
            intake_blocked_ids=blocked_zh,
            failures=failures,
            ci01_queue=ci01_queue,
            novel_route_queue=novel_route_queue,
        )
        checks["zh_validation"] = zh_rep
        route_equiv_summary["zh"] = zh_rep.get("route_equivalence_counts", dict(empty_equiv))

    if en_dir.is_dir():
        with tempfile.TemporaryDirectory() as tmp:
            tmp_cases, tmp_oracle = _build_temp_en_subset(repo_cases_dir, repo_oracle_dir, Path(tmp))
            rc_en, rep_en, err_en = _run_validator_dataset(
                validator_py,
                tmp_cases,
                tmp_oracle,
                en_dir,
                len(EN_CASES),
                strict_legacy_slugs=strict_legacy_slugs,
            )
        en_rep = _process_validator_report(
            lang="en",
            returncode=rc_en,
            report=rep_en,
            stderr_text=err_en,
            parsed_outputs=parsed_en,
            intake_blocked_ids=blocked_en,
            failures=failures,
            ci01_queue=ci01_queue,
            novel_route_queue=novel_route_queue,
        )
        checks["en_validation"] = en_rep
        route_equiv_summary["en"] = en_rep.get("route_equivalence_counts", dict(empty_equiv))

    checks["zh_en_consistency"] = _check_zh_en_consistency(parsed_zh, parsed_en, failures)

    scorecard_outcome = "NONE"
    if scorecard is not None:
        scorecard_outcome, sc_summary, sc_failures = _evaluate_scorecard(scorecard, root)
        checks["scorecard"] = sc_summary
        if sc_failures:
            if exec_mode in SIMULATED_EXECUTION_MODES and not any(
                f["error_code"] in {"SCORECARD_NOT_FOUND", "CORRUPT_SCORECARD"} for f in sc_failures
            ):
                # Simulated runs still remain EVALUATED_SIMULATED_ONLY unless scorecard file itself was missing/corrupt.
                checks["scorecard"]["ignored_for_simulated_cap"] = True
            else:
                failures.extend(sc_failures)

    return _finalize_evaluate_payload(
        run_metadata=run_metadata,
        execution_mode=exec_mode,
        checks=checks,
        ci01_queue=ci01_queue,
        failures=failures,
        scorecard_outcome=scorecard_outcome,
        strict_legacy_slugs=strict_legacy_slugs,
        route_equivalence_summary=route_equiv_summary,
        novel_route_queue=novel_route_queue,
    )


def _finalize_evaluate_payload(
    *,
    run_metadata: dict[str, Any] | None,
    execution_mode: str | None,
    checks: dict[str, Any],
    ci01_queue: list[dict[str, Any]],
    failures: list[dict[str, Any]],
    scorecard_outcome: str,
    strict_legacy_slugs: bool = False,
    route_equivalence_summary: dict[str, dict[str, int]] | None = None,
    novel_route_queue: list[dict[str, Any]] | None = None,
) -> tuple[dict[str, Any], int]:
    structural_failures = [f for f in failures if f.get("category") != "scoring"]
    structural_pass = len(structural_failures) == 0

    if failures:
        planner_status = "EVALUATED_FAIL"
        overall_passed = False
        exit_code = 1
        layers = {
            "structural_pass": structural_pass,
            "simulated_reasoning": bool(structural_pass and execution_mode in SIMULATED_EXECUTION_MODES),
            "real_model": bool(structural_pass and execution_mode == "j4_live_model"),
            "human_scoring": False,
        }
    elif execution_mode in SIMULATED_EXECUTION_MODES:
        planner_status = "EVALUATED_SIMULATED_ONLY"
        overall_passed = True
        exit_code = 0
        layers = {
            "structural_pass": True,
            "simulated_reasoning": True,
            "real_model": False,
            "human_scoring": False,
        }
    elif execution_mode == "j4_live_model":
        if scorecard_outcome == "PASS":
            planner_status = "EVALUATED_PASS"
            overall_passed = True
            exit_code = 0
            layers = {
                "structural_pass": True,
                "simulated_reasoning": False,
                "real_model": True,
                "human_scoring": True,
            }
        else:
            planner_status = "EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW"
            overall_passed = True
            exit_code = 0
            layers = {
                "structural_pass": True,
                "simulated_reasoning": False,
                "real_model": True,
                "human_scoring": False,
            }
    else:
        planner_status = "EVALUATED_FAIL"
        overall_passed = False
        exit_code = 1
        layers = {
            "structural_pass": False,
            "simulated_reasoning": False,
            "real_model": False,
            "human_scoring": False,
        }

    payload = {
        "schema_version": RESULTS_SCHEMA_VERSION,
        "mode": "evaluate",
        "baseline_commit": BASELINE_COMMIT,
        "planner_status": planner_status,
        "overall_passed": overall_passed,
        "route_matching_mode": "strict_legacy_slugs" if strict_legacy_slugs else "semantic_equivalence",
        "verification_layers": layers,
        "run_metadata": run_metadata,
        "checks": checks,
        "route_equivalence_summary": route_equivalence_summary,
        "novel_route_semantic_review_queue": novel_route_queue or [],
        "contract_issue_01_review_queue": ci01_queue,
        "failures": failures,
    }
    return payload, exit_code


def _run_subprocess_step(cmd: list[str], cwd: Path) -> dict[str, Any]:
    proc = subprocess.run(
        cmd,
        cwd=str(cwd),
        capture_output=True,
        text=True,
        env=_subprocess_env(),
        check=False,
    )
    return {
        "command": cmd,
        "returncode": proc.returncode,
        "passed": proc.returncode == 0,
        "stdout": proc.stdout.strip(),
        "stderr": proc.stderr.strip(),
    }


def run_self_check(*, repo_root: Path | None = None) -> tuple[dict[str, Any], int]:
    """Runs the full offline acceptance harness self-check."""
    root = repo_root or default_repo_root()
    runner_py = Path(__file__).resolve()
    validator_py = root / "reports" / "d-planning" / "eval" / "validator.py"
    failures: list[dict[str, Any]] = []
    checks: dict[str, Any] = {}

    # 1. Baseline D-Planning validation
    run_val_sh = root / "reports" / "d-planning" / "eval" / "run_validation.sh"
    if not run_val_sh.is_file():
        step1 = {"passed": False, "error": f"Missing {run_val_sh}"}
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language="manifest",
                error_code="BASELINE_SCRIPT_MISSING",
                category="intake",
                reason=f"Missing baseline validation script: {run_val_sh}",
                expected=str(run_val_sh),
                actual="missing",
            )
        )
    else:
        step1 = _run_subprocess_step(["bash", str(run_val_sh), "--strict-stage2"], root)
        if not step1["passed"]:
            failures.append(
                _make_failure(
                    case_id="_run_dir",
                    language="manifest",
                    error_code="BASELINE_VALIDATION_FAILED",
                    category="mechanical",
                    reason="run_validation.sh --strict-stage2 failed",
                    expected="exit code 0",
                    actual=f"rc={step1['returncode']}",
                )
            )
    checks["baseline_d_planning"] = step1

    # 2. Isolated blind dataset validation (6 cases)
    blind_cases = root / "reports" / "d-acceptance" / "adversarial" / "blind_cases"
    blind_oracle = root / "reports" / "d-acceptance" / "adversarial" / "blind_oracle"
    if not blind_cases.is_dir() or not blind_oracle.is_dir():
        step2 = {"passed": False, "error": "Missing blind_cases or blind_oracle directory"}
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language="manifest",
                error_code="BLIND_DATASET_MISSING",
                category="intake",
                reason=f"Missing blind dataset directories: {blind_cases} / {blind_oracle}",
                expected="6 paired blind cases and oracles",
                actual="missing",
            )
        )
    else:
        # Validate cases + oracles without outputs_dir
        proc_b = subprocess.run(
            [
                sys.executable,
                str(validator_py),
                "--format",
                "json",
                "validate-dataset",
                "--cases-dir",
                str(blind_cases),
                "--oracle-dir",
                str(blind_oracle),
                "--expected-case-count",
                "6",
            ],
            cwd=str(root),
            capture_output=True,
            text=True,
            env=_subprocess_env(),
            check=False,
        )
        rep_b = None
        if proc_b.stdout.strip():
            try:
                rep_b = json.loads(proc_b.stdout)
            except json.JSONDecodeError:
                rep_b = None
        warn_count = sum(c.get("warning_count", 0) for c in (rep_b or {}).get("case_results", []))
        blind_ok = proc_b.returncode == 0 and isinstance(rep_b, dict) and rep_b.get("mechanical_result") == "PASS" and warn_count == 0
        step2 = {
            "passed": blind_ok,
            "returncode": proc_b.returncode,
            "warning_count": warn_count,
            "report": rep_b,
            "stderr": proc_b.stderr.strip(),
        }
        if not blind_ok:
            failures.append(
                _make_failure(
                    case_id="_run_dir",
                    language="manifest",
                    error_code="BLIND_DATASET_VALIDATION_FAILED",
                    category="mechanical",
                    reason=f"Blind dataset validation failed (rc={proc_b.returncode}, warnings={warn_count})",
                    expected="PASS with 0 errors and 0 warnings across 6 cases",
                    actual=f"rc={proc_b.returncode}, warnings={warn_count}",
                )
            )
    checks["blind_dataset"] = step2

    # 3. Adversarial & positive fixtures against acceptance_runner.py
    fixtures_manifest = root / "reports" / "d-acceptance" / "adversarial" / "fixtures" / "manifest.json"
    if not fixtures_manifest.is_file():
        step3 = {"passed": False, "error": f"Missing {fixtures_manifest}"}
        failures.append(
            _make_failure(
                case_id="_run_dir",
                language="manifest",
                error_code="ADVERSARIAL_FIXTURES_MISSING",
                category="intake",
                reason=f"Missing adversarial fixtures manifest: {fixtures_manifest}",
                expected=str(fixtures_manifest),
                actual="missing",
            )
        )
    else:
        fx_doc = json.loads(fixtures_manifest.read_text(encoding="utf-8"))
        fx_results: list[dict[str, Any]] = []
        fx_all_ok = True
        base_dir = fixtures_manifest.parent
        for entry in fx_doc.get("fixtures", []):
            fid = entry["fixture_id"]
            kind = entry.get("kind")
            exp_nonzero = bool(entry.get("expected_exit_code_nonzero"))
            if kind == "evaluate_run":
                src_run_dir = (base_dir / entry["run_dir"]).resolve()
                synth_subdirs = entry.get("synthesize_empty_subdirs") or []
                entry_strict = entry.get("strict_legacy_slugs") is True

                def _invoke_eval(target_dir: Path) -> subprocess.CompletedProcess[str]:
                    cmd = [
                        sys.executable,
                        str(runner_py),
                        "evaluate",
                        "--run-dir",
                        str(target_dir),
                        "--format",
                        "json",
                    ]
                    if entry_strict:
                        cmd.append("--strict-legacy-slugs")
                    return subprocess.run(
                        cmd,
                        cwd=str(root),
                        capture_output=True,
                        text=True,
                        env=_subprocess_env(),
                        check=False,
                    )

                if synth_subdirs and src_run_dir.is_dir():
                    with tempfile.TemporaryDirectory() as tmp_fx:
                        tmp_run = Path(tmp_fx) / "run"
                        shutil.copytree(src_run_dir, tmp_run)
                        for sub in synth_subdirs:
                            (tmp_run / str(sub)).mkdir(parents=True, exist_ok=True)
                        proc = _invoke_eval(tmp_run)
                else:
                    proc = _invoke_eval(src_run_dir)

                try:
                    out_payload = json.loads(proc.stdout)
                except json.JSONDecodeError:
                    out_payload = None
                actual_nonzero = proc.returncode != 0
                actual_status = out_payload.get("planner_status") if isinstance(out_payload, dict) else None
                actual_codes = {
                    f.get("error_code")
                    for f in (out_payload or {}).get("failures", [])
                    if isinstance(f, dict)
                }
                actual_gates = {
                    f.get("gate_code")
                    for f in (out_payload or {}).get("failures", [])
                    if isinstance(f, dict) and f.get("gate_code")
                }
                actual_ci01 = bool((out_payload or {}).get("contract_issue_01_review_queue"))
                exp_codes = set(entry.get("expected_error_codes", []))
                exp_gates = set(entry.get("expected_gate_codes", []))
                exp_ci01 = entry.get("expected_contract_issue_01")
                exp_verdict = entry.get("expected_route_equivalence_verdict")
                zh_equiv = ((out_payload or {}).get("route_equivalence_summary") or {}).get("zh") or {}
                verdict_ok = True
                if exp_verdict == "EQUIVALENT_CONFIRMED":
                    verdict_ok = (
                        zh_equiv.get("EQUIVALENT_CONFIRMED", 0) >= 1
                        and zh_equiv.get("NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW", 0) == 0
                        and zh_equiv.get("FACTUAL_OR_SAFETY_FAIL", 0) == 0
                    )
                elif exp_verdict == "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW":
                    verdict_ok = (
                        zh_equiv.get("NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW", 0) >= 1
                        and bool((out_payload or {}).get("novel_route_semantic_review_queue"))
                    )
                ok = (
                    isinstance(out_payload, dict)
                    and actual_nonzero == exp_nonzero
                    and actual_status == entry.get("expected_planner_status")
                    and exp_codes.issubset(actual_codes)
                    and exp_gates.issubset(actual_gates)
                    and (exp_ci01 is None or actual_ci01 == bool(exp_ci01))
                    and verdict_ok
                )
                if not ok:
                    fx_all_ok = False
                    failures.append(
                        _make_failure(
                            case_id=fid,
                            language="manifest",
                            error_code="FIXTURE_EXPECTATION_MISMATCH",
                            category="mechanical",
                            reason=f"Fixture {fid} did not match expectations",
                            expected={
                                "nonzero": exp_nonzero,
                                "planner_status": entry.get("expected_planner_status"),
                                "error_codes": sorted(exp_codes),
                                "gate_codes": sorted(exp_gates),
                                "contract_issue_01": exp_ci01,
                            },
                            actual={
                                "nonzero": actual_nonzero,
                                "planner_status": actual_status,
                                "error_codes": sorted(c for c in actual_codes if c),
                                "gate_codes": sorted(g for g in actual_gates if g),
                                "contract_issue_01": actual_ci01,
                            },
                        )
                    )
                fx_results.append(
                    {
                        "fixture_id": fid,
                        "kind": kind,
                        "expectation_met": ok,
                        "returncode": proc.returncode,
                        "planner_status": actual_status,
                    }
                )
            elif kind == "cli_unknown_mode":
                cli_args = [str(a) for a in (entry.get("cli_args") or [])]
                proc = subprocess.run(
                    [sys.executable, str(runner_py), *cli_args],
                    cwd=str(root),
                    capture_output=True,
                    text=True,
                    env=_subprocess_env(),
                    check=False,
                )
                ok = (proc.returncode != 0) == exp_nonzero
                if not ok:
                    fx_all_ok = False
                    failures.append(
                        _make_failure(
                            case_id=fid,
                            language="cli",
                            error_code="CLI_NEGATIVE_CHECK_FAILED",
                            category="cli",
                            reason=f"CLI fixture {fid} returned unexpected exit code {proc.returncode}",
                            expected=f"nonzero={exp_nonzero}",
                            actual=f"rc={proc.returncode}",
                        )
                    )
                fx_results.append(
                    {
                        "fixture_id": fid,
                        "kind": kind,
                        "expectation_met": ok,
                        "returncode": proc.returncode,
                    }
                )
            else:
                fx_all_ok = False
                failures.append(
                    _make_failure(
                        case_id=fid,
                        language="manifest",
                        error_code="UNKNOWN_FIXTURE_KIND",
                        category="intake",
                        reason=f"Unsupported fixture kind {kind!r} in {fixtures_manifest}",
                        expected="evaluate_run or cli_unknown_mode",
                        actual=repr(kind),
                    )
                )
        step3 = {
            "passed": fx_all_ok,
            "total_fixtures": len(fx_results),
            "met_expectations": sum(1 for r in fx_results if r["expectation_met"]),
            "fixtures": fx_results,
        }
    checks["adversarial_fixtures"] = step3

    # 4. Dedicated empty-dir evaluate negative check
    with tempfile.TemporaryDirectory() as empty_dir:
        proc_empty = subprocess.run(
            [sys.executable, str(runner_py), "evaluate", "--run-dir", empty_dir, "--format", "json"],
            cwd=str(root),
            capture_output=True,
            text=True,
            env=_subprocess_env(),
            check=False,
        )
        try:
            empty_payload = json.loads(proc_empty.stdout)
        except json.JSONDecodeError:
            empty_payload = None
        empty_codes = {
            f.get("error_code") for f in (empty_payload or {}).get("failures", []) if isinstance(f, dict)
        }
        empty_ok = (
            proc_empty.returncode != 0
            and isinstance(empty_payload, dict)
            and empty_payload.get("planner_status") == "EVALUATED_FAIL"
            and "EMPTY_RUN_DIR" in empty_codes
        )
        if not empty_ok:
            failures.append(
                _make_failure(
                    case_id="_run_dir",
                    language="manifest",
                    error_code="EMPTY_DIR_NEGATIVE_CHECK_FAILED",
                    category="intake",
                    reason="Dedicated empty-dir evaluate negative check did not fail with EMPTY_RUN_DIR",
                    expected="non-zero exit and EMPTY_RUN_DIR",
                    actual={"rc": proc_empty.returncode, "codes": sorted(c for c in empty_codes if c)},
                )
            )
        checks["empty_dir_negative_check"] = {
            "passed": empty_ok,
            "returncode": proc_empty.returncode,
            "error_codes": sorted(c for c in empty_codes if c),
        }

    # 5. Scoring template validation & scoring unit tests
    scoring_dir = root / "reports" / "d-acceptance" / "scoring"
    helper_py = scoring_dir / "scoring_helper.py"
    template_json = scoring_dir / "scorecard_template.json"
    if not helper_py.is_file() or not template_json.is_file():
        step5 = {"passed": False, "error": f"Missing {helper_py} or {template_json}"}
        failures.append(
            _make_failure(
                case_id="_scorecard",
                language="manifest",
                error_code="SCORING_SUITE_MISSING",
                category="scoring",
                reason=f"Missing scoring helper/template under {scoring_dir}",
                expected=f"{helper_py} and {template_json}",
                actual="missing",
            )
        )
    else:
        tpl_step = _run_subprocess_step([sys.executable, str(helper_py), "validate-template", str(template_json)], root)
        unit_step = _run_subprocess_step(
            [sys.executable, "-m", "unittest", "discover", "-s", str(scoring_dir), "-p", "test_*.py", "-v"],
            root,
        )
        step5_ok = tpl_step["passed"] and unit_step["passed"]
        if not tpl_step["passed"]:
            failures.append(
                _make_failure(
                    case_id="_scorecard",
                    language="manifest",
                    error_code="SCORING_TEMPLATE_INVALID",
                    category="scoring",
                    reason="scoring_helper.py validate-template failed",
                    expected="exit code 0",
                    actual=f"rc={tpl_step['returncode']}",
                )
            )
        if not unit_step["passed"]:
            failures.append(
                _make_failure(
                    case_id="_scorecard",
                    language="manifest",
                    error_code="SCORING_UNIT_TESTS_FAILED",
                    category="scoring",
                    reason="test_scoring.py failed",
                    expected="exit code 0",
                    actual=f"rc={unit_step['returncode']}",
                )
            )
        step5 = {
            "passed": step5_ok,
            "validate_template": tpl_step,
            "unit_tests": unit_step,
        }
    checks["scoring_suite"] = step5

    # 6. Open-ended unseen-mod suite validation & unit tests
    oe_dir = root / "reports" / "d-acceptance" / "open_ended_suite"
    oe_val = oe_dir / "open_ended_validator.py"
    oe_cases = oe_dir / "cases"
    oe_oracle = oe_dir / "oracle"
    oe_manifest = oe_dir / "fixtures" / "manifest.json"
    if (
        not oe_dir.is_dir()
        or not oe_val.is_file()
        or not oe_cases.is_dir()
        or not oe_oracle.is_dir()
        or not oe_manifest.is_file()
    ):
        step6 = {"passed": False, "error": f"Missing open_ended_suite artifacts under {oe_dir}"}
        failures.append(
            _make_failure(
                case_id="_open_ended_suite",
                language="manifest",
                error_code="OPEN_ENDED_SUITE_MISSING",
                category="intake",
                reason=f"Missing open_ended_suite validator, dataset, or fixtures under {oe_dir}",
                expected=f"{oe_val}, {oe_cases}, {oe_oracle}, {oe_manifest}",
                actual="missing",
            )
        )
    else:
        oe_ds_step = _run_subprocess_step(
            [
                sys.executable,
                str(oe_val),
                "--format",
                "json",
                "validate-dataset",
                "--cases-dir",
                str(oe_cases),
                "--oracle-dir",
                str(oe_oracle),
                "--expected-case-count",
                "8",
            ],
            root,
        )
        oe_fx_step = _run_subprocess_step(
            [
                sys.executable,
                str(oe_val),
                "--format",
                "json",
                "validate-fixtures",
                str(oe_manifest),
            ],
            root,
        )
        oe_unit_step = _run_subprocess_step(
            [sys.executable, "-m", "unittest", "discover", "-s", str(oe_dir), "-p", "test_*.py", "-v"],
            root,
        )
        step6_ok = oe_ds_step["passed"] and oe_fx_step["passed"] and oe_unit_step["passed"]
        if not oe_ds_step["passed"]:
            failures.append(
                _make_failure(
                    case_id="_open_ended_suite",
                    language="manifest",
                    error_code="OPEN_ENDED_DATASET_FAILED",
                    category="mechanical",
                    reason="open_ended_validator.py validate-dataset failed",
                    expected="exit code 0",
                    actual=f"rc={oe_ds_step['returncode']}",
                )
            )
        if not oe_fx_step["passed"]:
            failures.append(
                _make_failure(
                    case_id="_open_ended_suite",
                    language="manifest",
                    error_code="OPEN_ENDED_FIXTURES_FAILED",
                    category="mechanical",
                    reason="open_ended_validator.py validate-fixtures failed",
                    expected="exit code 0",
                    actual=f"rc={oe_fx_step['returncode']}",
                )
            )
        if not oe_unit_step["passed"]:
            failures.append(
                _make_failure(
                    case_id="_open_ended_suite",
                    language="manifest",
                    error_code="OPEN_ENDED_UNIT_TESTS_FAILED",
                    category="mechanical",
                    reason="open_ended_suite unit tests failed",
                    expected="exit code 0",
                    actual=f"rc={oe_unit_step['returncode']}",
                )
            )
        step6 = {
            "passed": step6_ok,
            "validate_dataset": oe_ds_step,
            "validate_fixtures": oe_fx_step,
            "unit_tests": oe_unit_step,
        }
    checks["open_ended_suite"] = step6

    overall_passed = len(failures) == 0
    payload = {
        "schema_version": RESULTS_SCHEMA_VERSION,
        "mode": "self-check",
        "baseline_commit": BASELINE_COMMIT,
        "planner_status": "NOT_EVALUATED",
        "overall_passed": overall_passed,
        "route_matching_mode": "semantic_equivalence",
        "verification_layers": {
            "structural_pass": None,
            "simulated_reasoning": False,
            "real_model": False,
            "human_scoring": False,
        },
        "run_metadata": None,
        "checks": checks,
        "route_equivalence_summary": None,
        "novel_route_semantic_review_queue": [],
        "contract_issue_01_review_queue": [],
        "failures": failures,
    }
    return payload, (0 if overall_passed else 1)


def _format_text(payload: dict[str, Any]) -> str:
    lines = [
        f"[{payload['mode']}] planner_status={payload['planner_status']} overall_passed={payload['overall_passed']}",
        f"  baseline_commit={payload['baseline_commit']} route_matching_mode={payload.get('route_matching_mode')}",
        f"  verification_layers={json.dumps(payload['verification_layers'], ensure_ascii=False)}",
    ]
    if payload.get("run_metadata"):
        rm = payload["run_metadata"]
        lines.append(
            f"  run_metadata: execution_mode={rm.get('execution_mode')} planner_mode={rm.get('planner_mode')} "
            f"planner_commit={rm.get('planner_commit')}"
        )
    if payload.get("route_equivalence_summary"):
        lines.append(
            f"  route_equivalence_summary={json.dumps(payload['route_equivalence_summary'], ensure_ascii=False)}"
        )
    if payload.get("novel_route_semantic_review_queue"):
        lines.append(
            f"  novel_route_semantic_review_queue={len(payload['novel_route_semantic_review_queue'])} item(s)"
        )
    if payload.get("contract_issue_01_review_queue"):
        lines.append(
            f"  contract_issue_01_review_queue={len(payload['contract_issue_01_review_queue'])} item(s)"
        )
    lines.append(f"  failures={len(payload.get('failures', []))}")
    for err in payload.get("failures", [])[:30]:
        gate = f" [{err['gate_code']}]" if err.get("gate_code") else ""
        lines.append(
            f"  - {err['error_code']}{gate} ({err['category']}, {err['language']}, {err['case_id']}): {err['reason']}"
        )
    if len(payload.get("failures", [])) > 30:
        lines.append(f"  ... ({len(payload['failures']) - 30} more failures omitted in text view)")
    return "\n".join(lines)


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Aria D-Planning J4 offline acceptance runner (pure Python 3 stdlib)."
    )
    parser.add_argument(
        "--format",
        dest="_top_format",
        choices=("text", "json"),
        default=None,
        help="Output format (text or json, default: text)",
    )
    parser.add_argument(
        "--out-json",
        dest="_top_out_json",
        type=Path,
        default=None,
        help="Optional path to write results.json payload",
    )

    sub = parser.add_subparsers(dest="command", required=True)

    p_sc = sub.add_parser("self-check", help="Run full offline acceptance harness self-check")
    p_sc.add_argument("--format", choices=("text", "json"), default=None, help="Output format")
    p_sc.add_argument("--out-json", type=Path, default=None, help="Optional JSON output path")

    p_ev = sub.add_parser("evaluate", help="Evaluate a candidate delivery run directory")
    p_ev.add_argument("--run-dir", type=Path, required=True, help="Path to delivery run directory")
    p_ev.add_argument("--scorecard", type=Path, default=None, help="Optional completed manual scorecard JSON")
    p_ev.add_argument(
        "--strict-legacy-slugs",
        action="store_true",
        default=False,
        help="Require exact legacy oracle route_id slugs instead of two-layer route equivalence",
    )
    p_ev.add_argument("--format", choices=("text", "json"), default=None, help="Output format")
    p_ev.add_argument("--out-json", type=Path, default=None, help="Optional JSON output path")

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)
    out_format = args.format or args._top_format or "text"
    out_json: Path | None = args.out_json or args._top_out_json

    if args.command == "self-check":
        payload, exit_code = run_self_check()
    elif args.command == "evaluate":
        payload, exit_code = evaluate_run(
            args.run_dir,
            scorecard=args.scorecard,
            strict_legacy_slugs=args.strict_legacy_slugs,
        )
    else:
        parser.error(f"Unknown command: {args.command}")
        return 2

    if out_json is not None:
        out_json.parent.mkdir(parents=True, exist_ok=True)
        out_json.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if out_format == "json":
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(_format_text(payload))

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
