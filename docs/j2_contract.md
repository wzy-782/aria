# J2 Frozen Shared Contract — Native Java Cloud LLM Integration & Settings UI (`v1.4.0-java-j2`)

- **Owner**: Lead Coordinator (`com.aria.companion.protocol.*`, `AriaConfig`, `McRegistrationHooks`, `AriaMod`, `AriaClientMod`, `assets/aria/lang/*`)
- **Compatibility**: Strictly additive to `v1.3.0-java-j1` (`J1` offline test mode, `LEGACY_PYTHON_HTTP`, and all existing tests remain 100% backward-compatible).
- **Goal**: Enable pure-Java OpenAI-compatible cloud inference + minimal Minecraft-style Simplified Chinese in-game settings UI with **zero Python, zero Node.js, zero external backend, zero auto-retries causing duplicate billing, zero startup paid probes, and endpoint-bound session-only credentials**.

---

## 1. Frozen J2 Shared Types (`com.aria.companion.protocol`)

1. **`CloudProviderPreset`** (enum):
   - `OPENAI` (`openai`, `"OpenAI 官方"`, `"https://api.openai.com/v1"`, `"gpt-4.1-mini"`)
   - `DEEPSEEK` (`deepseek`, `"DeepSeek（OpenAI 兼容）"`, `"https://api.deepseek.com/v1"`, `"deepseek-chat"`)
   - `OPENAI_COMPATIBLE` (`openai_compatible`, `"自定义 OpenAI 兼容接口"`, `""`, `""`)
2. **`CloudErrorCategory`** (enum):
   - `MISSING_CREDENTIALS` (`"missing_api_key"`), `AUTHENTICATION_FAILED` (`"auth_failed"`), `RATE_LIMITED` (`"rate_limited"`), `INVALID_CONFIGURATION` (`"invalid_configuration"`), `TIMEOUT` (`"timeout"`), `CANCELLED` (`"cancelled"`), `NETWORK_ERROR` (`"network_error"`), `PROVIDER_ERROR` (`"provider_error"`), `MALFORMED_RESPONSE` (`"malformed_response"`), `EMPTY_RESPONSE` (`"empty_response"`), `REQUEST_TOO_LARGE` (`"request_too_large"`), `RESPONSE_TOO_LARGE` (`"response_too_large"`).
   - Maps directly to `NativeTurnException` via `category.toException(...)`.
3. **`CloudProviderConfig`** (immutable record — **NON-SECRET ONLY**, never holds API keys!):
   - `(CloudProviderPreset providerPreset, String baseUrl, String modelId, int timeoutMs, int maxOutputTokens)`
   - Enforces URL validation (`validateForLiveCall()`): requires `https://` for remote hosts (allows `http://` strictly on loopback `127.0.0.1`/`localhost`/`::1`), rejects userinfo (`user:pass@`), query strings, fragments, non-HTTP(S) schemes, blank/control-char model IDs.
   - Canonical `endpointBindingKey()` binds credentials strictly to `(scheme, host, effectivePort, normalizedPath)`.
4. **`CredentialStorageMode`** (enum):
   - `SESSION_ONLY` (default & sole J2 mode — in-memory only, wiped on clear / endpoint change / shutdown, never written to saves, logs, or modpack configs; no homegrown insecure encryption!).
5. **`CredentialStorePort`** (interface):
   - `storageMode()`, `hasCredentialFor(baseUrl)`, `resolveApiKeyFor(baseUrl)`, `maskedPreviewFor(baseUrl)`, `boundEndpointKey()`, `setSessionCredential(apiKey, baseUrl)`, `clear()`.
   - **Endpoint-change security invariant**: Changing `baseUrl` to a different `endpointBindingKey()` MUST NOT forward a previously entered API key to the new destination (`resolveApiKeyFor(newBaseUrl)` returns `Optional.empty()`).
6. **`CloudConnectionTestResult`** (immutable record) & **`CloudConnectionTestResult.CloudConfigPort`** (interface):
   - Bridges UX (`SettingsViewState` / `AriaSettingsScreen`) to BE (`CloudConfigManager` / `OpenAiCompatibleCloudProvider`).
   - `testConnectionAsync(candidateConfig, candidateApiKeyOrNull)` runs **ONLY** on explicit player action (NEVER on mod init, world join, or screen open!).
7. **Reused Existing Contracts**:
   - `NativeModelProvider`, `NativeTurnRuntimePort` (with `defaultTimeoutMs()`), `NativeTurnRequest`, `NativeTurnHandle`, `CancellationToken`, `NativeTurnException`, `AriaProtocolModels.CompanionReplyResponse`, `AriaProtocolModels.UsageStats`, `ActionAllowlist`.

---

## 2. Wire Protocol & Safety Bounds (BE — `OpenAiCompatibleCloudProvider`)

- **HTTP Client**: JDK 21 `java.net.http.HttpClient` async (`sendAsync`), `Redirect.NEVER` (blocks cross-origin `Authorization` redirect leaks), daemon worker pool, zero game/render thread blocking.
- **Endpoint**: `POST {normalizedBaseUrl}/chat/completions` with `Authorization: Bearer <key>`, `Content-Type: application/json; charset=utf-8`, `Accept: application/json`.
- **Size Bounds**:
  - Outbound JSON request body cap: `65,536` bytes (`REQUEST_TOO_LARGE`).
  - Inbound HTTP response body cap: `131,072` bytes (`RESPONSE_TOO_LARGE`), enforced incrementally while reading stream (never buffers unbounded response bodies into memory).
- **Retry Policy**: **Zero automatic retries (`retryCount = 0`)** on billable/ambiguous outcomes (`429`, `500`, `503`, timeout) so Aria never causes silent duplicate charges.
- **Structured Output & Untrusted Data Guard**:
  - Treats all item names, lore, player messages, and model output as untrusted data.
  - Parses JSON `{"dialogue": "...", "overhead_bubble": "..."}` cleanly if returned, or falls back to sanitized plain assistant `content` text (stripping `<think>...</think>` blocks, control characters, and `§` formatting codes).
  - Always sets `action.type = "NONE"` (`requiresExplicitIntent = true`) for J2 cloud replies (never executes commands, file access, URLs, or unauthorized movement from model text).
  - Sets `mode = "java_live"` and populates `AriaProtocolModels.UsageStats`:
    - When `usage` object is present in response JSON: `providerReported = true`, sets `promptTokens`, `completionTokens`, `totalTokens`, plus optional `cachedInputTokens` (`prompt_tokens_details.cached_tokens`) & `reasoningTokens` (`completion_tokens_details.reasoning_tokens`), leaving absent fields strictly `null` (never fabricated).
    - When `usage` object is absent: `providerReported = false`, all token fields `null`.
- **Secret Redaction**: All logs, exceptions, HTTP error bodies, and UI messages pass through `SecretRedactor.redact(...)` stripping exact API keys, `Bearer ...`, `sk-...`, and `X-Aria-Token` values.

---

## 3. Exclusive J2 File Ownership Map

| Worker | Exclusive Write Scope |
|---|---|
| **Lead** | `docs/j2_contract.md`, `com.aria.companion.protocol.*`, `AriaConfig.java`, `AriaMod.java`, `AriaClientMod.java`, `McRegistrationHooks.java`, `assets/aria/lang/{zh_cn,en_us}.json`, `mod/gradle.properties`, `mod/src/gametest/`, `README.md`, `STATUS.md` |
| **`j2-be`** | `com.aria.companion.providers.{OpenAiCompatibleCloudProvider,SessionCredentialStore,CloudConfigManager,SecretRedactor}.java`, `com.aria.companion.runtime.JavaTurnRuntime.java` (additive dynamic timeout supplier / provider support only), tests in `mod/src/test/java/com/aria/companion/{providers,runtime}/`, `reports/BE.md` |
| **`j2-ux`** | `com.aria.companion.client.dialogue.{SettingsViewState,AriaSettingsScreen,AriaDialogueScreen,UxClientHooks}.java`, tests in `mod/src/test/java/com/aria/companion/client/dialogue/`, `reports/UX.md` |
| **`j2-qa`** | `mod/src/test/java/com/aria/companion/qa/J2CloudIntegrationBlackBoxTest.java` (+ local mock HTTP server helper in `qa/` package), `qa/j2_verification.md`, `reports/QA.md` |
