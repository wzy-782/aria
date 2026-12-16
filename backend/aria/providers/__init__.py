"""Inference provider adapters for Aria (explicit live cloud vs offline fake)."""

from __future__ import annotations

from typing import Literal

import httpx

from aria.providers.fake_provider import (
    CONTEXT_END_MARKER,
    CONTEXT_START_MARKER,
    DeterministicFakeProvider,
)
from aria.providers.model_catalog import (
    MODEL_CATALOG,
    VERIFIED_DATE,
    ModelSpec,
    get_model_spec,
    is_responses_preferred,
    list_verified_models,
)
from aria.providers.openai_compatible import (
    ARIA_REPLY_JSON_SCHEMA,
    PROVABLY_UNBILLED_HTTP_STATUSES,
    AttemptEventCallback,
    AttemptPhase,
    OpenAICompatibleProvider,
    ProviderAttemptEvent,
    ProviderCancelledError,
    ProviderConfigError,
    ProviderError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
)
from aria.providers.openai_responses import OpenAIResponsesProvider
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderPort


def resolve_provider_api_style(config: AriaConfig) -> Literal["responses", "chat_completions"]:
    """Resolve effective OpenAI API style for a validated AriaConfig."""
    if config.provider_api_style == "responses":
        return "responses"
    if config.provider_api_style == "chat_completions":
        return "chat_completions"
    if config.provider_api_style == "auto":
        if is_responses_preferred(config.provider_model):
            return "responses"
        return "chat_completions"
    raise ValueError(f"Unsupported provider_api_style: {config.provider_api_style!r}")


def create_provider(
    config: AriaConfig,
    *,
    transport: httpx.AsyncBaseTransport | None = None,
    on_attempt_event: AttemptEventCallback | None = None,
) -> ProviderPort:
    """Create the explicitly configured provider. Never silently falls back from live to fake."""
    config.validate()
    if config.mode == "fake":
        return DeterministicFakeProvider()
    if config.mode == "live":
        api_style = resolve_provider_api_style(config)
        if api_style == "responses":
            return OpenAIResponsesProvider(
                config,
                transport=transport,
                on_attempt_event=on_attempt_event,
            )
        return OpenAICompatibleProvider(
            config,
            transport=transport,
            on_attempt_event=on_attempt_event,
        )
    raise ValueError(f"Unsupported ARIA_MODE: {config.mode!r}")


__all__ = [
    "ARIA_REPLY_JSON_SCHEMA",
    "CONTEXT_START_MARKER",
    "CONTEXT_END_MARKER",
    "MODEL_CATALOG",
    "PROVABLY_UNBILLED_HTTP_STATUSES",
    "VERIFIED_DATE",
    "AttemptEventCallback",
    "AttemptPhase",
    "DeterministicFakeProvider",
    "ModelSpec",
    "OpenAICompatibleProvider",
    "OpenAIResponsesProvider",
    "ProviderAttemptEvent",
    "ProviderError",
    "ProviderConfigError",
    "ProviderTimeoutError",
    "ProviderRateLimitError",
    "ProviderCancelledError",
    "ProviderResponseError",
    "create_provider",
    "get_model_spec",
    "is_responses_preferred",
    "list_verified_models",
    "resolve_provider_api_style",
]
