"""Comprehensive mocked-transport tests for OpenAIResponsesProvider, model_catalog,
factory routing, Chat Completions usage upgrades, and per-attempt telemetry hooks.

Zero paid API calls: every HTTP test uses httpx.MockTransport.
"""

from __future__ import annotations

import asyncio
import json
import logging
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.providers import (
    ARIA_REPLY_JSON_SCHEMA,
    MODEL_CATALOG,
    VERIFIED_DATE,
    DeterministicFakeProvider,
    OpenAICompatibleProvider,
    OpenAIResponsesProvider,
    ProviderAttemptEvent,
    ProviderCancelledError,
    ProviderConfigError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
    create_provider,
    get_model_spec,
    is_responses_preferred,
    list_verified_models,
    resolve_provider_api_style,
)
from aria.runtime.loop import ConversationRuntime
from aria.runtime.service import install_redacting_log_filter
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage, ProviderPort
from aria.shared.schemas import AllowedActionType, ReplyStatus, RuntimeMode, ToolSpec
from backend.tests.runtime.doubles import (
    InMemoryStoreDouble,
    StubPlannerDouble,
    StubToolRegistryDouble,
    make_sample_request,
)


def _make_config(
    tmp_path: Path,
    *,
    mode: str = "live",
    model: str = "gpt-6-luna",
    api_style: str = "auto",
    reasoning_effort: str | None = None,
    structured_output: bool = False,
    max_retries: int = 1,
    timeout_s: float = 5.0,
) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=tmp_path / "character",
        skills_dir=tmp_path / "skills",
        mode=mode,
        provider_base_url="https://mock.openai.local/v1",
        provider_model=model,
        provider_api_key_env="ARIA_TEST_OPENAI_KEY",
        provider_api_style=api_style,
        provider_reasoning_effort=reasoning_effort,
        provider_structured_output=structured_output,
        provider_timeout_s=timeout_s,
        max_retries=max_retries,
        auth_token="local-token-supersecret-9876543210",
    )


# ---------------------------------------------------------------------------
# 1. Model Catalog & Unified Factory Routing
# ---------------------------------------------------------------------------


def test_model_catalog_verified_specs_pricing_and_long_context() -> None:
    assert VERIFIED_DATE == "2026-12-15"
    assert set(MODEL_CATALOG.keys()) == {"gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"}
    assert [m.model_id for m in list_verified_models()] == [
        "gpt-6-luna",
        "gpt-6.1-terra",
        "gpt-6.2-sol",
    ]

    luna = get_model_spec("gpt-6-luna")
    terra = get_model_spec("gpt-6.1-terra")
    sol = get_model_spec("gpt-6.2-sol")
    assert luna is not None and terra is not None and sol is not None

    # Exact verified standard pricing (<= 272K input)
    assert (luna.input_usd_per_1m, luna.cached_input_usd_per_1m, luna.output_usd_per_1m) == (0.10, 0.01, 0.50)
    assert (terra.input_usd_per_1m, terra.cached_input_usd_per_1m, terra.output_usd_per_1m) == (1.00, 0.05, 5.00)
    assert (sol.input_usd_per_1m, sol.cached_input_usd_per_1m, sol.output_usd_per_1m) == (2.00, 0.10, 10.00)

    # Context window, max output, long-context threshold, and reasoning billing invariant
    for spec in (luna, terra, sol):
        assert spec.context_window_tokens == 1_050_000
        assert spec.max_output_tokens == 128_000
        assert spec.long_context_threshold_tokens == 272_000
        assert spec.reasoning_tokens_included_in_output is True
        assert spec.preferred_api == "responses"

    # Reasoning effort & temperature capability rules
    assert luna.supports_reasoning_none is True
    assert luna.supports_temperature("none") is True
    assert luna.supports_temperature("low") is False
    assert luna.supports_temperature(None) is False  # defaults to medium

    assert terra.supports_reasoning_none is True
    assert terra.supports_temperature("none") is True
    assert terra.supports_temperature("medium") is False
    assert terra.supports_temperature(None) is False

    assert sol.supports_reasoning_none is False
    assert sol.supports_temperature("none") is False
    assert sol.supports_temperature("low") is False
    assert sol.supports_temperature(None) is False
    with pytest.raises(ValueError, match="does not support reasoning.effort='none'"):
        sol.validate_reasoning_effort("none")

    # Fail-closed on unknown/unverified model IDs
    assert get_model_spec("gpt-4.1-mini") is None
    assert get_model_spec("unknown-future-model") is None
    assert get_model_spec("") is None

    # Cost computation: short-context with cached input discount (output_tokens already includes reasoning)
    # 100k input (60k cached, 40k uncached) + 20k output on gpt-6.2-sol:
    # (40_000 * 2.00 + 60_000 * 0.10 + 20_000 * 10.00) / 1_000_000 = 0.08 + 0.006 + 0.20 = 0.286
    assert sol.compute_cost_usd(input_tokens=100_000, output_tokens=20_000, cached_input_tokens=60_000) == pytest.approx(
        0.286
    )

    # Exact 272,000 boundary -> still standard rates
    assert luna.is_long_context(272_000) is False
    assert luna.compute_cost_usd(input_tokens=272_000, output_tokens=1_000, cached_input_tokens=0) == pytest.approx(
        (272_000 * 0.10 + 1_000 * 0.50) / 1_000_000
    )

    # 272,001 input -> 2x input/cached & 1.5x output across ENTIRE request
    assert luna.is_long_context(272_001) is True
    assert luna.compute_cost_usd(input_tokens=300_000, output_tokens=10_000, cached_input_tokens=100_000) == pytest.approx(
        (200_000 * 0.20 + 100_000 * 0.02 + 10_000 * 0.75) / 1_000_000
    )


def test_create_provider_and_api_style_routing(tmp_path: Path) -> None:
    assert isinstance(create_provider(_make_config(tmp_path, mode="fake")), DeterministicFakeProvider)

    # auto -> Responses API for GPT-6 target models and Responses-preferred models
    for model_id in ("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol", "gpt-5-mini", "o4-mini"):
        assert is_responses_preferred(model_id) is True
        cfg = _make_config(tmp_path, model=model_id, api_style="auto")
        assert resolve_provider_api_style(cfg) == "responses"
        assert isinstance(create_provider(cfg), OpenAIResponsesProvider)

    # auto -> Chat Completions for legacy/custom models (backward compatibility)
    for model_id in ("gpt-4.1-mini", "gpt-4o", "test-model-v1", "mock-gpt"):
        assert is_responses_preferred(model_id) is False
        cfg = _make_config(tmp_path, model=model_id, api_style="auto")
        assert resolve_provider_api_style(cfg) == "chat_completions"
        assert isinstance(create_provider(cfg), OpenAICompatibleProvider)

    # Explicit overrides always win
    cfg_force_resp = _make_config(tmp_path, model="gpt-4.1-mini", api_style="responses")
    assert isinstance(create_provider(cfg_force_resp), OpenAIResponsesProvider)

    cfg_force_chat = _make_config(tmp_path, model="gpt-6-luna", api_style="chat_completions")
    assert isinstance(create_provider(cfg_force_chat), OpenAICompatibleProvider)


# ---------------------------------------------------------------------------
# 2. Function Calling & Flat Responses Tool Schema
# ---------------------------------------------------------------------------


async def test_responses_provider_function_calling_flat_schema_and_multiple_calls(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret_key = "sk-responses-tools-1234567890"
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", secret_key)
    cfg = _make_config(tmp_path, model="gpt-6-luna", api_style="responses")
    captured: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url == httpx.URL("https://mock.openai.local/v1/responses")
        assert request.headers["Authorization"] == f"Bearer {secret_key}"
        body = json.loads(request.content.decode("utf-8"))
        captured.append(body)
        return httpx.Response(
            200,
            json={
                "id": "resp_001",
                "object": "response",
                "status": "completed",
                "model": "gpt-6-luna",
                "output": [
                    {
                        "type": "function_call",
                        "id": "fc_1",
                        "call_id": "call_recipe_01",
                        "name": "query_recipes",
                        "arguments": json.dumps({"item": "minecraft:shield", "role": "output"}),
                        "status": "completed",
                    },
                    {
                        "type": "function_call",
                        "id": "fc_2",
                        "call_id": "call_inv_02",
                        "name": "inspect_inventory",
                        "arguments": "",
                        "status": "completed",
                    },
                ],
                "usage": {
                    "input_tokens": 900,
                    "input_tokens_details": {"cached_tokens": 500},
                    "output_tokens": 140,
                    "output_tokens_details": {"reasoning_tokens": 80},
                    "total_tokens": 1040,
                },
            },
        )

    provider = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    try:
        resp = await provider.complete(
            [
                ProviderMessage(role="system", content="System instructions"),
                ProviderMessage(role="user", content="帮我看看盾牌配方和背包"),
            ],
            [
                ToolSpec(
                    name="query_recipes",
                    description="Query crafting recipes",
                    parameters_schema={
                        "type": "object",
                        "properties": {"item": {"type": "string"}, "role": {"type": "string"}},
                        "additionalProperties": False,
                    },
                ),
                ToolSpec(
                    name="inspect_inventory",
                    description="Inspect inventory",
                    parameters_schema={"type": "object", "properties": {}, "additionalProperties": False},
                ),
            ],
            timeout_s=3.0,
            max_output_tokens=450,
        )
    finally:
        await provider.aclose()

    assert len(captured) == 1
    req_body = captured[0]
    assert req_body["model"] == "gpt-6-luna"
    assert req_body["max_output_tokens"] == 450
    assert req_body["store"] is False
    assert "temperature" not in req_body  # default reasoning=medium -> temperature omitted
    # Flat Responses API tool schema (NOT nested under "function")
    assert req_body["tool_choice"] == "auto"
    assert req_body["tools"][0] == {
        "type": "function",
        "name": "query_recipes",
        "description": "Query crafting recipes",
        "parameters": {
            "type": "object",
            "properties": {"item": {"type": "string"}, "role": {"type": "string"}},
            "additionalProperties": False,
        },
        "strict": False,
    }
    assert "function" not in req_body["tools"][0]

    assert resp.finish_reason == "tool_calls"
    assert len(resp.tool_calls) == 2
    assert resp.tool_calls[0].call_id == "call_recipe_01"
    assert resp.tool_calls[0].name == "query_recipes"
    assert resp.tool_calls[0].arguments == {"item": "minecraft:shield", "role": "output"}
    assert resp.tool_calls[1].call_id == "call_inv_02"
    assert resp.tool_calls[1].name == "inspect_inventory"
    assert resp.tool_calls[1].arguments == {}

    assert resp.usage is not None
    assert resp.usage.prompt_tokens == 900
    assert resp.usage.cached_input_tokens == 500
    assert resp.usage.completion_tokens == 140
    assert resp.usage.reasoning_tokens == 80
    assert resp.usage.total_tokens == 1040
    assert resp.usage.inference_requests == 1
    assert resp.usage.retry_count == 0
    assert resp.usage.provider_reported is True


# ---------------------------------------------------------------------------
# 3. Structured Outputs (text.format) + Compatibility with Function Calling
# ---------------------------------------------------------------------------


async def test_responses_provider_structured_outputs_json_schema_and_json_object_with_tools(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-structured-1234567890")
    captured: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        captured.append(body)
        return httpx.Response(
            200,
            json={
                "status": "completed",
                "model": "gpt-6.1-terra",
                "output": [
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": json.dumps(
                                    {
                                        "dialogue": "先补盾牌再探索。",
                                        "overhead_bubble": "先补盾牌",
                                        "action": {"type": "NONE", "reason": "advice"},
                                        "proposed_goal_changes": [],
                                        "cited_evidence_ids": ["ev-1"],
                                        "missing_facts": [],
                                        "reconsider_when": [],
                                        "choose_silence": False,
                                    },
                                    ensure_ascii=False,
                                ),
                            }
                        ],
                    }
                ],
                "usage": {"input_tokens": 200, "output_tokens": 50, "total_tokens": 250},
            },
        )

    # 1. Strict json_schema alongside tools
    cfg_schema = _make_config(tmp_path, model="gpt-6.1-terra", structured_output=True)
    p_schema = OpenAIResponsesProvider(cfg_schema, transport=httpx.MockTransport(handler))
    try:
        resp = await p_schema.complete(
            [ProviderMessage(role="user", content="接下来干嘛？")],
            [ToolSpec(name="inspect_inventory", description="Inspect", parameters_schema={"type": "object", "properties": {}})],
            timeout_s=3.0,
            max_output_tokens=300,
        )
    finally:
        await p_schema.aclose()

    assert "text" in captured[0]
    fmt = captured[0]["text"]["format"]
    assert fmt["type"] == "json_schema"
    assert fmt["name"] == "aria_companion_reply"
    assert fmt["strict"] is True
    assert fmt["schema"] == ARIA_REPLY_JSON_SCHEMA
    assert fmt["schema"]["additionalProperties"] is False
    # Zero private reasoning keys in structured schema
    assert "reasoning" not in fmt["schema"]["properties"]
    assert "thought" not in fmt["schema"]["properties"]
    # Tools still attached cleanly alongside text.format!
    assert len(captured[0]["tools"]) == 1
    assert captured[0]["tool_choice"] == "auto"
    assert json.loads(resp.content)["dialogue"] == "先补盾牌再探索。"

    # 2. json_object format
    p_obj = OpenAIResponsesProvider(
        cfg_schema,
        transport=httpx.MockTransport(handler),
        structured_output_format="json_object",
    )
    try:
        await p_obj.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=200)
    finally:
        await p_obj.aclose()
    assert captured[1]["text"] == {"format": {"type": "json_object"}}

    # 3. structured_output=False -> text omitted
    cfg_off = _make_config(tmp_path, model="gpt-6.1-terra", structured_output=False)
    p_off = OpenAIResponsesProvider(cfg_off, transport=httpx.MockTransport(handler))
    try:
        await p_off.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=200)
    finally:
        await p_off.aclose()
    assert "text" not in captured[2]


# ---------------------------------------------------------------------------
# 4. Multi-Turn Tool Execution & Full ConversationRuntime Loop
# ---------------------------------------------------------------------------


async def test_responses_provider_multiturn_tool_execution_in_runtime_loop(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-multiturn-1234567890")
    cfg = _make_config(
        tmp_path,
        model="gpt-6.2-sol",
        api_style="auto",
        reasoning_effort="low",
        structured_output=True,
    )
    seen_requests: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url == httpx.URL("https://mock.openai.local/v1/responses")
        body = json.loads(request.content.decode("utf-8"))
        seen_requests.append(body)
        if len(seen_requests) == 1:
            return httpx.Response(
                200,
                json={
                    "id": "resp_turn1",
                    "status": "completed",
                    "model": "gpt-6.2-sol",
                    "output": [
                        {
                            "type": "reasoning",
                            "id": "rs_hidden_1",
                            "summary": [{"type": "summary_text", "text": "PRIVATE_COT_MUST_NEVER_LEAK"}],
                        },
                        {
                            "type": "function_call",
                            "id": "fc_shield",
                            "call_id": "call_shield_99",
                            "name": "lookup_recipe",
                            "arguments": json.dumps({"item_id": "minecraft:shield"}),
                        },
                    ],
                    "usage": {
                        "input_tokens": 1100,
                        "input_tokens_details": {"cached_tokens": 0},
                        "output_tokens": 180,
                        "output_tokens_details": {"reasoning_tokens": 150},
                        "total_tokens": 1280,
                    },
                },
            )

        # Round 2 MUST translate assistant tool_calls -> function_call and tool -> function_call_output
        input_items = body["input"]
        fc_items = [it for it in input_items if it.get("type") == "function_call"]
        fco_items = [it for it in input_items if it.get("type") == "function_call_output"]
        assert len(fc_items) == 1
        assert fc_items[0]["call_id"] == "call_shield_99"
        assert fc_items[0]["name"] == "lookup_recipe"
        assert json.loads(fc_items[0]["arguments"]) == {"item_id": "minecraft:shield"}
        assert len(fco_items) == 1
        assert fco_items[0]["call_id"] == "call_shield_99"
        assert "ev-tool-recipe-shield" in fco_items[0]["output"]

        return httpx.Response(
            200,
            json={
                "id": "resp_turn2",
                "status": "completed",
                "model": "gpt-6.2-sol",
                "output": [
                    {
                        "type": "reasoning",
                        "id": "rs_hidden_2",
                        "summary": [{"type": "summary_text", "text": "SECRET_STEP_2_REASONING"}],
                    },
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": json.dumps(
                                    {
                                        "dialogue": "盾牌在这个整合包里要2块铁和6块木板，你包里还差1块铁。",
                                        "overhead_bubble": "盾牌还差1铁",
                                        "action": {"type": "NONE", "reason": "planning"},
                                        "proposed_goal_changes": [],
                                        "cited_evidence_ids": ["ev-tool-recipe-shield"],
                                        "missing_facts": [],
                                        "reconsider_when": ["found 1 more iron_ingot"],
                                        "choose_silence": False,
                                    },
                                    ensure_ascii=False,
                                ),
                            }
                        ],
                    },
                ],
                "usage": {
                    "input_tokens": 1400,
                    "input_tokens_details": {"cached_tokens": 1000},
                    "output_tokens": 220,
                    "output_tokens_details": {"reasoning_tokens": 120},
                    "total_tokens": 1620,
                },
            },
        )

    provider = create_provider(cfg, transport=httpx.MockTransport(handler))
    assert isinstance(provider, OpenAIResponsesProvider)
    tools = StubToolRegistryDouble()
    runtime = ConversationRuntime(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), tools)

    try:
        reply = await runtime.handle_turn(make_sample_request(message="我想做盾牌，材料够吗？"))
    finally:
        await provider.aclose()

    assert len(seen_requests) == 2
    assert tools.invocations == [("lookup_recipe", {"item_id": "minecraft:shield"})]
    assert reply.status == ReplyStatus.OK
    assert reply.mode == RuntimeMode.LIVE
    assert reply.action.type == AllowedActionType.NONE
    assert "还差1块铁" in reply.dialogue
    assert "PRIVATE_COT" not in reply.dialogue
    assert "SECRET_STEP_2_REASONING" not in reply.dialogue
    assert any(ev.evidence_id == "ev-tool-recipe-shield" for ev in reply.evidence)
    assert reply.usage is not None
    assert reply.usage.prompt_tokens == 2500
    assert reply.usage.completion_tokens == 400
    assert reply.usage.total_tokens == 2900
    assert reply.usage.tool_calls == 1


# ---------------------------------------------------------------------------
# 5. Context Construction, Reasoning Effort, Temperature & Private CoT Guard
# ---------------------------------------------------------------------------


async def test_context_construction_reasoning_temperature_and_cot_isolation(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-ctx-test-1234567890")
    bodies: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "status": "completed",
                "output": [
                    {"type": "reasoning", "id": "rs_1", "summary": [{"type": "summary_text", "text": "DO_NOT_SHOW"}]},
                    {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "可见回复"}]},
                ],
                "usage": {"input_tokens": 50, "output_tokens": 10},
            },
        )

    messages = [
        ProviderMessage(role="system", content="sys-1"),
        ProviderMessage(role="user", content="u-1"),
        ProviderMessage(role="assistant", content="a-1"),
        ProviderMessage(
            role="assistant",
            content="checking",
            tool_calls=[{"call_id": "c_flat", "type": "function_call", "name": "inspect_item", "arguments": {"slot": "main_hand"}}],
        ),
        ProviderMessage(role="tool", tool_call_id="c_flat", name="inspect_item", content='{"ok":true}'),
        ProviderMessage(role="system", content="sys-cap-reminder"),
    ]

    # Case A: gpt-6-luna with reasoning_effort="none" -> includes temperature, never includes reasoning.summary
    cfg_luna_none = _make_config(tmp_path, model="gpt-6-luna", reasoning_effort="none")
    p_a = OpenAIResponsesProvider(cfg_luna_none, transport=httpx.MockTransport(handler))
    try:
        resp_a = await p_a.complete(messages, [], timeout_s=3.0, max_output_tokens=120)
    finally:
        await p_a.aclose()

    assert bodies[0]["reasoning"] == {"effort": "none"}
    assert "summary" not in bodies[0]["reasoning"]
    assert bodies[0]["temperature"] == 0.3
    # Verify exact chronological input item translation
    assert [it["type"] for it in bodies[0]["input"]] == [
        "message",
        "message",
        "message",
        "message",
        "function_call",
        "function_call_output",
        "message",
    ]
    assert bodies[0]["input"][0]["role"] == "developer"
    assert bodies[0]["input"][-1] == {"type": "message", "role": "developer", "content": "sys-cap-reminder"}
    assert bodies[0]["input"][4] == {
        "type": "function_call",
        "call_id": "c_flat",
        "name": "inspect_item",
        "arguments": '{"slot": "main_hand"}',
    }
    assert bodies[0]["input"][5] == {
        "type": "function_call_output",
        "call_id": "c_flat",
        "output": '{"ok":true}',
    }
    # Reasoning item text stripped; total_tokens derived when omitted
    assert resp_a.content == "可见回复"
    assert "DO_NOT_SHOW" not in resp_a.content
    assert resp_a.usage is not None
    assert resp_a.usage.total_tokens == 60

    # Case B: gpt-6-luna with reasoning_effort="high" -> omits temperature, sends reasoning.effort="high"
    cfg_luna_high = _make_config(tmp_path, model="gpt-6-luna", reasoning_effort="high")
    p_b = OpenAIResponsesProvider(cfg_luna_high, transport=httpx.MockTransport(handler))
    try:
        await p_b.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=120)
    finally:
        await p_b.aclose()

    assert bodies[1]["reasoning"] == {"effort": "high"}
    assert "summary" not in bodies[1]["reasoning"]
    assert "temperature" not in bodies[1]

    # Case C: gpt-6.2-sol with reasoning_effort="none" -> fail-fast ProviderConfigError BEFORE HTTP send
    cfg_sol_none = _make_config(tmp_path, model="gpt-6.2-sol", reasoning_effort="none")
    p_c = OpenAIResponsesProvider(cfg_sol_none, transport=httpx.MockTransport(handler))
    before_count = len(bodies)
    with pytest.raises(ProviderConfigError) as exc_info:
        await p_c.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=120)
    await p_c.aclose()
    assert exc_info.value.code == "invalid_reasoning_effort"
    assert len(bodies) == before_count  # Zero HTTP requests sent!


# ---------------------------------------------------------------------------
# 6. Token Usage Accounting (Responses + Chat Completions) — No Double Counting
# ---------------------------------------------------------------------------


async def test_usage_accounting_reasoning_and_cached_tokens_not_double_counted(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-usage-1234567890")

    # Responses API with incomplete status and full cached + reasoning details
    cfg_resp = _make_config(tmp_path, model="gpt-6.1-terra", api_style="responses")
    p_resp = OpenAIResponsesProvider(
        cfg_resp,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(
                200,
                json={
                    "status": "incomplete",
                    "incomplete_details": {"reason": "max_output_tokens"},
                    "model": "gpt-6.1-terra",
                    "output": [
                        {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "partial"}]}
                    ],
                    "usage": {
                        "input_tokens": 2500,
                        "input_tokens_details": {"cached_tokens": 2000},
                        "output_tokens": 3300,
                        "output_tokens_details": {"reasoning_tokens": 3000},
                        "total_tokens": 5800,
                    },
                },
            )
        ),
    )
    try:
        r_resp = await p_resp.complete([ProviderMessage(role="user", content="x")], [], timeout_s=3.0, max_output_tokens=3300)
    finally:
        await p_resp.aclose()

    assert r_resp.finish_reason == "incomplete:max_output_tokens"
    assert r_resp.usage is not None
    assert r_resp.usage.prompt_tokens == 2500
    assert r_resp.usage.cached_input_tokens == 2000
    # completion_tokens MUST equal output_tokens (3300), NOT 3300 + 3000 = 6300!
    assert r_resp.usage.completion_tokens == 3300
    assert r_resp.usage.reasoning_tokens == 3000
    assert r_resp.usage.total_tokens == 5800
    assert r_resp.usage.inference_requests == 1
    assert r_resp.usage.retry_count == 0

    # Verify cost math aligns: 500 uncached in + 2000 cached in + 3300 out (reasoning included!)
    spec = get_model_spec("gpt-6.1-terra")
    assert spec is not None
    cost = spec.compute_cost_usd(
        input_tokens=r_resp.usage.prompt_tokens,
        output_tokens=r_resp.usage.completion_tokens,
        cached_input_tokens=r_resp.usage.cached_input_tokens or 0,
    )
    expected = (500 * 1.00 + 2000 * 0.05 + 3300 * 5.00) / 1_000_000.0
    assert cost == pytest.approx(expected)

    # Chat Completions upgraded usage parsing (cached + reasoning + retry_count)
    cfg_chat = _make_config(tmp_path, model="gpt-4.1-mini", api_style="chat_completions", max_retries=1)
    attempts = {"n": 0}

    def chat_handler(_r: httpx.Request) -> httpx.Response:
        attempts["n"] += 1
        if attempts["n"] == 1:
            return httpx.Response(502, text="bad gateway")
        return httpx.Response(
            200,
            json={
                "model": "gpt-4.1-mini",
                "choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": "ok"}}],
                "usage": {
                    "prompt_tokens": 1200,
                    "completion_tokens": 450,
                    "total_tokens": 1650,
                    "prompt_tokens_details": {"cached_tokens": 900},
                    "completion_tokens_details": {"reasoning_tokens": 300},
                },
            },
        )

    p_chat = OpenAICompatibleProvider(
        cfg_chat, transport=httpx.MockTransport(chat_handler), retry_backoff_base_s=0.01
    )
    try:
        r_chat = await p_chat.complete([ProviderMessage(role="user", content="x")], [], timeout_s=3.0, max_output_tokens=500)
    finally:
        await p_chat.aclose()

    assert r_chat.usage is not None
    assert r_chat.usage.prompt_tokens == 1200
    assert r_chat.usage.cached_input_tokens == 900
    assert r_chat.usage.completion_tokens == 450
    assert r_chat.usage.reasoning_tokens == 300
    assert r_chat.usage.total_tokens == 1650
    assert r_chat.usage.inference_requests == 1
    assert r_chat.usage.retry_count == 1
    assert r_chat.usage.provider_reported is True


# ---------------------------------------------------------------------------
# 7. Request Cancellation & Timeout Handling
# ---------------------------------------------------------------------------


async def test_responses_provider_cancellation_and_timeout(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-cancel-timeout-1234567890")
    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=0)
    events: list[ProviderAttemptEvent] = []

    # 1. Pre-cancelled event -> 0 HTTP requests, 0 attempt events
    pre_cancel = asyncio.Event()
    pre_cancel.set()
    p_pre = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(lambda _r: (_ for _ in ()).throw(AssertionError("must not send"))),
        on_attempt_event=events.append,
    )
    with pytest.raises(ProviderCancelledError):
        await p_pre.complete(
            [ProviderMessage(role="user", content="hi")],
            [],
            timeout_s=3.0,
            max_output_tokens=100,
            cancel_event=pre_cancel,
        )
    await p_pre.aclose()
    assert events == []

    # 2. Timeout + mid-flight cancellation
    async def slow_handler(_r: httpx.Request) -> httpx.Response:
        await asyncio.sleep(2.0)
        return httpx.Response(200, json={"status": "completed", "output": []})

    p_slow = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(slow_handler), on_attempt_event=events.append)
    try:
        with pytest.raises(ProviderTimeoutError):
            await p_slow.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=0.06, max_output_tokens=100)
        assert [e.phase for e in events] == ["before_send", "timeout"]
        assert events[1].provably_unbilled is False

        events.clear()
        cancel_ev = asyncio.Event()
        task = asyncio.create_task(
            p_slow.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=5.0,
                max_output_tokens=100,
                cancel_event=cancel_ev,
            )
        )
        await asyncio.sleep(0.05)
        cancel_ev.set()
        with pytest.raises(ProviderCancelledError):
            await task
        assert [e.phase for e in events] == ["before_send", "cancelled"]
        assert events[1].provably_unbilled is False
    finally:
        await p_slow.aclose()

    # 3. httpx.ReadTimeout retried when max_retries=1 -> succeeds on attempt 2
    events.clear()
    cfg_retry = _make_config(tmp_path, model="gpt-6-luna", max_retries=1)
    call_num = {"n": 0}

    def timeout_then_ok(req: httpx.Request) -> httpx.Response:
        call_num["n"] += 1
        if call_num["n"] == 1:
            raise httpx.ReadTimeout("simulated read timeout", request=req)
        return httpx.Response(
            200,
            json={
                "status": "completed",
                "output": [{"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "recovered"}]}],
                "usage": {"input_tokens": 10, "output_tokens": 5, "total_tokens": 15},
            },
        )

    p_retry = OpenAIResponsesProvider(
        cfg_retry,
        transport=httpx.MockTransport(timeout_then_ok),
        retry_backoff_base_s=0.01,
        on_attempt_event=events.append,
    )
    try:
        resp = await p_retry.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=100)
    finally:
        await p_retry.aclose()

    assert resp.content == "recovered"
    assert resp.usage is not None and resp.usage.retry_count == 1
    assert [(e.attempt, e.phase) for e in events] == [
        (1, "before_send"),
        (1, "timeout"),
        (2, "before_send"),
        (2, "response_ok"),
    ]


# ---------------------------------------------------------------------------
# 8. API Error Handling (400 / 401 / 403 / 429 / 500 / Invalid JSON / Refusal) & Secret Redaction
# ---------------------------------------------------------------------------


async def test_responses_provider_error_handling_retries_and_secret_redaction(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    secret_key = "sk-responses-never-leak-secret-999999"
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", secret_key)
    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=1)
    install_redacting_log_filter(cfg)

    # Missing key -> explicit ProviderConfigError
    monkeypatch.delenv("ARIA_TEST_OPENAI_KEY")
    p_nokey = OpenAIResponsesProvider(cfg)
    with pytest.raises(ProviderConfigError) as exc_nokey:
        await p_nokey.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
    assert exc_nokey.value.code == "missing_api_key"
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", secret_key)

    # HTTP 400 -> no retry, provably_unbilled=True, secret redacted
    ev_400: list[ProviderAttemptEvent] = []
    p_400 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(lambda _r: httpx.Response(400, text=f"bad param {secret_key}")),
        on_attempt_event=ev_400.append,
    )
    with pytest.raises(ProviderResponseError) as exc_400:
        await p_400.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
    await p_400.aclose()
    assert exc_400.value.status_code == 400
    assert secret_key not in exc_400.value.message
    assert [(e.attempt, e.phase, e.provably_unbilled) for e in ev_400] == [
        (1, "before_send", False),
        (1, "http_error", True),
    ]

    # HTTP 401 -> no retry, provider_auth_error, provably_unbilled=True
    ev_401: list[ProviderAttemptEvent] = []
    p_401 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(lambda _r: httpx.Response(401, text=f"unauthorized Bearer {secret_key}")),
        on_attempt_event=ev_401.append,
    )
    with pytest.raises(ProviderResponseError) as exc_401:
        await p_401.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
    await p_401.aclose()
    assert exc_401.value.code == "provider_auth_error"
    assert exc_401.value.status_code == 401
    assert secret_key not in exc_401.value.message
    assert ev_401[-1].provably_unbilled is True

    # HTTP 429 -> retries with Retry-After, exhausted raises ProviderRateLimitError, redacts logs/errors
    ev_429: list[ProviderAttemptEvent] = []
    p_429 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(429, headers={"Retry-After": "0"}, text=f"limit {secret_key}")
        ),
        retry_backoff_base_s=0.01,
        on_attempt_event=ev_429.append,
    )
    with caplog.at_level(logging.WARNING, logger="aria"):
        with pytest.raises(ProviderRateLimitError) as exc_429:
            await p_429.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
    await p_429.aclose()
    assert exc_429.value.status_code == 429
    assert secret_key not in exc_429.value.message
    assert secret_key not in caplog.text
    assert [(e.attempt, e.phase, e.provably_unbilled) for e in ev_429] == [
        (1, "before_send", False),
        (1, "http_error", True),
        (2, "before_send", False),
        (2, "http_error", True),
    ]

    # HTTP 500 -> retries, provably_unbilled=False
    ev_500: list[ProviderAttemptEvent] = []
    p_500 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(lambda _r: httpx.Response(500, text="internal server error")),
        retry_backoff_base_s=0.01,
        on_attempt_event=ev_500.append,
    )
    with pytest.raises(ProviderResponseError) as exc_500:
        await p_500.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
    await p_500.aclose()
    assert exc_500.value.status_code == 500
    assert [(e.attempt, e.phase, e.provably_unbilled) for e in ev_500] == [
        (1, "before_send", False),
        (1, "http_error", False),
        (2, "before_send", False),
        (2, "http_error", False),
    ]

    # Invalid JSON / malformed payloads -> parse_error with provably_unbilled=False
    bad_payloads = [
        httpx.Response(200, text=f"not-json {secret_key}"),
        httpx.Response(200, json={"status": "completed"}),  # missing output
        httpx.Response(200, json={"status": "failed", "output": []}),
        httpx.Response(200, json={"error": {"message": f"upstream fail {secret_key}"}, "output": []}),
        httpx.Response(
            200,
            json={"status": "completed", "output": [{"type": "function_call", "name": "f", "arguments": "{bad"}]},
        ),
        httpx.Response(
            200,
            json={
                "status": "completed",
                "output": [{"type": "message", "role": "assistant", "content": [{"type": "refusal", "refusal": "cannot comply"}]}],
            },
        ),
    ]
    cfg_no_retry = _make_config(tmp_path, model="gpt-6-luna", max_retries=0)
    for bad_resp in bad_payloads:
        ev_bad: list[ProviderAttemptEvent] = []
        p_bad = OpenAIResponsesProvider(
            cfg_no_retry,
            transport=httpx.MockTransport(lambda _r, r=bad_resp: r),
            on_attempt_event=ev_bad.append,
        )
        with pytest.raises(ProviderResponseError) as exc_bad:
            await p_bad.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=2.0, max_output_tokens=50)
        await p_bad.aclose()
        assert secret_key not in exc_bad.value.message
        assert [e.phase for e in ev_bad] == ["before_send", "parse_error"]
        assert ev_bad[1].provably_unbilled is False
        assert secret_key not in (ev_bad[1].error_message or "")


# ---------------------------------------------------------------------------
# 9. Budget Guard Hook Blocking & Fail-Closed Propagation (Sync + Async Callbacks)
# ---------------------------------------------------------------------------


async def test_attempt_hook_blocks_before_send_and_propagates_fail_closed(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret_key = "sk-hook-secret-000111222"
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", secret_key)

    class _SentinelBudgetStop(RuntimeError):
        pass

    class _SentinelUsageMissing(RuntimeError):
        pass

    # 1. before_send blocks initial send completely (0 HTTP requests)
    http_calls = {"count": 0}

    def counting_handler(_r: httpx.Request) -> httpx.Response:
        http_calls["count"] += 1
        return httpx.Response(200, json={"status": "completed", "output": []})

    async def async_block_before_send(ev: ProviderAttemptEvent) -> None:
        if ev.phase == "before_send":
            # Verify request_body NEVER contains secret API key
            assert secret_key not in json.dumps(ev.request_body or {})
            raise _SentinelBudgetStop("budget ceiling reached")

    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=2)
    p = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(counting_handler))
    try:
        with pytest.raises(_SentinelBudgetStop):
            await p.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=3.0,
                max_output_tokens=100,
                on_attempt_event=async_block_before_send,
            )
    finally:
        await p.aclose()
    assert http_calls["count"] == 0

    # 2. before_send blocks RETRY (attempt 2) after 429 on attempt 1
    retry_calls = {"count": 0}
    seen_phases: list[tuple[int, str]] = []

    def rate_limit_handler(_r: httpx.Request) -> httpx.Response:
        retry_calls["count"] += 1
        return httpx.Response(429, headers={"Retry-After": "0"}, text="busy")

    def block_on_attempt_2(ev: ProviderAttemptEvent) -> None:
        seen_phases.append((ev.attempt, ev.phase))
        if ev.phase == "before_send" and ev.attempt == 2:
            raise _SentinelBudgetStop("retry exceeds remaining budget")

    p2 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(rate_limit_handler),
        retry_backoff_base_s=0.01,
    )
    try:
        with pytest.raises(_SentinelBudgetStop):
            await p2.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=3.0,
                max_output_tokens=100,
                on_attempt_event=block_on_attempt_2,
            )
    finally:
        await p2.aclose()
    assert retry_calls["count"] == 1
    assert seen_phases == [(1, "before_send"), (1, "http_error"), (2, "before_send")]

    # 3. response_ok fail-closed when usage is missing (no provider_reported usage)
    def fail_closed_on_missing_usage(ev: ProviderAttemptEvent) -> None:
        if ev.phase == "response_ok" and (ev.usage is None or not ev.usage.provider_reported):
            raise _SentinelUsageMissing("missing usage")

    p3 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(
                200,
                json={"status": "completed", "output": [{"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "ok"}]}]},
            )
        ),
    )
    try:
        with pytest.raises(_SentinelUsageMissing):
            await p3.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=3.0,
                max_output_tokens=100,
                on_attempt_event=fail_closed_on_missing_usage,
            )
    finally:
        await p3.aclose()


async def test_responses_provider_cancel_during_retry_backoff_and_transport_error(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-backoff-cancel-1234567890")
    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=2)

    # 1. Cancellation during 429 Retry-After backoff never fires a 2nd before_send
    ev_cancel: list[ProviderAttemptEvent] = []
    p_backoff = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(429, headers={"Retry-After": "4"}, text="rate limited")
        ),
        on_attempt_event=ev_cancel.append,
    )
    try:
        cancel_ev = asyncio.Event()
        task = asyncio.create_task(
            p_backoff.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=5.0,
                max_output_tokens=100,
                cancel_event=cancel_ev,
            )
        )
        await asyncio.sleep(0.05)
        cancel_ev.set()
        with pytest.raises(ProviderCancelledError):
            await asyncio.wait_for(task, timeout=1.0)
    finally:
        await p_backoff.aclose()
    assert [(e.attempt, e.phase, e.provably_unbilled) for e in ev_cancel] == [
        (1, "before_send", False),
        (1, "http_error", True),
    ]

    # 2. Transport error (ConnectError) emits transport_error (provably_unbilled=False) and retries
    ev_net: list[ProviderAttemptEvent] = []
    calls = {"n": 0}

    def flaky_net(req: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        if calls["n"] == 1:
            raise httpx.ConnectError("connection reset", request=req)
        return httpx.Response(
            200,
            json={
                "status": "completed",
                "output": [{"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "ok"}]}],
                "usage": {"input_tokens": 12, "output_tokens": 4, "total_tokens": 16},
            },
        )

    p_net = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(flaky_net),
        retry_backoff_base_s=0.01,
        on_attempt_event=ev_net.append,
    )
    try:
        resp = await p_net.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=80)
    finally:
        await p_net.aclose()
    assert resp.content == "ok"
    assert [(e.attempt, e.phase, e.provably_unbilled) for e in ev_net] == [
        (1, "before_send", False),
        (1, "transport_error", False),
        (2, "before_send", False),
        (2, "response_ok", False),
    ]


async def test_chat_completions_backward_compat_hooks_structured_and_malformed_usage(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-chat-compat-1234567890")
    cfg_resp = _make_config(tmp_path, model="gpt-6-luna", api_style="responses")
    cfg_chat = _make_config(
        tmp_path,
        model="gpt-6-luna",
        api_style="chat_completions",
        reasoning_effort="low",
        structured_output=True,
        max_retries=1,
    )

    # Protocol compliance check
    assert isinstance(OpenAIResponsesProvider(cfg_resp), ProviderPort)
    assert isinstance(OpenAICompatibleProvider(cfg_chat), ProviderPort)

    # Chat Completions with reasoning_effort="low" omits temperature, sends response_format, fires both hooks
    captured_bodies: list[dict[str, Any]] = []
    ctor_events: list[str] = []
    call_events: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url == httpx.URL("https://mock.openai.local/v1/chat/completions")
        captured_bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "model": "gpt-6-luna",
                "choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": "{}"}}],
                # Adversarial malformed usage (booleans & negatives) must be ignored -> usage=None
                "usage": {
                    "prompt_tokens": True,
                    "completion_tokens": -5,
                    "total_tokens": "100",
                },
            },
        )

    p_chat = OpenAICompatibleProvider(
        cfg_chat,
        transport=httpx.MockTransport(handler),
        on_attempt_event=lambda e: ctor_events.append(e.phase),
    )
    try:
        resp = await p_chat.complete(
            [ProviderMessage(role="user", content="ping")],
            [],
            timeout_s=3.0,
            max_output_tokens=100,
            on_attempt_event=lambda e: call_events.append(e.phase),
        )
    finally:
        await p_chat.aclose()

    assert captured_bodies[0]["reasoning_effort"] == "low"
    assert "temperature" not in captured_bodies[0]
    assert captured_bodies[0]["response_format"]["type"] == "json_schema"
    assert resp.usage is None  # Malformed booleans/negatives/strings rejected safely
    assert ctor_events == ["before_send", "response_ok"]
    assert call_events == ["before_send", "response_ok"]


async def test_prv_regressions_task_cancel_max_completion_tokens_url_sanitization_and_status(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_OPENAI_KEY", "sk-prv-regressions-1234567890")

    # PRV-001: Direct asyncio.Task.cancel() emits terminal cancelled event on both providers (sync & async cb)
    for api_style in ("responses", "chat_completions"):
        cfg = _make_config(tmp_path, model="gpt-6-luna", api_style=api_style, max_retries=0)
        events: list[ProviderAttemptEvent] = []
        started = asyncio.Event()

        async def async_record(ev: ProviderAttemptEvent) -> None:
            events.append(ev)

        async def hang(_req: httpx.Request) -> httpx.Response:
            started.set()
            await asyncio.sleep(10.0)
            return httpx.Response(200, json={})

        p = create_provider(cfg, transport=httpx.MockTransport(hang), on_attempt_event=async_record)
        try:
            task = asyncio.create_task(
                p.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=5.0, max_output_tokens=100)
            )
            await asyncio.wait_for(started.wait(), timeout=2.0)
            task.cancel()
            with pytest.raises(asyncio.CancelledError):
                await task
        finally:
            await p.aclose()
        assert [(e.attempt, e.phase, e.provably_unbilled) for e in events] == [
            (1, "before_send", False),
            (1, "cancelled", False),
        ]

    # PRV-002: GPT-6 on chat_completions uses max_completion_tokens (not max_tokens)
    chat_bodies: list[dict[str, Any]] = []
    p_gpt6_chat = OpenAICompatibleProvider(
        _make_config(tmp_path, model="gpt-6-luna", api_style="chat_completions"),
        transport=httpx.MockTransport(
            lambda r: (
                chat_bodies.append(json.loads(r.content.decode("utf-8"))),
                httpx.Response(200, json={"choices": [{"message": {"role": "assistant", "content": "ok"}}]}),
            )[1]
        ),
    )
    try:
        await p_gpt6_chat.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=300)
    finally:
        await p_gpt6_chat.aclose()
    assert chat_bodies[0]["max_completion_tokens"] == 300
    assert "max_tokens" not in chat_bodies[0]

    # PRV-003: endpoint_url strips userinfo & query params
    cfg_url = _make_config(tmp_path, model="gpt-6-luna", api_style="responses", max_retries=0)
    cfg_url.provider_base_url = "https://alice:topsecret@mock.openai.local:8443/v1?api_key=querysecret"
    url_events: list[ProviderAttemptEvent] = []
    p_url = OpenAIResponsesProvider(
        cfg_url,
        transport=httpx.MockTransport(lambda _r: httpx.Response(401, text="denied")),
        on_attempt_event=url_events.append,
    )
    try:
        with pytest.raises(ProviderResponseError):
            await p_url.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=50)
    finally:
        await p_url.aclose()
    assert len(url_events) == 2
    for ev in url_events:
        assert ev.endpoint_url == "https://mock.openai.local:8443/v1"
        assert "topsecret" not in ev.endpoint_url
        assert "querysecret" not in ev.endpoint_url

    # PRV-004: Reject non-terminal statuses (in_progress/queued) and omit empty function_call names
    cfg_status = _make_config(tmp_path, model="gpt-6-luna", api_style="responses", max_retries=0)
    for bad_status in ("in_progress", "queued"):
        p_st = OpenAIResponsesProvider(
            cfg_status,
            transport=httpx.MockTransport(lambda _r, s=bad_status: httpx.Response(200, json={"status": s, "output": []})),
        )
        with pytest.raises(ProviderResponseError) as exc_st:
            await p_st.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=50)
        await p_st.aclose()
        assert exc_st.value.code == "provider_response_failed"

    p_empty_fn = OpenAIResponsesProvider(cfg_status)
    serialized = p_empty_fn._serialize_input_items(
        [
            ProviderMessage(
                role="assistant",
                content="",
                tool_calls=[
                    {"id": "c_bad", "function": {"name": "", "arguments": "{}"}},
                    {"id": "c_ok", "function": {"name": "inspect_inventory", "arguments": "{}"}},
                ],
            )
        ]
    )
    assert len(serialized) == 1
    assert serialized[0]["name"] == "inspect_inventory"
