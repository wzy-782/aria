"""Phase 2 independent adversarial audit tests for @budget (pricing, atomic ledger, controller, guard).

Zero paid API calls: all HTTP interactions use local httpx.MockTransport.
"""

from __future__ import annotations

import asyncio
import json
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.budget import (
    BudgetAuthorizationError,
    BudgetController,
    BudgetExceededError,
    BudgetLimitViolationError,
    BudgetedProvider,
    HARD_LIMIT_USD,
    LedgerCorruptedError,
    OPERATIONAL_CEILING_USD,
    PricingUnknownError,
    ReservationStateError,
    UsageUnknownError,
)
from aria.providers import (
    DeterministicFakeProvider,
    OpenAIResponsesProvider,
    ProviderTimeoutError,
)
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec, UsageStats
from qa.live_verification.conftest import LIVE_REPORTS_DIR


def _cfg(
    tmp_path: Path,
    *,
    model: str = "gpt-6.1-terra",
    max_retries: int = 2,
    reasoning_effort: str | None = "low",
    base_url: str = "https://mock.openai.local/v1",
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
        provider_api_key_env="ARIA_VERIFIER_BUDGET_KEY",
        provider_api_style="responses",
        provider_reasoning_effort=reasoning_effort,
        provider_timeout_s=5.0,
        max_retries=max_retries,
        auth_token="verifier-budget-auth-token-0123456789",
    )


def _ok_response(
    *,
    model: str = "gpt-6.1-terra",
    text: str = '{"dialogue":"先把盾补齐。"}',
    input_tokens: int = 2000,
    cached_tokens: int = 1000,
    output_tokens: int = 300,
    reasoning_tokens: int = 150,
) -> httpx.Response:
    return httpx.Response(
        200,
        json={
            "id": "resp_bdg_1",
            "status": "completed",
            "model": model,
            "output": [
                {
                    "type": "message",
                    "role": "assistant",
                    "content": [{"type": "output_text", "text": text}],
                }
            ],
            "usage": {
                "input_tokens": input_tokens,
                "input_tokens_details": {"cached_tokens": cached_tokens},
                "output_tokens": output_tokens,
                "output_tokens_details": {"reasoning_tokens": reasoning_tokens},
                "total_tokens": input_tokens + output_tokens,
            },
        },
    )


def test_repo_budget_ledger_reconciled_and_immutable_limits(tmp_path: Path) -> None:
    from aria.providers.model_catalog import get_model_spec

    assert HARD_LIMIT_USD == 10.00
    assert OPERATIONAL_CEILING_USD == 9.00

    repo_ledger = LIVE_REPORTS_DIR / "budget_ledger.json"
    assert repo_ledger.exists()
    raw_text = repo_ledger.read_text(encoding="utf-8")
    assert "sk-" not in raw_text
    assert "Bearer " not in raw_text
    doc = json.loads(raw_text)
    assert doc["live_execution_status"] in ("completed", "live_completed")
    assert doc["missing_env_var"] is None
    assert doc["hard_limit_usd"] == 10.0
    assert doc["operational_ceiling_usd"] == 9.0
    assert doc["retry_count"] == 0
    assert doc["active_reservation_count"] == 0
    assert doc["active_reserved_usd"] == 0.0
    assert doc["ambiguous_retained_usd"] == 0.0
    assert doc["total_accounted_usd"] <= 9.0
    assert doc["total_accounted_usd"] <= 10.0

    entries = doc["entries"]
    assert len(entries) == doc["request_count"] == 604
    recomp_total = 0.0
    by_model_recomp: dict[str, float] = {}
    by_model_reqs: dict[str, int] = {}
    for entry in entries:
        assert entry["status"] == "completed"
        assert entry["http_status"] == 200
        assert entry["attempt"] == 1
        assert entry["provider_reported"] is True
        spec = get_model_spec(entry["model"])
        assert spec is not None
        expected_cost = spec.compute_cost_usd(
            input_tokens=entry["prompt_tokens"],
            output_tokens=entry["completion_tokens"],
            cached_input_tokens=entry["cached_input_tokens"],
        )
        assert entry["actual_cost_usd"] == pytest.approx(expected_cost, abs=1e-9)
        assert entry["accounted_cost_usd"] == pytest.approx(expected_cost, abs=1e-9)
        recomp_total += expected_cost
        by_model_recomp[entry["model"]] = by_model_recomp.get(entry["model"], 0.0) + expected_cost
        by_model_reqs[entry["model"]] = by_model_reqs.get(entry["model"], 0) + 1

    assert doc["committed_usd"] == pytest.approx(recomp_total, abs=1e-9)
    assert doc["total_accounted_usd"] == pytest.approx(recomp_total, abs=1e-9)
    assert doc["total_accounted_usd"] == pytest.approx(1.64977261, abs=1e-6)
    assert doc["remaining_operational_usd"] == pytest.approx(9.0 - recomp_total, abs=1e-6)
    assert doc["remaining_hard_limit_usd"] == pytest.approx(10.0 - recomp_total, abs=1e-6)
    for mid in ("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol"):
        bm = doc["by_model"][mid]
        assert bm["request_count"] == by_model_reqs[mid]
        assert bm["committed_usd"] == pytest.approx(by_model_recomp[mid], abs=1e-9)
        assert bm["total_accounted_usd"] == pytest.approx(by_model_recomp[mid], abs=1e-9)

    # Refuses > $10.00 hard limit or operational ceiling > hard limit
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(tmp_path / "l1.json", hard_limit_usd=10.01)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(tmp_path / "l2.json", operational_ceiling_usd=10.01)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(tmp_path / "l3.json", hard_limit_usd=8.0, operational_ceiling_usd=8.5)

    # Refuses raising persisted limits on reopen
    tight_path = tmp_path / "tight.json"
    BudgetController(tight_path, operational_ceiling_usd=5.0, hard_limit_usd=8.0)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(tight_path, operational_ceiling_usd=6.0, hard_limit_usd=8.0)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(tight_path, operational_ceiling_usd=5.0, hard_limit_usd=9.0)


def test_atomic_ceiling_persistence_restarts_threads_and_multiprocess_racing(tmp_path: Path) -> None:
    ledger_path = tmp_path / "race_ledger.json"
    ctrl = BudgetController(ledger_path, operational_ceiling_usd=2.00)

    # 1. Thread racing: 12 threads try to reserve $0.50 each against $2.00 ceiling -> EXACTLY 4 succeed
    def _try_reserve(idx: int) -> bool:
        local_ctrl = BudgetController(ledger_path, operational_ceiling_usd=2.00)
        try:
            local_ctrl.reserve(
                "gpt-6.1-terra",
                0.50,
                purpose=f"thread_{idx}",
                scenario_id=f"sc-{idx}",
            )
            return True
        except BudgetExceededError:
            return False

    with ThreadPoolExecutor(max_workers=8) as pool:
        outcomes = list(pool.map(_try_reserve, range(12)))

    assert sum(outcomes) == 4
    # Reopen from scratch (simulating restart) and verify persistence
    restarted = BudgetController(ledger_path, operational_ceiling_usd=2.00)
    snap = restarted.snapshot()
    assert snap["total_accounted_usd"] == pytest.approx(2.00)
    assert snap["remaining_operational_usd"] == pytest.approx(0.0)
    assert snap["active_reservation_count"] == 4

    # 2. Cross-process racing via real subprocesses (flock contention test)
    mp_path = tmp_path / "mp_ledger.json"
    BudgetController(mp_path, operational_ceiling_usd=1.50)
    worker_code = (
        "import sys; sys.path.insert(0, 'backend'); "
        "from aria.budget import BudgetController, BudgetExceededError; "
        f"c = BudgetController({str(mp_path)!r}, operational_ceiling_usd=1.50); "
        "ok = 0\n"
        "for i in range(4):\n"
        "    try:\n"
        "        c.reserve('gpt-6-luna', 0.50, purpose=f'mp_{i}')\n"
        "        ok += 1\n"
        "    except BudgetExceededError:\n"
        "        pass\n"
        "print(ok)\n"
    )
    procs = [
        subprocess.Popen([sys.executable, "-c", worker_code], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        for _ in range(4)
    ]
    total_ok = 0
    for p in procs:
        out, err = p.communicate(timeout=15)
        assert p.returncode == 0, f"Subprocess failed: {err}"
        total_ok += int(out.strip())

    assert total_ok == 3
    mp_snap = BudgetController(mp_path, operational_ceiling_usd=1.50).snapshot()
    assert mp_snap["total_accounted_usd"] == pytest.approx(1.50)
    assert mp_snap["remaining_operational_usd"] == pytest.approx(0.0)


def test_fail_closed_unknown_pricing_missing_usage_unbilled_guard_and_tampering(tmp_path: Path) -> None:
    ledger_path = tmp_path / "fail_closed.json"
    ctrl = BudgetController(ledger_path)

    # Unknown pricing fails closed
    with pytest.raises(PricingUnknownError):
        ctrl.estimate_max_request_cost("gpt-4.1-mini", [ProviderMessage(role="user", content="hi")], [], 100)
    with pytest.raises(PricingUnknownError):
        ctrl.reserve("gpt-6.2-sol-fast", 0.01, purpose="bad_model")

    # Missing / unreported usage retains conservative estimate and raises UsageUnknownError
    res = ctrl.reserve("gpt-6.2-sol", 0.123456, purpose="missing_usage_test")
    with pytest.raises(UsageUnknownError) as exc_info:
        ctrl.reconcile(res.reservation_id, None)
    assert exc_info.value.retained_usd == pytest.approx(0.123456)
    snap = ctrl.snapshot()
    assert snap["ambiguous_retained_usd"] == pytest.approx(0.123456)
    assert snap["active_reserved_usd"] == pytest.approx(0.0)

    # Refuses releasing HTTP 200 or 500 as provably unbilled
    res2 = ctrl.reserve("gpt-6-luna", 0.05, purpose="no_release_500")
    with pytest.raises(ReservationStateError):
        ctrl.release_unbilled(res2.reservation_id, "fake_release", http_status=500)
    with pytest.raises(ReservationStateError):
        ctrl.release_unbilled(res2.reservation_id, "fake_release", http_status=200)
    # 429 IS provably unbilled
    released = ctrl.release_unbilled(res2.reservation_id, "rate_limited", http_status=429)
    assert released.accounted_cost_usd == 0.0

    # Tampering total_accounted_usd on disk fails closed with LedgerCorruptedError
    doc = json.loads(ledger_path.read_text(encoding="utf-8"))
    doc["total_accounted_usd"] = 0.0
    ledger_path.write_text(json.dumps(doc), encoding="utf-8")
    with pytest.raises(LedgerCorruptedError):
        BudgetController(ledger_path)


async def test_budgeted_provider_retries_timeout_cancel_tool_followups_and_zero_secrets(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret = "sk-vrf-budget-secret-xyz987654321"
    monkeypatch.setenv("ARIA_VERIFIER_BUDGET_KEY", secret)
    ledger_path = tmp_path / "e2e_ledger.json"
    ctrl = BudgetController(ledger_path)

    # Anti-bypass caller + mode checks
    cfg = _cfg(
        tmp_path,
        model="gpt-6.1-terra",
        max_retries=2,
        base_url="https://user:topsecret@mock.openai.local/v1?api_key=queryleak99",
    )
    with pytest.raises(BudgetAuthorizationError):
        BudgetedProvider(OpenAIResponsesProvider(cfg), ctrl, authorized_caller="optimizer")
    with pytest.raises(BudgetAuthorizationError):
        BudgetedProvider(DeterministicFakeProvider(), ctrl, authorized_caller="benchmark")

    # Attempt 1: 429 (unbilled release), Attempt 2: 500 (ambiguous retain), Attempt 3: 200 (completed)
    calls = {"n": 0}

    def retry_handler(_req: httpx.Request) -> httpx.Response:
        calls["n"] += 1
        if calls["n"] == 1:
            return httpx.Response(429, headers={"Retry-After": "0"}, text=f"limit {secret}")
        if calls["n"] == 2:
            return httpx.Response(500, text=f"server fail Bearer {secret}")
        return _ok_response(
            model="gpt-6.1-terra",
            input_tokens=2000,
            cached_tokens=1000,
            output_tokens=300,
            reasoning_tokens=150,
        )

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(retry_handler), retry_backoff_base_s=0.01)
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")
    try:
        with guarded.turn_context(scenario_id="eval-19", turn_id="t1"):
            resp = await guarded.complete(
                [ProviderMessage(role="user", content="我们接下来干嘛？")],
                [ToolSpec(name="inspect_inventory", description="Inspect bag", parameters_schema={"type": "object", "properties": {}})],
                timeout_s=5.0,
                max_output_tokens=450,
            )
    finally:
        await guarded.aclose()

    assert calls["n"] == 3
    entries = ctrl.list_entries(scenario_id="eval-19", turn_id="t1")
    assert [e.status for e in entries] == ["released_unbilled", "ambiguous_retained", "completed"]
    assert [e.attempt for e in entries] == [1, 2, 3]
    # Exact actual cost for attempt 3: 1000 uncached ($1/1M=$0.001) + 1000 cached ($0.05/1M=$0.00005)
    # + 300 output incl. 150 reasoning ($5/1M=$0.0015) = $0.00255 (NO double-counting of 150 reasoning!)
    assert entries[2].actual_cost_usd == pytest.approx(0.00255)
    assert entries[2].reasoning_tokens == 150
    assert entries[2].cached_input_tokens == 1000
    assert resp.usage is not None
    assert resp.usage.inference_requests == 3
    assert resp.usage.retry_count == 2
    assert resp.usage.estimated_cost_usd == pytest.approx(
        entries[1].accounted_cost_usd + entries[2].accounted_cost_usd
    )

    # Timeout + mid-flight task.cancel() MUST retain ambiguous (0 orphaned active_reserved)
    started = asyncio.Event()

    async def hang_handler(_req: httpx.Request) -> httpx.Response:
        started.set()
        await asyncio.sleep(5.0)
        return _ok_response()

    cfg_no_retry = _cfg(tmp_path, model="gpt-6-luna", max_retries=0)
    g_hang = BudgetedProvider(
        OpenAIResponsesProvider(cfg_no_retry, transport=httpx.MockTransport(hang_handler)),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        with pytest.raises(ProviderTimeoutError):
            await g_hang.complete([ProviderMessage(role="user", content="slow")], [], timeout_s=0.05, max_output_tokens=100)

        started.clear()
        task = asyncio.create_task(
            g_hang.complete([ProviderMessage(role="user", content="cancel")], [], timeout_s=5.0, max_output_tokens=100)
        )
        await asyncio.wait_for(started.wait(), timeout=2.0)
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    finally:
        await g_hang.aclose()

    snap = ctrl.snapshot()
    assert snap["active_reservation_count"] == 0
    assert snap["active_reserved_usd"] == 0.0
    assert snap["ambiguous_request_count"] == 3  # 500 + timeout + cancelled

    # Zero secret leakage in persisted ledger JSON
    persisted = ledger_path.read_text(encoding="utf-8")
    assert secret not in persisted
    assert "topsecret" not in persisted
    assert "queryleak99" not in persisted


async def test_adversarial_sequential_non_tool_turns_not_miscounted_as_tool_followups(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """BDG-001: Sequential single-turn complete() calls with ZERO role='tool' messages MUST
    record tool_round=0 (never falsely inflating tool_followup_requests)."""
    monkeypatch.setenv("ARIA_VERIFIER_BUDGET_KEY", "sk-vrf-toolround-1234567890")
    ledger_path = tmp_path / "tool_round.json"
    ctrl = BudgetController(ledger_path)
    cfg = _cfg(tmp_path, model="gpt-6-luna", max_retries=0)
    guarded = BudgetedProvider(
        OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(lambda _r: _ok_response(model="gpt-6-luna"))),
        ctrl,
        authorized_caller="benchmark",
    )
    try:
        await guarded.complete([ProviderMessage(role="user", content="第一轮问候")], [], timeout_s=3.0, max_output_tokens=100)
        await guarded.complete([ProviderMessage(role="user", content="第二轮独立提问")], [], timeout_s=3.0, max_output_tokens=100)
    finally:
        await guarded.aclose()

    entries = ctrl.list_entries()
    assert len(entries) == 2
    summary = ctrl.summarize_entries()
    assert [e.tool_round for e in entries] == [0, 0], (
        f"BDG-001: Non-tool sequential calls misattributed as tool follow-ups: "
        f"tool_rounds={[e.tool_round for e in entries]}, purposes={[e.purpose for e in entries]}"
    )
    assert summary["tool_followup_requests"] == 0


async def test_adversarial_concurrent_turn_contexts_preserve_scenario_attribution(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """BDG-002: Concurrent async tasks using turn_context() on a shared BudgetedProvider
    MUST isolate scenario_id/turn_id attribution per task (no cross-task clobbering)."""
    monkeypatch.setenv("ARIA_VERIFIER_BUDGET_KEY", "sk-vrf-concurrency-1234567890")
    ledger_path = tmp_path / "concurrent_ctx.json"
    ctrl = BudgetController(ledger_path)
    cfg = _cfg(tmp_path, model="gpt-6-luna", max_retries=1)

    task_a_retry_ready = asyncio.Event()
    calls_by_prompt: dict[str, int] = {}

    async def interleaved_handler(req: httpx.Request) -> httpx.Response:
        raw = req.content.decode("utf-8")
        key = "A" if "PROMPT_ALPHA" in raw else "B"
        calls_by_prompt[key] = calls_by_prompt.get(key, 0) + 1
        if key == "A" and calls_by_prompt[key] == 1:
            # Wait briefly so Task B enters turn_context while Task A is in flight & about to retry
            await asyncio.sleep(0.05)
            task_a_retry_ready.set()
            return httpx.Response(429, headers={"Retry-After": "0.02"}, text="busy")
        if key == "B":
            await asyncio.wait_for(task_a_retry_ready.wait(), timeout=2.0)
            await asyncio.sleep(0.05)
        return _ok_response(model="gpt-6-luna")

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(interleaved_handler), retry_backoff_base_s=0.01)
    guarded = BudgetedProvider(inner, ctrl, authorized_caller="benchmark")

    async def run_a() -> None:
        with guarded.turn_context(scenario_id="sc-ALPHA", turn_id="tA"):
            await guarded.complete([ProviderMessage(role="user", content="PROMPT_ALPHA")], [], timeout_s=5.0, max_output_tokens=100)

    async def run_b() -> None:
        await asyncio.sleep(0.01)
        with guarded.turn_context(scenario_id="sc-BETA", turn_id="tB"):
            await guarded.complete([ProviderMessage(role="user", content="PROMPT_BETA")], [], timeout_s=5.0, max_output_tokens=100)

    try:
        await asyncio.gather(run_a(), run_b())
    finally:
        await guarded.aclose()

    entries_a = ctrl.list_entries(scenario_id="sc-ALPHA")
    entries_b = ctrl.list_entries(scenario_id="sc-BETA")
    assert len(entries_a) == 2 and all(e.turn_id == "tA" for e in entries_a), (
        f"BDG-002: Task A entries clobbered by concurrent Task B: "
        f"{[(e.scenario_id, e.turn_id, e.attempt, e.status) for e in ctrl.list_entries()]}"
    )
    assert len(entries_b) == 1 and entries_b[0].turn_id == "tB"
