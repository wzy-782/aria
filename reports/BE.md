# BE Role Report — Runtime, Providers, and Headless CLI

- **Role**: BE (Runtime and cloud inference engineer)
- **Contract revision**: `1.0.0`
- **Status**: Implemented & verified against frozen v1.0.0 contracts and explicit test doubles

## Changed Paths (Exclusive BE Scope Only)

- `backend/aria/providers/__init__.py`
- `backend/aria/providers/openai_compatible.py`
- `backend/aria/providers/fake_provider.py`
- `backend/aria/runtime/__init__.py`
- `backend/aria/runtime/prompt_loader.py`
- `backend/aria/runtime/loop.py`
- `backend/aria/runtime/service.py`
- `backend/aria/runtime/app.py`
- `backend/aria/runtime/cli.py`
- `backend/tests/runtime/__init__.py`
- `backend/tests/runtime/doubles.py`
- `backend/tests/runtime/test_providers.py`
- `backend/tests/runtime/test_runtime_loop.py`
- `backend/tests/runtime/test_http_service.py`
- `backend/tests/runtime/test_prompt_and_cli.py`
- `reports/BE.md`

No shared files, contracts, `STATUS.md`, or other workers' paths were modified.

## Exact Commands Run & Test Outcomes

1. `.venv/bin/pytest -v backend/tests/runtime/`
   - **Outcome**: `29 passed in 0.74s` (0 warnings, 0 skips)
2. `.venv/bin/pytest -v backend/tests/runtime/ backend/tests/test_contracts_v1.py`
   - **Outcome**: `34 passed in 0.80s` (29 BE tests + 5 Stage 0 contract tests)

### Verified Behaviors (Observed in Automated Tests)

- **Loopback HTTP & Security (`app.py`, `service.py`)**:
  - `create_app(config, provider, planner, memory_store, tool_registry)` validates loopback-only binding (`127.0.0.1`, `::1`, `localhost`; refuses `0.0.0.0` and non-loopback hosts).
  - Constant-time `X-Aria-Token` auth middleware (`hmac.compare_digest`) enforces HTTP 401 on all `/v1/*` routes except `GET /v1/health`.
  - Pure ASGI `MaxBodySizeMiddleware` enforces 262,144-byte max body limit (HTTP 413) for both `Content-Length` and chunked/streaming requests.
  - `SecretRedactingFilter` + `redact_secrets` scrub `ARIA_LLM_API_KEY`, `Bearer ...`, `sk-...`, and `X-Aria-Token` from logs and error payloads.
  - FastAPI lifespan runs `memory_store.initialize()` and `await tool_registry.startup()` on startup, and `await tool_registry.shutdown()`, `await provider.aclose()`, and `memory_store.close()` on shutdown.
  - All 7 v1.0.0 endpoints verified: `GET /v1/health`, `POST /v1/turns`, `POST /v1/turns/{request_id}/cancel`, `POST /v1/events`, `POST /v1/actions/result`, `POST /v1/memory/export`, `POST /v1/memory/reset` (requires `confirm=true` and `confirm_save_id == save_id`).
- **Conversation & Tool Loop (`loop.py`, `prompt_loader.py`)**:
  - Recorded synthetic HTTP transport (`httpx.MockTransport`) verified end-to-end: request -> tool call -> evidence -> follow-up -> validated reply via `PlannerPort.validate_and_commit_turn(...)`.
  - Per-turn deadline, `max_tool_calls_per_turn` hard cap (withholds tools after cap and exits `degraded` with `tool_call_limit_exceeded` if model refuses to stop), tool timeout degradation, and unknown-tool rejection (never invokes unregistered tools).
  - In-flight cancellation via `asyncio.Event` (and HTTP `/v1/turns/{id}/cancel`) returns `status="cancelled"` and skips committing side effects.
  - `ActionAllowlist` strips non-allowlisted actions (`RUN_COMMAND`, forbidden keys) and unrequested movement actions during discussion (`has_explicit_movement_intent`), while permitting explicit movement commands (`跟我来` / `在这里等我`).
  - Duplicate `(session_id, save_id, player_uuid, request_id)` turns suppress re-emission of actions; duplicate `/v1/actions/result` reports are deduplicated by `action_id`.
  - Session/save isolation enforced on snapshot scope, bounded dialogue history, and per-session usage counters (tokens reported only when `provider_reported=True`; never invents counts or prices).
  - Private reasoning tags (`<think>...</think>`, unclosed tags, and JSON `reasoning`/`thought` fields) stripped from dialogue/bubble and never logged.
  - Untrusted data (player messages, item names, book components, tool results) sanitized and fenced inside explicit context markers.
  - `POST /v1/events` persists locally and runs `PlannerPort.evaluate_initiative(...)` locally; verified ZERO cloud calls when `initiative_enabled=False` (default), muted, `in_combat`, `in_screen`, cooldown active, or session initiative cap reached. When enabled and permitted, movement is forbidden (`NONE`) and model may choose silence (`choose_silence=true`).
  - `PromptLoader` reads UTF-8 `character/{SOUL,LORE,BEHAVIOR}.md` + on-demand `skills/<name>.md`, falls back cleanly to minimal defaults when files are absent, and blocks path traversal (`../...`).
- **Providers (`openai_compatible.py`, `fake_provider.py`)**:
  - `OpenAICompatibleProvider` (`mode="live"`): async `httpx` client against `provider_base_url` / `provider_model` / `config.provider_api_key()`, bounded retries with `Retry-After`/backoff on 429 & 5xx, cancellable mid-flight & during backoff, timeout handling, invalid HTTP JSON & malformed tool-argument error handling, and explicit `ProviderConfigError(code="missing_api_key")` / `status="error"` when API key is missing (NO silent fallback to fake mode).
  - `DeterministicFakeProvider` (`mode="fake"`): explicitly selected only when `config.mode == "fake"`, visibly reports `mode="fake"`, drives real tool calls, and grounds output dynamically in `PlanningContext` / `WorldSnapshot` / `ToolResult` / memory with zero scenario-name switching (counterfactually verified).

## Verified vs. Simulated Limits

- **Verified locally (real code)**: FastAPI ASGI routing, middlewares (auth, 413 body limit, redaction), lifespan lifecycle, `OpenAICompatibleProvider` HTTP serialization/retry/timeout/cancellation/parsing against `httpx.MockTransport`, `ConversationRuntime` loop & safety guards, `DeterministicFakeProvider`, `PromptLoader`, and `cli.py`.
- **Simulated boundaries (explicit test doubles in `backend/tests/runtime/doubles.py`)**:
  - Cloud LLM endpoint was simulated via synthetic `httpx.MockTransport` (no live paid cloud API calls were made).
  - `PlannerPort`, `MemoryStorePort`, and `ToolRegistryPort` were exercised with explicit in-memory doubles pending Stage 2 integration with PLAN (`SQLiteMemoryStore`, `AdventurePlanner`) and TOOLS (`ToolRegistry` / `McInsightMCP`).
  - Live Minecraft NeoForge bridge round-trip and live cloud model quality remain to be verified during Stage 2/3 integration and opt-in live eval.

## Exact Integration Hooks for the Lead (`backend/aria/main.py`)

No contract changes required; all BE interfaces strictly match `contracts v1.0.0`.

1. **Startup / FastAPI App Factory**:
   ```python
   from aria.providers import create_provider
   from aria.runtime import create_app, run_server

   app = create_app(config, provider, planner, memory_store, tool_registry)
   run_server(config, app)
   ```
2. **Headless CLI Wiring (`backend/aria/main.py`)**:
   ```python
   from aria.runtime import run_cli

   def main(argv=None) -> int:
       return run_cli(
           argv,
           planner_factory=lambda cfg: AdventurePlanner(...),
           memory_factory=lambda cfg: SQLiteMemoryStore(cfg.db_path),
           tools_factory=lambda cfg: ToolRegistry(cfg),
       )
   ```
3. **Fixture-Driven Smoke & Demo Commands (once wired in `backend/aria/main.py`)**:
   - Smoke test (explicit fake mode):
     `.venv/bin/python -m aria.main --mode fake smoke --fixture contracts/fixtures/chinese_dialogue_roundtrip.json`
   - Interactive terminal demo (explicit fake mode):
     `.venv/bin/python -m aria.main --mode fake demo --fixture contracts/fixtures/chinese_dialogue_roundtrip.json`
   - Start loopback HTTP server:
     `.venv/bin/python -m aria.main serve`


---

# J1 Pure-Java Migration Update — Native Turn Runtime & Offline Test Provider (`v1.3.0-java-j1`)

- **Role**: BE (Pure-Java AI runtime & provider engineer)
- **Contract revision**: `v1.3.0-java-j1` (`docs/j1_contract.md`, `contracts/fixtures/j1_offline_item_qa.json`)
- **Status**: Implemented & verified via JDK 21 JUnit 5 (`18/18` passing, zero network / zero legacy Python HTTP / zero external dependencies)

## Changed Paths (Exclusive J1 BE Scope Only)

- `mod/src/main/java/com/aria/companion/providers/OfflineTestModelProvider.java` (new)
- `mod/src/main/java/com/aria/companion/runtime/JavaTurnRuntime.java` (new)
- `mod/src/test/java/com/aria/companion/providers/OfflineTestModelProviderTest.java` (new)
- `mod/src/test/java/com/aria/companion/runtime/JavaTurnRuntimeTest.java` (new)
- `reports/BE.md` (appended J1 section; preserved historical records above)

No shared contracts (`com.aria.companion.protocol.*`), `AriaConfig.java`, `AriaMod.java`, `AriaClientMod.java`, `game/`, `bridge/`, `client/`, `STATUS.md`, or `backend/` files were modified.

## Implemented Components & Behavior

1. **`com.aria.companion.providers.OfflineTestModelProvider` (implements `NativeModelProvider`)**:
   - Declares `providerId() = "offline_test_provider"`, `modeTag() = "java_offline_test"`, `isTestProvider() = true`.
   - Pure in-memory offline execution: zero `HttpClient`, zero `java.net.*`, zero `127.0.0.1:8765` access, zero `.env` / API key reads.
   - Immediately returns a cancelled `CompletableFuture` if `cancellationToken.isCancelled()` before execution.
   - Produces deterministic Simplified Chinese `[离线测试模式]` replies populating full `CompanionReplyResponse` (`schemaVersion`, `requestId`, `sessionId`, `saveId`, `playerUuid`, `timestampMs`, `status="ok"`, `speaker="Aria"`, `mode="java_offline_test"`, `action.type="NONE"`, `usage.providerReported=false` with `null` token fields, `evidence` from `main_hand_snapshot`, concise `overheadBubble`).
   - Held-item replies cleanly include `displayName` (when non-blank and distinct from `itemId`), `itemId`, `count`, optional durability (`remaining/maxDamage`), and optional enchantment summary, plus an explicit placeholder notice stating it is an offline test reply rather than real LLM reasoning. Untrusted item/question text is sanitized of `§` formatting codes and control characters.
   - Empty-hand replies explicitly state `空手` and prompt the player to hold the item in their main hand before asking.

2. **`com.aria.companion.runtime.JavaTurnRuntime` (implements `NativeTurnRuntimePort`)**:
   - Constructors & factories:
     - `new JavaTurnRuntime(NativeRuntimeMode mode, NativeModelProvider provider, long defaultTimeoutMs)`
     - `new JavaTurnRuntime(NativeRuntimeMode mode, NativeModelProvider provider, long defaultTimeoutMs, int maxWorkerThreads, int maxQueueCapacity)`
     - `JavaTurnRuntime.forOfflineTest(long timeoutMs)`
     - `JavaTurnRuntime.forLiveUnconfigured(long timeoutMs)`
     - `JavaTurnRuntime.fromMode(NativeRuntimeMode mode, long timeoutMs)`
   - Rejects `NativeRuntimeMode.LEGACY_PYTHON_HTTP` with `IllegalArgumentException`.
   - **Fail-Closed `JAVA_LIVE` Red Line**: when `mode == JAVA_LIVE` and (`provider == null` or `provider.isTestProvider()`), `submitTurn(request)` never invokes the provider and never fabricates a reply; it immediately returns a failed `NativeTurnHandle` carrying `NativeTurnException("live_provider_not_configured", "当前为正式模式，云端模型接口尚未在 J1 接入，不会伪造答复。如需离线联调请显式启用 java_offline_test 模式。", false)`.
   - **Async Bounded Execution & Timeout**: bounded daemon `ThreadPoolExecutor` (`aria-java-runtime-*`, default 2 threads / 16 queue capacity, `runtime_busy` on saturation) + single-thread daemon `ScheduledThreadPoolExecutor` (`aria-java-timeout`, `removeOnCancelPolicy=true`). Timeout triggers `CancellationToken`, cancels the provider future, removes the in-flight slot, and fails the external handle with `NativeTurnException("timeout", ..., true)`.
   - **Explicit Cancellation, Session Rotation & Late-Reply Suppression**: supports `handle.cancel(reason)`, `runtime.cancel(requestId, reason)`, direct `handle.future().cancel(true)`, and `runtime.onSessionChanged(newSessionOrNull)` (immediately cancels all in-flight turns whose session differs from `newSessionOrNull`, using an atomic session epoch to prevent concurrent submit races). Any late provider reply after cancel/timeout/session-change is completely discarded.
   - **Validation & Exception Recovery**: verifies non-null response and exact `requestId` + `SessionContext` match (`sessionId`, `saveId`, `playerUuid`), converting nulls/mismatches/sync throws/async failures into `NativeTurnException("provider_error", ...)` while releasing the in-flight slot and clearing worker interrupt state so subsequent turns succeed cleanly.
   - `shutdown()` cancels all in-flight turns, clears slots, shuts down executors, and rejects subsequent `submitTurn` calls with `NativeTurnException("runtime_stopped", ..., false)`.

## Exact Commands Run & Test Outcomes

1. `flock /tmp/aria_j1_gradle.lock bash -c 'cd /home/wangziyi_google_com/aria/mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --tests "com.aria.companion.runtime.*" --tests "com.aria.companion.providers.*" --rerun-tasks --no-daemon'`
   - **Outcome**: `BUILD SUCCESSFUL in 13s` — **18/18 tests passed** (`0` skipped, `0` failures, `0` errors):
     - `OfflineTestModelProviderTest`: `6/6` passed (identity, frozen `j1_offline_item_qa.json` cases for `minecraft:compass` / `create:brass_hand` / empty hand, durability & enchantments & sanitization, blank display name, pre-cancelled token, zero network/legacy/secret references).
     - `JavaTurnRuntimeTest`: `12/12` passed (async offline test items & empty hand, daemon worker thread non-blocking execution, slow-provider timeout + token cancel + late-reply suppression, `handle.cancel` + `runtime.cancel` + post-cancel listener invocation, late-reply drop after `onSessionChanged(sessionB)` and after explicit `handle.cancel` + `handle.future().cancel(true)`, `onSessionChanged(null)` vs same-session preservation, sync/async/null/mismatched-ID/mismatched-session error recovery, `JAVA_LIVE` fail-closed for `null` & `OfflineTestModelProvider` + `LEGACY_PYTHON_HTTP` constructor rejection, bounded queue `runtime_busy` + `shutdown()`/`runtime_stopped`, `JAVA_LIVE` non-test provider J2 readiness, zero network/legacy/secret references).

## Integration Hooks for Lead (`McRegistrationHooks`)

No shared contract changes or interface gaps found; all BE implementations conform directly to frozen `com.aria.companion.protocol.*` (`v1.3.0-java-j1`).

```java
AriaConfig config = AriaConfig.fromEnvironment();
if (config.runtimeMode().isNativeJava()) {
    NativeTurnRuntimePort runtime = JavaTurnRuntime.fromMode(
            config.runtimeMode(), config.requestTimeoutMs());
    bridgeService = new AriaBridgeService(runtime);
} else {
    AriaHttpClient httpClient = new AriaHttpClient(config);
    bridgeService = new AriaBridgeService(httpClient);
}
```
(Alternatively use explicit factories `JavaTurnRuntime.forOfflineTest(config.requestTimeoutMs())` and `JavaTurnRuntime.forLiveUnconfigured(config.requestTimeoutMs())`.)

## Verified vs. Unverified Scope

- **Verified (automated JDK 21 JUnit 5)**: `OfflineTestModelProvider` and `JavaTurnRuntime` behavior across all normal, timeout, cancel, late-reply, session-change, error-recovery, queue-saturation, shutdown, and fail-closed `JAVA_LIVE` scenarios, with zero Python/Node/HTTP dependencies.
- **Unverified by BE (owned by Lead / MC / QA / J2)**:
  - End-to-end wiring inside `McRegistrationHooks` + `AriaBridgeService` + `DialogueViewState` (Lead integration & QA verification).
  - Real Minecraft JAR build / `runGameTestServer` regression after Lead wiring.
  - Real cloud LLM providers and client API key storage (deferred to J2; J1 intentionally remains offline/fail-closed).


---

# J2 Pure-Java Cloud LLM Integration Update (`v1.4.0-java-j2`)

- **Role**: BE (`j2-be` — Pure-Java cloud LLM runtime, provider, credential store & config manager)
- **Contract revision**: `v1.4.0-java-j2` (`docs/j2_contract.md`)
- **Status**: Implemented & verified via JDK 21 JUnit 5 (`36/36` passing against local loopback `127.0.0.1` `HttpServer` mocks; zero external dependencies, zero `.env` / real API key access, zero real network traffic)

## Changed Paths (Exclusive J2 BE Scope Only)

- `mod/src/main/java/com/aria/companion/providers/SecretRedactor.java` (new)
- `mod/src/main/java/com/aria/companion/providers/SessionCredentialStore.java` (new)
- `mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java` (new)
- `mod/src/main/java/com/aria/companion/providers/CloudConfigManager.java` (new)
- `mod/src/main/java/com/aria/companion/runtime/JavaTurnRuntime.java` (incremental: dynamic `LongSupplier timeoutMsSupplier` & `forLiveCloud(NativeModelProvider, LongSupplier)`; 100% J1 backward-compatible)
- `mod/src/test/java/com/aria/companion/providers/SecretRedactorTest.java` (new)
- `mod/src/test/java/com/aria/companion/providers/SessionCredentialStoreTest.java` (new)
- `mod/src/test/java/com/aria/companion/providers/OpenAiCompatibleCloudProviderTest.java` (new)
- `mod/src/test/java/com/aria/companion/providers/CloudConfigManagerTest.java` (new)
- `mod/src/test/java/com/aria/companion/runtime/JavaTurnRuntimeTest.java` (appended J2 dynamic timeout & `forLiveCloud` tests; all 12 J1 tests preserved)
- `reports/BE.md` (appended J2 section; preserved Stage 0–3 & J1 records)

No shared contracts (`protocol/*`), `AriaConfig.java`, `AriaMod.java`, `AriaClientMod.java`, `McRegistrationHooks.java`, `bridge/`, `game/`, `client/`, `STATUS.md`, `docs/`, or `backend/` files were modified.

## Implemented Components & Security Invariants

1. **`com.aria.companion.providers.SecretRedactor`**:
   - Pure static redaction helper covering exact known secrets (raw, trimmed, URL-encoded), `Authorization: Bearer|Basic|Token|<raw>`, standalone `Bearer ...`, arbitrary-length `sk-...` (including `sk-proj-...` without mangling words like `task-manager`), `X-Aria-Token`, `X-Api-Key`, URL `user:pass@` userinfo, and `?api_key=` / `?key=` / `?access_token=` / `?token=` query parameters.
   - Provides `redact(...)`, `redactThrowable(...)`, and `sanitizeUrlForLog(...)`; idempotent across repeated invocations.
2. **`com.aria.companion.providers.SessionCredentialStore`** (implements `CredentialStorePort`):
   - Strictly `CredentialStorageMode.SESSION_ONLY` using an in-memory `char[]` buffer wiped with `\0` on overwrite or `clear()`.
   - Strictly binds credentials via `CloudProviderConfig.normalizeEndpointBindingKey(baseUrl)`: `hasCredentialFor(url)`, `resolveApiKeyFor(url)`, and `maskedPreviewFor(url)` match ONLY when normalized `(scheme, host, effectivePort, path)` keys match; changing endpoints never forwards prior credentials to a new destination.
   - `maskedPreviewFor(url)` returns only the opaque mask `"••••••••"` (no prefix/suffix exposure); `toString()` never prints credential material.
3. **`com.aria.companion.providers.OpenAiCompatibleCloudProvider`** (implements `NativeModelProvider`, `isTestProvider() == false`, `modeTag() == "java_live"`):
   - Built strictly on JDK 21 `java.net.http.HttpClient` (`HTTP_1_1`, `Redirect.NEVER` to block cross-origin `Authorization` forwarding, separate bounded daemon pools for HTTP dispatch and stream reading + 1-thread daemon deadline guard; never blocks game/render threads).
   - **Pre-validation (zero network calls on failure)**: validates `config.validateForLiveCall()` -> `INVALID_CONFIGURATION`, checks `credentialStore.resolveApiKeyFor(config.baseUrl())` -> `MISSING_CREDENTIALS` (never fabricates replies), respects pre-cancelled `CancellationToken`, and caps outbound JSON payload at `<= 65,536` bytes (`REQUEST_TOO_LARGE`).
   - **Untrusted input/output framing**: system prompt explicitly marks player messages, item IDs, display names, enchantments, and metadata as untrusted data and limits replies to read-only Simplified Chinese gameplay advice (1–3 sentences unless `detailRequested`). Parses structured `{"dialogue":"...","overhead_bubble":"..."}` (including markdown fenced JSON) or plain text, strips `<think>...</think>` blocks, `§` formatting codes, control characters, and any echoed secrets, and unconditionally enforces `action.type = "NONE"` with `requiresExplicitIntent = true`.
   - **Bounded streaming & zero-retry classification (`retryCount = 0`)**: reads responses incrementally via `BodyHandlers.ofInputStream()` enforcing `<= 131,072` bytes (`RESPONSE_TOO_LARGE` on both `Content-Length` header and chunked overflow without buffering unbounded responses). Maps `401/403 -> AUTHENTICATION_FAILED`, `429 -> RATE_LIMITED` (0 retries), `5xx -> PROVIDER_ERROR` (0 retries), `3xx -> INVALID_CONFIGURATION` (redirects blocked), `400/404/405/422 -> INVALID_CONFIGURATION` (with redacted `error.message`), `HttpTimeoutException`/stalled-body deadline -> `TIMEOUT`, `IOException`/`ConnectException` -> `NETWORK_ERROR`, bad JSON/missing choices -> `MALFORMED_RESPONSE`, blank/null/`<think>`-only content -> `EMPTY_RESPONSE`. Bidirectional cancellation immediately aborts `HttpClient` futures and closes active streams.
   - **Exact real usage accounting**: parses `usage.{prompt_tokens,completion_tokens,total_tokens}` plus optional `prompt_tokens_details.cached_tokens` (and `prompt_cache_hit_tokens`) and `completion_tokens_details.reasoning_tokens`. Sets `providerReported = true` iff at least one real numeric metric is reported, leaves absent fields strictly `null` (never fabricated), sets `providerReported = false` when `usage` is absent, and records `inferenceRequests = 1`, `retryCount = 0`.
   - **Explicit `testConnectionAsync(candidateConfig, candidateApiKeyOrNull)`**: invoked strictly on user action, reuses stored credentials ONLY when already bound to `candidateConfig.baseUrl()`, sends a single `max_tokens: 16` probe without mutating stored credentials, and returns redacted `CloudConnectionTestResult` with latency, resolved model, and real usage.
4. **`com.aria.companion.providers.CloudConfigManager`** (implements `CloudConnectionTestResult.CloudConfigPort`):
   - Persists ONLY non-secret fields (`provider_preset`, `base_url`, `model_id`, `timeout_ms`, `max_output_tokens`) atomically to optional `nonSecretConfigFile` (e.g., `<gameDir>/config/aria-cloud.json`), never writing API keys and ignoring any unexpected `api_key` field on load; falls back cleanly to `CloudProviderConfig.defaults()` if missing or corrupted.
   - Zero startup network calls during construction or reload.
   - `saveConfiguration(...)` enforces endpoint-change credential wiping when switching `baseUrl` with a blank key; `clearConfiguration()` wipes credentials, resets defaults, and removes persisted file.
   - Exposes `createRuntime()`, `cloudProvider()`, `credentialStore()`, and `shutdown()` for clean Lead integration.
5. **`com.aria.companion.runtime.JavaTurnRuntime`**:
   - Added `LongSupplier timeoutMsSupplier` constructors and `forLiveCloud(NativeModelProvider, LongSupplier)` / `forLiveCloud(NativeModelProvider, long)` factories while retaining 100% backward compatibility with all J1 constructors, fail-closed `JAVA_LIVE` protection against test providers, and zero network/secret references in `JavaTurnRuntime.java`.
   - `defaultTimeoutMs()` and `submitTurn(...)` dynamically read the configured timeout with safe `FALLBACK_TIMEOUT_MS` (`28,000 ms`) fallback.

## Exact Commands Run & Test Outcomes

1. `flock /tmp/aria_j2_gradle.lock bash -c 'cd /home/wangziyi_google_com/aria/mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --tests "com.aria.companion.providers.*" --tests "com.aria.companion.runtime.*" --rerun-tasks --no-daemon'`
   - **Outcome**: `BUILD SUCCESSFUL in 16s` — **36/36 tests passed** (`0` failures, `0` errors, `0` skipped):
     - `SecretRedactorTest`: `3/3` passed
     - `SessionCredentialStoreTest`: `2/2` passed
     - `OpenAiCompatibleCloudProviderTest`: `9/9` passed (structured JSON & full usage, plain text/empty hand/unknown & partial usage, missing key/invalid config/endpoint switch/oversized request with 0 HTTP calls, 401/403/429/500/503/404 zero retries + secret redaction, 302 redirect blocking, malformed JSON/empty/think-only/Content-Length & chunked >128KB response abort, header & stalled-body timeout + pre/mid-flight cancel + unreachable port network error, explicit `testConnectionAsync` success/failure/endpoint-binding, source check for zero `.env`/`ARIA_LLM_API_KEY`)
     - `CloudConfigManagerTest`: `2/2` passed (non-secret-only atomic persistence, zero startup calls, reload session-only isolation, endpoint-switch key wipe, dynamic runtime timeout & live turn, `clearApiKey` & `clearConfiguration`, corrupted JSON fallback & ignoring disk `api_key`)
     - `OfflineTestModelProviderTest`: `6/6` passed (J1 regression green)
     - `JavaTurnRuntimeTest`: `14/14` passed (all 12 J1 tests + 2 new J2 dynamic timeout / `forLiveCloud` tests)

## Integration Hooks for Lead (`McRegistrationHooks` & `AriaClientMod`)

No shared contract changes or interface gaps encountered. Recommended Lead wiring:

```java
// In McRegistrationHooks (common side, zero client imports, zero startup HTTP calls):
private static volatile CloudConfigManager cloudConfigManager;

public static synchronized CloudConfigManager getOrCreateCloudConfigManager() {
    if (cloudConfigManager == null) {
        AriaConfig cfg = AriaConfig.fromEnvironment();
        Path configFile = resolveClientConfigPath(); // e.g., FMLPaths.CONFIGDIR.get().resolve("aria-cloud.json")
        cloudConfigManager = new CloudConfigManager(cfg.runtimeMode(), configFile);
    }
    return cloudConfigManager;
}

public static CloudConnectionTestResult.CloudConfigPort getCloudConfigPort() {
    return getOrCreateCloudConfigManager();
}

// In createBridgeService(AriaConfig config):
if (config.runtimeMode() == NativeRuntimeMode.JAVA_LIVE) {
    CloudConfigManager mgr = getOrCreateCloudConfigManager();
    return new AriaBridgeService(mgr.createRuntime());
} else if (config.runtimeMode() == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
    return new AriaBridgeService(JavaTurnRuntime.forOfflineTest(config.requestTimeoutMs()));
}
return new AriaBridgeService(new AriaHttpClient(config));

// In AriaClientMod (Dist.CLIENT):
UxClientHooks.bindCloudConfigPort(McRegistrationHooks.getCloudConfigPort());
```

*(Note for `AriaBridgeService`: in `JAVA_LIVE`, `AriaBridgeService.handleNativeTurnFailure` currently sets `ConnectionState.DEGRADED` for `live_provider_not_configured`; Lead may optionally also refresh/align `ConnectionState.DEGRADED` on `missing_api_key` / `auth_failed` and call `cloudConfigManager.shutdown()` on mod/client lifecycle exit to wipe session memory immediately.)*

## Verified vs. Unverified Scope

- **Verified locally (automated JDK 21 JUnit 5 + local `127.0.0.1` `HttpServer`)**: `SecretRedactor`, `SessionCredentialStore`, `OpenAiCompatibleCloudProvider`, `CloudConfigManager`, `JavaTurnRuntime` dynamic timeout & `forLiveCloud`, and J1 `OfflineTestModelProvider` backward compatibility.
- **Not verified by BE (owned by Lead / QA / explicit future opt-in live test)**:
  - Lead wiring inside `McRegistrationHooks`, `AriaClientMod`, and full `AriaBridgeService` + `SettingsViewState` end-to-end integration.
  - Full mod JAR build, `runGameTestServer`, and QA black-box suite (`J2CloudIntegrationBlackBoxTest`).
  - Real paid external HTTPS endpoints (OpenAI / DeepSeek live APIs — explicitly prohibited without separate user authorization).
