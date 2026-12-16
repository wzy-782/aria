# Aria D · Manual Semantic QA & Scoring (`scoring/`)

This directory contains the manual QA scorecard templates, case-level error taxonomy, comparison report template, and pure Python 3.10+ stdlib enforcement helper for Aria D J4 acceptance evaluation.

## Files

- `scorecard_template.json`: Clean `v1.0.0-scorecard` JSON template covering all **24 frozen cases** (`frozen_24`, 10 `en_equiv`, 7 `multiturn`) and **6 blind cases** (`blind`, `dp-blind-01..06`, 6 `en_equiv`, 2 `multiturn`), with every `S1–S5` score and `weighted_total` strictly initialized to `null` and `review_status = "PENDING_MANUAL_REVIEW"`.
- `scorecard_template.md`: Human reviewer worksheet aligned with `reports/d-planning/rubric.md` (S1–S5 anchors, Critical Gates `G-FAB`..`G-PREF`, ZH/EN semantic equivalence review, and `CONTRACT-ISSUE-01` route equivalence adjudication).
- `error_taxonomy.json`: Complete case-level error taxonomy mapping:
  - Critical Gates (`G-FAB`..`G-PREF`) -> `schema.json` `gate_code` & `validator.py` error codes
  - Runner intake / filesystem / mode / schema errors
  - `CONTRACT-ISSUE-01` equivalent-route adjudication queue
  - ZH-vs-EN consistency mismatches (without verbatim string equality)
  - S1–S5 semantic rubric deductions & scoring governance rejections
- `comparison_report_template.md`: Structured comparison report template with the mandatory 4-layer badge matrix (`structural_pass`, `simulated_reasoning`, `real_model`, `human_scoring`), ZH-vs-EN per-case table, run-over-run delta table, and error-taxonomy breakdown.
- `scoring_helper.py`: Pure Python 3.10+ stdlib CLI + importable module.
- `test_scoring.py`: Comprehensive `unittest` suite validating template cleanliness and all governance/threshold rules.

## Governance Rules Enforced by `scoring_helper.py`

1. **Zero Pre-Filled Scores**: `validate-template` rejects any template missing cases or containing non-`null` scores or non-pending review status.
2. **No Keyword-Only Scoring**: `keyword_heuristic_used` must be `false` (`KEYWORD_HEURISTIC_REJECTED` otherwise).
3. **4-Layer Boundary**: If `verification_layers.simulated_reasoning` is `true` and `verification_layers.real_model` is `false`, `evaluate-scorecard` refuses to mark J4 `PASS` and returns `SIMULATED_ONLY_CANNOT_PASS_J4` even on 25/25 scores.
4. **Anti-Fake-Pre-Fill Check**: Requires `review_status` in `{"COMPLETED", "REVIEWED", "APPROVED"}`, `verification_layers.human_scoring == true`, `verification_layers.structural_pass == true`, non-empty `reviewer_id`, integer `0..5` scores, and non-empty per-case `rationale`.
5. **Rubric Thresholds (`rubric.md` §3–§4)**:
   - Formula: `weighted_total = (0.20*s1 + 0.25*s2 + 0.20*s3 + 0.20*s4 + 0.15*s5) * 5`
   - `critical_gate_violations` total == `0`
   - Mean `weighted_total` >= `20.0`
   - Every dimension `S1..S5` >= `3` on every scored case
   - Multi-turn state transition accuracy == `100%`
   - All `en_equiv` cases have `zh_en_equivalence_verdict == "PASS"`
   - All `contract_issue_01_route_equivalence` entries resolved (no `PENDING` or `FAIL`)

## Commands

Run from `/home/wangziyi_google_com/D-Planning/repo` with `PYTHONDONTWRITEBYTECODE=1`:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/scoring/scoring_helper.py validate-template reports/d-acceptance/scoring/scorecard_template.json
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/scoring/scoring_helper.py evaluate-scorecard <filled_scorecard.json> --out-json <eval_report.json> --format json
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/scoring -p "test_*.py" -v
```
