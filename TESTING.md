# Aria Automated Testing & Validation Guide (`TESTING.md`)

This document describes Aria's pure-Java automated verification tiers, standalone developer evaluation/benchmark harnesses, exact reproduction commands for Linux and Windows 11, and honest unverified boundaries.

All default automated commands explicitly unset the 7 opt-in and API-key environment variables (`ARIA_W3_CONTINUITY_STRICT`, `ARIA_LIVE_EVAL`, `ARIA_LLM_API_KEY`, `ARIA_UPDATE_GOLDENS`, `ARIA_EXTERNAL_LIVE_SMOKE`, `OPENAI_API_KEY`, `DEEPSEEK_API_KEY`) and execute **zero paid cloud API calls** and **zero live LLM/external-knowledge requests**. (Note: under `--rerun-tasks`, NeoFormRuntime's `:downloadAssets` task may still log fetching Mojang asset index `17.json` metadata even when `--offline` is passed.)

> **Historical Note**: The legacy Python FastAPI sidecar (`backend/`), legacy Python evaluation harness (`eval/`), and legacy Python QA suites (`qa/`) were removed after the pure-Java NeoForge `1.21.1` migration completed. They remain available in Git history if needed for historical reference.

---

## 1. Automated Verification Tiers

| Tier | Scope | Environment | Proves | Does **Not** Prove |
|---|---|---|---|---|
| **L1/L2 Java JUnit 5** | `146` suites / `1,428` tests (`1,425` passed, `3` opt-in skipped): protocol contracts, native OpenAI-compatible tool-calling agent loop, adaptive stateless `/v1/responses` switching & `reasoning_effort: "none"` fallback, `finish_reason=length` recovery, cloud provider & redaction (local loopback mock HTTP only), opt-in `TurnTraceRecorder`, 300-mod catalog/dimension/entity/item-mechanics/datapack/ASM inspection, searchable local guides (manuals, Patchouli, Markdown, `lang_info`), recipe/machine extraction, save-scoped inventory & visibility filtering, AI-driven adventure planning & verifier, durable shared memory & privacy filtering, persona injection & 3-persona tool parity, companion equipment/selection/dialogue UI & network contracts, pure-Java v2 rigged 3D companion mesh/model/expression & CPU `VertexConsumer` submission benchmark (not GPU FPS), and external knowledge retrieval (SSRF/TLS/privacy/cache/wiki-body/table extraction with loopback stubs) | Gradle `8.14.2` + JDK `21` (`./gradlew verifyJavaToolchain test`) | Logic correctness, schema/privacy/security invariants, bounded payloads, zero unintended network calls, at most one targeted HTTP `400` parameter/protocol-compatibility retry (including `tools`/`tool_choice` and `tools` + `reasoning_effort` `/v1/responses` or `reasoning_effort: "none"` fallback), and at most one bounded `finish_reason=length` recovery call | Real graphical Minecraft client, GPU FPS, real Netty transport, or real cloud LLM intelligence |
| **Strict W3 Continuity Gate (Opt-in, Offline)** | `13` deterministic continuity scenarios (`w3c-01`–`w3c-13`; `W3ContinuityAcceptanceTest` `8/8`, `W3ContinuityScorerTest` `28/28`) covering agreed plans, withdrawals, separation/reunion attribution, respawn tracking, scope isolation, PII exclusion, and unapplied-action truth | JDK `21` + `ARIA_W3_CONTINUITY_STRICT=true` (zero paid calls) | Production shared-memory, attribution, and rollback wiring satisfies all `13/13` offline acceptance cases | Natural phrasing or recall quality of a live cloud LLM |
| **L3 Headless NeoForge GameTestServer** | `87` real `@GameTest` scenarios running inside NeoForge `1.21.1` (`21.1.268`) with **15 isolated fixture JARs** (**22 loaded mods**, including `create`, `mekanism`, `artifacts`, `curios`, `apotheosis`, `farmersdelight`, `jei`, etc.) | Real Minecraft `1.21.1` headless server JVM (`./gradlew runGameTestServer`) | Real registry/tag/recipe/datapack reload behavior, live modpack catalog/dimension/entity/item-mechanics/datapack/ASM inspection, native tool-calling turn status, exploration & ambient hooks, planning integration, companion movement/combat/summon/equipment/selection, `/aria memory`, `/aria trace` & `/aria equipment`, shared-memory persistence, external knowledge wiring, zero `RuntimeDistCleaner` leaks | OpenGL client rendering, live client-to-server Netty packets, Chinese IME composition, or real cloud model answers |
| **JAR Isolation & Build** | Distributable mod JAR (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | `./gradlew verifyJavaToolchain test build` | Java 21 bytecode (`major=65`), `752` classes, `14` non-class resources (including 3 `entity_models/*_v2.json`, 3 `textures/entity/*_v2.png`, and preserved legacy textures), zero GameTest/third-party mod/secret/Python artifacts or common-side client leaks | Live desktop playtest |
| **Narrative Letters Validator (Standalone)** | Schema, dual-root resolution, DAG acyclicity, per-save visibility, and prose bounds for `17` indexed materials (`11` base + `6` additions; `reports/c-letters/validate_letters.py`) | System `python3` (stdlib only, no `.venv`) | Structural consistency of indexed correspondence and curio samples | In-game letter delivery (not yet implemented) |
| **Team D Planning Evaluator (Standalone)** | Two-layer semantic route-equivalence & adversarial planning validator (`reports/d-planning/eval/`, `reports/d-acceptance/`) | System `python3` (stdlib only, no `.venv`) | Evaluator self-consistency (`19` validator unit tests), zero oracle leakage, offline fixture & adversarial suite gates | Real cloud LLM planning quality (requires opt-in live model export) |
| **Team H Performance Benchmark (Standalone)** | Capture/index/query benchmark harness self-test (`reports/h-benchmark/`) | System `python3` (stdlib only, no `.venv`) + `bash` | Harness reproducibility (`7/7` check groups), regression check math, clean report generation | Full real-world client FPS under arbitrary modpacks |

---

### Developer-only model diagnostics

See [the diagnostic baseline](docs/diagnostic-baseline.md) for dual opt-in capture, privacy limits and offline A/B/C controls against recorded D. Run `python3 -B -m unittest discover -s scripts -p test_trace_controls.py` for the offline converter.

### Wave 7 agent-core regressions

Run `./gradlew test --tests '*Wave7*' --tests '*OpenAiResponsesAdaptationTest' --tests '*ModpackCatalogCaptureTest' --tests '*NeoForgeModInspectionServiceTest' --tests '*TurnTraceRecorderTest' --tests '*LocalGuideReloadListenerTest' --offline` from `mod/` with all 7 opt-in and API-key environment variables unset. These tests cover the native tool-calling loop, HTTP `400` fallback (including adaptive stateless `/v1/responses` switching, `reasoning_effort: "none"` fallback, retry-cache convergence, and replay-cache hygiene), `finish_reason=length` recovery, dangling-promise and untrusted-data guards, 300-mod catalog/inspection/ASM safety, Patchouli/Markdown/`lang_info` guides, external wiki/table extraction, `TurnTraceRecorder`, UX status/IME/copy, and 3-persona parity using simulated loopback HTTP boundaries (no third-party guide assets required). See [Wave 7](docs/wave7.md) for the full verification report and disposable real-asset probe.

### Wave 6 playtest regressions

Run `./gradlew test --tests '*Wave6*' --tests '*QueryDiagnosticsTest' --tests '*LocalGuide*' --tests '*DocumentAliasesTest' --tests '*NearbySubjectResolverTest' --offline` from `mod/` with the same opt-ins unset. The tests exercise the first model payload and final visible text with scripted provider and HTTP boundaries. No guide from a third-party mod is required. See [Wave 6](docs/wave6.md) for visual and real client checks. Do not enable golden regeneration in a verification run.

## 2. Quick One-Command Runners

Both `scripts/run_tests.sh` and `scripts/run_tests.ps1` unset all 7 opt-in and API-key environment variables before invoking Gradle.

### Linux / Headless CI

```bash
# Default: Java 21 toolchain check + all JUnit 5 tests (0 paid calls)
./scripts/run_tests.sh

# Include distributable JAR build + headless NeoForge 1.21.1 GameTestServer (15 fixture JARs / 22 loaded mods)
./scripts/run_tests.sh --build --gametest

# On a fresh checkout, add --download-mods to fetch the 15 isolated fixture JARs into gitignored mod/.gametest_mods/
./scripts/run_tests.sh --build --download-mods --gametest
```

### Windows 11 PowerShell

```powershell
# Default: Java 21 toolchain check + all JUnit 5 tests (0 paid calls)
.\scripts\run_tests.ps1

# Include JAR build + isolated 15-JAR fixture download + NeoForge 1.21.1 GameTestServer
.\scripts\run_tests.ps1 -Build -DownloadGameTestMods -IncludeGameTest
```

---

## 3. Exact Tier-by-Tier Reproduction Commands

### Java 21 Toolchain, JUnit 5 & Distributable JAR

```bash
cd mod
env -u ARIA_W3_CONTINUITY_STRICT -u ARIA_LIVE_EVAL -u ARIA_LLM_API_KEY \
    -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE \
    -u OPENAI_API_KEY -u DEEPSEEK_API_KEY \
    ./gradlew verifyJavaToolchain test build --rerun-tasks --offline --no-build-cache --no-daemon
```

> **Note on JDK 21**: `mod/build.gradle` enforces `options.release = 21` and fails fast via `verifyJavaToolchain` if invoked under an older JDK. On Linux dev hosts, set `JAVA_HOME=$PWD/../.tools/jdk-21` if a local Temurin JDK 21 is installed there.

Three tests in the JUnit suite are explicitly **opt-in** and skipped by default:
- `W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn` — offline strict continuity gate (`ARIA_W3_CONTINUITY_STRICT=true`; zero paid calls).
- `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn` — live cloud-model planning export (`ARIA_LIVE_EVAL=1` plus non-blank `ARIA_LIVE_EVAL_BASE_URL`, `ARIA_LIVE_EVAL_MODEL`, and `ARIA_LIVE_EVAL_API_KEY`).
- `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f` — live public-internet external retrieval smoke test (`-Daria.externalKnowledge.liveSmoke=true`).

### Strict W3 Continuity Gate (Offline, Zero Paid Calls)

```bash
cd mod
env -u ARIA_LIVE_EVAL -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS \
    -u ARIA_EXTERNAL_LIVE_SMOKE -u OPENAI_API_KEY -u DEEPSEEK_API_KEY \
    ARIA_W3_CONTINUITY_STRICT=true \
    ./gradlew test --tests '*W3Continuity*' --offline --no-build-cache --no-daemon
```

### Headless NeoForge `1.21.1` GameTestServer (15 Fixture JARs / 22 Loaded Mods)

1. Download or verify the 15 isolated NeoForge `1.21.1` fixture JARs in gitignored `mod/.gametest_mods/` (never committed to Git or bundled into Aria's JAR; upstream licenses and SHA-256 digests are recorded in `reports/gametest/mod_inventory.json`):
   ```bash
   python3 scripts/setup_gametest_mods.py
   # Or verify existing downloads without redownloading:
   python3 scripts/setup_gametest_mods.py --verify-only
   ```
2. Run a cold-world headless NeoForge `1.21.1` (`21.1.268`) GameTestServer (clearing the prior test world and `aria-preferences.json` first):
   ```bash
   cd mod
   rm -rf run-gametest/world run-gametest/config/aria-preferences.json
   env -u ARIA_W3_CONTINUITY_STRICT -u ARIA_LIVE_EVAL -u ARIA_LLM_API_KEY \
       -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE \
       -u OPENAI_API_KEY -u DEEPSEEK_API_KEY \
       ./gradlew runGameTestServer --offline --no-build-cache --no-daemon
   ```
   > **Expected log lines**: On a fresh `run-gametest/` directory, vanilla logs one `Failed to load properties from file: server.properties` error. Each run also logs one intentional `ar.me.shared` `WARN` (`Failed to clear shared memory for aria: ...`) from `wave4b_int_02`'s partial-failure `/aria memory reset confirm` test against a temporary directory. Running `test` and `runGameTestServer` refreshes tracked report files (`reports/a-planning/run/manifest.json`, `reports/gametest/*`); restore them before committing unrelated changes.

### Standalone Developer Harnesses (Stdlib Python 3, Zero `.venv`)

```bash
# Narrative correspondence & curio validator (17 indexed materials)
PYTHONDONTWRITEBYTECODE=1 python3 reports/c-letters/validate_letters.py --json

# Team D planning validator & acceptance self-check
PYTHONDONTWRITEBYTECODE=1 bash reports/d-planning/eval/run_validation.sh --strict-stage2
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py self-check

# Team H benchmark harness self-test
bash reports/h-benchmark/bench/run_bench.sh --self-test
```

---

## 4. Honest Unverified Boundaries

Automated tests do **not** replace real desktop playtesting. The following remain explicitly unverified until tested interactively:

1. **Live Graphical Minecraft `1.21.1` Client & Blockbench GUI**: OpenGL rendering of the Aria, Ember, and Lyra v2 high-fidelity 3D models (`aria_v2`, `ember_v2`, `lyra_v2`, see `reports/w5-3d-models/HANDOFF.md`; all images under `reports/w5-3d-models/` are offline software renders, not live screenshots), `-Daria.client.legacyModels=true` fallback, packaged-JAR `ResourceManager` loading and `F3+T` reload, 2/6/12-block in-game screenshots, live GPU FPS, shader compatibility, `ItemInHandLayer` grip alignment, boat/minecart seated height (`Player.DEFAULT_VEHICLE_ATTACHMENT`), Lyra's `1.991`-block hat clearance in 2-block doorways, Blockbench 4.10+ GUI open/save round-trip of `*.bbmodel`, `AriaSettingsScreen` masked key paste & GUI scaling, `CompanionEquipmentScreen` (including preview-box rendering and Shift+right-click), `CompanionSelectScreen`, live Netty C2S packet transport, custom voice resource-pack playback, and Chinese IME composition (Microsoft Pinyin / Rime).
2. **Real Cloud LLM End-to-End Playtest**: Naturalness, cross-mod reasoning quality, natural-language `FOLLOW`/`STAY`, durable-memory recall, respawn tone, latency, and token cost with an actual player-supplied OpenAI-compatible API key (e.g. `gpt-6-luna`) in a live world.
3. **Windows PowerShell Execution**: `scripts/run_tests.ps1` was reviewed statically on Linux (no `pwsh` runtime installed on the verification host); `scripts/run_tests.sh` was syntax-checked with `bash -n`.
4. **External Documentation Operator Policy**: Obtaining explicit Weird Gloop operator permission before enabling automated `minecraft.wiki` / `zh.minecraft.wiki` lookups in a broad public release.
