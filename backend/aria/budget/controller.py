"""Authoritative BudgetController enforcing Aria's $10 hard limit and $9 operational ceiling.

All live/paid inference attempts MUST reserve budget through `BudgetController` BEFORE any
HTTP bytes are transmitted and finalize via `reconcile`, `retain_ambiguous`, or
`release_unbilled`.

Invariants:
- `HARD_LIMIT_USD = 10.00` (immutable; never automatically increased).
- `OPERATIONAL_CEILING_USD = 9.00` (default operational stop ceiling; $1.00 safety margin).
- Cross-process file-locked atomic ledger (`BudgetLedger`).
- Fail-closed on unknown model pricing (`PricingUnknownError`) and missing/unreported
  provider token usage (`UsageUnknownError`, retaining conservative reservation).
"""

from __future__ import annotations

from decimal import Decimal
from pathlib import Path
from typing import Any, Mapping, Sequence

from aria.budget.ledger import (
    BudgetLedger,
    BudgetReservation,
    DEFAULT_LEDGER_PATH,
    HARD_LIMIT_USD,
    LedgerEntry,
    OPERATIONAL_CEILING_USD,
)
from aria.budget.pricing import (
    CostEstimate,
    ModelPricing,
    PricingUnknownError,
    UsageUnknownError,
    calculate_actual_cost,
    estimate_max_request_cost as _estimate_max_request_cost,
    get_model_pricing,
)
from aria.shared.ports import ProviderMessage
from aria.shared.schemas import ToolSpec, UsageStats


class BudgetController:
    """Shared atomic spending controller backed by a persistent file-locked ledger."""

    def __init__(
        self,
        ledger_path: Path | str = DEFAULT_LEDGER_PATH,
        *,
        operational_ceiling_usd: float = OPERATIONAL_CEILING_USD,
        hard_limit_usd: float = HARD_LIMIT_USD,
        pricing_overrides: Mapping[str, ModelPricing] | None = None,
        initialize_if_missing: bool = True,
    ) -> None:
        self._pricing_overrides: dict[str, ModelPricing] | None = (
            {k.strip().lower(): v for k, v in pricing_overrides.items()}
            if pricing_overrides
            else None
        )
        self._ledger = BudgetLedger(
            path=ledger_path,
            operational_ceiling_usd=operational_ceiling_usd,
            hard_limit_usd=hard_limit_usd,
            initialize_if_missing=initialize_if_missing,
        )

    @property
    def ledger_path(self) -> Path:
        return self._ledger.path

    @property
    def hard_limit_usd(self) -> float:
        return self._ledger.hard_limit_usd

    @property
    def operational_ceiling_usd(self) -> float:
        return self._ledger.operational_ceiling_usd

    def get_pricing(self, model: str) -> ModelPricing:
        """Resolve verified model pricing; raises `PricingUnknownError` fail-closed."""
        return get_model_pricing(model, pricing_overrides=self._pricing_overrides)

    def estimate_max_request_cost(
        self,
        model: str,
        messages: Sequence[ProviderMessage | Mapping[str, Any]],
        tools: Sequence[ToolSpec | Mapping[str, Any]] | None,
        max_output_tokens: int,
        reasoning_effort: str | None = None,
        *,
        raw_request_body: Mapping[str, Any] | None = None,
        extra_input_overhead_tokens: int = 0,
    ) -> CostEstimate:
        """Compute conservative pre-request upper-bound USD estimate (100% uncached + headroom)."""
        return _estimate_max_request_cost(
            model=model,
            messages=messages,
            tools=tools,
            max_output_tokens=max_output_tokens,
            reasoning_effort=reasoning_effort,
            raw_request_body=raw_request_body,
            extra_input_overhead_tokens=extra_input_overhead_tokens,
            pricing_overrides=self._pricing_overrides,
        )

    def reserve(
        self,
        model: str,
        estimated_cost_usd: float,
        *,
        purpose: str,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        attempt: int = 1,
        tool_round: int = 0,
        caller: str = "benchmark",
        long_context_tier: bool = False,
    ) -> BudgetReservation:
        """Atomically reserve conservative budget BEFORE sending an HTTP request.

        Always validates that `model` has verified pricing (`PricingUnknownError`) and that
        `committed_usd + ambiguous_retained_usd + active_reserved_usd + estimated_cost_usd`
        remains `<= operational_ceiling_usd` (and `<= HARD_LIMIT_USD`).
        """
        pricing = self.get_pricing(model)
        return self._ledger.reserve(
            model=model,
            pricing_model_id=pricing.model_id,
            estimated_cost_usd=estimated_cost_usd,
            purpose=purpose,
            caller=caller,
            scenario_id=scenario_id,
            turn_id=turn_id,
            attempt=attempt,
            tool_round=tool_round,
            long_context_tier=long_context_tier,
        )

    def reconcile(
        self,
        reservation_id: str,
        usage: UsageStats | None,
        *,
        status: str = "completed",
        http_status: int | None = 200,
        reason: str | None = None,
    ) -> LedgerEntry:
        """Reconcile an active reservation against provider-reported usage.

        Fail-closed guarantee: if `usage` is None, `not usage.provider_reported`, missing
        `prompt_tokens`/`completion_tokens`, or internally inconsistent, this method
        PERMANENTLY RETAINS the conservative reservation in `ambiguous_retained_usd`
        (status=`"usage_unknown_retained"`) and raises `UsageUnknownError`.
        """
        existing = self._ledger.get_entry(reservation_id)
        try:
            breakdown = calculate_actual_cost(
                existing.model,
                usage,
                pricing_overrides=self._pricing_overrides,
            )
        except (UsageUnknownError, PricingUnknownError) as exc:
            retained = self._ledger.retain_reservation(
                reservation_id,
                reason=f"fail_closed_usage_unknown: {exc}",
                status="usage_unknown_retained",
                http_status=http_status,
            )
            raise UsageUnknownError(
                f"Fail-closed halt for {reservation_id}: {exc} "
                f"(retained conservative reservation ${retained.accounted_cost_usd:.6f}).",
                reservation_id=reservation_id,
                retained_usd=retained.accounted_cost_usd,
            ) from exc

        return self._ledger.reconcile_completed(
            reservation_id,
            breakdown,
            status=status,
            http_status=http_status,
            reason=reason,
        )

    def retain_ambiguous(
        self,
        reservation_id: str,
        reason: str,
        *,
        http_status: int | None = None,
    ) -> LedgerEntry:
        """Permanently retain conservative reservation when post-send billing is uncertain."""
        return self._ledger.retain_reservation(
            reservation_id,
            reason=reason,
            status="ambiguous_retained",
            http_status=http_status,
        )

    def release_unbilled(
        self,
        reservation_id: str,
        reason: str,
        *,
        http_status: int | None = None,
    ) -> LedgerEntry:
        """Release a reservation ONLY for provably unbilled failures (pre-send or 4xx/429)."""
        return self._ledger.release_unbilled(
            reservation_id,
            reason=reason,
            http_status=http_status,
        )

    def snapshot(self) -> dict[str, Any]:
        """Return atomic summary of cumulative spend, remaining headroom, and per-model totals."""
        return self._ledger.snapshot()

    def set_live_execution_status(
        self,
        status: str,
        *,
        missing_env_var: str | None = None,
    ) -> dict[str, Any]:
        """Atomically update `live_execution_status` (e.g., `'blocked_missing_api_key'`)."""
        return self._ledger.set_live_execution_status(status, missing_env_var=missing_env_var)

    def list_entries(
        self,
        *,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        model: str | None = None,
    ) -> list[LedgerEntry]:
        """Return matching ledger entries in chronological order."""
        return self._ledger.list_entries(
            scenario_id=scenario_id,
            turn_id=turn_id,
            model=model,
        )

    def get_entry(self, reservation_id: str) -> LedgerEntry:
        """Look up a single ledger entry by reservation_id."""
        return self._ledger.get_entry(reservation_id)

    def summarize_entries(
        self,
        *,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        model: str | None = None,
    ) -> dict[str, Any]:
        """Aggregate authoritative HTTP-level cost, token, retry, and tool-followup stats."""
        entries = self.list_entries(scenario_id=scenario_id, turn_id=turn_id, model=model)
        committed = Decimal("0")
        ambiguous = Decimal("0")
        active = Decimal("0")
        prompt_tokens = 0
        uncached_input_tokens = 0
        cached_input_tokens = 0
        completion_tokens = 0
        reasoning_tokens = 0
        completed_requests = 0
        ambiguous_requests = 0
        released_unbilled_requests = 0
        active_requests = 0
        retry_count = 0
        tool_followup_requests = 0
        reservation_ids: list[str] = []

        for entry in entries:
            reservation_ids.append(entry.reservation_id)
            acct = Decimal(str(entry.accounted_cost_usd))
            if entry.attempt > 1:
                retry_count += 1
            if entry.tool_round > 0:
                tool_followup_requests += 1

            if entry.status == "completed":
                completed_requests += 1
                committed += acct
            elif entry.status in ("ambiguous_retained", "usage_unknown_retained"):
                ambiguous_requests += 1
                ambiguous += acct
            elif entry.status == "reserved":
                active_requests += 1
                active += acct
            elif entry.status == "released_unbilled":
                released_unbilled_requests += 1

            if entry.prompt_tokens is not None:
                prompt_tokens += entry.prompt_tokens
            if entry.uncached_input_tokens is not None:
                uncached_input_tokens += entry.uncached_input_tokens
            if entry.cached_input_tokens is not None:
                cached_input_tokens += entry.cached_input_tokens
            if entry.completion_tokens is not None:
                completion_tokens += entry.completion_tokens
            if entry.reasoning_tokens is not None:
                reasoning_tokens += entry.reasoning_tokens

        total_accounted = committed + ambiguous + active
        return {
            "inference_requests": len(entries),
            "completed_requests": completed_requests,
            "ambiguous_requests": ambiguous_requests,
            "released_unbilled_requests": released_unbilled_requests,
            "active_requests": active_requests,
            "retry_count": retry_count,
            "tool_followup_requests": tool_followup_requests,
            "committed_usd": round(float(committed), 8),
            "ambiguous_retained_usd": round(float(ambiguous), 8),
            "active_reserved_usd": round(float(active), 8),
            "total_accounted_usd": round(float(total_accounted), 8),
            "prompt_tokens": prompt_tokens,
            "uncached_input_tokens": uncached_input_tokens,
            "cached_input_tokens": cached_input_tokens,
            "completion_tokens": completion_tokens,
            "reasoning_tokens": reasoning_tokens,
            "total_tokens": prompt_tokens + completion_tokens,
            "reservation_ids": reservation_ids,
        }

    def can_afford(self, estimated_cost_usd: float) -> bool:
        """Non-atomic advisory check (always rely on atomic `reserve()` before sending)."""
        if estimated_cost_usd <= 0:
            return False
        snap = self.snapshot()
        return (
            snap["total_accounted_usd"] + estimated_cost_usd <= snap["operational_ceiling_usd"]
            and snap["total_accounted_usd"] + estimated_cost_usd <= snap["hard_limit_usd"]
        )
