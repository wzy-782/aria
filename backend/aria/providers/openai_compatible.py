"""OpenAI-compatible cloud inference provider using async httpx."""

from __future__ import annotations

import asyncio
import inspect
import json
import logging
import time
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any, Coroutine, Literal, TypeVar
from urllib.parse import urlsplit, urlunsplit

import httpx

from aria.providers.model_catalog import get_model_spec, is_responses_preferred
from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import ProviderMessage, ProviderResponse, ProviderToolCall
from aria.shared.schemas import ToolSpec, UsageStats

logger = logging.getLogger("aria.providers.openai_compatible")

_T = TypeVar("_T")

AttemptPhase = Literal[
    "before_send",
    "response_ok",
    "parse_error",
    "http_error",
    "timeout",
    "transport_error",
    "cancelled",
]

PROVABLY_UNBILLED_HTTP_STATUSES = frozenset({400, 401, 403, 404, 405, 422, 429})

# Strict JSON Schema aligned with aria.runtime.loop.parse_model_draft and OUTPUT_AND_SAFETY_POLICY.
# Intentionally contains ZERO private chain-of-thought / reasoning fields.
ARIA_REPLY_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "dialogue": {"type": "string"},
        "overhead_bubble": {"type": ["string", "null"]},
        "action": {
            "type": "object",
            "properties": {
                "type": {
                    "type": "string",
                    "enum": ["NONE", "FOLLOW", "STAY", "LOOK_AT_PLAYER"],
                },
                "reason": {"type": "string"},
            },
            "required": ["type", "reason"],
            "additionalProperties": False,
        },
        "proposed_goal_changes": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "title": {"type": "string"},
                    "target_status": {
                        "type": "string",
                        "enum": ["proposed", "accepted", "paused", "completed", "rejected"],
                    },
                    "reason": {"type": "string"},
                    "constraints": {"type": "array", "items": {"type": "string"}},
                    "evidence_ids": {"type": "array", "items": {"type": "string"}},
                },
                "required": ["title", "target_status", "reason", "constraints", "evidence_ids"],
                "additionalProperties": False,
            },
        },
        "cited_evidence_ids": {"type": "array", "items": {"type": "string"}},
        "missing_facts": {"type": "array", "items": {"type": "string"}},
        "reconsider_when": {"type": "array", "items": {"type": "string"}},
        "choose_silence": {"type": "boolean"},
    },
    "required": [
        "dialogue",
        "overhead_bubble",
        "action",
        "proposed_goal_changes",
        "cited_evidence_ids",
        "missing_facts",
        "reconsider_when",
        "choose_silence",
    ],
    "additionalProperties": False,
}


@dataclass(frozen=True, slots=True)
class ProviderAttemptEvent:
    """Telemetry and budget-guard hook payload emitted for every HTTP inference attempt."""

    phase: AttemptPhase
    attempt: int
    max_attempts: int
    model: str
    api_style: Literal["responses", "chat_completions"]
    endpoint_url: str
    request_body: dict[str, Any] | None = None
    max_output_tokens: int = 0
    reasoning_effort: str | None = None
    http_status: int | None = None
    usage: UsageStats | None = None
    latency_ms: float | None = None
    error_code: str | None = None
    error_message: str | None = None
    provably_unbilled: bool = False


AttemptEventCallback = Callable[[ProviderAttemptEvent], Any]


def _non_negative_int(value: Any) -> int | None:
    if isinstance(value, int) and not isinstance(value, bool) and value >= 0:
        return value
    return None


def _collect_callbacks(
    default_cb: AttemptEventCallback | None,
    call_cb: AttemptEventCallback | None,
) -> tuple[AttemptEventCallback, ...]:
    callbacks: list[AttemptEventCallback] = []
    if default_cb is not None:
        callbacks.append(default_cb)
    if call_cb is not None and call_cb is not default_cb:
        callbacks.append(call_cb)
    return tuple(callbacks)


def _sanitize_endpoint_url(url: str, extra_secrets: list[str] | None = None) -> str:
    """Strip credentials (userinfo), query parameters, and fragments from URLs before telemetry/logging."""
    try:
        parts = urlsplit(url)
        host = parts.hostname or ""
        if ":" in host and not host.startswith("["):
            host = f"[{host}]"
        netloc = f"{host}:{parts.port}" if parts.port is not None else host
        cleaned = urlunsplit((parts.scheme, netloc, parts.path, "", ""))
    except ValueError:
        cleaned = url.split("?", 1)[0].split("#", 1)[0]
    return redact_secrets(cleaned, extra_secrets)


async def _emit_attempt_event(
    callbacks: tuple[AttemptEventCallback, ...],
    event: ProviderAttemptEvent,
) -> None:
    for cb in callbacks:
        result = cb(event)
        if inspect.isawaitable(result):
            await result


async def _emit_attempt_event_shielded(
    callbacks: tuple[AttemptEventCallback, ...],
    event: ProviderAttemptEvent,
) -> None:
    """Emit a terminal attempt event safely even during asyncio.CancelledError unwinding."""
    for cb in callbacks:
        result = cb(event)
        if inspect.isawaitable(result):
            task = asyncio.ensure_future(result)
            try:
                await asyncio.shield(task)
            except asyncio.CancelledError:
                pass


class ProviderError(Exception):
    """Base error raised by inference providers."""

    def __init__(
        self,
        code: str,
        message: str,
        *,
        retryable: bool = False,
        status_code: int | None = None,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.retryable = retryable
        self.status_code = status_code


class ProviderConfigError(ProviderError):
    """Raised when live provider configuration (such as API key) is missing or invalid."""

    def __init__(self, message: str, *, code: str = "missing_api_key") -> None:
        super().__init__(code=code, message=message, retryable=False)


class ProviderTimeoutError(ProviderError):
    """Raised when provider inference exceeds the configured timeout or deadline."""

    def __init__(self, message: str = "Provider request timed out.") -> None:
        super().__init__(code="provider_timeout", message=message, retryable=True)


class ProviderRateLimitError(ProviderError):
    """Raised when provider returns HTTP 429 and retries are exhausted."""

    def __init__(self, message: str = "Provider rate limit exceeded (HTTP 429).") -> None:
        super().__init__(
            code="provider_rate_limited",
            message=message,
            retryable=True,
            status_code=429,
        )


class ProviderCancelledError(ProviderError):
    """Raised when an in-flight provider request is cancelled."""

    def __init__(self, message: str = "Provider request cancelled.") -> None:
        super().__init__(code="cancelled", message=message, retryable=False)


class ProviderResponseError(ProviderError):
    """Raised when provider returns an HTTP error or invalid/malformed payload."""

    def __init__(
        self,
        message: str,
        *,
        code: str = "provider_invalid_response",
        retryable: bool = False,
        status_code: int | None = None,
    ) -> None:
        super().__init__(
            code=code,
            message=message,
            retryable=retryable,
            status_code=status_code,
        )


async def _await_cancellable(
    coro: Coroutine[Any, Any, _T],
    *,
    timeout_s: float,
    cancel_event: asyncio.Event | None,
) -> _T:
    if cancel_event is not None and cancel_event.is_set():
        coro.close()
        raise ProviderCancelledError()
    if timeout_s <= 0:
        coro.close()
        raise ProviderTimeoutError()

    work_task = asyncio.create_task(coro)
    if cancel_event is None:
        try:
            return await asyncio.wait_for(work_task, timeout=timeout_s)
        except asyncio.TimeoutError as exc:
            work_task.cancel()
            await asyncio.gather(work_task, return_exceptions=True)
            raise ProviderTimeoutError() from exc

    cancel_task = asyncio.create_task(cancel_event.wait())
    try:
        done, pending = await asyncio.wait(
            {work_task, cancel_task},
            timeout=timeout_s,
            return_when=asyncio.FIRST_COMPLETED,
        )
        for task in pending:
            task.cancel()
        if pending:
            await asyncio.gather(*pending, return_exceptions=True)

        if cancel_task in done and cancel_event.is_set():
            raise ProviderCancelledError()
        if work_task in done:
            return work_task.result()
        raise ProviderTimeoutError()
    except BaseException:
        for task in (work_task, cancel_task):
            if not task.done():
                task.cancel()
        await asyncio.gather(work_task, cancel_task, return_exceptions=True)
        raise


async def _sleep_cancellable(delay_s: float, cancel_event: asyncio.Event | None) -> None:
    if cancel_event is not None and cancel_event.is_set():
        raise ProviderCancelledError()
    if delay_s <= 0:
        return
    if cancel_event is None:
        await asyncio.sleep(delay_s)
        return
    try:
        await asyncio.wait_for(cancel_event.wait(), timeout=delay_s)
    except asyncio.TimeoutError:
        return
    if cancel_event.is_set():
        raise ProviderCancelledError()


class OpenAICompatibleProvider:
    """Async OpenAI-compatible Chat Completions provider with bounded retries and redaction."""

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
        return f"openai_compatible:{self._config.provider_model}"

    @property
    def api_style(self) -> Literal["chat_completions"]:
        return "chat_completions"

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

    def _serialize_messages(self, messages: list[ProviderMessage]) -> list[dict[str, Any]]:
        serialized: list[dict[str, Any]] = []
        for msg in messages:
            entry: dict[str, Any] = {"role": msg.role}
            if msg.role == "assistant" and msg.tool_calls:
                entry["content"] = msg.content if msg.content else None
                entry["tool_calls"] = msg.tool_calls
            else:
                entry["content"] = msg.content
            if msg.role == "tool":
                if msg.tool_call_id:
                    entry["tool_call_id"] = msg.tool_call_id
                if msg.name:
                    entry["name"] = msg.name
            serialized.append(entry)
        return serialized

    def _serialize_tools(self, tools: list[ToolSpec]) -> list[dict[str, Any]]:
        result: list[dict[str, Any]] = []
        for spec in tools:
            parameters = spec.parameters_schema or {"type": "object", "properties": {}}
            result.append(
                {
                    "type": "function",
                    "function": {
                        "name": spec.name,
                        "description": spec.description,
                        "parameters": parameters,
                    },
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

    def _uses_max_completion_tokens(self) -> bool:
        model = self._config.provider_model
        spec = get_model_spec(model)
        if spec is not None and spec.supports_reasoning:
            return True
        return is_responses_preferred(model)

    def _parse_retry_after(self, response: httpx.Response, attempt: int) -> float:
        raw_header = response.headers.get("retry-after", "").strip()
        if raw_header:
            try:
                parsed = float(raw_header)
                if parsed >= 0:
                    return min(parsed, 5.0)
            except ValueError:
                pass
        return self._retry_backoff_base_s * (2**attempt)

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

        choices = payload.get("choices")
        if not isinstance(choices, list) or not choices or not isinstance(choices[0], dict):
            raise ProviderResponseError(
                "Provider response missing choices[0].",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        choice = choices[0]
        message = choice.get("message")
        if not isinstance(message, dict):
            raise ProviderResponseError(
                "Provider response missing choices[0].message.",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        raw_content = message.get("content")
        if raw_content is None:
            content = ""
        elif isinstance(raw_content, str):
            content = raw_content
        else:
            raise ProviderResponseError(
                "Provider response message.content must be string or null.",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        parsed_tool_calls: list[ProviderToolCall] = []
        raw_tool_calls = message.get("tool_calls") or []
        if not isinstance(raw_tool_calls, list):
            raise ProviderResponseError(
                "Provider response message.tool_calls must be a list.",
                code="provider_invalid_response",
                retryable=False,
                status_code=response.status_code,
            )

        for idx, tc in enumerate(raw_tool_calls):
            if not isinstance(tc, dict):
                raise ProviderResponseError(
                    "Malformed tool_call entry in provider response.",
                    code="provider_invalid_response",
                    retryable=False,
                    status_code=response.status_code,
                )
            func = tc.get("function")
            if not isinstance(func, dict) or not isinstance(func.get("name"), str) or not func["name"].strip():
                raise ProviderResponseError(
                    "Malformed tool_call.function in provider response.",
                    code="provider_invalid_response",
                    retryable=False,
                    status_code=response.status_code,
                )
            raw_args = func.get("arguments", "{}")
            if isinstance(raw_args, str):
                try:
                    args = json.loads(raw_args) if raw_args.strip() else {}
                except json.JSONDecodeError as exc:
                    raise ProviderResponseError(
                        self._redact(f"Malformed JSON in tool call arguments for {func['name']}: {exc}"),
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
            call_id = str(tc.get("id") or f"call_{idx}")
            parsed_tool_calls.append(
                ProviderToolCall(call_id=call_id, name=func["name"].strip(), arguments=args)
            )

        usage: UsageStats | None = None
        raw_usage = payload.get("usage")
        if isinstance(raw_usage, dict):
            prompt_tokens = _non_negative_int(raw_usage.get("prompt_tokens"))
            completion_tokens = _non_negative_int(raw_usage.get("completion_tokens"))
            total_tokens = _non_negative_int(raw_usage.get("total_tokens"))
            if total_tokens is None and prompt_tokens is not None and completion_tokens is not None:
                total_tokens = prompt_tokens + completion_tokens

            prompt_details = raw_usage.get("prompt_tokens_details")
            cached_tokens = (
                _non_negative_int(prompt_details.get("cached_tokens"))
                if isinstance(prompt_details, dict)
                else None
            )

            completion_details = raw_usage.get("completion_tokens_details")
            reasoning_tokens = (
                _non_negative_int(completion_details.get("reasoning_tokens"))
                if isinstance(completion_details, dict)
                else None
            )

            if any(v is not None for v in (prompt_tokens, completion_tokens, total_tokens)):
                usage = UsageStats(
                    prompt_tokens=prompt_tokens,
                    completion_tokens=completion_tokens,
                    total_tokens=total_tokens,
                    cached_input_tokens=cached_tokens,
                    reasoning_tokens=reasoning_tokens,
                    tool_calls=0,
                    inference_requests=1,
                    retry_count=max(0, retry_count),
                    provider_reported=True,
                )

        return ProviderResponse(
            content=content,
            tool_calls=parsed_tool_calls,
            usage=usage,
            raw_model=str(payload.get("model") or self._config.provider_model),
            finish_reason=str(choice.get("finish_reason") or "stop"),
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

        url = f"{self._config.provider_base_url.rstrip('/')}/chat/completions"
        safe_url = _sanitize_endpoint_url(url, self._config.active_secrets())
        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        }
        bounded_max_tokens = max(1, int(max_output_tokens))
        body: dict[str, Any] = {
            "model": self._config.provider_model,
            "messages": self._serialize_messages(messages),
        }
        if self._uses_max_completion_tokens():
            body["max_completion_tokens"] = bounded_max_tokens
        else:
            body["max_tokens"] = bounded_max_tokens
        if self._supports_temperature():
            body["temperature"] = 0.3
        if self._config.provider_reasoning_effort is not None:
            body["reasoning_effort"] = self._config.provider_reasoning_effort
        if self._config.provider_structured_output:
            if self._structured_output_format == "json_object":
                body["response_format"] = {"type": "json_object"}
            else:
                body["response_format"] = {
                    "type": "json_schema",
                    "json_schema": {
                        "name": "aria_companion_reply",
                        "strict": True,
                        "schema": self._structured_output_schema,
                    },
                }
        if tools:
            body["tools"] = self._serialize_tools(tools)
            body["tool_choice"] = "auto"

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
                    api_style="chat_completions",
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
                        api_style="chat_completions",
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
                        api_style="chat_completions",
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
                        api_style="chat_completions",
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
                        api_style="chat_completions",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=last_error.code,
                        error_message=safe_msg,
                        provably_unbilled=False,
                    ),
                )
                logger.warning("Provider timeout on attempt %d/%d", attempt_num, max_attempts)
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
                        api_style="chat_completions",
                        endpoint_url=safe_url,
                        max_output_tokens=bounded_max_tokens,
                        reasoning_effort=self._config.provider_reasoning_effort,
                        latency_ms=(time.monotonic() - t0) * 1000.0,
                        error_code=last_error.code,
                        error_message=safe_msg,
                        provably_unbilled=False,
                    ),
                )
                logger.warning("Provider transport error on attempt %d/%d: %s", attempt_num, max_attempts, safe_msg)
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
                            api_style="chat_completions",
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
                        api_style="chat_completions",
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
                        api_style="chat_completions",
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
                logger.warning("Provider rate limited (429) on attempt %d/%d", attempt_num, max_attempts)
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
                        api_style="chat_completions",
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
                    "Provider HTTP %d on attempt %d/%d",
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
                        api_style="chat_completions",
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
                    api_style="chat_completions",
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
