# J1 Pure-Java Offline Held-Item Q&A — Independent QA Verification Record

- **Batch / Contract**: `J1` (`v1.3.0-java-j1`, frozen in `docs/j1_contract.md` & `contracts/fixtures/j1_offline_item_qa.json`)
- **Baseline**: `main` @ `cb66a258b075270d0d17092d3285e07d8dd279f2` + BE (`#62`), MC (`#63`), and Lead wiring (`McRegistrationHooks.createBridgeService`, `AriaMod`, `j1PureJavaHeldItemQaEndToEnd`)
- **Role / Independence**: QA (zero edits to production code, `protocol/*`, `STATUS.md`, `docs/`, or `backend/`; zero `.env` reads; zero API key usage; `ARIA_LLM_API_KEY` explicitly unset across all commands)
- **Verification Date**: `2026-12-16`
- **Independent Verdict**: **APPROVED** (0 blocking defects; 3 non-blocking observations recorded in §5)

---

## 1. Verification Layer Taxonomy (Strict Boundary Separation)

Every check below is explicitly tagged with the **actual** layer exercised:

- **L1 单测**: Isolated pure-Java JUnit 5 unit tests for individual modules (`OfflineTestModelProvider`, `JavaTurnRuntime`, `MainHandCaptureTest`, `AriaBridgeServiceNativeTest`, `ProtocolContractTest`, `DialogueViewStateTest`, etc.).
- **L2 纯 Java 黑盒集成**: Independent QA end-to-end black-box JUnit 5 suite (`mod/src/test/java/com/aria/companion/qa/J1NativeJavaBlackBoxTest.java`) driving the real integrated stack (`DialogueViewState` + `McRegistrationHooks.createBridgeService(...)` / `AriaBridgeService` + `JavaTurnRuntime` + `OfflineTestModelProvider`) with **zero Python, zero Node.js, zero local HTTP server (port 8765 verified closed)**, and randomized opaque save/session/item IDs.
- **L3 真实 MC GameTest**: Real headless Minecraft `1.21.1` + NeoForge `21.1.268` `GameTestServer` (`runGameTestServer`) executing `AriaItemRegistryGameTests` with 22 real loaded mods and a real `ServerPlayer`.
- **旧版 Python 回环参考回归** *(NOT J1 Pure-Java evidence)*: Preserved legacy HTTP loopback reference script (`scripts/verify_bridge_roundtrip.py`), run solely to confirm `LEGACY_PYTHON_HTTP` did not regress.
- **未验证项**: Real interactive Windows 11 OpenGL client GUI, Chinese IME composition, and real cloud LLM inference (deferred to J2/J7).

---

## 2. Independent Command Execution Log

### 2.1 New J1 Pure-Java Path Verification (Zero Python / Zero Node / Zero HTTP)

| # | Command | Actual Layer | Result | Exact Counts / Notes |
|---|---|---|---|---|
| 1 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` | **L1 单测 + L2 纯 Java 黑盒集成** | **PASS** (`BUILD SUCCESSFUL in 16s`) | **68/68 passed** (`0 failed, 0 errors, 0 skipped`). Verified JDK `21.0.13.1+2-LTS` (`release=21`) on `compileJava`, `compileTestJava`, `compileGametestJava`, `test`, `runGameTestServer`. |
| 2 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | **L3 真实 MC GameTest** | **PASS** (`BUILD SUCCESSFUL in 18s`) | **5/5 real `@GameTest` passed in `586.6 ms`** (22 mods loaded, `2,749` items, `2,748` tested ok, `4,947` recipes, `0` serialization failures). `AriaMod` booted with default `runtimeMode=JAVA_LIVE`. `j1PureJavaHeldItemQaEndToEnd` passed on real `ServerPlayer` (`minecraft:compass`, `create:brass_hand`, empty hand, save switch, `JAVA_LIVE` fail-closed). |
| 3 | JAR & bytecode isolation audit on `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`jar tf`, `javap -v`, zip content/secret/client-ref scan) | **产物与隔离性审计** | **PASS** | `238,125` bytes, SHA-256 `7f7c441369b431367c312e6c56b6108b47cfd5a1c593adbf7730e6d5d7ece111`, `117` entries; Java 21 (`major version: 65`); `0` gametest classes; `0` third-party mods; `0` secrets; `0` client refs across `77` common classes. |

#### Exact JUnit 5 Per-Class Breakdown (`68/68` passed — `37` new J1 + `31` pre-existing)

| Test Class | Category | Layer | Tests | Failed | Skipped |
|---|---|---|---:|---:|---:|
| `com.aria.companion.qa.J1NativeJavaBlackBoxTest` | **New J1 (QA)** | **L2 纯 Java 黑盒集成** | 7 | 0 | 0 |
| `com.aria.companion.runtime.JavaTurnRuntimeTest` | New J1 (BE) | L1 单测 | 12 | 0 | 0 |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | New J1 (BE) | L1 单测 | 6 | 0 | 0 |
| `com.aria.companion.bridge.AriaBridgeServiceNativeTest` | New J1 (MC) | L1 单测 | 6 | 0 | 0 |
| `com.aria.companion.game.MainHandCaptureTest` | New J1 (MC) | L1 单测 | 5 | 0 | 0 |
| `com.aria.companion.protocol.ProtocolContractTest` | 1 new J1 + 3 pre-existing | L1 单测 | 4 | 0 | 0 |
| `com.aria.companion.client.dialogue.DialogueViewStateTest` | Shared UI (pre-existing) | L1 单测 | 10 | 0 | 0 |
| `com.aria.companion.bridge.AriaBridgeServiceTest` | Legacy HTTP (pre-existing) | L1 单测 | 6 | 0 | 0 |
| `com.aria.companion.fidelity.SnapshotCaptureFidelityTest` | Snapshot fidelity (pre-existing) | L1 单测 | 5 | 0 | 0 |
| `com.aria.companion.game.AriaWorldDataAndGuardTest` | World data/guard (pre-existing) | L1 单测 | 4 | 0 | 0 |
| `com.aria.companion.bridge.AriaHttpClientTest` | Legacy HTTP (pre-existing) | L1 单测 | 3 | 0 | 0 |
| **Total** | **37 new J1 + 31 pre-existing** | **L1 + L2** | **68** | **0** | **0** |

### 2.2 Legacy Python Loopback Reference Regression *(Explicitly NOT J1 Pure-Java Evidence)*

| # | Command | Classification | Result | Notes |
|---|---|---|---|---|
| 4 | `env -u ARIA_LLM_API_KEY .venv/bin/python scripts/verify_bridge_roundtrip.py` | **旧版 Python 回环参考回归** | **PASS** (exit 0) | `JAVA_PYTHON_BRIDGE_E2E_OK: turns=2, entries=2, bubble=好，我跟着你。, connection=CONNECTED_FAKE`. Proves preserved `LEGACY_PYTHON_HTTP` path did not regress; **not** used as evidence for J1 pure-Java execution. |

---

## 3. Scenario-by-Scenario J1 Acceptance Matrix

| # | J1 Acceptance Requirement | Evidence / Test Method | Actual Verified Layer(s) | Status |
|---|---|---|---|---|
| 1 | **Zero Python / Zero Node / Zero Local HTTP Port (8765 closed)** | `J1NativeJavaBlackBoxTest#scenario1_runsPureJavaWithoutPythonNodeOrLocalHttpPort8765` verifies `127.0.0.1:8765` refuses connections, builds bridge via `McRegistrationHooks.createBridgeService(JAVA_OFFLINE_TEST)`, runs `DialogueViewState.submitDraft("这个有什么用？")` → receives `[离线测试模式]` reply (`mode=java_offline_test`, `status=ok`, `pending=false`, `probeHealthAsync` stays `CONNECTED_FAKE`). | **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 2 | **Item A vs Item B Distinguishable + Empty Hand** | `J1NativeJavaBlackBoxTest#scenario2_distinguishesItemAItemBAndEmptyHandIncludingRandomOpaqueModItems` tests `minecraft:compass` ("指南针") vs `create:brass_hand` ("黄铜手部零件" + source-mutation immutability) + randomized opaque modded items (`qa_mod_<rand>:*`) + `HeldItemSnapshot.emptyHand()` + `minecraft:air` normalization; `j1PureJavaHeldItemQaEndToEnd` tests real `ServerPlayer` holding `minecraft:compass`, `create:brass_hand`, and `ItemStack.EMPTY`. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 3 | **Single Request Displays Exactly Once (incl. Replay Dedup)** | `J1NativeJavaBlackBoxTest#scenario3_singleRequestDisplaysExactlyOnceEvenUnderDuplicateReplay` asserts `onReplyReceived == 1`, exactly `1 PLAYER + 1 ARIA` (`0 ERROR`), `ALREADY_PENDING` on concurrent duplicate submit, and 2x direct replays of identical `requestId` into `DialogueViewState` still keep `1 PLAYER + 1 ARIA`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 4 | **Save Switch & World Leave Zero Cross-Talk + Late Reply Discard** | `J1NativeJavaBlackBoxTest#scenario4_saveSwitchAndWorldLeaveHaveZeroCrossTalkAndDiscardLateReplies` uses randomized opaque `saveA`/`saveB` and delayed provider double: switching `saveA` → `saveB` cancels `saveA` token, clears history, drops late `saveA` reply (both async & direct UI injection) with `0` entries / `0` errors / empty bubble in `saveB`, then `saveB` query returns `saveB` Item B only; also verifies `onSessionEnded()` drops late replies and aborts in-flight capture (`0` provider calls). `j1PureJavaHeldItemQaEndToEnd` additionally verifies save switch history reset in L3. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** (save switch reset) | **PASS** |
| 5 | **Ordinary Game Events & Direct Local Commands = Zero Model Calls** | `J1NativeJavaBlackBoxTest#scenario5_ordinaryGameEventsAndDirectLocalCommandsTriggerZeroModelCalls` feeds 20 events (`pickup`, `death`, `dimension_change`, `companion_control`) + 10x `flushEventsAsync()` + `issueLocalControl(FOLLOW/STAY)` + `"跟我来"` / `"在这里等我"` (via both `DialogueViewState.submitDraft` and `AriaBridgeService.sendMessage`) → asserts `modelCalls == 0`, `mainHandCaptureCalls == 0`, all 8 companion actions applied, then explicit `"这个有什么用？"` increments `modelCalls` to `1`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 6 | **Cancellation, Timeout & Exception Recovery** | `J1NativeJavaBlackBoxTest#scenario6_cancellationTimeoutAndProviderExceptionsRecoverCleanly` verifies: (6a) explicit cancel cancels token, drops late reply, next question succeeds; (6b) 120ms timeout surfaces `timeout` + `pending=false`, cancels token with `"timeout"`, drops late reply, next question succeeds; (6c) sync throw, async failedFuture, and null reply each surface `provider_error` + `pending=false` + `0 ARIA`, then 4th question recovers cleanly via `OfflineTestModelProvider`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 7 | **`JAVA_LIVE` Fail-Closed Red Line (Never Fabricates)** | `J1NativeJavaBlackBoxTest#scenario7_javaLiveModeFailsClosedAndNeverSilentlyFabricatesReplies` verifies `AriaConfig.DEFAULT_RUNTIME_MODE == JAVA_LIVE`, `McRegistrationHooks.createBridgeService(JAVA_LIVE)` surfaces `live_provider_not_configured` with `onReplyReceived == 0`, `0 ARIA`, `1 ERROR`, `pending=false`, and defense-in-depth rejects injected `isTestProvider()==true` spy with `0` provider calls; `j1PureJavaHeldItemQaEndToEnd` also verifies `JAVA_LIVE` fail-closed on real `GameTestServer`. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 8 | **Distributable JAR & Isolation Audit** | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` audited: contains `JavaTurnRuntime.class`, `OfflineTestModelProvider.class`, `HeldItemSnapshot.class` (Java 21 major version `65`), `0` `gametest` classes, `0` third-party mod classes/JARs, `0` `.env`/credentials/scripts, `0` client-class references across `77` common classes. | **产物与隔离性审计** | **PASS** |
| 9 | **Windows 11 Interactive OpenGL GUI & Chinese IME** | Headless Linux container has no `DISPLAY` / OpenGL client runtime; cannot exercise live rendering, `EditBox` IME composition, or interactive right-click NPC dialogue. | **未验证项** | **UNVERIFIED (env limit)** |
| 10 | **Real Cloud LLM Inference & Client Key Storage** | Out of J1 scope by design (`JAVA_LIVE` intentionally fail-closed until J2 cloud provider & client key storage are implemented). | **未验证项** | **UNVERIFIED (J2 scope)** |

---

## 4. Distributable JAR Audit Details

- **Artifact Path**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`
- **Size**: `238,125` bytes
- **SHA-256**: `7f7c441369b431367c312e6c56b6108b47cfd5a1c593adbf7730e6d5d7ece111`
- **Entries**: `117` total (`com/aria/companion/**`, `META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/{en_us,zh_cn}.json`, `assets/aria/textures/entity/aria_companion.png`)
- **Required J1 Classes Verified**:
  - `com/aria/companion/runtime/JavaTurnRuntime.class` (`major version: 65` / Java 21)
  - `com/aria/companion/providers/OfflineTestModelProvider.class` (`major version: 65` / Java 21)
  - `com/aria/companion/protocol/HeldItemSnapshot.class` (`major version: 65` / Java 21)
- **Forbidden Content Verified Absent**:
  - `0` `gametest` classes or structures
  - `0` non-`com/aria/companion/` classes or embedded third-party JARs
  - `0` `.env`, `secret.token`, `.py`, `.js`, `.db`, or credential patterns (`sk-proj-`, `sk-live-`, `AIzaSy`, `ARIA_LLM_API_KEY`)
  - `0` `net/minecraft/client` or `neoforge/client` references across all `77` common bytecode classes

---

## 5. Non-Blocking Observations (Tracked for J2/J7)

1. **`OBS-J1-001` (Cosmetic JAR metadata, non-blocking — Lead/J2 or J7)**: `META-INF/neoforge.mods.toml` inside `aria-neoforge-1.21.1-0.1.0.jar` still carries the pre-migration description `"A Minecraft 1.21.1 NeoForge adventure-planning companion powered by a local Python bridge."`. Should be updated to reflect the pure-Java mod architecture in J2/J7.
2. **`OBS-J1-002` (GameTest harness UI executor, non-blocking — Lead)**: In `AriaItemRegistryGameTests.j1PureJavaHeldItemQaEndToEnd` (`line 1112`), `offlineBridge.setUiExecutor(Runnable::run)` invokes `DialogueViewState` callbacks directly on `AriaBridgeService`'s worker thread while the server thread executes `viewState.submitDraft(...)`. Not a production bug (production `McClientHooks` marshals all UI callbacks onto `Minecraft.getInstance()::execute`), and `5/5` passed cleanly, but switching that GameTest helper to a single-threaded queued executor avoids any theoretical test-only flake on very fast workers.
3. **`OBS-J1-003` (Draft preservation ordering on `"timeout"`, non-blocking — MC/UX for J2)**: `AriaBridgeService.handleNativeTurnFailure` emits `onPendingChanged(false, null)` before `onError(requestId, "timeout", ...)`. `DialogueViewState` clears `pending` and displays the `timeout` error entry cleanly (next question succeeds), but `onError`'s `if (pending && matchesActive)` draft-restoration guard is skipped because `pending` was already cleared. Worth aligning before J2 cloud HTTP timeout polish.
