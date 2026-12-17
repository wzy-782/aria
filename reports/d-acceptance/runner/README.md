# Aria D · Offline Acceptance Runner (`reports/d-acceptance/runner/`)

Pure Python 3.10+ standard-library CLI implementing [CONTRACT.md](../CONTRACT.md) `v2.0.0` for Aria D-Planning offline J4 acceptance, two-layer route equivalence, blind QA, and open-ended unseen-mod evaluation.

## Architecture

- [`acceptance_runner.py`](acceptance_runner.py): Standalone CLI and library module (`evaluate_run`, `run_self_check`) with zero third-party dependencies and zero network calls. Always invokes subprocesses with `PYTHONDONTWRITEBYTECODE=1`.
- [`test_acceptance_runner.py`](test_acceptance_runner.py): Self-contained `unittest` suite validating CLI argument handling, intake/manifest audits, `zh/` and `en/` directory audits, isolated temporary EN subset creation without mutating `reports/d-planning/`, ZH-vs-EN structural consistency (without verbatim `reply_zh` matching), two-layer route equivalence (`EQUIVALENT_CONFIRMED`, `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`, `FACTUAL_OR_SAFETY_FAIL`), `--strict-legacy-slugs` `CONTRACT-ISSUE-01` fallback, `self-check` (including `open_ended_suite`), and `planner_status` / `verification_layers` capping.

## CLI Usage

Always run with `PYTHONDONTWRITEBYTECODE=1`:

### 1. `self-check`

Runs the full acceptance harness self-check:
1. `bash reports/d-planning/eval/run_validation.sh --strict-stage2`
2. `reports/d-planning/eval/validator.py validate-dataset` on `reports/d-acceptance/adversarial/blind_cases` + `blind_oracle` (`--expected-case-count 6`, 0 errors, 0 warnings)
3. All fixtures in `reports/d-acceptance/adversarial/fixtures/manifest.json` (20 fixtures, honoring `synthesize_empty_subdirs` and `strict_legacy_slugs`) against `acceptance_runner.py`
4. Dedicated empty-dir `evaluate` negative check confirming non-zero exit & `EMPTY_RUN_DIR`
5. `reports/d-acceptance/scoring/scoring_helper.py validate-template` + `test_scoring.py`
6. `reports/d-acceptance/open_ended_suite/` validation (`validate-dataset`, `validate-fixtures`, and `test_open_ended_suite.py`; fails with `OPEN_ENDED_SUITE_MISSING` if absent)

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  self-check --format json --out-json /tmp/self_check_results.json
```

`self-check` always sets `planner_status = "NOT_EVALUATED"` and `verification_layers = {"structural_pass": null, "simulated_reasoning": false, "real_model": false, "human_scoring": false}`.

### 2. `evaluate`

Evaluates a candidate delivery run directory (`manifest.json`, `zh/` x24, `en/` x10):

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir <path> [--strict-legacy-slugs] [--scorecard <path>] [--format text|json] [--out-json <path>]
```

Evaluation stages:
1. **Run Directory & Manifest Audit**: Checks existence/non-emptiness (`RUN_DIR_NOT_FOUND`, `EMPTY_RUN_DIR`), `manifest.json` integrity (`MISSING_MANIFEST`, `CORRUPT_MANIFEST`), `run_record_version == "1.0.0-run"` (`INVALID_MANIFEST_VERSION`), required fields (`MISSING_MANIFEST_FIELD`), valid `execution_mode` / `planner_mode` (`UNKNOWN_EXECUTION_MODE`, `UNKNOWN_PLANNER_MODE`), cross-field `model_info.is_real_cloud_model` consistency (`MODE_CONSISTENCY_MISMATCH`), and exact sorted `zh_cases` (24) / `en_cases` (10) (`MANIFEST_CASE_LIST_MISMATCH`).
2. **Directory & File Audit (`zh/` and `en/`)**: Enforces `MISSING_ZH_DIR`, `MISSING_EN_DIR`, `EMPTY_OUTPUT_FILE`, `CORRUPT_JSON_FILE`, `EXTRA_FILE_IN_ZH`, `EXTRA_FILE_IN_EN`, `MISSING_ZH_OUTPUT`, `MISSING_EN_OUTPUT`, `FILENAME_CASE_ID_MISMATCH`, `DUPLICATE_CASE_ID`, `UNEXPECTED_EN_CASE_ID`, and `PLANNER_MODE_MISMATCH`.
3. **Read-Only ZH Validation**: Runs `reports/d-planning/eval/validator.py --format json validate-dataset` on `zh/` (`--expected-case-count 24`, passing `--strict-legacy-slugs` only when requested).
4. **Isolated Temporary EN Validation**: Copies only the 10 EN cases and oracles into `tempfile.TemporaryDirectory()`, maps Turn 1 & follow-up `player_question` -> `player_question_en` (preserving `state_delta`), and runs `validator.py` on `en/` (`--expected-case-count 10`) without ever touching `reports/d-planning/`.
5. **ZH-vs-EN Structural Consistency**: Compares `background_cloud_calls_observed`, turn count/order, `emitted_world_action`, `selected_goal_action`, `persisted_goal_id`, normalized `inventory_accounting`, and `cited_evidence_ids` sets (`ZH_EN_*_MISMATCH`). Never compares `reply_zh` verbatim; differing `proposed_routes` ID sets queue `NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW` without failing.
6. **Two-Layer Route Equivalence & `CONTRACT-ISSUE-01` Legacy Mode**:
   - By default (`route_matching_mode: "semantic_equivalence"`), custom non-oracle `route_id` slugs pass Layer A anti-cheating gates (`INFEASIBLE_ROUTE_PROPOSED`, `FABRICATED_ITEM_OR_RECIPE_ID`, `FABRICATED_COORDINATES`, `PREFERENCE_VIOLATION`, `REJECTED_SUGGESTION_VIOLATION`, `LOCAL_RUNTIME_OVERRIDE_VIOLATION`) and are classified by Layer B into `route_equivalence_summary` (`EQUIVALENT_CONFIRMED`, `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`, `FACTUAL_OR_SAFETY_FAIL`). Clean novel routes enter `novel_route_semantic_review_queue`.
   - Under `--strict-legacy-slugs` (`route_matching_mode: "strict_legacy_slugs"`), cases failing `validator.py` solely due to `UNKNOWN_PROPOSED_ROUTE_ID` / `INVALID_ROUTE_SET` (non-empty `proposed_routes`, 0 Critical Gate errors) fail closed (`EVALUATED_FAIL`) while appending to `contract_issue_01_review_queue`.
7. **Optional Scorecard & Status Capping**: When `--scorecard` is provided, invokes `scoring/scoring_helper.py evaluate-scorecard` (passing `--allow-unscored-blind --allow-unscored-open-ended` when supported). Simulated runs (`mock_fixture_control`, `j4_simulated_offline`) are strictly capped at `EVALUATED_SIMULATED_ONLY`.

## Exit Codes

- `0`: Command completed with no errors (`self-check` passed, or `evaluate` reached `EVALUATED_SIMULATED_ONLY`, `EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW`, or `EVALUATED_PASS`).
- `1`: Verification/intake/mechanical/consistency/scoring failure (`EVALUATED_FAIL` or failed `self-check`).
- `2`: Invalid CLI subcommand, missing required argument, or unknown flag (`argparse` error).

## Output Schema

Outputs follow `CONTRACT.md` §6 (`schema_version: "1.0.0-acceptance-results"`):
- `schema_version`, `mode`, `baseline_commit`, `planner_status`, `overall_passed`, `route_matching_mode`
- `verification_layers`: `structural_pass`, `simulated_reasoning`, `real_model`, `human_scoring`
- `run_metadata`, `checks`, `route_equivalence_summary`, `novel_route_semantic_review_queue`, `contract_issue_01_review_queue`, `failures[]`

## Running Unit Tests

```bash
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/runner -p "test_*.py" -v
```
