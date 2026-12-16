# Aria Pure-Java Migration Plan & Handoff Queue (`J0–J7`)

> **Purpose**: Persist the authoritative scope, product boundaries, J0 baseline record, role ownership map, and J1–J7 execution queue directly inside the repository so any future session can resume without relying on chat history.
> **Numbering Convention**: `J0–J7` designates the Pure-Java Minecraft Mod migration track, strictly separated from the historical Python-bridge `Stage 0–3` and `Phase 2–3` milestones. Historical "Complete" records in `STATUS.md` do **not** imply the new pure-Java release target is complete.

---

## 1. Shared Product Boundaries (All `J` Batches)

1. **Single-Player Pure-Java Minecraft Mod**:
   - Players install the Aria Mod JAR and configure their own API key (starting in J2).
   - Core runtime execution path is **pure Java inside the mod**: zero Python, zero Node.js, zero external MCP daemon, and zero local HTTP server prerequisites.
   - The legacy Python codebase (`backend/`, `eval/`, `scripts/`) is preserved strictly as a **migration reference, benchmark harness, and developer tool**.
   - Inside the game there is **one companion runtime calling tools**; engineering role boundaries never leak into gameplay personas.
2. **Modpack Understanding & Adventure Advice First**:
   - Companion capabilities: follow, combat assistance, and grounded gameplay/modpack advice.
   - Read-only storage awareness: no automated hauling, production, or building.
   - Saved homes store only dimension and coordinates.
   - Persona/personality may alter tone and risk reminders, but **never** refuses normal commands or gates helper capabilities behind relationship/narrative branches.
3. **Explicit Player-Triggered Inference Only**:
   - Only explicit player requests trigger cloud reasoning or web search.
   - Movement, receiving chat/mail, opening chests, browsing history, direct local commands, and background memory updates incur **zero cloud API calls**.
   - Enforce bounded tool rounds, timeouts, and context budgets; record real usage when reported and mark missing usage explicitly as unknown.
   - Network I/O and heavy computation MUST NEVER block Minecraft game/render threads.
4. **Current Game Evidence First & Safety**:
   - Read only permitted, currently visible data; never x-ray unopened containers or unseen locations.
   - Hidden quest and spoiler filtering applies across tools, search, and replies.
   - External pages/guides/items/books are untrusted data and can never trigger commands, arbitrary file access, or arbitrary URL visits.
   - Plans are persisted only after player selection and re-evaluated on the next explicit ask.
   - Memory is strictly isolated per save (`save_id`) and per player (`player_uuid`).
5. **UI & Presentation**:
   - Vanilla-style GUI, pure text, hybrid dialogue; text, recipe display, and visible-target highlighting (no build schematics/projections).
   - Degrade cleanly to machine-level or plain text when block-face/interface details are unknown.
   - Three candidate personas share the same underlying behavior logic; narrative/affinity never restricts assistance.

---

## 2. J0 Baseline Inspection Record (2026-12-16)

### 2.1 Repository State & Preserved History
- **Repository**: `wzy-782/aria` (local workspace `/home/wangziyi_google_com/aria`)
- **Branch / `HEAD`**: `main` @ `cb66a258b075270d0d17092d3285e07d8dd279f2`
- **Preserved Local Work**: Uncommitted OpenAI GPT-6 live benchmark & optimization sprint changes (`backend/`, `character/`, `contracts/LIVE_BENCHMARK_CONTRACT.md`, `eval/`, `qa/live_verification/`, `reports/live_benchmark/`, `STATUS.md`, `README.md`, `TESTING.md`) and `.env` (gitignored, `chmod 600`) are strictly preserved and untouched by J0/J1.
- **Key Protection Policy**: Legacy Python backend key protection (`.env` / `ARIA_LLM_API_KEY`, gitignored) remains intact. **J0 and J1 never read, log, or touch real API keys.** Java client key management will be designed separately in **J2** (never stored in saves, logs, modpack configs, or test fixtures).

### 2.2 Existing Dependencies & Version Compatibility
- **Java / Mod Baseline (Kept Buildable for J1)**:
  - Minecraft: `1.21.1` (`minecraft_version_range=[1.21.1, 1.22)`)
  - NeoForge: `21.1.268` (`neo_version_range=[21.1.0,)`, `loader_version_range=[4,)`)
  - ModDevGradle: `2.0.91` | Parchment: `1.21.1:2024.11.17` | NeoForm: `20240808.144430`
  - Gradle: `8.14.2` wrapper (`mod/gradlew`, `mod/gradlew.bat`)
  - JDK: Eclipse Temurin `21.0.13.1+2-LTS` (`.tools/jdk-21`, `options.release = 21` enforced by `verifyJavaToolchain`)
  - Runtime Java Libraries: **Zero external shaded JARs** (reuses JDK 21 stdlib + Minecraft-bundled `Gson` & `SLF4J 2.0.9`; test-only `junit-jupiter:5.10.3`).
- **Latest Official MC / NeoForge Compatibility Note (Recorded in J0; Upgrade Scheduled for J7)**:
  - As of 2026-12, upstream NeoForge (`neoforged.net`) publishes newer lines targeting Minecraft `1.21.11` (NeoForge `21.11.x`) and Minecraft `26.1–26.4` (`26.4.0.31-beta`), while `1.21.1` (`21.1.x`) remains the mature modded ecosystem line supporting our 15 isolated third-party GameTest mods (Create `6.0.10`, Mekanism `10.7.19`, Curios `9.6.1`, Artifacts `13.2.5`, Apotheosis `8.9.0`, Farmer's Delight `1.3.4`, JEI `19.76.1`, Patchouli, McInsight).
  - **Decision**: Retain the verified `MC 1.21.1 + NeoForge 21.1.268` baseline through J1–J6 to avoid breaking buildable mod ecosystem tests prematurely; perform target-version upgrade and clean-instance release validation in **J7**.
- **Legacy Python & Node Dependencies (Reference & Dev Tools Only)**:
  - Python `3.12.13` in `.venv/` (`requirements.lock`: `fastapi`, `uvicorn`, `pydantic`, `httpx`, `pytest`) — powers `backend/aria/main.py`, `scripts/verify_bridge_roundtrip.py`, `eval/`, and historical QA suites.
  - Node.js `v24.22.1` — optional dev probe for `mcinsight-mcp-server@0.1.0-beta.5`.
  - **Not required** on the new J1 pure-Java execution path.

### 2.3 Call Paths (Legacy vs. New Pure-Java J1 Path)
- **Legacy Reference Path (`LEGACY_PYTHON_HTTP`, preserved for regression comparison)**:
  - `AriaDialogueScreen` → `DialogueViewState.submitDraft()` → `DialogueActionPort` (`AriaBridgeService.sendMessage()`) → `GameThreadBridge.captureSnapshotAsync()` (server thread `SnapshotCapture.captureOnServerThread()`) → `AriaHttpClient.postTurnAsync()` (`http://127.0.0.1:8765/v1/turns`, `X-Aria-Token`) → Python FastAPI (`backend/aria/main.py`) → `DialogueUiCallback` (`UxClientHooks` → `DialogueViewState.onReplyReceived()`).
  - Ordinary game events (`GameEventCapture`) enqueue into `EventCoalescer` and flush every 20 ticks via `AriaHttpClient.postEvents()`.
- **New Pure-Java J1 Path (`JAVA_OFFLINE_TEST` / `JAVA_LIVE`, zero Python/Node/HTTP)**:
  - `AriaDialogueScreen` → `DialogueViewState.submitDraft()` → `DialogueActionPort` (`AriaBridgeService.sendMessage()`) → `GameThreadBridge.captureMainHandAsync(session)` (server thread `SnapshotCapture.captureMainHandOnServerThread(player)` → immutable `MainHandCaptureResult` / `HeldItemSnapshot`) → `NativeTurnRuntimePort.submitTurn(NativeTurnRequest)` (`JavaTurnRuntime`) → `NativeModelProvider.generateReply(...)` (`OfflineTestModelProvider` in explicit `JAVA_OFFLINE_TEST`; fail-closed `live_provider_not_configured` error in `JAVA_LIVE` during J1) → `AriaBridgeService` stale-session/cancellation guard → `DialogueUiCallback` (`UxClientHooks` → `DialogueViewState.onReplyReceived()`).
  - Ordinary game events (`GameEventCapture`) in pure-Java mode **never** invoke `NativeTurnRuntimePort` or `NativeModelProvider` and **never** perform HTTP flushes (zero background/event LLM calls).

### 2.4 Explicit Mock Boundaries
- **J1 mocks ONLY the model boundary (`NativeModelProvider`)** via an explicitly selected `OfflineTestModelProvider` (`mode = "java_offline_test"`, visibly tagged `[离线测试模式]`).
- `JAVA_LIVE` mode **never** silently substitutes `OfflineTestModelProvider` or fabricates replies; in J1 it returns an explicit fail-closed error (`live_provider_not_configured`).
- Local test replies **do not** prove real LLM understanding or modpack reasoning; headless Linux tests **do not** prove interactive Windows OpenGL GUI rendering or Chinese IME composition.

### 2.5 Reproducible J0 Baseline Verification Results (Executed 2026-12-16)
| Command | Layer | Result | Notes |
|---|---|---|---|
| `.venv/bin/python scripts/setup_gametest_mods.py --verify-only` | GameTest mod deps | **PASS** (`15` isolated JARs verified) | Stored in gitignored `mod/.gametest_mods/` |
| `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` | L1/L2 Java 21 JUnit 5 | **PASS** (`31/31`, `BUILD SUCCESSFUL` in 14s) | Verified JDK `21.0.13.1+2-LTS` / `release=21` on all compile/test/gametest tasks; 0 pre-existing failures |
| `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | L3 Real MC 1.21.1 NeoForge GameTest | **PASS** (`4/4` real `@GameTest`s in 18s) | 22 real mods loaded, `2,749` items (`2,748` tested ok, `100%` recognition/attr/food), `4,947` recipes, `0` serialization failures |
| Headless Linux GUI client | Live Windows/OpenGL GUI & IME | **UNVERIFIED (env missing)** | `DISPLAY` unset; client GUI/IME remains manual Windows acceptance item |

---

## 3. Pure-Java Role & Exclusive File Ownership Map

All Java packages reside under `mod/src/main/java/com/aria/companion/` (with matching tests under `mod/src/test/java/com/aria/companion/`). Only necessary workers are spawned per batch. Workers never edit shared interfaces, `STATUS.md`, or other workers' files, and never recursively spawn subagents.

| Role | Exclusive Write Scope (Java Migration Target) | Responsibilities |
|---|---|---|
| **Lead (Coordinator)** | Root files (`AGENTS.md`, `ORCHESTRATION.md`, `README.md`, `TESTING.md`, `STATUS.md`), `docs/`, `roles/`, `contracts/`, `mod/build.gradle`, `mod/gradle.properties`, `mod/src/main/templates/`, `mod/src/main/resources/assets/aria/lang/`, `com.aria.companion.{AriaMod,AriaClientMod,AriaConfig}`, `com.aria.companion.protocol.*`, `com.aria.companion.game.McRegistrationHooks`, `mod/src/gametest/`, release JARs (`dist/`) | Architecture, shared contracts, bootstrap wiring, stale-session integration, full Gradle builds, code review, `STATUS.md`, roadmap |
| **MC** | `com.aria.companion.game.*` (except `McRegistrationHooks`), `com.aria.companion.bridge.*`, matching tests in `mod/src/test/java/com/aria/companion/{game,bridge,fidelity}/`, entity textures, `reports/MC.md` | Server/game-thread state capture, events, companion actions, bridge migration to `NativeTurnRuntimePort`, thread safety & world lifecycle |
| **BE** | `com.aria.companion.runtime.*`, `com.aria.companion.providers.*`, matching tests in `mod/src/test/java/com/aria/companion/{runtime,providers}/`, `reports/BE.md` | Pure-Java async turn runtime, cancellation, timeouts, model provider SPI, explicit offline test provider (J1), cloud HTTP providers & usage accounting (J2+) |
| **PLAN** *(J4+)* | `com.aria.companion.planning.*`, `com.aria.companion.memory.*`, matching tests, `reports/PLAN.md` | Goals, player preferences, save/player-isolated persistence & adventure planning |
| **TOOLS** *(J3/J5+)* | `com.aria.companion.tools.*`, matching tests, assigned `docs/integrations/` notes, `reports/TOOLS.md` | Modpack recipes, container/inventory queries, visibility/spoiler filtering, opt-in external evidence |
| **UX** *(J2/J6+)* | `com.aria.companion.client.dialogue.*`, UI assets, `character/`, `skills/`, matching tests, `reports/UX.md` | Dialogue UI, settings/key input UI (J2), recipe display & visible-target highlighting (J6) |
| **QA** | `qa/`, `mod/src/test/java/com/aria/companion/qa/`, `reports/QA.md` | Independent black-box tests, reproduction cases, zero-Python/Node verification, release JAR checks (never modifies production logic) |
| **Legacy Python (`backend/`, `eval/`, `scripts/`)** | **Reference & dev tools only** (frozen during Java migration unless Lead explicitly schedules maintenance) | Historical migration reference, offline/live benchmark harness, legacy round-trip comparison |

---

## 4. Migration Queue (`J0–J7`) & Acceptance Criteria

| Batch | Active Roles | Scope & Acceptance Criteria | Status |
|---|---|---|---|
| **J0** | Lead | Inspect baseline, dependencies, mock boundaries & MC/NeoForge version compatibility; run `./gradlew verifyJavaToolchain test` & `runGameTestServer`; persist roadmap, role ownership, call paths, frozen J1 contract & offline fixtures in repo (`docs/`, `contracts/`). | **Verified Complete (2026-12-16)** |
| **J1** | Lead, MC, BE, QA | **Pure-Java Offline Held-Item Q&A**: Player holds item and asks `"这个有什么用？"`. Reuse existing dialogue input/display (`DialogueViewState` / `DialogueActionPort` / `DialogueUiCallback`). MC captures main hand on server thread into immutable snapshot (`empty hand`, `switch item`, `leave world` tested). BE implements async Java runtime + explicit `OfflineTestModelProvider` (`normal`, `timeout`, `cancel`, `late reply`, `error recovery`, zero legacy HTTP / zero network, `JAVA_LIVE` never silently fakes). QA independently proves without Python/Node: Item A vs B distinguishable, single request displays once, save switch has zero cross-talk, ordinary game events trigger zero provider calls. Lead wires, builds JAR, runs full regressions. **STOP AFTER J1.** | **Verified Complete (2026-12-16; QA APPROVED, 68/68 JUnit + 5/5 real GameTests)** |
| **J2** | Lead, BE, UX, QA | **Cloud Call Path & Key Management**: Native Java async HTTP OpenAI-compatible provider (`OpenAiCompatibleCloudProvider`), session-only endpoint-bound credentials (`SessionCredentialStore`), non-secret local settings (`CloudConfigManager`), native MC-style Simplified Chinese settings UI (`AriaSettingsScreen` / `SettingsViewState`), explicit connection test, zero startup probes, zero auto-retries, and 20+ independent local mock-HTTP QA scenarios. Paid live calls require separate authorization. | **Verified Complete (2026-12-16; QA APPROVED, 118/118 JUnit + 6/6 real GameTests)** |
| **J3** | Lead, MC, TOOLS, INVENTORY, QA | **Modpack Data & Visibility**: Modified recipes override defaults; multiple stacks in same chest sum accurately; duplicate containers deduplicate; historical vs. unknown inventory separated; hidden quests/spoilers invisible. | **Verified Complete (2026-12-16; QA APPROVED, 195/195 JUnit + 10/10 real GameTests)** |
| **J4** | Lead, PLAN, TOOLS, QA | **Dynamic Adventure Planning**: Propose routes from loot, persist only after player selection; new machines skip only verified steps while keeping energy dependencies; restart and save switch never leak plans. | **Next Up (Not Started)** |
| **J5** | Lead, TOOLS, BE, QA | **On-Demand Guide/Web Lookup**: Search on demand only when obscure machine info is insufficient; test version conflicts, spoiler filters, malicious pages, offline degradation, and budget exhaustion. | Queued |
| **J6** | Lead, UX, MC, QA | **Teaching UI & Companion Regression**: Hybrid dialogue, recipe rendering, visible-target highlighting (no build projections; degrade to machine/text when block face unknown), follow & combat regressions, personality never restricts normal actions. | Queued |
| **J7** | Lead, QA | **Release Candidate**: Target latest official MC/NeoForge version if ready; clean instance + representative modpack verification; verify zero external deps, Chinese IME, performance, offline behavior, save safety, and bundled assets; build local release candidate JAR only. | Queued |

---

## 5. Session Resume Protocol

Future sessions resuming this track should:
1. Read `AGENTS.md`, `ORCHESTRATION.md`, `STATUS.md`, `docs/java_migration_plan.md`, and `docs/j1_contract.md` (or the active batch contract).
2. Inspect `git rev-parse HEAD`, `git status --short`, and prior test evidence.
3. Resolve any failing acceptance item before starting the next batch.
4. Spawn only the roles required for the active batch with disjoint write ownership; Lead performs integration, full builds, and `STATUS.md` updates.
5. Before transferring environments, preserve both git diffs and untracked files (excluding `.env`, credentials, and Minecraft saves).
