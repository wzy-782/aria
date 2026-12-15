"""Inference provider adapters for Aria (explicit live cloud vs offline fake)."""

from __future__ import annotations

from aria.providers.fake_provider import (
    CONTEXT_END_MARKER,
    CONTEXT_START_MARKER,
    DeterministicFakeProvider,
)
from aria.providers.openai_compatible import (
    OpenAICompatibleProvider,
    ProviderCancelledError,
    ProviderConfigError,
    ProviderError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
)
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderPort


def create_provider(config: AriaConfig) -> ProviderPort:
    """Create the explicitly configured provider. Never silently falls back from live to fake."""
    config.validate()
    if config.mode == "fake":
        return DeterministicFakeProvider()
    if config.mode == "live":
        return OpenAICompatibleProvider(config)
    raise ValueError(f"Unsupported ARIA_MODE: {config.mode!r}")


__all__ = [
    "CONTEXT_START_MARKER",
    "CONTEXT_END_MARKER",
    "DeterministicFakeProvider",
    "OpenAICompatibleProvider",
    "ProviderError",
    "ProviderConfigError",
    "ProviderTimeoutError",
    "ProviderRateLimitError",
    "ProviderCancelledError",
    "ProviderResponseError",
    "create_provider",
]
