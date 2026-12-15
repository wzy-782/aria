"""Loopback HTTP security middlewares, secret-redacting logging, and Uvicorn runner."""

from __future__ import annotations

import hmac
import json
import logging
from typing import Any, Callable

import uvicorn

from aria.shared.config import AriaConfig, is_loopback_host, redact_secrets
from aria.shared.schemas import MAX_REQUEST_BYTES, ErrorResponse

logger = logging.getLogger("aria.runtime.service")


class SecretRedactingFilter(logging.Filter):
    """Logging filter that strips API keys, bearer tokens, and X-Aria-Token values."""

    def __init__(self, get_secrets: Callable[[], list[str]]) -> None:
        super().__init__()
        self._get_secrets = get_secrets

    def filter(self, record: logging.LogRecord) -> bool:
        secrets_list = self._get_secrets()
        try:
            rendered = record.getMessage()
        except Exception:
            rendered = str(record.msg)
        record.msg = redact_secrets(rendered, secrets_list)
        record.args = ()
        if record.exc_text:
            record.exc_text = redact_secrets(record.exc_text, secrets_list)
        return True


def install_redacting_log_filter(
    config: AriaConfig,
    logger_names: tuple[str, ...] = ("aria", "uvicorn", "uvicorn.error", "uvicorn.access"),
) -> SecretRedactingFilter:
    """Attach a secret-redacting filter to Aria and Uvicorn loggers (idempotent per filter)."""
    redactor = SecretRedactingFilter(config.active_secrets)
    for name in logger_names:
        target = logging.getLogger(name)
        target.filters = [f for f in target.filters if not isinstance(f, SecretRedactingFilter)]
        target.addFilter(redactor)
    return redactor


async def _send_error_json(
    send: Any,
    *,
    status_code: int,
    error_code: str,
    message: str,
    retryable: bool = False,
) -> None:
    payload = ErrorResponse(
        error_code=error_code,
        message=message[:400],
        retryable=retryable,
    ).model_dump()
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    await send(
        {
            "type": "http.response.start",
            "status": status_code,
            "headers": [
                (b"content-type", b"application/json; charset=utf-8"),
                (b"content-length", str(len(body)).encode("ascii")),
            ],
        }
    )
    await send({"type": "http.response.body", "body": body, "more_body": False})


class MaxBodySizeMiddleware:
    """Pure ASGI middleware enforcing the 262,144-byte max request body limit (HTTP 413)."""

    def __init__(self, app: Any, *, max_bytes: int = MAX_REQUEST_BYTES) -> None:
        self._app = app
        self._max_bytes = max_bytes

    async def __call__(self, scope: dict[str, Any], receive: Any, send: Any) -> None:
        if scope.get("type") != "http":
            await self._app(scope, receive, send)
            return

        for raw_key, raw_val in scope.get("headers", []):
            if raw_key.lower() == b"content-length":
                try:
                    declared = int(raw_val.decode("ascii").strip())
                except ValueError:
                    await _send_error_json(
                        send,
                        status_code=400,
                        error_code="invalid_content_length",
                        message="Invalid Content-Length header.",
                    )
                    return
                if declared > self._max_bytes:
                    await _send_error_json(
                        send,
                        status_code=413,
                        error_code="payload_too_large",
                        message=f"Request body exceeds maximum allowed size ({self._max_bytes} bytes).",
                    )
                    return

        method = scope.get("method", "GET").upper()
        if method in ("GET", "HEAD", "OPTIONS", "DELETE"):
            await self._app(scope, receive, send)
            return

        chunks: list[bytes] = []
        total = 0
        more_body = True
        while more_body:
            message = await receive()
            msg_type = message.get("type")
            if msg_type == "http.disconnect":
                return
            if msg_type != "http.request":
                break
            chunk = message.get("body", b"")
            if chunk:
                total += len(chunk)
                if total > self._max_bytes:
                    await _send_error_json(
                        send,
                        status_code=413,
                        error_code="payload_too_large",
                        message=f"Request body exceeds maximum allowed size ({self._max_bytes} bytes).",
                    )
                    return
                chunks.append(chunk)
            more_body = bool(message.get("more_body", False))

        buffered = b"".join(chunks)
        sent_body = False

        async def replay_receive() -> dict[str, Any]:
            nonlocal sent_body
            if not sent_body:
                sent_body = True
                return {"type": "http.request", "body": buffered, "more_body": False}
            return await receive()

        await self._app(scope, replay_receive, send)


class AriaTokenAuthMiddleware:
    """Constant-time X-Aria-Token auth middleware for all /v1/* routes except GET /v1/health."""

    def __init__(self, app: Any, *, get_expected_token: Callable[[], str]) -> None:
        self._app = app
        self._get_expected_token = get_expected_token

    async def __call__(self, scope: dict[str, Any], receive: Any, send: Any) -> None:
        if scope.get("type") != "http":
            await self._app(scope, receive, send)
            return

        path = scope.get("path", "")
        method = scope.get("method", "GET").upper()
        if path == "/v1/health" and method == "GET":
            await self._app(scope, receive, send)
            return

        if path == "/v1" or path.startswith("/v1/"):
            expected = self._get_expected_token()
            provided = ""
            for raw_key, raw_val in scope.get("headers", []):
                if raw_key.lower() == b"x-aria-token":
                    provided = raw_val.decode("latin-1").strip()
                    break

            if not expected or not provided or not hmac.compare_digest(provided, expected):
                logger.warning("Rejected unauthenticated request to %s %s", method, path)
                await _send_error_json(
                    send,
                    status_code=401,
                    error_code="unauthorized",
                    message="Missing or invalid X-Aria-Token header.",
                )
                return

        await self._app(scope, receive, send)


def run_server(config: AriaConfig, app: Any) -> None:
    """Validate loopback binding and run the FastAPI application via Uvicorn."""
    config.validate()
    if not is_loopback_host(config.host):
        raise ValueError(f"Refusing non-loopback host bind: {config.host!r}")
    install_redacting_log_filter(config)
    logger.info(
        "Starting Aria backend on %s:%d (mode=%s)",
        config.host,
        config.port,
        config.mode,
    )
    uvicorn.run(
        app,
        host=config.host,
        port=config.port,
        log_level="info",
        access_log=False,
    )
