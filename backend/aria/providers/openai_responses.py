"""OpenAI Responses API (/v1/responses) cloud inference provider using async httpx.

Designed for official OpenAI GPT-6 models (`gpt-6-luna`, `gpt-6.1-terra`, `gpt-6.2-sol`)
and any Responses-API-preferred model, with full support for:
- Flat function tool schemas (`strict: false` for arbitrary optional-arg tool schemas)
- Multi-turn `function_call` / `function_call_output` translation preserving `call_id`
- Structured outputs via `text.format` (`json_schema` / `json_object`) compatible with tools
- Configurable `reasoning.effort` with automatic `temperature` omission when unsupported
- Strict private chain-of-thought exclusion (`reasoning.summary` never requested;
  `output` items of type `"reasoning"` never exposed; only numeric `reasoning_tokens` recorded)
- Accurate token accounting (`input_tokens`, `output_tokens`, `cached_tokens`, `reasoning_tokens`)
  without double-counting `reasoning_tokens`
- Per-attempt telemetry & budget hooks (`on_attempt_event`) covering every retry & follow-up
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any, Literal

import httpx

from aria.providers.model_catalog import get_model_spec, is_responses_preferred
from aria.providers.openai_compatible import (
    ARIA_REPLY_JSON_SCHEMA,
    PROVABLY_UNBILLED_HTTP_STATUSES,
    AttemptEventCallback,
    ProviderAttemptEvent,
    ProviderCancelledError,
    ProviderConfigError,
    ProviderError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
    _await_cancellable,
    _collect_callbacks,
    _emit_attempt_event,
    _emit_attempt_event_shielded,
    _non_negative_int,
    _sanitize_endpoint_url,
    _sleep_cancellable,
)
from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import ProviderMessage, ProviderResponse, ProviderToolCall
from aria.shared.schemas import ToolSpec, UsageStats

logger = logging.getLogger("aria.providers.openai_responses")


class OpenAIResponsesProvider:
    """Async OpenAI Responses API (/v1/responses) provider with bounded retries and redaction."""

    def __init__(
        self,
        config: AriaConfig,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
        client: httpx.AsyncClient | None = None,
        retry_backoff_base_s: float = 0.25,
        on_attempt_event: AttemptEventCallback | None = None,
        structured_output_format: Literal["json_schema", "json_object"] = "json_schema",
        structured_output_schema: dict[str, Any] | None = None,
    ) -> None:
        self._config = config
        self._transport = transport
        self._client = client
        self._owns_client = client is None
        self._retry_backoff_base_s = max(0.0, retry_backoff_base_s)
        self._on_attempt_event = on_attempt_event
        self._structured_output_format = structured_output_format
        self._structured_output_schema = structured_output_schema or ARIA_REPLY_JSON_SCHEMA

    @property
    def mode(self) -> Literal["live", "fake"]:
        return "live"

    @property
    def provider_name(self) -> str:
        return f"openai_responses:{self._config.provider_model}"

    @property
    def api_style(self) -> Literal["responses"]:
        return "responses"

    def _redact(self, text: str) -> str:
        return redact_secrets(text, self._config.active_secrets())

    def _get_client(self) -> httpx.AsyncClient:
        if self._client is None:
            self._client = httpx.AsyncClient(
                transport=self._transport,
                follow_redirects=False,
            )
            self._owns_client = True
        return self._client

    async def aclose(self) -> None:
        if self._client is not None and self._owns_client:
            await self._client.aclose()
            self._client = None

    def _serialize_input_items(self, messages: list[ProviderMessage]) -> list[dict[str, Any]]:
        """Translate Aria ProviderMessage history into OpenAI Responses API `input` items."""
        items: list[dict[str, Any]] = []
        for msg_idx, msg in enumerate(messages):
            if msg.role == "system":
                items.append(
                    {
                        "type": "message",
                        "role": "developer",
                        "content": msg.content,
                    }
                )
                continue

            if msg.role == "user":
                items.append(
                    {
                        "type": "message",
                        "role": "user",
                        "content": msg.content,
                    }
                )
                continue

            if msg.role == "assistant":
                if msg.tool_calls:
                    if msg.content and msg.content.strip():
                        items.append(
                            {
                                "type": "message",
                                "role": "assistant",
                                "content": msg.content,
                            }
                        )
                    for tc_idx, tc in enumerate(msg.tool_calls):
                        if not isinstance(tc, dict):
                            continue
                        func = tc.get("function") if isinstance(tc.get("function"), dict) else {}
                        call_id = str(
                            tc.get("call_id")
                            or tc.get("id")
                            or f"call_{msg_idx}_{tc_idx}"
                        )
                        name = str(func.get("name") or tc.get("name") or "").strip()
                        if not name:
                            continue
                        raw_args = (
                            func.get("arguments")
                            if "arguments" in func
                            else tc.get("arguments", "{}")
                        )
                        if isinstance(raw_args, str):
                            args_str = raw_args if raw_args.strip() else "{}"
                        else:
                            args_str = json.dumps(raw_args if raw_args is not None else {}, ensure_ascii=False)
                        items.append(
                            {
                                "type": "function_call",
                                "call_id": call_id,
                                "name": name,
                                "arguments": args_str,
                            }
                        )
                else:
                    items.append(
                        {
                            "type": "message",
                            "role": "assistant",
                            "content": msg.content,
                        }
                    )
                continue

            if msg.role == "tool":
                items.append(
                    {
                        "type": "function_call_output",
                        "call_id": msg.tool_call_id or "",
                        "output": msg.content,
                    }
                )
                continue

            # Defensive fallback for unexpected roles
            items.append(
                {
                    "type": "message",
                    "role": "user",
                    "content": msg.content,
                }
            )
        return items

    def _serialize_tools(self, tools: list[ToolSpec]) -> list[dict[str, Any]]:
        """Serialize Aria ToolSpec list into flat OpenAI Responses API function tool dicts."""
        result: list[dict[str, Any]] = []
        for spec in tools:
            parameters = spec.parameters_schema or {"type": "object", "properties": {}}
            result.append(
                {
                    "type": "function",
                    "name": spec.name,
                    "description": spec.description,
                    "parameters": parameters,
                    # Explicitly opt out of strict schema normalization so optional-argument
                    # Aria/McInsight tool schemas (not listing every property in required)
                    # are never rejected with HTTP 400 by the Responses API.
                    "strict": False,
                }
            )
        return result

    def _supports_temperature(self) -> bool:
        model = self._config.provider_model
        effort = self._config.provider_reasoning_effort
        spec = get_model_spec(model)
        if spec is not None:
            return spec.supports_temperature(effort)
        if is_responses_preferred(model):
            return effort == "none"
        return effort in (None, "none")

    def _build_request_body(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        max_output_tokens: int,
    ) -> dict[str, Any]:
        bounded_max_tokens = max(1, int(max_output_tokens))
        body: dict[str, Any] = {
            "model": self._config.provider_model,
            "input": self._serialize_input_items(messages),
            "max_output_tokens": bounded_max_tokens,
            "store": False,
        }

        # Configure reasoning effort cleanly; NEVER request reasoning.summary (private CoT guard).
        if self._config.provider_reasoning_effort is not None:
            body["reasoning"] = {"effort": self._config.provider_reasoning_effort}

        # Omit sampling temperature whenever reasoning is enabled / unsupported.
        if self._supports_temperature():
            body["temperature"] = 0.3

        # Structured outputs via text.format without blocking function calls.
        if self._config.provider_structured_output:
            if self._structured_output_format == "json_object":
                body["text"] = {"format": {"type": "json_object"}}
            else:
                body["text"] = {
                    "format": {
                        "type": "json_schema",
                        "name": "aria_companion_reply",
                        "strict": True,
                        "schema": self._structured_output_schema,
                    }
                }

        if tools:
            body["tools"] = self._serialize_tools(tools)
            body["tool_choice"] = "auto"

        return body

    def _parse_retry_after(self, response: httpx.Response, attempt_idx: int) -> float:
        raw_header = response.headers.get("retry-after", "").strip()
        if raw_header:
            try:
                parsed = float(raw_header)
                if parsed >= 0:
                    return min(parsed, 5.0)
            except ValueError:
                pass
        return self._retry_backoff_base_s * (2**attempt_idx)

    def _parse_response(self, response: httpx.Response, *, retry_count: int = 0) -> ProviderResponse:
        try:
            payload = response.json()
        except Exception as exc:
            raise ProviderResponseError(
                self._redact(f"Provider returned invalid JSON body: {exc}"),
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            ) from exc

        if not isinstance(payload, dict):
            raise ProviderResponseError(
                "Provider JSON payload must be an object.",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        # Check top-level API error object inside 200 payload or failed status.
        err_obj = payload.get("error")
        if err_obj is not None:
            err_text = (
                str(err_obj.get("message") or err_obj)
                if isinstance(err_obj, dict)
                else str(err_obj)
            )
            raise ProviderResponseError(
                self._redact(f"Responses API returned error payload: {err_text[:200]}"),
                code="provider_response_error",
                retryable=False,
                status_code=response.status_code,
            )

        raw_status = payload.get("status")
        status = "completed" if raw_status is None else str(raw_status).strip().lower()
        if status not in ("completed", "incomplete"):
            raise ProviderResponseError(
                self._redact(f"Responses API returned non-terminal or failed status={status!r}."),
                code="provider_response_failed",
                retryable=False,
                status_code=response.status_code,
            )

        output_items = payload.get("output")
        if not isinstance(output_items, list):
            raise ProviderResponseError(
                "Provider Responses API payload missing output list.",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        text_parts: list[str] = []
        refusal_parts: list[str] = []
        parsed_tool_calls: list[ProviderToolCall] = []

        for idx, item in enumerate(output_items):
            if not isinstance(item, dict):
                raise ProviderResponseError(
                    "Malformed item in Responses API output list.",
                    code="provider_invalid_response",
                    retryable=False,
                    status_code=response.status_code,
                )

            item_type = str(item.get("type") or "").strip()

            # Private chain-of-thought guard: never extract or expose reasoning item text/summary.
            if item_type == "reasoning":
                continue

            if item_type == "function_call":
                raw_name = item.get("name")
                if not isinstance(raw_name, str) or not raw_name.strip():
                    raise ProviderResponseError(
                        "Malformed function_call item missing name in Responses API output.",
                        code="provider_invalid_response",
                        retryable=False,
                        status_code=response.status_code,
                    )
                raw_args = item.get("arguments", "{}")
                if isinstance(raw_args, str):
                    try:
                        args = json.loads(raw_args) if raw_args.strip() else {}
                    except json.JSONDecodeError as exc:
                        raise ProviderResponseError(
                            self._redact(f"Malformed JSON in tool call arguments for {raw_name}: {exc}"),
                            code="provider_invalid_response",
                            retryable=False,
                            status_code=response.status_code,
                        ) from exc
                elif isinstance(raw_args, dict):
                    args = raw_args
                else:
                    raise ProviderResponseError(
                        "Tool call arguments must be a JSON object.",
                        code="provider_invalid_response",
                        retryable=False,
                        status_code=response.status_code,
                    )
                if not isinstance(args, dict):
                    raise ProviderResponseError(
                        "Tool call arguments JSON must decode to an object.",
                        code="provider_invalid_response",
                        retryable=False,
                        status_code=response.status_code,
                    )
                call_id = str(item.get("call_id") or item.get("id") or f"call_{idx}")
                parsed_tool_calls.append(
                    ProviderToolCall(call_id=call_id, name=raw_name.strip(), arguments=args)
                )
                continue

            if item_type == "message":
                raw_content = item.get("content")
                if raw_content is None:
                    continue
                if isinstance(raw_content, str):
                    text_parts.append(raw_content)
                elif isinstance(raw_content, list):
                    for part in raw_content:
                        if not isinstance(part, dict):
                            raise ProviderResponseError(
                                "Malformed content part in Responses API message item.",
                                code="provider_invalid_response",
                                retryable=False,
                                status_code=response.status_code,
                            )
                        part_type = str(part.get("type") or "")
                        if part_type in ("output_text", "text"):
                            part_text = part.get("text")
                            if isinstance(part_text, str):
                                text_parts.append(part_text)
                            elif part_text is not None:
                                raise ProviderResponseError(
                                    "Responses API output_text.text must be a string.",
                                    code="provider_invalid_response",
                                    retryable=False,
                                    status_code=response.status_code,
                                )
                        elif part_type == "refusal":
                            refusal_text = part.get("refusal")
                            if isinstance(refusal_text, str) and refusal_text.strip():
                                refusal_parts.append(refusal_text.strip())
                else:
                    raise ProviderResponseError(
                        "Responses API message.content must be a list, string, or null.",
                        code="provider_invalid_response",
                        retryable=False,
                        status_code=response.status_code,
                    )
                continue

            # Ignore non-message auxiliary item types safely.

        if not text_parts and isinstance(payload.get("output_text"), str) and payload["output_text"]:
            text_parts.append(payload["output_text"])

        content = "".join(text_parts)
        if not content and not parsed_tool_calls and refusal_parts:
            raise ProviderResponseError(
                self._redact(f"Model refused response: {refusal_parts[0][:160]}"),
                code="provider_refusal",
                retryable=False,
                status_code=response.status_code,
            )

        # Parse token usage accurately.
        # Invariant: output_tokens ALREADY includes reasoning_tokens (never double-counted).
        usage: UsageStats | None = None
        raw_usage = payload.get("usage")
        if isinstance(raw_usage, dict):
            input_tokens = _non_negative_int(raw_usage.get("input_tokens"))
            output_tokens = _non_negative_int(raw_usage.get("output_tokens"))
            total_tokens = _non_negative_int(raw_usage.get("total_tokens"))
            if total_tokens is None and input_tokens is not None and output_tokens is not None:
                total_tokens = input_tokens + output_tokens

            in_details = raw_usage.get("input_tokens_details")
            cached_tokens = (
                _non_negative_int(in_details.get("cached_tokens"))
                if isinstance(in_details, dict)
                else None
            )

            out_details = raw_usage.get("output_tokens_details")
            reasoning_tokens = (
                _non_negative_int(out_details.get("reasoning_tokens"))
                if isinstance(out_details, dict)
                else None
            )

            if any(v is not None for v in (input_tokens, output_tokens, total_tokens)):
                usage = UsageStats(
                    prompt_tokens=input_tokens,
                    completion_tokens=output_tokens,
                    total_tokens=total_tokens,
                    cached_input_tokens=cached_tokens,
                    reasoning_tokens=reasoning_tokens,
                    tool_calls=0,
                    inference_requests=1,
                    retry_count=max(0, retry_count),
                    provider_reported=True,
                )

        if parsed_tool_calls:
            finish_reason = "tool_calls"
        elif status == "incomplete":
            inc = payload.get("incomplete_details")
            inc_reason = str(inc.get("reason") or "").strip() if isinstance(inc, dict) else ""
            finish_reason = f"incomplete:{inc_reason}" if inc_reason else "incomplete"
        elif status == "completed":
            finish_reason = "stop"
        else:
            finish_reason = status

        return ProviderResponse(
            content=content,
            tool_calls=parsed_tool_calls,
            usage=usage,
            raw_model=str(payload.get("model") or self._config.provider_model),
            finish_reason=finish_reason,
        )

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
        on_attempt_event: AttemptEventCallback | None = None,
    ) -> ProviderResponse:
        if cancel_event is not None and cancel_event.is_set():
            raise ProviderCancelledError()

        api_key = self._config.provider_api_key()
        if not api_key:
            env_name = self._config.provider_api_key_env
            msg = (
                f"Live mode requires environment variable {env_name} to be set. "
                "Refusing silent fallback to simulated mode."
            )
            logger.error("%s", self._redact(msg))
            raise ProviderConfigError(msg, code="missing_api_key")

        spec = get_model_spec(self._config.provider_model)
        if spec is not None and self._config.provider_reasoning_effort is not None:
            try:
                spec.validate_reasoning_effort(self._config.provider_reasoning_effort)
            except ValueError as exc:
                raise ProviderConfigError(str(exc), code="invalid_reasoning_effort") from exc

        url = f"{self._config.provider_base_url.rstrip('/')}/responses"
        safe_url = _sanitize_endpoint_url(url, self._config.active_secrets())
        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        }
        bounded_max_tokens = max(1, int(max_output_tokens))
        body = self._build_request_body(messages, tools, max_output_tokens=bounded_max_tokens)

        callbacks = _collect_callbacks(self._on_attempt_event, on_attempt_event)
        client = self._get_client()
        deadline = time.monotonic() + max(0.01, timeout_s)
        max_attempts = max(1, self._config.max_retries + 1)

        last_error: ProviderError | None = None
        for attempt_idx in range(max_attempts):
            attempt_num = attempt_idx + 1
            if cancel_event is not None and cancel_event.is_set():
                raise ProviderCancelledError()

            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise ProviderTimeoutError("Provider request exceeded turn deadline.")

            await _emit_attempt_event(
                callbacks,
                ProviderAttemptEvent(
                    phase="before_send",
                    attempt=attempt_num,
                    max_attempts=max_attempts,
                    model=self._config.provider_model,
                    api_style="responses",
                    endpoint_url=safe_url,
                    request_body=body,
                    max_output_tokens=bounded_max_tokens,
                    reasoning_effort=self._config.provider_reasoning_effort,
                ),
            )

            t0 = time.monotonic()
            try:
                response = await _await_cancellable(
                    client.post(
                        url,
                        headers=headers,
                        json=body,
                        timeout=httpx.Timeout(remaining),
                    ),
                    timeout_s=remaining,
                    cancel_event=cancel_event,
                )
            except asyncio.CancelledError:
                await _emit_attempt_event_shielded(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="cancelled",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code="cancelled",
                        error_message="Provider task cancelled in-flight.",
                        provably_unbilled=False,
                    ),
                )
                raise
            except ProviderCancelledError as exc:
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="cancelled",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=exc.code,
                        error_message=self._redact(exc.message),
                        provably_unbilled=False,
                    ),
                )
                raise
            except ProviderTimeoutError as exc:
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="timeout",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=exc.code,
                        error_message=self._redact(exc.message),
                        provably_unbilled=False,
                    ),
                )
                raise
            except httpx.TimeoutException as exc:
                safe_msg = self._redact(f"Provider HTTP timeout: {exc}")
                last_error = ProviderTimeoutError(safe_msg)
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="timeout",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=last_error.code,
                        error_message=safe_msg,
                        provably_unbilled=False,
                    ),
                )
                logger.warning("Responses provider timeout on attempt %d/%d", attempt_num, max_attempts)
                if attempt_num < max_attempts:
                    backoff = min(
                        self._retry_backoff_base_s * (2**attempt_idx),
                        max(0.0, deadline - time.monotonic()),
                    )
                    if backoff < deadline - time.monotonic():
                        await _sleep_cancellable(backoff, cancel_event)
                        continue
                raise last_error from exc
            except httpx.HTTPError as exc:
                safe_msg = self._redact(f"Provider transport error: {exc}")
                last_error = ProviderResponseError(safe_msg, code="provider_transport_error", retryable=True)
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="transport_error",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=last_error.code,
                        error_message=safe_msg,
                        provably_unbilled=False,
                    ),
                )
                logger.warning(
                    "Responses provider transport error on attempt %d/%d: %s",
                    attempt_num,
                    max_attempts,
                    safe_msg,
                )
                if attempt_num < max_attempts:
                    backoff = min(
                        self._retry_backoff_base_s * (2**attempt_idx),
                        max(0.0, deadline - time.monotonic()),
                    )
                    if backoff < deadline - time.monotonic():
                        await _sleep_cancellable(backoff, cancel_event)
                        continue
                raise last_error from exc

            elapsed_ms = (time.monotonic() - t0) * 1000.0

            if response.status_code == 200:
                try:
                    parsed = self._parse_response(response, retry_count=attempt_idx)
                except ProviderResponseError as exc:
                    await _emit_attempt_event(
                        callbacks,
                        ProviderAttemptEvent(
                            phase="parse_error",
                            attempt=attempt_num,
                            max_attempts=max_attempts,
                            model=self._config.provider_model,
                            api_style="responses",
                            endpoint_url=safe_url,
                            max_output_tokens=bounded_max_tokens,
                            reasoning_effort=self._config.provider_reasoning_effort,
                            http_status=200,
                            latency_ms=elapsed_ms,
                            error_code=exc.code,
                            error_message=self._redact(exc.message),
                            provably_unbilled=False,
                        ),
                    )
                    raise

                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="response_ok",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        http_status=200,
                        usage=parsed.usage,
                        latency_ms=elapsed_ms,
                        provably_unbilled=False,
                    ),
                )
                return parsed

            snippet = self._redact((response.text or "")[:200]).replace("\n", " ")
            provably_unbilled = response.status_code in PROVABLY_UNBILLED_HTTP_STATUSES

            if response.status_code == 429:
                last_error = ProviderRateLimitError(
                    self._redact(f"Provider returned HTTP 429: {snippet}")
                )
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="http_error",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        http_status=429,
                        latency_ms=elapsed_ms,
                        error_code=last_error.code,
                        error_message=last_error.message,
                        provably_unbilled=provably_unbilled,
                    ),
                )
                logger.warning("Responses provider rate limited (429) on attempt %d/%d", attempt_num, max_attempts)
                if attempt_num < max_attempts:
                    delay = self._parse_retry_after(response, attempt_idx)
                    rem_after = deadline - time.monotonic()
                    if delay < rem_after:
                        await _sleep_cancellable(delay, cancel_event)
                        continue
                raise last_error

            if 500 <= response.status_code <= 599:
                last_error = ProviderResponseError(
                    self._redact(f"Provider server error HTTP {response.status_code}: {snippet}"),
                    code="provider_http_error",
                    retryable=True,
                    status_code=response.status_code,
                )
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="http_error",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        http_status=response.status_code,
                        latency_ms=elapsed_ms,
                        error_code=last_error.code,
                        error_message=last_error.message,
                        provably_unbilled=False,
                    ),
                )
                logger.warning(
                    "Responses provider HTTP %d on attempt %d/%d",
                    response.status_code,
                    attempt_num,
                    max_attempts,
                )
                if attempt_num < max_attempts:
                    delay = self._parse_retry_after(response, attempt_idx)
                    rem_after = deadline - time.monotonic()
                    if delay < rem_after:
                        await _sleep_cancellable(delay, cancel_event)
                        continue
                raise last_error

            if response.status_code in (401, 403):
                auth_err = ProviderResponseError(
                    self._redact(f"Provider authentication failed (HTTP {response.status_code})."),
                    code="provider_auth_error",
                    retryable=False,
                    status_code=response.status_code,
                )
                await _emit_attempt_event(
                    callbacks,
                    ProviderAttemptEvent(
                        phase="http_error",
                        attempt=attempt_num,
                        max_attempts=max_attempts,
                        model=self._config.provider_model,
                        api_style="responses",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        http_status=response.status_code,
                        latency_ms=elapsed_ms,
                        error_code=auth_err.code,
                        error_message=auth_err.message,
                        provably_unbilled=True,
                    ),
                )
                raise auth_err

            rej_err = ProviderResponseError(
                self._redact(f"Provider rejected request (HTTP {response.status_code}): {snippet}"),
                code="provider_http_error",
                retryable=False,
                status_code=response.status_code,
            )
            await _emit_attempt_event(
                callbacks,
                ProviderAttemptEvent(
                    phase="http_error",
                    attempt=attempt_num,
                    max_attempts=max_attempts,
                    model=self._config.provider_model,
                    api_style="responses",
                    endpoint_url=safe_url,
                    max_output_tokens=bounded_max_tokens,
                    reasoning_effort=self._config.provider_reasoning_effort,
                    http_status=response.status_code,
                    latency_ms=elapsed_ms,
                    error_code=rej_err.code,
                    error_message=rej_err.message,
                    provably_unbilled=provably_unbilled,
                ),
            )
            raise rej_err

        assert last_error is not None
        raise last_error


__all__ = ["OpenAIResponsesProvider"]
