# Aria Automated Testing & Validation Guide (`TESTING.md`)

This document describes Aria's four-tier automated validation framework (**L1–L4** + independent verification), exact reproduction commands for Windows 11 and Linux, report formats, metric denominators, and honest unverified boundaries.

All automated commands default to **zero paid cloud API calls**. Paid cloud inference and LLM-as-a-judge evaluation require explicit opt-in flags (`--live`) and backend environment API keys.

---

## 1. Test Tiers & What Each Proves

| Tier | Scope | Execution Environment | Proves | Does **Not** Prove |
|---|---|---|---|---|
| **L1 Unit** | Schema contracts, sanitization, component compaction, SQLite migrations, Java `SnapshotCapture` & `DialogueViewState` | Python `.venv` + Gradle JUnit 5 (`neoForge.unitTest` on JDK 21) | Data-structure fidelity, bounds, prompt-injection neutralization, Curios/component serialization, regression invariants | Full game loop or live LLM intelligence |
| **L2 Integration** | Full Python runtime (`ConversationRuntime` + `AdventurePlanner` + `SQLiteMemoryStore` + `AriaToolRegistry`), HTTP loopback API, QA Scenarios A–H, cross-process compiled Java mod JAR ↔ live Python FastAPI bridge | Real SQLite, real ASGI/HTTP `127.0.0.1`, real compiled mod JAR | End-to-end data fidelity Java → Python → outbound LLM context & tool results, completeness markers, counterfactual planning, restart & cross-save isolation | Real Minecraft world runtime or real cloud LLM intelligence |
| **L3 Real Minecraft GameTest** | Headless NeoForge `1.21.1` (`21.1.268`) `runGameTestServer` with real registered items, `ItemStack`s, `RecipeManager`, Curios slots, and **22 real loaded mods** | Real Minecraft 1.21.1 server JVM (`Eclipse Temurin JDK 21`, Gradle `8.14.2`, NeoForm `20240808.144430`) | Real vanilla + modded item enumeration (`2,749` items across `minecraft`, `create`, `mekanism`, `artifacts`, `apotheosis`, `apothic_enchanting`, `farmersdelight`, `patchouli`), real Curios + Artifacts equipment capture, `4,947` recipes across `54` RecipeTypes, real Gson round-trip | Interactive Windows GUI rendering, Chinese IME input, or client-side McInsight HTTP server (`Dist.CLIENT` only) |
| **L4 Behavioral Benchmark** | Frozen `60`-scenario dataset (`eval/datasets/scenarios_v1.json`) across 20 categories, 16 multi-turn scenarios, 8 counterfactual pairs, 15 measurable metrics, optional LLM-as-a-judge, multi-model comparator | Offline dry-run (`DeterministicFakeProvider`) OR explicit `--live` OpenAI-compatible cloud models | Offline dry-run validates pipeline, metrics, hard gates, and schemas; `--live` measures real cloud model grounding, planning, replanning, tone, latency, tokens, and optional cost | Offline dry-run (`is_real_model_evaluation: false`) **never** measures real cloud model intelligence |
| **Independent Verification (`@verifier`)** | Pre-fix vs. post-fix bug proofs, unseen counterexamples (42/80-slot inventories, exotic mod namespaces, hostile lore/books), metric discrimination tests, JAR isolation & anti-overfitting audits | `qa/verification/` | Regression tests fail on original bugs and pass post-fix; metrics reject bad outputs; no third-party mod JARs or GameTest classes leak into `aria-neoforge-1.21.1-0.1.0.jar` | Live Windows GUI or live paid LLM quality |

---

## 2. Quick One-Command Runners

### Windows 11 PowerShell

```powershell
# Default: L1/L2 Python + QA A-H + Verifier + L4 validate/dry-run + Java JUnit 5 (0 paid API calls)
.\scripts\run_tests.ps1

# Include L3 Real Minecraft NeoForge 1.21.1 GameTestServer (downloads isolated gitignored test mods first)
.\scripts\run_tests.ps1 -IncludeGameTest -DownloadGameTestMods

# Include cross-process Java mod JAR <-> live Python FastAPI bridge round-trip
.\scripts\run_tests.ps1 -IncludeBridgeE2E
```

### Linux / Headless CI

```bash
# Default L1/L2 + QA + Verifier + L4 dry-run + Java JUnit 5
./scripts/run_tests.sh

# Full run including L3 Real Minecraft GameTestServer + Bridge E2E
./scripts/run_tests.sh --gametest --bridge-e2e
# (Add --download-mods on a fresh checkout to fetch isolated mods into mod/.gametest_mods/)
```

---

## 3. Exact Tier-by-Tier Reproduction Commands

### L1 & L2 — Python Fidelity, Backend & QA Suites

```bash
# L1/L2 item recognition & data fidelity regression + integration suite (19 tests)
.venv/bin/pytest -v backend/tests/fidelity/

# Full backend suite (Contracts + BE + PLAN + TOOLS + Fidelity = 98 tests)
.venv/bin/pytest -v backend/tests/

# Independent QA black-box Scenarios A–H strict gate (32 tests, 0 skips allowed)
.venv/bin/python qa/run_qa.py --strict

# Independent @verifier audit & unseen counterexample suite (26 tests)
.venv/bin/pytest -v qa/verification/

# Cross-process compiled Java mod JAR <-> live Python FastAPI loopback bridge E2E
.venv/bin/python scripts/verify_bridge_roundtrip.py
```

### L1/L2 — Java 21 Toolchain & NeoForge Unit Tests

```bash
# Verify Temurin JDK 21 / release=21 across compileJava, compileTestJava, compileGametestJava, test, gameTestServer
cd mod
JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon
```

> **Note on `"error: release version 21 not supported"`**: Always ensure `JAVA_HOME` points to a JDK 21 installation (on Linux dev hosts, `.tools/jdk-21`; on Windows 11, JDK 21 Temurin/Oracle/Adoptium). `mod/build.gradle` enforces `options.release = 21`, binds explicit `javaCompiler` / `javaLauncher` to `JavaLanguageVersion.of(21)`, and fails fast via `verifyJavaToolchain` if a lower JDK is invoked.

### L3 — Real Minecraft NeoForge 1.21.1 GameTestServer (22 Real Mods)

1. Download isolated NeoForge 1.21.1 test mods into gitignored `mod/.gametest_mods/` (never committed to git or bundled into Aria's mod JAR; upstream licenses recorded in `reports/gametest/mod_inventory.json`):
   ```bash
   .venv/bin/python scripts/setup_gametest_mods.py
   # Or verify existing downloads without redownloading:
   .venv/bin/python scripts/setup_gametest_mods.py --verify-only
   ```
2. Run the real headless NeoForge `1.21.1` (`21.1.268`) GameTestServer:
   ```bash
   cd mod
   JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon
   ```
3. Build and inspect the clean distributable mod JAR (verified free of `gametest` classes and third-party mod files):
   ```bash
   cd mod
   JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew build --no-daemon
   ```

**Generated L3 Reports**:
- `reports/gametest/gametest_report.json` (machine-readable, `execution_mode: "real_minecraft_gametest"`, explicit denominators, per-mod breakdown, loaded & unavailable mods, McInsight boundary)
- `reports/gametest/gametest_report.csv` (tabular per-mod + overall metrics)
- `reports/gametest/summary.md` (human-readable Markdown summary)
- `reports/gametest/mod_inventory.json` (exact mod versions, SHA-256 hashes, URLs, and licenses)

### L4 — Behavioral Evaluation & Multi-Model Benchmark CLI

```bash
# 1. Run L4 framework unit & safety tests (19 tests)
.venv/bin/pytest -v eval/tests/

# 2. Validate frozen 60-scenario dataset (20 categories, 16 multi-turn, 8 counterfactual groups)
.venv/bin/python -m eval.cli validate

# 3. Offline pipeline dry-run (0 paid calls; sets is_real_model_evaluation=false)
.venv/bin/python -m eval.cli dry-run --out-dir reports/evaluation

# 4. Single real cloud model evaluation (OPT-IN ONLY — requires --live AND API key env var)
ARIA_LLM_API_KEY="your-key" .venv/bin/python -m eval.cli run \
  --model gpt-4.1-mini \
  --endpoint https://api.openai.com/v1 \
  --api-key-env ARIA_LLM_API_KEY \
  --live \
  --out-dir reports/evaluation/live_gpt41mini

# 5. Optional LLM-as-a-judge for subjective Chinese tone / persona dimensions (OPT-IN ONLY)
ARIA_LLM_API_KEY="your-key" ARIA_JUDGE_API_KEY="your-judge-key" .venv/bin/python -m eval.cli run \
  --model gpt-4.1-mini \
  --endpoint https://api.openai.com/v1 \
  --api-key-env ARIA_LLM_API_KEY \
  --enable-judge \
  --judge-model gpt-4.1-mini \
  --judge-endpoint https://api.openai.com/v1 \
  --judge-api-key-env ARIA_JUDGE_API_KEY \
  --live \
  --out-dir reports/evaluation/live_judged

# 6. Multi-model comparison against the same frozen dataset (or zero-cost offline merge from saved JSONs)
.venv/bin/python -m eval.cli compare \
  --from-results reports/evaluation/model_a/eval_report.json reports/evaluation/model_b/eval_report.json \
  --out-dir reports/evaluation/comparison

# 7. Regenerate JSON / CSV / Markdown reports from any saved result JSON
.venv/bin/python -m eval.cli report \
  --input reports/evaluation/eval_report.json \
  --out-dir reports/evaluation

# 8. Budget-guarded 3-stage OpenAI GPT-6 live benchmark (gpt-6-luna / gpt-6.1-terra / gpt-6.2-sol)
# Enforces $9.00 operational ceiling / $10.00 immutable hard limit via reports/live_benchmark/budget_ledger.json.
# Without ARIA_LLM_API_KEY, exits cleanly with live_execution_status="blocked_missing_api_key" and $0.00 spend:
.venv/bin/python -m eval.live_benchmark --stage all --out-dir reports/live_benchmark

# With ARIA_LLM_API_KEY set (OPT-IN PAID RUN — all 3 models projected ~$2.09-$2.84 total after optimizations):
ARIA_LLM_API_KEY="your-key" .venv/bin/python -m eval.live_benchmark --stage all --live --out-dir reports/live_benchmark

# Regenerate failure/latency/cost reports and all 7 SVG charts under reports/live_benchmark/charts/:
.venv/bin/python -m eval.charts \
  --offline-optimized reports/live_benchmark/post_opt_offline/eval_report.json \
  --live-results reports/live_benchmark/scenario_results.json \
  --out-dir reports/live_benchmark
```

**Generated L4 Reports**:
- `reports/evaluation/eval_report.json`
- `reports/evaluation/eval_report.csv`
- `reports/evaluation/summary.md`

---

## 4. Metric Denominator Definitions

### L3 Real Minecraft GameTest (`reports/gametest/gametest_report.json`)
- **Recognition coverage**: `recognized_non_air_items / non_air_registered_items` (`2,748 / 2,748 = 100.00%`; `minecraft:air` is counted separately as `unsupported_items: 1`).
- **Durability coverage**: `durability_extracted_items / items_with_max_damage_gt_0` (`90 / 90 = 100.00%`).
- **Attribute coverage**: `attribute_extracted_items / items_with_default_attribute_modifiers` (`97 / 97 = 100.00%`).
- **Food coverage**: `food_extracted_items / items_with_food_component` (`126 / 126 = 100.00%`).
- **Non-vanilla DataComponent key coverage**: `detected_items / items_having_non_vanilla_component_types` (`188 / 188 = 100.00%`).
- **Recipe coverage**: `items_with_extractable_item_ingredients / distinct_producible_items` (`2,053 / 2,219 = 92.52%`); the remaining `166` items are produced solely by modded custom-input recipes (e.g., Mekanism chemical/gas or Create fluid-only recipes) and are reported explicitly under `failure_categories.modded_custom_input_only_recipe`.

### L4 Behavioral Evaluation (`reports/evaluation/eval_report.json`)
- Every ratio records its explicit applicable denominator `n` (e.g., `item_recognition_accuracy` only counts scenarios specifying target items; `replanning_success_rate` only counts multi-turn replanning scenarios; `counterfactual_pair_pass_rate` divides by `8` paired groups).
- `token_consumption` is `null` unless `provider_reported=true`; `estimated_inference_cost_usd` is `null` unless BOTH provider-reported tokens and an explicit per-model pricing table are supplied.

---

## 5. Remaining Limitations & Unverified Boundaries

1. **Live Windows 11 GUI Client Rendering & Chinese IME**: Headless Linux cannot render OpenGL windows or test Windows Microsoft Pinyin/Rime IME composition, focus management, or GUI scale (`1–4`/`Auto`). Verify locally via `qa/live_checklist.md`, `reports/MC.md`, and `reports/UX.md`.
2. **Client-Side McInsight Live HTTP Queries**: Although `mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar` loaded cleanly inside `runGameTestServer`, upstream `McInsightCommon` only binds `InsightHttpServer` (`127.0.0.1:25580-25599`) in `initClient()` (`Dist.CLIENT`). Live McInsight HTTP tool queries against JEI/Patchouli/KubeJS therefore require a running Minecraft client instance.
3. **Modded Non-Item Machine Inputs**: Vanilla `Recipe.getIngredients()` only exposes item ingredients; `166` items (of `2,219` producible across the 22 loaded mods) are crafted solely from modded fluid/chemical/custom inputs and require live McInsight runtime parsers on a client for full input breakdown.
4. **Live Paid Cloud LLM Quality**: Zero paid API calls were executed during development (`is_real_model_evaluation: false` in `reports/evaluation/`). Real model quality must be measured by the user with explicit `--live` evaluation against `eval/datasets/scenarios_v1.json`.
