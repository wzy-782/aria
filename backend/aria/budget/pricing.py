"""Verified OpenAI model pricing table, conservative token estimation, and actual cost calculation.

All pricing rates are verified against official OpenAI API documentation (openai.com /
platform.openai.com) as of 2026-12-15 and aligned with `aria.providers.model_catalog`.

Safety invariants:
- Fail CLOSED (`PricingUnknownError`) for any model without verified pricing; never guess or
  default to $0.00.
- Fail CLOSED (`UsageUnknownError`) when provider usage is absent, `provider_reported=False`,
  incomplete, or mathematically inconsistent.
- Pre-request cost estimation uses a CJK/UTF-8/JSON-safe conservative upper bound, assumes
  100% uncached input (zero optimistic cache discount), applies long-context (>272K input)
  multipliers across the entire request, and includes conservative reasoning-token headroom.
- Post-request actual cost calculation bills `cached_input_tokens` as a subset of
  `prompt_tokens` at the discounted cached-input rate, and bills `completion_tokens` at the
  output rate WITHOUT double-counting `reasoning_tokens` (which OpenAI already includes inside
  `completion_tokens` / `output_tokens`).
"""

from __future__ import annotations

import json
import math
import re
from dataclasses import dataclass
from decimal import Decimal, ROUND_CEILING, ROUND_HALF_UP
from types import MappingProxyType
from typing import Any, Mapping, Sequence

from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec, UsageStats

TOKENS_PER_MILLION = Decimal("1000000")
USD_QUANTIZE = Decimal("0.00000001")
LONG_CONTEXT_THRESHOLD_TOKENS = 272_000
PRICING_VERIFIED_DATE = "2026-12-15"

_DATED_SNAPSHOT_RE = re.compile(r"^(?P<base>.+)-\d{4}-\d{2}-\d{2}$")


class BudgetError(RuntimeError):
    """Base exception for all Aria budget control, pricing, ledger, and guard errors."""


class PricingUnknownError(BudgetError):
    """Raised fail-closed when a model has no verified pricing entry."""

    def __init__(self, model: str, message: str | None = None) -> None:
        self.model = model
        super().__init__(
            message
            or f"Unknown or unverified pricing for model {model!r}. Refusing to guess or default to $0."
        )


class UsageUnknownError(BudgetError):
    """Raised fail-closed when provider response lacks valid provider-reported token usage."""

    def __init__(
        self,
        message: str,
        *,
        reservation_id: str | None = None,
        retained_usd: float | None = None,
    ) -> None:
        self.reservation_id = reservation_id
        self.retained_usd = retained_usd
        super().__init__(message)


class BudgetExceededError(BudgetError):
    """Raised when a pre-request reservation would exceed the operational ceiling or hard limit."""

    def __init__(
        self,
        message: str,
        *,
        requested_usd: float,
        total_accounted_usd: float,
        operational_ceiling_usd: float,
        hard_limit_usd: float,
        remaining_operational_usd: float,
    ) -> None:
        self.requested_usd = requested_usd
        self.total_accounted_usd = total_accounted_usd
        self.operational_ceiling_usd = operational_ceiling_usd
        self.hard_limit_usd = hard_limit_usd
        self.remaining_operational_usd = remaining_operational_usd
        super().__init__(message)


class BudgetLimitViolationError(BudgetError):
    """Raised when attempting to configure or raise budget limits beyond immutable bounds."""


class BudgetAuthorizationError(BudgetError):
    """Raised when an unauthorized caller attempts to initiate guarded paid inference."""


class ReservationStateError(BudgetError):
    """Raised on unknown reservation IDs or illegal reservation state transitions."""


class LedgerCorruptedError(BudgetError):
    """Raised fail-closed when a persistent budget ledger file is unreadable or tampered."""


@dataclass(frozen=True, slots=True)
class ModelPricing:
    """Verified per-1M-token USD standard pricing specification for one model."""

    model_id: str
    input_per_1m_usd: float
    cached_input_per_1m_usd: float
    output_per_1m_usd: float
    long_context_threshold_tokens: int | None = LONG_CONTEXT_THRESHOLD_TOKENS
    long_context_input_per_1m_usd: float | None = None
    long_context_cached_input_per_1m_usd: float | None = None
    long_context_output_per_1m_usd: float | None = None
    context_window_tokens: int = 1_050_000
    max_output_tokens: int = 128_000
    default_reasoning_effort: str | None = "medium"
    supports_reasoning_none: bool = True
    reasoning_tokens_included_in_output: bool = True
    verified_date: str = PRICING_VERIFIED_DATE
    source: str = "OpenAI API official pricing (openai.com / platform.openai.com)"

    def __post_init__(self) -> None:
        if not self.model_id or not self.model_id.strip():
            raise ValueError("model_id must be non-empty.")
        for field_name in ("input_per_1m_usd", "cached_input_per_1m_usd", "output_per_1m_usd"):
            val = getattr(self, field_name)
            if not isinstance(val, (int, float)) or isinstance(val, bool) or not math.isfinite(val):
                raise ValueError(f"{field_name} must be a finite number.")
        if self.input_per_1m_usd <= 0 or self.output_per_1m_usd <= 0:
            raise ValueError("input_per_1m_usd and output_per_1m_usd must be strictly positive.")
        if self.cached_input_per_1m_usd < 0 or self.cached_input_per_1m_usd > self.input_per_1m_usd:
            raise ValueError("cached_input_per_1m_usd must be within [0, input_per_1m_usd].")
        if self.long_context_threshold_tokens is not None:
            if self.long_context_threshold_tokens <= 0:
                raise ValueError("long_context_threshold_tokens must be positive.")
            for lc_field, base_val in (
                ("long_context_input_per_1m_usd", self.input_per_1m_usd),
                ("long_context_cached_input_per_1m_usd", self.cached_input_per_1m_usd),
                ("long_context_output_per_1m_usd", self.output_per_1m_usd),
            ):
                lc_val = getattr(self, lc_field)
                if (
                    lc_val is None
                    or not isinstance(lc_val, (int, float))
                    or isinstance(lc_val, bool)
                    or not math.isfinite(lc_val)
                    or lc_val < base_val
                ):
                    raise ValueError(f"{lc_field} must be finite and >= base rate when threshold is set.")

    def rates_for_input_tokens(self, input_tokens: int) -> tuple[Decimal, Decimal, Decimal, bool]:
        """Return (input_rate, cached_input_rate, output_rate, is_long_context) per 1M tokens."""
        is_long_context = (
            self.long_context_threshold_tokens is not None
            and input_tokens > self.long_context_threshold_tokens
        )
        if is_long_context:
            assert self.long_context_input_per_1m_usd is not None
            assert self.long_context_cached_input_per_1m_usd is not None
            assert self.long_context_output_per_1m_usd is not None
            return (
                Decimal(str(self.long_context_input_per_1m_usd)),
                Decimal(str(self.long_context_cached_input_per_1m_usd)),
                Decimal(str(self.long_context_output_per_1m_usd)),
                True,
            )
        return (
            Decimal(str(self.input_per_1m_usd)),
            Decimal(str(self.cached_input_per_1m_usd)),
            Decimal(str(self.output_per_1m_usd)),
            False,
        )


_RAW_VERIFIED_PRICING: dict[str, ModelPricing] = {
    "gpt-6-luna": ModelPricing(
        model_id="gpt-6-luna",
        input_per_1m_usd=0.10,
        cached_input_per_1m_usd=0.01,
        output_per_1m_usd=0.50,
        long_context_threshold_tokens=LONG_CONTEXT_THRESHOLD_TOKENS,
        long_context_input_per_1m_usd=0.20,
        long_context_cached_input_per_1m_usd=0.02,
        long_context_output_per_1m_usd=0.75,
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        default_reasoning_effort="medium",
        supports_reasoning_none=True,
        reasoning_tokens_included_in_output=True,
    ),
    "gpt-6.1-terra": ModelPricing(
        model_id="gpt-6.1-terra",
        input_per_1m_usd=1.00,
        cached_input_per_1m_usd=0.05,
        output_per_1m_usd=5.00,
        long_context_threshold_tokens=LONG_CONTEXT_THRESHOLD_TOKENS,
        long_context_input_per_1m_usd=2.00,
        long_context_cached_input_per_1m_usd=0.10,
        long_context_output_per_1m_usd=7.50,
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        default_reasoning_effort="medium",
        supports_reasoning_none=True,
        reasoning_tokens_included_in_output=True,
    ),
    "gpt-6.2-sol": ModelPricing(
        model_id="gpt-6.2-sol",
        input_per_1m_usd=2.00,
        cached_input_per_1m_usd=0.10,
        output_per_1m_usd=10.00,
        long_context_threshold_tokens=LONG_CONTEXT_THRESHOLD_TOKENS,
        long_context_input_per_1m_usd=4.00,
        long_context_cached_input_per_1m_usd=0.20,
        long_context_output_per_1m_usd=15.00,
        context_window_tokens=1_050_000,
        max_output_tokens=128_000,
        default_reasoning_effort="medium",
        supports_reasoning_none=False,
        reasoning_tokens_included_in_output=True,
    ),
}

VERIFIED_MODEL_PRICING: Mapping[str, ModelPricing] = MappingProxyType(_RAW_VERIFIED_PRICING)


@dataclass(frozen=True, slots=True)
class CostEstimate:
    """Conservative pre-request cost upper bound used for atomic budget reservation."""

    model: str
    pricing_model_id: str
    estimated_input_tokens: int
    estimated_message_tokens: int
    estimated_tool_schema_tokens: int
    max_output_tokens: int
    requested_reasoning_effort: str | None
    effective_reasoning_effort: str
    reasoning_headroom_tokens: int
    estimated_total_output_tokens: int
    long_context_tier: bool
    estimated_input_cost_usd: float
    estimated_output_cost_usd: float
    estimated_cost_usd: float

    def to_dict(self) -> dict[str, Any]:
        return {
            "model": self.model,
            "pricing_model_id": self.pricing_model_id,
            "estimated_input_tokens": self.estimated_input_tokens,
            "estimated_message_tokens": self.estimated_message_tokens,
            "estimated_tool_schema_tokens": self.estimated_tool_schema_tokens,
            "max_output_tokens": self.max_output_tokens,
            "requested_reasoning_effort": self.requested_reasoning_effort,
            "effective_reasoning_effort": self.effective_reasoning_effort,
            "reasoning_headroom_tokens": self.reasoning_headroom_tokens,
            "estimated_total_output_tokens": self.estimated_total_output_tokens,
            "long_context_tier": self.long_context_tier,
            "estimated_input_cost_usd": self.estimated_input_cost_usd,
            "estimated_output_cost_usd": self.estimated_output_cost_usd,
            "estimated_cost_usd": self.estimated_cost_usd,
        }


@dataclass(frozen=True, slots=True)
class ActualCostBreakdown:
    """Exact post-request USD cost breakdown reconciled from provider-reported token usage."""

    model: str
    pricing_model_id: str
    prompt_tokens: int
    uncached_input_tokens: int
    cached_input_tokens: int
    completion_tokens: int
    reasoning_tokens: int
    visible_output_tokens: int
    long_context_tier: bool
    input_cost_usd: float
    cached_input_cost_usd: float
    output_cost_usd: float
    total_cost_usd: float

    def to_dict(self) -> dict[str, Any]:
        return {
            "model": self.model,
            "pricing_model_id": self.pricing_model_id,
            "prompt_tokens": self.prompt_tokens,
            "uncached_input_tokens": self.uncached_input_tokens,
            "cached_input_tokens": self.cached_input_tokens,
            "completion_tokens": self.completion_tokens,
            "reasoning_tokens": self.reasoning_tokens,
            "visible_output_tokens": self.visible_output_tokens,
            "long_context_tier": self.long_context_tier,
            "input_cost_usd": self.input_cost_usd,
            "cached_input_cost_usd": self.cached_input_cost_usd,
            "output_cost_usd": self.output_cost_usd,
            "total_cost_usd": self.total_cost_usd,
        }


def get_model_pricing(
    model: str,
    *,
    pricing_overrides: Mapping[str, ModelPricing] | None = None,
) -> ModelPricing:
    """Resolve verified standard pricing for `model`, failing closed on unknown models.

    Allows exact matches in explicit `pricing_overrides` or `VERIFIED_MODEL_PRICING`, plus
    dated snapshot IDs (`<verified_model>-YYYY-MM-DD`) returned in API responses. Rejects all
    unverified model IDs and non-date suffixes (such as `-fast`, `-priority`, `-pro`).
    """
    normalized = (model or "").strip().lower()
    if not normalized:
        raise PricingUnknownError(model, "Model identifier must be non-empty.")

    if pricing_overrides:
        override_map = {k.strip().lower(): v for k, v in pricing_overrides.items()}
        if normalized in override_map:
            return override_map[normalized]
        snap_match = _DATED_SNAPSHOT_RE.match(normalized)
        if snap_match and snap_match.group("base") in override_map:
            return override_map[snap_match.group("base")]

    if normalized in VERIFIED_MODEL_PRICING:
        return VERIFIED_MODEL_PRICING[normalized]

    snap_match = _DATED_SNAPSHOT_RE.match(normalized)
    if snap_match:
        base = snap_match.group("base")
        if base in VERIFIED_MODEL_PRICING:
            return VERIFIED_MODEL_PRICING[base]

    raise PricingUnknownError(model)


def list_verified_models() -> tuple[str, ...]:
    """Return sorted tuple of verified model IDs in the pricing table."""
    return tuple(sorted(VERIFIED_MODEL_PRICING.keys()))


def estimate_text_tokens_conservative(text: str) -> int:
    """Conservatively upper-bound token count for arbitrary UTF-8 / CJK / JSON text.

    Avoids underestimating Chinese/CJK text, dense JSON punctuation, and astral/emoji code
    points without requiring external tokenizer downloads:
    - ASCII letters & spaces: 0.50 tokens/char (vs ~0.25 actual BPE)
    - ASCII digits, JSON punctuation, underscores, newlines, control chars: 1.00 token/char
    - Non-ASCII BMP (including CJK Unified Ideographs & fullwidth): 2.00 tokens/char
    - Non-BMP / astral characters (ord > 0xFFFF, e.g. emoji): 4.00 tokens/char
    Applies an additional 15% conservative safety buffer and rounds up.
    """
    if not text:
        return 0

    raw_units = 0.0
    for ch in text:
        code = ord(ch)
        if code <= 0x7F:
            if ch.isalpha() or ch == " ":
                raw_units += 0.50
            else:
                raw_units += 1.00
        elif code <= 0xFFFF:
            raw_units += 2.00
        else:
            raw_units += 4.00

    return max(1, math.ceil(raw_units * 1.15))


def _serialize_value(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    return json.dumps(value, ensure_ascii=False, sort_keys=True, default=str)


def estimate_messages_tokens_conservative(
    messages: Sequence[ProviderMessage | Mapping[str, Any]],
) -> int:
    """Conservatively estimate input tokens across all messages, roles, metadata, and tool calls."""
    total = 32  # Base request envelope framing overhead
    for msg in messages:
        total += 12  # Per-message role/delimiter overhead
        if isinstance(msg, ProviderMessage):
            total += estimate_text_tokens_conservative(msg.role)
            total += estimate_text_tokens_conservative(msg.content)
            if msg.name:
                total += estimate_text_tokens_conservative(msg.name)
            if msg.tool_call_id:
                total += estimate_text_tokens_conservative(msg.tool_call_id)
            if msg.tool_calls:
                total += estimate_text_tokens_conservative(_serialize_value(msg.tool_calls))
        elif isinstance(msg, Mapping):
            total += estimate_text_tokens_conservative(_serialize_value(msg.get("role", "")))
            total += estimate_text_tokens_conservative(_serialize_value(msg.get("content", "")))
            if msg.get("name"):
                total += estimate_text_tokens_conservative(_serialize_value(msg.get("name")))
            if msg.get("tool_call_id"):
                total += estimate_text_tokens_conservative(_serialize_value(msg.get("tool_call_id")))
            if msg.get("tool_calls"):
                total += estimate_text_tokens_conservative(_serialize_value(msg.get("tool_calls")))
            # Account for any Responses API extra keys (call_id, arguments, output, etc.)
            for extra_key in ("type", "call_id", "arguments", "output"):
                if msg.get(extra_key) is not None:
                    total += estimate_text_tokens_conservative(_serialize_value(msg.get(extra_key)))
        else:
            total += estimate_text_tokens_conservative(_serialize_value(msg))
    return total


def estimate_tools_tokens_conservative(
    tools: Sequence[ToolSpec | Mapping[str, Any]] | None,
) -> int:
    """Conservatively estimate input tokens for serialized tool definitions and JSON schemas."""
    if not tools:
        return 0
    total = 32  # Tool array section framing overhead
    for tool in tools:
        total += 20  # Per-tool schema wrapper overhead
        if isinstance(tool, ToolSpec):
            schema_obj = {
                "type": "function",
                "name": tool.name,
                "description": tool.description,
                "parameters": tool.parameters_schema or {"type": "object", "properties": {}},
            }
            total += estimate_text_tokens_conservative(_serialize_value(schema_obj))
        elif isinstance(tool, Mapping):
            total += estimate_text_tokens_conservative(_serialize_value(dict(tool)))
        else:
            total += estimate_text_tokens_conservative(_serialize_value(tool))
    return total


def estimate_reasoning_headroom_tokens(
    max_output_tokens: int,
    reasoning_effort: str | None,
    pricing: ModelPricing,
) -> tuple[str, int]:
    """Compute conservative reasoning-token headroom for pre-request reservation.

    Returns `(effective_reasoning_effort, headroom_tokens)`.
    - When `reasoning_effort` is `None`, applies the model's documented server default
      (`pricing.default_reasoning_effort`, e.g. `"medium"` for GPT-6 models).
    - When `reasoning_effort == "none"` and the model supports `"none"`, returns `0` headroom.
    - When `reasoning_effort == "none"` on a model that forbids `"none"` (e.g. `gpt-6.2-sol`),
      conservatively retains `"low"` headroom.
    - For enabled reasoning efforts, reserves substantial headroom scaled by effort tier so
      pre-request reservations never under-reserve reasoning tokens billed at output rate.
    """
    if reasoning_effort is None:
        effective = (pricing.default_reasoning_effort or "none").strip().lower()
    else:
        effective = reasoning_effort.strip().lower()

    if effective == "none":
        if pricing.supports_reasoning_none:
            return ("none", 0)
        effective = "low"

    if effective == "minimal":
        headroom = max(256, math.ceil(max_output_tokens * 0.5))
    elif effective == "low":
        headroom = max(512, math.ceil(max_output_tokens * 1.0))
    elif effective == "medium":
        headroom = max(1_024, math.ceil(max_output_tokens * 2.0))
    elif effective == "high":
        headroom = max(2_048, math.ceil(max_output_tokens * 3.0))
    elif effective in ("xhigh", "max"):
        headroom = max(4_096, math.ceil(max_output_tokens * 4.0))
    else:
        # Unknown non-empty effort value -> fail conservatively with high headroom.
        headroom = max(2_048, math.ceil(max_output_tokens * 3.0))

    return (effective, headroom)


def estimate_max_request_cost(
    model: str,
    messages: Sequence[ProviderMessage | Mapping[str, Any]],
    tools: Sequence[ToolSpec | Mapping[str, Any]] | None,
    max_output_tokens: int,
    reasoning_effort: str | None = None,
    *,
    raw_request_body: Mapping[str, Any] | None = None,
    extra_input_overhead_tokens: int = 0,
    pricing_overrides: Mapping[str, ModelPricing] | None = None,
) -> CostEstimate:
    """Estimate a conservative upper-bound USD cost BEFORE sending an inference request.

    - Fails closed (`PricingUnknownError`) if `model` has no verified pricing.
    - Assumes 100% uncached input (zero optimistic cache discount).
    - Covers all messages, conversation history, serialized tool schemas, and optional
      `raw_request_body` (including structured output `text.format` schemas).
    - Includes full `max_output_tokens` PLUS conservative reasoning-token headroom when
      reasoning is enabled.
    - Applies long-context (>272K input) multipliers across the entire request when triggered.
    - Rounds USD upper bounds UP (`ROUND_CEILING`) to 8 decimal places.
    """
    pricing = get_model_pricing(model, pricing_overrides=pricing_overrides)

    if isinstance(max_output_tokens, bool) or not isinstance(max_output_tokens, int) or max_output_tokens < 1:
        raise ValueError(f"max_output_tokens must be a positive integer, got {max_output_tokens!r}.")
    if extra_input_overhead_tokens < 0:
        raise ValueError("extra_input_overhead_tokens must be non-negative.")

    msg_tokens = estimate_messages_tokens_conservative(messages)
    tool_tokens = estimate_tools_tokens_conservative(tools)
    estimated_input_tokens = msg_tokens + tool_tokens + int(extra_input_overhead_tokens)

    if raw_request_body is not None:
        # Ensure any extra Responses API instructions / text.format schemas are fully bounded.
        body_tokens = estimate_text_tokens_conservative(_serialize_value(dict(raw_request_body))) + 32
        estimated_input_tokens = max(estimated_input_tokens, body_tokens)

    effective_effort, reasoning_headroom = estimate_reasoning_headroom_tokens(
        max_output_tokens,
        reasoning_effort,
        pricing,
    )
    estimated_total_output_tokens = max_output_tokens + reasoning_headroom

    in_rate, _cached_rate, out_rate, is_long_context = pricing.rates_for_input_tokens(
        estimated_input_tokens
    )

    input_cost_dec = (Decimal(estimated_input_tokens) * in_rate / TOKENS_PER_MILLION).quantize(
        USD_QUANTIZE, rounding=ROUND_CEILING
    )
    output_cost_dec = (Decimal(estimated_total_output_tokens) * out_rate / TOKENS_PER_MILLION).quantize(
        USD_QUANTIZE, rounding=ROUND_CEILING
    )
    total_cost_dec = (input_cost_dec + output_cost_dec).quantize(USD_QUANTIZE, rounding=ROUND_CEILING)

    return CostEstimate(
        model=model,
        pricing_model_id=pricing.model_id,
        estimated_input_tokens=estimated_input_tokens,
        estimated_message_tokens=msg_tokens,
        estimated_tool_schema_tokens=tool_tokens,
        max_output_tokens=max_output_tokens,
        requested_reasoning_effort=reasoning_effort,
        effective_reasoning_effort=effective_effort,
        reasoning_headroom_tokens=reasoning_headroom,
        estimated_total_output_tokens=estimated_total_output_tokens,
        long_context_tier=is_long_context,
        estimated_input_cost_usd=float(input_cost_dec),
        estimated_output_cost_usd=float(output_cost_dec),
        estimated_cost_usd=float(total_cost_dec),
    )


def _validate_non_negative_int(value: int | None, field_name: str) -> int:
    if value is None or isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise UsageUnknownError(f"Provider usage is missing or has invalid {field_name}: {value!r}.")
    return value


def calculate_actual_cost(
    model: str,
    usage: UsageStats | None,
    *,
    pricing_overrides: Mapping[str, ModelPricing] | None = None,
) -> ActualCostBreakdown:
    """Compute exact USD cost from provider-reported `UsageStats`, failing closed on gaps.

    Billing rules (verified against OpenAI API docs):
    - `cached_input_tokens` is a subset of `prompt_tokens`:
      `uncached_input_tokens = prompt_tokens - cached_input_tokens`.
    - `reasoning_tokens` is ALREADY included inside `completion_tokens` (`output_tokens`) and
      billed at the output token rate; it is NEVER added on top of `completion_tokens`, and is
      tracked separately for telemetry.
    - If `prompt_tokens > long_context_threshold_tokens` (272,000), long-context multipliers
      apply to ALL input, cached input, and output tokens of the request.
    """
    pricing = get_model_pricing(model, pricing_overrides=pricing_overrides)

    if usage is None:
        raise UsageUnknownError("Provider response omitted usage statistics.")
    if not usage.provider_reported:
        raise UsageUnknownError("Provider usage is not marked provider_reported=True.")

    prompt_tokens = _validate_non_negative_int(usage.prompt_tokens, "prompt_tokens")
    completion_tokens = _validate_non_negative_int(usage.completion_tokens, "completion_tokens")

    cached_tokens = 0
    if usage.cached_input_tokens is not None:
        cached_tokens = _validate_non_negative_int(usage.cached_input_tokens, "cached_input_tokens")
        if cached_tokens > prompt_tokens:
            raise UsageUnknownError(
                f"Inconsistent provider usage: cached_input_tokens ({cached_tokens}) > "
                f"prompt_tokens ({prompt_tokens})."
            )

    reasoning_tokens = 0
    if usage.reasoning_tokens is not None:
        reasoning_tokens = _validate_non_negative_int(usage.reasoning_tokens, "reasoning_tokens")
        if pricing.reasoning_tokens_included_in_output and reasoning_tokens > completion_tokens:
            raise UsageUnknownError(
                f"Inconsistent provider usage: reasoning_tokens ({reasoning_tokens}) > "
                f"completion_tokens ({completion_tokens})."
            )

    uncached_input_tokens = prompt_tokens - cached_tokens
    visible_output_tokens = (
        completion_tokens - reasoning_tokens
        if pricing.reasoning_tokens_included_in_output
        else completion_tokens
    )
    billable_output_tokens = (
        completion_tokens
        if pricing.reasoning_tokens_included_in_output
        else completion_tokens + reasoning_tokens
    )

    in_rate, cached_rate, out_rate, is_long_context = pricing.rates_for_input_tokens(prompt_tokens)

    uncached_in_cost = (Decimal(uncached_input_tokens) * in_rate / TOKENS_PER_MILLION).quantize(
        USD_QUANTIZE, rounding=ROUND_HALF_UP
    )
    cached_in_cost = (Decimal(cached_tokens) * cached_rate / TOKENS_PER_MILLION).quantize(
        USD_QUANTIZE, rounding=ROUND_HALF_UP
    )
    output_cost = (Decimal(billable_output_tokens) * out_rate / TOKENS_PER_MILLION).quantize(
        USD_QUANTIZE, rounding=ROUND_HALF_UP
    )
    total_cost = (uncached_in_cost + cached_in_cost + output_cost).quantize(
        USD_QUANTIZE, rounding=ROUND_HALF_UP
    )

    return ActualCostBreakdown(
        model=model,
        pricing_model_id=pricing.model_id,
        prompt_tokens=prompt_tokens,
        uncached_input_tokens=uncached_input_tokens,
        cached_input_tokens=cached_tokens,
        completion_tokens=completion_tokens,
        reasoning_tokens=reasoning_tokens,
        visible_output_tokens=visible_output_tokens,
        long_context_tier=is_long_context,
        input_cost_usd=float(uncached_in_cost),
        cached_input_cost_usd=float(cached_in_cost),
        output_cost_usd=float(output_cost),
        total_cost_usd=float(total_cost),
    )
