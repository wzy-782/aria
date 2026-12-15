"""OpenAI-compatible cloud inference provider using async httpx."""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any, Coroutine, Literal, TypeVar

import httpx

from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import ProviderMessage, ProviderResponse, ProviderToolCall
from aria.shared.schemas import ToolSpec, UsageStats

logger = logging.getLogger("aria.providers.openai_compatible")

_T = TypeVar("_T")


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
    ) -> None:
        self._config = config
        self._transport = transport
        self._client = client
        self._owns_client = client is None
        self._retry_backoff_base_s = max(0.0, retry_backoff_base_s)

    @property
    def mode(self) -> Literal["live", "fake"]:
        return "live"

    @property
    def provider_name(self) -> str:
        return f"openai_compatible:{self._config.provider_model}"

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

    def _parse_response(self, response: httpx.Response) -> ProviderResponse:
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
            prompt_tokens = raw_usage.get("prompt_tokens")
            completion_tokens = raw_usage.get("completion_tokens")
            total_tokens = raw_usage.get("total_tokens")
            has_any = any(
                isinstance(v, int) and not isinstance(v, bool) and v >= 0
                for v in (prompt_tokens, completion_tokens, total_tokens)
            )
            if has_any:
                usage = UsageStats(
                    prompt_tokens=prompt_tokens if isinstance(prompt_tokens, int) and prompt_tokens >= 0 else None,
                    completion_tokens=(
                        completion_tokens
                        if isinstance(completion_tokens, int) and completion_tokens >= 0
                        else None
                    ),
                    total_tokens=total_tokens if isinstance(total_tokens, int) and total_tokens >= 0 else None,
                    tool_calls=0,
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

        url = f"{self._config.provider_base_url.rstrip('/')}/chat/completions"
        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        }
        body: dict[str, Any] = {
            "model": self._config.provider_model,
            "messages": self._serialize_messages(messages),
            "max_tokens": max(1, int(max_output_tokens)),
            "temperature": 0.3,
        }
        if tools:
            body["tools"] = self._serialize_tools(tools)
            body["tool_choice"] = "auto"

        client = self._get_client()
        deadline = time.monotonic() + max(0.01, timeout_s)
        max_attempts = max(1, self._config.max_retries + 1)

        last_error: ProviderError | None = None
        for attempt in range(max_attempts):
            if cancel_event is not None and cancel_event.is_set():
                raise ProviderCancelledError()

            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise ProviderTimeoutError("Provider request exceeded turn deadline.")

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
            except ProviderCancelledError:
                raise
            except ProviderTimeoutError:
                raise
            except httpx.TimeoutException as exc:
                last_error = ProviderTimeoutError(self._redact(f"Provider HTTP timeout: {exc}"))
                logger.warning("Provider timeout on attempt %d/%d", attempt + 1, max_attempts)
                if attempt + 1 < max_attempts:
                    backoff = min(self._retry_backoff_base_s * (2**attempt), max(0.0, deadline - time.monotonic()))
                    if backoff < deadline - time.monotonic():
                        await _sleep_cancellable(backoff, cancel_event)
                        continue
                raise last_error from exc
            except httpx.HTTPError as exc:
                safe_msg = self._redact(f"Provider transport error: {exc}")
                last_error = ProviderResponseError(safe_msg, code="provider_transport_error", retryable=True)
                logger.warning("Provider transport error on attempt %d/%d: %s", attempt + 1, max_attempts, safe_msg)
                if attempt + 1 < max_attempts:
                    backoff = min(self._retry_backoff_base_s * (2**attempt), max(0.0, deadline - time.monotonic()))
                    await _sleep_cancellable(backoff, cancel_event)
                    continue
                raise last_error from exc

            if response.status_code == 200:
                return self._parse_response(response)

            snippet = self._redact((response.text or "")[:200]).replace("\n", " ")
            if response.status_code == 429:
                last_error = ProviderRateLimitError(
                    self._redact(f"Provider returned HTTP 429: {snippet}")
                )
                logger.warning("Provider rate limited (429) on attempt %d/%d", attempt + 1, max_attempts)
                if attempt + 1 < max_attempts:
                    delay = self._parse_retry_after(response, attempt)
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
                logger.warning(
                    "Provider HTTP %d on attempt %d/%d",
                    response.status_code,
                    attempt + 1,
                    max_attempts,
                )
                if attempt + 1 < max_attempts:
                    delay = self._parse_retry_after(response, attempt)
                    rem_after = deadline - time.monotonic()
                    if delay < rem_after:
                        await _sleep_cancellable(delay, cancel_event)
                        continue
                raise last_error

            if response.status_code in (401, 403):
                raise ProviderResponseError(
                    self._redact(f"Provider authentication failed (HTTP {response.status_code})."),
                    code="provider_auth_error",
                    retryable=False,
                    status_code=response.status_code,
                )

            raise ProviderResponseError(
                self._redact(f"Provider rejected request (HTTP {response.status_code}): {snippet}"),
                code="provider_http_error",
                retryable=False,
                status_code=response.status_code,
            )

        assert last_error is not None
        raise last_error
