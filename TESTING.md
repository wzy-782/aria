# Aria Automated Testing & Validation Guide (`TESTING.md`)

This document describes Aria's pure-Java automated verification tiers, standalone developer evaluation/benchmark harnesses, exact reproduction commands for Linux and Windows 11, and honest unverified boundaries.

All default automated commands explicitly unset `ARIA_LLM_API_KEY` and execute **zero paid cloud API calls** and **zero live public-internet requests**.

> **Historical Note**: The legacy Python FastAPI sidecar (`backend/`), legacy Python evaluation harness (`eval/`), and legacy Python QA suites (`qa/`) were removed after the pure-Java NeoForge `1.21.1` migration completed. They remain available in Git history if needed for historical reference.

---

## 1. Automated Verification Tiers

| Tier | Scope | Environment | Proves | Does **Not** Prove |
|---|---|---|---|---|
| **L1/L2 Java JUnit 5** | Protocol contracts, cloud provider & redaction (local loopback mock HTTP only), generic modpack perception, recipe/machine extraction, save-scoped inventory & visibility filtering, AI-driven adventure planning & verifier, character personality injection, companion behavior commands, production external knowledge retrieval (SSRF/TLS/privacy/cache with loopback stubs) | Gradle `8.14.2` + JDK `21` (`./gradlew verifyJavaToolchain test`) | Logic correctness, schema/privacy/security invariants, bounded payloads, zero unintended network calls, zero auto-retries | Real graphical Minecraft client or real cloud LLM intelligence |
| **L3 Headless NeoForge GameTestServer** | `39` real `@GameTest` scenarios running inside NeoForge `1.21.1` (`21.1.268`) with **22 isolated real third-party mods** (`create`, `mekanism`, `artifacts`, `curios`, `apotheosis`, `farmersdelight`, `jei`, etc.) | Real Minecraft `1.21.1` headless server JVM (`./gradlew runGameTestServer`) | Real registry/tag/recipe/datapack reload behavior, exploration observation hooks, planning integration, companion entity movement/combat/feedback, external knowledge runtime wiring, zero `RuntimeDistCleaner` leaks | OpenGL client rendering, Chinese IME composition, or real cloud model answers |
| **JAR Isolation & Build** | Distributable mod JAR (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | `./gradlew verifyJavaToolchain test build` | Java 21 bytecode (`major=65`), zero GameTest/third-party mod/secret/Python artifacts bundled | Live desktop playtest |
| **Team D Planning Evaluator (Standalone)** | Two-layer semantic route-equivalence & adversarial planning validator (`reports/d-planning/eval/`, `reports/d-acceptance/`) | System `python3` (stdlib only, no `.venv`) | Evaluator self-consistency, zero oracle leakage, offline fixture & adversarial suite gates | Real cloud LLM planning quality (requires opt-in live model export) |
| **Team H Performance Benchmark (Standalone)** | Capture/index/query benchmark harness self-test (`reports/h-benchmark/`) | System `python3` (stdlib only, no `.venv`) + `bash` | Harness reproducibility, regression check math, clean report generation | Full real-world client FPS under arbitrary modpacks |

---

## 2. Quick One-Command Runners

### Linux / Headless CI

```bash
# Default: Java 21 toolchain check + all JUnit 5 tests (0 paid calls)
./scripts/run_tests.sh

# Include distributable JAR build + 22-mod headless NeoForge 1.21.1 GameTestServer
./scripts/run_tests.sh --build --gametest

# On a fresh checkout, add --download-mods to fetch isolated GameTest mods into gitignored mod/.gametest_mods/
./scripts/run_tests.sh --build --download-mods --gametest
```

### Windows 11 PowerShell

```powershell
# Default: Java 21 toolchain check + all JUnit 5 tests (0 paid calls)
.\scripts\run_tests.ps1

# Include JAR build + isolated 22-mod download + NeoForge 1.21.1 GameTestServer
.\scripts\run_tests.ps1 -Build -DownloadGameTestMods -IncludeGameTest
```

---

## 3. Exact Tier-by-Tier Reproduction Commands

### Java 21 Toolchain, JUnit 5 & Distributable JAR

```bash
cd mod
env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-build-cache --no-daemon
```

> **Note on JDK 21**: `mod/build.gradle` enforces `options.release = 21` and fails fast via `verifyJavaToolchain` if invoked under an older JDK. On Linux dev hosts, set `JAVA_HOME=$PWD/../.tools/jdk-21` if a local Temurin JDK 21 is installed there.

Two tests in the JUnit suite are explicitly **opt-in** and skipped by default when live flags/credentials are unset:
- `ExternalKnowledgeLiveSmokeTest` (live public-internet external retrieval smoke test)
- `DPlanningLiveModelEvalExportTest` (live cloud-model planning export)

### Headless NeoForge `1.21.1` GameTestServer (22 Real Mods)

1. Download or verify isolated NeoForge `1.21.1` test mods into gitignored `mod/.gametest_mods/` (never committed to Git or bundled into Aria's JAR; upstream licenses recorded in `reports/gametest/mod_inventory.json`):
   ```bash
   python3 scripts/setup_gametest_mods.py
   # Or verify existing downloads without redownloading:
   python3 scripts/setup_gametest_mods.py --verify-only
   ```
2. Run the headless NeoForge `1.21.1` (`21.1.268`) GameTestServer:
   ```bash
   cd mod
   env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-build-cache --no-daemon
   ```

### Standalone Developer Harnesses (Stdlib Python 3, Zero `.venv`)

```bash
# Team D planning validator & acceptance self-check
PYTHONDONTWRITEBYTECODE=1 bash reports/d-planning/eval/run_validation.sh --strict-stage2
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py self-check

# Team H benchmark harness self-test
bash reports/h-benchmark/bench/run_bench.sh --self-test
```

---

## 4. Honest Unverified Boundaries

Automated tests do **not** replace real desktop playtesting. The following remain explicitly unverified until tested interactively:

1. **Live Graphical Minecraft `1.21.1` Client**: OpenGL rendering of Aria / Ember (custom renderer) / Lyra, `AriaSettingsScreen` masked key paste & GUI scaling, right-click companion panel, and Chinese IME composition (Microsoft Pinyin / Rime).
2. **Real Cloud LLM End-to-End Playtest**: Naturalness, cross-mod reasoning quality, latency, and token cost with an actual player-supplied OpenAI-compatible API key in a live world.
3. **External Documentation Operator Policy**: Obtaining explicit Weird Gloop operator permission before enabling automated `minecraft.wiki` / `zh.minecraft.wiki` lookups in a public release.
