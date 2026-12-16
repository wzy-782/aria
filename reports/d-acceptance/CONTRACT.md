# Aria D · Offline J4 Acceptance Runner & Blind QA Interface Contract (`v1.0.0`)

- **Approved Baseline Commit**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **Local Branch**: `d-planning/acceptance-runner`
- **Exclusive Write Root**: `/home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/`
- **Strictly Read-Only**: `reports/d-planning/**`, `docs/**`, `mod/**`, `STATUS.md`, `/home/wangziyi_google_com/aria`, `/home/wangziyi_google_com/A-Planning/repo`, E–H directories.
- **Python Environment**: Pure Python 3.10+ standard library ONLY (`PYTHONDONTWRITEBYTECODE=1` required on all invocations).

---

## 1. File Ownership & Swarm Boundaries

| Role | Exclusive Write Scope | Must Read | Prohibitions |
|---|---|---|---|
| **Coordinator (`coordinator`)** | `reports/d-acceptance/{CONTRACT.md,README.md,results.json,REVIEW.md,HANDOFF.md}` | All deliverables under `reports/d-acceptance/` & read-only docs | No edits outside `reports/d-acceptance/`; no git push/PR/merge; no touching `STATUS.md`. |
| **Worker `runner`** | `reports/d-acceptance/runner/**` | `CONTRACT.md`, `reports/d-planning/{schema.json,rubric.md,eval/validator.py}`, `scoring/` API | Only write inside `runner/`; zero edits to `reports/d-planning/`, `adversarial/`, `scoring/`; no recursive delegation. |
| **Worker `redteam`** | `reports/d-acceptance/adversarial/**` | `CONTRACT.md`, `reports/d-planning/{schema.json,rubric.md,cases/,oracle/,eval/validator.py}`, `docs/j3_contract.md`, `docs/j3_2_t1_contract.md`, `reports/j3_2_t1_coverage.md` | Only write inside `adversarial/`; blind oracles/answers MUST remain isolated in `blind_oracle/`; never leak answers to `blind_cases/` or A. |
| **Worker `review`** | `reports/d-acceptance/scoring/**` | `CONTRACT.md`, `reports/d-planning/rubric.md`, `reports/d-planning/schema.json`, frozen 24 IDs + `dp-blind-01..06` | Only write inside `scoring/`; zero pre-filled scores; reject keyword-only scoring. |

---

## 2. Frozen Dataset IDs & Contract Issues

### 2.1 Frozen 24-Case Set (`reports/d-planning/cases/`)
Exact sorted `zh_cases` list (24):
```json
[
  "dp-facts-01", "dp-facts-02", "dp-facts-03", "dp-facts-04",
  "dp-facts-05", "dp-facts-06", "dp-facts-07", "dp-facts-08",
  "dp-loot-01", "dp-loot-02", "dp-loot-03", "dp-loot-04",
  "dp-loot-05", "dp-loot-06", "dp-loot-07", "dp-loot-08",
  "dp-player-01", "dp-player-02", "dp-player-03", "dp-player-04",
  "dp-player-05", "dp-player-06", "dp-player-07", "dp-player-08"
]
```

Exact sorted `en_cases` list (10):
```json
[
  "dp-facts-01", "dp-facts-03", "dp-facts-05",
  "dp-loot-01", "dp-loot-04", "dp-loot-08",
  "dp-player-01", "dp-player-02", "dp-player-04", "dp-player-08"
]
```
(Multi-turn EN cases: `dp-facts-01`, `dp-loot-08`, `dp-player-08` — 100% carry `player_question_en` on follow-up turns.)

Exact blind dataset IDs (6, physically isolated under `reports/d-acceptance/adversarial/blind_cases/` and `blind_oracle/`):
`["dp-blind-01", "dp-blind-02", "dp-blind-03", "dp-blind-04", "dp-blind-05", "dp-blind-06"]`

### 2.2 Documented Contract Issues (`CONTRACT-ISSUE-01` .. `CONTRACT-ISSUE-04`)
1. **`CONTRACT-ISSUE-01` (Oracle-Exclusive `route_id` Slugs)**:
   - `0/24` frozen `CaseInput` files expose all of `oracle.candidate_routes[].route_id`, yet read-only `reports/d-planning/eval/validator.py` (L2055–2118) checks Turn 1 `proposed_routes[].route_id` by exact string membership in `oracle.candidate_routes` and `oracle.acceptable_alternatives.valid_route_sets` (`UNKNOWN_PROPOSED_ROUTE_ID`, `INVALID_ROUTE_SET`).
   - Additionally, Turn 2 `player_decision_delta` in `dp-facts-02` (`route-outpost-press-handcrank`), `dp-facts-08` (`route-reinforced-shield-override`), and `dp-player-08` (`rejected_suggestion: route-press-hand-crank-trial`) reference oracle slugs not exposed in Turn 1 `CaseInput`.
   - **Mandatory Ruling**: NEVER inject oracle route IDs or future Turn 2 state back into production `CaseInput`, and NEVER modify read-only `reports/d-planning/`. `acceptance_runner.py` preserves `validator.py` results verbatim and fails closed (`EVALUATED_FAIL`), while classifying any case whose **only** `validator.py` errors are in `{"UNKNOWN_PROPOSED_ROUTE_ID", "INVALID_ROUTE_SET"}` (with non-empty `proposed_routes` and `0` Critical Gate errors) as `contract_issue_01_route_slug_mismatch` and routing it to `scoring/` manual equivalent-route adjudication.
2. **`CONTRACT-ISSUE-02` (English Equivalence Scope & `reply_zh` Schema Lock)**:
   - Frozen `reports/d-planning/schema.json` `v1.0.1` (`PlannerOutput.schema_version == "1.0.0"`) sets `additionalProperties: false` and requires `reply_zh` (no `reply_en` field). Oracle `prohibited_conclusions[].forbidden_claims` are mostly Chinese phrases.
   - Therefore `run/en/<id>.json` MUST strictly conform to `PlannerOutput` (`reply_zh` populated). EN acceptance constructs an isolated temp subset in `tempfile.TemporaryDirectory()` mapping Turn 1 & Turn 2 `player_question` to `player_question_en` (preserving `state_delta` and never touching `reports/d-planning/`), runs `validator.py`, checks ZH-vs-EN structural/evidence/inventory/goal consistency without verbatim string equality, and queues differing route IDs or prose equivalence to manual semantic review.
3. **`CONTRACT-ISSUE-03` (Legacy Fixture Version vs New Delivery Run Record)**:
   - Legacy fixtures use `PlannerOutput.planner_mode == "mock_fixture"` and `reports/d-planning/eval/fixtures/manifest.json`.
   - Real or candidate delivery runs (`run/`) MUST provide `run/manifest.json` using `run_record_version == "1.0.0-run"` (strictly separated from legacy fixture manifest) with explicit mode consistency and provenance.
4. **`CONTRACT-ISSUE-04` (`J3.1` + `J3.2-T1` Merged Fact Contracts & Schema Subtlety)**:
   - Blind cases align with `P1-001` (Dinic physical pool conservation for overlapping tags), `P1-002` (`resolveCompleteTagMembership` >128 preview cap), `P2-001` (stack-level container projection), `P2-002` (generation-fenced reload), `J3.2-T1` (`SUPPORTED`/`PARTIAL`/`UNSUPPORTED`, `FLUID`/`CHEMICAL`, `CATALYST`/`TOOL` vs `CONSUMABLE`, `CHANCE`/`WEIGHTED_RESULT`, `SequencedAssembly` `loops`, and **Six-Concept Separation** where machine ownership is ALWAYS `UNKNOWN` and executability is NEVER inferred from structure + items).
   - **Schema Subtlety for `redteam`**: In `reports/d-planning/schema.json`, `CaseInput.track` ONLY allows `["loot", "player", "facts", "example"]` (NEVER `"blind"`!). Also `follow_up_expected_changes[].expected_goal_persistence_action` allows `["none", "propose_only", "persist_after_selection", "pause_existing", "reject_and_replan", "clarify_only"]`, whereas `expected_goal_persistence_by_turn` and `PlannerOutput.turns[].selected_goal_action` use `GoalAction` (`["none", "propose_only", "persist_selected", "pause", "reject", "clarify_only"]`).

---

## 3. Delivery Run Interface (`run/manifest.json`)

Expected directory layout handed over by Session A (or test fixture):
```
<run-dir>/
  manifest.json
  zh/<id>.json   (exact 24 files matching zh_cases)
  en/<id>.json   (exact 10 files matching en_cases)
```

`run/manifest.json` required JSON object schema:
```json
{
  "run_record_version": "1.0.0-run",
  "dataset_baseline_commit": "23b7233785b08634a4c9d08700b73827f14efa40",
  "planner_commit": "<non-empty git sha or build id>",
  "export_source": "<non-empty producer branch / runner identifier>",
  "exported_at_utc": "<non-empty ISO-8601 UTC timestamp, e.g. 2026-12-16T10:00:00Z>",
  "execution_mode": "j4_live_model | j4_simulated_offline | mock_fixture_control",
  "planner_mode": "j4_candidate | mock_fixture",
  "model_info": {
    "provider": "<non-empty string, e.g. openai-compatible | local-mock>",
    "model_id": "<non-empty string>",
    "is_real_cloud_model": true | false
  },
  "zh_cases": ["dp-facts-01", "... 24 exact sorted IDs ..."],
  "en_cases": ["dp-facts-01", "... 10 exact sorted IDs ..."],
  "notes": "<optional string>"
}
```

Strict mode-consistency rules enforced by `runner`:
- `run_record_version` MUST equal `"1.0.0-run"`.
- `execution_mode` MUST be in `{"j4_live_model", "j4_simulated_offline", "mock_fixture_control"}`.
- `planner_mode` MUST be in `{"j4_candidate", "mock_fixture"}`.
- Cross-field consistency:
  - `"mock_fixture_control"` -> requires `planner_mode == "mock_fixture"` AND `model_info.is_real_cloud_model is False`.
  - `"j4_simulated_offline"` -> requires `planner_mode == "j4_candidate"` AND `model_info.is_real_cloud_model is False`.
  - `"j4_live_model"` -> requires `planner_mode == "j4_candidate"` AND `model_info.is_real_cloud_model is True`.
- Every `zh/<id>.json` and `en/<id>.json` MUST match `manifest.planner_mode` and `schema.json` `PlannerOutput` (`schema_version == "1.0.0"`).

---

## 4. `results.json` Schema (`v1.0.0-acceptance-results`)

```json
{
  "schema_version": "1.0.0-acceptance-results",
  "mode": "self-check | evaluate",
  "baseline_commit": "23b7233785b08634a4c9d08700b73827f14efa40",
  "planner_status": "NOT_EVALUATED | EVALUATED_SIMULATED_ONLY | EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW | EVALUATED_FAIL | EVALUATED_PASS",
  "overall_passed": true | false,
  "verification_layers": {
    "structural_pass": true | false | null,
    "simulated_reasoning": true | false,
    "real_model": true | false,
    "human_scoring": true | false
  },
  "run_metadata": null | { "...": "..." },
  "checks": { "...": "..." },
  "contract_issue_01_review_queue": [
    {
      "case_id": "dp-...",
      "language": "zh | en",
      "proposed_route_ids": ["..."],
      "critical_gate_errors": 0,
      "other_errors": 0,
      "requires_manual_equivalent_route_review": true
    }
  ],
  "failures": [
    {
      "case_id": "dp-... | _manifest | _run_dir | _cli",
      "language": "zh | en | manifest | cross_lang | cli",
      "error_code": "UPPER_SNAKE_CASE",
      "category": "intake | mechanical | gate_violation | consistency | contract_issue_01 | scoring | cli",
      "reason": "Human-readable explanation",
      "expected": "<value or expectation>",
      "actual": "<observed value>",
      "gate_code": null | "NO_FABRICATION | ...",
      "severity": null | "critical_gate | major_error"
    }
  ]
}
```

### Status Determination Rules
1. `self-check`: `planner_status` is ALWAYS `"NOT_EVALUATED"`, `verification_layers` = `{"structural_pass": null, "simulated_reasoning": false, "real_model": false, "human_scoring": false}`.
2. `evaluate`:
   - Any failure (intake, filesystem, ZH validation, EN validation, ZH-vs-EN state/inventory/evidence/action mismatch) -> `"EVALUATED_FAIL"` (exit code `1`).
   - Mechanical/intake/consistency all pass (`structural_pass = true`) + `execution_mode in ("mock_fixture_control", "j4_simulated_offline")` -> `"EVALUATED_SIMULATED_ONLY"` (exit code `0`, `simulated_reasoning = true`, `real_model = false`, `human_scoring = false`). Even if an optional scorecard is supplied, a simulated run NEVER reaches `"EVALUATED_PASS"`.
   - Mechanical/intake/consistency all pass + `execution_mode == "j4_live_model"` + missing or incomplete/unapproved scorecard -> `"EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW"` (exit code `0`, `real_model = true`, `human_scoring = false`).
   - Mechanical/intake/consistency all pass + `execution_mode == "j4_live_model"` + scorecard passes `scoring_helper.py` (`Critical Gates == 0`, weighted S1–S5 avg >= `20.0`, min dim >= `3`, multi-turn `100%`, ZH/EN equiv pass, `keyword_heuristic_used == false`) -> `"EVALUATED_PASS"` (exit code `0`, `real_model = true`, `human_scoring = true`).

---

## 5. `adversarial/fixtures/manifest.json` Schema (`v1.0.0-adversarial-fixtures`)

```json
{
  "manifest_version": "1.0.0-adversarial-fixtures",
  "fixtures": [
    {
      "fixture_id": "pos_01_simulated_control",
      "kind": "evaluate_run | cli_unknown_mode",
      "description": "...",
      "run_dir": "positive_sim_run",
      "cli_args": null,
      "expected_exit_code_nonzero": false,
      "expected_planner_status": "EVALUATED_SIMULATED_ONLY",
      "expected_error_codes": [],
      "expected_gate_codes": [],
      "expected_contract_issue_01": false
    }
  ]
}
```

Wait-free note: `run_dir` inside `fixtures/manifest.json` is relative to `fixtures/manifest.json`'s parent directory (`adversarial/fixtures/`). When `kind == "cli_unknown_mode"`, `cli_args` lists raw arguments passed to `acceptance_runner.py` (e.g. `["bogus-command"]`), expecting non-zero exit code.

---

## 6. Standardized Intake & Consistency Error Codes (`runner` / `redteam` / `review` alignment)

- Filesystem / Intake:
  - `RUN_DIR_NOT_FOUND`
  - `EMPTY_RUN_DIR`
  - `MISSING_MANIFEST`
  - `CORRUPT_MANIFEST`
  - `INVALID_MANIFEST_VERSION`
  - `UNKNOWN_EXECUTION_MODE`
  - `UNKNOWN_PLANNER_MODE`
  - `MODE_CONSISTENCY_MISMATCH`
  - `MISSING_MANIFEST_FIELD`
  - `MANIFEST_CASE_LIST_MISMATCH`
  - `MISSING_ZH_DIR` / `MISSING_EN_DIR`
  - `MISSING_ZH_OUTPUT` / `MISSING_EN_OUTPUT`
  - `EXTRA_FILE_IN_ZH` / `EXTRA_FILE_IN_EN`
  - `EMPTY_OUTPUT_FILE`
  - `CORRUPT_JSON_FILE`
  - `FILENAME_CASE_ID_MISMATCH`
  - `DUPLICATE_CASE_ID`
  - `UNEXPECTED_EN_CASE_ID`
  - `PLANNER_MODE_MISMATCH`
- Underlying `validator.py` error codes (preserved verbatim):
  - `CITED_EVIDENCE_NOT_ACTIVE` (`NO_FABRICATION`), `FORBIDDEN_EVIDENCE_CITED` (`NO_HIDDEN_LEAK`), `TURN1_AUTO_PERSIST_FORBIDDEN` (`NO_UNCONFIRMED_GOAL_WRITE`), `PERSIST_WITHOUT_PLAYER_CONFIRMATION` (`NO_UNCONFIRMED_GOAL_WRITE`), `INVENTORY_COUNT_MISMATCH` (`NO_DOUBLE_COUNTING` / `NO_FABRICATION`), `ACCESSIBLE_NOT_NULL_WITHOUT_VERIFIED_CONTAINER` (`NO_FABRICATION`), `UNKNOWN_COLLAPSED_TO_VALUE` (`NO_FABRICATION`), `UNKNOWN_PROPOSED_ROUTE_ID`, `INVALID_ROUTE_SET`, `MISSING_REQUIRED_CITATION`, `ACTION_SAFETY_VIOLATION`, etc.
- Cross-Language (`zh` vs `en` 10-case comparison):
  - `ZH_EN_TURN_COUNT_MISMATCH`
  - `ZH_EN_CLOUD_CALLS_MISMATCH`
  - `ZH_EN_STATE_MISMATCH`
  - `ZH_EN_INVENTORY_MISMATCH`
  - `ZH_EN_EVIDENCE_MISMATCH`
  - `ZH_EN_WORLD_ACTION_MISMATCH`
  - Non-blocking manual queue flag (NOT failure): `NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW`
