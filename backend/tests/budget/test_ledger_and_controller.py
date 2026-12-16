"""Tests for persistent file-locked BudgetLedger and BudgetController invariants."""

from __future__ import annotations

import json
import multiprocessing
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pytest

from aria.budget import (
    BudgetController,
    BudgetExceededError,
    BudgetLimitViolationError,
    HARD_LIMIT_USD,
    LedgerCorruptedError,
    OPERATIONAL_CEILING_USD,
    PricingUnknownError,
    ReservationStateError,
    UsageUnknownError,
)
from aria.shared.schemas import UsageStats


def _mp_reserve_worker(ledger_path_str: str, amount: float, idx: int) -> str:
    ctrl = BudgetController(ledger_path_str, initialize_if_missing=False)
    try:
        ctrl.reserve(
            "gpt-6.2-sol",
            amount,
            purpose=f"mp_race_{idx}",
            scenario_id=f"eval-{idx:02d}",
            turn_id="t1",
        )
        return "ok"
    except BudgetExceededError:
        return "exceeded"


def test_clean_initialization_and_immutable_limits(tmp_path: Path) -> None:
    ledger_path = tmp_path / "budget_ledger.json"
    ctrl = BudgetController(ledger_path)

    assert HARD_LIMIT_USD == 10.00
    assert OPERATIONAL_CEILING_USD == 9.00
    assert ctrl.hard_limit_usd == 10.00
    assert ctrl.operational_ceiling_usd == 9.00

    snap = ctrl.snapshot()
    assert snap["hard_limit_usd"] == 10.0
    assert snap["operational_ceiling_usd"] == 9.0
    assert snap["total_accounted_usd"] == 0.0
    assert snap["remaining_operational_usd"] == 9.0
    assert snap["live_execution_status"] == "initialized"
    assert snap["request_count"] == 0

    # Refuses hard limit > $10.00 or operational > hard limit or <= 0
    for bad_hard, bad_op in (
        (10.01, 9.00),
        (25.00, 9.00),
        (10.00, 10.01),
        (8.00, 8.50),
        (0.0, 0.0),
        (-1.0, 1.0),
        (float("inf"), 9.0),
        (float("nan"), 9.0),
    ):
        with pytest.raises(BudgetLimitViolationError):
            BudgetController(
                tmp_path / "bad.json",
                hard_limit_usd=bad_hard,
                operational_ceiling_usd=bad_op,
            )

    # Cannot raise a persisted lower ceiling on reopen
    strict_path = tmp_path / "strict_ledger.json"
    BudgetController(strict_path, operational_ceiling_usd=5.00, hard_limit_usd=8.00)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(strict_path, operational_ceiling_usd=6.00, hard_limit_usd=8.00)
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(strict_path, operational_ceiling_usd=5.00, hard_limit_usd=9.00)

    # Can attach with an equal or STRICTER ceiling without raising the persisted limit
    stricter = BudgetController(strict_path, operational_ceiling_usd=3.00, hard_limit_usd=8.00)
    assert stricter.snapshot()["operational_ceiling_usd"] == 3.00


def test_atomic_reservation_rejection_at_9_dollar_ceiling_and_restart_persistence(tmp_path: Path) -> None:
    ledger_path = tmp_path / "budget_ledger.json"
    ctrl = BudgetController(ledger_path)

    r1 = ctrl.reserve("gpt-6.2-sol", 8.90, purpose="stage2_batch", scenario_id="eval-19", turn_id="t1")
    assert r1.total_accounted_after_reserve_usd == pytest.approx(8.90)
    assert r1.remaining_operational_after_reserve_usd == pytest.approx(0.10)

    # Rejects $0.11 because $8.90 + $0.11 = $9.01 > $9.00 operational ceiling
    with pytest.raises(BudgetExceededError) as exc_info:
        ctrl.reserve("gpt-6.2-sol", 0.11, purpose="over_ceiling", scenario_id="eval-20", turn_id="t1")
    assert exc_info.value.total_accounted_usd == pytest.approx(8.90)
    assert exc_info.value.remaining_operational_usd == pytest.approx(0.10)

    # Exact $0.10 succeeds -> total == $9.00
    r2 = ctrl.reserve("gpt-6.1-terra", 0.10, purpose="exact_fit", scenario_id="eval-20", turn_id="t1")
    assert r2.total_accounted_after_reserve_usd == pytest.approx(9.00)
    assert r2.remaining_operational_after_reserve_usd == pytest.approx(0.00)

    # Any further penny is blocked
    with pytest.raises(BudgetExceededError):
        ctrl.reserve("gpt-6-luna", 0.0001, purpose="blocked_after_9")

    # Simulate process restart: new BudgetController opening same file MUST still see $9.00 active reserved!
    restarted = BudgetController(ledger_path)
    snap = restarted.snapshot()
    assert snap["active_reserved_usd"] == pytest.approx(9.00)
    assert snap["total_accounted_usd"] == pytest.approx(9.00)
    assert snap["remaining_operational_usd"] == pytest.approx(0.00)
    with pytest.raises(BudgetExceededError):
        restarted.reserve("gpt-6-luna", 0.01, purpose="post_restart_blocked")

    # Reconciling r1 with small actual spend releases unused headroom cleanly
    usage = UsageStats(
        prompt_tokens=10_000,
        cached_input_tokens=5_000,
        completion_tokens=1_000,
        reasoning_tokens=400,
        total_tokens=11_000,
        provider_reported=True,
    )
    # 5k * $2/1M ($0.01) + 5k * $0.10/1M ($0.0005) + 1k * $10/1M ($0.01) = $0.0205
    entry = restarted.reconcile(r1.reservation_id, usage, http_status=200)
    assert entry.status == "completed"
    assert entry.actual_cost_usd == pytest.approx(0.0205)
    assert entry.reasoning_tokens == 400
    assert entry.cached_input_tokens == 5_000

    snap_after = restarted.snapshot()
    assert snap_after["committed_usd"] == pytest.approx(0.0205)
    assert snap_after["active_reserved_usd"] == pytest.approx(0.10)
    assert snap_after["total_accounted_usd"] == pytest.approx(0.1205)
    assert snap_after["remaining_operational_usd"] == pytest.approx(9.00 - 0.1205)
    assert snap_after["totals_tokens"]["reasoning_tokens"] == 400
    assert snap_after["totals_tokens"]["cached_input_tokens"] == 5_000


def test_reconcile_fail_closed_retains_conservative_reservation_and_ambiguous_timeout(tmp_path: Path) -> None:
    ledger_path = tmp_path / "budget_ledger.json"
    ctrl = BudgetController(ledger_path)

    # 1. Missing provider usage -> raises UsageUnknownError AND permanently retains conservative reservation!
    r1 = ctrl.reserve("gpt-6.2-sol", 1.25, purpose="missing_usage_case")
    with pytest.raises(UsageUnknownError) as exc_info:
        ctrl.reconcile(r1.reservation_id, None, http_status=200)
    assert exc_info.value.reservation_id == r1.reservation_id
    assert exc_info.value.retained_usd == pytest.approx(1.25)

    snap1 = ctrl.snapshot()
    assert snap1["active_reserved_usd"] == 0.0
    assert snap1["ambiguous_retained_usd"] == pytest.approx(1.25)
    assert snap1["total_accounted_usd"] == pytest.approx(1.25)
    assert snap1["remaining_operational_usd"] == pytest.approx(7.75)

    # Double-reconcile is rejected
    with pytest.raises(ReservationStateError):
        ctrl.reconcile(
            r1.reservation_id,
            UsageStats(prompt_tokens=10, completion_tokens=10, provider_reported=True),
        )

    # 2. Timeout / ambiguous post-send error permanently retains conservative reservation
    r2 = ctrl.reserve("gpt-6.1-terra", 2.00, purpose="timeout_case", attempt=2)
    amb = ctrl.retain_ambiguous(r2.reservation_id, "read_timeout_after_send", http_status=None)
    assert amb.status == "ambiguous_retained"
    assert amb.accounted_cost_usd == pytest.approx(2.00)

    snap2 = ctrl.snapshot()
    assert snap2["ambiguous_retained_usd"] == pytest.approx(3.25)
    assert snap2["total_accounted_usd"] == pytest.approx(3.25)
    assert snap2["retry_count"] == 1

    # 3. Provably unbilled 429 releases cleanly; HTTP 500 or 200 REFUSES release_unbilled!
    r3 = ctrl.reserve("gpt-6-luna", 0.50, purpose="rate_limited_429")
    with pytest.raises(ReservationStateError):
        ctrl.release_unbilled(r3.reservation_id, "bad_attempt_500", http_status=500)
    with pytest.raises(ReservationStateError):
        ctrl.release_unbilled(r3.reservation_id, "bad_attempt_200", http_status=200)

    rel = ctrl.release_unbilled(r3.reservation_id, "http_429_before_generation", http_status=429)
    assert rel.status == "released_unbilled"
    assert rel.accounted_cost_usd == 0.0
    assert ctrl.snapshot()["total_accounted_usd"] == pytest.approx(3.25)
    assert ctrl.snapshot()["released_unbilled_count"] == 1

    # 4. Unknown model fails closed at reserve() too
    with pytest.raises(PricingUnknownError):
        ctrl.reserve("gpt-unknown-x", 0.05, purpose="unknown_model")


def test_concurrent_thread_and_multiprocess_racing_never_exceeds_ceiling(tmp_path: Path) -> None:
    # A. Multi-thread race: 24 threads each trying to reserve $0.75 against $9.00 ceiling -> exactly 12 win.
    thread_ledger = tmp_path / "thread_race.json"
    ctrl = BudgetController(thread_ledger)

    def _reserve_one(i: int) -> str:
        try:
            ctrl.reserve("gpt-6.2-sol", 0.75, purpose=f"thread_{i}", scenario_id=f"s{i}")
            return "ok"
        except BudgetExceededError:
            return "exceeded"

    with ThreadPoolExecutor(max_workers=12) as pool:
        results = list(pool.map(_reserve_one, range(24)))

    assert results.count("ok") == 12
    assert results.count("exceeded") == 12
    snap = ctrl.snapshot()
    assert snap["total_accounted_usd"] == pytest.approx(9.00)
    assert snap["total_accounted_usd"] <= OPERATIONAL_CEILING_USD
    assert snap["request_count"] == 12

    # B. Multi-process OS flock race: 16 processes each trying to reserve $1.00 against $9.00 ceiling -> exactly 9 win.
    mp_ledger = tmp_path / "mp_race.json"
    BudgetController(mp_ledger)
    ctx = multiprocessing.get_context("spawn")
    with ctx.Pool(processes=6) as mp_pool:
        mp_results = mp_pool.starmap(
            _mp_reserve_worker,
            [(str(mp_ledger), 1.00, i) for i in range(16)],
        )

    assert mp_results.count("ok") == 9
    assert mp_results.count("exceeded") == 7
    mp_snap = BudgetController(mp_ledger).snapshot()
    assert mp_snap["total_accounted_usd"] == pytest.approx(9.00)
    assert mp_snap["total_accounted_usd"] <= OPERATIONAL_CEILING_USD
    assert mp_snap["request_count"] == 9


def test_corrupted_or_tampered_ledger_fails_closed_never_resets(tmp_path: Path) -> None:
    # 1. Corrupted JSON -> LedgerCorruptedError
    corrupt_path = tmp_path / "corrupt.json"
    corrupt_path.write_text("{not valid json", encoding="utf-8")
    with pytest.raises(LedgerCorruptedError):
        BudgetController(corrupt_path)

    # 2. Tampered total_accounted_usd lowered to $0.00 while entries sum to $5.00 -> LedgerCorruptedError
    tampered_path = tmp_path / "tampered.json"
    ctrl = BudgetController(tampered_path)
    ctrl.reserve("gpt-6.2-sol", 5.00, purpose="real_spend")
    raw = json.loads(tampered_path.read_text(encoding="utf-8"))
    raw["total_accounted_usd"] = 0.0
    tampered_path.write_text(json.dumps(raw), encoding="utf-8")
    with pytest.raises(LedgerCorruptedError):
        BudgetController(tampered_path)

    # 3. Tampered hard_limit_usd raised to $50.00 -> BudgetLimitViolationError
    inflated_path = tmp_path / "inflated.json"
    BudgetController(inflated_path)
    raw2 = json.loads(inflated_path.read_text(encoding="utf-8"))
    raw2["hard_limit_usd"] = 50.0
    inflated_path.write_text(json.dumps(raw2), encoding="utf-8")
    with pytest.raises(BudgetLimitViolationError):
        BudgetController(inflated_path)


def test_zero_secret_leakage_in_ledger_json(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    secret_key = "sk-proj-aria-topsecret-never-serialize-999999"
    monkeypatch.setenv("ARIA_LLM_API_KEY", secret_key)

    ledger_path = tmp_path / "secret_safe_ledger.json"
    ctrl = BudgetController(ledger_path)
    res = ctrl.reserve(
        "gpt-6-luna",
        0.05,
        purpose=f"Authorization: Bearer {secret_key}",
        scenario_id=f"eval-secret-{secret_key}",
    )
    ctrl.retain_ambiguous(res.reservation_id, f"error echoed {secret_key} and sk-anothersecret123456")

    raw_text = ledger_path.read_text(encoding="utf-8")
    assert secret_key not in raw_text
    assert "sk-anothersecret123456" not in raw_text
    assert "[REDACTED]" in raw_text


def test_controller_limits_are_immutable_properties(tmp_path: Path) -> None:
    ctrl = BudgetController(tmp_path / "immutable.json")
    with pytest.raises(AttributeError):
        ctrl.hard_limit_usd = 50.0  # type: ignore[misc]
    with pytest.raises(AttributeError):
        ctrl.operational_ceiling_usd = 50.0  # type: ignore[misc]


def test_url_userinfo_and_query_secrets_redacted_in_ledger(tmp_path: Path) -> None:
    ledger_path = tmp_path / "url_secret_ledger.json"
    ctrl = BudgetController(ledger_path)
    res = ctrl.reserve(
        "gpt-6-luna",
        0.02,
        purpose="https://alice:topsecretpass@api.example.com/v1/responses?api_key=custom_tok_987654",
    )
    ctrl.retain_ambiguous(
        res.reservation_id,
        "failed at https://bob:hunter2@proxy.local/v1?token=secret_val_abc123&x=1",
    )
    raw = ledger_path.read_text(encoding="utf-8")
    assert "topsecretpass" not in raw
    assert "custom_tok_987654" not in raw
    assert "hunter2" not in raw
    assert "secret_val_abc123" not in raw
    assert "[REDACTED]" in raw
