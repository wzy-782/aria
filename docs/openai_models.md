# OpenAI Target Models & API Integration Reference (`docs/openai_models.md`)

> **Historical Note (2026-12-20)**: This document reflects the `2026-12-15` audit written for the legacy Python sidecar. `backend/aria/providers/model_catalog.py`, `OpenAIResponsesProvider`, and `aria.budget` were removed during the pure-Java NeoForge `1.21.1` migration (PR #25) and remain available only in Git history. For the current pure-Java provider behavior, see [`OpenAiCompatibleCloudProvider.java`](../mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java) and [`docs/integrations.md` §9](integrations.md#9-wave-3c-openai-compatible-chat-completions-protocol-update). The current Java runtime uses `POST {baseUrl}/chat/completions` (default OpenAI model `gpt-6-luna`, `max_completion_tokens`, `reasoning_effort`, and at most one targeted HTTP `400` parameter-compatibility retry) and emits no native `tools`, `tool_choice`, `temperature`, or `top_p` fields (tool calls use prompt-level JSON `tool_requests`); `/v1/responses` is not currently implemented in Java. The historical pricing and reference tables below are retained unchanged for provenance.

- **Verification Date**: `2026-12-15`
- **Owner**: `@provider` (OpenAI Integration Engineer)
- **Historical Code Source of Truth (removed in PR #25)**: `backend/aria/providers/model_catalog.py` (replaced in pure Java by [`OpenAiCompatibleCloudProvider.java`](../mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java))
- **Live Execution Status**: **Zero paid live API calls executed during documentation audit** (`ARIA_LLM_API_KEY` unset; all provider tests use mocked `httpx.MockTransport`).

This document strictly distinguishes **Documented (Official OpenAI Docs)** facts from **Simulated / Mock-Verified** provider behavior and **Unverified / Live-Dependent** boundaries.

---

## 1. Audited Target Models Summary (Documented — Verified `2026-12-15`)

Primary documentation sources consulted on `2026-12-15`:
- OpenAI API Pricing: <https://openai.com/api/pricing>
- OpenAI Platform Models Reference: <https://platform.openai.com/docs/models>
- OpenAI Responses API Reference: <https://platform.openai.com/docs/api-reference/responses>
- OpenAI Reasoning Models Guide: <https://platform.openai.com/docs/guides/reasoning>

### 1.1 Standard Tier Pricing (Per 1,000,000 Tokens, Short Context `<= 272,000` Input Tokens)

| Model | API Model ID | Context Window | Max Output Tokens | Input ($/1M) | Cached Input ($/1M) | Output ($/1M) | Cache Discount | Long-Context (`>272K` Input) |
|---|---|---:|---:|---:|---:|---:|---:|---|
| **GPT-6 Luna** | `gpt-6-luna` | `1,050,000` | `128,000` | **$0.10** | **$0.01** | **$0.50** | 90% off input (10% rate) | `$0.20` in / `$0.02` cached / `$0.75` out (`2x` in, `1.5x` out) |
| **GPT-6.1 Terra** | `gpt-6.1-terra` | `1,050,000` | `128,000` | **$1.00** | **$0.05** | **$5.00** | 95% off input (5% rate) | `$2.00` in / `$0.10` cached / `$7.50` out (`2x` in, `1.5x` out) |
| **GPT-6.2 Sol** | `gpt-6.2-sol` | `1,050,000` | `128,000` | **$2.00** | **$0.10** | **$10.00** | 95% off input (5% rate) | `$4.00` in / `$0.20` cached / `$15.00` out (`2x` in, `1.5x` out) |

**Documented Billing & Cache Rules**:
1. **Long-Context Cliff (`> 272,000` input tokens)**: When a request exceeds `272,000` input tokens, the long-context multiplier (`2.0x` input & cached input, `1.5x` output) applies to the **entire request**, not only the tokens above 272K. (Aria's default context budget `max_context_chars=18,000` stays far below 272K, but `ModelSpec.compute_cost_usd` enforces this cliff automatically.)
2. **Cached Input Tokens**: `input_tokens_details.cached_tokens` (Responses API) / `prompt_tokens_details.cached_tokens` (Chat Completions) is a **subset** of total `input_tokens` / `prompt_tokens`. Uncached input tokens equal `input_tokens - cached_tokens`.
3. **Reasoning Tokens (No Double-Counting)**: `output_tokens_details.reasoning_tokens` (Responses API) / `completion_tokens_details.reasoning_tokens` (Chat Completions) are **already counted inside `output_tokens` / `completion_tokens`** and billed at the standard output token rate. Aria accounts `reasoning_tokens` in `UsageStats.reasoning_tokens` for observability and **never** adds them on top of `completion_tokens` when calculating cost.
4. **Optional Prompt Cache Write & Non-Standard Processing Tiers (Informational Only)**:
   - Documented cache-write retention rates (30m / 12h per 1M tokens): `gpt-6-luna` `$0.125 / $0.25`, `gpt-6.1-terra` `$1.25 / $2.50`, `gpt-6.2-sol` `$2.50 / $5.00`.
   - Batch / Flex asynchronous processing is documented at ~50% off Standard rates; Priority/Fast processing is `2x` Standard (`gpt-6.2-sol` Ultrafast is `3x` promotional through 2027-02-28). Aria's live interactive companion and budget controller exclusively use **Standard tier** synchronous pricing.
5. **Fail-Closed Pricing Policy**: `get_model_spec(model_id)` returns `None` for any model ID not audited in `MODEL_CATALOG`. `aria.budget` refuses paid calls (`PricingUnknownError`) rather than guessing prices.

---

## 2. Supported APIs & Parameter Compatibility (Documented)

| Capability / Parameter | `gpt-6-luna` | `gpt-6.1-terra` | `gpt-6.2-sol` | Aria Implementation (`OpenAIResponsesProvider`) |
|---|---|---|---|---|
| **Preferred API** | Responses API (`POST /v1/responses`) | Responses API (`POST /v1/responses`) | Responses API (`POST /v1/responses`) | `create_provider()` with `provider_api_style="auto"` selects `OpenAIResponsesProvider` |
| **Chat Completions (`POST /v1/chat/completions`)** | Supported (tool calling requires `reasoning_effort="none"`) | Supported (tool calling requires `reasoning_effort="none"`) | Supported (cannot combine tools + reasoning on Chat Completions) | Preserved via `OpenAICompatibleProvider` (`provider_api_style="chat_completions"`) |
| **Supported `reasoning.effort` values** | `none`, `low`, `medium` *(default)*, `high`, `xhigh`, `max` | `none`, `low`, `medium` *(default)*, `high`, `xhigh`, `max` | `low`, `medium` *(default)*, `high`, `xhigh`, `max` (**`none` rejected!**) | Sent as `"reasoning": {"effort": ...}` when configured; fails fast with `ProviderConfigError` if `"none"` is requested on `gpt-6.2-sol` |
| **Sampling `temperature` / `top_p`** | Supported **only** when `reasoning.effort="none"`; omit otherwise | Supported **only** when `reasoning.effort="none"`; omit otherwise | **Not supported** (reasoning always active); always omit | Automatically omitted whenever effective reasoning effort is not `"none"` (including default `"medium"`) |
| **Max output parameter** | `max_output_tokens` (Responses) / `max_completion_tokens` (Chat) | `max_output_tokens` (Responses) / `max_completion_tokens` (Chat) | `max_output_tokens` (Responses) / `max_completion_tokens` (Chat) | Sent as `max_output_tokens` on `/v1/responses`; `max_completion_tokens` for GPT-6/reasoning models on `/v1/chat/completions` (preserving legacy `max_tokens` for non-reasoning/third-party models). Note: this cap includes reasoning tokens, so low defaults like `450` may truncate reasoning replies with `status="incomplete"` unless raised. |
| **Function Calling** | Flat Responses tool schema + `function_call` / `function_call_output` items | Flat Responses tool schema + `function_call` / `function_call_output` items | Flat Responses tool schema + `function_call` / `function_call_output` items | Full multi-turn tool loop preserving `call_id` pairing across `ProviderMessage` turns |
| **Structured Outputs** | `text.format` (`json_schema` strict / `json_object`) | `text.format` (`json_schema` strict / `json_object`) | `text.format` (`json_schema` strict / `json_object`) | Enabled via `config.provider_structured_output=True`; compatible alongside function tools |
| **Private Chain-of-Thought Protection** | Never request `reasoning.summary` | Never request `reasoning.summary` | Never request `reasoning.summary` | `reasoning` payload never includes `"summary"`; `output` items of `type="reasoning"` are ignored for dialogue; only numeric `reasoning_tokens` is recorded |

---

## 3. Wire Format Reference (Responses API vs Chat Completions)

### 3.1 Responses API (`POST {base_url}/responses`)
- **Tools**: Flat objects `{"type": "function", "name": "...", "description": "...", "parameters": {...}, "strict": false}` (unlike Chat Completions' nested `{"type": "function", "function": {...}}`). Explicit `"strict": false` prevents OpenAI Responses API strict-mode 400 rejections on Aria/McInsight tools that declare optional parameters outside `required`.
- **Input items**:
  - `role="system"` -> `{"type": "message", "role": "developer", "content": "..."}` (or `instructions` / `developer` message; Aria sends `developer` messages in `input` so multi-turn/mid-turn system reminders such as tool-cap notices remain ordered identically to Chat Completions).
  - `role="user"` -> `{"type": "message", "role": "user", "content": "..."}`
  - `role="assistant"` (plain text) -> `{"type": "message", "role": "assistant", "content": "..."}`
  - `role="assistant"` (with `tool_calls`) -> optional assistant message (if non-empty text) followed by `{"type": "function_call", "call_id": "...", "name": "...", "arguments": "{...}"}` items.
  - `role="tool"` -> `{"type": "function_call_output", "call_id": "...", "output": "..."}`
- **Structured Outputs (`config.provider_structured_output=True`)**:
  - Sends `text.format` with `type: "json_schema"`, `name: "aria_companion_reply"`, `strict: true`, covering Aria's contract fields (`dialogue`, `overhead_bubble`, `action`, `proposed_goal_changes`, `cited_evidence_ids`, `missing_facts`, `reconsider_when`, `choose_silence`), without blocking function calls (`tool_choice: "auto"`).
- **Usage Mapping**:
  - `usage.input_tokens` -> `UsageStats.prompt_tokens`
  - `usage.output_tokens` -> `UsageStats.completion_tokens`
  - `usage.total_tokens` -> `UsageStats.total_tokens` (derived as `input + output` if omitted by server while both are present)
  - `usage.input_tokens_details.cached_tokens` -> `UsageStats.cached_input_tokens`
  - `usage.output_tokens_details.reasoning_tokens` -> `UsageStats.reasoning_tokens`
  - `inference_requests=1`, `retry_count=<retries before success>`, `provider_reported=True`

### 3.2 Chat Completions API (`POST {base_url}/chat/completions`)
- Preserved 100% for backward compatibility with third-party OpenAI-compatible endpoints, legacy models (`gpt-4.1-mini`), and existing runtime tests.
- Upgraded `UsageStats` parsing to also capture `prompt_tokens_details.cached_tokens`, `completion_tokens_details.reasoning_tokens`, `inference_requests=1`, and `retry_count`.

---

## 4. Explicit Unverified / Live-Dependent Boundaries

The following behaviors are **NOT** live-verified because `ARIA_LLM_API_KEY` is unset and zero paid API calls were executed:
1. **Account-level model entitlement & rate limits (RPM/TPM/tier)**: Availability of `gpt-6-luna`, `gpt-6.1-terra`, and `gpt-6.2-sol` on a specific OpenAI organization/project key and exact per-account rate limits cannot be verified without a live authenticated call.
2. **Real-world prompt cache hit rate & latency**: Actual `cached_tokens` hit ratios, `reasoning_tokens` distributions under Aria's prompts, and real P50/P90/P95 latencies can only be measured during an authorized live run.
3. **Dated snapshot IDs**: Only canonical un-dated model IDs (`gpt-6-luna`, `gpt-6.1-terra`, `gpt-6.2-sol`) are registered in `MODEL_CATALOG`. Dated snapshot aliases must be explicitly audited and added before paid use.
4. **Live JSON schema strict-mode edge cases with concurrent tools**: Verified via mocked `httpx.MockTransport` tests against documented OpenAI Responses API schemas; final wire validation against live OpenAI servers occurs on Stage 1 smoke validation when `ARIA_LLM_API_KEY` is supplied.
