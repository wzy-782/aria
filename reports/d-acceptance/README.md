# Aria D · J4 Planner Offline Acceptance & Blind QA Suite

- **Repo & Branch**: `/home/wangziyi_google_com/D-Planning/repo` (`d-planning/acceptance-runner`)
- **Approved Baseline Commit**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **Current Planner Status**: `NOT_EVALUATED` (Session A has not delivered a `run/` export yet; offline harness self-check & adversarial controls only)
- **Runtime Requirement**: Pure Python 3.10+ standard library only (`PYTHONDONTWRITEBYTECODE=1` recommended). Zero cloud API calls, zero game assets, zero edits to `reports/d-planning/`.

---

## 1. Directory Layout

- [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md) — Frozen interface spec (`run/manifest.json` `1.0.0-run`, `results.json` `1.0.0-acceptance-results`, 4 Contract Issues, worker ownership).
- [results.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/results.json) — Verified `self-check` machine report (`planner_status: "NOT_EVALUATED"`).
- `runner/` — Pure-stdlib CLI [acceptance_runner.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/acceptance_runner.py), [test_acceptance_runner.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/test_acceptance_runner.py), [runner/README.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/runner/README.md).
- `adversarial/` — 6 physically isolated blind cases (`blind_cases/dp-blind-01..06.json` + `blind_oracle/dp-blind-01..06.json`), 15 fixture controls (`fixtures/positive_sim_run` + `neg_01`..`neg_14`), [test_adversarial.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/adversarial/test_adversarial.py), [adversarial/README.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/adversarial/README.md).
- `scoring/` — Zero-prefill S1–S5 scorecard templates ([scorecard_template.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.json), [scorecard_template.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.md)), [error_taxonomy.json](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/error_taxonomy.json), [comparison_report_template.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/comparison_report_template.md), [scoring_helper.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scoring_helper.py), [test_scoring.py](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/test_scoring.py).
- [REVIEW.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/REVIEW.md) / [HANDOFF.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/HANDOFF.md) — QA review and Simplified Chinese handoff.

---

## 2. Independent Runnable Commands

All commands run from `/home/wangziyi_google_com/D-Planning/repo`:

### 2.1 Original Frozen Benchmark Baseline (`--strict-stage2`)
```bash
bash reports/d-planning/eval/run_validation.sh --strict-stage2
```

### 2.2 Acceptance Runner Full Self-Check (`NOT_EVALUATED`)
```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  self-check --out-json reports/d-acceptance/results.json
```
Expected: exit `0`, `planner_status=NOT_EVALUATED`, `overall_passed=True`, 6/6 blind cases PASS (0 warnings), 15/15 adversarial/positive fixtures met expectations, empty-dir negative check returned exit `1` (`EMPTY_RUN_DIR`), scoring template clean + 17/17 tests PASS.

### 2.3 Component Unit Tests & Blind Dataset Check
```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py validate-dataset \
  --cases-dir reports/d-acceptance/adversarial/blind_cases \
  --oracle-dir reports/d-acceptance/adversarial/blind_oracle \
  --expected-case-count 6

PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/runner -p "test_*.py" -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/adversarial -p "test_*.py" -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/scoring -p "test_*.py" -v
```

### 2.4 Negative & Simulated Control Verification Commands
```bash
# Empty directory MUST fail non-zero (EMPTY_RUN_DIR)
mkdir -p /tmp/aria_d_empty_check && \
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir /tmp/aria_d_empty_check ; \
echo "exit=$?" && rm -rf /tmp/aria_d_empty_check

# Simulated positive control MUST cap at EVALUATED_SIMULATED_ONLY (never EVALUATED_PASS)
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir reports/d-acceptance/adversarial/fixtures/positive_sim_run

# Unknown CLI mode MUST fail non-zero (exit=2)
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py invalid-mode
```

---

## 3. Contract Issues & Failure Reporting Examples

1. **`CONTRACT-ISSUE-01` (Oracle-Exclusive `route_id`s)**: `0/24` `CaseInput` files expose all `oracle.candidate_routes[].route_id`, and `dp-facts-02`/`dp-facts-08`/`dp-player-08` reference oracle slugs in Turn 2 `player_decision_delta`. We NEVER inject oracle data into production inputs and NEVER modify `reports/d-planning/`. If a delivery run fails `validator.py` ONLY on `UNKNOWN_PROPOSED_ROUTE_ID` / `INVALID_ROUTE_SET` with non-empty `proposed_routes` and `0` Critical Gate errors (demonstrated by `neg_13_custom_route_id_contract_gap`), `evaluate` still fails closed (`EVALUATED_FAIL`, exit `1`) and emits a `contract_issue_01_review_queue` entry for manual equivalent-route adjudication.
2. **`CONTRACT-ISSUE-02` (EN Scope & `reply_zh` Lock)**: Exact 10 EN cases (`dp-facts-01,03,05`, `dp-loot-01,04,08`, `dp-player-01,02,04,08`). `evaluate` builds an isolated temp subset with `player_question_en` (preserving `state_delta`), never touches `reports/d-planning/`, and compares ZH-vs-EN structural/inventory/evidence/goal consistency without verbatim reply equality.
3. **`CONTRACT-ISSUE-03` (`1.0.0-run` vs Legacy Fixtures)**: Requires `run/manifest.json` with `run_record_version == "1.0.0-run"` and strict consistency among `execution_mode`, `planner_mode`, and `model_info.is_real_cloud_model`.
4. **Per-Failure Format**: Every failure prints and writes JSON `{case_id, language, error_code, category, reason, expected, actual, gate_code, severity}` (e.g., `EMPTY_RUN_DIR`, `MISSING_ZH_OUTPUT` for 23/24, `MISSING_EN_OUTPUT` for 9/10, `DUPLICATE_CASE_ID`, `CITED_EVIDENCE_NOT_ACTIVE [NO_FABRICATION]`, `TURN1_AUTO_PERSIST_FORBIDDEN [NO_UNCONFIRMED_GOAL_WRITE]`, `INVENTORY_COUNT_MISMATCH [NO_DOUBLE_COUNTING]`, `ACCESSIBLE_NOT_NULL_WITHOUT_VERIFIED_CONTAINER [NO_FABRICATION]`, `UNKNOWN_EXECUTION_MODE`).

---

## 4. Next Steps When Session A Exports `run/`

1. **Verify Provenance First**: Confirm `<export_dir>` is an explicit, approved export from Session A (`manifest.json` matches `1.0.0-run`, `planner_commit`, `export_source`, `execution_mode`, `model_info.is_real_cloud_model` matches reality). Do NOT guess or read Session A's unexported working tree uninvited.
2. **Run Mechanical & Cross-Language Intake**:
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
     evaluate --run-dir <export_dir> --out-json reports/d-acceptance/results_candidate.json
   ```
   - Simulated/offline exports cap at `EVALUATED_SIMULATED_ONLY` (never J4 pass).
   - Live real-model exports passing mechanical checks enter `EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW`.
3. **Adjudicate Blind Cases & Manual S1–S5 Scorecard**:
   - Inspect any `contract_issue_01_review_queue` and `zh_en_consistency.manual_equivalent_route_review_queue` items.
   - Copy `scoring/scorecard_template.json` to a run-specific file, complete human scoring (`S1–S5`, Critical Gates, multi-turn transitions, ZH/EN equivalence, non-empty `reviewer_id` and per-case `rationale`), and validate via `scoring_helper.py evaluate-scorecard` and `acceptance_runner.py evaluate --run-dir <export_dir> --scorecard <completed_scorecard.json>`.
4. **Strict Non-Overclaim Rule**: Never declare J4 overall acceptance pass without passing BOTH mechanical gates AND completed manual S1–S5 review on real model outputs (`EVALUATED_PASS`), and note that offline runs still do not replace live Minecraft 1.21.1 NeoForge verification.
