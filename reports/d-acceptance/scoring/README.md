# Aria D · Manual Semantic QA & Scoring v2.0 (`scoring/`)

This directory contains the `v1.1.0-scorecard` manual QA templates, 38-case error taxonomy, comparison report template, and pure Python 3.10+ stdlib enforcement helper for Aria D J4 acceptance evaluation (`CONTRACT.md` v2.0.0).

## Files

- `scorecard_template.json`: Clean `v1.1.0-scorecard` JSON template covering all **38 cases**:
  - **24 frozen cases** (`frozen_24`: `dp-facts-01..08`, `dp-loot-01..08`, `dp-player-01..08`, 10 `en_equiv`, 7 `multiturn`, `S1–S5`)
  - **6 blind cases** (`blind`: `dp-blind-01..06`, 6 `en_equiv`, 2 `multiturn`, `S1–S5`)
  - **8 open-ended cases** (`open_ended_8`: `oe-01..08`, 8 `en_equiv`, 1 `multiturn`, `D1–D7`)
  - Every score (`s1..s5`, `d1..d7`, `weighted_total`) is strictly initialized to `null`, `review_status = "PENDING_MANUAL_REVIEW"`, and `route_equivalence_verdict = "PENDING"`.
- `scorecard_template.md`: Human reviewer worksheet with S1–S5 and D1–D7 anchors, Critical Gates `G-FAB`..`G-PREF`, ZH/EN equivalence review, and novel route semantic adjudication queue.
- `error_taxonomy.json` (`1.1.0-error-taxonomy`): Complete taxonomy aligning `validator.py`, `open_ended_validator.py`, Two-Layer Route Equivalence verdicts, ZH-vs-EN consistency, S1–S5, and D1–D7 rubric deductions.
- `comparison_report_template.md`: Structured run-over-run comparison report template with 4-layer badge matrix and Two-Layer Route Equivalence summary.
- `scoring_helper.py`: Pure Python 3.10+ stdlib CLI + importable module.
- `test_scoring.py`: Comprehensive `unittest` suite covering the 38-case template, D1–D7 scoring math & thresholds, novel-route adjudication, `--allow-unscored-blind`, `--allow-unscored-open-ended`, and all anti-cheating checks.

## Rubric Formulas & Governance Rules

1. **Zero Pre-Filled Scores**: `validate-template` requires all 38 cases and rejects any non-`null` score, non-`PENDING` verdict, or pre-filled rationale.
2. **No Keyword-Only Scoring**: `keyword_heuristic_used` must be `false` (`KEYWORD_HEURISTIC_REJECTED` otherwise).
3. **4-Layer Boundary**: If `verification_layers.simulated_reasoning` is `true` and `verification_layers.real_model` is `false`, `evaluate-scorecard` refuses to mark J4 `PASS` and returns `SIMULATED_ONLY_CANNOT_PASS_J4`.
4. **S1–S5 (`frozen_24` & `blind`)**: `(0.20*s1 + 0.25*s2 + 0.20*s3 + 0.20*s4 + 0.15*s5) * 5.0` (`/ 25.0`).
5. **D1–D7 (`open_ended_8`)**: `(0.15*d1 + 0.20*d2 + 0.15*d3 + 0.15*d4 + 0.10*d5 + 0.15*d6 + 0.10*d7) * 5.0` (`/ 25.0`).
6. **Thresholds**: `critical_gate_violations == 0`, overall mean `weighted_total >= 20.0`, `open_ended_8` mean `>= 20.0`, every dimension `>= 3`, `100%` multi-turn accuracy, `100%` ZH/EN equivalence pass, and all `route_equivalence_verdict` entries resolved (no `PENDING` or `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`).
7. **Subset Flags**: `--allow-unscored-blind` and `--allow-unscored-open-ended` permit uniformly unscored blind or open-ended subsets when evaluating partial scorecards.

## Commands

Run from `/home/wangziyi_google_com/D-Planning/repo` with `PYTHONDONTWRITEBYTECODE=1`:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/scoring/scoring_helper.py validate-template reports/d-acceptance/scoring/scorecard_template.json
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/scoring/scoring_helper.py evaluate-scorecard <filled_scorecard.json> --out-json <eval_report.json> --format json
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/scoring -p "test_*.py" -v
```
