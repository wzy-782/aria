"""Tests for verified OpenAI pricing table, conservative token estimation, and actual cost billing."""

from __future__ import annotations

import pytest

from aria.budget import (
    LONG_CONTEXT_THRESHOLD_TOKENS,
    ModelPricing,
    PricingUnknownError,
    UsageUnknownError,
    VERIFIED_MODEL_PRICING,
    calculate_actual_cost,
    estimate_max_request_cost,
    estimate_text_tokens_conservative,
    get_model_pricing,
    list_verified_models,
)
from aria.providers.model_catalog import MODEL_CATALOG
from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec, UsageStats


def test_verified_pricing_matches_official_openai_and_provider_catalog() -> None:
    assert list_verified_models() == ("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol")

    luna = get_model_pricing("gpt-6-luna")
    assert luna.input_per_1m_usd == pytest.approx(0.10)
    assert luna.cached_input_per_1m_usd == pytest.approx(0.01)
    assert luna.output_per_1m_usd == pytest.approx(0.50)
    assert luna.long_context_threshold_tokens == 272_000
    assert luna.long_context_input_per_1m_usd == pytest.approx(0.20)
    assert luna.long_context_cached_input_per_1m_usd == pytest.approx(0.02)
    assert luna.long_context_output_per_1m_usd == pytest.approx(0.75)

    terra = get_model_pricing("gpt-6.1-terra")
    assert terra.input_per_1m_usd == pytest.approx(1.00)
    assert terra.cached_input_per_1m_usd == pytest.approx(0.05)
    assert terra.output_per_1m_usd == pytest.approx(5.00)
    assert terra.long_context_input_per_1m_usd == pytest.approx(2.00)
    assert terra.long_context_cached_input_per_1m_usd == pytest.approx(0.10)
    assert terra.long_context_output_per_1m_usd == pytest.approx(7.50)

    sol = get_model_pricing("gpt-6.2-sol")
    assert sol.input_per_1m_usd == pytest.approx(2.00)
    assert sol.cached_input_per_1m_usd == pytest.approx(0.10)
    assert sol.output_per_1m_usd == pytest.approx(10.00)
    assert sol.long_context_input_per_1m_usd == pytest.approx(4.00)
    assert sol.long_context_cached_input_per_1m_usd == pytest.approx(0.20)
    assert sol.long_context_output_per_1m_usd == pytest.approx(15.00)
    assert sol.supports_reasoning_none is False

    # Cross-module parity with @provider's MODEL_CATALOG
    for model_id, pricing in VERIFIED_MODEL_PRICING.items():
        spec = MODEL_CATALOG[model_id]
        assert pricing.input_per_1m_usd == pytest.approx(spec.input_usd_per_1m)
        assert pricing.cached_input_per_1m_usd == pytest.approx(spec.cached_input_usd_per_1m)
        assert pricing.output_per_1m_usd == pytest.approx(spec.output_usd_per_1m)
        assert pricing.long_context_threshold_tokens == spec.long_context_threshold_tokens
        assert pricing.long_context_input_per_1m_usd == pytest.approx(spec.long_context_input_usd_per_1m)
        assert pricing.long_context_cached_input_per_1m_usd == pytest.approx(
            spec.long_context_cached_input_usd_per_1m
        )
        assert pricing.long_context_output_per_1m_usd == pytest.approx(spec.long_context_output_usd_per_1m)
        assert pricing.reasoning_tokens_included_in_output is spec.reasoning_tokens_included_in_output


def test_pricing_lookup_dated_snapshot_and_fail_closed_unknown_models() -> None:
    assert get_model_pricing("gpt-6-luna-2026-04-15").model_id == "gpt-6-luna"
    assert get_model_pricing("GPT-6.2-SOL").model_id == "gpt-6.2-sol"

    for unknown in (
        "",
        "   ",
        "gpt-99-mega",
        "gpt-6-luna-fast",
        "gpt-6.2-sol-priority",
        "gpt-6.1-terra-pro",
        "gpt-4.1-mini",
        "unknown-model",
    ):
        with pytest.raises(PricingUnknownError):
            get_model_pricing(unknown)


def test_conservative_cjk_json_tool_schema_and_reasoning_estimation() -> None:
    zh_text = "我们接下来干嘛？我背包里还有铁锭、橡木木板和附魔护符，想去河对岸高塔探险。"
    zh_tokens = estimate_text_tokens_conservative(zh_text)
    # Must never underestimate Chinese characters (> 2 tokens per CJK char with safety buffer).
    assert zh_tokens >= len(zh_text) * 2

    json_text = '{"item_id":"minecraft:netherite_chestplate","count":1,"damage":12,"max_damage":592}'
    json_tokens = estimate_text_tokens_conservative(json_text)
    assert json_tokens >= len(json_text) // 2

    messages = [
        ProviderMessage(role="system", content="你是 Aria，一位热爱废墟与奇异机械的制图师。"),
        ProviderMessage(role="user", content=zh_text),
        ProviderMessage(
            role="assistant",
            content="",
            tool_calls=[
                {
                    "id": "call_1",
                    "type": "function",
                    "function": {"name": "query_recipes", "arguments": '{"item_id":"minecraft:shield"}'},
                }
            ],
        ),
        ProviderMessage(role="tool", tool_call_id="call_1", name="query_recipes", content=json_text),
    ]
    tools = [
        ToolSpec(
            name="query_recipes",
            description="查询当前整合包生效配方与缺失材料",
            parameters_schema={
                "type": "object",
                "properties": {
                    "item_id": {"type": "string", "description": "目标物品 ID"},
                    "include_overrides": {"type": "boolean"},
                },
                "required": ["item_id"],
            },
        )
    ]

    est_no_tools = estimate_max_request_cost("gpt-6.1-terra", messages, [], 450, reasoning_effort="none")
    est_with_tools = estimate_max_request_cost(
        "gpt-6.1-terra", messages, tools, 450, reasoning_effort="none"
    )
    assert est_with_tools.estimated_tool_schema_tokens > 0
    assert est_with_tools.estimated_input_tokens > est_no_tools.estimated_input_tokens
    assert est_with_tools.estimated_cost_usd > est_no_tools.estimated_cost_usd
    assert est_with_tools.reasoning_headroom_tokens == 0
    assert est_with_tools.effective_reasoning_effort == "none"

    est_low = estimate_max_request_cost("gpt-6.1-terra", messages, tools, 450, reasoning_effort="low")
    est_med = estimate_max_request_cost("gpt-6.1-terra", messages, tools, 450, reasoning_effort="medium")
    est_default = estimate_max_request_cost("gpt-6.1-terra", messages, tools, 450, reasoning_effort=None)
    est_high = estimate_max_request_cost("gpt-6.1-terra", messages, tools, 450, reasoning_effort="high")
    est_max = estimate_max_request_cost("gpt-6.1-terra", messages, tools, 450, reasoning_effort="max")

    assert est_with_tools.estimated_cost_usd < est_low.estimated_cost_usd
    assert est_low.estimated_cost_usd < est_med.estimated_cost_usd
    assert est_default.effective_reasoning_effort == "medium"
    assert est_default.estimated_cost_usd == est_med.estimated_cost_usd
    assert est_med.estimated_cost_usd < est_high.estimated_cost_usd
    assert est_high.estimated_cost_usd < est_max.estimated_cost_usd

    # gpt-6.2-sol does not support reasoning_effort="none"; must retain conservative headroom.
    est_sol_none = estimate_max_request_cost("gpt-6.2-sol", messages, tools, 450, reasoning_effort="none")
    assert est_sol_none.reasoning_headroom_tokens > 0
    assert est_sol_none.effective_reasoning_effort == "low"

    # Extra raw_request_body (e.g. structured output json_schema) increases estimate cleanly.
    huge_schema_body = {"text": {"format": {"type": "json_schema", "schema": {"x": "a" * 4000}}}}
    est_body = estimate_max_request_cost(
        "gpt-6.1-terra",
        messages,
        tools,
        450,
        reasoning_effort="none",
        raw_request_body=huge_schema_body,
    )
    assert est_body.estimated_input_tokens > est_with_tools.estimated_input_tokens


def test_actual_cost_cached_input_and_reasoning_no_double_counting() -> None:
    # gpt-6.2-sol: $2.00/1M in, $0.10/1M cached in, $10.00/1M out
    # 10,000 prompt tokens (4,000 cached + 6,000 uncached)
    # 1,000 completion tokens (including 700 reasoning tokens + 300 visible tokens)
    usage = UsageStats(
        prompt_tokens=10_000,
        cached_input_tokens=4_000,
        completion_tokens=1_000,
        reasoning_tokens=700,
        total_tokens=11_000,
        provider_reported=True,
    )
    bd = calculate_actual_cost("gpt-6.2-sol", usage)
    assert bd.uncached_input_tokens == 6_000
    assert bd.cached_input_tokens == 4_000
    assert bd.reasoning_tokens == 700
    assert bd.visible_output_tokens == 300
    assert bd.long_context_tier is False
    # Uncached input: 6,000 * $2.00 / 1M = $0.012
    # Cached input:   4,000 * $0.10 / 1M = $0.0004
    # Output (incl. reasoning, NOT double-counted!): 1,000 * $10.00 / 1M = $0.010
    assert bd.input_cost_usd == pytest.approx(0.012)
    assert bd.cached_input_cost_usd == pytest.approx(0.0004)
    assert bd.output_cost_usd == pytest.approx(0.010)
    assert bd.total_cost_usd == pytest.approx(0.0224)

    # Confirm exact parity with ModelSpec.compute_cost_usd
    spec_cost = MODEL_CATALOG["gpt-6.2-sol"].compute_cost_usd(
        input_tokens=10_000, output_tokens=1_000, cached_input_tokens=4_000
    )
    assert bd.total_cost_usd == pytest.approx(spec_cost)


def test_long_context_272k_cliff_multiplier() -> None:
    # Boundary: exactly 272,000 input tokens -> STANDARD tier
    usage_at_limit = UsageStats(
        prompt_tokens=LONG_CONTEXT_THRESHOLD_TOKENS,
        cached_input_tokens=72_000,
        completion_tokens=1_000,
        total_tokens=273_000,
        provider_reported=True,
    )
    bd_std = calculate_actual_cost("gpt-6.1-terra", usage_at_limit)
    assert bd_std.long_context_tier is False
    # 200k * $1.00/1M ($0.20) + 72k * $0.05/1M ($0.0036) + 1k * $5.00/1M ($0.005) = $0.2086
    assert bd_std.total_cost_usd == pytest.approx(0.2086)

    # Boundary + 1: 272,001 input tokens -> LONG CONTEXT tier (2x input/cached, 1.5x output for ENTIRE request)
    usage_over = UsageStats(
        prompt_tokens=LONG_CONTEXT_THRESHOLD_TOKENS + 1,
        cached_input_tokens=72_000,
        completion_tokens=1_000,
        total_tokens=273_001,
        provider_reported=True,
    )
    bd_long = calculate_actual_cost("gpt-6.1-terra", usage_over)
    assert bd_long.long_context_tier is True
    # 200,001 * $2.00/1M ($0.400002) + 72k * $0.10/1M ($0.0072) + 1k * $7.50/1M ($0.0075) = $0.414702
    assert bd_long.total_cost_usd == pytest.approx(0.414702)


def test_actual_cost_fails_closed_on_missing_or_inconsistent_usage() -> None:
    with pytest.raises(UsageUnknownError):
        calculate_actual_cost("gpt-6-luna", None)

    with pytest.raises(UsageUnknownError):
        calculate_actual_cost(
            "gpt-6-luna",
            UsageStats(prompt_tokens=100, completion_tokens=50, provider_reported=False),
        )

    with pytest.raises(UsageUnknownError):
        calculate_actual_cost(
            "gpt-6-luna",
            UsageStats(prompt_tokens=100, completion_tokens=None, provider_reported=True),
        )

    with pytest.raises(UsageUnknownError):
        calculate_actual_cost(
            "gpt-6-luna",
            UsageStats(
                prompt_tokens=100,
                cached_input_tokens=150,
                completion_tokens=50,
                provider_reported=True,
            ),
        )

    with pytest.raises(UsageUnknownError):
        calculate_actual_cost(
            "gpt-6-luna",
            UsageStats(
                prompt_tokens=100,
                completion_tokens=50,
                reasoning_tokens=80,
                provider_reported=True,
            ),
        )


def test_pricing_override_validation() -> None:
    with pytest.raises(ValueError):
        ModelPricing(
            model_id="bad-zero",
            input_per_1m_usd=0.0,
            cached_input_per_1m_usd=0.0,
            output_per_1m_usd=1.0,
            long_context_threshold_tokens=None,
        )


def test_long_context_pre_request_estimation_applies_2x_in_and_1_5x_out() -> None:
    # 130,000 CJK chars -> > 272,000 conservative estimated input tokens -> long-context tier!
    big_cjk_msg = [ProviderMessage(role="user", content="龙" * 130_000)]
    est = estimate_max_request_cost(
        "gpt-6-luna",
        big_cjk_msg,
        [],
        max_output_tokens=1_000,
        reasoning_effort="none",
    )
    assert est.estimated_input_tokens > LONG_CONTEXT_THRESHOLD_TOKENS
    assert est.long_context_tier is True
    # Long-context gpt-6-luna output is $0.75/1M -> 1,000 tokens = $0.00075 (NOT $0.00050)
    assert est.estimated_output_cost_usd == pytest.approx(0.00075)
    # Input billed at $0.20/1M (NOT $0.10/1M)
    assert est.estimated_input_cost_usd >= (est.estimated_input_tokens * 0.20 / 1_000_000.0) - 1e-8
