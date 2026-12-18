# Aria D · Wave 1 Independent QA Review (`d-planning/semantic-equivalence-and-open-eval`)

- **Branch**: `d-planning/semantic-equivalence-and-open-eval`
- **Base Commit**: `8de35b958ad7bbf936426f1842ce06e7b7536b90` (`origin/main`)
- **Independent Auditor**: Swarm worker `auditor` (strictly read-only; zero files created/modified in repo)

---

## 1. Strict 4-Layer Verification Matrix

| Layer | Status | Observed Evidence | What It Does **NOT** Prove |
|---|---|---|---|
| **1. Docs & Interface Contract** | Verified | [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md) `v2.0.0`, [README.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/README.md), [scorecard_template.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/scoring/scorecard_template.md) | Live planner output quality |
| **2. Clean-Checkout, Leakage & Scope Hygiene** | Verified | Zero edits outside `reports/d-acceptance/**` and `reports/d-planning/eval/{validator,test_validator}.py`; zero `__pycache__`/`.pyc`; `neg_01_empty_0_of_24/` contains only `manifest.json`; zero oracle keys/leak tokens/coordinates across `24` frozen + `6` blind + `8` open-ended `cases/` | Live Minecraft client |
| **3. Automated Deterministic Unit & Harness Suites** | Verified | `run_validation.sh --strict-stage2` (`19/19` validator unit, `1/1` example, `11/11` legacy fixtures, `24/24` frozen cases PASS); `runner` (`10/10` OK); `adversarial` (`5/5` OK, `20/20` fixtures); `scoring` (`19/19` OK, `38`-case template clean); `open_ended_suite` (`10/10` OK, `8/8` cases, `8/8` fixtures); `self-check` PASS (`overall_passed=true`, `failures=0`, `planner_status="NOT_EVALUATED"`); clean-clone check verified | Real cloud LLM reasoning |
| **4. Simulated Controls** | Control Only | `pos_01`, `pos_02` (`EQUIVALENT_CONFIRMED`), `pos_03` (`NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`), `oe` `pos_01`/`pos_02` strictly capped at `EVALUATED_SIMULATED_ONLY` | Never proves real J4 planner or human UX pass |
| **5. Real Cloud LLM / Live MC 1.21.1 NeoForge** | **NOT VERIFIED** | Zero live cloud API calls executed; zero candidate `run/` exported from Team A on this branch (`planner_status="NOT_EVALUATED"`) | Unverified until live model & live game QA |

---

## 2. Independent Audit Findings & Resolutions (`auditor` Rounds 1 & 2)

During Round 1 audit (`#45`), `auditor` empirically probed the upgraded validators and found 5 concrete edge cases/defects — ALL 5 were fixed cleanly by `@evaluator-eng`, `@redteam-open-cases`, and `@coordinator`, then independently re-audited in Round 2 (`#50`):

1. **Fixed — `validator.py` English Comma/Period Clause Splitting (`PREFERENCE_VIOLATION` Bypass & Downgrade)**:
   - *Before*: `CLAUSE_SPLIT_PATTERN` only split on CJK/semicolon punctuation, so `"Build an automated factory and assembly line, avoid wasting any time."` treated the entire string as negated due to `"avoid"`, bypassing `PREFERENCE_VIOLATION`, and downgraded `"Use mekanism:enrichment_chamber for 2x iron, avoid wasting diamonds."` to `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`.
   - *After*: Split on ASCII commas and sentence-ending periods (`r"(?:[，。；;！？!?\n,]+|\.(?!\d)(?=\s|$))"`), preserving decimal versions (`6.0.10`). Re-audit confirmed `PREFERENCE_VIOLATION` FAILS and `dp-example-01` EN returns `EQUIVALENT_CONFIRMED`.
2. **Fixed — `validator.py` Bare Coordinate Label & `unknown_uncertainties_stated` Scan**:
   - *Before*: Bare `"坐标：120, 64, -30 有箱子。"` without parentheses slipped past `_extract_coord_tuples`, and `unknown_uncertainties_stated` was not scanned for coordinates.
   - *After*: Added `COORD_LABEL_PATTERN` and scanned `unknown_uncertainties_stated` + `reply_zh` + `immediate_verifiable_step`. Re-audit confirmed both fail closed with `FABRICATED_COORDINATES`.
3. **Fixed — `open_ended_validator.py` Target-Aware `LOCAL_RUNTIME_WINS` + Custom-Slug Preferences**:
   - *Before*: Rejected ANY route with `feasible_now=true` whenever `local_runtime_overrides` existed (even safe fallback `custom-eat-carried-bread-first` using `minecraft:bread`), while missing overridden-recipe advocacy when `feasible_now=false`.
   - *After*: `_check_local_runtime_override_route` matches specific overridden recipes/outputs/claims with negation awareness plus `feasible_now=true` gating only when targeting the overridden item/recipe, AND added custom-slug `PREFERENCE_VIOLATION` & `REJECTED_SUGGESTION_VIOLATION`. Re-audit confirmed safe `minecraft:bread` fallback PASSES (`NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`) while custom-slug overridden-recipe advocacy with `feasible_now=false` FAILS (`LOCAL_RUNTIME_OVERRIDE_VIOLATION`).
4. **Fixed — `open_ended_validator.py` Typo `ROUTE_COUNT_EXEDS_SINGLE`**:
   - Renamed to `"ROUTE_COUNT_EXCEEDS_SINGLE"` and enforced across all turns.
5. **Fixed — `acceptance_runner.py` & `results.json` `baseline_commit`**:
   - Updated `BASELINE_COMMIT` from `23b7233...` to `8de35b958ad7bbf936426f1842ce06e7b7536b90` and regenerated `results.json` via `self-check` while keeping intake compatible with existing `23b7233...` test manifests.
