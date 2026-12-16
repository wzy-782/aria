# F-Search Phase 2 — Complete Provider, Protocol & Pricing Audit (`providers`)

- **Author**: `providers` (Provider & Protocol Researcher)
- **Batch**: Aria F-Search (`J5 Web Search Feasibility`) — Phase 2 Full Deliverables
- **Verification Date**: `2026-12-16`
- **Aria Repository Baseline**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (read-only snapshot at `scratch/repo/`)
- **Frozen Constraints & Rulings Applied**: `scratch/FROZEN_BASELINE.md` (§1–§4, including Gate 1 Rulings **Q5** & **Q6**, and fixes **M-01**, **M-07**, **m-05**)
- **Companion Machine-Readable Matrix**: [`provider-rows.csv`](./provider-rows.csv) (**19 rows** × exact **17 columns**, UTF-8, closed-enum `pricing_status: DOCUMENTED | PARTIAL_UNKNOWN | UNKNOWN`)
- **Live Paid API Calls Executed**: **0** (strictly read-only official vendor documentation verification + static analysis of Aria Java source code; zero real API keys used)

---

## 1. Executive Summary & Core Non-Generalization Proof

### 1.1 Why One Provider's Web Search Capability CANNOT Be Generalized to `OPENAI_COMPATIBLE`
A core engineering risk in J5 is assuming that because Aria already talks to `POST {baseUrl}/chat/completions`, enabling web search is a simple toggle shared across presets and `OPENAI_COMPATIBLE` endpoints. Auditing **13 model endpoints** (Aria's 2 built-in presets + 11 representative `OPENAI_COMPATIBLE` / major endpoints) plus **6 Route C standalone search APIs** proves the opposite:

1. **Seven Incompatible Native-Search Protocols Across 13 Model Endpoints**:
   - **Responses API (`POST /v1/responses`)**: OpenAI (`web_search` on `gpt-4.1-mini`/`gpt-6-*`), xAI Grok (`web_search`/`x_search`), Volcengine Ark (`/api/v3/responses` `web_search`), and Perplexity Agent API (`/v1/agent` / `/v1/responses`).
   - **Proprietary Chat Completions `tools[]` Extensions**: DeepSeek (`deepseek_web_search` / `deepseek_read_url`), Zhipu GLM (`tools:[{"type":"web_search",...}]`, mutually exclusive with `function` tools!), Moonshot Kimi (`builtin_function` `$web_search` requiring a **2+ HTTP round-trip `tool_calls` loop**!), and OpenRouter (`openrouter:web_search` / `openrouter:web_fetch` server tools + deprecated `:online`/`plugins`).
   - **Non-Standard Top-Level Extension Fields**: Alibaba Qwen/DashScope (`enable_search: true` + `search_options`).
   - **Native Non-OpenAI APIs Required**: Google Gemini (`generateContent` / `v1beta/interactions` for text `google_search` + `url_context` + `groundingMetadata` + mandatory HTML `searchEntryPoint` widget) and Anthropic Claude (`POST /v1/messages` for production `web_search` & `web_fetch`; OpenAI-compat layer is evaluation-only).
   - **No Active Native Search at All**: Groq (shut down Compound/Compound Mini on `2026-09-21`) and Local OpenAI-compatible servers (`Ollama`, `LM Studio`, `vLLM` — `$0` local `/v1/chat/completions` has zero built-in search; Ollama's `web_search` is a separate cloud-keyed service).
2. **Three High-Impact 2026 Platform Breakages Discovered (Verified `2026-12-16`)**:
   - **P0 Repo Baseline Drift (`DEEPSEEK` preset)**: DeepSeek officially retired `deepseek-chat` and `deepseek-reasoner` on **`2026-07-24`** (hard rejection -> migrated to `deepseek-flash` / `deepseek-v4-pro`). Aria's current `CloudProviderPreset.DEEPSEEK` (`CloudProviderPreset.java:10`) STILL defaults to `deepseek-chat`!
   - **Perplexity Retirement**: Perplexity officially retired legacy Sonar `POST /chat/completions` on **`2026-09-27`** in favor of `/v1/agent` (Open Responses) + standalone `/search`.
   - **Groq Retirement**: Groq officially shut down `Compound` and `Compound Mini` (built-in web search + `visit_website`) on **`2026-09-21`**.
3. **Privacy & Cost-Control Asymmetry (Route A vs. Route B vs. Route C)**:
   - Under **Route A (Provider-Native Search)**, the remote model/gateway constructs search queries from `buildUserContextJson`'s raw `player_message` (leaking `S-PILOT` private tokens like `save-alpha-99`, coords, or hidden-quest hints unless Aria strips them pre-prompt AND trusts third-party sub-processors like Exa/Firecrawl), multi-step agentic search loops amplify per-call fees (`0..N` searches per turn), and always-search slugs (`:online`, `*-search-preview`, Ark search Bots) trigger search billing even on `testConnectionAsync` `"ping"`!
   - Under **Route B (Client-Side Pure-Java Public Sources: Modrinth + Official Wikis + Author Docs)**, Aria's local Java allowlist query builder runs **before** any network call, works **identically across ALL 13 model endpoints** (including OpenAI, DeepSeek, Groq, Gemini OpenAI-compat, and `$0` local Ollama/LM Studio/vLLM!) with **ONE model API key**, **`$0.00` search-API surcharge**, deterministic privacy/SSRF enforcement, and bounded excerpt token cost (`<= 1,600` chars).
   - Under **Route C (Standalone Third-Party Search APIs: Tavily / Brave / Exa / Serper)**, Aria retains client-side query sanitization, **but** every third-party search API requires a **second API key + second billing account**, violating Aria's core "1 model key -> immediate consultation" goal (only DeepSeek `/v1/tools/search` reuses a single key, and solely for DeepSeek-preset users).

---

## 2. Exact Repo Baseline & Gap Analysis (`wzy-782/aria` @ `30363f3`)

All observations below are **Observed (Repo `30363f3`)** directly from `/home/wangziyi_google_com/F-Search/scratch/repo/`:

| File & Lines (`30363f3`) | Exact Current Implementation | Exact Gap for J5 Web Search |
|---|---|---|
| `CloudProviderPreset.java:8-11` | `OPENAI("https://api.openai.com/v1", "gpt-4.1-mini")`, `DEEPSEEK("https://api.deepseek.com/v1", "deepseek-chat")`, `OPENAI_COMPATIBLE("", "")`. | **P0 Drift**: `deepseek-chat` retired `2026-07-24` (fails live calls; must become `deepseek-flash`). `gpt-4.1-mini` cannot run web search on `/chat/completions`. |
| `CloudProviderConfig.java:13-93, 143-270` | 5 non-secret persisted fields (`providerPreset`, `baseUrl`, `modelId`, `timeoutMs` [default `28_000`], `maxOutputTokens` [default `512`]). Allows `https://` remotely and `http://` strictly on syntactically validated loopback literals (`localhost`, `127.0.0.0/8`, `::1`). | No fields for web search toggle, search budget caps, API wire style (`/chat/completions` vs `/responses`), or optional Route C search configuration. Loopback `http://` works cleanly for Ollama/LM Studio/vLLM. |
| `SessionCredentialStore.java:29-102` | Single `SESSION_ONLY` in-memory key bound to `endpointBindingKey()` (`scheme://host:port/path`); wiped on endpoint change. `OpenAiCompatibleCloudProvider.java:248` rejects blank keys. | Single key cleanly covers same-origin native search endpoints (e.g., OpenAI `/v1/responses`, DeepSeek `/v1/tools/search`). Cannot—and MUST NOT—be forwarded to third-party wiki or Route C search hosts. Loopback Ollama/LM Studio users currently must type a non-blank placeholder key (`"ollama"`). |
| `OpenAiCompatibleCloudProvider.java:100-104, 175-180, 403-409, 1561-1563` | Hardcodes `POST {baseUrl}/chat/completions`, `Authorization: Bearer <key>`, `Redirect.NEVER`, `connectTimeout=10s`, `MAX_REQUEST_BYTES=65_536`, `MAX_RESPONSE_BYTES=131_072`, `retryCount=0`. | Cannot target `/v1/responses`, `/v1/messages`, `/v1/agent`, `/v1/tools/search`, `/v1/tools/fetch`, or Gemini `generateContent`. `131_072` B response cap is lower than J5's frozen `MAX_EXTERNAL_RESPONSE_BYTES=262_144` for external wiki/fetch pages. |
| `OpenAiCompatibleCloudProvider.java:962-1000` | `buildTurnRequestPayload` sends strictly `{model, max_tokens, messages:[system,user]}`. `buildConnectionProbePayload` sends a real billable `"ping"` (`max_tokens: 16`). | Sends no `tools`, `web_search_options`, `plugins`, `extra_body`, `enable_search`, `thinking`, or `max_completion_tokens`. **Billing/Leak Trap**: `:online`, `*-search-preview`, or Ark search Bot IDs trigger billable search on `"ping"` unless blocked by Gate 1 Ruling Q6's `testConnectionAsync` guard! |
| `OpenAiCompatibleCloudProvider.java:690-872, 905-960` & `AriaProtocolModels.java:281-314` | Parses only `choices[0].message.content`, `model`, and Chat Completions `usage` (already supports DeepSeek `prompt_cache_hit_tokens` at `L849`). Hardcodes `usage.toolCalls=0`, `estimatedCostUsd=null`, `action.type="NONE"`. Never writes `EvidenceRef.sourceUrl` (already defined at `AriaProtocolModels.java:290`). | Drops `choices[0].message.annotations` (`url_citation`), `/responses` `output[]`, Zhipu top-level `web_search[]`, DashScope source lists, and Gemini `groundingMetadata`/`searchEntryPoint`. Cannot execute Kimi's 2-round `finish_reason="tool_calls"` loop. |

---

## 3. Protocol Taxonomy & Strict 3-Layer Separation

Every entry in `provider-rows.csv` and Section 4 strictly separates three frequently conflated capabilities:
1. **Model Parametric Knowledge**: Static training weights — zero network lookup, zero search fee, stale on recent modpack releases (`MC 1.21.1` / `NeoForge 21.1.268` / `Mekanism 10.7.19`) and blind to local KubeJS/datapack overrides.
2. **Native Search Tool / Search API**: Executes a web query against a search index (OpenAI, DeepSeek, Exa, Google, Brave, Tavily, Perplexity, Alibaba, Zhipu, Moonshot, ByteDance) and returns ranked URLs/snippets or grounded synthesis.
3. **URL / Webpage Fetch**: Retrieves and parses a *specific target URL* (DeepSeek `deepseek_read_url` & `/v1/tools/fetch`, OpenRouter `openrouter:web_fetch`, Gemini `url_context`, Anthropic `web_fetch`, Perplexity `fetch_url`, Tavily `/extract`, Exa `/contents`, or Aria's own Route B `SafeHttpFetcher`).

### 3.1 Summary Protocol Matrix Across All 19 Audited Entries

| Group | Provider ID | Wire Protocol for Search | Separate URL Fetch? | Current Aria (`30363f3`) Chat Compat | Native Search Possible via Aria `30363f3`? | Extra Key Needed? |
|---|---|---|---|---|---|---|
| **Preset** | `openai` | Responses API `/v1/responses` (`web_search`) | Internal `open_page` only | Yes (`gpt-4.1-mini`) | **No** | No |
| **Preset** | `deepseek` | Chat/Resp/Msg `deepseek_web_search` + `/v1/tools/search` | Yes (`deepseek_read_url` + `/v1/tools/fetch`) | **Broken default** (`deepseek-chat` retired `2026-07-24`; fix -> `deepseek-flash`) | **No** | No |
| **Compat** | `openrouter` | Server tool `openrouter:web_search` (legacy `:online` deprecated) | Yes (`openrouter:web_fetch`) | Yes | **Accidental `:online` ONLY** (unsafe, drops citations) | No |
| **Compat** | `google_gemini_openai_compat` | Native Gemini `generateContent`/`interactions` ONLY (`google_search`) | Yes (Native `url_context` only) | Yes (Bearer `GEMINI_API_KEY`) | **No** | No (AI Studio) / Yes (Vertex) |
| **Compat** | `perplexity` | Agent API `/v1/agent` & `/v1/responses` + `/search` (**Sonar `/chat/completions` retired `2026-09-27`**) | Yes (Agent `fetch_url`) | **No (Retired)** | **No** | No (Agent API) |
| **Compat** | `anthropic_claude` | Native `/v1/messages` (`web_search`); OpenAI-compat is eval-only | Yes (Native `web_fetch`) | Eval-only chat | **No** | No |
| **Compat** | `xai_grok` | Responses API `/v1/responses` (`web_search`, `x_search`) | Internal browsing only | Yes | **No** | No |
| **Compat** | `alibaba_qwen_dashscope` | `/compatible-mode/v1/chat/completions` + `enable_search` / `search_options` | No separate fetch tool | Yes | **No** | No |
| **Compat** | `zhipu_glm` | `/api/paas/v4/chat/completions` `tools:[{type:"web_search"}]` (mutually exclusive w/ functions) + `/web_search` | No separate fetch tool | Yes | **No** | No |
| **Compat** | `moonshot_kimi` | `/v1/chat/completions` `builtin_function` `$web_search` (**2+ HTTP turns**) | Secondary `/v1/tools/fetch` (`UNKNOWN`) | Yes | **No** (single-shot) | No |
| **Compat** | `volcengine_ark_doubao` | `/api/v3/responses` `web_search` / Search Custom / console Bot plugin | Internal plugin only | Yes | **No** (unless console Bot) | No |
| **Compat** | `groq` | **None active** (Compound shut down `2026-09-21`) | **None** (retired) | Yes | **No** | No (inference) |
| **Local** | `local_ollama_lmstudio_vllm` | **None locally** (Ollama Cloud `/api/web_search` is separate cloud service) | **None locally** | Yes (loopback `http://` + placeholder key) | **No** | No (local) / Yes (Ollama Cloud) |
| **Route C** | `tavily_search_api` | `POST /search` | Yes (`POST /extract`) | N/A | N/A (new client) | **YES** |
| **Route C** | `brave_search_api` | `GET /res/v1/web/search` | No | N/A | N/A (new client) | **YES** |
| **Route C** | `exa_search_api` | `POST /search` | Yes (`POST /contents`) | N/A | N/A (new client) | **YES** |
| **Route C** | `serper_google_serp_api` | `POST /search` (Google SERP) | No | N/A | N/A (new client) | **YES** |
| **Route C** | `deepseek_standalone_tools` | `POST /v1/tools/search` | Yes (`POST /v1/tools/fetch`) | N/A | N/A (new client) | **No** for DeepSeek users / **YES** others |
| **Route C** | `perplexity_standalone_search` | `POST /search` | Inline snippets only | N/A | N/A (new client) | **YES** (for non-Perplexity users) |

---

## 4. Detailed Provider Audits (All 19 Entries)

*Global invariants across ALL entries: Aria enforces `retryCount = 0` (`OpenAiCompatibleCloudProvider.java:420-585, 649-654`) so client-side duplicate retries never occur, and Module 5 guarantees **0 calls (`$0.00`)** on all passive game events (item pickup, home return, chest open, recipe complete, idle, offline, mail/archive read, affinity change).*

---

### Group A — Aria Built-In Presets

#### 4.1 `openai` (`preset:OPENAI`, `https://api.openai.com/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric weights (`gpt-4.1-mini` default, or `gpt-6-luna`/`gpt-6.1-terra`/`gpt-6.2-sol` per `docs/openai_models.md`) vs. Native Search via Responses API `tools:[{"type":"web_search", "filters":{"allowed_domains":[...]}, "external_web_access":true|false}]` (deprecated legacy Chat Completions `gpt-4o[-mini]-search-preview` + `web_search_options`) vs. Fetch (no standalone public REST fetch endpoint; internal `open_page`/`find_in_page` actions inside `web_search` on supported models).
- **(b) Protocol & Gap vs. `30363f3`**: Current Aria posts only to `/chat/completions` with `{model, max_tokens, messages}`. Default `gpt-4.1-mini` does **not** perform web search on `/chat/completions`; modern `web_search` requires a new Java `/v1/responses` adapter (`input`, `max_output_tokens`, `output[]`, `usage.input_tokens`/`output_tokens`). Legacy `max_tokens` breaks deprecated `*-search-preview` and reasoning models. Aria currently drops `url_citation` annotations and leaves `EvidenceRef.sourceUrl` unset.
- **(c) Source & Citations**: OpenAI web index + live web (`external_web_access:true`; `allowed_domains` up to 100 domains). Returns `url_citation` (`url`, `title`, `start_index`, `end_index`). OpenAI guidelines mandate rendering clickable inline source links for end users.
- **(d) Pricing & Billable Triggers (Fixed per Gate 1 M-01)**:
  - **Tokens**: `gpt-4.1-mini` `$0.40/1M` in, `$0.10/1M` cached in, `$1.60/1M` out (`gpt-6-luna`: `$0.10/$0.01/$0.50` short context `<=272K`).
  - **GA `web_search` tool**: **`$10.00 / 1,000 calls`** (`$0.0100/call`) + search content tokens billed at model input rate. For `gpt-4.1-mini` / `gpt-4o-mini`, search content tokens are billed as a **fixed block of `8,000` input tokens/call** (`8,000 × $0.40/1M = $0.0032/call` -> **`$0.0132/call` total** before prompt/output tokens).
  - **Preview `web_search_preview` (non-reasoning)**: **`$25.00 / 1,000 calls`** (`$0.0250/call`) with **search content tokens free** (**`$0.0250/call` total**). *(Reasoning models on preview: `$10/1K` + actual search tokens.)*
  - **Triggers**: `testConnectionAsync` `"ping"` bills tokens (AND bills a search call if user manually types `*-search-preview` -> block per Ruling Q6!); non-search turns bill tokens only; search-enabled turns bill per search tool invocation (`0..N` per HTTP request); client timeout/cancel mid-flight after server search ran is `UNKNOWN`.
- **(e) Auth / Single-Key**: Single `OPENAI_API_KEY` (`Authorization: Bearer`); compatible with single-key goal if Java `/responses` adapter is added.
- **(f) Official Docs (`2026-12-16`)**: `https://platform.openai.com/docs/guides/tools-web-search`, `https://openai.com/api/pricing`, `https://platform.openai.com/docs/models`, `https://platform.openai.com/docs/api-reference/responses`.
- **(g) `UNKNOWN`**: Account RPM/TPM & model entitlement; mid-flight client disconnect billing after server search starts; exact per-model `open_page` behavior and live line-item mapping on `gpt-4.1-mini` vs `gpt-6-luna`.

#### 4.2 `deepseek` (`preset:DEEPSEEK`, `https://api.deepseek.com/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric weights (`deepseek-flash` [`DeepSeek-V4.1-Flash-1214`, 1M ctx] and `deepseek-v4-pro`, 1M ctx; **P0 DRIFT: `deepseek-chat` and `deepseek-reasoner` were officially retired `2026-07-24` and return hard errors!**) vs. Native Search (**both** server-side `deepseek_web_search` in `tools` [standard or Deep Thinking Search] **and** standalone `POST https://api.deepseek.com/v1/tools/search` supporting `site:`/`-site:`/`need_content`) vs. Explicit URL Fetch (**both** server-side `deepseek_read_url` in `tools` **and** standalone `POST https://api.deepseek.com/v1/tools/fetch` returning clean Markdown).
- **(b) Protocol & Gap vs. `30363f3`**: `CloudProviderPreset.java:10` defaults to retired `deepseek-chat` (must be updated to `deepseek-flash` as a P0 prerequisite!). Current Aria sends no `tools` or `thinking` fields, does not parse citation objects, and cannot call `/v1/tools/search` or `/v1/tools/fetch` (though `{baseUrl}/tools/search` naturally maps to `/v1/tools/search` and `L849` already parses `prompt_cache_hit_tokens`).
- **(c) Source & Citations**: DeepSeek in-house search engine & Markdown crawler; `deepseek_web_search` returns answers with citations (exact OpenAI-compat `/chat/completions` JSON field path `UNKNOWN`); standalone `/v1/tools/search` returns ranked URLs, titles, snippets, `rerank_score`, optional content.
- **(d) Pricing & Billable Triggers**:
  - **Tokens (Off-Peak / Peak; Peak = Mon–Fri `01:00–04:00` & `06:00–10:00 UTC` excl. CN holidays)**: `deepseek-flash` `$0.003/$0.006` cached in, `$0.15/$0.30` miss in, `$0.60/$1.20` out per 1M; `deepseek-v4-pro` `$0.022/$0.044` cached, `$0.66/$1.32` miss, `$1.98/$3.96` out per 1M.
  - **Server-side `deepseek_web_search` / `deepseek_read_url`**: **`$0.00` per-call surcharge since `2026-11-18 12:00 UTC+8`** — results append to context and bill strictly as standard model input tokens (note: thinking-mode multi-page search can still expand input/output tokens!).
  - **Standalone `/v1/tools/search` & `/v1/tools/fetch`**: **`$0.75 / 1,000 successful requests`** (`$0.00075/req`) each; failed, timed-out, or empty responses are **free (`$0`)**.
  - **Triggers**: `testConnectionAsync` fails on retired `deepseek-chat`, bills minimal tokens only on `deepseek-flash`; non-search turns bill tokens only; standalone calls bill only on non-empty success.
- **(e) Auth / Single-Key**: Single DeepSeek key (`Authorization: Bearer`) covers chat + server tools + standalone `/v1/tools/search` & `/fetch`.
- **(f) Official Docs (`2026-12-16`)**: `https://api-docs.deepseek.com/guides/web_tools`, `https://api-docs.deepseek.com/guides/search`, `https://api-docs.deepseek.com/quick_start/pricing`, `https://api-docs.deepseek.com/news`.
- **(g) `UNKNOWN`**: Exact OpenAI-compat `/chat/completions` JSON citation schema for `deepseek_web_search`; `deepseek_web_search` parity on `deepseek-v4-pro` vs `deepseek-flash`; QPS/RPM limits & max response byte size on `/v1/tools/{search,fetch}`; mid-stream cancel billing.

---

### Group B — Representative `OPENAI_COMPATIBLE` & Major Model Endpoints

#### 4.3 `openrouter` (`OPENAI_COMPATIBLE`, `https://openrouter.ai/api/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric weights of routed upstream models vs. Search (`tools:[{"type":"openrouter:web_search", engine, mode, max_results, allowed_domains}]` [0..N calls] OR deprecated `<model>:online` suffix / `plugins:[{"id":"web"}]` [1 forced pre-search]) vs. Explicit Fetch (`tools:[{"type":"openrouter:web_fetch", engine}]` for URLs/PDFs).
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/api/v1/chat/completions` works out-of-box. **Severe hazard**: user typing `<model>:online` triggers forced paid search on EVERY call (including `testConnectionAsync` `"ping"` and raw `S-PILOT` private message!) while Aria drops `url_citation` annotations. Modern `openrouter:web_search`/`web_fetch` unsupported at `30363f3`.
- **(c) Source & Citations**: `auto` (native for OpenAI/Anthropic/Perplexity/xAI, else Exa), `exa`, `firecrawl`, `parallel`, `perplexity`; returns `url_citation` annotations (`url`, `title`, `content` highlights); supports `allowed_domains`/`excluded_domains`.
- **(d) Pricing & Billable Triggers**: Pass-through upstream tokens + `~5.5%` credit purchase fee. **Search charges apply even on `:free` models!** Exa server tool: `$0.007/req` (`instant`/`fast`/`auto`), `$0.012–$0.015/req` (`deep-lite`/`deep`/`deep-reasoning`), `+$0.001/extra result >10` (legacy plugin historically `$4/1K` results); Firecrawl search `$0.005 + $0.0125/result`; Native engine passthrough. `openrouter:web_fetch`: `openrouter` engine **`$0` (free `<=50` pages/req)**, Exa/Parallel `$0.001/page`, Firecrawl `$0.0025/page` (blocked under ZDR).
- **(e) Auth / Single-Key**: Single OpenRouter Bearer key (optional `HTTP-Referer`/`X-Title` not required). Single-key compatible for OpenRouter users only.
- **(f) Official Docs (`2026-12-16`)**: `https://openrouter.ai/docs/features/web-search`, `https://openrouter.ai/docs/guides/features/server-tools`, `https://openrouter.ai/docs/guides/features/plugins/web-search`.
- **(g) `UNKNOWN`**: Sunset date for deprecated `:online`/`plugins`; exact `/chat/completions` vs `/responses` parity across all upstream models; mid-flight disconnect refund policy; sub-processor ZDR/privacy terms.

#### 4.4 `google_gemini_openai_compat` (`OPENAI_COMPATIBLE`, `https://generativelanguage.googleapis.com/v1beta/openai`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric weights via `v1beta/openai/chat/completions` vs. Search (`google_search` grounding — **native Gemini API only** for full text + `groundingMetadata`) vs. Fetch (`url_context` — **native Gemini API only**, reads explicit prompt URLs).
- **(b) Protocol & Gap vs. `30363f3`**: Plain chat works via `Authorization: Bearer <GEMINI_API_KEY>`. Standard OpenAI `tools` rejects `google_search`; `extra_body.tools` is documented for image models, not full text grounding/citations. Requires dedicated native Gemini REST adapter (`POST /v1beta/models/{model}:generateContent` or `/v1beta/interactions` with `x-goog-api-key`) + resolving Google's mandatory `searchEntryPoint` HTML/CSS widget ToS inside Minecraft's non-browser GUI.
- **(c) Source & Citations**: Google Search index (`groundingMetadata`: `webSearchQueries`, `groundingChunks[{web:{uri,title}}]`, `groundingSupports`, mandatory `searchEntryPoint.renderedContent` HTML/CSS widget); NOT surfaced in standard OpenAI-compat text responses.
- **(d) Pricing & Billable Triggers**: Per-model Gemini $/1M tokens (thinking tokens billed as output). Native `google_search`: **`5,000` free queries/month shared**, then **`$14/1K` search queries** (Gemini 3+; billed **per executed query**, default `1,500 RPD` cap) or **`$35/1K` grounded prompts** after daily free tier (Gemini 2.5/2.0). Native `url_context`: **`$0` tool surcharge** (fetched content billed as standard input tokens). OpenAI-compat `testConnectionAsync` & chat turns incur tokens only (`$0` search).
- **(e) Auth / Single-Key**: Single `GEMINI_API_KEY` for Google AI Studio (Bearer on `v1beta/openai`, `x-goog-api-key` on native REST); Vertex AI requires GCP OAuth/IAM (NOT single key).
- **(f) Official Docs (`2026-12-16`)**: `https://ai.google.dev/gemini-api/docs/openai`, `https://ai.google.dev/gemini-api/docs/google-search`, `https://ai.google.dev/gemini-api/docs/url-context`, `https://ai.google.dev/gemini-api/docs/pricing`.
- **(g) `UNKNOWN`**: Production behavior of raw `extra_body.tools={google_search:{}}` on text `v1beta/openai` calls; legal compliance of Minecraft's non-HTML GUI with Google's `searchEntryPoint` display requirement; regional free-tier eligibility & cancel billing.

#### 4.5 `perplexity` (`OPENAI_COMPATIBLE_RETIRED`, `https://api.perplexity.ai`)
- **(a) Knowledge vs. Search vs. Fetch**: **2026 RETIREMENT**: Legacy Sonar `POST /chat/completions` was officially retired **`2026-09-27`** (sync temporarily reformulated to Agent API; async dropped). Current platform splits into **Agent API** (`/v1/agent` / `/v1/responses`, multi-model routing + native `web_search` & `fetch_url` tools) and **Standalone Search API** (`POST /search`).
- **(b) Protocol & Gap vs. `30363f3`**: Current Aria `POST /chat/completions` is incompatible with Perplexity's current architecture (legacy Sonar endpoints retired). Requires an Open Responses / Agent API adapter (`responses.create` schema, effort presets `fast`/`low`/`medium`/`high`/`xhigh`).
- **(c) Source & Citations**: Perplexity web index; Agent API returns inline citations mapped to URLs/titles; standalone `POST /search` returns ranked JSON URLs, titles, extracted text snippets, and publication dates.
- **(d) Pricing & Billable Triggers**: Agent API `sonar` tokens `~$0.25/1M` in, `$0.0625/1M` cached in, `$2.50/1M` out (other routed models at respective rates) + per-tool fees: `web_search` **`$2.50/1K` Standard / `$1.00/1K` Fast**, `fetch_url` **`$0.50/1K`** + input tokens. Standalone `POST /search`: **`$5.00/1K` Standard / `$1.00/1K` Fast** (bundles up to 5 queries/req, `$0` tokens, failed/rate-limited free). Legacy `ping` on deprecated endpoint risks reformulation into search-enabled preset!
- **(e) Auth / Single-Key**: Single Perplexity Bearer key covers Agent API + standalone `/search` (only single-key if Perplexity is the player's chosen model provider AND Aria implements Agent API).
- **(f) Official Docs (`2026-12-16`)**: `https://docs.perplexity.ai`.
- **(g) `UNKNOWN`**: Exact final shutdown date of temporary sync reformulation on legacy `/chat/completions`; exact Agent API JSON citation paths & mid-flight cancel billing.

#### 4.6 `anthropic_claude` (`OPENAI_COMPATIBLE`, `https://api.anthropic.com/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric Claude weights vs. Native server-side `web_search` (with `allowed_domains`) vs. Separate native server-side `web_fetch` (reads URLs & PDFs with `max_content_tokens` cap).
- **(b) Protocol & Gap vs. `30363f3`**: Anthropic offers `POST https://api.anthropic.com/v1/chat/completions`, **but explicitly documents it as evaluation/testing-only** — not a production drop-in for native Messages API features (`web_search`, `web_fetch`, Anthropic citation metadata blocks, prompt caching). Full support requires a dedicated native Anthropic `POST /v1/messages` adapter (`x-api-key` + `anthropic-version` headers).
- **(c) Source & Citations**: Anthropic search backend + direct URL fetch; supports `allowed_domains`/`allowed_hosts`; native API returns structured Anthropic citations metadata (not reliably mapped through OpenAI-compat layer).
- **(d) Pricing & Billable Triggers**: Per-model Claude $/1M tokens + Native `web_search` **`$10.00 / 1,000 searches`** (`$0.01/search`, **failed searches free**) + retrieved text billed as input tokens on the fetch turn **and subsequent conversation turns**; Native `web_fetch` **`$0/call` surcharge** (input tokens only, bounded by `max_content_tokens`). OpenAI-compat `ping` & chat incur tokens only.
- **(e) Auth / Single-Key**: Single Anthropic key (`Bearer` on OpenAI-compat; `x-api-key` on native `/v1/messages`); single-key native search requires native Messages adapter.
- **(f) Official Docs (`2026-12-16`)**: `https://platform.claude.com/docs/en/cli-sdks-libraries/libraries/openai-sdk`, `https://docs.anthropic.com`.
- **(g) `UNKNOWN`**: Exact production behavior if server tools are passed via `v1/chat/completions`; exact rate limits & mid-flight client disconnect billing.

#### 4.7 `xai_grok` (`OPENAI_COMPATIBLE`, `https://api.x.ai/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric Grok weights (e.g., `grok-4.7`) vs. Native server-side `web_search` and `x_search` tools on Responses API `/v1/responses` (legacy Chat Completions `search_parameters` superseded) vs. Fetch (internal browsing inside `web_search` agent loop; no separate standalone REST fetch API documented).
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/v1/chat/completions` works out-of-box. Native `web_search` requires Java `/v1/responses` adapter (`tools: [web_search]` schema) and citation parser.
- **(c) Source & Citations**: xAI web & X indexes; grounded responses include source references (exact `/v1/responses` JSON citation field schema `UNKNOWN`).
- **(d) Pricing & Billable Triggers**: Flagship `grok-4.7` (`<=200K`): `$2.00/1M` in, `$0.50/1M` cached, `$6.00/1M` out (`>200K` doubles base rate; US endpoint `us.api.x.ai/v1` `~1.1x`). Server tools: **`web_search` <= `$5.00 / 1,000` successful calls** (`$0.005/call`); `x_search` `$5/1K` posts / `$10/1K` profiles. `ping` & non-search turns bill tokens only; agentic search turns bill per successful tool call.
- **(e) Auth / Single-Key**: Single xAI Bearer key covers chat + `/v1/responses` `web_search` (requires Responses adapter).
- **(f) Official Docs (`2026-12-16`)**: `https://docs.grok.com/`, `https://docs.x.ai`.
- **(g) `UNKNOWN`**: Whether legacy `search_parameters` on `/chat/completions` is fully removed; exact citation JSON structure & domain-allowlist options; mid-flight cancel billing.

#### 4.8 `alibaba_qwen_dashscope` (`OPENAI_COMPATIBLE`, `https://dashscope.aliyuncs.com/compatible-mode/v1` | `https://dashscope-intl.aliyuncs.com/compatible-mode/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric Qwen weights (e.g., `qwen3.6-plus`) vs. Native Search via top-level extension fields `enable_search: true` + `search_options` (`search_strategy`: `turbo` | `max` | `agent` | `agent_max`, `forced_search`, `enable_source`, `enable_citation`, `citation_format`, `assigned_site_list` up to 25 domains) vs. Fetch (no separate standalone URL-fetch tool in `compatible-mode/v1`; `agent`/`agent_max` read snippets/pages internally).
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/compatible-mode/v1/chat/completions` works out-of-box. Current Aria never sends `enable_search`, `search_options`, or `include_tool_usage: true`, and drops returned source lists / inline citation references. Extension fields are Alibaba-specific (non-portable).
- **(c) Source & Citations**: DashScope multi-source search; supports `assigned_site_list` (<=25 domains), inline footnoted citations (`[ref_<number>]`), and explicit source lists when `enable_source: true` + `enable_citation: true`.
- **(d) Pricing & Billable Triggers**: Per-model Qwen tokens (incl. retrieved web content input tokens) + per-search-call fee: **CN Mainland**: `turbo` **`¥3/1K`** (`¥0.003/call`), `max` **`¥4/1K`** (`¥0.004/call`), `2,000` one-time free calls per primary account; **Intl**: `turbo` **`$3.154/1K`**, `max` **`$4.659/1K`**. `agent`/`agent_max` multi-step tier pricing marked `PARTIAL_UNKNOWN`. `ping` & non-search turns bill tokens only when `enable_search` omitted.
- **(e) Auth / Single-Key**: Single `DASHSCOPE_API_KEY` (`Authorization: Bearer`; CN Beijing vs Intl Singapore endpoints require region-matched keys).
- **(f) Official Docs (`2026-12-16`)**: `https://help.aliyun.com/zh/model-studio/`, `https://www.alibabacloud.com/help/en/model-studio/`.
- **(g) `UNKNOWN`**: Exact per-call pricing for `agent`/`agent_max` tiers (`PARTIAL_UNKNOWN`); exact JSON path of `enable_source` array in `/compatible-mode/v1` responses; mid-flight timeout billing.

#### 4.9 `zhipu_glm` (`OPENAI_COMPATIBLE`, `https://open.bigmodel.cn/api/paas/v4` | `https://api.z.ai/api/paas/v4`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric GLM weights vs. Native Search via Chat Completions `tools:[{"type":"web_search", "web_search":{"enable":true, "search_engine":"search_std"|"search_pro"|..., "search_result":true}}]` **AND** standalone `POST /api/paas/v4/web_search` vs. Fetch (returns structured summaries/snippets via `content_size: medium|high`; no separate standalone URL-fetch endpoint verified).
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/api/paas/v4/chat/completions` works out-of-box. Current Aria sends no `tools` and drops Zhipu's non-standard top-level `web_search[]` response array (`{title, link, media, publish_date, content, refer, icon}`). **Critical constraint**: Zhipu's `web_search`, `function`, and `retrieval` tools are **mutually exclusive** in `chat/completions`!
- **(c) Source & Citations**: Zhipu `search_std` (proprietary), `search_pro` (multi-engine), or third-party `search_pro_sogou`/`search_pro_quark`; structured `web_search[]` array returned when `search_result: true`.
- **(d) Pricing & Billable Triggers**: Model tokens + per-successful-call fee on CN BigModel: `search_std` **`¥0.01/call`** (`¥10/1K`), `search_pro` **`¥0.03/call`** (`¥30/1K`), `search_pro_sogou`/`search_pro_quark` **`¥0.05/call`** (`¥50/1K`) + retrieved input tokens. Intl `api.z.ai` USD rates marked `PARTIAL_UNKNOWN`. `ping` & non-search turns bill tokens only.
- **(e) Auth / Single-Key**: Single Zhipu/Z.AI Bearer key covers chat + `web_search` tool + standalone `/web_search`.
- **(f) Official Docs (`2026-12-16`)**: `https://docs.bigmodel.cn/`, `https://open.bigmodel.cn/`, `https://docs.z.ai/`.
- **(g) `UNKNOWN`**: Exact USD rates on `api.z.ai` (`PARTIAL_UNKNOWN`); domain allowlist filter support; mid-flight timeout billing.

#### 4.10 `moonshot_kimi` (`OPENAI_COMPATIBLE`, `https://api.moonshot.cn/v1` | `https://api.moonshot.ai/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric Kimi weights vs. Native Search via `tools:[{"type":"builtin_function", "function":{"name":"$web_search"}}]` (**multi-turn tool loop**) vs. Fetch (secondary docs cite standalone `/v1/tools/fetch` at `$0.002–$0.003`, official schema marked `UNKNOWN`).
- **(b) Protocol & Gap vs. `30363f3`**: Plain chat works out-of-box. **`$web_search` is structurally incompatible with current single-shot `OpenAiCompatibleCloudProvider`**: on Turn 1, Kimi returns `finish_reason: "tool_calls"` with `tool_call.type: "builtin_function"`; the client MUST execute a **2nd HTTP POST** echoing the tool call back as `role: "tool"` before Kimi performs the search and synthesizes an answer!
- **(c) Source & Citations**: Moonshot/Kimi search backend; results injected as input tokens into Turn 2+ (exact structured URL citation schema `UNKNOWN`).
- **(d) Pricing & Billable Triggers**: **Minimum 2 model inference HTTP calls per search turn** + per-search call fee (**CN confirmed on `platform.moonshot.cn`**: **`¥0.03/call`**, `¥30/1K`; **Intl secondary**: `~$0.005/call`, `$5/1K`, marked `PARTIAL_UNKNOWN`) + heavy injected input tokens. `ping` & non-search turns execute 1 call (tokens only).
- **(e) Auth / Single-Key**: Single Moonshot Bearer key (CN `.cn` vs Intl `.ai` regional separation).
- **(f) Official Docs (`2026-12-16`)**: `https://platform.moonshot.cn/docs`, `https://platform.moonshot.ai/docs`.
- **(g) `UNKNOWN`**: Official confirmation of Intl `$0.005/call` & standalone `/v1/tools/{search,fetch}` (`PARTIAL_UNKNOWN`); exact citation URL schema, domain filtering, and QPS limits.

#### 4.11 `volcengine_ark_doubao` (`OPENAI_COMPATIBLE`, `https://ark.cn-beijing.volces.com/api/v3`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric Doubao / Doubao-Seed weights vs. Native Search via **Responses API (`/api/v3/responses` `web_search`)**, Doubao Search Custom, or console-configured Bot/content-source plugins vs. Fetch (handled internally by plugins; no standalone OpenAI-compat fetch endpoint verified).
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/api/v3/chat/completions` works (with model/endpoint ID). Modern `web_search` requires `/api/v3/responses` adapter. **Warning**: if a player binds a console-configured Bot endpoint with always-on search plugin, `testConnectionAsync` `"ping"` can silently bill search!
- **(c) Source & Citations**: ByteDance/Volcengine search & networked content plugins (e.g., Toutiao sources); exact JSON citation schema `UNKNOWN`.
- **(d) Pricing & Billable Triggers**: Per-model Doubao RMB/1M tokens + networked content-source/Plus reference tier **`¥6/1K calls`** (`¥0.006/call`) + retrieved content input tokens (full tier schedule across Doubao Search Custom vs plugins requires console billing view -> `PARTIAL_UNKNOWN`).
- **(e) Auth / Single-Key**: Single Ark Bearer key (requires console activation of model/plugin endpoints).
- **(f) Official Docs (`2026-12-16`)**: `https://www.volcengine.com/docs/82379`, `https://console.volcengine.com/ark`.
- **(g) `UNKNOWN`**: Exact tier table across Doubao Search Custom vs plugins (`PARTIAL_UNKNOWN`); domain allowlisting, citation JSON fields, and free quotas.

#### 4.12 `groq` (`OPENAI_COMPATIBLE`, `https://api.groq.com/openai/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Parametric open-weight models (`openai/gpt-oss-120b`, `openai/gpt-oss-20b`, Llama/Qwen) **ONLY**. **2026 RETIREMENT**: Groq officially deprecated and shut down `Compound` and `Compound Mini` (built-in web search + `visit_website`) on **`2026-09-21`**! Active Groq API has **NO native search** and **NO native URL fetch**.
- **(b) Protocol & Gap vs. `30363f3`**: Plain `/openai/v1/chat/completions` works out-of-box. Cannot perform Route A native search; pairs cleanly with Route B (Aria client-side public wiki/Modrinth fetch).
- **(c) Source & Citations**: None natively.
- **(d) Pricing & Billable Triggers**: Standard per-1M model token rates (`console.groq.com/docs/models`); native search fee N/A (`$0`). `ping` & chat bill tokens only.
- **(e) Auth / Single-Key**: Single Groq Bearer key for inference; **Route A impossible**, **Route B 100% single-key compatible (`$0` search fee)**.
- **(f) Official Docs (`2026-12-16`)**: `https://console.groq.com/docs/models`.
- **(g) `UNKNOWN`**: Whether Groq plans a replacement hosted search service after the `2026-09-21` shutdown.

#### 4.13 `local_ollama_lmstudio_vllm` (`OPENAI_COMPATIBLE_LOCAL`, `http://127.0.0.1:{11434,1234,8000}/v1`)
- **(a) Knowledge vs. Search vs. Fetch**: Local open-weight model weights on player GPU/CPU **ONLY**. **ZERO native search or fetch on local `/v1/chat/completions`**. *(Important distinction: Ollama's `https://ollama.com/api/web_search` and `web_fetch` are **separate hosted cloud REST APIs** requiring an `ollama.com` account + `OLLAMA_API_KEY`, NOT local OpenAI-compatible endpoints!)*
- **(b) Protocol & Gap vs. `30363f3`**: Works out-of-box via Aria's `CloudProviderConfig.isLoopbackHost` (`http://` allowed on `127.0.0.1`/`localhost`/`::1`). **Minor UX gap**: `OpenAiCompatibleCloudProvider.java:248` rejects blank keys, so keyless local Ollama/LM Studio users must type a dummy placeholder (e.g., `"ollama"`).
- **(c) Source & Citations**: None locally unless Aria supplies Route B sanitized public-wiki excerpts.
- **(d) Pricing & Billable Triggers**: Local inference = **`$0.00` cloud cost** (player hardware only). Separate Ollama Cloud `web_search` = Free starter tier (account + key required) or Pro `$20/mo` (`$60` credits) / Max `$100/mo` (`$300`) / Team `$500/mo` (`$1,000`), returning **HTTP `402`** when exhausted.
- **(e) Auth / Single-Key**: Zero real cloud keys needed for local chat + Route B (**`$0` end-to-end total cost!**); Ollama Cloud search requires creating an extra `ollama.com` cloud key.
- **(f) Official Docs (`2026-12-16`)**: `https://ollama.com/blog/openai-compatibility`, `https://ollama.com/`, `https://lmstudio.ai/`, `https://docs.vllm.ai/`.
- **(g) `UNKNOWN`**: Exact free-tier query cap & per-query credit deduction rate on Ollama Cloud `web_search` (`PARTIAL_UNKNOWN`).

---

### Group C — Route C Standalone Search & Fetch APIs (4 Dedicated + 2 Vendor Cross-References)

All 4 dedicated third-party APIs (`tavily`, `brave`, `exa`, `serper`) are **NOT** LLM endpoints — they require a dedicated Java HTTP client, a **second API key + second account** (violating Aria's 1-key default goal), strict credential isolation from `SessionCredentialStore`, and separate LLM tokens for Aria's synthesis. They are evaluated solely as **optional Route C power-user add-ons**:

#### 4.14 `tavily_search_api` (`https://api.tavily.com/search` | `/extract`)
- **Search vs. Fetch**: Separate `POST /search` (supports `include_domains`/`exclude_domains`, `search_depth: basic|fast|ultra-fast|advanced`) and `POST /extract` (explicit URLs).
- **Pricing (`DOCUMENTED`)**: Free Researcher tier **`1,000` credits/mo** (no card, hard stop at limit); PAYG **`$0.008/credit`** (`basic`/`fast`/`ultra-fast` search = `1` credit -> **`$8/1K`**; `advanced` = `2` credits -> **`$16/1K`**; `basic` Extract = `1` credit per `5` successful URLs, failed = `0`). Monthly plans `$30/4K` (`$0.0075`) to `$500/100K` (`$0.005`). **Trap**: auto-parameters may silently escalate depth to `advanced` (`2x` cost).
- **Auth**: **Extra Tavily key required**. Docs (`2026-12-16`): `https://docs.tavily.com/`, `https://tavily.com/`. **`UNKNOWN`**: Exact RPM/QPS on free tier.

#### 4.15 `brave_search_api` (`https://api.search.brave.com/res/v1/web/search`)
- **Search vs. Fetch**: `GET /res/v1/web/search` (supports `site:` operators); **NO built-in full-page fetch** (snippets/descriptions only).
- **Pricing (`DOCUMENTED`)**: **`$5/mo` free credits** (`~1,000` reqs/mo) automatically applied, then PAYG **`$5.00 / 1,000 requests`** (`$0.005/req`, prepaid credits, no subscription).
- **Auth**: **Extra Brave key required (`X-Subscription-Token`)**. Docs (`2026-12-16`): `https://api-dashboard.search.brave.com/`, `https://brave.com/search/api/`. **`UNKNOWN`**: Free-tier QPS cap, empty-result billing, and Data-for-AI license nuance for BYOK mod users.

#### 4.16 `exa_search_api` (`https://api.exa.ai/search` | `/contents`)
- **Search vs. Fetch**: Separate `POST /search` (`includeDomains`/`excludeDomains`) and `POST /contents` (text, highlights, AI summaries).
- **Pricing (`DOCUMENTED`)**: PAYG prepaid — Lite **`$4/1K`**, Auto/Fast **`$7/1K`** (`<=10` results), Deep/Deep-Lite **`$12/1K`**, Deep-Reasoning **`$15/1K`**, extra results `>10` **`+$1/1K`**; `/contents` **`$1/1K` pages PER content type** (requesting both `text` and `highlights` bills `$1/1K` for EACH!); AI summaries `+$1/1K` pages.
- **Auth**: **Extra Exa key required (`x-api-key`)** *(note: OpenRouter bundles Exa under OpenRouter's single key)*. Docs (`2026-12-16`): `https://exa.ai/pricing`, `https://docs.exa.ai/`. **`UNKNOWN`**: Current signup free credit & QPS caps.

#### 4.17 `serper_google_serp_api` (`https://google.serper.dev/search`)
- **Search vs. Fetch**: `POST /search` returning parsed Google SERP JSON (`organic[]` snippets/links); **NO built-in full-page fetch**.
- **Pricing (`DOCUMENTED`)**: `2,500` one-time free queries on signup; prepaid 6-month packs — Starter **`$50 / 50K` (`$1.00/1K`)**, Standard `$375/500K` (`$0.75/1K`), Scale `$1,250/2.5M` (`$0.50/1K`), Ultimate `$3,750/12.5M` (`$0.30/1K`). **Poor single-player fit**: `$50` minimum upfront pack expiring in 6 months + Google SERP scraping intermediary risk.
- **Auth**: **Extra Serper key required (`X-API-KEY`)**. Docs (`2026-12-16`): `https://serper.dev/`. **`UNKNOWN`**: Errored-query credit deduction & upstream SERP stability.

#### 4.18–4.19 Vendor Standalone Search Cross-References (`deepseek_standalone_tools` & `perplexity_standalone_search`)
- **`deepseek_standalone_tools`** (`POST /v1/tools/search` & `/v1/tools/fetch`): **`$0.75 / 1,000` successful requests each** (`$0.00075/req`, failed/empty free), supports `site:`/`-site:` and returns clean Markdown! **Single-key ONLY for DeepSeek-preset users** (requires a 2nd key for OpenAI/Gemini/Local-LLM players). Enables Aria client-side allowlist query construction (avoiding server-side raw-prompt leakage!).
- **`perplexity_standalone_search`** (`POST /search`): **`$5.00 / 1,000` Standard / `$1.00 / 1,000` Fast** (up to 5 queries bundled per 1 request, `$0` tokens, failed/`429` free). Requires Perplexity key (extra key for all non-Perplexity model users).

---

## 5. Cost-Formula Input Table (For Chief Editor `recommendation.md`)

### 5.1 Unified Per-Turn External Consultation Cost Formula (`DOCUMENTED_FORMULA`)
For any explicit player turn that triggers external lookup (non-trigger & passive events = `$0.0000` search + `$0.0000` extra tokens):

$$\text{TurnCost}_{\text{USD}} = \underbrace{\big(N_{\text{search}} \cdot C_{\text{search}} + N_{\text{fetch}} \cdot C_{\text{fetch}}\big)}_{\text{Direct Search/Fetch Surcharge}} + \underbrace{\frac{T_{\text{in,base}} + T_{\text{in,web}}}{10^6}\cdot P_{\text{in}} + \frac{T_{\text{out}}}{10^6}\cdot P_{\text{out}}}_{\text{LLM Token Cost (incl. cache discounts where applicable)}}$$

- **Baseline `S-PILOT` Token Envelope** (for apples-to-apples comparison):
  - Base Aria J3 prompt (`SYSTEM_PROMPT` + bounded J3 `knowledge_evidence`): assume `T_in,base = 2,500` input tokens, `T_out = 300` output tokens.
  - Route B sanitized external excerpt (`<= 1,600` chars per Ruling Q6): `T_in,web ≈ 600` input tokens (`1` Modrinth metadata call + `1` allowlisted official wiki fetch; cache hit -> `0` network calls, same `~600` excerpt tokens).
  - Route A native search: `T_in,web` is provider-controlled (e.g., fixed `8,000` tokens on OpenAI `gpt-4.1-mini` GA `web_search`, or `~2,000–6,000+` tokens per search/page on DeepSeek/OpenRouter/Anthropic/Moonshot, multiplied by agentic loop iterations `N_search ∈ [1, N]`).

### 5.2 Ready-to-Cite Cost-Formula Inputs Across Routes A, B, and C

| Route & Configuration | Extra Key Required? | Works Across All `OPENAI_COMPATIBLE`? | `C_search` ($/call) | `C_fetch` ($/page) | `T_in,web` Assumption | Est. Extra Search+Web-Token Delta per Search-Miss Turn (`1` search) | Cache-Hit Repeat Query Search Surcharge | Notes / Cost Amplification Hazard |
|---|---|---|---|---|---|---|---|---|
| **Route B (RECOMMENDED): Pure-Java Public Sources** (Modrinth + Official Wikis + Author Docs) + `gpt-4.1-mini` | **No (1 model key)** | **YES (13/13 incl. Local LLM)** | **`$0.0000`** | **`$0.0000`** | `~600` tok (`<=1,600` chars) | **`~$0.00024`** (tokens only; base turn `~$0.00148` -> total `~$0.00172`) | **`$0.0000`** (`0` net calls) | Zero search surcharge; deterministic client-side privacy; local cache prevents repeat wiki fetches. |
| **Route B + `deepseek-flash` (Off-Peak / Peak)** | **No (1 model key)** | **YES** | **`$0.0000`** | **`$0.0000`** | `~600` tok | **`~$0.00009` / `$0.00018`** (tokens only; total `~$0.00065` / `$0.00129`) | **`$0.0000`** | Lowest paid cloud cost; with local Ollama/LM Studio, Route B total = **`$0.0000`**. |
| **Route A — OpenAI GA `web_search`** (`gpt-4.1-mini`, `/v1/responses`) | No (OpenAI only) | **No** | **`$0.0100`** (`$10/1K`) | N/A (internal) | **Fixed `8,000` tok** (`$0.0032`) | **`$0.0132`** per search call (total w/ base `~$0.0147` if `N=1`) | Cannot client-cache server tool (`$0.0132` per call) | **55× higher search delta than Route B** on `gpt-4.1-mini`; agentic `N>1` calls multiply `$0.0132 × N`. |
| **Route A — OpenAI `web_search_preview`** (non-reasoning) | No (OpenAI only) | **No** | **`$0.0250`** (`$25/1K`) | N/A | **`$0` (free)** | **`$0.0250`** per search call (total w/ base `~$0.0265` if `N=1`) | `$0.0250` per call | Deprecated preview tier; do NOT conflate with GA `8K` fixed token charge (M-01 fixed). |
| **Route A — DeepSeek `deepseek_web_search`** (`deepseek-flash`, non-thinking) | No (DeepSeek only) | **No** | **`$0.0000`** (since `2026-11-18`) | **`$0.0000`** (`deepseek_read_url`) | `~3,000–6,000` tok (est., `UNKNOWN`) | **`~$0.00045–$0.00180`** (tokens only, Off-Peak/Peak) | Model-dependent (no client cache) | Zero surcharge, but remote model sees raw prompt; thinking-mode deep search inflates input+reasoning tokens. |
| **Route A — OpenRouter `openrouter:web_search`** (Exa `auto`) | No (OpenRouter only) | **No** | **`$0.0070`** (`$7/1K`) | `$0.0000` (`openrouter`) / `$0.0010` (`exa`) | `~2,000–4,000` tok | **`$0.0070` + tokens** (`$0.012–$0.015` in deep modes) | `$0.0070` per call | Deprecated `:online` silently bills search on `ping` and non-search turns; charges even on `:free` models! |
| **Route A — Google Gemini Native `google_search`** (Gemini 3+) | No (AI Studio; native API) | **No** | `$0` (<=5K/mo) then **`$0.0140`** (`$14/1K` queries) | `$0.0000` (`url_context`, input tok only) | Provider-controlled | `$0` in free quota / **`$0.0140 × N_queries` + tokens** after | `$0.0140` after quota | Requires native non-OpenAI adapter + HTML/CSS `searchEntryPoint` ToS blocker in Minecraft GUI. |
| **Route A — Anthropic Native `web_search`** (`/v1/messages`) | No (Anthropic only) | **No** | **`$0.0100`** (`$10/1K`, failed `$0`) | `$0.0000` (`web_fetch`, input tok only) | Provider-controlled (persists across turns!) | **`$0.0100` + multi-turn input tokens** | `$0.0100` per call | Search results re-bill as input tokens on subsequent turns unless trimmed/cached. |
| **Route A — xAI Grok `/v1/responses` `web_search`** | No (xAI only) | **No** | **`<= $0.0050`** (`$5/1K`) | N/A | Provider-controlled | **`$0.0050` + tokens** | `$0.0050` per call | Requires Responses API adapter. |
| **Route A — CN Vendors** (`DashScope` / `Zhipu` / `Moonshot` / `Ark`) | No (vendor-locked) | **No** | `¥0.003–¥0.03` (`~$0.0004–$0.005`) | N/A | Provider-controlled | `¥0.003–¥0.03` + tokens (`2+` calls on Kimi!) | Per-call fee repeats | Incompatible schemas (`enable_search`, mutually exclusive Zhipu tools, Kimi 2-turn loop, Ark Responses/Bots). |
| **Route C — DeepSeek Standalone `/v1/tools/{search,fetch}`** | **No** (DeepSeek) / **Yes** (others) | Only via extra key | **`$0.00075`** (`$0.75/1K`, fail `$0`) | **`$0.00075`** (`$0.75/1K`, fail `$0`) | `~600` tok (Aria-bounded) | **`$0.00150` + tokens** (`1` search + `1` fetch) | **`$0.0000`** (client-cached!) | Cheapest client-sanitized web search+fetch fallback; single-key ONLY for DeepSeek users. |
| **Route C — Perplexity `/search` (Fast / Std)** | **YES** (2nd key) | Via 2nd key | **`$0.0010` / `$0.0050`** (`$1`/`$5` per 1K, fail `$0`) | N/A (snippets) | `~600` tok | **`$0.0010` / `$0.0050` + tokens** | **`$0.0000`** (client-cached) | Up to 5 queries/req; requires 2nd key + billing account. |
| **Route C — Brave / Exa / Tavily / Serper** | **YES** (2nd key) | Via 2nd key | **`$0.0010`–`$0.0080`** (after free tier) | `$0`–`$0.0016` | `~600` tok | **`$0.0010`–`$0.0080` + tokens** | **`$0.0000`** (client-cached) | Violates 1-key default goal; Brave `$5/mo` & Tavily `1K/mo` free tiers work for opt-in power users; Serper `$50` min pack is poor for players. |

*Note: All USD token figures use documented list rates verified `2026-12-16` (`measurement_kind: DOCUMENTED_FORMULA`); CNY (`¥`) fees are reported in native currency without assuming an FX rate.*

---

## 6. Consolidated P0 Prerequisites & `UNKNOWN` Register

### 6.1 Actionable Prerequisites for `j5-task-card.md` (Zero Edits to `aria/` in This Batch)
1. **P0 — Fix `CloudProviderPreset.DEEPSEEK` Default Model ID**: Update `CloudProviderPreset.java:10` from retired `"deepseek-chat"` (`2026-07-24` hard cutoff) to `"deepseek-flash"`.
2. **P0 — `testConnectionAsync` Search-Billing & Leak Guard (Ruling Q6)**: Ensure `OpenAiCompatibleCloudProvider.buildConnectionProbePayload` never attaches search tools, and warn/guard against `:online` or `*-search-preview` suffixes (and Ark search Bot IDs) so clicking "测试连接" never bills web search or leaks prompts.
3. **P1 — Local Loopback Keyless UX Option**: Allow empty API keys strictly when `CloudProviderConfig.isLoopbackHost(host)` is `true` so local Ollama/LM Studio/vLLM players do not need to enter a fake `"ollama"` key to pair `$0` local inference with Route B public wiki lookup.

### 6.2 Consolidated `UNKNOWN` Register (Cannot Verify Without Live Authenticated Calls)
1. **Per-account entitlements & live rate limits (RPM/TPM/QPS)**: Exact quotas for any player's OpenAI, DeepSeek, OpenRouter, Gemini, Anthropic, xAI, DashScope, Zhipu, Moonshot, Volcengine, Groq, Tavily, Brave, Exa, or Serper account.
2. **Mid-flight client timeout / cancellation billing**: Whether OpenAI, DeepSeek, OpenRouter, Gemini, Anthropic, xAI, Perplexity, DashScope, Zhipu, Moonshot, or Volcengine waive charges when Aria aborts at `timeoutMs=28s` after a server-side search already executed.
3. **Unverified secondary / console-gated pricing tiers (`PARTIAL_UNKNOWN` in CSV)**: DashScope `agent`/`agent_max` exact search surcharges; Zhipu `api.z.ai` international USD search rates; Moonshot international `$0.005/call` & `/v1/tools/{search,fetch}` official confirmation; Volcengine Ark full Doubao Search Custom console rate table; Ollama Cloud exact free-tier query cap & per-query credit deduction.
4. **Exact raw JSON citation field paths & edge behavior**: DeepSeek `deepseek_web_search` citation JSON on OpenAI-compat `/chat/completions`; xAI `/v1/responses` citation schema; DashScope `/compatible-mode/v1` `enable_source` payload path; Moonshot `$web_search` citation schema; Gemini `v1beta/openai` raw JSON `extra_body.tools` behavior on text models; whether Minecraft's non-HTML GUI satisfies Google's `searchEntryPoint` ToS.
5. **Deprecation sunset windows**: OpenRouter `:online`/`plugins:[{"id":"web"}]` sunset date; Perplexity legacy `/chat/completions` temporary sync-reformulation cutoff date; xAI legacy `search_parameters` cutoff status.
