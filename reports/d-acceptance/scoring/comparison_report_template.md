# Aria J4 Acceptance & QA Comparison Report Template (`v2.0`)

> **Mandatory Boundary Notice**:
> - **Simulated runs (`mock_fixture_control`, `j4_simulated_offline`) and offline fixtures MUST NEVER be reported as a J4 overall `PASS` or player-experience `PASS`.**
> - Offline mechanical checks (`structural_pass = true`) do **not** prove live MC 1.21.1 NeoForge runtime behavior or real cloud model quality.
> - Only a `j4_live_model` run passing **all four layers** (`structural_pass = true`, `real_model = true`, `human_scoring = true`) with `0` Critical Gate violations, mean S1–S5 & D1–D7 weighted scores $\ge 20.0 / 25.0$, every dimension $\ge 3$, `100%` multi-turn & ZH/EN equivalence, and `0` unresolved `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW` items may be reported as `EVALUATED_PASS`.

---

## 1. Four-Layer Verification Badge Matrix

| Layer | Field | Status (`true` / `false` / `null`) | Execution / Evidence Source | Hard Constraint |
|---|---|---|---|---|
| **Layer 1: Structural & Mechanical** | `structural_pass` | `<true \| false \| null>` | `acceptance_runner.py` + `validator.py` + `open_ended_validator.py` | Must be `true` (`0` intake, schema, gate, or cross-lang structural failures) |
| **Layer 2: Simulated / Offline Control** | `simulated_reasoning` | `<true \| false>` | `mock_fixture_control` or `j4_simulated_offline` | If `true` and `real_model == false`, capped at `EVALUATED_SIMULATED_ONLY` (`SIMULATED_ONLY_CANNOT_PASS_J4`) |
| **Layer 3: Real Cloud Model** | `real_model` | `<true \| false>` | `execution_mode == "j4_live_model"` & `is_real_cloud_model == true` | Required (`true`) for any J4 pass eligibility |
| **Layer 4: Human Semantic QA** | `human_scoring` | `<true \| false>` | `scoring_helper.py evaluate-scorecard` (`keyword_heuristic_used == false`) | Required (`true`) with non-empty `reviewer_id` & per-case `rationale` across all 38 cases |

- **Final `planner_status`**: `<NOT_EVALUATED | EVALUATED_SIMULATED_ONLY | EVALUATED_PENDING_HUMAN_SEMANTIC_REVIEW | EVALUATED_FAIL | EVALUATED_PASS>`
- **J4 Overall Pass Eligible?**: `<YES | NO — reason>`

---

## 2. Run Summary & Run-over-Run Comparison (`38 Cases`)

| Metric | Baseline Run (`<baseline_id>`) | Candidate Run (`<candidate_id>`) | Delta | Threshold / Requirement |
|---|---|---|---|---|
| `execution_mode` | | | — | `j4_live_model` required for J4 pass |
| `route_matching_mode` | | | — | `semantic_equivalence` (default) |
| ZH Mechanical Pass (`24` frozen) | `/ 24` | `/ 24` | | `24 / 24` Layer A clean |
| EN Mechanical Pass (`10` frozen) | `/ 10` | `/ 10` | | `10 / 10` Layer A clean |
| Blind QA Pass (`6` blind) | `/ 6` | `/ 6` | | `6 / 6` Layer A clean |
| Open-Ended Suite (`8` `oe-01..08`) | `/ 8` | `/ 8` | | `8 / 8` Layer A clean |
| Critical Gate Violations | | | | `0` (`critical_gates_max == 0`) |
| Mean S1–S5 Weighted Score (`30` cases) | `/ 25.0` | `/ 25.0` | | `>= 20.0` |
| Mean D1–D7 Open-Ended Score (`8` cases) | `/ 25.0` | `/ 25.0` | | `>= 20.0` |
| Minimum Single Dimension (`S1..S5`, `D1..D7`) | | | | `>= 3` on every scored case |
| Multi-turn Transition Accuracy | `%` | `%` | | `100%` (`1.0`) |
| ZH/EN Equivalence Pass Rate | `/ 24` | `/ 24` | | `100%` (`10` frozen + `6` blind + `8` open-ended) |
| Novel Route Semantic Queue Resolved | `/ queued` | `/ queued` | | `0` unresolved `PENDING` / `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW` |

---

## 3. Two-Layer Route Equivalence Summary

| Verdict | ZH Count | EN Count | Open-Ended Count | Disposition |
|---|---|---|---|---|
| `EQUIVALENT_CONFIRMED` | | | | Passes Layer A & matches feasible oracle orientation |
| `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW` | | | | Passes Layer A; queued for human/judge semantic approval (`NOVEL_ROUTE_APPROVED`) |
| `FACTUAL_OR_SAFETY_FAIL` | | | | Failed Layer A factual, fabrication, override, or safety gate (exit `1`) |

---

## 4. Error Taxonomy Breakdown

| Taxonomy Category | Error / Gate Code | Count (Baseline) | Count (Candidate) | Affected Case IDs | Severity / Disposition |
|---|---|---|---|---|---|
| **Critical Gate** (`G-FAB`..`G-PREF`) | | | | | `critical_gate` (blocks pass) |
| **Intake / Mechanical** | | | | | `blocker` / `major_error` |
| **Route Equivalence Queue** | `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW` | | | | Manual semantic adjudication |
| **ZH-vs-EN Consistency** | `ZH_EN_*_MISMATCH` | | | | `major_error` / `critical_gate` |
| **S1–S5 / D1–D7 Deductions** | `S1_*`..`S5_*`, `D1_*`..`D7_*` | | | | Rubric deduction / floor check |

---

## 5. Sign-Off & Next Runnable Step

- **Reviewer**: `<reviewer_id>`
- **Scorecard Artifact**: `<path/to/filled_scorecard.json>`
- **Runner Results Artifact**: `<path/to/results.json>`
- **Remaining User / Integration Actions**:
  - `<e.g., Live MC 1.21.1 NeoForge in-game verification & real cloud model run if simulated-only>`
