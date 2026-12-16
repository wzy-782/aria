"""End-to-end mocked-transport tests for anti-bypass BudgetedProvider with live providers."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any, Literal

import httpx
import pytest

from aria.budget import (
    BudgetAuthorizationError,
    BudgetController,
    BudgetExceededError,
    BudgetedProvider,
    PricingUnknownError,
    UsageUnknownError,
)
from aria.providers import (
    DeterministicFakeProvider,
    OpenAICompatibleProvider,
    OpenAIResponsesProvider,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
)
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage, ProviderResponse
from aria.shared.schemas import ToolSpec, UsageStats


def _make_config(
    tmp_path: Path,
    *,
    model: str = "gpt-6.1-terra",
    api_style: str = "responses",
    max_retries: int = 2,
    reasoning_effort: str | None = "low",
    api_key_env: str = "ARIA_LLM_API_KEY",
) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        mode="live",
        provider_base_url="https://mock.openai.local/v1",
        provider_model=model,
        provider_api_key_env=api_key_env,
        provider_api_style=api_style,
        provider_reasoning_effort=reasoning_effort,
        provider_timeout_s=5.0,
        max_retries=max_retries,
        auth_token="local-token-supersecret-1234567890",
    )


def _responses_ok_payload(
    *,
    model: str = "gpt-6.1-terra",
    text: str = '{"dialogue":"先把盾做出来。"}',
    input_tokens: int = 2_000,
    cached_tokens: int = 1_000,
    output_tokens: int = 300,
    reasoning_tokens: int = 120,
    function_call: dict[str, Any] | None = None,
) -> dict[str, Any]:
    output: list[dict[str, Any]] = []
    if function_call is not None:
        output.append(function_call)
    else:
        output.append(
            {
                "type": "message",
                "role": "assistant",
                "content": [{"type": "output_text", "text": text}],
            }
        )
    return {
        "id": "resp_test_001",
        "object": "response",
        "status": "completed",
        "model": model,
        "output": output,
        "usage": {
            "input_tokens": input_tokens,
            "input_tokens_details": {"cached_tokens": cached_tokens},
            "output_tokens": output_tokens,
            "output_tokens_details": {"reasoning_tokens": reasoning_tokens},
            "total_tokens": input_tokens + output_tokens,
        },
    }


def test_budgeted_provider_enforces_caller_authorization_live_mode_and_known_pricing(
    tmp_path: Path,
) -> None:
    ctrl = BudgetController(tmp_path / "ledger.json")
    cfg = _make_config(tmp_path, model="gpt-6.1-terra")
    inner = OpenAIResponsesProvider(cfg)

    for unauthorized in ("", "provider", "analysis", "optimizer", "verifier", "admin"):
        with pytest.raises(BudgetAuthorizationError):
            BudgetedProvider(inner, ctrl, authorized_caller=unauthorized)

    # Rejects wrapping DeterministicFakeProvider (mode='fake')
    with pytest.raises(BudgetAuthorizationError):
        BudgetedProvider(DeterministicFakeProvider(), ctrl, authorized_caller="benchmark")

    # Rejects unknown/unverified model pricing fail-closed at construction
    unknown_cfg = _make_config(tmp_path, model="gpt-99-unknown")
    unknown_inner = OpenAIResponsesProvider(unknown_cfg)
    with pytest.raises(PricingUnknownError):
        BudgetedProvider(unknown_inner, ctrl, authorized_caller="benchmark")


async def test_budgeted_responses_provider_reconciles_cached_and_reasoning_tokens(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret_key = "sk-live-secret-budget-test-1234567890"
    monkeypatch.setenv("ARIA_LLM_API_KEY", secret_key)

    ctrl = BudgetController(tmp_path / "ledger.json")
    cfg = _make_config(tmp_path, model="gpt-6.1-terra", reasoning_effort="low")

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url == httpx.URL("https://mock.openai.local/v1/responses")
        assert request.headers["Authorization"] == f"Bearer {secret_key}"
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model="gpt-6.1-terra",
                input_tokens=2_000,
                cached_tokens=1_000,
                output_tokens=300,
                reasoning_tokens=120,
            ),
        )

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler), retry_backoff_base_s=0.0)
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")
    try:
        with guarded.turn_context(scenario_id="eval-19", turn_id="t1"):
            resp = await guarded.complete(
                [ProviderMessage(role="user", content="我们接下来干嘛？")],
                [],
                timeout_s=3.0,
                max_output_tokens=450,
            )
    finally:
        await guarded.aclose()

    # Exact cost on gpt-6.1-terra ($1.00/1M in, $0.05/1M cached, $5.00/1M out):
    # 1,000 uncached * $1/1M ($0.001) + 1,000 cached * $0.05/1M ($0.00005) + 300 out * $5/1M ($0.0015) = $0.00255
    expected_cost = 0.00255
    assert resp.usage is not None
    assert resp.usage.provider_reported is True
    assert resp.usage.prompt_tokens == 2_000
    assert resp.usage.cached_input_tokens == 1_000
    assert resp.usage.completion_tokens == 300
    assert resp.usage.reasoning_tokens == 120
    assert resp.usage.estimated_cost_usd == pytest.approx(expected_cost)
    assert resp.usage.inference_requests == 1
    assert resp.usage.retry_count == 0

    snap = ctrl.snapshot()
    assert snap["committed_usd"] == pytest.approx(expected_cost)
    assert snap["total_accounted_usd"] == pytest.approx(expected_cost)
    assert snap["active_reserved_usd"] == 0.0
    assert snap["request_count"] == 1
    assert snap["retry_count"] == 0
    assert snap["totals_tokens"]["reasoning_tokens"] == 120
    assert snap["totals_tokens"]["cached_input_tokens"] == 1_000

    # Zero secret leakage in persisted ledger
    assert secret_key not in (tmp_path / "ledger.json").read_text(encoding="utf-8")


async def test_budgeted_provider_tracks_429_release_and_503_ambiguous_retention_across_retries(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-retry-secret-1234567890")
    ctrl = BudgetController(tmp_path / "ledger.json")
    cfg = _make_config(tmp_path, model="gpt-6.2-sol", max_retries=2, reasoning_effort="low")
    calls = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        if calls["n"] == 1:
            return httpx.Response(429, headers={"Retry-After": "0"}, text="rate limited")
        if calls["n"] == 2:
            return httpx.Response(503, headers={"Retry-After": "0"}, text="upstream unavailable")
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model="gpt-6.2-sol",
                input_tokens=1_000,
                cached_tokens=0,
                output_tokens=200,
                reasoning_tokens=50,
            ),
        )

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler), retry_backoff_base_s=0.0)
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")
    try:
        with guarded.turn_context(scenario_id="eval-25", turn_id="t1"):
            resp = await guarded.complete(
                [ProviderMessage(role="user", content="现在该去哪里？")],
                [],
                timeout_s=5.0,
                max_output_tokens=300,
            )
    finally:
        await guarded.aclose()

    assert calls["n"] == 3
    entries = ctrl.list_entries(scenario_id="eval-25", turn_id="t1")
    assert len(entries) == 3
    assert [e.attempt for e in entries] == [1, 2, 3]
    assert entries[0].status == "released_unbilled"
    assert entries[0].accounted_cost_usd == 0.0
    assert entries[1].status == "ambiguous_retained"
    assert entries[1].accounted_cost_usd == entries[1].estimated_cost_usd
    assert entries[1].accounted_cost_usd > 0.0
    assert entries[2].status == "completed"
    # 1,000 * $2/1M ($0.002) + 200 * $10/1M ($0.002) = $0.004
    assert entries[2].actual_cost_usd == pytest.approx(0.004)

    snap = ctrl.snapshot()
    assert snap["request_count"] == 3
    assert snap["retry_count"] == 2
    assert snap["released_unbilled_count"] == 1
    assert snap["ambiguous_request_count"] == 1
    assert snap["completed_request_count"] == 1
    assert snap["committed_usd"] == pytest.approx(0.004)
    assert snap["ambiguous_retained_usd"] == pytest.approx(entries[1].estimated_cost_usd)
    assert snap["total_accounted_usd"] == pytest.approx(0.004 + entries[1].estimated_cost_usd)

    assert resp.usage is not None
    assert resp.usage.inference_requests == 3
    assert resp.usage.retry_count == 2
    assert resp.usage.estimated_cost_usd == pytest.approx(snap["total_accounted_usd"])


async def test_budgeted_provider_blocks_before_http_send_when_ceiling_hit(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-block-send-1234567890")
    ctrl = BudgetController(tmp_path / "ledger.json")
    # Pre-spend $8.999 so any gpt-6.2-sol call exceeds $9.00 operational ceiling
    ctrl.reserve("gpt-6.2-sol", 8.999, purpose="prior_runs")

    cfg = _make_config(tmp_path, model="gpt-6.2-sol", reasoning_effort="medium")
    transport_hits = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        transport_hits["n"] += 1
        return httpx.Response(200, json=_responses_ok_payload(model="gpt-6.2-sol"))

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")
    try:
        with pytest.raises(BudgetExceededError):
            await guarded.complete(
                [ProviderMessage(role="user", content="我们接下来干嘛？")],
                [],
                timeout_s=3.0,
                max_output_tokens=450,
            )
    finally:
        await guarded.aclose()

    # Zero HTTP traffic sent when reservation fails!
    assert transport_hits["n"] == 0
    assert ctrl.snapshot()["total_accounted_usd"] == pytest.approx(8.999)


async def test_budgeted_provider_timeout_401_and_missing_usage_fail_closed(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-failclosed-1234567890")
    ctrl = BudgetController(tmp_path / "ledger.json")

    # 1. Timeout -> retains conservative reservation permanently
    cfg_t = _make_config(tmp_path, model="gpt-6.1-terra", max_retries=0, reasoning_effort="low")

    def timeout_handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("simulated socket timeout", request=request)

    p_timeout = BudgetedProvider(
        OpenAIResponsesProvider(cfg_t, transport=httpx.MockTransport(timeout_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(ProviderTimeoutError):
            await p_timeout.complete(
                [ProviderMessage(role="user", content="超时测试")],
                [],
                timeout_s=2.0,
                max_output_tokens=300,
            )
    finally:
        await p_timeout.aclose()

    snap_after_timeout = ctrl.snapshot()
    assert snap_after_timeout["ambiguous_retained_usd"] > 0.0
    retained_after_timeout = snap_after_timeout["ambiguous_retained_usd"]

    # 2. HTTP 401 -> provably unbilled -> released (0 added spend)
    def auth_fail_handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(401, text="invalid api key sk-failclosed-1234567890")

    p_401 = BudgetedProvider(
        OpenAIResponsesProvider(cfg_t, transport=httpx.MockTransport(auth_fail_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(ProviderResponseError):
            await p_401.complete(
                [ProviderMessage(role="user", content="认证失败")],
                [],
                timeout_s=2.0,
                max_output_tokens=300,
            )
    finally:
        await p_401.aclose()

    assert ctrl.snapshot()["total_accounted_usd"] == pytest.approx(retained_after_timeout)
    assert ctrl.snapshot()["released_unbilled_count"] == 1

    # 3. HTTP 200 missing usage -> raises UsageUnknownError AND permanently retains conservative estimate
    def no_usage_handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "id": "resp_no_usage",
                "status": "completed",
                "model": "gpt-6.1-terra",
                "output": [
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [{"type": "output_text", "text": '{"dialogue":"ok"}'}],
                    }
                ],
            },
        )

    p_no_usage = BudgetedProvider(
        OpenAIResponsesProvider(cfg_t, transport=httpx.MockTransport(no_usage_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(UsageUnknownError):
            await p_no_usage.complete(
                [ProviderMessage(role="user", content="缺 usage 测试")],
                [],
                timeout_s=2.0,
                max_output_tokens=300,
            )
    finally:
        await p_no_usage.aclose()

    snap_final = ctrl.snapshot()
    assert snap_final["ambiguous_retained_usd"] > retained_after_timeout
    assert snap_final["ambiguous_request_count"] == 2
    assert "sk-failclosed-1234567890" not in (tmp_path / "ledger.json").read_text(encoding="utf-8")


async def test_budgeted_provider_multi_turn_tool_followup_and_chat_completions(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-tool-followup-1234567890")
    ctrl = BudgetController(tmp_path / "ledger.json")
    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=0, reasoning_effort="none")
    round_num = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        round_num["n"] += 1
        if round_num["n"] == 1:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model="gpt-6-luna",
                    input_tokens=1_500,
                    cached_tokens=0,
                    output_tokens=100,
                    reasoning_tokens=0,
                    function_call={
                        "type": "function_call",
                        "call_id": "call_recipe_1",
                        "name": "query_recipes",
                        "arguments": '{"item_id":"minecraft:shield"}',
                    },
                ),
            )
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model="gpt-6-luna",
                input_tokens=2_500,
                cached_tokens=1_500,
                output_tokens=200,
                reasoning_tokens=0,
            ),
        )

    tools = [
        ToolSpec(
            name="query_recipes",
            description="查询配方",
            parameters_schema={"type": "object", "properties": {"item_id": {"type": "string"}}},
        )
    ]
    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")
    try:
        with guarded.turn_context(scenario_id="eval-26", turn_id="t2"):
            r1 = await guarded.complete(
                [ProviderMessage(role="user", content="帮我看看盾牌差什么材料")],
                tools,
                timeout_s=3.0,
                max_output_tokens=300,
            )
            assert len(r1.tool_calls) == 1
            r2 = await guarded.complete(
                [
                    ProviderMessage(role="user", content="帮我看看盾牌差什么材料"),
                    ProviderMessage(
                        role="assistant",
                        content="",
                        tool_calls=[
                            {
                                "id": "call_recipe_1",
                                "type": "function",
                                "function": {"name": "query_recipes", "arguments": '{"item_id":"minecraft:shield"}'},
                            }
                        ],
                    ),
                    ProviderMessage(
                        role="tool",
                        tool_call_id="call_recipe_1",
                        name="query_recipes",
                        content='{"ingredients":[{"item_id":"minecraft:iron_ingot","count":1}]}',
                    ),
                ],
                tools,
                timeout_s=3.0,
                max_output_tokens=300,
            )
            assert r2.content
    finally:
        await guarded.aclose()

    summary = ctrl.summarize_entries(scenario_id="eval-26", turn_id="t2")
    assert summary["inference_requests"] == 2
    assert summary["completed_requests"] == 2
    assert summary["tool_followup_requests"] == 1
    assert summary["prompt_tokens"] == 4_000
    assert summary["cached_input_tokens"] == 1_500
    assert summary["completion_tokens"] == 300
    # Round 1: 1500*$0.10/1M ($0.00015) + 100*$0.50/1M ($0.00005) = $0.00020
    # Round 2: 1000*$0.10/1M ($0.00010) + 1500*$0.01/1M ($0.000015) + 200*$0.50/1M ($0.00010) = $0.000215
    assert summary["total_accounted_usd"] == pytest.approx(0.000415)

    # Also verify OpenAICompatibleProvider (Chat Completions) integration
    chat_cfg = _make_config(
        tmp_path,
        model="gpt-6-luna",
        api_style="chat_completions",
        max_retries=0,
        reasoning_effort="none",
    )

    def chat_handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "model": "gpt-6-luna",
                "choices": [{"finish_reason": "stop", "message": {"role": "assistant", "content": '{"dialogue":"好"}'}}],
                "usage": {
                    "prompt_tokens": 1_000,
                    "completion_tokens": 200,
                    "total_tokens": 1_200,
                    "prompt_tokens_details": {"cached_tokens": 500},
                    "completion_tokens_details": {"reasoning_tokens": 40},
                },
            },
        )

    chat_guarded = BudgetedProvider(
        OpenAICompatibleProvider(chat_cfg, transport=httpx.MockTransport(chat_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with chat_guarded.turn_context(scenario_id="eval-26", turn_id="t3"):
            chat_resp = await chat_guarded.complete(
                [ProviderMessage(role="user", content="ok")],
                [],
                timeout_s=3.0,
                max_output_tokens=100,
            )
    finally:
        await chat_guarded.aclose()

    assert chat_resp.usage is not None
    # 500*$0.10/1M ($0.00005) + 500*$0.01/1M ($0.000005) + 200*$0.50/1M ($0.0001) = $0.000155
    assert chat_resp.usage.estimated_cost_usd == pytest.approx(0.000155)
    assert chat_resp.usage.reasoning_tokens == 40


async def test_budgeted_provider_generic_provider_without_attempt_hook(tmp_path: Path) -> None:
    class _GenericLiveDouble:
        def __init__(self, *, fail_429: bool = False) -> None:
            self._fail_429 = fail_429

        @property
        def mode(self) -> Literal["live", "fake"]:
            return "live"

        @property
        def provider_name(self) -> str:
            return "custom_live:gpt-6-luna"

        async def complete(
            self,
            messages: list[ProviderMessage],
            tools: list[ToolSpec],
            *,
            timeout_s: float,
            max_output_tokens: int,
            cancel_event: asyncio.Event | None = None,
        ) -> ProviderResponse:
            if self._fail_429:
                raise ProviderRateLimitError("429")
            return ProviderResponse(
                content='{"dialogue":"done"}',
                usage=UsageStats(
                    prompt_tokens=1_000,
                    completion_tokens=100,
                    total_tokens=1_100,
                    provider_reported=True,
                ),
                raw_model="gpt-6-luna",
            )

    ctrl = BudgetController(tmp_path / "generic.json")
    guarded_ok = BudgetedProvider(
        _GenericLiveDouble(), ctrl, authorized_caller="benchmark", model="gpt-6-luna"
    )
    resp = await guarded_ok.complete(
        [ProviderMessage(role="user", content="hi")],
        [],
        timeout_s=2.0,
        max_output_tokens=100,
    )
    assert resp.usage is not None
    assert resp.usage.estimated_cost_usd == pytest.approx(0.00015)

    guarded_429 = BudgetedProvider(
        _GenericLiveDouble(fail_429=True), ctrl, authorized_caller="benchmark", model="gpt-6-luna"
    )
    with pytest.raises(ProviderRateLimitError):
        await guarded_429.complete(
            [ProviderMessage(role="user", content="hi")],
            [],
            timeout_s=2.0,
            max_output_tokens=100,
        )
    assert ctrl.snapshot()["released_unbilled_count"] == 1
    assert ctrl.snapshot()["total_accounted_usd"] == pytest.approx(0.00015)


async def test_budgeted_provider_blocks_retry_attempt_2_after_503_exhausts_ceiling(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-retry-ceiling-1234567890")
    cfg = _make_config(tmp_path, model="gpt-6.2-sol", max_retries=2, reasoning_effort="low")
    ctrl = BudgetController(tmp_path / "retry_ceiling.json")

    msgs = [ProviderMessage(role="user", content="测试重试预算阻断")]
    single_est = ctrl.estimate_max_request_cost(
        "gpt-6.2-sol", msgs, [], max_output_tokens=450, reasoning_effort="low"
    ).estimated_cost_usd
    # Leave room for ONLY ONE conservative reservation, NOT two!
    ctrl.reserve("gpt-6.2-sol", round(9.00 - (single_est * 1.4), 6), purpose="prior_spend")

    transport_hits = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        transport_hits["n"] += 1
        return httpx.Response(503, headers={"Retry-After": "0"}, text="backend error")

    guarded = BudgetedProvider(
        OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler), retry_backoff_base_s=0.0),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(BudgetExceededError):
            await guarded.complete(msgs, [], timeout_s=3.0, max_output_tokens=450)
    finally:
        await guarded.aclose()

    # Attempt 1 ran & retained ambiguous; Attempt 2 was blocked BEFORE HTTP send!
    assert transport_hits["n"] == 1
    snap = ctrl.snapshot()
    assert snap["ambiguous_request_count"] == 1
    assert snap["total_accounted_usd"] <= 9.00


async def test_budgeted_provider_pre_send_vs_in_flight_cancellation(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    from aria.providers import ProviderCancelledError

    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-cancel-test-1234567890")
    cfg = _make_config(tmp_path, model="gpt-6.1-terra", max_retries=0, reasoning_effort="low")
    ctrl = BudgetController(tmp_path / "cancel.json")

    # 1. Pre-send cancel -> zero HTTP send, zero ledger entries
    pre_cancel = asyncio.Event()
    pre_cancel.set()
    hits = {"n": 0}

    async def slow_handler(_request: httpx.Request) -> httpx.Response:
        hits["n"] += 1
        await asyncio.sleep(5.0)
        return httpx.Response(200, json=_responses_ok_payload())

    guarded = BudgetedProvider(
        OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(slow_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(ProviderCancelledError):
            await guarded.complete(
                [ProviderMessage(role="user", content="pre-cancel")],
                [],
                timeout_s=3.0,
                max_output_tokens=300,
                cancel_event=pre_cancel,
            )
        assert hits["n"] == 0
        assert ctrl.snapshot()["request_count"] == 0

        # 2. In-flight cancel after send -> permanently retains conservative reservation
        inflight_cancel = asyncio.Event()

        async def _trigger_cancel() -> None:
            await asyncio.sleep(0.05)
            inflight_cancel.set()

        trigger_task = asyncio.create_task(_trigger_cancel())
        try:
            with pytest.raises(ProviderCancelledError):
                await guarded.complete(
                    [ProviderMessage(role="user", content="in-flight cancel")],
                    [],
                    timeout_s=3.0,
                    max_output_tokens=300,
                    cancel_event=inflight_cancel,
                )
        finally:
            await trigger_task
    finally:
        await guarded.aclose()

    snap = ctrl.snapshot()
    assert snap["request_count"] == 1
    assert snap["ambiguous_request_count"] == 1
    assert snap["ambiguous_retained_usd"] > 0.0


async def test_budgeted_provider_concurrent_async_tasks_and_conversation_runtime_halt(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    from aria.main import build_runtime_components
    from aria.shared.schemas import PlayerMessageRequest, WorldSnapshot

    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-async-race-1234567890")

    # A. Concurrent async tasks racing against a tight $0.05 operational ceiling
    race_ctrl = BudgetController(tmp_path / "async_race.json", operational_ceiling_usd=0.05)
    race_cfg = _make_config(tmp_path, model="gpt-6.2-sol", max_retries=0, reasoning_effort="medium")

    async def fast_handler(_request: httpx.Request) -> httpx.Response:
        await asyncio.sleep(0.01)
        return httpx.Response(
            200,
            json=_responses_ok_payload(
                model="gpt-6.2-sol",
                input_tokens=1_000,
                cached_tokens=0,
                output_tokens=200,
                reasoning_tokens=50,
            ),
        )

    inner = OpenAIResponsesProvider(race_cfg, transport=httpx.MockTransport(fast_handler))
    guarded = BudgetedProvider(inner, race_ctrl, authorized_caller="benchmark")

    async def _one_call(idx: int) -> str:
        try:
            await guarded.complete(
                [ProviderMessage(role="user", content=f"并发测试 {idx}")],
                [],
                timeout_s=3.0,
                max_output_tokens=450,
            )
            return "ok"
        except BudgetExceededError:
            return "exceeded"

    try:
        outcomes = await asyncio.gather(*(_one_call(i) for i in range(10)))
    finally:
        await guarded.aclose()

    assert outcomes.count("ok") >= 1
    assert outcomes.count("exceeded") >= 1
    assert race_ctrl.snapshot()["total_accounted_usd"] <= 0.05

    # B. ConversationRuntime does NOT swallow BudgetExceededError on tool follow-up round 2
    rt_ctrl = BudgetController(tmp_path / "runtime_halt.json", operational_ceiling_usd=0.06)
    rt_cfg = _make_config(tmp_path, model="gpt-6.2-sol", max_retries=0, reasoning_effort="low")
    rt_cfg.mcp_enabled = False
    rt_cfg.character_dir = Path("character").resolve()
    rt_cfg.skills_dir = Path("skills").resolve()

    rt_calls = {"n": 0}

    def tool_then_block_handler(_request: httpx.Request) -> httpx.Response:
        rt_calls["n"] += 1
        if rt_calls["n"] == 1:
            return httpx.Response(
                200,
                json=_responses_ok_payload(
                    model="gpt-6.2-sol",
                    input_tokens=500,
                    cached_tokens=0,
                    output_tokens=100,
                    reasoning_tokens=0,
                    function_call={
                        "type": "function_call",
                        "call_id": "call_inv_1",
                        "name": "inspect_inventory",
                        "arguments": "{}",
                    },
                ),
            )
        return httpx.Response(200, json=_responses_ok_payload(model="gpt-6.2-sol"))

    rt_guarded = BudgetedProvider(
        OpenAIResponsesProvider(rt_cfg, transport=httpx.MockTransport(tool_then_block_handler)),
        rt_ctrl,
        authorized_caller="benchmark",
    )
    comps = build_runtime_components(rt_cfg, provider=rt_guarded)
    comps.memory_store.initialize()
    await comps.tool_registry.startup()
    orig_invoke = comps.tool_registry.invoke

    async def _invoke_and_exhaust(*args: Any, **kwargs: Any) -> Any:
        # Simulate another concurrent scenario consuming budget between round 1 and tool follow-up round 2
        rt_ctrl.reserve("gpt-6.2-sol", 0.055, purpose="exhaust_before_followup")
        return await orig_invoke(*args, **kwargs)

    comps.tool_registry.invoke = _invoke_and_exhaust  # type: ignore[method-assign]
    try:
        req = PlayerMessageRequest(
            session_id="sess-rt-1",
            save_id="save-rt-1",
            player_uuid="player-rt-1",
            message="看看我背包有什么？",
            snapshot=WorldSnapshot(
                session_id="sess-rt-1",
                save_id="save-rt-1",
                player_uuid="player-rt-1",
            ),
        )
        with rt_guarded.turn_context(scenario_id="rt-test", turn_id="t1"):
            with pytest.raises(BudgetExceededError):
                await comps.runtime.handle_turn(req)
    finally:
        await comps.shutdown()

    # Round 1 executed and reconciled; Round 2 blocked BEFORE HTTP send!
    assert rt_calls["n"] == 1
    assert rt_ctrl.snapshot()["total_accounted_usd"] <= 0.06


async def test_budgeted_provider_retains_ambiguous_on_task_cancel_cancelled_error(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-task-cancel-1234567890")
    cfg = _make_config(tmp_path, model="gpt-6.1-terra", max_retries=0, reasoning_effort="low")
    ctrl = BudgetController(tmp_path / "task_cancel.json")

    started = asyncio.Event()

    async def hanging_handler(_request: httpx.Request) -> httpx.Response:
        started.set()
        await asyncio.sleep(10.0)
        return httpx.Response(200, json=_responses_ok_payload())

    guarded = BudgetedProvider(
        OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(hanging_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        task = asyncio.create_task(
            guarded.complete(
                [ProviderMessage(role="user", content="task cancel test")],
                [],
                timeout_s=5.0,
                max_output_tokens=300,
            )
        )
        await started.wait()
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    finally:
        await guarded.aclose()

    snap = ctrl.snapshot()
    assert snap["request_count"] == 1
    assert snap["active_reservation_count"] == 0
    assert snap["ambiguous_request_count"] == 1
    assert snap["ambiguous_retained_usd"] > 0.0


async def test_sequential_non_tool_turns_and_concurrent_turn_context_isolation(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_LLM_API_KEY", "sk-bdg-regression-1234567890")
    ctrl = BudgetController(tmp_path / "bdg_regressions.json")
    cfg = _make_config(tmp_path, model="gpt-6-luna", max_retries=1, reasoning_effort="none")

    # 1. BDG-001: Sequential non-tool turns must record tool_round=0 (zero false tool_followup_requests)
    g_seq = BudgetedProvider(
        OpenAIResponsesProvider(
            cfg,
            transport=httpx.MockTransport(lambda _r: httpx.Response(200, json=_responses_ok_payload(model="gpt-6-luna"))),
        ),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        await g_seq.complete([ProviderMessage(role="user", content="问候一")], [], timeout_s=3.0, max_output_tokens=100)
        await g_seq.complete([ProviderMessage(role="user", content="问候二")], [], timeout_s=3.0, max_output_tokens=100)
        # Parallel tool outputs in a single follow-up round count as tool_round=1 (not 2)
        await g_seq.complete(
            [
                ProviderMessage(role="user", content="查两个工具"),
                ProviderMessage(role="assistant", content="", tool_calls=[{"id": "c1", "function": {"name": "a", "arguments": "{}"}}, {"id": "c2", "function": {"name": "b", "arguments": "{}"}}]),
                ProviderMessage(role="tool", tool_call_id="c1", name="a", content="{}"),
                ProviderMessage(role="tool", tool_call_id="c2", name="b", content="{}"),
            ],
            [],
            timeout_s=3.0,
            max_output_tokens=100,
        )
    finally:
        await g_seq.aclose()

    seq_entries = ctrl.list_entries()
    assert [e.tool_round for e in seq_entries] == [0, 0, 1]
    assert ctrl.summarize_entries()["tool_followup_requests"] == 1

    # 2. BDG-002: Interleaved concurrent turn_context() tasks with retries stay isolated per task
    ctrl2 = BudgetController(tmp_path / "bdg_concurrent.json")
    ready_a = asyncio.Event()
    seen: dict[str, int] = {}

    async def interleaved_handler(req: httpx.Request) -> httpx.Response:
        body_txt = req.content.decode("utf-8")
        tag = "A" if "TAG_A" in body_txt else "B"
        seen[tag] = seen.get(tag, 0) + 1
        if tag == "A" and seen[tag] == 1:
            await asyncio.sleep(0.03)
            ready_a.set()
            return httpx.Response(429, headers={"Retry-After": "0.01"}, text="retry")
        if tag == "B":
            await asyncio.wait_for(ready_a.wait(), timeout=2.0)
            await asyncio.sleep(0.03)
        return httpx.Response(200, json=_responses_ok_payload(model="gpt-6-luna"))

    g_conc = BudgetedProvider(
        OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(interleaved_handler), retry_backoff_base_s=0.01),
        ctrl2,
        authorized_caller="benchmark",
    )

    async def task_a() -> None:
        with g_conc.turn_context(scenario_id="sc-A", turn_id="tA"):
            await g_conc.complete([ProviderMessage(role="user", content="TAG_A")], [], timeout_s=5.0, max_output_tokens=100)

    async def task_b() -> None:
        await asyncio.sleep(0.01)
        with g_conc.turn_context(scenario_id="sc-B", turn_id="tB"):
            await g_conc.complete([ProviderMessage(role="user", content="TAG_B")], [], timeout_s=5.0, max_output_tokens=100)

    try:
        await asyncio.gather(task_a(), task_b())
    finally:
        await g_conc.aclose()

    entries_a = ctrl2.list_entries(scenario_id="sc-A")
    entries_b = ctrl2.list_entries(scenario_id="sc-B")
    assert len(entries_a) == 2 and all(e.turn_id == "tA" for e in entries_a)
    assert len(entries_b) == 1 and entries_b[0].turn_id == "tB"
