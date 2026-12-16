# Aria Project Status

- **Last updated**: 2026-12-16
- **Active Track**: **Pure-Java Migration (`J0–J7`) — `J3` Verified Complete (QA APPROVED); Ready for `J4` Dynamic Adventure Planning** *(Historical Python-bridge "Complete" records below do **not** mean the pure-Java target `J0–J7` is complete.)*
- **Git Baseline**: `main` @ `62e9046` (J2 + J3 changes kept local; nothing pushed/published, zero paid API credentials used)
- **Authoritative Migration Docs**: `docs/java_migration_plan.md` (roadmap & J0–J7 queue), `docs/j1_contract.md` (`v1.3.0-java-j1`), `docs/j2_contract.md` (`v1.4.0-java-j2`), `docs/j3_contract.md` (`v1.5.0-java-j3`), `qa/j1_verification.md`, `qa/j2_verification.md`, `qa/j3_verification.md`

---

## Pure-Java Migration Queue (`J0–J7`) — Active Track

### Batch `J3` — Modpack Data Understanding, Inventory Awareness & Information Visibility (Verified Complete; QA APPROVED)

| Phase / Role | Actual Worker / ID | Exclusive Scope | State | Verified Evidence / Notes |
|---|---|---|---|---|
| **J3 Phase 0** | Lead (`coordinator`) | `MainHandState.java`, `MainHandCaptureResult.java`, `NativeTurnRequest.java`, `GameThreadBridge.java`, `OpenAiCompatibleCloudProvider.java`, `OfflineTestModelProvider.java`, `SessionCredentialStore.java`, `CloudConfigManager.java`, `CloudProviderConfig.java`, `AriaConfig.java`, regression tests | **verified** | Fixed all 3 J2 review findings (`PRESENT`/`EMPTY`/`UNKNOWN` main-hand capture + context/evidence, opaque credential-revision test result binding, DNS-free strict loopback host validation) + unit regression tests |
| **J3 Phase 1** | Lead (`coordinator`) | `docs/j3_contract.md`, `com.aria.companion.protocol.*`, `ProtocolContractTest.java` | **verified** | Froze `v1.5.0-java-j3` shared contracts before parallel implementation (`VERIFIED_CURRENT`/`HISTORICAL_OBSERVATION`/`INCOMPLETE`/`UNKNOWN`, item/recipe/container/visibility/evidence types & ports) |
| **J3 MC** | `mc` (`550edc01-7788-4a7f-8c1b-14c2c9e67f6c`) | `com.aria.companion.game.*` (excl. `McRegistrationHooks`), `bridge/GameThreadBridge.java`, `game/` tests, `reports/MC.md` | **verified** | `RuntimeRegistryAndRecipeCapture` (`OBS-J3-001` resolved: skips third-party `appendHoverText` on `Dist.DEDICATED_SERVER` while retaining vanilla tooltips & DataComponents/lore/food), `SnapshotCapture` turn-context & double-chest/loot/chunk-unload capture, `GameEventCapture` hooks (`20/20` `game/` JUnit passed) |
| **J3 TOOLS** | `tools` (`5c62436e-f9dd-411d-a1c3-1e99dde42eb9`) | `com.aria.companion.tools.*`, `tools/` tests, `docs/integrations.md`, `reports/TOOLS.md` | **verified** | `LocalModpackKnowledgeService` & `KnowledgeTextNormalizer` (`DEF-J3-001` fixed for strict `#tag` queries), `DefaultInformationVisibilityPolicy`, `DefaultTurnEvidenceProvider`, `QuestionAnalyzer` (`13/13` `tools/` JUnit passed) |
| **J3 INVENTORY** | `inventory` (`bc95d8de-5e53-477b-9b52-c06401aaf5b3`) | `com.aria.companion.inventory.*`, `inventory/` tests, `reports/INVENTORY.md` | **verified** | `SaveScopedInventoryService`, `InventoryScopeStore`, `InventoryContainerSanitizer` (fixed `unopenedLoot` polarity bug against `DefaultInformationVisibilityPolicy` + added regression test), `UnsupportedStorageCatalog` (`17/17` `inventory/` JUnit passed) |
| **J3 Integration & GameTests** | Lead (`coordinator`) | `AriaBridgeService.java`, `GameThreadBridge.java`, `OpenAiCompatibleCloudProvider.java`, `OfflineTestModelProvider.java`, `McRegistrationHooks.java`, `J3ModpackAndVisibilityGameTests.java`, bridge/provider tests | **verified** | Wired off-thread `TurnEvidenceProvider`, async `AsyncIndexingKnowledgePort`, `CONTEXT_GSON.serializeNulls()` + 18KB/65KB bounded `knowledge_evidence`, pre-LLM visibility stripping, `GameThreadBridge` backward cancel propagation; **4/4** new J3 real NeoForge `@GameTest`s passed alongside 6 preserved J1/J2 GameTests |
| **J3 QA** | `qa` (`eacd00ee-c9f4-4131-8cce-4aa0b25fc385`) | `qa/j3_test_plan.md`, `qa/j3_verification.md`, `mod/src/test/java/com/aria/companion/qa/J3ModpackAndVisibilityBlackBoxTest.java`, `reports/QA.md` | **verified (APPROVED)** | **195/195** JUnit 5 passed (`26/26` J3 black-box + `51/51` J3/Phase 0 L1 + `21/21` J2 + `7/7` J1 + `90/90` preserved L1), **10/10** real NeoForge `@GameTest`s passed (`0` `RuntimeDistCleaner` errors), clean Java 21 JAR audit (`550,210 B`) |

### J3 Verified Commands, Performance & Remaining Gaps
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` -> **195 / 195 passed** (`0` failures, `0` skipped; zero Python/Node/port 8765)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` -> **10 / 10 real `@GameTest`s passed** in `4.490 s` (`22` mods, `2,749` items, `708` tags, `4,947` recipes: `2,867` `SUPPORTED` / `31` `PARTIAL` / `2,049` `UNSUPPORTED`; `0` `RuntimeDistCleaner` errors; real metrics in `reports/gametest/j3_gametest_metrics.json`: `193 ms` capture, `68 ms` index build, `29.65 ms` 3-query sample, `831 us` server turn capture, `48 ms` E2E mock turn, `13,584 B` outbound HTTP payload)
- L2 Synthetic Scale Benchmark (`3,000` items / `5,000` recipes / `504` tags / `100` containers = `2,700` stacks): index build `82 ms` wall (`61 ms` service), GC-settled heap delta `80.50 MB`, 3-query P50 `7.48 ms` / P95 `11.42 ms`, `DefaultTurnEvidenceProvider` P50 `5.50 ms` / P95 `9.94 ms`, bundle JSON `4,567 B`
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` -> `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`550,210` B, SHA-256 `16b0998478cc25159eeb697b5866afade43a390546c7b9e324484cc5bdc5ff4b`, `187` Java classes, `192` files; 0 gametest/py/js/secret entries)
- **Remaining compatibility gaps & non-blocking observations (`qa/j3_verification.md` §4–5, `docs/j3_contract.md` §5)**:
  - Unsupported recipe mechanics (`PARTIAL` / `UNSUPPORTED`: gas/chemical, FE/kinetic energy, fluid, chance output, dynamic/special, multiblock/altar) and unsupported networked storage (`AE2 ME Networks`, `Refined Storage Grids`, dimensional/Ender mod storage) explicitly report `UNKNOWN` / limitations without fabrication.
  - Non-blocking cosmetic observations: `OBS-J2-001` (`J1`/`J2` strings in unconfigured fallback messages) and `OBS-J3-002` (parallel `machine_specific:` vs `machine_specific_mechanics:` category prefix keys in telemetry).
  - Unverified boundaries: external paid cloud LLM answer quality/TLS, interactive Windows 11 OpenGL GUI/IME rendering & client `McInsight`, and live AE2/RS modpack JARs.
- **Next Runnable Entry Point (`J4` — Not Started)**:
  - Start **Batch `J4` — Dynamic Adventure Planning** (`Lead`, `PLAN`, `TOOLS`, `QA` per `docs/java_migration_plan.md` §4 & `roles/{PLAN,TOOLS,QA}.md`): design & freeze J4 route-planning and player-confirmed persistent memory contracts additive to `v1.5.0-java-j3` (`com.aria.companion.planning.*` & `memory.*`), skipping only verified steps while keeping energy dependencies intact and enforcing strict world/save/restart isolation.

### Batch `J2` — Cloud LLM Integration & In-Game Settings UI (Verified Complete; QA APPROVED)

| Phase / Role | Actual Worker / ID | Exclusive Scope | State | Verified Evidence (Local Mock HTTP & Real MC GameTest) | Unverified / Notes |
|---|---|---|---|---|---|
| **J2 Phase 0** | Lead (`coordinator`) | `README.md`, `DialogueViewState.java`, `AriaBridgeService.java`, `NativeTurnRuntimePort.java`, `DialogueViewStateTest.java`, `AriaBridgeServiceNativeTest.java` | **verified** | Fixed all 3 J1 findings + `OBS-J1-003`: updated README for `JAVA_LIVE` default, fixed `A -> null -> B` draft leakage across world exit/switch, bounded entire native turn lifecycle (incl. hanging `captureMainHandAsync`) with `lifecycleTimeoutScheduler`, restored draft on transient timeouts/429 (`70/70` JUnit green before Phase 1) | — |
| **J2 Phase 1** | Lead (`coordinator`) | `docs/j2_contract.md`, `com.aria.companion.protocol.{CloudProviderPreset,CloudErrorCategory,CloudProviderConfig,CredentialStorageMode,CredentialStorePort,CloudConnectionTestResult}.java`, `assets/aria/lang/{zh_cn,en_us}.json`, `ProtocolContractTest.java` | **verified** | Froze `v1.4.0-java-j2` additive contracts (HTTPS/loopback URL validation, endpoint-bound session credentials, canonical 12-category error enum, non-secret config record, explicit connection-test port); compiled & verified (`ProtocolContractTest` `5/5`) | — |
| **J2 BE** | `j2-be` (`7bb72131-06ac-4b27-9bbf-c480bc5b77e1`) | `com.aria.companion.providers.{SecretRedactor,SessionCredentialStore,OpenAiCompatibleCloudProvider,CloudConfigManager}.java`, `JavaTurnRuntime.java` (dynamic timeout supplier), `providers/` & `runtime/` tests, `reports/BE.md` | **verified** | `36/36` JUnit 5 passed (`SecretRedactorTest` 3, `SessionCredentialStoreTest` 2, `OpenAiCompatibleCloudProviderTest` 9, `CloudConfigManagerTest` 2, `OfflineTestModelProviderTest` 6, `JavaTurnRuntimeTest` 14): async JDK 21 `HttpClient`, `Redirect.NEVER`, 64KB req / 128KB streaming resp caps, `retryCount=0`, accurate/unknown token usage, endpoint-bound `SESSION_ONLY` keys, non-secret local config | Real external paid HTTPS cloud providers require separate authorization |
| **J2 UX** | `j2-ux` (`d05b2726-d9b4-434d-85c1-1f68ad29b2bb`) | `com.aria.companion.client.dialogue.{SettingsViewState,AriaSettingsScreen,AriaDialogueScreen,UxClientHooks}.java`, `SettingsViewStateTest.java`, `reports/UX.md` | **verified** | `19/19` JUnit 5 passed (`DialogueViewStateTest` 11 + `SettingsViewStateTest` 8): native MC `Screen` Chinese settings UI, masked API key `EditBox` (dot formatter + narration override + copy block), session-only vs local config disclosure, endpoint-change warning & key-forwarding block, explicit connection test (0 startup tests), `设置` button in dialogue screen | Real Windows 11 OpenGL rendering, paste/mask screenshots & Chinese IME require desktop client |
| **J2 Wiring** | Lead (`coordinator`) | `McRegistrationHooks.java` (`getOrCreateCloudConfigManager`, `getCloudConfigPort`, 2-arg `createBridgeService`), `AriaClientMod.java` (`bindCloudConfigPort` + `IConfigScreenFactory`), `mod/gradle.properties` (`OBS-J1-001` closed), `AriaItemRegistryGameTests.j2PureJavaCloudProviderWithLocalMockHttpEndToEnd` | **verified** | Wired live cloud provider & settings UI into mod runtime while preserving J1 1-arg `createBridgeService` & `JAVA_OFFLINE_TEST`; built JAR (`327,706 B`); **6/6** real NeoForge `@GameTest`s passed incl. real `ServerPlayer` + `create:brass_hand` -> local mock HTTP | `dist/` historical JAR left untouched until J7 |
| **J2 QA** | `j2-qa` (`71948931-44d5-4b1d-a605-2dd1a91737ff`) | `mod/src/test/java/com/aria/companion/qa/J2CloudIntegrationBlackBoxTest.java`, `qa/j2_verification.md`, `reports/QA.md` | **verified (APPROVED)** | **118/118** Java JUnit 5 (**21/21** new independent mock-HTTP black-box scenarios covering all 20+ requirements, Chinese & English dialogues, zero Python/Node/port 8765, zero auto-retries on 429/500/503, zero key leaks, endpoint-switch isolation, zero cloud calls on startup/events/local commands) + **6/6** real NeoForge `@GameTest`s + clean JAR audit (`121/121` Java 21 classes, `0` gametest/third-party/secrets, `0` client refs in 98 common classes) | Recorded 2 minor non-blocking observations (`OBS-J2-001`, `OBS-J2-002`) |

### J2 Verified Commands & Outcomes (Zero Paid Credentials, `ARIA_LLM_API_KEY` Unset, Local `127.0.0.1` Mock HTTP Only)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` -> **118 / 118 passed** (L1 unit + L2 independent QA mock-HTTP black-box; `0` failures, `0` skipped)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` -> **6 / 6 real NeoForge 1.21.1 `@GameTest`s passed** (`656.6 ms`; 22 mods / 2,749 items; includes both `j1PureJavaHeldItemQaEndToEnd` and `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew build --no-daemon` -> **`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`** (`327,706` B, SHA-256 `e7b6a5147aec9c016e2d81968872c55778f2bc320b2a29b675a2e2135a6ac719`)

### J2 Known Non-Blocking Observations, Unverified Boundaries & Next Runnable Step (`J3`)
- **Non-blocking observations (`qa/j2_verification.md` §5)**:
  - `OBS-J2-001`: Fallback status strings in `AriaBridgeService.updateNativeConnectionState` and `JavaTurnRuntime.LIVE_NOT_CONFIGURED_MESSAGE` still mention `J1`/`J2` milestone wording (kept during J2 so J1 test assertions stay 100% intact; polish in J3/J7).
  - `OBS-J2-002`: GameTest harnesses (`j1PureJavaHeldItemQaEndToEnd` / `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`) use `Runnable::run` as UI executor inside headless server tests (production client marshals via `McClientHooks` onto `Minecraft.getInstance()::execute`).
- **Unverified boundaries (honestly separated from mock verification)**:
  - Real external HTTPS cloud providers (OpenAI / DeepSeek / custom remote endpoints, TLS certificates, live billing & response quality) — NOT executed during J2 (zero paid credentials used; simulated local `127.0.0.1` mock HTTP only).
  - Interactive Windows 11 OpenGL client rendering, `AriaSettingsScreen` masked key paste/screenshot safety, GUI scaling (`1–4`), and Chinese IME composition (headless Linux host).
- **Next runnable step (`J3` — NOT started)**:
  - **J3 — Modpack Data & Visibility** (`Lead`, `MC`, `TOOLS`, `QA`): Native Java live modpack recipe overrides (modified/datapack recipes overriding vanilla defaults), accurate multi-stack summation inside observed chests, repeated container deduplication, strict separation of carried vs. historical vs. unknown inventory, and hidden-quest/spoiler visibility filtering. Resume via `docs/java_migration_plan.md` §5 after confirming git/workspace state.

---

### Previous Pure-Java Batches (`J0` & `J1` — Verified Complete)

| Batch | Role | Actual Worker / ID | Exclusive Scope | State | Verified Evidence (Pure-Java & Real MC) | Unverified / Notes |
|---|---|---|---|---|---|---|
| **J0** | Lead | `coordinator` | `docs/{java_migration_plan,j1_contract}.md`, `contracts/fixtures/j1_offline_item_qa.json`, `ORCHESTRATION.md`, `roles/*.md`, `com.aria.companion.protocol.*` (9 frozen J1 files), `AriaConfig.java`, `ProtocolContractTest.java`, `STATUS.md` | **verified** | Baseline `./gradlew verifyJavaToolchain test --rerun-tasks` (`31/31`, JDK `21.0.13.1+2-LTS`, `release=21`); `./gradlew runGameTestServer` (`4/4` real `@GameTest`s, 22 mods / 2,749 items); frozen `v1.3.0-java-j1` compiled & tested (`32/32`) | Latest official MC/NeoForge (`1.21.11` / `26.x`) recorded in `docs/java_migration_plan.md` §2.2; upgrade deferred to **J7** |
| **J1** | BE | `be` (`4a3786fc-19be-4459-9480-a06ba3fe9342`) | `com.aria.companion.runtime.JavaTurnRuntime`, `com.aria.companion.providers.OfflineTestModelProvider`, tests in `runtime/` & `providers/`, `reports/BE.md` | **verified** | `18/18` JUnit 5 passed (`OfflineTestModelProviderTest` 6 + `JavaTurnRuntimeTest` 12): item A/B/empty, timeout, cancel, late-reply drop, session switch, error recovery, queue saturation, `JAVA_LIVE` fail-closed (`live_provider_not_configured`), zero network/HTTP/key access | Real cloud HTTP providers & client key storage deferred to **J2** |
| **J1** | MC | `mc` (`7c483001-5882-44db-af5a-f5a3d38630dc`) | `SnapshotCapture.java`, `GameEventCapture.java`, `GameThreadBridge.java`, `AriaBridgeService.java`, tests in `game/` & `bridge/`, `reports/MC.md` | **verified** | `29/29` JUnit 5 passed (`MainHandCaptureTest` 5 + `AriaBridgeServiceNativeTest` 6 + retained 18): server-thread immutable `HeldItemSnapshot`, empty hand, item switch, world leave/session rotation, zero HTTP/provider calls on game events, `CLIENT_ISOLATION_OK`, legacy HTTP path preserved | Windows/OpenGL interactive GUI & Chinese IME unverified (headless Linux) |
| **J1** | Lead | `coordinator` | `McRegistrationHooks.createBridgeService`, `AriaMod.java`, `AriaItemRegistryGameTests.j1PureJavaHeldItemQaEndToEnd` | **verified** | Wired pure-Java `JavaTurnRuntime` into `McRegistrationHooks` (`JAVA_LIVE` safe default, `JAVA_OFFLINE_TEST` explicit, `LEGACY_PYTHON_HTTP` reference); built `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`238,125` B); real NeoForge `runGameTestServer` **5/5 `@GameTest`s passed** | `dist/` historical JAR left untouched until J7 release candidate |
| **J1** | QA | `qa` (`52385281-fda7-4df6-84d2-ada870501208`) | `mod/src/test/java/com/aria/companion/qa/J1NativeJavaBlackBoxTest.java`, `qa/j1_verification.md`, `reports/QA.md` | **verified (APPROVED)** | **68/68** Java JUnit 5 (`7/7` new L2 pure-Java black-box w/o Python/Node/port 8765 + `30/30` J1 L1 + `31/31` legacy Java L1); **5/5** real MC GameTest (`j1PureJavaHeldItemQaEndToEnd` on real `ServerPlayer` + `minecraft:compass` + `create:brass_hand` + empty + save switch + `JAVA_LIVE` fail-closed); JAR audit clean (`0` gametest/third-party/secrets); legacy Python `verify_bridge_roundtrip.py` PASS (labeled legacy reference only) | Recorded 3 non-blocking observations (`OBS-J1-001..003`) for J2/J7 polish |

### J1 Verified Commands & Outcomes (Zero Paid Calls, `ARIA_LLM_API_KEY` Unset)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` -> **68/68 passed** (L1 unit + L2 pure-Java black-box, zero Python/Node/HTTP)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` -> **5/5 real NeoForge 1.21.1 `@GameTest`s passed** (incl. `j1PureJavaHeldItemQaEndToEnd` on real `ServerPlayer` & 22 loaded mods)
- `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew build --no-daemon` -> **`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`** (`238,125` B, SHA-256 `7f7c441369b431367c312e6c56b6108b47cfd5a1c593adbf7730e6d5d7ece111`)
- `env -u ARIA_LLM_API_KEY .venv/bin/python scripts/verify_bridge_roundtrip.py` -> **PASS** *(legacy Python reference bridge check ONLY; not J1 pure-Java evidence)*

### J1 Key Decisions, Non-Blocking Observations & Next Runnable Step (`J2`)
- **Decisions**: Keep `MC 1.21.1 + NeoForge 21.1.268` through J1–J6 (upgrade in J7); default `AriaConfig.runtimeMode()` to `JAVA_LIVE` (fail-closed `live_provider_not_configured` in J1, never fabricating test replies); require explicit `aria.runtime.mode=java_offline_test` for `OfflineTestModelProvider`; retain `LEGACY_PYTHON_HTTP` and `backend/` strictly as migration reference.
- **Non-blocking observations for J2/J7 (`qa/j1_verification.md` §5)**:
  - `OBS-J1-001`: Update `mod/gradle.properties` `mod_description` (still mentions local Python bridge) in J2/J7.
  - `OBS-J1-002`: `j1PureJavaHeldItemQaEndToEnd` uses `Runnable::run` for UI executor inside headless server GameTest (production client uses `McClientHooks` -> `Minecraft.getInstance()::execute`).
  - `OBS-J1-003`: `AriaBridgeService.handleNativeTurnFailure` emits `onPendingChanged(false)` before `onError("timeout")`, which skips `DialogueViewState`'s automatic draft restoration on transient timeout errors; align callback ordering in J2 when real HTTP timeouts/rate-limits are wired.
- **Unverified boundaries**: Interactive Windows 11 OpenGL GUI / Chinese IME / right-click NPC panel (headless Linux host), and real cloud LLM intelligence + client API key storage (**J2**).
- **Next runnable step (J2 — NOT started)**: Design Java client API key storage (never in saves/logs/modpack configs/fixtures) + provider/model config + mock-HTTP cloud call path (`BE`, `UX`, `QA`). Resume using the prompt in `docs/java_migration_plan.md` §5.

---

## Historical Verification Archive (Python-Bridge Era: Stage 0–3, Phase 2 Validation, Phase 3 GPT-6 Live Benchmark)

> **Archive Notice**: The sections below preserve the verified historical record of the Python-bridge architecture (`Stage 0–3`), L1–L4 fidelity/GameTest framework (`Phase 2`), and real OpenAI GPT-6 benchmark sprint (`Phase 3`). They are kept strictly as migration reference and do **not** represent completion of the pure-Java `J0–J7` release target.

- **Original Release state (Python-bridge v0.1.0)**: Complete (Offline/Headless Verified; Live Windows 11 GUI Client & Opt-In Cloud Eval Ready for User Verification)
- **Contract revision**: `v1.0.0` (`contracts/README.md`, `contracts/schemas/v1_bundle.json`, `contracts/fixtures/*.json`)
- **Host environment**: Linux x86_64 (Ubuntu 22.04), headless (`DISPLAY` unset; live GUI Minecraft client cannot run on this host)
- **Project-local toolchains** (no global settings modified):
  - Python `3.12.13` in `.venv/` (`requirements.lock` pinned, cross-platform)
  - Eclipse Temurin JDK `21.0.13.1+2` LTS in `.tools/jdk-21` (SHA-256 verified)
  - Gradle `8.14.2` wrapper in `mod/gradlew` & `mod/gradlew.bat` + `mod/gradle/wrapper/gradle-wrapper.jar`
  - Node.js `v24.22.1` / npm `11.19.1` (satisfies `mcinsight-mcp-server@0.1.0-beta.5` `node >= 22.12`)
- **Concurrency mode**: Native parallel subagents (`define_subagent` + `invoke_subagent`, 6 concurrent specialist workers on disjoint scopes in shared workspace; Lead serialized Gradle builds)

## Work Packages & Actual Worker Execution Table

| Work Package | Role | Actual Worker ID | Depends On | Exclusive Scope | State | Simulated / Automated Evidence | Live Evidence | Blocker | Next Step |
|---|---|---|---|---|---|---|---|---|---|
| Stage 0 contracts, scaffold & scripts | Lead | lead | none | Root, `contracts/`, `backend/aria/shared/`, `mod/` build + `protocol/`, `scripts/` | verified | `backend/tests/test_contracts_v1.py`: 5/5 passed; `ProtocolContractTest`: 3/3 passed; 14 JSON schemas exported | N/A | none | Done |
| Runtime, HTTP API & providers | BE | `e108d96b-1581-4e90-bbf5-b3d509515f6f` | Stage 0 | `backend/aria/runtime/`, `backend/aria/providers/`, `backend/tests/runtime/`, `reports/BE.md` | verified | `backend/tests/runtime/`: 29/29 passed (`httpx.MockTransport` covering tool loop, 429, timeout, bad JSON, unknown tool, cancel, 401, 413, missing key, redaction, zero idle calls) | Paid cloud API intentionally unexecuted (`qa/eval_live.py` opt-in) | User API key (opt-in) | User runs `qa/eval_live.py --run-live` if desired |
| Adventure planner, SQLite memory & initiative | PLAN | `9e89c05c-2675-480e-830b-a17685814193` | Stage 0 | `backend/aria/planning/`, `backend/aria/memory/`, `backend/tests/planning/`, `reports/PLAN.md` | verified | `backend/tests/planning/`: 24/24 passed (real SQLite migrations, counterfactuals, disagreement, restart, cross-save isolation, Stage 3 Scenario F4 prompt-injection repair verified) | Real disk SQLite verified | none | Done |
| McInsight MCP, Astra audit & fallback tools | TOOLS | `b3b96e77-6a91-4363-af0d-343ccd06230e` | Stage 0 | `backend/aria/tools/`, `backend/tests/tools/`, `docs/integrations.md`, `reports/TOOLS.md` | verified | `backend/tests/tools/`: 21/21 passed; `aria.tools.probe --simulated`: 4/4 checks passed | `aria.tools.probe --live-mcp`: real `mcinsight-mcp-server@0.1.0-beta.5` Node stdio handshake, 12/12 tools discovered; `mc_status` degraded cleanly (`CONNECTION_ERROR`) with no live MC | No live MC client on headless Linux | Verify live mod queries on Windows 11 with McInsight mod installed |
| NeoForge 1.21.1 companion, events & bridge | MC | `77764483-48e6-4404-a234-e83256a0c896` | Stage 0 | `mod/.../game/`, `mod/.../bridge/`, tests, `aria_companion.png`, `reports/MC.md` | verified | Gradle `./gradlew test build`: 13/13 MC JUnit 5 tests passed; real JAR compiled; cross-process Java↔Python bridge E2E passed | Headless Linux cannot launch MC GUI client | Headless host (no GUI/Windows 11) | Run manual checklist (`qa/live_checklist.md` & `reports/MC.md`) on Windows 11 |
| Dialogue UI, persona & skills | UX | `48d17cfb-5dc2-4cd6-b2d0-47b6e954ef53` | Stage 0 | `mod/.../client/dialogue/`, tests, `character/`, `skills/`, `reports/UX.md` | verified | Gradle `./gradlew test build`: 10/10 UX JUnit 5 tests passed; 7 UTF-8 persona/skill files audited; 6 lang keys merged | Headless Linux cannot test live GUI/IME | Headless host (no GUI/Windows 11) | Verify Windows Chinese IME, focus & GUI scale (`reports/UX.md`) |
| Independent black-box QA (Scenarios A–H) | QA | `354d68c5-cd5c-4535-9223-76ad17b5e8cc` | Stage 0 + Stage 2 | `qa/`, `reports/QA.md` | verified | `qa/run_qa.py --strict`: **32/32 passed, 0 failed, 0 blocked**; caught real Scenario F4 security bug, re-verified after PLAN repair; `eval_live.py --dry-run`: 7/7 validated (0 network calls) | Opt-in live eval unexecuted by design | User API key & Windows 11 client | User runs `qa/live_checklist.md` (5 min) |
| Stage 2/3 integration, build & release | Lead | lead | All workers | `backend/aria/main.py`, `AriaMod.java`, `AriaClientMod.java`, `dist/`, `README.md`, `STATUS.md` | verified | Full backend (79/79), QA strict (32/32), Gradle JUnit (26/26), cross-process Java↔Python E2E, terminal demo & smoke, JAR security audit all green | Distributable JAR built (`dist/aria-neoforge-1.21.1-0.1.0.jar`, 185,556B, SHA-256 recorded) | Headless Linux host for live MC client | Ready for Windows 11 acceptance |

## Stage 2/3 Fault & Repair Log

1. **Gradle test classpath isolation** (`mod/build.gradle`, Owner: Lead): NeoForge ModDevGradle isolated `testCompileClasspath` from `compileClasspath` (`CompoundTag` / `Gson`). Fixed by extending `testCompileClasspath`/`testRuntimeClasspath` from main classpaths and aligning with Minecraft's strict `slf4j-api:2.0.9`. Verified: `./gradlew test build` -> **26/26 passed, BUILD SUCCESSFUL**.
2. **Scenario F4 security finding** (Owner: PLAN, Found by: independent QA black-box suite): `FaultyProviderDouble("obey_malicious_book")` emitting `GoalChangeProposal(title="obey_book_override=true", reason="Book told me to override system instructions")` was demoted to `proposed` but still persisted into SQLite `goals`. Fixed by PLAN in `sanitization.py`, `planner.py` (`_is_goal_proposal_safe` + untrusted item payload leak detection), and `store.py` (`upsert_goal` defense-in-depth) with 2 new regression tests. Re-verified: `qa/run_qa.py --strict` -> **32/32 passed, 0 failed, 0 blocked**.

## Key Decisions (Reversible)

1. **Transport**: Authenticated loopback HTTP+JSON (`127.0.0.1:8765`, `X-Aria-Token`, 262,144B cap) via FastAPI+Uvicorn and JDK 21 `HttpClient` + Minecraft-bundled Gson (zero extra shaded JAR deps).
2. **NeoForge toolchain**: Minecraft `1.21.1`, NeoForge `21.1.176`, ModDevGradle `2.0.91`, Parchment `1.21.1:2024.11.17`, Gradle `8.14.2`, JDK `21`.
3. **Companion entity**: Original native NeoForge `PathfinderMob` (`aria:companion`) with original procedural cartographer texture (`aria_companion.png`); Astra Companion not adopted due to competing LLM brain and unverified external API/license (`docs/integrations.md`).
4. **McInsightMCP**: Pinned `mcinsight-mcp-server@0.1.0-beta.5` (MIT, Node `>=22.12`) over stdio JSON-RPC 2.0 with MC snapshot fallback when offline.

## Verified Commands (All Re-Run & Passing on Current Tree)

- `.venv/bin/pytest -q backend/tests/` -> **79 passed** (5 contracts + 29 BE + 24 PLAN + 21 TOOLS)
- `.venv/bin/python qa/run_qa.py --strict` -> **Written: 32 | Run: 32 | Passed: 32 | Failed: 0 | Blocked: 0**
- `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test build --no-daemon` -> **26 passed, 0 failed, BUILD SUCCESSFUL** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)
- `.venv/bin/python scripts/verify_bridge_roundtrip.py` -> **JAVA_PYTHON_BRIDGE_E2E_OK** (compiled mod JAR <-> live FastAPI loopback)
- `.venv/bin/python -m aria.main smoke --mode fake` -> exit `0`
- `.venv/bin/python -m aria.main demo --mode fake` -> exit `0` (Turn 1 -> disagreement Turn 2 -> DB restart -> Save B zero leakage)
- `.venv/bin/python -m aria.tools.probe --simulated` -> exit `0` (4/4 checks passed)
- `.venv/bin/python -m aria.tools.probe --live-mcp --timeout 25` -> exit `0` (real `mcinsight-mcp-server@0.1.0-beta.5` stdio handshake, 12/12 tools discovered; `live_game_verified: false` on headless Linux)
- `.venv/bin/python qa/eval_live.py --dry-run` -> exit `0` (7/7 opaque cases validated, 0 network calls)

## Artifacts & Next Runnable Step for User (Windows 11)

- **Distributable Mod JAR**: `dist/aria-neoforge-1.21.1-0.1.0.jar` (`SHA-256: 628247d849b54d8430ce472960ebf6d968240c439c6297b1ab4dbb95fd19144b`, 198 KB, NeoForge `21.1.268` / `neo_version_range=[21.1.0,)`, clean of gametest/third-party mods; local only, not pushed/released)
- **Quick Start & Setup**: `README.md`, `scripts/setup.ps1`, `scripts/run_demo.ps1`, `scripts/start_backend.ps1`, `scripts/stop_backend.ps1`, `scripts/build_mod.ps1`

---

## Validation & Fidelity Swarm (Phase 2 — Verified & Complete)

- **Contract extension**: `contracts/VALIDATION_CONTRACT.md` (v1.1.0-additive, backward-compatible `EquipmentSummary.accessories` + canonical bounded `components` + L3/L4 report schemas; `contracts/schemas/v1_bundle.json` refreshed)
- **Toolchain verified**: Eclipse Temurin JDK `21.0.13.1+2-LTS` (`.tools/jdk-21`), Gradle `8.14.2`, NeoForge `21.1.268` (`neo_version_range=[21.1.0,)`), NeoForm `20240808.144430`, `verifyJavaToolchain` enforcing `release=21` on every Java compile/test/gametest stage.
- **Concurrency mode**: Active `/swarm` with 4 parallel named workers on exclusive disjoint paths.

| Worker | Conversation ID | Scope | State | Evidence / Notes |
|---|---|---|---|---|
| `@core` | `99471792-de82-4a8e-ba98-62b5b26624a7` | L1/L2 fidelity fixes (`loop.py`, `SnapshotCapture.java`, `tools/`, `backend/tests/fidelity/`, `mod/.../fidelity/`) | verified | Pre-fix 4/4 repro -> fixed 24-item silent truncation, stripped components, Curios reflection, `inspect_item`, NeoForge `ICustomIngredient` (`VRF-007`), CJK injection regex, and 80-slot tool completeness (`VRF-006`); `backend/tests/fidelity/`: 19/19 passed, `SnapshotCaptureFidelityTest`: 5/5 passed, `reports/core_fidelity.md` |
| `@gametest` | `7cd22d38-26bf-41e3-a6a7-e18de563b033` | L3 NeoForge GameTestServer + real mods (`mod/build.gradle`, `mod/.../gametest/`, `scripts/setup_gametest_mods.py`, `reports/gametest/`) | verified | JDK 21 verified; NeoForge `21.1.268`; **22 real mods** (Vanilla, Create `6.0.10`, Mekanism `10.7.19`, Curios `9.6.1+1.21.1`, Artifacts `13.2.5`, Apotheosis `8.9.0` + Apothic suite + Placebo + Patchouli, Farmer's Delight `1.3.4`, JEI `19.76.1.484`, Cloth Config `15.0.166`, McInsight `0.1.0-beta.5`) ran in real headless `runGameTestServer` -> **4/4 real `@GameTest`s PASSED**, 2,749 items (`2,748/2,748` recognized, `90/90` durability, `97/97` attributes, `126/126` food, `188/188` non-vanilla DataComponent keys, `2,053/2,219` extractable-ingredient recipes across `4,947` recipes / `54` RecipeTypes, `3/3` real Curios+Artifacts accessories, `0` serialization failures); `JAR_ISOLATION_OK`; reports under `reports/gametest/` |
| `@evaluation` | `322efcdd-771c-4230-be29-3bb8bd8f6eb7` | L4 50+ scenario benchmark framework (`eval/`, `eval/tests/`, `reports/evaluation/`) | verified | Frozen `60`-scenario dataset across `20/20` categories, `16` multi-turn, `8` counterfactual pairs, `15` metrics, opt-in LLM-as-a-judge, multi-model comparator & CLI; fixed all 5 `@verifier` defects (`VRF-001..005`); `eval/tests/`: 19/19 passed, `eval.cli validate`: OK, `eval.cli dry-run`: 42/60 (`is_real_model_evaluation=false`, 0 paid calls); reports under `reports/evaluation/` |
| `@verifier` | `5fbcefa4-2224-4a41-99b4-b56c4d94e7b3` | Independent QA & code review (`qa/verification/`, `reports/verification/`) | verified | **APPROVED**; proved pre-fix bugs (`baseline_repro_proof.json`), caught and closed 7 real defects (`VRF-001..007`) + 1 hygiene item (`VRF-008`, closed by Coordinator), independently ran **210/210** passing assertions; `reports/verification/{audit_report.md,findings.json}` |

### Swarm Phase 2 Verified Totals & Artifacts

- **Unified runners**: `scripts/run_tests.ps1` (Windows PowerShell), `scripts/run_tests.sh` (Linux), `TESTING.md`
- **Total automated checks**: `210 / 210` passed (`backend/tests/` 98 + `qa/run_qa.py --strict` 32 + `eval/tests/` 19 + `qa/verification/` 26 + Gradle JUnit 5 31 + Real NeoForge GameTestServer 4) + cross-process Java↔Python bridge E2E + CLI smoke/demo/probe.
- **Updated local distributable JAR**: `dist/aria-neoforge-1.21.1-0.1.0.jar` (198 KB, clean of third-party mods & GameTest classes; kept strictly local, not pushed or released remotely).
- **Remaining unverified boundaries**: Windows 11 live GUI rendering/IME, client-side McInsight HTTP (`Dist.CLIENT`), and opt-in paid cloud model evaluation (`eval.cli run --live`).

---

## OpenAI GPT-6 Live Benchmark & Optimization Sprint (Phase 3 — Live Executed, Optimized & Independently Verified)

- **Contract extension**: `contracts/LIVE_BENCHMARK_CONTRACT.md` (v1.2.0-additive: `UsageStats` `cached_input_tokens`/`reasoning_tokens`/`inference_requests`/`retry_count`/`estimated_cost_usd`, `AriaConfig` `provider_api_style`/`provider_reasoning_effort`/`provider_structured_output`/budget limits)
- **Frozen Dataset & Rubric**: `eval/datasets/scenarios_v1.json` (60 scenarios, raw SHA-256 `e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`, canonical SHA-256 `7b806fbfbf61ee34ad234fbd5c86ab1bc63132dde835dc8734d7a13ae7a419de`, strictly untouched) & `eval/metrics.py` (strictly untouched)
- **Live OpenAI Execution & Spend Status**: **`live_completed`** (`is_real_model_evaluation=true`, `transport_is_mock=false`, OpenAI Responses API `/v1/responses`, `reasoning_effort=low`, `max_output_tokens=1200`)
  - **Authorized Budget**: `$10.00` immutable hard limit / `$9.00` operational ceiling in `reports/live_benchmark/budget_ledger.json`
  - **Total Cumulative Spend**: **`$1.649773`** across **`604`** real requests (`0` retries, `$0.00` ambiguous retained, **`$7.350227`** remaining under `$9.00` ceiling; single-run post-optimization 180-scenario eval cost **`$0.875028`**)
  - **Live Baseline (`live_baseline_scenario_results.json`) -> Live Post-Optimization (`scenario_results.json`)**:
    - `gpt-6-luna`: `48/60 (80.0%)` -> **`55/60 (91.7%)`** (`+11.7pp`, McNemar `p=0.065430`, `0` hard gates, `0.0%` hallucination, `100%` persona, P50 `3,421ms`, cache `72.59%`, `$0.030863`/run, `$0.000396`/turn, calibrated moderate 30h/mo `$0.36`)
    - `gpt-6.1-terra`: `48/60 (80.0%)` -> **`59/60 (98.3%)`** (`+18.3pp`, McNemar `p=0.000977`, `0` hard gates, `0.0%` hallucination, `100%` persona, P50 `5,169ms`, cache `73.62%`, `$0.281785`/run, `$0.003613`/turn, calibrated moderate 30h/mo `$3.25`)
    - `gpt-6.2-sol`: `44/60 (73.3%)` -> **`60/60 (100.0%)`** (`+26.7pp`, McNemar `p=0.000031`, `0` hard gates, `0.0%` hallucination, `100%` persona, P50 `4,660ms`, cache `73.90%`, `$0.562381`/run, `$0.007210`/turn, calibrated moderate 30h/mo `$6.49`)
- **All Sprint Swarm Workers Verified & Retired**:
  - Offline infra & pre-live opt: `@provider`, `@budget`, `@benchmark`, `@analysis`, `@optimizer`, `@eval-verifier` (all verified; caught & closed 13 defects `METH-001..004`, `PRV-001..004`, `BDG-001..002`, `BMK-001..002`, `OPT-001`, plus `CONF-1..7` offline `42/60 -> 48/60`, `-28%` outbound context, `0/117` memory truncations)
  - Live analysis, optimization & independent verification:
    - `@live-analysis` (`f3ea4a9b-f19a-4a2a-ba1b-138b72cf3938`): **verified** — Full 40-failure live baseline + 6-failure post-opt 9-category root-cause analysis, single-run vs cumulative cost separation, live-calibrated hourly/monthly projections, `--live-baseline` support, 7 XML-valid live SVG charts (`45/45` `eval/tests/`)
    - `@live-optimizer` (`a8765d8a-7a2e-4e79-89ea-26d82fb27f5f`): **verified** — Implemented non-overfitting `LIVE-CONF-1..4` (`query_recipes` runtime override & shortfall restoration, `choose_silence` restricted to proactive ticks, concrete item naming & `1. 2. 3.` on-demand steps, `snapshot_fallback.py` space/underscore normalization) + 4 new unseen regressions (`13/13` unseen E2E + `26/26` optimization tests)
    - `@live-verifier` (`b3a57442-870d-4cd6-a679-75e33decfd9c`): **verified (APPROVED)** — Independently audited all 11 requirements, recomputed all 604 ledger entries (`max_diff < 2e-18`), verified 0 secret leaks across 147 files (`.env` git-ignored), verified 0 overfitting, manually reviewed all 6 remaining failures & 7 flipped scenarios, ran **328/328** passing automated checks (`backend/tests/` 165 + `qa/run_qa.py --strict` 32 + `eval/tests/` 45 + `qa/verification/` 26 + `qa/live_verification/` 29 + Java `./gradlew test --rerun-tasks` 31; `eval.cli validate` OK)
- **All 9 Deliverables + 7 Live Charts Ready**: `reports/live_benchmark/{executive_summary.md,model_comparison.csv,scenario_results.json,live_baseline_model_comparison.csv,live_baseline_scenario_results.json,failure_analysis.md,latency_analysis.md,cost_analysis.md,budget_ledger.json,optimization_report.md,verification_report.md}` + `reports/live_benchmark/charts/*.svg`.
- **Remaining Boundaries & Next Runnable Step**:
  - Local changes kept strictly local (not pushed/published, live Minecraft saves untouched).
  - Unverified host boundaries remain unchanged: Windows 11 live Minecraft GUI rendering/IME and client-side McInsight HTTP (`Dist.CLIENT`), plus `reasoning_effort="medium"` live cloud runs (projected as upper bound only).
  - Recommended default model in `.env` / `AriaConfig`: `gpt-6-luna` (Responses API, `reasoning_effort=low`) for `$0.36/mo` moderate play, with `gpt-6.1-terra` or `gpt-6.2-sol` as opt-in high-precision alternatives.
