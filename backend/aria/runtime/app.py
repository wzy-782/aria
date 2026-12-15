"""FastAPI application factory implementing Aria Contracts v1.0.0."""

from __future__ import annotations

import inspect
import logging
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from aria.runtime.loop import ConversationRuntime
from aria.runtime.prompt_loader import PromptLoader
from aria.runtime.service import (
    AriaTokenAuthMiddleware,
    MaxBodySizeMiddleware,
    install_redacting_log_filter,
)
from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import MemoryStorePort, PlannerPort, ProviderPort, ToolRegistryPort
from aria.shared.schemas import (
    MAX_REQUEST_BYTES,
    SCHEMA_VERSION,
    ActionResultReport,
    CancellationRequest,
    CancellationResponse,
    CompanionReplyResponse,
    ErrorResponse,
    EventAckResponse,
    EventBatchRequest,
    MemoryResetRequest,
    MemoryScopeRequest,
    PlayerMessageRequest,
)

logger = logging.getLogger("aria.runtime.app")


def create_app(
    config: AriaConfig,
    provider: ProviderPort,
    planner: PlannerPort,
    memory_store: MemoryStorePort,
    tool_registry: ToolRegistryPort,
    *,
    prompt_loader: PromptLoader | None = None,
    turn_timeout_s: float | None = None,
    runtime: ConversationRuntime | None = None,
) -> FastAPI:
    """Create the authenticated, loopback-validated FastAPI app for Aria."""
    config.validate()
    install_redacting_log_filter(config)

    conv_runtime = runtime or ConversationRuntime(
        config=config,
        provider=provider,
        planner=planner,
        memory_store=memory_store,
        tool_registry=tool_registry,
        prompt_loader=prompt_loader,
        turn_timeout_s=turn_timeout_s,
    )

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        memory_store.initialize()
        await tool_registry.startup()
        try:
            yield
        finally:
            try:
                await tool_registry.shutdown()
            except Exception as exc:
                logger.warning("Error during tool_registry shutdown: %s", redact_secrets(str(exc), config.active_secrets()))
            aclose = getattr(provider, "aclose", None)
            if callable(aclose):
                try:
                    res = aclose()
                    if inspect.isawaitable(res):
                        await res
                except Exception as exc:
                    logger.warning("Error during provider close: %s", redact_secrets(str(exc), config.active_secrets()))
            try:
                memory_store.close()
            except Exception as exc:
                logger.warning("Error during memory_store close: %s", redact_secrets(str(exc), config.active_secrets()))

    app = FastAPI(
        title="Aria Companion Runtime",
        version=SCHEMA_VERSION,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        lifespan=lifespan,
    )

    app.state.config = config
    app.state.provider = provider
    app.state.planner = planner
    app.state.memory_store = memory_store
    app.state.tool_registry = tool_registry
    app.state.runtime = conv_runtime

    # Middleware execution order is LIFO: MaxBodySize runs outermost, then Auth.
    app.add_middleware(AriaTokenAuthMiddleware, get_expected_token=lambda: config.auth_token)
    app.add_middleware(MaxBodySizeMiddleware, max_bytes=MAX_REQUEST_BYTES)

    def _safe_error(status_code: int, error_code: str, message: str, *, request_id: str = "") -> JSONResponse:
        safe_msg = redact_secrets(message, config.active_secrets())[:400]
        body = ErrorResponse(
            request_id=request_id,
            error_code=error_code,
            message=safe_msg,
            retryable=False,
        ).model_dump()
        return JSONResponse(status_code=status_code, content=body)

    @app.exception_handler(RequestValidationError)
    async def _validation_exception_handler(_request: Request, exc: RequestValidationError) -> JSONResponse:
        summary = "; ".join(
            f"{'.'.join(str(p) for p in err.get('loc', ()))}: {err.get('msg', 'invalid')}"
            for err in exc.errors()[:4]
        )
        return _safe_error(422, "validation_error", summary or "Request schema validation failed.")

    @app.exception_handler(Exception)
    async def _unhandled_exception_handler(_request: Request, exc: Exception) -> JSONResponse:
        logger.error("Unhandled runtime exception: %s", redact_secrets(str(exc), config.active_secrets()))
        return _safe_error(500, "internal_error", "Internal server error.")

    @app.get("/v1/health")
    async def health() -> dict[str, Any]:
        return {
            "status": "ok",
            "schema_version": SCHEMA_VERSION,
            "mode": provider.mode,
            "provider_name": provider.provider_name,
            "mcp_status": tool_registry.status(),
        }

    @app.post("/v1/turns", response_model=CompanionReplyResponse)
    async def post_turn(payload: PlayerMessageRequest) -> CompanionReplyResponse:
        return await conv_runtime.handle_turn(payload)

    @app.post("/v1/turns/{request_id}/cancel", response_model=CancellationResponse)
    async def post_cancel(request_id: str, payload: CancellationRequest) -> CancellationResponse | JSONResponse:
        if payload.request_id != request_id:
            return _safe_error(
                400,
                "request_id_mismatch",
                "Path request_id must match request body request_id.",
                request_id=request_id,
            )
        return conv_runtime.cancel_turn(payload)

    @app.post("/v1/events", response_model=EventAckResponse)
    async def post_events(payload: EventBatchRequest) -> EventAckResponse | JSONResponse:
        try:
            return await conv_runtime.handle_events(payload)
        except ValueError as exc:
            return _safe_error(400, "invalid_event_batch", str(exc))

    @app.post("/v1/actions/result")
    async def post_action_result(payload: ActionResultReport) -> dict[str, bool]:
        return conv_runtime.handle_action_result(payload)

    @app.post("/v1/memory/export")
    async def post_memory_export(payload: MemoryScopeRequest) -> dict[str, Any]:
        return conv_runtime.export_memory(payload)

    @app.post("/v1/memory/reset", response_model=None)
    async def post_memory_reset(payload: MemoryResetRequest) -> dict[str, Any] | JSONResponse:
        try:
            return conv_runtime.reset_memory(payload)
        except ValueError as exc:
            return _safe_error(400, "reset_confirmation_required", str(exc))

    return app
