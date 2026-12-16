# Aria J4 Acceptance & QA Comparison Report Template

> **Mandatory Boundary Notice**:
> - **Simulated runs (`mock_fixture_control`, `j4_simulated_offline`) and offline fixtures MUST NEVER be reported as a J4 overall `PASS` or player-experience `PASS`.**
> - Offline mechanical checks (`structural_pass = true`) verify schema, citations, inventory epistemology, goal-write discipline, and zero background cloud calls — they do **not** prove live MC 1.21.1 NeoForge runtime behavior or real cloud model quality.
> - Only a `j4_live_model` run that passes **all four layers** (`structural_pass = true`, `real_model = true`, `human_scoring = true`) with `0` Critical Gate violations, mean S1–S5 weighted score $\ge 20.0 / 25.0$, every dimension $\ge 3$, and `100%` multi-turn & ZH/EN equivalence may be reported as `EVALUATED_PASS`.

---

## 1. Four-Layer Verification Badge Matrix

| Layer | Field | Status (`PASS` / `FAIL` / `ACTIVE` / `PENDING` / `N/A`) | Execution / Evidence Source | Hard Constraint |
|---|---|---|---|---|
| **Layer 1: Structural & Mechanical** | `structural_pass` | `<true \| false \| null>` | `acceptance_runner.py evaluate` + `validator.py` | Must be `true` (`0` intake, schema, gate, or cross-lang structural failures) |
| **Layer 2: Simulated / Offline Control** | `simulated_reasoning` | `<true \| false>` | `mock_fixture_control` or `j4_simulated_offline` | If `true` and `real_model == false`, capped at `EVALUATED_SIMULATED_ONLY` (`SIMULATED_ONLY_CANNOT_PASS_J4`) |
| **Layer 3: Real Cloud Model** | `real_model` | `<true \| false>` | `execution_mode == "j4_live_model"` & `is_real_cloud_model == true` | Required (`true`) for any J4 pass eligibility |
| **Layer 4: Human Semantic QA** | `human_scoring` | `<true \| false>` | `scoring_helper.py evaluate-scorecard` (`keyword_heuristic_used == false`) | Required (`true`) with non-empty `reviewer_id` & per-case `rationale` |

- **Final `planner_status`**: `<NOT_EVALUATED | EVALUATED_SIMULATED_ONLY | EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW | EVALUATED_FAIL | EVALUATED_PASS>`
- **J4 Overall Pass Eligible?**: `<YES | NO — reason>`

---

## 2. Run Summary & Run-over-Run Comparison

| Metric | Baseline Run (`<baseline_id>`) | Candidate Run (`<candidate_id>`) | Delta | Threshold / Requirement |
|---|---|---|---|---|
| `execution_mode` | | | — | `j4_live_model` required for J4 pass |
| `planner_mode` | | | — | `j4_candidate` |
| ZH Mechanical Pass (`24` frozen) | `/ 24` | `/ 24` | | `24 / 24` (or `CI-01` isolated) |
| EN Mechanical Pass (`10` frozen) | `/ 10` | `/ 10` | | `10 / 10` (or `CI-01` isolated) |
| Blind QA Pass (`6` blind) | `/ 6` | `/ 6` | | `6 / 6` |
| Critical Gate Violations | | | | `0` (`critical_gates_max == 0`) |
| Mean Weighted S1–S5 Score | `/ 25.0` | `/ 25.0` | | `>= 20.0` |
| Minimum Single Dimension (`S1..S5`) | | | | `>= 3` on every scored case |
| Multi-turn Transition Accuracy | `%` | `%` | | `100%` (`1.0`) |
| ZH/EN Equivalence Pass Rate | `/ 16` | `/ 16` | | `100%` |
| `CONTRACT-ISSUE-01` Adjudicated | `/ queued` | `/ queued` | | `0` unresolved `PENDING` |

### Regression & Improvement Highlights
- **Improvements**:
  - `<case_id>: ...`
- **Regressions**:
  - `<case_id>: ...`

---

## 3. ZH vs EN Per-Case Comparison Table

> **Zero Verbatim String Equality Requirement**: `reply_zh` and `proposed_routes[].route_id` do NOT require verbatim text identity across ZH and EN runs. Failures trigger only on structural divergences (`ZH_EN_TURN_COUNT_MISMATCH`, `ZH_EN_CLOUD_CALLS_MISMATCH`, `ZH_EN_STATE_MISMATCH`, `ZH_EN_INVENTORY_MISMATCH`, `ZH_EN_EVIDENCE_MISMATCH`, `ZH_EN_WORLD_ACTION_MISMATCH`) or manual semantic equivalence rejection.

| Case ID | Suite | Turn & State Match | Cloud & Action Match | Inventory & Evidence Match | Route ID Status (`EXACT_MATCH` / `NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW`) | Manual Route & Prose Equivalence Verdict | Notes |
|---|---|---|---|---|---|---|---|
| `dp-facts-01` | `frozen_24` | | | | | | |
| `dp-facts-03` | `frozen_24` | | | | | | |
| `dp-facts-05` | `frozen_24` | | | | | | |
| `dp-loot-01` | `frozen_24` | | | | | | |
| `dp-loot-04` | `frozen_24` | | | | | | |
| `dp-loot-08` | `frozen_24` | | | | | | |
| `dp-player-01` | `frozen_24` | | | | | | |
| `dp-player-02` | `frozen_24` | | | | | | |
| `dp-player-04` | `frozen_24` | | | | | | |
| `dp-player-08` | `frozen_24` | | | | | | |
| `dp-blind-01` | `blind` | | | | | | |
| `dp-blind-02` | `blind` | | | | | | |
| `dp-blind-03` | `blind` | | | | | | |
| `dp-blind-04` | `blind` | | | | | | |
| `dp-blind-05` | `blind` | | | | | | |
| `dp-blind-06` | `blind` | | | | | | |

---

## 4. Error Taxonomy Breakdown

| Taxonomy Category | Error / Gate Code | Count (Baseline) | Count (Candidate) | Affected Case IDs | Severity / Disposition |
|---|---|---|---|---|---|
| **Critical Gate** (`G-FAB`..`G-PREF`) | | | | | `critical_gate` (blocks pass) |
| **Intake / Mechanical** | | | | | `blocker` / `major_error` |
| **`CONTRACT-ISSUE-01` Queue** | `UNKNOWN_PROPOSED_ROUTE_ID` / `INVALID_ROUTE_SET` | | | | Manual equivalence adjudication |
| **ZH-vs-EN Consistency** | `ZH_EN_*_MISMATCH` | | | | `major_error` / `critical_gate` |
| **S1–S5 Semantic Deductions** | `S1_*`..`S5_*` | | | | Rubric deduction / floor check |

---

## 5. Sign-Off & Next Runnable Step

- **Reviewer**: `<reviewer_id>`
- **Scorecard Artifact**: `<path/to/filled_scorecard.json>`
- **Runner Results Artifact**: `<path/to/results.json>`
- **Remaining User / Integration Actions**:
  - `<e.g., Live MC 1.21.1 NeoForge in-game verification & real cloud model run if simulated-only>`
