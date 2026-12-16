# F-Search Gate 1 Pilot — Provider & Protocol Vertical Slice Audit (`providers`)

- **Author**: `providers`
- **Batch**: Aria F-Search (`J5 Web Search Feasibility`) — Phase 1 (Gate 1 Pilot Vertical Slice)
- **Verification Date**: `2026-12-16`
- **Aria Repository Baseline**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (read-only snapshot at `scratch/repo/`)
- **Companion Machine-Readable Matrix**: [`pilot-rows.csv`](./pilot-rows.csv) (strictly conforming to the 17-column header frozen in `scratch/FROZEN_BASELINE.md` §3.1)
- **Live Paid API Calls Executed**: **0** (strictly read-only official web documentation audit + static inspection of Aria Java source code; zero real API keys used)

---

## 1. Evidence Classification & Ground-Truth Baseline (`30363f3`)

All claims in this audit are tagged strictly by evidence level:
- **Observed (Repo `30363f3`)**: Directly verified in `scratch/repo/` Java source code and frozen contracts.
- **Documented (Official Docs, `2026-12-16`)**: Verified via read-only lookup of official vendor documentation URLs.
- **UNKNOWN**: Undocumented in public vendor docs, account-tier/entitlement-dependent, or unverified because zero live paid API calls are permitted in this research batch.

### 1.1 Exact Baseline of Aria's Current Cloud Stack (Observed at `30363f3`)

| Component | Exact Baseline Behavior (`30363f3`) | Implication for J5 Web Search |
|---|---|---|
| `CloudProviderPreset.java` (L8–L11) | 3 presets only: `OPENAI` (`https://api.openai.com/v1`, `gpt-4.1-mini`), `DEEPSEEK` (`https://api.deepseek.com/v1`, `deepseek-chat`), `OPENAI_COMPATIBLE` (`""`, `""`). | **Critical drift observed**: DeepSeek officially retired `deepseek-chat` on `2026-07-24` (hard rejection; replaced by `deepseek-flash`). OpenAI's default `gpt-4.1-mini` does **not** support web search on `/chat/completions`. |
| `CloudConfigManager.java` (L50–L54, L333–L339) | Persists strictly 5 non-secret fields: `provider_preset`, `base_url`, `model_id`, `timeout_ms`, `max_output_tokens`. Zero startup network probes. | No persisted fields for search enablement, search mode/engine, API wire style (`/chat/completions` vs `/responses`), or per-turn search budget. |
| `SessionCredentialStore.java` (L29–L102) | Single in-memory `SESSION_ONLY` API key bound strictly to `CloudProviderConfig.endpointBindingKey()` (`scheme://host:port/path`). Wiped on endpoint change. | Fits single-key goal (`1 model key = immediate use`). Any provider native search using the same `baseUrl` prefix reuses the bound key cleanly; separate third-party search hosts (e.g., Tavily/Brave) cannot reuse the model key (and MUST NOT receive it). |
| `OpenAiCompatibleCloudProvider.java` — Transport (L100–L104, L175–L180, L403–L409, L1561–L1563) | Hardcoded `POST {baseUrl}/chat/completions`, `Authorization: Bearer <key>`, `Content-Type: application/json; charset=utf-8`, `Accept: application/json`, `Redirect.NEVER`, `connectTimeout=10s`, default `timeoutMs=28s`, `retryCount=0`, `MAX_REQUEST_BYTES=65_536`, `MAX_RESPONSE_BYTES=131_072`. | Cannot call `/v1/responses`, `/v1/tools/search`, `/v1/tools/fetch`, or Gemini native `generateContent`/`interactions` without adding protocol adapters. `131_072` B response cap can clip verbose search citations/snippets if raw excerpts are returned. |
| `OpenAiCompatibleCloudProvider.java` — Turn Payload (L962–L980) | Sends strictly `{"model", "max_tokens", "messages": [system, user]}`. Never sends `tools`, `web_search_options`, `plugins`, `extra_body`, `thinking`, or `max_completion_tokens`. | Cannot invoke OpenAI `/responses` `web_search`, DeepSeek `deepseek_web_search`/`deepseek_read_url`, OpenRouter `openrouter:web_search`/`plugins`, or Gemini `extra_body`. Hardcoded `max_tokens` can trigger HTTP 400 on legacy OpenAI `-search-preview` or reasoning models requiring `max_completion_tokens`. |
| `OpenAiCompatibleCloudProvider.java` — Connection Probe (L102, L309–L387, L982–L1000) | `testConnectionAsync` fires an explicit billable `POST /chat/completions` (`max_tokens: 16`, user `"ping"`). Never auto-runs on startup or screen open. | **Hidden search-cost trap**: If a player enters an always-search model ID (e.g., OpenRouter `<model>:online` or OpenAI `gpt-4o-mini-search-preview`), even clicking "测试连接" triggers a billable web search call. |
| `OpenAiCompatibleCloudProvider.java` — Response & Usage Parser (L690–L872, L905–L960) | Parses only `choices[0].message.content`, `model`, and Chat Completions `usage` (`prompt_tokens`, `completion_tokens`, `total_tokens`, `prompt_tokens_details.cached_tokens` / `prompt_cache_hit_tokens`, `completion_tokens_details.reasoning_tokens`). Hardcodes `usage.toolCalls = 0`, `estimatedCostUsd = null`, `action.type = "NONE"`. Never populates `EvidenceRef.sourceUrl` (field already exists at `AriaProtocolModels.java` L290!). | Silently discards `choices[0].message.annotations` (`url_citation`), `/responses` `output[]`, Gemini `groundingMetadata`/`searchEntryPoint`, and server-side search call counts. Cannot enforce provider citation display obligations or per-search budget accounting without parser extensions. |

---

## 2. Gate 1 Pilot Matrix Overview (4 Contrasting Providers)

To establish the full audit template **without over-generalizing one vendor to all `OPENAI_COMPATIBLE` endpoints**, Gate 1 audits Aria's **2 built-in presets** (`OPENAI`, `DEEPSEEK`) plus **2 sharply contrasting `OPENAI_COMPATIBLE` endpoints** (`OpenRouter` and `Google Gemini OpenAI-compat`):

| Pilot Entry | Preset / Custom | Base URL (`30363f3` or Official) | Works on Current Aria `/chat/completions`? | Native Search Protocol | Why This Entry Prevents Over-Generalization |
|---|---|---|---|---|---|
| **`openai`** | Built-in `OPENAI` | `https://api.openai.com/v1` | **Chat only** (`gpt-4.1-mini`); **NO** native search on default model via `/chat/completions` | **Responses API** `POST /v1/responses` + `tools:[{"type":"web_search"}]` (legacy Chat Completions `*-search-preview` deprecated) | Demonstrates that OpenAI's own built-in preset requires a **non-`/chat/completions` endpoint** (`/v1/responses`) for modern `web_search` on `gpt-4.1-mini` / `gpt-6-*`. |
| **`deepseek`** | Built-in `DEEPSEEK` | `https://api.deepseek.com/v1` (official docs list `https://api.deepseek.com`) | **Broken default model ID**: `deepseek-chat` retired `2026-07-24`; works on `/chat/completions` once switched to `deepseek-flash` | **Chat Completions / Responses / Messages** `tools:[{"type":"deepseek_web_search"}]` & `deepseek_read_url`, PLUS standalone `POST /v1/tools/search` & `/v1/tools/fetch` | Demonstrates a preset whose **default model ID drifted into hard failure**, yet whose modern API offers **both** zero-surcharge server-side search/fetch tools (since `2026-11-18`, token-only billing) **and** low-cost standalone search/fetch REST endpoints (`$0.75/1K`) under the same key. |
| **`openrouter`** | `OPENAI_COMPATIBLE` | `https://openrouter.ai/api/v1` | **Yes** for chat AND accidental search via deprecated `<model>:online` suffix (without citations); **No** for modern `openrouter:web_search` | **Server Tools** `tools:[{"type":"openrouter:web_search"}]` & `openrouter:web_fetch` (legacy `:online` / `plugins:[{"id":"web"}]` deprecated) | Demonstrates an aggregator where a single key unlocks multi-engine search (`auto`/`native`/`exa`/`firecrawl`/`parallel`/`perplexity`), **but** `:online` silently bills search on `ping` probes and current Aria drops `url_citation` annotations. |
| **`google_gemini_openai_compat`** | `OPENAI_COMPATIBLE` | `https://generativelanguage.googleapis.com/v1beta/openai` | **Yes** for plain chat (Bearer `GEMINI_API_KEY`); **No** for standard text `google_search` grounding or `url_context` | **Native Gemini API** (`generateContent` / `v1beta/interactions`) `tools:[{"google_search":{}}]` & `[{"url_context":{}}]` — NOT standard OpenAI Chat Completions `tools` | Demonstrates the exact inverse trap: **"Vendor has native search" != "Vendor's OpenAI-compatible endpoint supports native search + citations."** Also introduces Google's mandatory `searchEntryPoint` HTML/CSS display rule (poor fit for pure-Java Minecraft GUI). |

*(Phase 2 preview: `Perplexity` retired its legacy Sonar `/chat/completions` endpoint on `2026-09-27` in favor of `/v1/agent` + standalone `/search` — a fifth distinct failure mode to be fully audited in Phase 2 alongside Anthropic, xAI, Qwen/DashScope, Zhipu/GLM, Moonshot/Kimi, Volcengine/Doubao, Groq, and local Ollama/LM Studio.)*

---

## 3. Detailed Provider Audits (All 7 Mandatory Dimensions)

---

### 3.1 `openai` — Built-in Preset `OPENAI` (`https://api.openai.com/v1`)

#### (a) Parametric Knowledge vs. Native Search Tool vs. URL/Webpage Fetch
- **Model Parametric Knowledge** *(Documented)*: Static weights of `gpt-4.1-mini` (Aria default at `CloudProviderPreset.java:9`) or newer `gpt-6-luna` / `gpt-6.1-terra` / `gpt-6.2-sol` (`docs/openai_models.md`). Cannot see post-cutoff mod releases (e.g., Mekanism `10.7.19` for MC `1.21.1` / NeoForge `21.1.268`) or modpack-specific KubeJS overrides.
- **Native Search Tool** *(Documented)*:
  - **Recommended path (Responses API)**: `POST https://api.openai.com/v1/responses` with `tools: [{"type": "web_search"}]` (optional `filters: {"allowed_domains": [...]}` up to 100 domains, `external_web_access: true|false`, `search_context_size`, `user_location`). Supported on `gpt-4.1-mini` and newer models; model decides dynamically whether to invoke search `0..N` times.
  - **Legacy Chat Completions path (Deprecated)**: Specialized search models (`gpt-4o-search-preview`, `gpt-4o-mini-search-preview`) on `POST /v1/chat/completions` with `web_search_options: {"search_context_size": "low"|"medium"|"high"}`. Officially deprecated in favor of Responses API `web_search`. Standard `gpt-4.1-mini` does **not** run native web search via `/chat/completions`.
- **URL / Webpage Fetch** *(Documented / Partial `UNKNOWN`)*:
  - OpenAI does **not** expose a separate standalone URL-fetch REST endpoint (unlike DeepSeek `/v1/tools/fetch` or OpenRouter `openrouter:web_fetch`).
  - Within Responses API `web_search`, agentic/reasoning models can emit internal browsing actions (`search`, `open_page`, `find_in_page`), whereas legacy Chat Completions `*-search-preview` hides retrieval behind the scenes. **UNKNOWN**: exact per-model availability and billing of `open_page` sub-actions specifically on `gpt-4.1-mini` vs `gpt-6-*` without a live call.

#### (b) Exact API Protocol & Exact Gap vs. `OpenAiCompatibleCloudProvider.java` (`30363f3`)
1. **Endpoint mismatch**: Current Aria hardcodes `POST {baseUrl}/chat/completions` (`L1562`). Modern OpenAI `web_search` requires `POST {baseUrl}/responses` with `input` (not `messages`), `max_output_tokens` (not `max_tokens`), and `tools: [{"type": "web_search", ...}]`. *(Note: the legacy Python backend already documented `/v1/responses` in `docs/openai_models.md` §3.1, but the pure-Java mod at `30363f3` has **no** Responses API client.)*
2. **Legacy `max_tokens` incompatibility**: `buildTurnRequestPayload` (`L965`) and `buildConnectionProbePayload` (`L985`) hardcode `"max_tokens"`. Deprecated `gpt-4o-mini-search-preview` and newer OpenAI reasoning models reject unsupported legacy parameters (`max_tokens`, `temperature`, `top_p`), causing HTTP `400` (`CloudErrorCategory.INVALID_CONFIGURATION`).
3. **No domain-filtering / search parameter wiring**: Current `CloudProviderConfig` cannot pass `tools`, `filters.allowed_domains`, or `web_search_options`.
4. **Response & usage parser gap**: `parseCompletionResponse` (`L690–L741`) expects `choices[0].message.content` and `usage.prompt_tokens`/`completion_tokens`. Responses API returns `output[]` (`web_search_call` + `message` items with `content[].annotations`) and `usage.input_tokens`/`output_tokens`. Even on legacy Chat Completions `*-search-preview`, `choices[0].message.annotations` (`url_citation`) is silently dropped and `EvidenceRef.sourceUrl` is never populated.

#### (c) Result Source & Citations *(Documented)*
- **Source**: OpenAI's web index + live web retrieval (`external_web_access: true`; setting `false` restricts to cached/indexed results only). Supports `filters.allowed_domains` (up to 100 domains) in Responses API — useful for restricting searches to `minecraft.wiki`, `wiki.aidancbrady.com`, `modrinth.com`, etc.
- **Citations**: Structured `url_citation` annotations containing `url`, `title`, `start_index`, and `end_index`.
- **Display requirement**: OpenAI's official integration guidelines require applications displaying web-grounded outputs to render inline clickable source links clearly to end users (must be represented in Minecraft chat/dialogue UI as clickable URL/citation entries in `EvidenceRef.sourceUrl`).

#### (d) Per-Call Fee, Token Fee & Exact Billable Triggers *(Documented + `UNKNOWN`)*
- **Base Model Token Rates (Documented)**:
  - `gpt-4.1-mini`: `$0.40 / 1M` input, `$0.10 / 1M` cached input, `$1.60 / 1M` output.
  - `gpt-6-luna` (audited in `docs/openai_models.md`, `2026-12-15`): `$0.10 / 1M` input, `$0.01 / 1M` cached input, `$0.50 / 1M` output (short context `<= 272K`).
- **Web Search Tool Fees (Documented — Two Distinct Tiers; Do NOT Conflate)**:
  - **Standard GA `web_search` tool**: **`$10.00 / 1,000 calls`** (`$0.0100/call`) + search content tokens billed at the model's standard input token rate. For `gpt-4.1-mini` and `gpt-4o-mini`, OpenAI bills search content tokens as a fixed block of **`8,000` input tokens/call** (`8,000 × $0.40/1M = $0.0032/call` on `gpt-4.1-mini` -> **`$0.0132/call` total** before prompt/output tokens).
  - **Preview `web_search_preview` tool (non-reasoning models)**: **`$25.00 / 1,000 calls`** (`$0.0250/call`) with **search content tokens free** -> **`$0.0250/call` total** before prompt/output tokens. *(For reasoning models using `web_search_preview`, pricing is `$10.00 / 1,000 calls` + actual search content tokens at model input rate.)*
  - Confirm exact active line item on `https://openai.com/api/pricing` before enabling live paid billing.
- **Which Requests Incur Charges**:
  - **Connection test (`testConnectionAsync`)**: Sends `POST /chat/completions` `"ping"` -> **billable** token cost; if configured with an always-search model like `gpt-4o-mini-search-preview`, **also bills a web search call**!
  - **Non-search chat turn**: Token fees only (`$0` search fee) when `web_search` tool is omitted from request.
  - **Search-enabled turn**: Token fees + `$0.0132/call` (GA `web_search` on `gpt-4.1-mini`: `$0.0100` tool fee + `8K` fixed search tokens `$0.0032`) or `$0.0250/call` (`web_search_preview`, search tokens free) **per search tool invocation** (one HTTP request can trigger **multiple** search calls if the model loops internally -> unbudgeted cost amplification unless capped).
  - **Retries / timeouts / cancellations / HTTP errors**: Aria enforces `retryCount = 0` (no client duplicate retries). HTTP `400`/`401`/`429` rejections do not execute search. **UNKNOWN**: whether OpenAI bills already-executed server-side `web_search` calls when Aria cancels or hits its `28s` client timeout before receiving the HTTP response.
  - **Passive game events**: `0` calls (`$0.00`, enforced by Module 5 invariant).

#### (e) Extra Auth & Single-Key Goal
- **Extra auth required**: **No** (single `OPENAI_API_KEY` via `Authorization: Bearer <key>`).
- **Single-key compatible**: **Yes** (same key covers `/v1/chat/completions` and `/v1/responses` + `web_search`), **provided** Aria adds a Responses API adapter for OpenAI.

#### (f) Official Documentation URLs & Verification Date
- `https://platform.openai.com/docs/guides/tools-web-search` (verified `2026-12-16`)
- `https://openai.com/api/pricing` (verified `2026-12-16`)
- `https://platform.openai.com/docs/models` (verified `2026-12-16`)
- `https://platform.openai.com/docs/api-reference/responses` (verified `2026-12-16`)

#### (g) Explicit `UNKNOWN`s
- `UNKNOWN`: Account-level RPM/TPM rate limits and model entitlement (`gpt-4.1-mini` vs `gpt-6-luna`) for an arbitrary player's OpenAI org/tier.
- `UNKNOWN`: Exact billing behavior when Aria disconnects/cancels mid-flight after OpenAI has already executed one or more server-side `web_search` tool calls.
- `UNKNOWN`: Exact per-model availability of `open_page` / `find_in_page` actions and exact `web_search` vs `web_search_preview` fee assignment specifically for `gpt-4.1-mini` vs `gpt-6-luna` on a live account (zero live calls made).

---

### 3.2 `deepseek` — Built-in Preset `DEEPSEEK` (`https://api.deepseek.com/v1`)

#### (a) Parametric Knowledge vs. Native Search Tool vs. URL/Webpage Fetch
- **Model Parametric Knowledge** *(Documented)*: Static weights of **`deepseek-flash`** (`DeepSeek-V4.1-Flash-1214`, 1M context) and **`deepseek-v4-pro`** (1M context). **CRITICAL BASELINE DRIFT**: Legacy model IDs **`deepseek-chat`** and **`deepseek-reasoner`** were officially retired on **`2026-07-24`** and now return hard errors — meaning Aria's current `CloudProviderPreset.DEEPSEEK` default (`deepseek-chat` at `CloudProviderPreset.java:10`) fails out of the box without changing `modelId` to `deepseek-flash`!
- **Native Search Tool** *(Documented — TWO distinct modes!)*:
  1. **Server-side Conversation Tool (`deepseek_web_search`)**: Declared inside `tools: [{"type": "deepseek_web_search", "name": "deepseek_web_search"}]` on Chat Completions, Responses, or Anthropic-compatible Messages APIs (supported on `deepseek-flash`). With thinking disabled: single-pass web search + citations; with `thinking: {"type": "enabled"}`: multi-step "Deep Thinking Search" autonomously searching and opening pages.
  2. **Standalone Search REST API (`POST https://api.deepseek.com/v1/tools/search`)**: Direct JSON search endpoint (`query` 1–128 chars supporting `site:`, `-site:`, quotes; `count` 1–50 default 10; `localization`; `need_content`) returning ranked URLs, titles, snippets, `rerank_score`, and optional content. Ideal for Aria's **client-controlled allowlist-first** pipeline!
- **URL / Webpage Fetch** *(Documented — TWO distinct modes!)*:
  1. **Server-side URL Tool (`deepseek_read_url`)**: Declared in `tools: [{"type": "deepseek_read_url", "name": "deepseek_read_url"}]`; detects URLs in user prompts and reads page content into context.
  2. **Standalone Fetch REST API (`POST https://api.deepseek.com/v1/tools/fetch`)**: Takes `{"url": "..."}` and returns page title + content formatted as clean Markdown!

#### (b) Exact API Protocol & Exact Gap vs. `OpenAiCompatibleCloudProvider.java` (`30363f3`)
1. **Default model ID broken (`CloudProviderPreset.java:10`)**: Hardcodes `"deepseek-chat"`, which DeepSeek retired on `2026-07-24`. Even basic chat fails unless updated to `"deepseek-flash"` (or user edits model ID manually).
2. **Base URL nuance**: Official quick-start documents `https://api.deepseek.com` (while Aria uses `https://api.deepseek.com/v1`). `POST https://api.deepseek.com/v1/chat/completions` is OpenAI-compatible for chat, and standalone tools live at `https://api.deepseek.com/v1/tools/search` and `https://api.deepseek.com/v1/tools/fetch` (so `{baseUrl}/tools/search` naturally resolves to `/v1/tools/search` when `baseUrl = https://api.deepseek.com/v1`!).
3. **Missing `tools` & `thinking` payload fields**: `buildTurnRequestPayload` (`L962–L980`) sends only `{model, max_tokens, messages}`. It cannot declare `deepseek_web_search`, `deepseek_read_url`, or `thinking: {"type": "disabled"|"enabled"}`, nor call `/v1/tools/search` or `/v1/tools/fetch`.
4. **Citation & response parsing gap**: `OpenAiCompatibleCloudProvider.java` (`L690–L741`) reads only `choices[0].message.content` (stripping `<think>...</think>`) and ignores citation metadata objects; `usage.toolCalls` is hardcoded to `0` (`L829`). Furthermore, `MAX_RESPONSE_BYTES = 131_072` (`L101`) must be checked if calling standalone `/v1/tools/fetch` on long wiki pages (which could exceed 128 KiB of Markdown unless truncated or capped).
5. **DeepSeek cache-hit metric already partially compatible (Observed `30363f3`)**: `parseUsageStats` (`L849`) ALREADY reads DeepSeek's `prompt_cache_hit_tokens` fallback in addition to `prompt_tokens_details.cached_tokens`!

#### (c) Result Source & Citations *(Documented + `UNKNOWN`)*
- **Source**: DeepSeek's in-house web search engine and page crawler/Markdown extractor. Standalone `/v1/tools/search` explicitly supports `site:` and `-site:` query operators (enabling domain allowlisting like `site:minecraft.wiki` or `site:wiki.aidancbrady.com`).
- **Citations**: Official docs state `deepseek_web_search` returns responses with citations and standalone `/v1/tools/search` returns structured URLs, titles, snippets, and `rerank_score`.
- **`UNKNOWN`**: Exact JSON field path/schema for citations returned by `deepseek_web_search` specifically under the OpenAI-compatible `/v1/chat/completions` wire format (vs Anthropic Messages / Responses format) was not fully verified in raw JSON snippets without a live call.

#### (d) Per-Call Fee, Token Fee & Exact Billable Triggers *(Documented + `UNKNOWN`)*
- **Model Token Rates (Documented, per 1M tokens — Peak vs. Off-Peak)**:
  - Peak hours: Mon–Fri `01:00–04:00 UTC` and `06:00–10:00 UTC` (excluding Chinese public holidays); Off-Peak = all other times (**50% off**).
  - **`deepseek-flash`**:
    - Input (Cache Hit): `$0.003` Off-Peak / `$0.006` Peak
    - Input (Cache Miss): `$0.15` Off-Peak / `$0.30` Peak
    - Output: `$0.60` Off-Peak / `$1.20` Peak
  - **`deepseek-v4-pro`**:
    - Input (Cache Hit): `$0.022` Off-Peak / `$0.044` Peak
    - Input (Cache Miss): `$0.66` Off-Peak / `$1.32` Peak
    - Output: `$1.98` Off-Peak / `$3.96` Peak
- **Web Search & Fetch Fees (Documented — Policy Change `2026-11-18 12:00 UTC+8`)**:
  - **Server-side conversation tools (`deepseek_web_search` / `deepseek_read_url`)**: **`$0.00` separate per-request tool surcharge** since `2026-11-18`; retrieved search/page text is appended into model context and billed **strictly as standard model input tokens**! *(Huge cost advantage, though large fetched pages still inflate input tokens!)*
  - **Standalone `/v1/tools/search` (text) & `/v1/tools/fetch`**: **`$0.75 / 1,000 successful requests`** (`$0.00075/req`) each. Failed requests, timeouts, or zero-result searches are documented as **unbilled (`$0`)**!
- **Which Requests Incur Charges**:
  - **Connection test (`testConnectionAsync`)**: With updated `modelId=deepseek-flash`, bills minimal token cost only (`$0` search fee since no tools are declared). With legacy `deepseek-chat`, fails with error (`$0` expected, `UNKNOWN` whether rejected pre-billing).
  - **Non-search chat turn**: Token cost only (`$0` search fee).
  - **Search-enabled turn**:
    - Via server-side `deepseek_web_search`: `$0` tool surcharge + extra input tokens from retrieved search context (with thinking enabled, multiple autonomous page reads can significantly grow input/reasoning tokens!).
    - Via standalone `/v1/tools/search` + `/v1/tools/fetch`: `$0.00075` per successful search + `$0.00075` per successful fetch + normal model tokens for Aria's bounded sanitized excerpt.
  - **Retries / timeouts / errors**: Aria enforces `retryCount = 0`. Standalone Search/Fetch docs state failed/timeout/empty calls are free; server-side mid-flight client disconnect billing on partial token generation is `UNKNOWN`.
  - **Passive game events**: `0` calls (`$0.00`).

#### (e) Extra Auth & Single-Key Goal
- **Extra auth required**: **No** (single DeepSeek API key via `Authorization: Bearer <key>` covers Chat Completions, `deepseek_web_search`, `deepseek_read_url`, `/v1/tools/search`, and `/v1/tools/fetch`).
- **Single-key compatible**: **Yes** — and uniquely offers **client-orchestrated search & fetch** (`/v1/tools/search` + `/v1/tools/fetch`) under the SAME single model key (though **ONLY** for DeepSeek users, never for generic `OPENAI_COMPATIBLE` endpoints!).

#### (f) Official Documentation URLs & Verification Date
- `https://api-docs.deepseek.com/guides/web_tools` (verified `2026-12-16`)
- `https://api-docs.deepseek.com/guides/search` (verified `2026-12-16`)
- `https://api-docs.deepseek.com/quick_start/pricing` (verified `2026-12-16`)
- `https://api-docs.deepseek.com/news` (verified `2026-12-16`)

#### (g) Explicit `UNKNOWN`s
- `UNKNOWN`: Exact OpenAI-compatible `/chat/completions` JSON response field names for citations returned by server-side `deepseek_web_search` (and whether `deepseek_web_search` works identically on `deepseek-v4-pro` vs `deepseek-flash`).
- `UNKNOWN`: Exact `https://api.deepseek.com/v1` vs `https://api.deepseek.com` routing parity for all new 2026 web tool payloads.
- `UNKNOWN`: Exact rate limits (RPM/TPM/QPS) on `/v1/tools/search` and `/v1/tools/fetch` per account tier, and exact token billing on mid-stream client cancellation.

---

### 3.3 `openrouter` — Contrasting `OPENAI_COMPATIBLE` Endpoint #1 (`https://openrouter.ai/api/v1`)

#### (a) Parametric Knowledge vs. Native Search Tool vs. URL/Webpage Fetch
- **Model Parametric Knowledge** *(Documented)*: Pass-through to hundreds of upstream models (`openai/*`, `anthropic/*`, `google/*`, `deepseek/*`, free `:free` variants, etc.) on `POST https://openrouter.ai/api/v1/chat/completions`.
- **Native Search Tool** *(Documented — TWO mechanisms: Modern Server Tool vs. Deprecated Shortcut/Plugin)*:
  1. **Current Standard — Server Tool (`openrouter:web_search`)**: Pass `tools: [{"type": "openrouter:web_search", ...}]` (documented on OpenRouter's Server Tools / Responses & Chat Completions workflows). Model autonomously decides when and how many times (`0..N`) to search. Configurable `engine` (`auto` [native for OpenAI/Anthropic/Perplexity/xAI, else Exa], `native`, `exa`, `firecrawl`, `parallel`, `perplexity`), `mode` (`instant`, `fast`, `auto`, `deep-lite`, `deep`, `deep-reasoning`), `max_results`, and `allowed_domains` / `excluded_domains`. OpenRouter also auto-hoists OpenAI native search tool definitions to `openrouter:web_search`.
  2. **Deprecated Shortcut / Plugin (`:online` / `plugins: [{"id": "web"}]`)**: Appending `:online` to ANY model slug (e.g., `openai/gpt-5.2:online`, `deepseek/deepseek-flash:online`, or even `:free:online`) or sending `plugins: [{"id": "web"}]` forces a single pre-inference search upfront on **every** request. Officially deprecated in favor of `openrouter:web_search`, though still documented as a legacy shortcut.
- **URL / Webpage Fetch** *(Documented)*:
  - Distinct server tool: `tools: [{"type": "openrouter:web_fetch"}]` extracts readable text from URLs or PDFs. Supports selectable engines: `auto` (native fetch when available, else Exa), `openrouter` (**free**, direct fetch up to 50 pages/req), `exa`, `parallel`, and `firecrawl` (blocked under Zero Data Retention / ZDR guardrails).

#### (b) Exact API Protocol & Exact Gap vs. `OpenAiCompatibleCloudProvider.java` (`30363f3`)
1. **Plain chat works out-of-the-box**: `POST https://openrouter.ai/api/v1/chat/completions` + `Authorization: Bearer <OR_KEY>` + `{model, max_tokens, messages}` matches `OpenAiCompatibleCloudProvider.java` directly. Optional attribution headers (`HTTP-Referer`, `X-Title`) are not sent by Aria (not required for API execution).
2. **Accidental zero-code `:online` hazard**: Because Aria sends `config.modelId()` verbatim (`L964`), a user typing `openai/gpt-4.1-mini:online` into `OPENAI_COMPATIBLE` TODAY will silently activate OpenRouter's legacy web plugin on **every single call** — including `testConnectionAsync` `"ping"` probes and turns where local J3 evidence was already sufficient! Worse, Aria will **silently discard** all returned `url_citation` annotations!
3. **Modern Server Tools unsupported at `30363f3`**: Current `OpenAiCompatibleCloudProvider` never sends `tools: [{"type": "openrouter:web_search"}]` or `openrouter:web_fetch`, nor `plugins: [{"id": "web"}]`, nor `allowed_domains`.
4. **Annotation & cost accounting gap**: `parseCompletionResponse` (`L690–L741`) ignores `annotations` (`type: "url_citation"`, containing `url`, `title`, `content`), cannot populate `EvidenceRef.sourceUrl`, and `parseUsageStats` (`L827–L872`) does not capture OpenRouter's search/fetch surcharge or per-generation credit cost.

#### (c) Result Source & Citations *(Documented)*
- **Source**: Multi-engine routing via `engine` parameter — upstream native search (OpenAI/Anthropic/Perplexity/xAI), Exa (keyword + embeddings highlights, ~2,000–4,000 chars/result with `[...]` segment markers), Parallel, Perplexity Search, or Firecrawl. Supports `allowed_domains` / `excluded_domains` filtering.
- **Citations**: Standardized `url_citation` annotation objects (`{"type": "url_citation", "url_citation": {"url": "...", "title": "...", "content": "..."}}`).

#### (d) Per-Call Fee, Token Fee & Exact Billable Triggers *(Documented + `UNKNOWN`)*
- **Model Token Rates (Documented)**: Pass-through of upstream provider token prices (`0%` per-token markup) + upfront platform credit purchase fee (`~5.5%` on Standard tier). Free models (`:free`) exist (capped, e.g., ~50 req/day), **but enabling web search STILL charges OpenRouter credits even on `:free` models!**
- **Web Search Fees (Documented — Engine-Dependent)**:
  - **Exa (`openrouter:web_search` server tool)**: `$0.007 / request` (`instant`/`fast`/`auto`), `$0.012–$0.015 / request` (`deep-lite`/`deep`/`deep-reasoning`), plus `~$0.001 / extra result` beyond initial threshold (10 results). *(Legacy web plugin / `:online` Exa pricing was historically `$4 / 1,000 results`, i.e., `$0.02 / request` at default 5 results.)*
  - **Firecrawl**: `$0.005 / search` + `$0.0125 / result`.
  - **Native engine (`engine: "native"`)**: Passthrough of underlying provider's search fee (e.g., OpenAI/Anthropic/Perplexity rates).
- **Web Fetch Fees (`openrouter:web_fetch`, Documented)**:
  - `openrouter` direct engine: **`$0.00` (free**, up to 50 pages/req; retrieved text still incurs model input tokens).
  - `exa` / `parallel`: `$0.001 / page` + model input tokens.
  - `firecrawl`: `$0.0025 / page` + model input tokens.
  - `auto` with Anthropic native fetch: provider token rates.
- **Which Requests Incur Charges**:
  - **Connection test (`testConnectionAsync`)**: Token fee for `"ping"` — AND **incurs a search fee if `:online` is in `modelId`!** (With `openrouter:web_search`, omitting `tools` on `testConnectionAsync` keeps probe search cost at `$0`.)
  - **Non-search chat turn**: Upstream token cost only (when `:online`/`plugins`/`tools` omitted).
  - **Search-enabled turn**: Upstream tokens (including injected search highlights) + search engine fee per search call (`0..N` calls for `openrouter:web_search`, always `1` call for `:online`/`plugins`) + fetch fee if `openrouter:web_fetch` invoked.
  - **Retries / timeouts / errors**: Aria `retryCount = 0`. Mid-flight client disconnect billing after OpenRouter already dispatched an Exa/native search is `UNKNOWN`.
  - **Passive game events**: `0` calls (`$0.00`).

#### (e) Extra Auth & Single-Key Goal
- **Extra auth required**: **No** (single OpenRouter API key via `Authorization: Bearer <key>` covers all upstream models + Exa/Firecrawl/Parallel/native search & fetch).
- **Single-key compatible**: **Yes** — strongest single-key aggregator option, **but** only for users who choose OpenRouter; cannot be assumed for arbitrary `OPENAI_COMPATIBLE` endpoints.

#### (f) Official Documentation URLs & Verification Date
- `https://openrouter.ai/docs/features/web-search` (verified `2026-12-16`)
- `https://openrouter.ai/docs/guides/features/server-tools` (verified `2026-12-16`)
- `https://openrouter.ai/docs/guides/features/plugins/web-search` (verified `2026-12-16`)

#### (g) Explicit `UNKNOWN`s
- `UNKNOWN`: Whether deprecated `:online` and `plugins: [{"id": "web"}]` have a fixed sunset date or remain permanently supported on `/api/v1/chat/completions`.
- `UNKNOWN`: Exact parity of `openrouter:web_search` and `openrouter:web_fetch` tool-call execution and `url_citation` response schemas on `/api/v1/chat/completions` vs OpenRouter's Responses endpoint across every upstream model family without live testing.
- `UNKNOWN`: Exact credit refund/billing policy on upstream timeouts or client-aborted requests after an Exa/Firecrawl search completes.
- `UNKNOWN`: Exact ZDR (Zero Data Retention) / privacy data-flow terms when OpenRouter routes queries through third-party search engines (`exa`, `parallel`, `perplexity`).

---

### 3.4 `google_gemini_openai_compat` — Contrasting `OPENAI_COMPATIBLE` Endpoint #2 (`https://generativelanguage.googleapis.com/v1beta/openai`)

#### (a) Parametric Knowledge vs. Native Search Tool vs. URL/Webpage Fetch
- **Model Parametric Knowledge** *(Documented)*: Static weights of Gemini models (`gemini-2.5-flash`, Gemini 3+, `gemini-4-hydrogen`, etc.) accessible through `POST https://generativelanguage.googleapis.com/v1beta/openai/chat/completions`.
- **Native Search Grounding (`google_search`)** *(Documented — CRITICAL COMPATIBILITY SPLIT!)*:
  - **Native Gemini API (`generateContent` / `v1beta/interactions`)**: First-class `tools: [{"google_search": {}}]` grounds answers via Google Search and returns rich `groundingMetadata` (`webSearchQueries`, `groundingChunks`, `groundingSupports`, `searchEntryPoint`).
  - **OpenAI-Compatible Endpoint (`v1beta/openai/chat/completions`)**: Passing `google_search` inside standard OpenAI `tools` fails schema validation (OpenAI tool schema only expects standard function definitions). Google's OpenAI compatibility docs list `extra_body.tools = [{"google_search": {}}]` for specific image models (e.g., `gemini-3-pro-image-preview`) and explicitly advise switching to the **native Gemini API** (`google-genai` / native REST `v1beta/...:generateContent`) for full text Grounding with Google Search and `groundingMetadata` / `searchEntryPoint` handling.
- **URL / Webpage Fetch (`url_context`)** *(Documented)*:
  - Separate first-class tool (`tools: [{"url_context": {}}]` / `[{"type": "url_context"}]` in native Gemini `generateContent` and `v1beta/interactions` REST API) that fetches explicit public URLs supplied in the prompt and injects extracted page content into context. Can be used alone or combined with `google_search`. **Not** available via standard OpenAI Chat Completions `tools`.

#### (b) Exact API Protocol & Exact Gap vs. `OpenAiCompatibleCloudProvider.java` (`30363f3`)
1. **Plain chat works cleanly (Single-Key Bearer)**: `baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai"` + `POST {baseUrl}/chat/completions` + `Authorization: Bearer <GEMINI_API_KEY>` works directly with `OpenAiCompatibleCloudProvider.java` for ungrounded parametric chat. *(Contrast: Vertex AI's OpenAI-compat endpoint requires Google Cloud IAM/OAuth tokens, NOT a simple API key.)*
2. **Native Search & URL Context blocked on standard OpenAI-compat wire format**: Current Aria sends only `{model, max_tokens, messages}`. Even if Aria added standard OpenAI `web_search` tool syntax, Gemini's `v1beta/openai/chat/completions` endpoint rejects non-function OpenAI tools. Supporting Gemini native `google_search` + `url_context` + `groundingMetadata` reliably requires a **separate native Gemini REST adapter** (`POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent` or `/v1beta/interactions` with `x-goog-api-key` header, `contents`/`parts` schema, and `candidates[0].groundingMetadata` parser).
3. **Citation & Google ToS Display Gap**: Even if `groundingMetadata` were retrieved via a native adapter, Google's Grounding with Google Search terms require rendering `searchEntryPoint.renderedContent` (an HTML/CSS Search Suggestions widget). Minecraft's pure-Java GUI (`AriaDialogueScreen`) has **no HTML/CSS browser renderer**, creating a serious compliance/UX blocker for native Google Search grounding inside the mod!

#### (c) Result Source & Citations *(Documented)*
- **Source**: Google Search index (`google_search`) and direct public URL retrieval (`url_context`).
- **Citations (Native API)**: `candidates[0].groundingMetadata` containing `webSearchQueries[]`, `groundingChunks[].web.{uri,title}` (note: Gemini grounding URIs are often Google redirect URLs), `groundingSupports[]` (`startIndex`/`endIndex` span mappings), and `searchEntryPoint.renderedContent` (HTML/CSS widget).
- **Citations (OpenAI-compat endpoint)**: Standard OpenAI `choices[0].message.annotations` with full `groundingMetadata`/`searchEntryPoint` is **NOT** documented as supported for text chat completions (`UNKNOWN` whether partial passthrough occurs on any newer model revision).

#### (d) Per-Call Fee, Token Fee & Exact Billable Triggers *(Documented + `UNKNOWN`)*
- **Model Token Rates (Documented structure)**: Pay-per-1M input/output tokens (thinking tokens billed as output; context caching & 50% Batch discounts available; exact per-model $/1M varies by chosen Gemini model on `ai.google.dev/gemini-api/docs/pricing`).
- **Grounding with Google Search Fees (Documented — Native API)**:
  - **Gemini 3 and newer**: Shared free allowance of **`5,000` free grounding queries/month**; overage **`$14.00 / 1,000 search queries`** (`$0.014/query`), billed **per search query executed by the model** (a single prompt executing 2 internal queries bills 2 queries!). Default paid-tier safety cap: `1,500 RPD` (adjustable).
  - **Older Gemini 2.5 / 2.0 models**: **`$35.00 / 1,000 grounded prompts`** after daily free tier (e.g., `1,500 RPD`).
- **URL Context (`url_context`) Fees (Documented — Native API)**:
  - **`$0.00` tool surcharge** (free tool invocation); retrieved page text is billed strictly as **standard model input tokens**.
- **Which Requests Incur Charges**:
  - **Connection test (`testConnectionAsync`)**: Minimal token cost (or covered under Google AI Studio free tier if eligible); `$0` search fee (no grounding enabled).
  - **Non-search chat turn**: Model tokens only (`$0` search fee).
  - **Search-enabled turn (Native API only)**: Model tokens + `$0` (within monthly 5,000 free quota) or `$0.014/query` (Gemini 3+) / `$0.035/prompt` (Gemini 2.5) once quota exhausted; **multi-query turns multiply per-query billing on Gemini 3+**.
  - **URL-context-only turn (Native API only)**: Model tokens only (including fetched page tokens; `$0` tool fee).
  - **Retries / timeouts / errors**: Aria `retryCount = 0`. Requests where model does NOT return grounded search URLs are documented as not billed for grounding; mid-flight disconnect billing is `UNKNOWN`.
  - **Passive game events**: `0` calls (`$0.00`).

#### (e) Extra Auth & Single-Key Goal
- **Extra auth required**: **No** for Google AI Studio (`GEMINI_API_KEY` works as `Authorization: Bearer <key>` on `v1beta/openai` and `x-goog-api-key` on native `v1beta`). (**Yes** if using Vertex AI, which requires Google Cloud project + OAuth/IAM.)
- **Single-key compatible**: **Partial** — single key works for ungrounded OpenAI-compatible chat; native `google_search`/`url_context` uses the same single key **only if** Aria implements a dedicated native Gemini REST adapter (AND resolves Google's `searchEntryPoint` display ToS inside Minecraft).

#### (f) Official Documentation URLs & Verification Date
- `https://ai.google.dev/gemini-api/docs/openai` (verified `2026-12-16`)
- `https://ai.google.dev/gemini-api/docs/google-search` (verified `2026-12-16`)
- `https://ai.google.dev/gemini-api/docs/url-context` (verified `2026-12-16`)
- `https://ai.google.dev/gemini-api/docs/pricing` (verified `2026-12-16`)

#### (g) Explicit `UNKNOWN`s
- `UNKNOWN`: Whether Google's `v1beta/openai/chat/completions` endpoint returns any partial `groundingMetadata` or silently strips/rejects `extra_body.tools = [{"google_search": {}}]` on non-image text models in current production (official docs only show `extra_body.tools` grounding on image models and recommend native SDK for text).
- `UNKNOWN`: Whether a pure-Java Minecraft in-game text UI (unable to render HTML/CSS `searchEntryPoint.renderedContent`) can legally satisfy Google's Grounding with Google Search display policy.
- `UNKNOWN`: Exact account-level free-tier eligibility (varies by region/billing link), RPD/RPM caps, and mid-flight cancellation billing behavior.

---

## 4. Concrete Walkthrough on Frozen `S-PILOT` (`mekanism:metallurgic_infuser`)

Using `scratch/pilot_sample_case.json` (`S-PILOT-MEK-INFUSER`: MC `1.21.1`, NeoForge `21.1.268`, Mekanism `10.7.19`, local KubeJS recipe override `VERIFIED_CURRENT`, FE/infusion/side-IO mechanics `UNSUPPORTED`):

1. **What happens TODAY at `30363f3` (Zero J5 changes)**:
   - **`OPENAI` (`gpt-4.1-mini`)**: Sends `/chat/completions` with J3 `unsupported_mechanics_notes`. Zero web search occurs. Model either reports unsupported boundary honestly (per `SYSTEM_PROMPT` Rule 5) or hallucinates from parametric memory.
   - **`DEEPSEEK` (default `deepseek-chat`)**: **Hard HTTP error** because `deepseek-chat` was retired `2026-07-24`. Even after user changes model to `deepseek-flash`, zero web search occurs because Aria sends no `tools`.
   - **`OpenRouter` (`OPENAI_COMPATIBLE`)**: Plain model slug -> zero web search. If user manually appends `:online` -> forces an **uncontrolled** Exa/native search using the raw user message (which in `S-PILOT` contains `save-alpha-99`, `(120, 64, -340)`, `sk-test-SECRET123456`, and `隐藏终局` — **severe privacy/secret leak risk** because Aria's current `buildUserContextJson` sends the full `player_message` straight to the LLM/search plugin!), charges search fee on every turn including `ping`, and drops `url_citation` annotations!
   - **`Google Gemini OpenAI-compat`**: Plain chat succeeds, zero web search; cannot invoke `google_search` or `url_context` over standard `/chat/completions`.
2. **Core Architectural Conclusion from Gate 1 Pilot**:
   - **Never generalize provider-native search across `OPENAI_COMPATIBLE`**: Every single one of the 4 pilot endpoints has a *different* native search protocol (`/v1/responses` vs `deepseek_web_search`+`/v1/tools/search` vs `openrouter:web_search` vs native Gemini `generateContent`), different citation schema, different ToS display constraints (e.g., Gemini `searchEntryPoint` HTML widget), and different cost-amplification hazards (agentic multi-search loops, `:online` billing on `ping`).
   - **Privacy coupling hazard of provider-native search**: When a model runs **server-side native search** (`web_search`, `deepseek_web_search`, `openrouter:web_search`, `google_search`), the **model itself generates outbound search queries from the full prompt context** — meaning unless Aria completely strips private/hidden data before the search-enabled model call (or decouples search into a **client-side allowlist query builder + public Minecraft wiki/Modrinth direct fetcher** as Route B!), Aria cannot deterministically guarantee that `S-PILOT`'s forbidden tokens (`save-alpha-99`, `LinPrivate`, coords, hidden quest hints) never enter a third-party search engine query!

---

## 5. Open Questions & Cross-Stream Flags for Gate 1 Cross-Check

1. **For `@coordinator` (Baseline Drift & Route Framing)**:
   - **Urgent repo finding**: `CloudProviderPreset.DEEPSEEK` defaults to `deepseek-chat`, which DeepSeek retired on `2026-07-24` (hard rejection; replaced by `deepseek-flash`). Should `j5-task-card.md` (or a small prerequisite note) flag updating the `DEEPSEEK` preset default model ID?
   - **Route comparison implication**: Even among the 4 pilot endpoints, provider-native search requires **4 incompatible adapters** and fails the "works uniformly for any `OPENAI_COMPATIBLE` endpoint" goal, whereas a **client-side pure-Java public-source fetcher (Route B: Modrinth + Official Minecraft Wiki + official mod docs)** works identically across **all** presets and **all** `OPENAI_COMPATIBLE` endpoints with **1 model key + $0 search-API surcharge** and deterministic privacy sanitization. Should Phase 2 still evaluate optional provider-native adapters (Route A) and optional third-party search APIs (Route C: Tavily/Brave/Serper/Exa/DeepSeek `/v1/tools/search`/Perplexity `/search`) in full detail for an apples-to-apples 3-route comparison?
2. **For `@privacy`**:
   - Note the **provider-native server-side search leakage vector**: With `:online` or server-side `web_search`, the search query is constructed by the remote model/gateway from the prompt rather than by Aria's local Java allowlist builder, AND OpenRouter/OpenAI/DeepSeek may transmit queries to downstream search sub-processors (e.g., Exa/Firecrawl). Also flag Aria's `testConnectionAsync` `"ping"` trap if `:online` or `*-search-preview` is entered in `modelId`.
3. **For `@sources`**:
   - Notice `OpenAI` (`filters.allowed_domains`), `DeepSeek` (`/v1/tools/search` `site:` operator), and `OpenRouter` (`allowed_domains`) all support domain allowlisting, while `Google Gemini` `searchEntryPoint` requires rendering an HTML/CSS widget (incompatible with pure-Java Minecraft GUI). Direct client-side fetching of Modrinth/MediaWiki avoids both per-call search fees and vendor widget ToS constraints.
4. **For `@qa`**:
   - Confirm whether offline PoC billing simulation should track `connection_test_search_calls` separately or explicitly test that `testConnectionAsync` never attaches search tools/suffixes, and separate `model_calls` vs `search_calls` vs `page_fetches` matching `FROZEN_BASELINE.md` §3.2.
