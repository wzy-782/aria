"""Phase 2 independent adversarial audit tests for @provider (OpenAI Responses & Chat Completions).

Zero paid API calls: all HTTP interactions use local httpx.MockTransport.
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
    OpenAICompatibleProvider,
    OpenAIResponsesProvider,
    ProviderAttemptEvent,
    ProviderConfigError,
    ProviderResponseError,
    create_provider,
    get_model_spec,
)
from aria.runtime.service import install_redacting_log_filter
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec


def _cfg(
    tmp_path: Path,
    *,
    model: str = "gpt-6-luna",
    api_style: str = "auto",
    base_url: str = "https://mock.openai.local/v1",
    reasoning_effort: str | None = None,
    structured_output: bool = False,
    max_retries: int = 1,
) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=tmp_path / "character",
        skills_dir=tmp_path / "skills",
        mode="live",
        provider_base_url=base_url,
        provider_model=model,
        provider_api_key_env="ARIA_VERIFIER_TEST_KEY",
        provider_api_style=api_style,
        provider_reasoning_effort=reasoning_effort,
        provider_structured_output=structured_output,
        provider_timeout_s=5.0,
        max_retries=max_retries,
        auth_token="verifier-local-auth-token-0123456789",
    )


def test_pricing_catalog_exact_official_rates_and_no_reasoning_double_count() -> None:
    expected = {
        "gpt-6-luna": (0.10, 0.01, 0.50),
        "gpt-6.1-terra": (1.00, 0.05, 5.00),
        "gpt-6.2-sol": (2.00, 0.10, 10.00),
    }
    for model_id, (in_p, cache_p, out_p) in expected.items():
        spec = get_model_spec(model_id)
        assert spec is not None
        assert spec.input_usd_per_1m == in_p
        assert spec.cached_input_usd_per_1m == cache_p
        assert spec.output_usd_per_1m == out_p
        assert spec.reasoning_tokens_included_in_output is True
        assert spec.long_context_threshold_tokens == 272_000

        # Exact boundary: 272_000 uses standard rates; 272_001 applies 2x in/cached, 1.5x out to ALL tokens
        short_cost = spec.compute_cost_usd(input_tokens=272_000, output_tokens=1_000, cached_input_tokens=100_000)
        assert short_cost == pytest.approx(
            (172_000 * in_p + 100_000 * cache_p + 1_000 * out_p) / 1_000_000.0
        )
        long_cost = spec.compute_cost_usd(input_tokens=272_001, output_tokens=1_000, cached_input_tokens=100_000)
        assert long_cost == pytest.approx(
            (172_001 * (in_p * 2.0) + 100_000 * (cache_p * 2.0) + 1_000 * (out_p * 1.5)) / 1_000_000.0
        )

        # Clamping adversarial cached_input_tokens > input_tokens never yields negative cost
        clamped = spec.compute_cost_usd(input_tokens=500, output_tokens=100, cached_input_tokens=9999)
        assert clamped == pytest.approx((500 * cache_p + 100 * out_p) / 1_000_000.0)

    # Fail-closed for any unverified/dated alias
    for unknown in ("gpt-6-luna-2026-12-01", "gpt-6.9-nova", "gpt-4.1-mini", ""):
        assert get_model_spec(unknown) is None


async def test_responses_multiturn_reasoning_cached_usage_and_cot_exclusion(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret = "sk-vrf-provider-secret-abc123456789"
    monkeypatch.setenv("ARIA_VERIFIER_TEST_KEY", secret)
    cfg = _cfg(
        tmp_path,
        model="gpt-6.2-sol",
        api_style="auto",
        reasoning_effort="low",
        structured_output=True,
    )
    provider = create_provider(cfg, transport=httpx.MockTransport(lambda _r: httpx.Response(200, json={})))
    assert isinstance(provider, OpenAIResponsesProvider)
    await provider.aclose()

    captured: list[dict[str, Any]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        body = json.loads(req.content.decode("utf-8"))
        captured.append(body)
        return httpx.Response(
            200,
            json={
                "id": "resp_vrf_1",
                "status": "completed",
                "model": "gpt-6.2-sol",
                "output": [
                    {
                        "type": "reasoning",
                        "id": "rs_secret",
                        "summary": [{"type": "summary_text", "text": "HIDDEN_CHAIN_OF_THOUGHT"}],
                    },
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [{"type": "output_text", "text": '{"dialogue":"先修好盾牌。"}'}],
                    },
                ],
                "usage": {
                    "input_tokens": 1800,
                    "input_tokens_details": {"cached_tokens": 1200},
                    "output_tokens": 500,
                    "output_tokens_details": {"reasoning_tokens": 420},
                    "total_tokens": 2300,
                },
            },
        )

    p = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    try:
        resp = await p.complete(
            [
                ProviderMessage(role="system", content="sys"),
                ProviderMessage(role="user", content="接下来干嘛？"),
                ProviderMessage(
                    role="assistant",
                    content="",
                    tool_calls=[
                        {
                            "id": "call_vrf_1",
                            "type": "function",
                            "function": {"name": "inspect_inventory", "arguments": "{}"},
                        }
                    ],
                ),
                ProviderMessage(role="tool", tool_call_id="call_vrf_1", name="inspect_inventory", content='{"ok":true}'),
            ],
            [ToolSpec(name="inspect_inventory", description="Inspect bag", parameters_schema={"type": "object", "properties": {}})],
            timeout_s=3.0,
            max_output_tokens=1000,
        )
    finally:
        await p.aclose()

    body = captured[0]
    assert "temperature" not in body
    assert body["reasoning"] == {"effort": "low"}
    assert "summary" not in body["reasoning"]
    assert body["text"]["format"]["type"] == "json_schema"
    assert body["tools"][0]["strict"] is False
    assert resp.content == '{"dialogue":"先修好盾牌。"}'
    assert "HIDDEN_CHAIN_OF_THOUGHT" not in resp.content
    assert resp.usage is not None
    # No double-counting of reasoning_tokens into completion_tokens
    assert resp.usage.prompt_tokens == 1800
    assert resp.usage.cached_input_tokens == 1200
    assert resp.usage.completion_tokens == 500
    assert resp.usage.reasoning_tokens == 420
    assert resp.usage.total_tokens == 2300


@pytest.mark.parametrize("api_style", ["responses", "chat_completions"])
async def test_adversarial_task_cancel_emits_terminal_attempt_event(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, api_style: str
) -> None:
    """PRV-001: Direct asyncio task cancellation mid-flight MUST emit a terminal attempt event
    so BudgetedProvider never leaks an orphaned active reservation on disk."""
    monkeypatch.setenv("ARIA_VERIFIER_TEST_KEY", "sk-vrf-cancel-1234567890")
    cfg = _cfg(tmp_path, model="gpt-6-luna", api_style=api_style, max_retries=0)
    events: list[ProviderAttemptEvent] = []
    started = asyncio.Event()

    async def hanging_handler(_req: httpx.Request) -> httpx.Response:
        started.set()
        await asyncio.sleep(10.0)
        return httpx.Response(200, json={})

    provider = create_provider(
        cfg,
        transport=httpx.MockTransport(hanging_handler),
        on_attempt_event=events.append,
    )
    try:
        task = asyncio.create_task(
            provider.complete(
                [ProviderMessage(role="user", content="ping")],
                [],
                timeout_s=5.0,
                max_output_tokens=100,
            )
        )
        await asyncio.wait_for(started.wait(), timeout=2.0)
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    finally:
        await provider.aclose()

    assert [e.phase for e in events] == ["before_send", "cancelled"], (
        f"PRV-001: {api_style} leaked before_send without terminal event on task.cancel(): "
        f"{[e.phase for e in events]}"
    )
    assert events[1].provably_unbilled is False


async def test_adversarial_chat_completions_gpt6_uses_max_completion_tokens(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """PRV-002: GPT-6/reasoning models on /v1/chat/completions require max_completion_tokens,
    while legacy models (test-model-v1 / gpt-4.1-mini) keep max_tokens for backward compat."""
    monkeypatch.setenv("ARIA_VERIFIER_TEST_KEY", "sk-vrf-maxtok-1234567890")
    bodies: list[dict[str, Any]] = []

    def handler(req: httpx.Request) -> httpx.Response:
        bodies.append(json.loads(req.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "model": bodies[-1]["model"],
                "choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": "ok"}}],
                "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15},
            },
        )

    # GPT-6 on chat_completions -> max_completion_tokens (NOT deprecated max_tokens)
    p_gpt6 = OpenAICompatibleProvider(
        _cfg(tmp_path, model="gpt-6-luna", api_style="chat_completions"),
        transport=httpx.MockTransport(handler),
    )
    try:
        await p_gpt6.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=250)
    finally:
        await p_gpt6.aclose()

    assert "max_completion_tokens" in bodies[0], f"PRV-002: GPT-6 Chat Completions missing max_completion_tokens: {bodies[0]}"
    assert bodies[0]["max_completion_tokens"] == 250
    assert "max_tokens" not in bodies[0]

    # Legacy model -> preserves max_tokens
    p_legacy = OpenAICompatibleProvider(
        _cfg(tmp_path, model="test-model-v1", api_style="chat_completions"),
        transport=httpx.MockTransport(handler),
    )
    try:
        await p_legacy.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=250)
    finally:
        await p_legacy.aclose()

    assert bodies[1]["max_tokens"] == 250


@pytest.mark.parametrize("api_style", ["responses", "chat_completions"])
async def test_adversarial_endpoint_url_redacts_query_and_userinfo(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, api_style: str, caplog: pytest.LogCaptureFixture
) -> None:
    """PRV-003: ProviderAttemptEvent.endpoint_url MUST strip credentials & query params."""
    secret = "sk-vrf-urlsecret-9988776655"
    monkeypatch.setenv("ARIA_VERIFIER_TEST_KEY", secret)
    cfg = _cfg(
        tmp_path,
        model="gpt-6-luna",
        api_style=api_style,
        base_url="https://user:superpass@mock.openai.local/v1?api_key=leakme123",
        max_retries=0,
    )
    install_redacting_log_filter(cfg)
    events: list[ProviderAttemptEvent] = []

    provider = create_provider(
        cfg,
        transport=httpx.MockTransport(lambda _r: httpx.Response(401, text=f"bad {secret}")),
        on_attempt_event=events.append,
    )
    try:
        with caplog.at_level(logging.DEBUG, logger="aria"):
            with pytest.raises(ProviderResponseError):
                await provider.complete(
                    [ProviderMessage(role="user", content="hi")],
                    [],
                    timeout_s=3.0,
                    max_output_tokens=100,
                )
    finally:
        await provider.aclose()

    assert len(events) == 2
    for ev in events:
        assert "superpass" not in ev.endpoint_url, f"PRV-003: userinfo leaked in endpoint_url: {ev.endpoint_url}"
        assert "leakme123" not in ev.endpoint_url, f"PRV-003: query secret leaked in endpoint_url: {ev.endpoint_url}"
        assert secret not in (ev.error_message or "")
    assert secret not in caplog.text


async def test_adversarial_responses_rejects_non_terminal_status_and_empty_tool_name(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """PRV-004: Responses API must reject non-terminal statuses (in_progress/queued) and never emit empty function_call names."""
    monkeypatch.setenv("ARIA_VERIFIER_TEST_KEY", "sk-vrf-status-1234567890")
    cfg = _cfg(tmp_path, model="gpt-6-luna", api_style="responses", max_retries=0)

    for bad_status in ("in_progress", "queued"):
        events: list[ProviderAttemptEvent] = []
        p = OpenAIResponsesProvider(
            cfg,
            transport=httpx.MockTransport(
                lambda _r, s=bad_status: httpx.Response(200, json={"status": s, "output": []})
            ),
            on_attempt_event=events.append,
        )
        try:
            with pytest.raises(ProviderResponseError):
                await p.complete([ProviderMessage(role="user", content="hi")], [], timeout_s=3.0, max_output_tokens=100)
        finally:
            await p.aclose()
        assert [e.phase for e in events] == ["before_send", "parse_error"]

    # Empty tool_call name in message history must not serialize as invalid {"type":"function_call","name":""}
    captured: list[dict[str, Any]] = []
    p2 = OpenAIResponsesProvider(
        cfg,
        transport=httpx.MockTransport(
            lambda r: (
                captured.append(json.loads(r.content.decode("utf-8"))),
                httpx.Response(
                    200,
                    json={
                        "status": "completed",
                        "output": [{"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "ok"}]}],
                        "usage": {"input_tokens": 5, "output_tokens": 2, "total_tokens": 7},
                    },
                ),
            )[1]
        ),
    )
    try:
        await p2.complete(
            [
                ProviderMessage(role="user", content="hi"),
                ProviderMessage(role="assistant", content="", tool_calls=[{"id": "c1", "function": {"name": "", "arguments": "{}"}}]),
            ],
            [],
            timeout_s=3.0,
            max_output_tokens=50,
        )
    finally:
        await p2.aclose()

    fc_items = [it for it in captured[0]["input"] if it.get("type") == "function_call"]
    assert all(it.get("name") for it in fc_items), f"PRV-004: serialized invalid empty function_call name: {fc_items}"
