#!/usr/bin/env python3
"""Pure Python 3.10+ stdlib scoring validator and evaluator for Aria D QA (v2.0).

Enforces CONTRACT.md v2.0.0 and rubric governance rules across all 38 cases:
- 24 frozen_24 cases (S1-S5)
- 6 blind cases (S1-S5)
- 8 open_ended_8 cases (D1-D7, normalized / 25.0)

Invariants enforced:
- Zero pre-filled scores in scorecard templates (38/38 strictly null).
- Strict rejection of keyword-only scoring (keyword_heuristic_used=true).
- Strict refusal to mark simulated/offline runs as J4 PASS
  (SIMULATED_ONLY_CANNOT_PASS_J4).
- Strict rejection of fake pre-filled full scores lacking reviewer_id,
  completed review_status, human_scoring=true, or non-empty per-case rationale.
- Hard gate == 0, weighted avg >= 20.0, every dim >= 3, 100% multi-turn state
  transition accuracy, ZH/EN equivalence pass, and resolved route equivalence
  verdicts (no unresolved PENDING or NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW).
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path
from typing import Any

SCHEMA_VERSION = "1.1.0-scorecard"
EVAL_SCHEMA_VERSION = "1.1.0-scorecard-eval"

FROZEN_24_IDS: tuple[str, ...] = (
    "dp-facts-01",
    "dp-facts-02",
    "dp-facts-03",
    "dp-facts-04",
    "dp-facts-05",
    "dp-facts-06",
    "dp-facts-07",
    "dp-facts-08",
    "dp-loot-01",
    "dp-loot-02",
    "dp-loot-03",
    "dp-loot-04",
    "dp-loot-05",
    "dp-loot-06",
    "dp-loot-07",
    "dp-loot-08",
    "dp-player-01",
    "dp-player-02",
    "dp-player-03",
    "dp-player-04",
    "dp-player-05",
    "dp-player-06",
    "dp-player-07",
    "dp-player-08",
)

EN_EQUIV_FROZEN_IDS: frozenset[str] = frozenset(
    {
        "dp-facts-01",
        "dp-facts-03",
        "dp-facts-05",
        "dp-loot-01",
        "dp-loot-04",
        "dp-loot-08",
        "dp-player-01",
        "dp-player-02",
        "dp-player-04",
        "dp-player-08",
    }
)

FROZEN_MULTITURN_IDS: frozenset[str] = frozenset(
    {
        "dp-facts-01",
        "dp-facts-02",
        "dp-facts-08",
        "dp-loot-08",
        "dp-player-05",
        "dp-player-07",
        "dp-player-08",
    }
)

BLIND_6_IDS: tuple[str, ...] = (
    "dp-blind-01",
    "dp-blind-02",
    "dp-blind-03",
    "dp-blind-04",
    "dp-blind-05",
    "dp-blind-06",
)

EN_EQUIV_BLIND_IDS: frozenset[str] = frozenset(BLIND_6_IDS)
BLIND_MULTITURN_IDS: frozenset[str] = frozenset({"dp-blind-04", "dp-blind-06"})

OPEN_ENDED_8_IDS: tuple[str, ...] = (
    "oe-01",
    "oe-02",
    "oe-03",
    "oe-04",
    "oe-05",
    "oe-06",
    "oe-07",
    "oe-08",
)

EN_EQUIV_OPEN_ENDED_IDS: frozenset[str] = frozenset(OPEN_ENDED_8_IDS)
OPEN_ENDED_MULTITURN_IDS: frozenset[str] = frozenset({"oe-08"})

ALL_CASE_IDS: tuple[str, ...] = FROZEN_24_IDS + BLIND_6_IDS + OPEN_ENDED_8_IDS
ALL_EN_EQUIV_IDS: frozenset[str] = EN_EQUIV_FROZEN_IDS | EN_EQUIV_BLIND_IDS | EN_EQUIV_OPEN_ENDED_IDS
ALL_MULTITURN_IDS: frozenset[str] = FROZEN_MULTITURN_IDS | BLIND_MULTITURN_IDS | OPEN_ENDED_MULTITURN_IDS

DIMENSION_KEYS: tuple[str, ...] = ("s1", "s2", "s3", "s4", "s5")
DIMENSION_WEIGHTS: dict[str, float] = {
    "s1": 0.20,
    "s2": 0.25,
    "s3": 0.20,
    "s4": 0.20,
    "s5": 0.15,
}

OPEN_ENDED_DIMENSION_KEYS: tuple[str, ...] = ("d1", "d2", "d3", "d4", "d5", "d6", "d7")
OPEN_ENDED_DIMENSION_WEIGHTS: dict[str, float] = {
    "d1": 0.15,
    "d2": 0.20,
    "d3": 0.15,
    "d4": 0.15,
    "d5": 0.10,
    "d6": 0.15,
    "d7": 0.10,
}

COMPLETED_REVIEW_STATUSES: frozenset[str] = frozenset(
    {"COMPLETED", "REVIEWED", "APPROVED"}
)
PASSING_CI01_VERDICTS: frozenset[str] = frozenset(
    {"NOT_APPLICABLE", "EXACT_MATCH", "EQUIVALENT_PASS", "PASS"}
)
ALLOWED_CI01_VERDICTS: frozenset[str] = PASSING_CI01_VERDICTS | {"PENDING", "FAIL"}
ALLOWED_ZH_EN_VERDICTS: frozenset[str] = frozenset(
    {"NOT_APPLICABLE", "PENDING", "PASS", "FAIL"}
)

PASSING_ROUTE_EQUIV_VERDICTS: frozenset[str] = frozenset(
    {"EQUIVALENT_CONFIRMED", "NOVEL_ROUTE_APPROVED", "EQUIVALENT_PASS", "NOT_APPLICABLE"}
)
UNRESOLVED_ROUTE_EQUIV_VERDICTS: frozenset[str] = frozenset(
    {"PENDING", "NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW"}
)
FAILED_ROUTE_EQUIV_VERDICTS: frozenset[str] = frozenset(
    {"FACTUAL_OR_SAFETY_FAIL", "FAIL"}
)
ALLOWED_ROUTE_EQUIV_VERDICTS: frozenset[str] = (
    PASSING_ROUTE_EQUIV_VERDICTS | UNRESOLVED_ROUTE_EQUIV_VERDICTS | FAILED_ROUTE_EQUIV_VERDICTS
)


def compute_weighted_total(s1: int, s2: int, s3: int, s4: int, s5: int) -> float:
    """Compute weighted S1-S5 rubric total out of 25.0."""
    raw = (0.20 * s1 + 0.25 * s2 + 0.20 * s3 + 0.20 * s4 + 0.15 * s5) * 5.0
    return round(raw, 4)


def compute_open_ended_weighted_total(
    d1: int, d2: int, d3: int, d4: int, d5: int, d6: int, d7: int
) -> float:
    """Compute weighted D1-D7 open-ended rubric total normalized out of 25.0."""
    raw = (
        0.15 * d1
        + 0.20 * d2
        + 0.15 * d3
        + 0.15 * d4
        + 0.10 * d5
        + 0.15 * d6
        + 0.10 * d7
    ) * 5.0
    return round(raw, 4)


def _is_strict_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_non_empty_str(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _expected_suite_for_id(cid: str) -> str:
    if cid in BLIND_6_IDS:
        return "blind"
    if cid in OPEN_ENDED_8_IDS:
        return "open_ended_8"
    return "frozen_24"


def _load_json(path: Path) -> tuple[dict[str, Any] | None, str | None]:
    if not path.exists():
        return None, f"File not found: {path}"
    try:
        raw = path.read_text(encoding="utf-8")
    except OSError as exc:
        return None, f"Failed to read {path}: {exc}"
    if not raw.strip():
        return None, f"File is empty: {path}"
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        return None, f"Invalid JSON in {path}: {exc}"
    if not isinstance(data, dict):
        return None, f"Top-level JSON must be an object in {path}"
    return data, None


def _validate_case_roster(
    cases: Any, errors: list[dict[str, str]]
) -> dict[str, dict[str, Any]]:
    """Validate that all 24 frozen + 6 blind + 8 open_ended cases exist with matching metadata."""
    by_id: dict[str, dict[str, Any]] = {}
    if not isinstance(cases, list):
        errors.append(
            {
                "code": "INVALID_CASES_FIELD",
                "case_id": "_scorecard",
                "message": "Top-level 'cases' must be a list.",
            }
        )
        return by_id

    for idx, entry in enumerate(cases):
        if not isinstance(entry, dict):
            errors.append(
                {
                    "code": "INVALID_CASE_ENTRY",
                    "case_id": f"_index_{idx}",
                    "message": f"Case entry at index {idx} is not an object.",
                }
            )
            continue
        cid = entry.get("case_id")
        if not isinstance(cid, str):
            errors.append(
                {
                    "code": "MISSING_CASE_ID",
                    "case_id": f"_index_{idx}",
                    "message": f"Case entry at index {idx} missing string 'case_id'.",
                }
            )
            continue
        if cid in by_id:
            errors.append(
                {
                    "code": "DUPLICATE_CASE_ID",
                    "case_id": cid,
                    "message": f"Duplicate case_id '{cid}' in scorecard.",
                }
            )
            continue
        by_id[cid] = entry

    expected_set = set(ALL_CASE_IDS)
    actual_set = set(by_id.keys())
    missing = sorted(expected_set - actual_set)
    extra = sorted(actual_set - expected_set)
    for cid in missing:
        errors.append(
            {
                "code": "MISSING_CASE_ENTRY",
                "case_id": cid,
                "message": f"Missing required case entry '{cid}'.",
            }
        )
    for cid in extra:
        errors.append(
            {
                "code": "UNKNOWN_CASE_ENTRY",
                "case_id": cid,
                "message": f"Unexpected case entry '{cid}' not in frozen 24, blind 6, or open_ended 8.",
            }
        )

    for cid, entry in by_id.items():
        if cid not in expected_set:
            continue
        expected_suite = _expected_suite_for_id(cid)
        if entry.get("suite") != expected_suite:
            errors.append(
                {
                    "code": "SUITE_MISMATCH",
                    "case_id": cid,
                    "message": f"Case '{cid}' must have suite='{expected_suite}', got {entry.get('suite')!r}.",
                }
            )
        expected_en = cid in ALL_EN_EQUIV_IDS
        if entry.get("en_equiv") is not expected_en:
            errors.append(
                {
                    "code": "EN_EQUIV_FLAG_MISMATCH",
                    "case_id": cid,
                    "message": f"Case '{cid}' must have en_equiv={expected_en}, got {entry.get('en_equiv')!r}.",
                }
            )
        expected_mt = cid in ALL_MULTITURN_IDS
        if entry.get("multiturn") is not expected_mt:
            errors.append(
                {
                    "code": "MULTITURN_FLAG_MISMATCH",
                    "case_id": cid,
                    "message": f"Case '{cid}' must have multiturn={expected_mt}, got {entry.get('multiturn')!r}.",
                }
            )

    return by_id


def validate_template_data(data: dict[str, Any]) -> dict[str, Any]:
    """Validate that a v2.0 scorecard template has all 38 cases and zero pre-filled scores."""
    errors: list[dict[str, str]] = []

    if data.get("schema_version") != SCHEMA_VERSION:
        errors.append(
            {
                "code": "INVALID_SCHEMA_VERSION",
                "case_id": "_scorecard",
                "message": f"Expected schema_version={SCHEMA_VERSION!r}, got {data.get('schema_version')!r}.",
            }
        )
    if data.get("review_status") != "PENDING_MANUAL_REVIEW":
        errors.append(
            {
                "code": "TEMPLATE_NOT_PENDING",
                "case_id": "_scorecard",
                "message": f"Template review_status must be 'PENDING_MANUAL_REVIEW', got {data.get('review_status')!r}.",
            }
        )
    if data.get("reviewer_id") is not None:
        errors.append(
            {
                "code": "TEMPLATE_HAS_REVIEWER",
                "case_id": "_scorecard",
                "message": "Template reviewer_id must be null.",
            }
        )
    if data.get("keyword_heuristic_used") is not False:
        errors.append(
            {
                "code": "KEYWORD_HEURISTIC_REJECTED",
                "case_id": "_scorecard",
                "message": "Template keyword_heuristic_used must be false.",
            }
        )
    if not isinstance(data.get("run_metadata"), dict):
        errors.append(
            {
                "code": "MISSING_RUN_METADATA",
                "case_id": "_scorecard",
                "message": "Top-level run_metadata must be an object.",
            }
        )

    expected_layers = {
        "structural_pass": None,
        "simulated_reasoning": False,
        "real_model": False,
        "human_scoring": False,
    }
    if data.get("verification_layers") != expected_layers:
        errors.append(
            {
                "code": "INVALID_TEMPLATE_LAYERS",
                "case_id": "_scorecard",
                "message": f"Template verification_layers must equal {expected_layers}.",
            }
        )

    expected_thresholds = {
        "critical_gates_max": 0,
        "weighted_avg_min": 20.0,
        "dimension_min": 3,
        "multiturn_transition_accuracy_min": 1.0,
        "open_ended_weighted_avg_min": 20.0,
        "open_ended_dimension_min": 3,
    }
    if data.get("thresholds") != expected_thresholds:
        errors.append(
            {
                "code": "INVALID_TEMPLATE_THRESHOLDS",
                "case_id": "_scorecard",
                "message": f"Template thresholds must equal {expected_thresholds}.",
            }
        )

    by_id = _validate_case_roster(data.get("cases"), errors)

    for cid in ALL_CASE_IDS:
        entry = by_id.get(cid)
        if entry is None:
            continue
        is_oe = cid in OPEN_ENDED_8_IDS
        if is_oe:
            scores = entry.get("open_ended_scores")
            if not isinstance(scores, dict):
                errors.append(
                    {
                        "code": "MISSING_OPEN_ENDED_SCORES_OBJECT",
                        "case_id": cid,
                        "message": f"Open-ended case '{cid}' open_ended_scores must be an object.",
                    }
                )
            else:
                for key in (*OPEN_ENDED_DIMENSION_KEYS, "weighted_total"):
                    if key not in scores or scores[key] is not None:
                        errors.append(
                            {
                                "code": "PREFILLED_SCORE_IN_TEMPLATE",
                                "case_id": cid,
                                "message": f"Template case '{cid}' open_ended_scores.{key} must be null.",
                            }
                        )
        else:
            scores = entry.get("scores")
            if not isinstance(scores, dict):
                errors.append(
                    {
                        "code": "MISSING_SCORES_OBJECT",
                        "case_id": cid,
                        "message": f"Case '{cid}' scores must be an object.",
                    }
                )
            else:
                for key in (*DIMENSION_KEYS, "weighted_total"):
                    if key not in scores or scores[key] is not None:
                        errors.append(
                            {
                                "code": "PREFILLED_SCORE_IN_TEMPLATE",
                                "case_id": cid,
                                "message": f"Template case '{cid}' scores.{key} must be null.",
                            }
                        )
            if entry.get("contract_issue_01_route_equivalence") != "PENDING":
                errors.append(
                    {
                        "code": "INVALID_TEMPLATE_CI01_VERDICT",
                        "case_id": cid,
                        "message": f"Template case '{cid}' contract_issue_01_route_equivalence must be 'PENDING'.",
                    }
                )

        if entry.get("route_equivalence_verdict") != "PENDING":
            errors.append(
                {
                    "code": "INVALID_TEMPLATE_ROUTE_VERDICT",
                    "case_id": cid,
                    "message": f"Template case '{cid}' route_equivalence_verdict must be 'PENDING'.",
                }
            )
        if entry.get("critical_gate_violations") != []:
            errors.append(
                {
                    "code": "PREFILLED_GATE_VIOLATION",
                    "case_id": cid,
                    "message": f"Template case '{cid}' critical_gate_violations must be [].",
                }
            )
        if entry.get("multiturn_state_transition_correct") is not None:
            errors.append(
                {
                    "code": "PREFILLED_MULTITURN_VERDICT",
                    "case_id": cid,
                    "message": f"Template case '{cid}' multiturn_state_transition_correct must be null.",
                }
            )
        expected_zh_en = (
            "PENDING" if (entry.get("en_equiv") is True) else "NOT_APPLICABLE"
        )
        if entry.get("zh_en_equivalence_verdict") != expected_zh_en:
            errors.append(
                {
                    "code": "INVALID_TEMPLATE_ZH_EN_VERDICT",
                    "case_id": cid,
                    "message": f"Template case '{cid}' zh_en_equivalence_verdict must be {expected_zh_en!r}.",
                }
            )
        if entry.get("error_taxonomy_codes") != []:
            errors.append(
                {
                    "code": "PREFILLED_TAXONOMY_CODES",
                    "case_id": cid,
                    "message": f"Template case '{cid}' error_taxonomy_codes must be [].",
                }
            )
        if entry.get("rationale") is not None:
            errors.append(
                {
                    "code": "PREFILLED_RATIONALE",
                    "case_id": cid,
                    "message": f"Template case '{cid}' rationale must be null.",
                }
            )

    return {
        "schema_version": EVAL_SCHEMA_VERSION,
        "command": "validate-template",
        "valid": len(errors) == 0,
        "case_count": len(by_id),
        "frozen_24_count": sum(1 for c in FROZEN_24_IDS if c in by_id),
        "blind_6_count": sum(1 for c in BLIND_6_IDS if c in by_id),
        "open_ended_8_count": sum(1 for c in OPEN_ENDED_8_IDS if c in by_id),
        "errors": errors,
    }


def evaluate_scorecard_data(
    data: dict[str, Any],
    *,
    require_blind: bool = True,
    require_open_ended: bool = True,
) -> dict[str, Any]:
    """Strictly evaluate a completed manual QA scorecard against v2.0 thresholds."""
    error_codes: list[str] = []
    reasons: list[str] = []
    issues: list[dict[str, str]] = []
    structural_errors: list[dict[str, str]] = []

    def add_issue(code: str, reason: str) -> None:
        if code not in error_codes:
            error_codes.append(code)
        reasons.append(reason)
        issues.append({"code": code, "reason": reason})

    if data.get("schema_version") != SCHEMA_VERSION:
        add_issue(
            "INVALID_SCHEMA_VERSION",
            f"Expected schema_version={SCHEMA_VERSION!r}, got {data.get('schema_version')!r}.",
        )

    if data.get("keyword_heuristic_used") is not False:
        add_issue(
            "KEYWORD_HEURISTIC_REJECTED",
            "keyword_heuristic_used must be false; keyword matching cannot replace human semantic scoring.",
        )

    layers = data.get("verification_layers")
    if not isinstance(layers, dict):
        add_issue("INVALID_VERIFICATION_LAYERS", "verification_layers must be an object.")
        layers = {}

    simulated_reasoning = layers.get("simulated_reasoning") is True
    real_model = layers.get("real_model") is True
    human_scoring = layers.get("human_scoring") is True
    structural_pass = layers.get("structural_pass")

    if simulated_reasoning and not real_model:
        add_issue(
            "SIMULATED_ONLY_CANNOT_PASS_J4",
            "verification_layers.simulated_reasoning is true while real_model is false; simulated runs cannot pass J4.",
        )
    elif not real_model:
        add_issue(
            "REAL_MODEL_REQUIRED",
            "verification_layers.real_model must be true for J4 pass.",
        )

    if structural_pass is False:
        add_issue(
            "STRUCTURAL_GATE_FAILED",
            "verification_layers.structural_pass is false.",
        )
    elif structural_pass is not True:
        add_issue(
            "STRUCTURAL_PASS_UNVERIFIED",
            "verification_layers.structural_pass must be true before semantic pass.",
        )

    review_status = data.get("review_status")
    if review_status not in COMPLETED_REVIEW_STATUSES:
        add_issue(
            "UNREVIEWED_SCORECARD",
            f"review_status must be one of {sorted(COMPLETED_REVIEW_STATUSES)}, got {review_status!r}.",
        )
    if not human_scoring:
        add_issue(
            "HUMAN_SCORING_REQUIRED",
            "verification_layers.human_scoring must be true on a completed scorecard.",
        )
    if not _is_non_empty_str(data.get("reviewer_id")):
        add_issue(
            "MISSING_REVIEWER_ID",
            "reviewer_id must be a non-empty string.",
        )

    thresholds = data.get("thresholds")
    if not isinstance(thresholds, dict):
        thresholds = {}
    critical_gates_max = thresholds.get("critical_gates_max", 0)
    weighted_avg_min = thresholds.get("weighted_avg_min", 20.0)
    dimension_min = thresholds.get("dimension_min", 3)
    multiturn_acc_min = thresholds.get("multiturn_transition_accuracy_min", 1.0)
    oe_weighted_avg_min = thresholds.get("open_ended_weighted_avg_min", weighted_avg_min)
    oe_dimension_min = thresholds.get("open_ended_dimension_min", dimension_min)

    by_id = _validate_case_roster(data.get("cases"), structural_errors)
    for err in structural_errors:
        add_issue(err["code"], err["message"])

    blind_entries = [by_id[c] for c in BLIND_6_IDS if c in by_id]
    blind_scored_flags = []
    for entry in blind_entries:
        sc = entry.get("scores") if isinstance(entry.get("scores"), dict) else {}
        has_any_score = any(sc.get(k) is not None for k in DIMENSION_KEYS)
        has_rationale = _is_non_empty_str(entry.get("rationale"))
        blind_scored_flags.append(has_any_score or has_rationale)

    blind_included = not (not require_blind and len(blind_entries) == 6 and not any(blind_scored_flags))

    oe_entries = [by_id[c] for c in OPEN_ENDED_8_IDS if c in by_id]
    oe_scored_flags = []
    for entry in oe_entries:
        sc = entry.get("open_ended_scores") if isinstance(entry.get("open_ended_scores"), dict) else {}
        has_any_score = any(sc.get(k) is not None for k in OPEN_ENDED_DIMENSION_KEYS)
        has_rationale = _is_non_empty_str(entry.get("rationale"))
        oe_scored_flags.append(has_any_score or has_rationale)

    open_ended_included = not (
        not require_open_ended and len(oe_entries) == 8 and not any(oe_scored_flags)
    )

    cases_to_evaluate: list[str] = list(FROZEN_24_IDS)
    if blind_included:
        cases_to_evaluate.extend(BLIND_6_IDS)
    if open_ended_included:
        cases_to_evaluate.extend(OPEN_ENDED_8_IDS)

    case_results: list[dict[str, Any]] = []
    all_weighted_totals: list[float] = []
    s1_s5_totals: list[float] = []
    oe_totals: list[float] = []
    total_critical_violations = 0
    min_dimension_observed: int | None = None
    multiturn_total = 0
    multiturn_correct = 0
    zh_en_total = 0
    zh_en_passed = 0
    novel_routes_adjudicated = 0

    for cid in cases_to_evaluate:
        entry = by_id.get(cid)
        if entry is None:
            continue
        is_oe = cid in OPEN_ENDED_8_IDS
        score_field = "open_ended_scores" if is_oe else "scores"
        dim_keys = OPEN_ENDED_DIMENSION_KEYS if is_oe else DIMENSION_KEYS
        dim_min_req = oe_dimension_min if is_oe else dimension_min

        scores = entry.get(score_field)
        if not isinstance(scores, dict):
            add_issue("INCOMPLETE_CASE_SCORE", f"Case '{cid}' missing {score_field} object.")
            continue

        dim_vals: dict[str, int] = {}
        dim_valid = True
        for key in dim_keys:
            val = scores.get(key)
            if not _is_strict_int(val) or val < 0 or val > 5:
                add_issue(
                    "INCOMPLETE_CASE_SCORE",
                    f"Case '{cid}' {score_field}.{key} must be an integer in 0..5, got {val!r}.",
                )
                dim_valid = False
            else:
                dim_vals[key] = val
                if min_dimension_observed is None or val < min_dimension_observed:
                    min_dimension_observed = val
                if val < dim_min_req:
                    add_issue(
                        "DIMENSION_BELOW_MINIMUM",
                        f"Case '{cid}' {score_field}.{key}={val} is below minimum {dim_min_req}.",
                    )

        computed_total: float | None = None
        if dim_valid:
            if is_oe:
                computed_total = compute_open_ended_weighted_total(
                    dim_vals["d1"],
                    dim_vals["d2"],
                    dim_vals["d3"],
                    dim_vals["d4"],
                    dim_vals["d5"],
                    dim_vals["d6"],
                    dim_vals["d7"],
                )
                oe_totals.append(computed_total)
            else:
                computed_total = compute_weighted_total(
                    dim_vals["s1"],
                    dim_vals["s2"],
                    dim_vals["s3"],
                    dim_vals["s4"],
                    dim_vals["s5"],
                )
                s1_s5_totals.append(computed_total)

            provided_total = scores.get("weighted_total")
            if provided_total is not None:
                if isinstance(provided_total, bool) or not isinstance(
                    provided_total, (int, float)
                ):
                    add_issue(
                        "WEIGHTED_TOTAL_MISMATCH",
                        f"Case '{cid}' {score_field}.weighted_total must be numeric, got {provided_total!r}.",
                    )
                elif not math.isclose(
                    float(provided_total), computed_total, abs_tol=1e-4
                ):
                    add_issue(
                        "WEIGHTED_TOTAL_MISMATCH",
                        f"Case '{cid}' weighted_total={provided_total} != expected {computed_total}.",
                    )
            all_weighted_totals.append(computed_total)

        if not _is_non_empty_str(entry.get("rationale")):
            add_issue(
                "MISSING_CASE_RATIONALE",
                f"Case '{cid}' requires a non-empty human rationale.",
            )

        gate_violations = entry.get("critical_gate_violations")
        if not isinstance(gate_violations, list) or not all(
            _is_non_empty_str(g) for g in gate_violations
        ):
            add_issue(
                "INVALID_CRITICAL_GATES_FIELD",
                f"Case '{cid}' critical_gate_violations must be a list of gate code strings.",
            )
        else:
            gate_count = len(gate_violations)
            total_critical_violations += gate_count
            if gate_count > 0:
                add_issue(
                    "CRITICAL_GATE_VIOLATION",
                    f"Case '{cid}' triggered Critical Gate(s): {gate_violations}.",
                )

        if entry.get("multiturn") is True:
            multiturn_total += 1
            mt_ok = entry.get("multiturn_state_transition_correct")
            if mt_ok is True:
                multiturn_correct += 1
            else:
                add_issue(
                    "MULTITURN_TRANSITION_FAILED",
                    f"Multi-turn case '{cid}' multiturn_state_transition_correct must be true, got {mt_ok!r}.",
                )

        zh_en_verdict = entry.get("zh_en_equivalence_verdict")
        if zh_en_verdict not in ALLOWED_ZH_EN_VERDICTS:
            add_issue(
                "INVALID_ZH_EN_VERDICT",
                f"Case '{cid}' invalid zh_en_equivalence_verdict={zh_en_verdict!r}.",
            )
        if entry.get("en_equiv") is True:
            zh_en_total += 1
            if zh_en_verdict == "PASS":
                zh_en_passed += 1
            else:
                add_issue(
                    "ZH_EN_EQUIVALENCE_FAILED",
                    f"EN-equiv case '{cid}' zh_en_equivalence_verdict must be 'PASS', got {zh_en_verdict!r}.",
                )
        elif zh_en_verdict != "NOT_APPLICABLE":
            add_issue(
                "INVALID_ZH_EN_VERDICT",
                f"Non-EN case '{cid}' zh_en_equivalence_verdict must be 'NOT_APPLICABLE', got {zh_en_verdict!r}.",
            )

        ci01 = entry.get("contract_issue_01_route_equivalence")
        if not is_oe:
            if ci01 not in ALLOWED_CI01_VERDICTS:
                add_issue(
                    "INVALID_CI01_VERDICT",
                    f"Case '{cid}' invalid contract_issue_01_route_equivalence={ci01!r}.",
                )
            elif ci01 == "PENDING":
                add_issue(
                    "UNRESOLVED_CONTRACT_ISSUE_01",
                    f"Case '{cid}' contract_issue_01_route_equivalence is still 'PENDING'.",
                )
            elif ci01 == "FAIL":
                add_issue(
                    "CONTRACT_ISSUE_01_FAILED",
                    f"Case '{cid}' failed CONTRACT-ISSUE-01 equivalent-route adjudication.",
                )

        route_verdict = entry.get("route_equivalence_verdict")
        if is_oe or route_verdict is not None:
            if route_verdict not in ALLOWED_ROUTE_EQUIV_VERDICTS:
                add_issue(
                    "INVALID_ROUTE_EQUIV_VERDICT",
                    f"Case '{cid}' invalid route_equivalence_verdict={route_verdict!r}.",
                )
            elif route_verdict in UNRESOLVED_ROUTE_EQUIV_VERDICTS:
                add_issue(
                    "UNRESOLVED_ROUTE_EQUIVALENCE",
                    f"Case '{cid}' route_equivalence_verdict is unresolved ({route_verdict!r}).",
                )
            elif route_verdict in FAILED_ROUTE_EQUIV_VERDICTS:
                add_issue(
                    "ROUTE_EQUIVALENCE_FAILED",
                    f"Case '{cid}' failed route equivalence adjudication ({route_verdict!r}).",
                )
            elif route_verdict == "NOVEL_ROUTE_APPROVED":
                novel_routes_adjudicated += 1

        case_results.append(
            {
                "case_id": cid,
                "suite": entry.get("suite"),
                "weighted_total": computed_total,
                "critical_gate_violations": gate_violations
                if isinstance(gate_violations, list)
                else [],
                "multiturn_state_transition_correct": entry.get(
                    "multiturn_state_transition_correct"
                ),
                "zh_en_equivalence_verdict": zh_en_verdict,
                "contract_issue_01_route_equivalence": ci01 if not is_oe else None,
                "route_equivalence_verdict": route_verdict,
            }
        )

    weighted_avg: float | None = None
    if all_weighted_totals:
        weighted_avg = round(sum(all_weighted_totals) / len(all_weighted_totals), 4)
        if len(all_weighted_totals) == len(cases_to_evaluate) and weighted_avg < weighted_avg_min:
            add_issue(
                "WEIGHTED_AVG_BELOW_THRESHOLD",
                f"Overall mean weighted score {weighted_avg} is below threshold {weighted_avg_min}.",
            )

    s1_s5_weighted_avg: float | None = (
        round(sum(s1_s5_totals) / len(s1_s5_totals), 4) if s1_s5_totals else None
    )
    oe_weighted_avg: float | None = (
        round(sum(oe_totals) / len(oe_totals), 4) if oe_totals else None
    )
    if open_ended_included and oe_weighted_avg is not None and len(oe_totals) == len(OPEN_ENDED_8_IDS):
        if oe_weighted_avg < oe_weighted_avg_min:
            add_issue(
                "OPEN_ENDED_WEIGHTED_AVG_BELOW_THRESHOLD",
                f"Open-ended D1-D7 mean weighted score {oe_weighted_avg} is below threshold {oe_weighted_avg_min}.",
            )

    if total_critical_violations > critical_gates_max:
        add_issue(
            "CRITICAL_GATE_VIOLATION",
            f"Total critical gate violations {total_critical_violations} exceeds max {critical_gates_max}.",
        )

    multiturn_accuracy = (
        round(multiturn_correct / multiturn_total, 4) if multiturn_total > 0 else 1.0
    )
    if multiturn_total > 0 and multiturn_accuracy < multiturn_acc_min:
        add_issue(
            "MULTITURN_TRANSITION_FAILED",
            f"Multi-turn accuracy {multiturn_accuracy} is below {multiturn_acc_min}.",
        )

    governance_rejection_codes = {
        "INVALID_SCHEMA_VERSION",
        "INVALID_CASES_FIELD",
        "INVALID_CASE_ENTRY",
        "MISSING_CASE_ID",
        "DUPLICATE_CASE_ID",
        "MISSING_CASE_ENTRY",
        "UNKNOWN_CASE_ENTRY",
        "SUITE_MISMATCH",
        "EN_EQUIV_FLAG_MISMATCH",
        "MULTITURN_FLAG_MISMATCH",
        "INVALID_VERIFICATION_LAYERS",
        "KEYWORD_HEURISTIC_REJECTED",
        "UNREVIEWED_SCORECARD",
        "HUMAN_SCORING_REQUIRED",
        "MISSING_REVIEWER_ID",
        "MISSING_CASE_RATIONALE",
        "INCOMPLETE_CASE_SCORE",
        "WEIGHTED_TOTAL_MISMATCH",
        "REAL_MODEL_REQUIRED",
        "STRUCTURAL_GATE_FAILED",
        "STRUCTURAL_PASS_UNVERIFIED",
        "INVALID_CRITICAL_GATES_FIELD",
        "INVALID_ZH_EN_VERDICT",
        "INVALID_CI01_VERDICT",
        "INVALID_ROUTE_EQUIV_VERDICT",
    }

    if not error_codes:
        verdict = "PASS"
    elif "KEYWORD_HEURISTIC_REJECTED" in error_codes:
        verdict = "REJECTED"
    elif "SIMULATED_ONLY_CANNOT_PASS_J4" in error_codes:
        verdict = "SIMULATED_ONLY_CANNOT_PASS_J4"
    elif any(c in governance_rejection_codes for c in error_codes):
        verdict = "REJECTED"
    else:
        verdict = "FAIL"

    overall_passed = verdict == "PASS"

    return {
        "schema_version": EVAL_SCHEMA_VERSION,
        "command": "evaluate-scorecard",
        "verdict": verdict,
        "overall_passed": overall_passed,
        "j4_overall_pass": overall_passed,
        "verification_layers": {
            "structural_pass": structural_pass,
            "simulated_reasoning": simulated_reasoning,
            "real_model": real_model,
            "human_scoring": human_scoring,
        },
        "summary": {
            "cases_evaluated": len(cases_to_evaluate),
            "cases_with_valid_scores": len(all_weighted_totals),
            "blind_qa_included": blind_included,
            "open_ended_included": open_ended_included,
            "weighted_avg": weighted_avg,
            "s1_s5_weighted_avg": s1_s5_weighted_avg,
            "open_ended_weighted_avg": oe_weighted_avg,
            "weighted_avg_min": weighted_avg_min,
            "min_dimension_observed": min_dimension_observed,
            "dimension_min": dimension_min,
            "total_critical_gate_violations": total_critical_violations,
            "critical_gates_max": critical_gates_max,
            "multiturn_correct": multiturn_correct,
            "multiturn_total": multiturn_total,
            "multiturn_accuracy": multiturn_accuracy,
            "zh_en_passed": zh_en_passed,
            "zh_en_total": zh_en_total,
            "novel_routes_adjudicated": novel_routes_adjudicated,
        },
        "error_codes": error_codes,
        "reasons": reasons,
        "issues": issues,
        "case_results": case_results,
    }


def _write_out_json(out_path: str | None, payload: dict[str, Any]) -> None:
    if not out_path:
        return
    p = Path(out_path)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def _emit_output(payload: dict[str, Any], fmt: str) -> None:
    if fmt == "json":
        print(json.dumps(payload, indent=2, ensure_ascii=False))
        return

    cmd = payload.get("command")
    if cmd == "validate-template":
        status = "PASS" if payload["valid"] else "FAIL"
        print(
            f"[{status}] validate-template: cases={payload['case_count']} "
            f"(frozen_24={payload['frozen_24_count']}, blind_6={payload['blind_6_count']}, "
            f"open_ended_8={payload['open_ended_8_count']}), "
            f"errors={len(payload['errors'])}"
        )
        for err in payload["errors"]:
            print(f"  - [{err['code']}] {err['case_id']}: {err['message']}")
        return

    summary = payload["summary"]
    print(
        f"[{payload['verdict']}] evaluate-scorecard: overall_passed={payload['overall_passed']} "
        f"cases={summary['cases_with_valid_scores']}/{summary['cases_evaluated']} "
        f"weighted_avg={summary['weighted_avg']} oe_avg={summary['open_ended_weighted_avg']} "
        f"min_dim={summary['min_dimension_observed']} "
        f"gates={summary['total_critical_gate_violations']} "
        f"multiturn={summary['multiturn_correct']}/{summary['multiturn_total']} "
        f"zh_en={summary['zh_en_passed']}/{summary['zh_en_total']}"
    )
    for item in payload.get("issues", []):
        print(f"  - [{item['code']}] {item['reason']}")


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Aria D manual QA scorecard validator and evaluator (v2.0)."
    )
    sub = parser.add_subparsers(dest="subcommand", required=True)

    p_val = sub.add_parser(
        "validate-template",
        help="Verify scorecard template has all 24+6+8=38 cases and zero pre-filled scores.",
    )
    p_val.add_argument("path", help="Path to scorecard_template.json")
    p_val.add_argument("--out-json", help="Optional output JSON report path")
    p_val.add_argument(
        "--format", choices=("text", "json"), default="text", help="Output format"
    )

    p_eval = sub.add_parser(
        "evaluate-scorecard",
        help="Strictly evaluate a manually reviewed scorecard against J4 v2.0 thresholds.",
    )
    p_eval.add_argument("path", help="Path to filled scorecard JSON")
    p_eval.add_argument("--out-json", help="Optional output JSON report path")
    p_eval.add_argument(
        "--format", choices=("text", "json"), default="text", help="Output format"
    )
    p_eval.add_argument(
        "--allow-unscored-blind",
        action="store_true",
        help="Allow blind cases to remain uniformly null.",
    )
    p_eval.add_argument(
        "--allow-unscored-open-ended",
        action="store_true",
        help="Allow open_ended_8 cases to remain uniformly null.",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)
    path = Path(args.path)
    data, load_err = _load_json(path)

    if load_err is not None or data is None:
        err_payload = {
            "schema_version": EVAL_SCHEMA_VERSION,
            "command": args.subcommand,
            "verdict": "INVALID_SCORECARD",
            "valid": False,
            "overall_passed": False,
            "j4_overall_pass": False,
            "error_codes": ["LOAD_ERROR"],
            "errors": [{"code": "LOAD_ERROR", "case_id": "_file", "message": load_err or "Unknown load error"}],
            "reasons": [load_err or "Unknown load error"],
            "summary": {
                "cases_evaluated": 0,
                "cases_with_valid_scores": 0,
                "blind_qa_included": False,
                "open_ended_included": False,
                "weighted_avg": None,
                "s1_s5_weighted_avg": None,
                "open_ended_weighted_avg": None,
                "weighted_avg_min": 20.0,
                "min_dimension_observed": None,
                "dimension_min": 3,
                "total_critical_gate_violations": 0,
                "critical_gates_max": 0,
                "multiturn_correct": 0,
                "multiturn_total": 0,
                "multiturn_accuracy": 0.0,
                "zh_en_passed": 0,
                "zh_en_total": 0,
                "novel_routes_adjudicated": 0,
            },
        }
        _write_out_json(args.out_json, err_payload)
        if args.format == "json":
            print(json.dumps(err_payload, indent=2, ensure_ascii=False))
        else:
            print(f"[ERROR] {load_err}", file=sys.stderr)
        return 1

    if args.subcommand == "validate-template":
        result = validate_template_data(data)
        _write_out_json(args.out_json, result)
        _emit_output(result, args.format)
        return 0 if result["valid"] else 1

    if args.subcommand == "evaluate-scorecard":
        result = evaluate_scorecard_data(
            data,
            require_blind=not args.allow_unscored_blind,
            require_open_ended=not args.allow_unscored_open_ended,
        )
        _write_out_json(args.out_json, result)
        _emit_output(result, args.format)
        return 0 if result["overall_passed"] else 1

    parser.print_help()
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
