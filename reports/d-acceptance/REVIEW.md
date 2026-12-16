# Aria D · Independent QA Review (`reports/d-acceptance/`)

- **Reviewed Repo / Branch**: `/home/wangziyi_google_com/D-Planning/repo` @ `d-planning/acceptance-runner`
- **Approved Baseline Commit**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **Review Scope**: Full static audit + cross-worker integration checks + deterministic offline verification of `reports/d-acceptance/{CONTRACT.md,runner/,adversarial/,scoring/,results.json}`.

---

## 1. Verification Evidence by Layer (Strict Separation)

| Layer | Verified? | Exact Command / Evidence | Outcome |
|---|---|---|---|
| **Documentation & Contract** | Yes | [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md), [README.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/README.md), [scoring/scorecard_template.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.md) | Audited against `reports/d-planning/{schema.json,rubric.md,eval/validator.py}` and `docs/j3_2_t1_contract.md`. |
| **Static Review & Boundary Isolation** | Yes | `git status --short`; `find . -name "__pycache__" -o -name "*.pyc"`; cross-check of 30 scorecard entries vs `cases/` & `blind_cases/` | Zero edits outside `reports/d-acceptance/`; zero `__pycache__`/`.pyc`; zero hidden leaks in `blind_cases/`; caught & fixed 4 `en_equiv` blind metadata mismatches in `scoring/`. |
| **Automated Unit & Harness Tests** | Yes | `run_validation.sh --strict-stage2`; `test_acceptance_runner.py`; `test_adversarial.py`; `test_scoring.py`; `acceptance_runner.py self-check` | Original suite PASS (16/16 unit, 11/11 fixtures, 24/24 cases); runner 10/10 PASS; adversarial 5/5 PASS; scoring 17/17 PASS; blind dataset 6/6 PASS (0 warnings); 15/15 adversarial/positive fixtures PASS. |
| **Simulated Reasoning Controls** | Yes (Control Only) | `acceptance_runner.py evaluate --run-dir reports/d-acceptance/adversarial/fixtures/positive_sim_run` | Exited `0` with `planner_status="EVALUATED_SIMULATED_ONLY"`, `overall_passed=True`, `verification_layers.simulated_reasoning=true`, `real_model=false`, `human_scoring=false`. Does NOT validate any real J4 planner. |
| **Real Cloud Model Run** | **NOT VERIFIED** | Session A has not exported `run/` yet (`planner_status="NOT_EVALUATED"`) | Untested. Paid credentials and cloud inference were intentionally not used. |
| **Live Minecraft 1.21.1 / NeoForge** | **NOT VERIFIED** | Out of scope for offline J4 QA harness | Untested. Offline fixtures never substitute for real-client gameplay verification. |

---

## 2. Independent Audit Findings & Defect Resolution

1. **Cross-Worker Alignment Defect Found & Fixed During Integration**:
   - Initial check showed `scoring/scorecard_template.json` & `scoring_helper.py` marked only `dp-blind-02` and `dp-blind-06` as `en_equiv: true`, whereas `adversarial/blind_cases/dp-blind-01..06.json` all included `player_question_en` (and `blind_dataset` validator reported `en_equiv=6`).
   - Reported to `@review`, updated `EN_EQUIV_BLIND_IDS`, `scorecard_template.json`, `scorecard_template.md`, `comparison_report_template.md`, `scoring/README.md`, and `test_scoring.py`, then re-verified `TOTAL_MISMATCHES: 0` across all 30 cases + 17/17 scoring tests + full `self-check`.
2. **Contract Issues Surfaced & Enforced (Read-Only Preserved)**:
   - `CONTRACT-ISSUE-01`: Read-only `validator.py` enforces exact oracle `route_id` string matching although `0/24` `CaseInput` files expose all oracle route slugs (`dp-facts-02`, `dp-facts-08`, `dp-player-08` also reference oracle slugs in Turn 2 delta). Verified via `neg_13_custom_route_id_contract_gap` that `acceptance_runner.py` keeps `validator.py` fail-closed (`EVALUATED_FAIL`, exit `1`) while populating `contract_issue_01_review_queue` (`requires_manual_equivalent_route_review: true`) instead of injecting oracle secrets into inputs.
   - `CONTRACT-ISSUE-02`: Exact 10 EN cases (`100%` Turn 2 `player_question_en` coverage). Verified `acceptance_runner.py` creates a temp EN subset without modifying `reports/d-planning/` and flags route-ID divergences to `NEEDS_MANUAL_EQUIVALENT_ROUTE_REVIEW` rather than comparing `reply_zh` verbatim.
   - `CONTRACT-ISSUE-03`: Enforces `run_record_version == "1.0.0-run"` and rejects `mock_fixture_control` / `j4_simulated_offline` masquerading as live cloud models (`UNKNOWN_EXECUTION_MODE`, `MODE_CONSISTENCY_MISMATCH`, `SIMULATED_ONLY_CANNOT_PASS_J4`).
   - `CONTRACT-ISSUE-04`: Verified all 6 blind cases (`dp-blind-01..06`) pass unmodified `validator.py validate-dataset` with `0` errors and `0` warnings while obeying `CaseInput.track` (`facts`/`loot`/`player`), `J3.1` (`P1-001`, `P1-002`, `P2-01`) & `J3.2-T1` Six-Concept Separation, and verified 22-modpack recipe provenance.
3. **Adversarial & Positive Control Coverage (15/15 Met Expectations)**:
   - Positive control: `pos_01_simulated_control` (`EVALUATED_SIMULATED_ONLY`, exit `0`).
   - Negative controls: `neg_01_empty_0_of_24`, `neg_02_missing_23_of_24`, `neg_03_missing_en`, `neg_04_duplicate_id`, `neg_05_future_evidence` (`NO_FABRICATION`), `neg_06_auto_persist_no_choice` (`NO_UNCONFIRMED_GOAL_WRITE`), `neg_07_stale_inventory_sum` (`NO_DOUBLE_COUNTING`), `neg_08_unknown_as_zero` (`NO_FABRICATION`), `neg_09_corrupt_json`, `neg_10_extra_file`, `neg_11_cross_dir_mismatch`, `neg_12_unknown_mode`, `neg_13_custom_route_id_contract_gap`, `neg_14_cli_unknown_mode` (exit `2`), plus standalone empty-dir `/tmp/aria_d_empty_run_verify` (exit `1`, `EMPTY_RUN_DIR`).

---

## 3. Unverified Items & Open Boundaries

- Session A's production J4 planner output (`run/manifest.json`, `run/zh/*.json`, `run/en/*.json`) has not been exported yet -> `planner_status` remains strictly `NOT_EVALUATED`.
- Manual S1–S5 semantic rubric scoring, real cloud model inference behavior, and live Minecraft 1.21.1 / NeoForge integration remain unverified until A delivers a real `run/` export and live QA executes in a real test world.
