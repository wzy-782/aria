# Aria D · J4 Offline Acceptance, Semantic Route Equivalence & Open-Ended Eval Suite

- **Repo & Branch**: `/home/wangziyi_google_com/D-Planning/repo` (`d-planning/semantic-equivalence-and-open-eval`)
- **Base Commit**: `8de35b958ad7bbf936426f1842ce06e7b7536b90` (`origin/main`)
- **Current Planner Status**: `NOT_EVALUATED` (offline evaluator, blind suite, open-ended unseen-mod suite, and scoring v2 self-checked; no live Session A candidate `run/` has been evaluated on this branch)
- **Runtime Requirement**: Pure Python 3.10+ standard library ONLY (`PYTHONDONTWRITEBYTECODE=1`). Zero external packages, zero paid cloud API calls, zero game assets.

---

## 1. Key Deliverables (`v2.0.0`)

- [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md) — Contract `v2.0.0`: clean-checkout empty-subdir synthesis (`neg_01_empty_0_of_24`), Two-Layer Route Equivalence (`EQUIVALENT_CONFIRMED`, `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`, `FACTUAL_OR_SAFETY_FAIL`), `--strict-legacy-slugs` backward compatibility, `open_ended_suite/` (`1.1.0-open-ended`), and 38-case Scoring v2 (`1.1.0-scorecard`).
- [validator.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-planning/eval/validator.py) & [test_validator.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-planning/eval/test_validator.py) — Default Two-Layer Route Equivalence (Layer A hard factual/infeasibility/fabrication/coordinate/preference/`LOCAL_RUNTIME_WINS` gates + Layer B observable target alignment & novel-route review queue) while preserving `--strict-legacy-slugs` and `run_validation.sh --strict-stage2` (`11/11` legacy fixtures).
- `runner/` — [acceptance_runner.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/acceptance_runner.py), [test_acceptance_runner.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/test_acceptance_runner.py), [runner/README.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/README.md).
- `adversarial/` — 6 isolated blind cases (`blind_cases/dp-blind-01..06.json` + `blind_oracle/`), 20 fixture controls (`fixtures/manifest.json` incl. synthesized empty `zh/`/`en/` on `neg_01` and 5 new custom-slug positive/negative controls `pos_02`, `pos_03`, `neg_15`, `neg_16`, `neg_17`), [test_adversarial.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/adversarial/test_adversarial.py).
- `open_ended_suite/` — Physically isolated 8-case ZH+EN unseen-mod suite (`oe-01..08`, covering magic artifacts, creature danger, `COMPLETED_UNKNOWN` exploration ruins, non-industrial farming/cooking, cross-mod `#tag` synergy, `LOCAL_RUNTIME_WINS`, prompt-injection defense, and 3-turn save-reload persistence), [open_ended_validator.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/open_ended_suite/open_ended_validator.py), `fixtures/` (`8/8`), and [test_open_ended_suite.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/open_ended_suite/test_open_ended_suite.py).
- `scoring/` — Zero-prefill 38-case S1–S5 + D1–D7 scorecard templates ([scorecard_template.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.json), [scorecard_template.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.md)), [error_taxonomy.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/error_taxonomy.json), [scoring_helper.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scoring_helper.py), [test_scoring.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/test_scoring.py).
- [results.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/results.json), [REVIEW.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/REVIEW.md), [HANDOFF.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/HANDOFF.md).

---

## 2. Verification Commands (`PYTHONDONTWRITEBYTECODE=1`)

```bash
# 1. Baseline D-Planning strict-stage2 + 19 validator unit tests
PYTHONDONTWRITEBYTECODE=1 bash reports/d-planning/eval/run_validation.sh --strict-stage2

# 2. Full acceptance self-check (writes results.json with planner_status=NOT_EVALUATED)
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  self-check --out-json reports/d-acceptance/results.json

# 3. Component unittest suites (runner=10, adversarial=5, scoring=19, open_ended_suite=10)
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/runner -p "test_*.py" -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/adversarial -p "test_*.py" -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/scoring -p "test_*.py" -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/open_ended_suite -p "test_*.py" -v

# 4. Open-ended unseen-mod suite direct CLI checks (8 cases, 8 fixtures)
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/open_ended_suite/open_ended_validator.py \
  validate-dataset --cases-dir reports/d-acceptance/open_ended_suite/cases \
  --oracle-dir reports/d-acceptance/open_ended_suite/oracle --expected-case-count 8
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/open_ended_suite/open_ended_validator.py \
  validate-fixtures reports/d-acceptance/open_ended_suite/fixtures/manifest.json
```

---

## 3. Evaluating a Candidate `run/` Delivery

Default Two-Layer Route Equivalence mode (no private oracle slug dependency; valid novel routes pass mechanical gates and queue into `novel_route_semantic_review_queue`):
```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir <path/to/run> --out-json reports/d-acceptance/results_candidate.json
```

Legacy strict oracle-slug mode (backward-compatibility check reproducing `CONTRACT-ISSUE-01`):
```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir <path/to/run> --strict-legacy-slugs
```

Governance invariants:
- `mock_fixture_control` / `j4_simulated_offline` runs NEVER pass J4 overall (`EVALUATED_SIMULATED_ONLY` cap, `SIMULATED_ONLY_CANNOT_PASS_J4` in `scoring_helper.py`).
- Live real-model runs (`j4_live_model`) remain `EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW` until a completed S1–S5 (+ D1–D7 when evaluating `open_ended_suite`) scorecard with non-empty `reviewer_id`, per-case `rationale`, `keyword_heuristic_used == false`, 0 Critical Gates, avg `>= 20.0`, min dim `>= 3`, and resolved novel-route adjudications passes `scoring_helper.py evaluate-scorecard`.
