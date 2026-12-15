"""Unit tests for OpenAICompatibleProvider (via synthetic httpx transport) and DeterministicFakeProvider."""

from __future__ import annotations

import asyncio
import json
import logging
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.providers import (
    CONTEXT_END_MARKER,
    CONTEXT_START_MARKER,
    DeterministicFakeProvider,
    OpenAICompatibleProvider,
    ProviderCancelledError,
    ProviderConfigError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
    create_provider,
)
from aria.runtime.service import install_redacting_log_filter
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec


def _make_config(tmp_path: Path, *, mode: str = "live", max_retries: int = 1) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        mode=mode,
        provider_base_url="https://mock.provider.local/v1",
        provider_model="test-model-v1",
        provider_api_key_env="ARIA_TEST_LLM_KEY",
        provider_timeout_s=5.0,
        max_retries=max_retries,
        auth_token="local-token-supersecret-1234567890",
    )


async def test_openai_provider_missing_key_raises_no_fake_fallback(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("ARIA_TEST_LLM_KEY", raising=False)
    cfg = _make_config(tmp_path, mode="live")
    provider = create_provider(cfg)
    assert isinstance(provider, OpenAICompatibleProvider)
    assert provider.mode == "live"

    with pytest.raises(ProviderConfigError) as exc_info:
        await provider.complete(
            [ProviderMessage(role="user", content="hi")],
            [],
            timeout_s=2.0,
            max_output_tokens=100,
        )
    assert exc_info.value.code == "missing_api_key"


async def test_openai_provider_tool_call_and_usage_parsing(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret_key = "sk-live-secretkey1234567890"
    monkeypatch.setenv("ARIA_TEST_LLM_KEY", secret_key)
    cfg = _make_config(tmp_path, mode="live")
    recorded_requests: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url == httpx.URL("https://mock.provider.local/v1/chat/completions")
        assert request.headers["Authorization"] == f"Bearer {secret_key}"
        body = json.loads(request.content.decode("utf-8"))
        recorded_requests.append(body)
        return httpx.Response(
            200,
            json={
                "model": "test-model-v1",
                "choices": [
                    {
                        "index": 0,
                        "finish_reason": "tool_calls",
                        "message": {
                            "role": "assistant",
                            "content": None,
                            "tool_calls": [
                                {
                                    "id": "call_abc",
                                    "type": "function",
                                    "function": {
                                        "name": "lookup_recipe",
                                        "arguments": json.dumps({"item_id": "minecraft:shield"}),
                                    },
                                }
                            ],
                        },
                    }
                ],
                "usage": {
                    "prompt_tokens": 120,
                    "completion_tokens": 24,
                    "total_tokens": 144,
                },
            },
        )

    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(handler))
    try:
        resp = await provider.complete(
            [
                ProviderMessage(role="system", content="sys"),
                ProviderMessage(role="user", content="我们接下来干嘛？"),
            ],
            [
                ToolSpec(
                    name="lookup_recipe",
                    description="Lookup recipe",
                    parameters_schema={"type": "object", "properties": {"item_id": {"type": "string"}}},
                )
            ],
            timeout_s=3.0,
            max_output_tokens=200,
        )
    finally:
        await provider.aclose()

    assert len(recorded_requests) == 1
    assert recorded_requests[0]["model"] == "test-model-v1"
    assert recorded_requests[0]["tools"][0]["function"]["name"] == "lookup_recipe"
    assert len(resp.tool_calls) == 1
    assert resp.tool_calls[0].call_id == "call_abc"
    assert resp.tool_calls[0].name == "lookup_recipe"
    assert resp.tool_calls[0].arguments == {"item_id": "minecraft:shield"}
    assert resp.usage is not None
    assert resp.usage.provider_reported is True
    assert resp.usage.total_tokens == 144


async def test_openai_provider_retries_on_429_and_5xx_then_succeeds(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_LLM_KEY", "sk-retry-test-1234567890")
    cfg = _make_config(tmp_path, mode="live", max_retries=2)
    attempts = {"count": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        attempts["count"] += 1
        if attempts["count"] == 1:
            return httpx.Response(429, headers={"Retry-After": "0"}, text="rate limit")
        if attempts["count"] == 2:
            return httpx.Response(503, text="service unavailable")
        return httpx.Response(
            200,
            json={
                "choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": '{"dialogue":"ok"}'}}],
            },
        )

    provider = OpenAICompatibleProvider(
        cfg, transport=httpx.MockTransport(handler), retry_backoff_base_s=0.01
    )
    try:
        resp = await provider.complete(
            [ProviderMessage(role="user", content="ping")],
            [],
            timeout_s=3.0,
            max_output_tokens=100,
        )
    finally:
        await provider.aclose()

    assert attempts["count"] == 3
    assert resp.content == '{"dialogue":"ok"}'
    # No usage object in response -> must stay None (never invent tokens)
    assert resp.usage is None


async def test_openai_provider_429_exhausted_and_redacts_secrets(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    secret_key = "sk-never-leak-this-secret-99999"
    monkeypatch.setenv("ARIA_TEST_LLM_KEY", secret_key)
    cfg = _make_config(tmp_path, mode="live", max_retries=1)
    install_redacting_log_filter(cfg)

    def handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(429, text=f"Rate limit for Bearer {secret_key} key={secret_key}")

    provider = OpenAICompatibleProvider(
        cfg, transport=httpx.MockTransport(handler), retry_backoff_base_s=0.01
    )
    with caplog.at_level(logging.WARNING, logger="aria"):
        with pytest.raises(ProviderRateLimitError) as exc_info:
            await provider.complete(
                [ProviderMessage(role="user", content="ping")],
                [],
                timeout_s=3.0,
                max_output_tokens=100,
            )
    await provider.aclose()

    assert exc_info.value.code == "provider_rate_limited"
    assert secret_key not in exc_info.value.message
    assert secret_key not in caplog.text


async def test_openai_provider_invalid_json_and_bad_tool_args(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_LLM_KEY", "sk-badjson-1234567890")
    cfg = _make_config(tmp_path, mode="live", max_retries=0)

    bad_body_provider = OpenAICompatibleProvider(
        cfg,
        transport=httpx.MockTransport(lambda _r: httpx.Response(200, text="<html>not json</html>")),
    )
    with pytest.raises(ProviderResponseError) as exc1:
        await bad_body_provider.complete(
            [ProviderMessage(role="user", content="hi")],
            [],
            timeout_s=2.0,
            max_output_tokens=100,
        )
    await bad_body_provider.aclose()
    assert exc1.value.code == "provider_invalid_response"

    bad_args_provider = OpenAICompatibleProvider(
        cfg,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(
                200,
                json={
                    "choices": [
                        {
                            "message": {
                                "role": "assistant",
                                "content": "",
                                "tool_calls": [
                                    {
                                        "id": "call_1",
                                        "type": "function",
                                        "function": {"name": "lookup_recipe", "arguments": "{bad-json"},
                                    }
                                ],
                            }
                        }
                    ]
                },
            )
        ),
    )
    with pytest.raises(ProviderResponseError) as exc2:
        await bad_args_provider.complete(
            [ProviderMessage(role="user", content="hi")],
            [],
            timeout_s=2.0,
            max_output_tokens=100,
        )
    await bad_args_provider.aclose()
    assert exc2.value.code == "provider_invalid_response"


async def test_openai_provider_timeout_and_in_flight_cancellation(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_TEST_LLM_KEY", "sk-cancel-1234567890")
    cfg = _make_config(tmp_path, mode="live", max_retries=0)

    async def slow_handler(_request: httpx.Request) -> httpx.Response:
        await asyncio.sleep(2.0)
        return httpx.Response(200, json={"choices": [{"message": {"content": "late"}}]})

    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(slow_handler))
    try:
        # 1. Timeout
        with pytest.raises(ProviderTimeoutError):
            await provider.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=0.08,
                max_output_tokens=100,
            )

        # 2. Mid-flight cancellation
        cancel_ev = asyncio.Event()
        task = asyncio.create_task(
            provider.complete(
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
    finally:
        await provider.aclose()

    # 3. Cancellation during 429 Retry-After backoff
    cfg_retry = _make_config(tmp_path, mode="live", max_retries=2)
    backoff_provider = OpenAICompatibleProvider(
        cfg_retry,
        transport=httpx.MockTransport(
            lambda _r: httpx.Response(429, headers={"Retry-After": "4"}, text="rate limited")
        ),
    )
    try:
        cancel_ev2 = asyncio.Event()
        t2 = asyncio.create_task(
            backoff_provider.complete(
                [ProviderMessage(role="user", content="hi")],
                [],
                timeout_s=5.0,
                max_output_tokens=100,
                cancel_event=cancel_ev2,
            )
        )
        await asyncio.sleep(0.05)
        cancel_ev2.set()
        with pytest.raises(ProviderCancelledError):
            await asyncio.wait_for(t2, timeout=1.0)
    finally:
        await backoff_provider.aclose()


async def test_fake_provider_drives_tools_and_is_counterfactual() -> None:
    provider = DeterministicFakeProvider()
    assert provider.mode == "fake"
    assert provider.provider_name == "deterministic_fake"

    ctx_a = {
        "player_message": "我们接下来干嘛？",
        "snapshot": {
            "inventory": [{"item_id": "minecraft:iron_ingot", "count": 1}],
            "available_local_recipes": [{"recipe_id": "minecraft:shield", "output_item_id": "minecraft:shield"}],
        },
        "planning": {
            "recommended_tools": ["lookup_recipe"],
            "recommended_option": {
                "title": "找盔甲匠换铁胸甲",
                "summary": "绿宝石足够换取已观察到的铁胸甲交易",
                "evidence_ids": ["ev-trade-1"],
                "missing_prerequisites": [],
                "reconsider_when": ["trade exhausted"],
            },
            "evidence": [{"evidence_id": "ev-trade-1", "fact": "armorer trade 6 emerald -> iron_chestplate"}],
        },
        "memory": {},
    }
    ctx_b = {
        "player_message": "我们接下来干嘛？",
        "snapshot": {
            "inventory": [{"item_id": "minecraft:bread", "count": 1}],
            "player_state": {"food_level": 6},
        },
        "planning": {
            "recommended_tools": [],
            "recommended_option": {
                "title": "先备足口粮再探高塔",
                "summary": "面包紧缺，先补食物和核对新遗物",
                "evidence_ids": ["ev-tower-1"],
                "missing_prerequisites": ["更多食物"],
                "reconsider_when": ["food >= 8"],
            },
            "evidence": [{"evidence_id": "ev-tower-1", "fact": "river tower bookmarked"}],
        },
        "memory": {},
    }

    tools = [
        ToolSpec(
            name="lookup_recipe",
            description="Lookup recipe",
            parameters_schema={"type": "object", "properties": {"item_id": {"type": "string"}}},
        )
    ]

    # Step 1: ctx_a requests recommended tool first
    msg_a = ProviderMessage(role="user", content=f"{CONTEXT_START_MARKER}\n{json.dumps(ctx_a)}\n{CONTEXT_END_MARKER}")
    r1 = await provider.complete([msg_a], tools, timeout_s=2.0, max_output_tokens=300)
    assert len(r1.tool_calls) == 1
    assert r1.tool_calls[0].name == "lookup_recipe"
    assert r1.tool_calls[0].arguments["item_id"] == "minecraft:shield"
    assert r1.usage is None

    # Step 2: after tool result with overridden recipe requiring 2 iron, fake provider computes missing count = 1
    tool_msg = ProviderMessage(
        role="tool",
        name="lookup_recipe",
        tool_call_id=r1.tool_calls[0].call_id,
        content=json.dumps(
            {
                "tool_name": "lookup_recipe",
                "available": True,
                "data": {
                    "recipe": {
                        "output_item_id": "minecraft:shield",
                        "overrides_vanilla": True,
                        "ingredients": [{"item_id": "minecraft:iron_ingot", "count": 2}],
                    }
                },
                "evidence": [{"evidence_id": "ev-rec-override", "fact": "shield requires 2 iron"}],
            }
        ),
    )
    r2 = await provider.complete([msg_a, tool_msg], tools, timeout_s=2.0, max_output_tokens=300)
    assert not r2.tool_calls
    out_a = json.loads(r2.content)
    assert "铁胸甲" in out_a["dialogue"]
    assert "iron_ingot还差1个" in out_a["dialogue"]
    assert "ev-rec-override" in out_a["cited_evidence_ids"]
    assert out_a["action"]["type"] == "NONE"

    # Counterfactual ctx_b gives completely different grounded answer with zero mention of ctx_a's trade
    msg_b = ProviderMessage(role="user", content=f"{CONTEXT_START_MARKER}\n{json.dumps(ctx_b)}\n{CONTEXT_END_MARKER}")
    r_b = await provider.complete([msg_b], tools, timeout_s=2.0, max_output_tokens=300)
    out_b = json.loads(r_b.content)
    assert "高塔" in out_b["dialogue"]
    assert "铁胸甲" not in out_b["dialogue"]
    assert "ev-tower-1" in out_b["cited_evidence_ids"]
