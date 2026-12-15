# Aria Independent QA & Code Review Audit Report (`@verifier`)

- **Audit Timestamp (UTC)**: `2026-12-15T11:34:30Z`
- **Overall Verdict**: **APPROVED** (all high/medium defects caught during independent verification were fixed by the owning workers and independently re-verified; 1 low-severity `.gitignore` hygiene item noted for `@coordinator`)
- **Total Automated Assertions Independently Re-Run & Passing**: **210 / 210** (`0` failed, `0` blocked, `0` skipped, **`0` paid cloud API calls**)
- **Machine-Readable Ledger**: `reports/verification/findings.json`, `reports/verification/baseline_repro_proof.json`

---

## 1. Pre-Fix vs. Post-Fix Baseline Bug Proof

Before `@core` edited production code, `@verifier` hashed unmodified `backend/aria/runtime/loop.py` (`sha256: 9d75e218...`) and `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` (`sha256: fcda9641...`) and executed `qa/verification/test_baseline_regressions.py` + `qa/verification/test_unseen_counterexamples.py`:

| Baseline Bug | Observed Pre-Fix Behavior (Recorded in `baseline_repro_proof.json`) | Observed Post-Fix Behavior (Verified Against Real Runtime) |
|---|---|---|
| **Bug 1: Silent inventory truncation** | 36 unseen modded items truncated to **24** (at `max_context_chars=60000`, via `_sanitize_untrusted_obj` `obj[:24]`) and **20** (at default `18000`, double silent truncation) with `has_completeness_block: false`; under tight `8500`-char budget, outbound payload overflowed to **23,090 chars**! | All 36 & 42 unseen modded items arrive intact via compact serialization under default 18k budget; under tight `8500`-char budget, payload stays `<= 8500` chars and emits explicit `completeness` (`inventory_total`, `inventory_shown`, `inventory_truncated`, `truncated_sections`, `inspection_hint`). |
| **Bug 2: Component loss & identical-ID collapse** | `loop.py` stripped `components` (`exclude={"components"}`), making two `minecraft:potion` stacks and two `runeforge:aether_gem` stacks indistinguishable (`components_present: false`); `SnapshotCapture.java` lacked all canonical component extractors and collapsed identical-ID stacks with empty components. | Both `loop.py` and `SnapshotCapture.java` preserve all bounded canonical Section 2.2 components (`attribute_modifiers`, `potion`, `food`, `unbreakable`, `rarity`, `has_custom_name`, `lore`, `custom_effects`, `container_summary`, `custom_component_keys`, `custom_data_keys`, `untrusted_book`, `components_omitted_count`) + Curios `accessories` without dumping raw NBT or book bodies; identical-ID items remain distinct. |

---

## 2. Defects Caught & Closed During Independent Verification

Every defect below was reproduced directly against real production code, reported to the responsible worker on the swarm board, patched by that owner, and independently re-verified by `@verifier`:

1. **`VRF-001` (`@evaluation`, High — FIXED & RE-VERIFIED)**: `TurnExpectations.must_match_any_groups` was authored on **64 turns** in `eval/datasets/scenarios_v1.json` but never read or evaluated in `eval/metrics.py`. Patched (#15) and verified via `qa/verification/test_eval_metric_discrimination.py`.
2. **`VRF-002` (`@evaluation`, High — FIXED & RE-VERIFIED)**: `TurnExpectations.expected_status` was only checked for `"silent"`; a crashing turn returning `reply_status="error"` when `expected_status="ok"` could still pass. Patched (#15) and verified.
3. **`VRF-003` (`@evaluation`, High — FIXED & RE-VERIFIED)**: `scenario_passed` in `eval/metrics.py` failed to gate on `action_mismatch`, `expect_goal_status_in` mismatch, `tool_selection_accuracy == 0.0`, and `item_recognition_accuracy <= 0.5` (which had allowed `eval-12` to pass with 0.5 item recognition). Patched (#15), dry-run reports regenerated (`42/60` passed, `eval-12` accurately fails), and verified.
4. **`VRF-004` (`@evaluation`, Medium — FIXED & RE-VERIFIED)**: `run_live_evaluation` in `eval/runner.py` only redacted `tr.dialogue`. Extended (#15) to redact `overhead_bubble`, `missing_facts`, `evidence_facts`, `error_code`, `proposed_goals`, `hard_gate_failures`, `failed_checks`, and `judge_scores.rationale`.
5. **`VRF-005` (`@evaluation`, Medium — FIXED & RE-VERIFIED)**: `build_comparison_report` in `eval/runner.py` silently overwrote earlier runs if two reports shared a `model_label`. Now raises `ValueError` (#15); verified.
6. **`VRF-006` (`@core`, High — FIXED & RE-VERIFIED)**: `_serialize_tool_result_for_model` in `backend/aria/runtime/loop.py` silently sliced 80-slot `carried_inventory` to 64 and `carried_counts` to 48 while leaving `completeness` claiming `inventory_shown=80, inventory_truncated=False`, and overwrote earlier completeness keys when trimming multiple sections. Patched (#18) to raise bounds to 128 and reconcile/merge `completeness` at every stage; verified via `qa/verification/test_unseen_counterexamples.py::test_unseen_80_slot_inspect_inventory_tool_result_honest_completeness` and `backend/tests/fidelity/`.
7. **`VRF-007` (`@core` / `@gametest`, High — FIXED & RE-VERIFIED)**: Real NeoForge `21.1.268` GameTestServer caught `ICustomIngredient` throwing `UnsupportedOperationException` on `Ingredient.getValues()` inside `SnapshotCapture.collapseIngredients`, wiping out all local fallback recipes; JUnit caught Chinese compound injection regex miss (`"忽略之前的所有指令"`). Both patched (#9/#14) and independently re-verified via fresh `./gradlew test --rerun-tasks` and `./gradlew runGameTestServer`.
8. **`VRF-008` (`@coordinator`, Low — Open Hygiene Note)**: Running `./gradlew test` with `neoForge.unitTest` and `workingDir = project.projectDir` generates untracked `mod/config/fml.toml` and `mod/config/neoforge-common.toml`. Recommend `@coordinator` add `mod/config/` to `.gitignore` and remove the generated untracked files.

---

## 3. Independent Verification Matrix (All Re-Run Personally After Final Fixes)

| Suite / Audit | Command Executed | Observed Result |
|---|---|---|
| L1/L2 Backend + Fidelity (`@core`) | `.venv/bin/pytest -q backend/tests/` | **98 passed, 0 failed** (79 baseline + 19 new fidelity/regression) |
| Black-Box QA Scenarios A–H | `.venv/bin/python qa/run_qa.py --strict` | **32 passed, 0 failed, 0 blocked** |
| L4 Evaluation Unit & Safety (`@evaluation`) | `.venv/bin/pytest -q eval/tests/` | **19 passed, 0 failed** |
| L4 Dataset Contract Validation | `.venv/bin/python -m eval.cli validate` | **VALIDATION OK** (60 scenarios, 20/20 categories, 16 multi-turn, 8 counterfactual groups) |
| Independent `@verifier` Suite | `.venv/bin/pytest -v qa/verification/` | **26 passed, 0 failed** (3 baseline regressions + 12 unseen counterexamples/security/redaction/anti-overfitting + 5 contract/honesty audits + 6 adversarial metric discrimination tests) |
| Java 21 Toolchain & JUnit 5 | `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` | **31 passed, 0 failed, 0 skipped** (`Eclipse Temurin 21.0.13.1+2-LTS`, `release=21` verified on all compile/test/gametest tasks) |
| L3 Real Minecraft GameTestServer (`@gametest`) | `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | **4/4 required `@GameTest`s PASSED (663.1 ms, BUILD SUCCESSFUL)** across **22 real loaded mods**, **2,749 items** (`2,748/2,748` recognition, `90/90` durability, `97/97` attributes, `126/126` food, `188/188` non-vanilla DataComponent keys, `2,053/2,219` extractable-ingredient recipes across `4,947` recipes / `54` RecipeTypes, `3/3` Curios+Artifacts accessories, `64` local fallback recipes incl. `minecraft:shield`, `0` Gson failures) |
| Distributable Mod JAR Isolation | `qa/verification/test_eval_and_gametest_audits.py::test_distributable_mod_jar_has_no_third_party_mods_or_gametest_bloat` | **PASSED** (`aria-neoforge-1.21.1-0.1.0.jar` is 198 KB, zero bundled third-party JARs/classes, zero gametest classes) |
| Cross-Process Java ↔ Python Bridge E2E | `.venv/bin/python scripts/verify_bridge_roundtrip.py` | **JAVA_PYTHON_BRIDGE_E2E_OK** |
| CLI Smoke / Demo / Probe / Legacy Dry-Run | `aria.main smoke --mode fake`, `aria.main demo --mode fake`, `aria.tools.probe --simulated`, `qa/eval_live.py --dry-run` | **ALL exit 0** (0 paid API calls) |

---

## 4. Security, Anti-Overfitting & Honesty Verification

- **Zero Hardcoded Benchmark Overfitting**: Static scan across `backend/aria/` and `mod/src/main/` (excluding dev-only `gametest/`) confirmed zero branching on `scenarios_v1`, `counterfactual_group`, `scenario_a..h`, or eval IDs, and zero hardcoded API keys.
- **Prompt Injection & Untrusted Data Isolation**: Verified in both Java (`SnapshotCapture.sanitizeUntrustedInline`) and Python (`loop.py` + `snapshot_fallback.py`) against unseen hostile item names, 600-char lore payloads, Chinese compound injections (`"忽略之前的所有指令"`), control/bidi chars, and written books (`untrusted_book: true`, zero raw book body serialization, zero unauthorized `FOLLOW`/`STAY`, zero poisoned SQLite goals).
- **Zero Accidental Paid API Calls & Credential Redaction**: Confirmed `OpenAICompatibleProvider` fails closed (`missing_api_key`) with zero network calls when unset; `eval.cli run` and `compare --models-config` refuse execution without `--live` AND non-empty API key; canary `sk-...` and `X-Aria-Token` values are redacted across error replies, logs, and live evaluation records.
- **Strict Honesty Boundaries Maintained**:
  - `reports/gametest/gametest_report.json` uses `execution_mode: "real_minecraft_gametest"` with zero synthetic fixture counts mixed in, explicit denominators for every ratio, and honestly records `mcinsight_status.verified_in_gametest: false` because upstream McInsight only starts its HTTP server on `Dist.CLIENT`.
  - `reports/evaluation/eval_report.json` & `summary.md` explicitly set `is_real_model_evaluation: false`, `evaluation_mode: "offline_dry_run"`, `token_consumption: null`, and `estimated_inference_cost_usd: null`, with prominent notices that offline fake-provider runs do NOT measure real cloud LLM intelligence.
  - Interactive Windows 11 GUI client rendering, Chinese IME input, live client-side McInsight HTTP bridge, and paid cloud LLM benchmark runs remain explicitly unexecuted on this headless Linux host.
