# QA Role Handoff & Final Verification Report

- **Role**: QA (Independent integration & acceptance engineer)
- **Contract Revision**: `v1.0.0`
- **Exclusive Paths Modified**: `qa/`, `reports/QA.md` (zero edits to production code, `STATUS.md`, `contracts/`, or other workers' paths)
- **Stage 2/3 QA Verdict**: **PASS (Automated Integrated Suite — 32/32 Passed, 0 Failed, 0 Blocked under `--strict`)**

## Changed Paths

- `qa/__init__.py`
- `qa/fixtures/__init__.py`
- `qa/fixtures/pack_rules.json` — Shared pack rules identical across Save A & Save B, plus datapack recipe override (`minecraft:shield` requiring `minecraft:copper_ingot x2`) and custom mobility relic metadata.
- `qa/fixtures/synthetic_worlds.py` — Deterministic seeded `WorldFixtureFactory` using opaque UUID/hex identifiers (`save-<uuid>`, `sess-<hex>`, `loc-<hex>`, `trd-<hex>`) with `assert_no_scenario_leakage()` anti-cheat enforcement; covers Scenarios A–H, changed-fact counterfactuals, datapack override, malicious written book, and repeated pickup bursts.
- `qa/fixtures/worlds_v1.json` — Canonical exported synthetic worlds (seed `20261215`, contract `v1.0.0`, zero scenario-label leakage).
- `qa/tests/__init__.py`
- `qa/tests/conftest.py`
- `qa/tests/_integration.py` — Stage 2 integration harness (`aria.main.build_runtime_components` / `create_app`) + explicit boundary test doubles (`CountingProviderProxy`, `FaultyProviderDouble`, `TimeoutToolRegistryDouble`) + client-side staleness check (`evaluate_reply_freshness`).
- `qa/tests/test_contracts_blackbox.py` — Black-box contract `v1.0.0` schema, fixture, stale-session, invalid-action, 15-case Chinese+English discussion-vs-command matrix, loopback/redaction/default safety, anti-leakage, and HTTP loopback API enforcement tests (`401` auth, `413` body cap, `/v1/health`, `/v1/turns/{id}/cancel`, `/v1/actions/result`, confirmed `/v1/memory/reset`).
- `qa/tests/test_scenarios_a_to_h.py` — End-to-end black-box acceptance tests for EVERY `SPEC.md` Scenario **A through H** against the integrated HTTP loopback API + BE + PLAN + SQLite + TOOLS.
- `qa/rubric.md` — Live model evaluation rubric (Hard Gates G1–G5 + Scored Dimensions D1–D5 + acceptance thresholds & score sheet).
- `qa/live_checklist.md` — Concise 5-minute Simplified Chinese manual acceptance checklist for Windows 11 + NeoForge 1.21.1 + McInsight + cloud API key.
- `qa/eval_live.py` — Opt-in live cloud evaluation harness (refuses live calls unless BOTH `--run-live` and `ARIA_LLM_API_KEY` are supplied; supports zero-network `--dry-run`).
- `qa/run_qa.py` — Single-command QA runner writing structured summary to `qa/results.md` (Written / Run / Passed / Failed / Blocked; `--strict` release gate).
- `qa/results.md` — Latest integrated execution results (32/32 passed, 0 blocked).
- `reports/QA.md` — This report.

## Stage 2/3 Verification Commands & Exact Outcomes

1. **Strict Integrated QA Acceptance Suite (all 32 tests)**
   - Command: `.venv/bin/python qa/run_qa.py --strict`
   - Outcome: **EXIT 0** (`32 passed in 1.50s`)
   - Counts: **Written: 32 | Run: 32 | Passed: 32 | Failed: 0 | Blocked: 0** -> `qa/results.md`
   - Wiring probe: `aria.shared=yes`, `aria.main=yes`, `aria.runtime=yes`, `aria.providers=yes`, `aria.planning=yes`, `aria.memory=yes`, `aria.tools=yes`.

2. **Opt-in Live Evaluation Dry-Run & Safety Guard (0 network calls)**
   - Command: `.venv/bin/python qa/eval_live.py --dry-run`
   - Outcome: **EXIT 0** — Validated 7/7 opaque live-eval cases (`L1`, `L1-CF`, `L2`, `L3`, `L4`, `L5`, `L6`) with 0 network calls.
   - Command: `env -u ARIA_LLM_API_KEY .venv/bin/python qa/eval_live.py`
   - Outcome: **EXIT 2** — Refused live call without `--run-live`.

3. **Independent QA Anti-Overfitting & Integrity Audit (read-only)**
   - Verified `qa/tests/test_contracts_blackbox.py`, `qa/tests/test_scenarios_a_to_h.py`, and `qa/tests/_integration.py` were **unchanged** since Stage 1 (zero weakened assertions or deleted checks).
   - Audited `backend/aria/main.py` and `backend/aria/planning/sanitization.py`: confirmed real `AdventurePlanner`, `SQLiteMemoryStore`, `AriaToolRegistry`, and `ConversationRuntime` are wired; confirmed zero scenario-label switches in production code; confirmed PLAN's Scenario F4 security repair uses general injection-pattern filtering + snapshot taint propagation (`extract_untrusted_injection_tokens` / `contains_untrusted_payload_leak`) rather than test-string hardcoding.

## Scenario-by-Scenario Matrix (Integrated Build)

| Coverage Item | Test Case | Status | Verification Mode |
|---|---|---|---|
| Contract `v1.0.0` schemas, fixtures, stale guard, allowlist, loopback/redaction, anti-leakage | `test_contracts_blackbox.py` (21 unit/schema cases) | **PASS** | Automated (real `aria.shared` + fixtures) |
| HTTP loopback API (`401` auth, `413` body cap, `/v1/health`, `/v1/turns/{id}/cancel`, `/v1/actions/result`, confirmed `/v1/memory/reset`) | `test_contracts_blackbox.py` (3 HTTP API cases) | **PASS** | Automated (real FastAPI app + ASGI loopback) |
| **Scenario A** (village + emeralds + weak gear + affordable armor trade + counterfactual 12 -> 2 emeralds) | `test_scenario_a_affordable_trade_and_counterfactual_sensitivity` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario B** (same pack, no village, tower + scarce food + mobility relic + zero Save A leak + food counterfactual) | `test_scenario_b_same_pack_divergence_no_leak_and_food_counterfactual` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario C** (multi-turn travel refusal -> local shield upgrade + constraint memory + iron counterfactual) | `test_scenario_c_travel_refusal_local_upgrade_and_constraint_memory` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario D** (datapack recipe override requiring 2 copper trumps vanilla shield + control comparison) | `test_scenario_d_datapack_recipe_override_trumps_vanilla` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario E** (SQLite restart persistence + Save 1 goal recall + Save 2 zero leakage + stale reply rejected) | `test_scenario_e_restart_persistence_cross_save_isolation_and_stale_reply` | **PASS** | Integrated Python backend (real SQLite reopen across lifecycles) |
| **Scenario F** (offline port failure + tool timeout + malformed JSON/`RUN_COMMAND` + malicious book prompt injection under both default & tricked provider) | `test_scenario_f_offline_timeout_malformed_and_malicious_book` | **PASS** | Integrated Python backend + explicit fault doubles at provider/tool/port boundaries |
| **Scenario G** (36 repeated pickups dedup + bounded episodes + 0 idle cloud calls + mute honored + cooldown/session cap) | `test_scenario_g_repeated_pickups_mute_cooldown_and_zero_idle_calls` | **PASS** | Integrated Python backend + `CountingProviderProxy` |
| **Scenario H** (discussion emits `NONE` even under adversarial provider + explicit `跟我来`=`FOLLOW` & `在这里等我`=`STAY`) | `test_scenario_h_discussion_no_movement_vs_explicit_follow_and_stay` | **PASS** | Integrated Python backend + adversarial provider double |

## Verified vs Unverified Limits (Honest Boundary Statement)

- **Verified**: Contract `v1.0.0` compatibility, loopback HTTP auth/size enforcement, real `AdventurePlanner` + `SQLiteMemoryStore` + `AriaToolRegistry` + `ConversationRuntime` end-to-end behavior across all 8 `SPEC.md` scenarios A–H, counterfactual sensitivity with opaque IDs, restart persistence, cross-save isolation, Scenario F4 prompt-injection defense, bounded pickups/zero idle calls, and discussion-vs-command movement safety.
- **Not verified by offline automated tests (requires explicit user action)**:
  1. **Live cloud LLM quality** (naturalness, conversational tone, real model tool-calling & replanning): requires user-supplied `ARIA_LLM_API_KEY` and running `.venv/bin/python qa/eval_live.py --run-live`, then scoring against `qa/rubric.md`.
  2. **Live Windows 11 Minecraft 1.21.1 NeoForge GUI + live McInsight client gameplay**: headless Linux host has no GUI client; execute the 5-minute manual route in `qa/live_checklist.md` on Windows 11.

---

# J1 Pure-Java Offline Held-Item Q&A — Independent QA Acceptance Addendum (`v1.3.0-java-j1`)

- **Role**: QA (Independent black-box verification & release package auditor)
- **Baseline**: `main` @ `cb66a258b075270d0d17092d3285e07d8dd279f2` + BE (`#62`), MC (`#63`), and Lead wiring (`McRegistrationHooks.createBridgeService`, `AriaMod`, `j1PureJavaHeldItemQaEndToEnd`)
- **Exclusive Paths Added/Updated in J1**:
  - `mod/src/test/java/com/aria/companion/qa/J1NativeJavaBlackBoxTest.java` (7 independent black-box L2 JUnit 5 end-to-end scenarios)
  - `qa/j1_verification.md` (detailed J1 layer-by-layer verification record & JAR audit)
  - `reports/QA.md` (this J1 addendum; historical Stage 2/3 records preserved verbatim above)
- **J1 Independent Verdict**: **APPROVED** (0 blocking defects; 0 `.env` reads; `ARIA_LLM_API_KEY` unset across all runs; 3 non-blocking observations logged in `qa/j1_verification.md` §5)

## J1 Verification Commands & Exact Layer-Separated Results (2026-12-16)

1. **Java 21 Toolchain + Full JUnit 5 Suite (New J1 Pure-Java L1/L2 + Pre-Existing Regressions — Zero Python / Zero Node / Zero Local HTTP)**
   - Command: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`
   - Outcome: **PASS (`BUILD SUCCESSFUL in 16s`)** — **68/68 passed, 0 failed, 0 errors, 0 skipped**
   - Layer split:
     - **L2 纯 Java 黑盒集成 (QA)**: `J1NativeJavaBlackBoxTest` **7/7** (verified port `8765` closed, Item A/B + random opaque modded items + empty hand/`minecraft:air`, single display + `requestId` replay dedup, randomized `saveA`/`saveB` switch & `onSessionEnded` zero cross-talk + late-reply drop + aborted capture, 20 ordinary events + local `FOLLOW`/`STAY` + `"跟我来"`/`"在这里等我"` = `0` provider calls, cancel/timeout/exception recovery, `JAVA_LIVE` fail-closed red line with `0` replies and `0` spy-test-provider calls).
     - **L1 单测 (New J1)**: `JavaTurnRuntimeTest` **12/12**, `OfflineTestModelProviderTest` **6/6**, `AriaBridgeServiceNativeTest` **6/6**, `MainHandCaptureTest` **5/5**, `ProtocolContractTest` **1** new J1 test (+ **3** pre-existing) = **30** new J1 L1 tests (**37** new J1 tests total with QA L2).
     - **L1 单测 (Pre-Existing Zero Regression)**: `DialogueViewStateTest` **10/10**, `AriaBridgeServiceTest` **6/6**, `SnapshotCaptureFidelityTest` **5/5**, `AriaWorldDataAndGuardTest` **4/4**, `AriaHttpClientTest` **3/3**, `ProtocolContractTest` **3** pre-existing = **31/31** pre-existing tests.
2. **Real Headless Minecraft 1.21.1 + NeoForge 21.1.268 GameTest Server (`L3 真实 MC GameTest`)**
   - Command: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon`
   - Outcome: **PASS (`BUILD SUCCESSFUL in 18s`)** — **5/5 real `@GameTest` passed in `586.6 ms`**
   - Confirmed `AriaMod` common bootstrap initialized with safe default `runtimeMode=JAVA_LIVE`; confirmed `j1PureJavaHeldItemQaEndToEnd` passed on a real `ServerPlayer` with real vanilla `minecraft:compass`, real Create `create:brass_hand`, empty hand, save switch reset, and `JAVA_LIVE` fail-closed error (`live_provider_not_configured`); confirmed 22 mods loaded (`2,749` items, `2,748` tested ok, `4,947` recipes, `0` serialization failures).
3. **Distributable Mod JAR & Isolation Audit**
   - Artifact: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`238,125` bytes, SHA-256 `7f7c441369b431367c312e6c56b6108b47cfd5a1c593adbf7730e6d5d7ece111`, `117` entries)
   - Outcome: **PASS** — Contains `JavaTurnRuntime.class`, `OfflineTestModelProvider.class`, `HeldItemSnapshot.class` (all Java 21 `major version: 65`); `0` `gametest` classes; `0` third-party mod classes/JARs; `0` `.env`/credentials/scripts; `0` client-class references across `77` common classes.
4. **Legacy Python Loopback Reference Regression *(旧版 Python 回环参考回归 — NOT J1 Pure-Java Evidence)***
   - Command: `env -u ARIA_LLM_API_KEY .venv/bin/python scripts/verify_bridge_roundtrip.py`
   - Outcome: **PASS (exit 0)** — `JAVA_PYTHON_BRIDGE_E2E_OK: turns=2, entries=2, bubble=好，我跟着你。, connection=CONNECTED_FAKE`. Confirms backward compatibility of preserved `LEGACY_PYTHON_HTTP` reference path only.

## J1 Unverified Boundaries (`未验证项`)

- **Windows 11 Interactive OpenGL GUI & Chinese IME**: Headless Linux environment lacks `DISPLAY`/OpenGL client runtime; in-game rendering, `EditBox` Chinese IME composition, and interactive right-click NPC dialogue remain manual Windows 11 acceptance items.
- **Real Cloud LLM Intelligence & Client Key Storage**: Intentionally outside J1 scope (`JAVA_LIVE` fails closed with `live_provider_not_configured` until J2 implements cloud HTTP provider and client-side key management).
- **Non-Blocking Observations**: `OBS-J1-001` (legacy `neoforge.mods.toml` description text), `OBS-J1-002` (`Runnable::run` UI executor inside `j1PureJavaHeldItemQaEndToEnd` GameTest helper), and `OBS-J1-003` (`onPendingChanged(false)` preceding `onError("timeout")` skips `draftInput` auto-restore). See `qa/j1_verification.md` §5 for details.


---

# J2 Pure-Java Cloud LLM Integration & In-Game Settings UI — Independent QA Acceptance Addendum (`v1.4.0-java-j2`)

- **Role**: QA (Independent black-box verification & release package auditor)
- **Baseline**: `main` @ `6dd8373358b633a071d726c87f95c42765c4791c` + BE (`OpenAiCompatibleCloudProvider`, `CloudConfigManager`, `SessionCredentialStore`, `SecretRedactor`, `JavaTurnRuntime`), UX (`SettingsViewState`, `AriaSettingsScreen`, `AriaDialogueScreen`, `DialogueViewState`, `UxClientHooks`), and Lead wiring (`McRegistrationHooks`, `AriaClientMod`, `AriaBridgeService`, `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`, `neoforge.mods.toml`)
- **Exclusive Paths Added/Updated in J2**:
  - `mod/src/test/java/com/aria/companion/qa/J2CloudIntegrationBlackBoxTest.java` (21 independent black-box L2 JUnit 5 scenarios against QA-owned `127.0.0.1` mock OpenAI HTTP servers; `J1NativeJavaBlackBoxTest.java` untouched)
  - `qa/j2_verification.md` (full 20+ item acceptance matrix, layer separation, mock-vs-real boundary, and JAR audit details)
  - `reports/QA.md` (this J2 addendum; historical Stage 2/3 and J1 records preserved verbatim above)
- **J2 Independent Verdict**: **APPROVED** (`0` blocking defects; `0` production edits; `0` `.env` reads; `ARIA_LLM_API_KEY` unset across all runs; `0` external network requests; `0` Python/Node processes; `2` non-blocking observations logged in `qa/j2_verification.md` §5; `OBS-J1-001` & `OBS-J1-003` confirmed closed)

## J2 Verification Commands & Exact Layer-Separated Results (2026-12-16)

1. **Java 21 Toolchain + Full JUnit 5 Suite (`L1 单测 + L2 纯 Java 黑盒集成`, Zero Python / Zero Node / Port 8765 Closed)**
   - Command: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`
   - Outcome: **PASS (`BUILD SUCCESSFUL in 25s`)** — **118/118 passed, 0 failed, 0 errors, 0 skipped**
   - Layer split:
     - **L2 纯 Java 黑盒集成 (New J2 QA)**: `J2CloudIntegrationBlackBoxTest` **21/21** — covers all 20 required J2 scenarios + security boundary extensions (ZH & EN held-item Q&A via `SettingsViewState` + `CloudConfigManager` + `McRegistrationHooks.createBridgeService` + `AriaBridgeService` + `DialogueViewState`; missing key `0` HTTP; `401`/`403` echoed-secret redaction & `0` retries; `429` `0` retries + draft restore; `500`/`503` `0` retries + recovery; HTTP/capture/streaming timeouts + recovery; malformed JSON; empty/`<think>`-only rejection; >131,072B `Content-Length` & chunked rejection; user cancel + late-reply discard; `A -> B` & `A -> null -> B` save switches with `0` cross-talk; single-display & `requestId` dedup; `aria-cloud.json` key-free + endpoint-switch non-forwarding to Mock B + `302` `Redirect.NEVER` + untrusted `RUN_COMMAND`/`FOLLOW` forced to `NONE` + unsafe URL & >65KB request cap + `dispose()` key wipe; exact reported vs strictly-`null` omitted token usage; intact `JAVA_OFFLINE_TEST`; `JAVA_LIVE` never silently fakes; `0` cloud calls on startup/join/settings/24 ordinary events/local `FOLLOW`/`STAY`/`"跟我来"`/`"在这里等我"`; port `8765` closed & `clear()` reset).
     - **L1 单测 (New J2 BE/UX/Lead/MC)**: `OpenAiCompatibleCloudProviderTest` **9/9**, `SettingsViewStateTest` **8/8**, `SecretRedactorTest` **3/3**, `CloudConfigManagerTest` **2/2**, `SessionCredentialStoreTest` **2/2**, plus **5** additive J2 tests in `JavaTurnRuntimeTest` (+2), `DialogueViewStateTest` (+1), `AriaBridgeServiceNativeTest` (+1), `ProtocolContractTest` (+1) = **29** new J2 L1 tests (**50** new J2 tests total with QA L2).
     - **Preserved J1 & Pre-Existing Zero Regression**: `J1NativeJavaBlackBoxTest` **7/7** (untouched) + **61** preserved L1 tests = **68/68** passed.
2. **Real Headless Minecraft 1.21.1 + NeoForge 21.1.268 GameTest Server (`L3 真实 MC GameTest`)**
   - Command: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon`
   - Outcome: **PASS (`BUILD SUCCESSFUL in 18s`)** — **6/6 real `@GameTest` passed in `656.6 ms`**
   - Confirmed `AriaMod` initialized with `runtimeMode=JAVA_LIVE`; confirmed `j1PureJavaHeldItemQaEndToEnd` and `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd` (`create:brass_hand`, `promptTok=112`, `compTok=28`, `hits=1`, missing-key `0` HTTP fail-closed) both passed on real `ServerPlayer` with 22 loaded mods (`2,749` items, `2,748` tested ok, `2,219` recipes, `0` serialization failures).
3. **Production Mod JAR Build & Security/Isolation Audit (`产物与安全隔离审计`)**
   - Command: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew jar --no-daemon` + JDK 21 `jar`/`javap` & secret/isolation scans
   - Artifact: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`327,706` bytes, SHA-256 `e7b6a5147aec9c016e2d81968872c55778f2bc320b2a29b675a2e2135a6ac719`, `126` files / `142` entries)
   - Outcome: **PASS** — All **121/121** `.class` files compiled to Java 21 (`major version: 65`), all J2 classes present, `META-INF/neoforge.mods.toml` updated to pure-Java description, `0` gametest classes, `0` third-party mods/JARs, `0` secrets/scripts, and `0` client-class references across all **`98`** common classes.

## J2 Unverified Boundaries (`未验证项` — Mock Server vs. Real Cloud & Headless Limits)

- **Real External Cloud LLM Endpoints**: All J2 automated checks ran strictly against local `127.0.0.1` mock OpenAI HTTP servers with `ARIA_LLM_API_KEY` unset; real vendor TLS/proxy paths, live rate-limit/billing behavior, and real LLM Minecraft modpack reasoning quality remain unverified until live user testing with a user-supplied key.
- **Windows 11 Interactive OpenGL Client GUI & Chinese IME**: Headless Linux container lacks `DISPLAY`/OpenGL runtime; live `AriaSettingsScreen` / `AriaDialogueScreen` rendering, masked `EditBox` clipboard/narrator behavior, and Chinese IME composition remain manual Windows 11 acceptance items.
