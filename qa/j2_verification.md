# J2 Pure-Java Cloud LLM Integration & In-Game Settings UI — Independent QA Verification Record

- **Batch / Contract**: `J2` (`v1.4.0-java-j2`, frozen in `docs/j2_contract.md` & `docs/java_migration_plan.md`)
- **Baseline**: `main` @ `6dd8373358b633a071d726c87f95c42765c4791c` + BE (`OpenAiCompatibleCloudProvider`, `CloudConfigManager`, `SessionCredentialStore`, `SecretRedactor`, `JavaTurnRuntime`), UX (`SettingsViewState`, `AriaSettingsScreen`, `AriaDialogueScreen`, `DialogueViewState`, `UxClientHooks`), and Lead wiring (`McRegistrationHooks`, `AriaClientMod`, `AriaBridgeService`, `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`, `neoforge.mods.toml`)
- **Role / Independence**: QA (zero edits to production code, `protocol/*`, `STATUS.md`, `docs/`, `backend/`, or `J1NativeJavaBlackBoxTest.java`; zero `.env` reads; zero real API keys or external network requests; `ARIA_LLM_API_KEY` explicitly unset across all runs; zero Python or Node.js processes started)
- **Verification Date**: `2026-12-16`
- **Independent Verdict**: **APPROVED** (`0` blocking defects; `118/118` JUnit 5 passed including `21/21` independent QA L2 black-box scenarios; `6/6` real NeoForge 1.21.1 `@GameTest`s passed; JAR security/bytecode audit passed; `2` non-blocking observations logged in §5)

---

## 1. Verification Layer Taxonomy & Explicit Mock-vs-Real Boundaries

Every check below is tagged with the **exact** layer exercised so simulated verification is never conflated with real cloud API or live GUI execution:

- **L1 单测**: Isolated pure-Java JUnit 5 unit tests covering BE/UX/MC/protocol modules (`OpenAiCompatibleCloudProviderTest`, `CloudConfigManagerTest`, `SessionCredentialStoreTest`, `SecretRedactorTest`, `SettingsViewStateTest`, `DialogueViewStateTest`, `JavaTurnRuntimeTest`, `AriaBridgeServiceNativeTest`, `ProtocolContractTest`, plus untouched J1/pre-existing L1 tests).
- **L2 纯 Java 黑盒集成（本地 127.0.0.1 Mock OpenAI HTTP）**: Independent QA end-to-end black-box suite ([J2CloudIntegrationBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J2CloudIntegrationBlackBoxTest.java)) chaining the real integrated production stack (`SettingsViewState` → `CloudConfigManager` → `McRegistrationHooks.createBridgeService(...)` → `AriaBridgeService` → `JavaTurnRuntime` → `OpenAiCompatibleCloudProvider` → `DialogueViewState` + `OverheadBubbleState`) against QA-owned ephemeral loopback `127.0.0.1` `HttpServer` mocks, with **zero Python, zero Node.js, port `8765` verified closed**, randomized opaque session/save IDs, and randomized fake per-test keys.
- **L3 真实 MC GameTest（本地 Mock HTTP）**: Real headless Minecraft `1.21.1` + NeoForge `21.1.268` `GameTestServer` (`runGameTestServer`) executing `AriaItemRegistryGameTests` with 22 real loaded mods and real `ServerPlayer` instances (`j1PureJavaHeldItemQaEndToEnd` & `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`).
- **产物与安全隔离审计**: Direct inspection of built production JAR `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` using JDK 21 `jar`/`javap` and content scans.
- **未验证项（模拟服务 vs 真实云端 & 无头环境边界）**:
  1. **真实外部云端 LLM API（OpenAI / DeepSeek / 第三方兼容端点）**：本次 J2 验收严格禁用真实付费密钥与外网访问，仅连接本地 `127.0.0.1` Mock HTTP。本报告证明的是**纯 Java HTTP 客户端协议兼容性、鉴权头/密钥脱敏、端点绑定、零自动重试、超时/取消/超限保护、Usage 精确解析、防注入与 UI 状态流转**，**不证明**真实外部 TLS/代理网络、真实云厂商服务端限流策略、或真实大模型的 Minecraft 整合包知识准确率与中文语气质量（需用户在游戏内自填 API Key 或经授权执行独立真机验证）。
  2. **Windows 11 / OpenGL 交互式客户端 GUI 与中文输入法（IME）**：无头 Linux 容器无 `DISPLAY` / OpenGL 客户端渲染环境，无法实测 `AriaSettingsScreen` / `AriaDialogueScreen` 真实渲染、掩码 `EditBox` 按键/剪贴板行为、窄分辨率缩放与中文 IME 组合输入（需 Windows 11 客户端人工复核）。

---

## 2. Independent Command Execution Log

| # | Command | Actual Layer | Result | Exact Counts / Notes |
|---|---|---|---|---|
| 1 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` | **L1 单测 + L2 纯 Java 黑盒集成** | **PASS** (`BUILD SUCCESSFUL in 25s`) | **118/118 passed** (`0 failed, 0 errors, 0 skipped`). Verified JDK `21.0.13.1+2-LTS` (`release=21`) across all compile/test/gametest tasks; zero Python/Node; port `8765` closed. |
| 2 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | **L3 真实 MC GameTest** | **PASS** (`BUILD SUCCESSFUL in 18s`) | **6/6 real `@GameTest` passed in `656.6 ms`** (22 real mods loaded, `2,749` items, `2,748` tested ok, `100%` recognition/attr/food, `2,219` recipes, `0` serialization failures). `AriaMod` booted with `runtimeMode=JAVA_LIVE`. Both `j1PureJavaHeldItemQaEndToEnd` and `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd` (`create:brass_hand`, `promptTok=112`, `compTok=28`, `hits=1`) passed on real `ServerPlayer`. |
| 3 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew jar --no-daemon` + JDK 21 `jar`/`javap` & security isolation scan | **产物与安全隔离审计** | **PASS** (`BUILD SUCCESSFUL in 3s`) | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`: `327,706` bytes, SHA-256 `e7b6a5147aec9c016e2d81968872c55778f2bc320b2a29b675a2e2135a6ac719`, `126` files (`121` classes all Java 21 `major=65` + `5` resources), `0` gametest classes, `0` third-party mods/JARs, `0` secrets/scripts, `0` client refs across `98` common classes. |

### Exact JUnit 5 Per-Class Breakdown (`118/118` passed — `50` new J2 + `68` J1/pre-existing)

| Test Class | Category | Layer | Tests | Failed | Skipped |
|---|---|---|---:|---:|---:|
| `com.aria.companion.qa.J2CloudIntegrationBlackBoxTest` | **New J2 (QA)** | **L2 纯 Java 黑盒集成** | 21 | 0 | 0 |
| `com.aria.companion.providers.OpenAiCompatibleCloudProviderTest` | New J2 (BE) | L1 单测 | 9 | 0 | 0 |
| `com.aria.companion.client.dialogue.SettingsViewStateTest` | New J2 (UX) | L1 单测 | 8 | 0 | 0 |
| `com.aria.companion.providers.SecretRedactorTest` | New J2 (BE) | L1 单测 | 3 | 0 | 0 |
| `com.aria.companion.providers.CloudConfigManagerTest` | New J2 (BE) | L1 单测 | 2 | 0 | 0 |
| `com.aria.companion.providers.SessionCredentialStoreTest` | New J2 (BE) | L1 单测 | 2 | 0 | 0 |
| `com.aria.companion.runtime.JavaTurnRuntimeTest` | 2 new J2 + 12 J1 (BE) | L1 单测 | 14 | 0 | 0 |
| `com.aria.companion.client.dialogue.DialogueViewStateTest` | 1 new J2 + 10 pre-existing (UX) | L1 单测 | 11 | 0 | 0 |
| `com.aria.companion.bridge.AriaBridgeServiceNativeTest` | 1 new J2 + 6 J1 (MC/Lead) | L1 单测 | 7 | 0 | 0 |
| `com.aria.companion.protocol.ProtocolContractTest` | 1 new J2 + 4 J1/pre-existing (Lead) | L1 单测 | 5 | 0 | 0 |
| `com.aria.companion.qa.J1NativeJavaBlackBoxTest` | Preserved J1 (QA, untouched) | L2 纯 Java 黑盒集成 | 7 | 0 | 0 |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | Preserved J1 (BE) | L1 单测 | 6 | 0 | 0 |
| `com.aria.companion.game.MainHandCaptureTest` | Preserved J1 (MC) | L1 单测 | 5 | 0 | 0 |
| `com.aria.companion.bridge.AriaBridgeServiceTest` | Pre-existing Legacy HTTP | L1 单测 | 6 | 0 | 0 |
| `com.aria.companion.fidelity.SnapshotCaptureFidelityTest` | Pre-existing Snapshot | L1 单测 | 5 | 0 | 0 |
| `com.aria.companion.game.AriaWorldDataAndGuardTest` | Pre-existing WorldData | L1 单测 | 4 | 0 | 0 |
| `com.aria.companion.bridge.AriaHttpClientTest` | Pre-existing Legacy HTTP | L1 单测 | 3 | 0 | 0 |
| **Total** | **50 new J2 + 68 J1/pre-existing** | **L1 + L2** | **118** | **0** | **0** |

---

## 3. Complete J2 Acceptance Checklist Matrix (20 Core Items + Security Extensions + Boundaries)

| # | J2 Acceptance Requirement | Independent QA Test / Evidence | Actual Verified Layer(s) | Status |
|---|---|---|---|---|
| 1 | **成功纯 Java 云端推理全链路（简体中文 + 英文 + 手持物品 + 测试连接 + 结构化/纯文本）** | `scenario01_fullPureJavaCloudInferenceZhAndEnWithSettingsTestAndHeldItem`: Port `8765` verified closed; configures mock endpoint/model/session key via `SettingsViewState` (masked by default); explicit `testConnection` succeeds (`1` HTTP hit); `save()` wipes transient input & writes key-free `aria-cloud.json`; **Simplified Chinese** Q&A (`"这个有什么用？"` holding `create:brass_hand`) receives structured JSON reply + overhead bubble (`mode=java_live`, `action.type=NONE`); **English** Q&A (`"What is this item useful for in survival?"`, `detailRequested=true`, holding `minecraft:compass`) receives plain-text fallback with `<think>...</think>` stripped. Also verified on real `ServerPlayer` holding real `create:brass_hand` in `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 2 | **缺少 API Key** | `scenario02_missingApiKeyFailsClosedWithZeroHttpCallsAndZeroFakeReplies` & `j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`: `SettingsViewState.testConnection` blocked locally (`MISSING_CREDENTIALS`, `0` HTTP); `DialogueViewState.submitDraft` emits `missing_api_key`, `mock.requestCount() == 0`, `onReplyReceived == 0`, `0` fake replies. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 3 | **无效 API Key（HTTP 401/403，回显密钥脱敏，0 自动重试）** | `scenario03_invalidApiKey401And403RedactedAndZeroAutoRetry`: Tests HTTP `401` echoing an `sk-...` key in JSON AND HTTP `403` echoing a non-`sk` opaque key in plain text across both `SettingsViewState.testConnection` and `DialogueViewState.submitDraft` → `auth_failed`, raw key & suffix absent from all UI/error/status/connection fields, strictly `1` request per attempt (`0` retries). | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 4 | **HTTP 429 限流（0 自动重试 + 恢复玩家草稿）** | `scenario04_http429RateLimitedZeroAutoRetryAndDraftPreserved`: Mock returns `429` → `rate_limited`, settled 250ms and asserted `mock.requestCount() == 1` (`0` automatic retries), `onReplyReceived == 0`, and `DialogueViewState.getDraftInput()` accurately restored to `"下界堡垒怎么找烈焰人刷怪笼最稳妥？"`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 5 | **HTTP 500 与 503 服务端错误（均严格 1 次请求，0 自动重试）** | `scenario05_http500And503ProviderErrorZeroAutoRetry`: Separately tests HTTP `500` and `503` → both classified `provider_error`, each sends strictly `1` HTTP request (`0` retries after 250ms settle), followed by clean HTTP `200` recovery. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 6 | **网络超时（HTTP 响应挂起 + 主手采集挂起 + 流式正文挂起，可恢复）** | `scenario06_networkTimeoutHttpHangAndMainHandCaptureHangWithRecovery` & `scenario21` (21d): Configures `timeoutMs=1000`; verifies (6a) HTTP headers hang → `timeout`, `pending=false`, `0` retries, draft restored, late reply dropped; (6b) hung `captureMainHandAsync` future → `timeout`, `pending=false`, capture future cancelled, `0` HTTP calls, draft restored; (21d) mid-stream HTTP body hang → `timeout`; (6c) subsequent question recovers cleanly. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 7 | **畸形 JSON（截断/非 JSON/空 choices 安全忽略不崩溃）** | `scenario07_malformedJsonAndNonJsonResponsesSafelyIgnored`: Tests truncated JSON, HTML `502`, and `choices: []` → all classified `malformed_response`, `0` replies, `0` retries, clean HTTP `200` recovery afterward. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 8 | **空模型回复（空 content / null / 仅 `<think>` / 空 JSON dialogue）** | `scenario08_emptyContentAndThinkOnlyResponsesRejected`: Tests `""`, `null`, `"<think>...</think>   "`, and `{"dialogue":"   "}` → all classified `empty_response`, `0` ARIA entries, empty overhead bubble, `pending=false`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 9 | **超限响应（>131,072B，Content-Length 与分块流两种）** | `scenario09_oversizedResponsesContentLengthAndChunkedBlocked`: Tests both explicit `Content-Length > 131,072` AND chunked transfer encoding (`sendResponseHeaders(200, 0)`) streaming >160KB → both aborted as `response_too_large` with `0` replies, followed by clean normal response. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 10 | **用户主动取消（立即结束 pending 并取消底层请求）** | `scenario10_userCancelActiveRequestCancelsUnderlyingHttpImmediately`: Calls `DialogueViewState.cancelActiveRequest(bridge)` while HTTP request is held at mock → `pending=false` immediately, `wasLastRequestCancelled()==true`, `0` errors, `0` replies. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 11 | **取消后迟到回复丢弃（0 历史与气泡污染，后续提问正常）** | `scenario11_lateReplyAfterCancelIsDiscardedAndNextQuestionSucceeds`: Releases delayed mock HTTP `200` reply + directly injects cancelled `requestId` reply into `DialogueViewState` → `0` callbacks, `0` ARIA entries, empty overhead bubble, `0` errors; subsequent question succeeds cleanly with only new text/bubble. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 12 | **推理中切世界/切存档（含 `A -> B` 与 `A -> null -> B`）** | `scenario12_worldAndSaveSwitchDuringInferenceIncludingAToNullToB`: Randomized opaque `saveA`/`saveB`; verifies both direct `A -> B` and leave-world `A -> null -> B` during in-flight HTTP request cancel A, clear history/draft/bubble, discard late A HTTP response with `0` cross-talk, and deliver clean `saveB` replies afterward. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 13 | **防重复展示（单次请求 1 PLAYER + 1 ARIA + 同 `requestId` 重放去重）** | `scenario13_singleRequestDisplaysOnceAndDuplicateReplayDeduplicated`: Concurrent duplicate submit returns `ALREADY_PENDING` (`1` HTTP call); reply produces strictly `1 PLAYER + 1 ARIA` (`0 ERROR`); 2x direct replay of identical `requestId` into `DialogueViewState` stays `1 PLAYER + 1 ARIA`. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 14 | **零凭证泄露 + 端点切换安全 + 重定向拦截 + 不可信模型输出防护** | `scenario14_zeroCredentialLeakageEndpointSwitchSafetyAndUntrustedOutputGuard` & `scenario21`: Verified `aria-cloud.json` (and zero leftover `.tmp` files) contains no API key; zero key leakage in `SettingsViewState`/`CloudConfigManager`/`SessionCredentialStore`/`toString()`/`maskedCredentialPreview`/`SecretRedactor`; switching Base URL to Mock B without new key blocks locally (`MISSING_CREDENTIALS`) with **0** requests to Mock B and wipes old key on save; HTTP `302` redirect to Mock B blocked by `Redirect.NEVER` (**0** requests to Mock B); model output injecting `RUN_COMMAND`/`FOLLOW` + `§` codes forces `action.type == "NONE"`, `0` server actions applied, `§` stripped; unsafe URLs (`http://` remote, userinfo, query, `file://`) and >65KB outbound requests (`request_too_large`) blocked locally (`0` HTTP); `SettingsViewState.dispose()` wipes unsaved key and drops late test callbacks; `AriaWorldData` audited free of credentials. | **L1 单测**, **L2 纯 Java 黑盒集成**, **源码安全审计** | **PASS** |
| 15 | **准确 Token 用量统计（有 `usage` 精确一致 vs 省略 `usage` 严格全 `null`）** | `scenario15_accurateTokenUsageAccountingReportedAndOmitted`: Full usage (`prompt=321`, `completion=87`, `total=408`, `cached=160`, `reasoning=22`) matches exactly with `providerReported=true`, `retryCount=0`, `inferenceRequests=1` across both `DialogueViewState` and `SettingsViewState.testConnection`; omitted `usage` yields `providerReported=false` and all 5 token fields + `estimatedCostUsd` strictly `null` (zero fabrication). Also verified (`112`/`28`) in L3 GameTest. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 16 | **显式 `JAVA_OFFLINE_TEST` 模式保持完整** | `scenario16_explicitJavaOfflineTestModeRemainsIntactWithZeroNetwork`, untouched `J1NativeJavaBlackBoxTest` (`7/7`), and L3 `j1PureJavaHeldItemQaEndToEnd`: `0` network calls, `[离线测试模式]` replies cleanly distinguish `minecraft:compass` vs `create:brass_hand` vs empty hand. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 17 | **`JAVA_LIVE` 绝不静默降级为假回复** | `scenario17_javaLiveNeverSilentlyDegradesToFakeReply`: Missing key (`missing_api_key`), HTTP `401` (`auth_failed`), closed loopback port (`network_error`), and unconfigured bridge (`live_provider_not_configured`) all yield `onReplyReceived == 0`, `0 ARIA`, and zero `[离线测试模式]` strings. | **L1 单测**, **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 18 | **普通游戏事件 / 启动 / 进档 / 打开设置均严格 0 云端请求** | `scenario18_ordinaryGameEventsStartupWorldJoinAndOpeningSettingsMakeZeroCloudCalls`: Pre-existing `aria-cloud.json` load, bridge wiring, `onSessionStarted`, `probeHealthAsync`, opening/saving/reloading/disposing `SettingsViewState`, plus 24 ordinary events (`pickup`, `death`, `dimension_change`, `companion_control`) + 11x `flushEventsAsync()` → strictly **0** HTTP calls; subsequent explicit question makes `1` call. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 19 | **确定性本地固定指令零云端请求** | `scenario19_deterministicLocalCommandsTriggerZeroCloudCalls`: `issueLocalControl(FOLLOW/STAY)` + `"跟我来"` / `"在这里等我"` via both `DialogueViewState.submitDraft` and `AriaBridgeService.sendMessage` → all 8 companion actions applied, strictly **0** HTTP calls and `0` main-hand captures; subsequent explicit question makes `1` call. | **L1 单测**, **L2 纯 Java 黑盒集成** | **PASS** |
| 20 | **纯 Java 路径零 Python / 零 Node.js 依赖（端口 8765 未监听）** | `scenario20_pureJavaPathHasZeroPythonOrNodeDependencyAndPort8765Closed`: Verified `127.0.0.1:8765` closed before/after full settings → test → save → live ask → `clear()` lifecycle; `AriaConfig.DEFAULT_RUNTIME_MODE == JAVA_LIVE`; `clear()` deletes `aria-cloud.json`, wipes session key, and returns to fail-closed `missing_api_key` with `0` HTTP calls. | **L2 纯 Java 黑盒集成**, **L3 真实 MC GameTest** | **PASS** |
| 21 | **生产 Mod JAR 打包与隔离安全审计** | Audited `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (details in §4 below). | **产物与安全隔离审计** | **PASS** |
| 22 | **真实外部云端模型接口与真实回答质量** | Outside authorized zero-spend / zero-external-network QA boundary; requires user-configured API key in live game. | **未验证项** | **UNVERIFIED (real cloud boundary)** |
| 23 | **Windows 11 交互式 OpenGL GUI 渲染与中文 IME 输入** | Headless Linux container lacks `DISPLAY`/OpenGL client runtime. | **未验证项** | **UNVERIFIED (env limit)** |

---

## 4. Distributable Production JAR Security & Bytecode Audit

- **Artifact Path**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`
- **Size**: `327,706` bytes
- **SHA-256**: `e7b6a5147aec9c016e2d81968872c55778f2bc320b2a29b675a2e2135a6ac719`
- **Contents**: `126` files (`142` ZIP entries including directories): `121` compiled `.class` files strictly under `com/aria/companion/**` + `5` non-class resources (`META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/zh_cn.json`, `assets/aria/lang/en_us.json`, `assets/aria/textures/entity/aria_companion.png`).
- **Bytecode Target**: **121/121** `.class` files verified `major version: 65` (Java 21).
- **Required J2 & J1 Classes Verified Present (all `major version: 65`)**:
  - `com/aria/companion/providers/OpenAiCompatibleCloudProvider.class`
  - `com/aria/companion/providers/CloudConfigManager.class`
  - `com/aria/companion/providers/SessionCredentialStore.class`
  - `com/aria/companion/providers/SecretRedactor.class`
  - `com/aria/companion/client/dialogue/AriaSettingsScreen.class`
  - `com/aria/companion/client/dialogue/SettingsViewState.class`
  - `com/aria/companion/protocol/CloudProviderConfig.class`
  - `com/aria/companion/protocol/CloudProviderPreset.class`
  - `com/aria/companion/protocol/CloudErrorCategory.class`
  - `com/aria/companion/protocol/CredentialStorageMode.class`
  - `com/aria/companion/protocol/CredentialStorePort.class`
  - `com/aria/companion/protocol/CloudConnectionTestResult.class`
  - `com/aria/companion/runtime/JavaTurnRuntime.class`
  - `com/aria/companion/providers/OfflineTestModelProvider.class`
- **`META-INF/neoforge.mods.toml` Verification**:
  - Confirmed updated to pure-Java description: `description='''A pure-Java Minecraft 1.21.1 NeoForge AI companion mod with OpenAI-compatible cloud inference and offline testing.'''` (`OBS-J1-001` closed).
- **Forbidden Content & Server/Client Isolation Scans**:
  - `0` `gametest` classes or structures
  - `0` third-party / non-`com/aria/companion/` classes or embedded `.jar` dependencies
  - `0` `.env`, `.py`, `.js`, `.db`, `.sqlite`, or credential files (only benign legacy constant string `".aria_runtime/secret.token"` in `AriaConfig.class` for preserved `LEGACY_PYTHON_HTTP` mode; `0` actual secret keys or `sk-proj-`/`sk-live-`/`AIzaSy`/`ARIA_LLM_API_KEY` hits)
  - `0` client-only references (`net/minecraft/client`, `neoforged/neoforge/client`, `com/mojang/blaze3d`) across all **`98`** common `.class` files.

---

## 5. Observations & J1 Closure Tracking

### Closed from J1
- **`OBS-J1-001` (Closed)**: `META-INF/neoforge.mods.toml` now describes the pure-Java NeoForge cloud/offline architecture.
- **`OBS-J1-003` (Closed)**: `DialogueViewState.onError` now matches `lastSentRequestId` and preserves/restores player drafts on `rate_limited` and `timeout` (verified in `scenario04` & `scenario06`).

### Non-Blocking J2 Observations (Tracked for J3/J7 Polish)
1. **`OBS-J2-001` (Cosmetic status text wording, non-blocking — MC/Lead)**: `AriaBridgeService.updateNativeConnectionState()` (`line 746`) still initializes `JAVA_LIVE` world-join detail text as `"纯 Java 正式模式（J2 接入云端模型）"`, and `JavaTurnRuntime.LIVE_NOT_CONFIGURED_MESSAGE` (`line 58`, only reachable when constructed without `CloudConfigManager`) still says `"尚未在 J1 接入"`. In the wired client, `AriaDialogueScreen.init()` and `BridgeSyncingCloudConfigPort` immediately sync the real `CloudConfigPort` detail string, so gameplay behavior is unaffected, but removing milestone labels (`J1`/`J2`) from player-facing strings is recommended for J3/J7.
2. **`OBS-J2-002` (GameTest harness UI executor, non-blocking — Lead)**: Like `OBS-J1-002`, `AriaItemRegistryGameTests.j2PureJavaCloudProviderWithLocalMockHttpEndToEnd` (`line 1390`) uses `bridge.setUiExecutor(Runnable::run)` inside the headless test harness (production `McClientHooks` marshals UI updates onto `Minecraft.getInstance()::execute`).
