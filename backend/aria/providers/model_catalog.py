"""Audited OpenAI model specifications and standard API pricing catalog.

All prices and capabilities recorded in ``MODEL_CATALOG`` were verified against
official OpenAI documentation on ``VERIFIED_DATE`` (2026-12-15). See
``docs/openai_models.md`` for full source citations, documented facts, and
explicit unverified boundaries.

Fail-closed rule: ``get_model_spec(model_id)`` returns ``None`` for any model
not present in the audited catalog so callers (especially ``aria.budget``)
never guess pricing for unverified models.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Literal

VERIFIED_DATE = "2026-12-15"

_RESPONSES_PREFERRED_PREFIX_RE = re.compile(r"^(?:gpt-6(?:\.\d+)?|gpt-5(?:\.\d+)?|o[134])(?:$|[-.])")

_OPENAI_OFFICIAL_URLS: tuple[str, ...] = (
    "https://openai.com/api/pricing",
    "https://platform.openai.com/docs/models",
    "https://platform.openai.com/docs/api-reference/responses",
    "https://platform.openai.com/docs/guides/reasoning",
)


@dataclass(frozen=True, slots=True)
class ModelSpec:
    """Verified capability and standard API pricing metadata for an OpenAI model."""

    model_id: str
    display_name: str
    family: str
    verified_date: str
    verification_status: Literal["verified_official"]
    context_window_tokens: int
    max_output_tokens: int
    # Standard tier pricing (USD per 1,000,000 tokens) when input_tokens <= long_context_threshold_tokens
    input_usd_per_1m: float
    cached_input_usd_per_1m: float
    output_usd_per_1m: float
    # Long-context pricing cliff: when input_tokens > threshold, multipliers apply to ENTIRE request
    long_context_threshold_tokens: int | None = 272_000
    long_context_input_multiplier: float = 2.0
    long_context_cached_input_multiplier: float = 2.0
    long_context_output_multiplier: float = 1.5
    # Documented optional prompt cache write pricing (USD per 1M tokens, informational)
    cache_write_30m_usd_per_1m: float | None = None
    cache_write_12h_usd_per_1m: float | None = None
    # API & parameter compatibility
    preferred_api: Literal["responses", "chat_completions"] = "responses"
    supports_responses_api: bool = True
    supports_chat_completions_api: bool = True
    supports_function_calling: bool = True
    supports_structured_outputs: bool = True
    reasoning_tokens_included_in_output: bool = True
    supported_reasoning_efforts: tuple[str, ...] = ()
    default_reasoning_effort: str | None = None
    temperature_supported_when_reasoning_enabled: bool = False
    temperature_supported_when_reasoning_none: bool = True
    chat_completions_tool_calling_requires_reasoning_none: bool = True
    source_urls: tuple[str, ...] = _OPENAI_OFFICIAL_URLS
    notes: str = ""

    @property
    def long_context_input_usd_per_1m(self) -> float:
        return round(self.input_usd_per_1m * self.long_context_input_multiplier, 8)

    @property
    def long_context_cached_input_usd_per_1m(self) -> float:
        return round(self.cached_input_usd_per_1m * self.long_context_cached_input_multiplier, 8)

    @property
    def long_context_output_usd_per_1m(self) -> float:
        return round(self.output_usd_per_1m * self.long_context_output_multiplier, 8)

    @property
    def supports_reasoning(self) -> bool:
        return bool(self.supported_reasoning_efforts)

    @property
    def supports_reasoning_none(self) -> bool:
        return "none" in self.supported_reasoning_efforts

    def effective_reasoning_effort(self, configured_effort: str | None) -> str | None:
        """Resolve effective reasoning effort when omitted (defaults to model default)."""
        if configured_effort is not None:
            return configured_effort.strip().lower()
        return self.default_reasoning_effort

    def validate_reasoning_effort(self, configured_effort: str | None) -> None:
        """Raise ValueError if an explicitly requested reasoning effort is unsupported."""
        if configured_effort is None:
            return
        effort = configured_effort.strip().lower()
        if self.supported_reasoning_efforts and effort not in self.supported_reasoning_efforts:
            supported = ", ".join(self.supported_reasoning_efforts)
            raise ValueError(
                f"Model {self.model_id!r} does not support reasoning.effort={effort!r}; "
                f"supported values: {supported}."
            )

    def supports_temperature(self, configured_effort: str | None = None) -> bool:
        """Return whether sampling ``temperature`` is accepted under the effective reasoning effort."""
        eff = self.effective_reasoning_effort(configured_effort)
        if not self.supports_reasoning or eff is None:
            return True
        if eff == "none":
            return self.temperature_supported_when_reasoning_none and self.supports_reasoning_none
        return self.temperature_supported_when_reasoning_enabled

    def is_long_context(self, input_tokens: int) -> bool:
        return (
            self.long_context_threshold_tokens is not None
            and input_tokens > self.long_context_threshold_tokens
        )

    def compute_cost_usd(
        self,
        *,
        input_tokens: int,
        output_tokens: int,
        cached_input_tokens: int = 0,
    ) -> float:
        """Compute exact Standard-tier USD cost for provider-reported token counts.

        Invariants:
        - ``cached_input_tokens`` is a subset of ``input_tokens`` (billed at cached rate;
          remaining ``input_tokens - cached_input_tokens`` billed at uncached input rate).
        - ``output_tokens`` ALREADY includes ``reasoning_tokens`` per OpenAI billing docs
          (never double-counted).
        - When ``input_tokens > long_context_threshold_tokens`` (272,000), long-context
          multipliers (2.0x input/cached, 1.5x output) apply to the ENTIRE request.
        """
        if input_tokens < 0 or output_tokens < 0 or cached_input_tokens < 0:
            raise ValueError("Token counts must be non-negative.")

        effective_cached = min(cached_input_tokens, input_tokens)
        uncached_input = input_tokens - effective_cached

        if self.is_long_context(input_tokens):
            in_rate = self.long_context_input_usd_per_1m
            cached_rate = self.long_context_cached_input_usd_per_1m
            out_rate = self.long_context_output_usd_per_1m
        else:
            in_rate = self.input_usd_per_1m
            cached_rate = self.cached_input_usd_per_1m
            out_rate = self.output_usd_per_1m

        return (
            (uncached_input * in_rate)
            + (effective_cached * cached_rate)
            + (output_tokens * out_rate)
        ) / 1_000_000.0


MODEL_CATALOG: dict[str, ModelSpec] = {
    "gpt-6-luna": ModelSpec(
        model_id="gpt-6-luna",
        display_name="GPT-6 Luna",
        family="gpt-6",
        verified_date=VERIFIED_DATE,
        verification_status="verified_official",
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        input_usd_per_1m=0.10,
        cached_input_usd_per_1m=0.01,
        output_usd_per_1m=0.50,
        long_context_threshold_tokens=272_000,
        long_context_input_multiplier=2.0,
        long_context_cached_input_multiplier=2.0,
        long_context_output_multiplier=1.5,
        cache_write_30m_usd_per_1m=0.125,
        cache_write_12h_usd_per_1m=0.25,
        preferred_api="responses",
        supports_responses_api=True,
        supports_chat_completions_api=True,
        supports_function_calling=True,
        supports_structured_outputs=True,
        reasoning_tokens_included_in_output=True,
        supported_reasoning_efforts=("none", "low", "medium", "high", "xhigh", "max"),
        default_reasoning_effort="medium",
        temperature_supported_when_reasoning_enabled=False,
        temperature_supported_when_reasoning_none=True,
        chat_completions_tool_calling_requires_reasoning_none=True,
        source_urls=_OPENAI_OFFICIAL_URLS,
        notes=(
            "High-efficiency GPT-6 tier. Supports reasoning.effort='none' (which also "
            "unlocks temperature/top_p). Omit temperature whenever reasoning is enabled "
            "or defaulted ('medium'). Cached input is 10% of standard input ($0.01/1M)."
        ),
    ),
    "gpt-6.1-terra": ModelSpec(
        model_id="gpt-6.1-terra",
        display_name="GPT-6.1 Terra",
        family="gpt-6.1",
        verified_date=VERIFIED_DATE,
        verification_status="verified_official",
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        input_usd_per_1m=1.00,
        cached_input_usd_per_1m=0.05,
        output_usd_per_1m=5.00,
        long_context_threshold_tokens=272_000,
        long_context_input_multiplier=2.0,
        long_context_cached_input_multiplier=2.0,
        long_context_output_multiplier=1.5,
        cache_write_30m_usd_per_1m=1.25,
        cache_write_12h_usd_per_1m=2.50,
        preferred_api="responses",
        supports_responses_api=True,
        supports_chat_completions_api=True,
        supports_function_calling=True,
        supports_structured_outputs=True,
        reasoning_tokens_included_in_output=True,
        supported_reasoning_efforts=("none", "low", "medium", "high", "xhigh", "max"),
        default_reasoning_effort="medium",
        temperature_supported_when_reasoning_enabled=False,
        temperature_supported_when_reasoning_none=True,
        chat_completions_tool_calling_requires_reasoning_none=True,
        source_urls=_OPENAI_OFFICIAL_URLS,
        notes=(
            "Mid-tier GPT-6.1 model. Supports reasoning.effort='none' (unlocks "
            "temperature/top_p). Omit temperature whenever reasoning is enabled or "
            "defaulted ('medium'). Cached input is 5% of standard input ($0.05/1M)."
        ),
    ),
    "gpt-6.2-sol": ModelSpec(
        model_id="gpt-6.2-sol",
        display_name="GPT-6.2 Sol",
        family="gpt-6.2",
        verified_date=VERIFIED_DATE,
        verification_status="verified_official",
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        input_usd_per_1m=2.00,
        cached_input_usd_per_1m=0.10,
        output_usd_per_1m=10.00,
        long_context_threshold_tokens=272_000,
        long_context_input_multiplier=2.0,
        long_context_cached_input_multiplier=2.0,
        long_context_output_multiplier=1.5,
        cache_write_30m_usd_per_1m=2.50,
        cache_write_12h_usd_per_1m=5.00,
        preferred_api="responses",
        supports_responses_api=True,
        supports_chat_completions_api=True,
        supports_function_calling=True,
        supports_structured_outputs=True,
        reasoning_tokens_included_in_output=True,
        supported_reasoning_efforts=("low", "medium", "high", "xhigh", "max"),
        default_reasoning_effort="medium",
        temperature_supported_when_reasoning_enabled=False,
        temperature_supported_when_reasoning_none=False,
        chat_completions_tool_calling_requires_reasoning_none=True,
        source_urls=_OPENAI_OFFICIAL_URLS,
        notes=(
            "Heavy-duty GPT-6.2 workhorse model for multi-step agentic workflows. "
            "Does NOT support reasoning.effort='none' (minimum is 'low'; API rejects 'none'). "
            "Always omit temperature and prefer Responses API (/v1/responses) for "
            "reasoning + function calling. Cached input is 5% of standard input ($0.10/1M)."
        ),
    ),
}


def get_model_spec(model_id: str) -> ModelSpec | None:
    """Return audited ModelSpec for an exact verified model_id, or None (fail-closed)."""
    if not isinstance(model_id, str):
        return None
    normalized = model_id.strip().lower()
    if not normalized:
        return None
    return MODEL_CATALOG.get(normalized)


def is_responses_preferred(model_id: str) -> bool:
    """Return True if the model should default to the OpenAI Responses API (/v1/responses)."""
    if not isinstance(model_id, str):
        return False
    normalized = model_id.strip().lower()
    if not normalized:
        return False
    spec = MODEL_CATALOG.get(normalized)
    if spec is not None:
        return spec.preferred_api == "responses"
    return bool(_RESPONSES_PREFERRED_PREFIX_RE.match(normalized))


def list_verified_models() -> tuple[ModelSpec, ...]:
    """Return all audited target OpenAI models in ascending cost tier order."""
    return (
        MODEL_CATALOG["gpt-6-luna"],
        MODEL_CATALOG["gpt-6.1-terra"],
        MODEL_CATALOG["gpt-6.2-sol"],
    )


__all__ = [
    "MODEL_CATALOG",
    "VERIFIED_DATE",
    "ModelSpec",
    "get_model_spec",
    "is_responses_preferred",
    "list_verified_models",
]
