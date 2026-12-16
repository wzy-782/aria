"""Anti-bypass ProviderPort guard (`BudgetedProvider`) enforcing atomic budget control.

Every live HTTP inference attempt — initial turn, every retry (429 / 5xx / timeout),
every tool-call follow-up, and every proactive initiative call — passes through
`BudgetedProvider`, which:
1. Verifies caller authorization (`authorized_caller == "benchmark"`) and live mode.
2. Estimates conservative worst-case USD cost and atomically reserves it on disk BEFORE
   any HTTP bytes leave the process.
3. Reconciles against provider-reported usage on HTTP 200 (halting fail-closed and
   retaining the conservative reservation if usage is missing/unreported).
4. Retains conservative reservations permanently on timeouts, transport errors, parse
   errors, in-flight cancellations, and HTTP 5xx responses.
5. Releases reservations ONLY on provably unbilled pre-send failures or HTTP 4xx/429
   rejections prior to generation.
6. Attaches exact `estimated_cost_usd`, `inference_requests`, and `retry_count` onto the
   returned `ProviderResponse.usage`.
"""

from __future__ import annotations

import asyncio
import contextlib
import contextvars
import inspect
from dataclasses import dataclass
from decimal import Decimal
from typing import Any, Final, Iterator, Literal, Sequence

from aria.budget.controller import BudgetController
from aria.budget.ledger import (
    BudgetReservation,
    HARD_LIMIT_USD,
    LedgerEntry,
    PROVABLY_UNBILLED_HTTP_STATUSES,
)
from aria.budget.pricing import (
    BudgetAuthorizationError,
    BudgetError,
    BudgetLimitViolationError,
    PricingUnknownError,
    UsageUnknownError,
)
from aria.providers.openai_compatible import (
    ProviderCancelledError,
    ProviderConfigError,
    ProviderRateLimitError,
    ProviderResponseError,
    ProviderTimeoutError,
)
from aria.shared.ports import ProviderMessage, ProviderPort, ProviderResponse
from aria.shared.schemas import ToolSpec

AUTHORIZED_BENCHMARK_CALLER: Final[str] = "benchmark"


@dataclass(frozen=True, slots=True)
class _TurnContextState:
    purpose: str
    scenario_id: str | None
    turn_id: str | None


def _infer_tool_round(messages: Sequence[ProviderMessage]) -> int:
    """Infer the current turn's tool follow-up round from `messages`.

    Counts contiguous `role="tool"` result batches occurring after the most recent
    `role="user"` message. Returns `0` whenever the current turn contains no tool
    results so sequential non-tool turns are never miscounted as tool follow-ups.
    """
    start_idx = 0
    for idx, msg in enumerate(messages):
        if msg.role == "user":
            start_idx = idx + 1

    rounds = 0
    in_tool_batch = False
    for msg in messages[start_idx:]:
        if msg.role == "tool":
            if not in_tool_batch:
                rounds += 1
                in_tool_batch = True
        else:
            in_tool_batch = False
    return rounds


def _supports_attempt_event_kwarg(provider: ProviderPort) -> bool:
    try:
        sig = inspect.signature(provider.complete)
    except (TypeError, ValueError):
        return False
    return "on_attempt_event" in sig.parameters


def _resolve_provider_model(provider: ProviderPort, explicit_model: str | None) -> str:
    if explicit_model and explicit_model.strip():
        return explicit_model.strip()
    cfg = getattr(provider, "_config", None)
    if cfg is not None and getattr(cfg, "provider_model", None):
        return str(cfg.provider_model).strip()
    attr_model = getattr(provider, "model", None)
    if isinstance(attr_model, str) and attr_model.strip():
        return attr_model.strip()
    pname = getattr(provider, "provider_name", "")
    if isinstance(pname, str) and ":" in pname:
        candidate = pname.split(":", 1)[1].strip()
        if candidate:
            return candidate
    raise PricingUnknownError("", "Unable to determine target model for BudgetedProvider.")


def _resolve_provider_reasoning_effort(
    provider: ProviderPort,
    explicit_effort: str | None,
) -> str | None:
    if explicit_effort is not None:
        return explicit_effort
    cfg = getattr(provider, "_config", None)
    if cfg is not None and hasattr(cfg, "provider_reasoning_effort"):
        return getattr(cfg, "provider_reasoning_effort")
    return getattr(provider, "reasoning_effort", None)


class BudgetedProvider:
    """Anti-bypass ProviderPort wrapper routing every live inference attempt through BudgetController."""

    def __init__(
        self,
        inner: ProviderPort,
        controller: BudgetController,
        *,
        authorized_caller: str,
        model: str | None = None,
        reasoning_effort: str | None = None,
        default_purpose: str = "benchmark_inference",
        scenario_id: str | None = None,
        turn_id: str | None = None,
    ) -> None:
        if authorized_caller != AUTHORIZED_BENCHMARK_CALLER:
            raise BudgetAuthorizationError(
                f"Unauthorized paid inference caller {authorized_caller!r}: "
                f"only {AUTHORIZED_BENCHMARK_CALLER!r} is authorized to invoke BudgetedProvider."
            )
        if inner.mode != "live":
            raise BudgetAuthorizationError(
                f"BudgetedProvider only guards live providers (got mode={inner.mode!r})."
            )
        if controller.hard_limit_usd > HARD_LIMIT_USD or controller.operational_ceiling_usd > HARD_LIMIT_USD:
            raise BudgetLimitViolationError(
                f"Controller limits exceed immutable HARD_LIMIT_USD=${HARD_LIMIT_USD:.2f}."
            )

        resolved_model = _resolve_provider_model(inner, model)
        # Fail-closed immediately if model has no verified pricing.
        controller.get_pricing(resolved_model)

        self._inner = inner
        self._controller = controller
        self._authorized_caller: Final[str] = authorized_caller
        self._model = resolved_model
        self._reasoning_effort = _resolve_provider_reasoning_effort(inner, reasoning_effort)
        self._purpose = default_purpose
        self._scenario_id = scenario_id
        self._turn_id = turn_id
        self._turn_ctx_var: contextvars.ContextVar[_TurnContextState | None] = (
            contextvars.ContextVar(f"aria_budget_turn_ctx_{id(self)}", default=None)
        )
        self._supports_attempt_events = _supports_attempt_event_kwarg(inner)
        self._last_call_entries: list[LedgerEntry] = []

    @property
    def mode(self) -> Literal["live", "fake"]:
        return self._inner.mode

    @property
    def provider_name(self) -> str:
        return f"budgeted:{self._inner.provider_name}"

    @property
    def controller(self) -> BudgetController:
        return self._controller

    @property
    def model(self) -> str:
        return self._model

    @property
    def authorized_caller(self) -> str:
        return self._authorized_caller

    @property
    def last_call_entries(self) -> list[LedgerEntry]:
        return list(self._last_call_entries)

    def set_context(
        self,
        *,
        purpose: str | None = None,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        reset_tool_round: bool = True,
    ) -> None:
        """Set default scenario/turn attribution metadata for subsequent guarded calls."""
        del reset_tool_round  # Tool follow-up round is inferred directly from messages.
        if purpose is not None:
            self._purpose = purpose
        self._scenario_id = scenario_id
        self._turn_id = turn_id

    @contextlib.contextmanager
    def turn_context(
        self,
        *,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        purpose: str = "benchmark_turn",
    ) -> Iterator[None]:
        """Async-concurrency-safe ContextVar scoping scenario_id/turn_id/purpose per task."""
        token = self._turn_ctx_var.set(
            _TurnContextState(
                purpose=purpose,
                scenario_id=scenario_id,
                turn_id=turn_id,
            )
        )
        try:
            yield
        finally:
            self._turn_ctx_var.reset(token)

    async def aclose(self) -> None:
        aclose = getattr(self._inner, "aclose", None)
        if callable(aclose):
            res = aclose()
            if inspect.isawaitable(res):
                await res

    def _assert_runtime_guards(self) -> None:
        if self._authorized_caller != AUTHORIZED_BENCHMARK_CALLER:
            raise BudgetAuthorizationError(
                f"Unauthorized caller {self._authorized_caller!r} rejected by BudgetedProvider."
            )
        if self._inner.mode != "live":
            raise BudgetAuthorizationError(
                f"BudgetedProvider refused non-live provider mode={self._inner.mode!r}."
            )
        if (
            self._controller.hard_limit_usd > HARD_LIMIT_USD
            or self._controller.operational_ceiling_usd > HARD_LIMIT_USD
        ):
            raise BudgetLimitViolationError(
                f"Budget controller exceeds immutable HARD_LIMIT_USD=${HARD_LIMIT_USD:.2f}."
            )

    def _finalize_response_usage(
        self,
        resp: ProviderResponse,
        call_entries: list[LedgerEntry],
    ) -> ProviderResponse:
        total_cost = sum(
            (Decimal(str(e.accounted_cost_usd)) for e in call_entries),
            Decimal("0"),
        )
        inference_requests = len(call_entries)
        retry_count = sum(1 for e in call_entries if e.attempt > 1)

        if resp.usage is None:
            raise UsageUnknownError("Provider response lacks usage after budget reconciliation.")

        updated_usage = resp.usage.model_copy(
            update={
                "estimated_cost_usd": round(float(total_cost), 8),
                "inference_requests": max(1, inference_requests),
                "retry_count": max(resp.usage.retry_count, retry_count),
            }
        )
        return ProviderResponse(
            content=resp.content,
            tool_calls=resp.tool_calls,
            usage=updated_usage,
            raw_model=resp.raw_model,
            finish_reason=resp.finish_reason,
        )

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        self._assert_runtime_guards()

        # Snapshot per-task attribution context at call entry so retries never cross-talk.
        task_ctx = self._turn_ctx_var.get()
        base_purpose = task_ctx.purpose if task_ctx is not None else self._purpose
        call_scenario_id = task_ctx.scenario_id if task_ctx is not None else self._scenario_id
        call_turn_id = task_ctx.turn_id if task_ctx is not None else self._turn_id

        current_tool_round = _infer_tool_round(messages)
        call_purpose = (
            f"{base_purpose}:tool_followup_{current_tool_round}"
            if current_tool_round > 0
            else base_purpose
        )

        self._last_call_entries = []

        if self._supports_attempt_events:
            return await self._complete_with_attempt_events(
                messages=messages,
                tools=tools,
                timeout_s=timeout_s,
                max_output_tokens=max_output_tokens,
                cancel_event=cancel_event,
                tool_round=current_tool_round,
                call_purpose=call_purpose,
                scenario_id=call_scenario_id,
                turn_id=call_turn_id,
            )

        return await self._complete_generic_provider(
            messages=messages,
            tools=tools,
            timeout_s=timeout_s,
            max_output_tokens=max_output_tokens,
            cancel_event=cancel_event,
            tool_round=current_tool_round,
            call_purpose=call_purpose,
            scenario_id=call_scenario_id,
            turn_id=call_turn_id,
        )

    async def _complete_with_attempt_events(
        self,
        *,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None,
        tool_round: int,
        call_purpose: str,
        scenario_id: str | None,
        turn_id: str | None,
    ) -> ProviderResponse:
        active_reservation: BudgetReservation | None = None
        call_entries: list[LedgerEntry] = []
        reconciled_ok_count = 0

        def _on_attempt_event(event: Any) -> None:
            nonlocal active_reservation, reconciled_ok_count
            phase = str(getattr(event, "phase", ""))
            attempt = int(getattr(event, "attempt", 1) or 1)
            ev_model = str(getattr(event, "model", "") or self._model)
            ev_max_out = int(getattr(event, "max_output_tokens", 0) or max_output_tokens)
            ev_effort = getattr(event, "reasoning_effort", self._reasoning_effort)
            ev_body = getattr(event, "request_body", None)
            ev_http_status = getattr(event, "http_status", None)
            ev_usage = getattr(event, "usage", None)
            ev_error_msg = getattr(event, "error_message", None)
            ev_unbilled = bool(getattr(event, "provably_unbilled", False))

            if phase == "before_send":
                if active_reservation is not None:
                    # Previous attempt never terminated cleanly -> retain it conservatively first.
                    retained = self._controller.retain_ambiguous(
                        active_reservation.reservation_id,
                        reason="superseded_without_terminal_event",
                    )
                    call_entries.append(retained)
                    active_reservation = None

                estimate = self._controller.estimate_max_request_cost(
                    model=ev_model,
                    messages=messages,
                    tools=tools,
                    max_output_tokens=ev_max_out,
                    reasoning_effort=ev_effort,
                    raw_request_body=ev_body if isinstance(ev_body, dict) else None,
                )
                active_reservation = self._controller.reserve(
                    model=ev_model,
                    estimated_cost_usd=estimate.estimated_cost_usd,
                    purpose=call_purpose,
                    scenario_id=scenario_id,
                    turn_id=turn_id,
                    attempt=attempt,
                    tool_round=tool_round,
                    caller=self._authorized_caller,
                    long_context_tier=estimate.long_context_tier,
                )
                return

            if active_reservation is None:
                return

            res_id = active_reservation.reservation_id
            active_reservation = None

            if phase == "response_ok":
                try:
                    entry = self._controller.reconcile(
                        res_id,
                        ev_usage,
                        status="completed",
                        http_status=ev_http_status or 200,
                    )
                except UsageUnknownError:
                    # Record retained entry for audit visibility, then propagate fail-closed!
                    call_entries.append(self._controller.get_entry(res_id))
                    raise
                call_entries.append(entry)
                reconciled_ok_count += 1
                return

            if phase == "http_error":
                if ev_unbilled and ev_http_status in PROVABLY_UNBILLED_HTTP_STATUSES:
                    entry = self._controller.release_unbilled(
                        res_id,
                        reason=f"http_{ev_http_status}_unbilled: {ev_error_msg or ''}",
                        http_status=ev_http_status,
                    )
                else:
                    entry = self._controller.retain_ambiguous(
                        res_id,
                        reason=f"http_{ev_http_status}_ambiguous: {ev_error_msg or ''}",
                        http_status=ev_http_status,
                    )
                call_entries.append(entry)
                return

            if phase == "cancelled":
                if ev_unbilled:
                    entry = self._controller.release_unbilled(
                        res_id,
                        reason=f"cancelled_pre_send: {ev_error_msg or ''}",
                        http_status=None,
                    )
                else:
                    entry = self._controller.retain_ambiguous(
                        res_id,
                        reason=f"cancelled_in_flight: {ev_error_msg or ''}",
                        http_status=ev_http_status,
                    )
                call_entries.append(entry)
                return

            # timeout, transport_error, parse_error, or any unrecognized phase -> retain ambiguous.
            entry = self._controller.retain_ambiguous(
                res_id,
                reason=f"{phase or 'unknown_phase'}: {ev_error_msg or ''}",
                http_status=ev_http_status,
            )
            call_entries.append(entry)

        try:
            resp = await self._inner.complete(  # type: ignore[call-arg]
                messages,
                tools,
                timeout_s=timeout_s,
                max_output_tokens=max_output_tokens,
                cancel_event=cancel_event,
                on_attempt_event=_on_attempt_event,
            )
        finally:
            if active_reservation is not None:
                retained = self._controller.retain_ambiguous(
                    active_reservation.reservation_id,
                    reason="aborted_without_terminal_attempt_event",
                )
                call_entries.append(retained)
                active_reservation = None
            self._last_call_entries = list(call_entries)

        if reconciled_ok_count == 0:
            raise BudgetError(
                "Anti-bypass violation: live provider returned a response without triggering "
                "before_send/response_ok budget accounting."
            )
        return self._finalize_response_usage(resp, call_entries)

    async def _complete_generic_provider(
        self,
        *,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None,
        tool_round: int,
        call_purpose: str,
        scenario_id: str | None,
        turn_id: str | None,
    ) -> ProviderResponse:
        if cancel_event is not None and cancel_event.is_set():
            raise ProviderCancelledError()

        estimate = self._controller.estimate_max_request_cost(
            model=self._model,
            messages=messages,
            tools=tools,
            max_output_tokens=max_output_tokens,
            reasoning_effort=self._reasoning_effort,
        )
        reservation = self._controller.reserve(
            model=self._model,
            estimated_cost_usd=estimate.estimated_cost_usd,
            purpose=call_purpose,
            scenario_id=scenario_id,
            turn_id=turn_id,
            attempt=1,
            tool_round=tool_round,
            caller=self._authorized_caller,
            long_context_tier=estimate.long_context_tier,
        )
        call_entries: list[LedgerEntry] = []

        try:
            resp = await self._inner.complete(
                messages,
                tools,
                timeout_s=timeout_s,
                max_output_tokens=max_output_tokens,
                cancel_event=cancel_event,
            )
        except ProviderConfigError as exc:
            entry = self._controller.release_unbilled(
                reservation.reservation_id,
                reason=f"pre_send_config_error: {exc.code}",
                http_status=None,
            )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise
        except ProviderRateLimitError as exc:
            entry = self._controller.release_unbilled(
                reservation.reservation_id,
                reason=f"http_429_rate_limited: {exc.message}",
                http_status=429,
            )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise
        except ProviderResponseError as exc:
            if exc.status_code in PROVABLY_UNBILLED_HTTP_STATUSES:
                entry = self._controller.release_unbilled(
                    reservation.reservation_id,
                    reason=f"http_{exc.status_code}_unbilled: {exc.code}",
                    http_status=exc.status_code,
                )
            else:
                entry = self._controller.retain_ambiguous(
                    reservation.reservation_id,
                    reason=f"provider_response_error_ambiguous: {exc.code}",
                    http_status=exc.status_code,
                )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise
        except ProviderTimeoutError as exc:
            entry = self._controller.retain_ambiguous(
                reservation.reservation_id,
                reason=f"provider_timeout: {exc.message}",
                http_status=None,
            )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise
        except ProviderCancelledError as exc:
            entry = self._controller.retain_ambiguous(
                reservation.reservation_id,
                reason=f"provider_cancelled_in_flight: {exc.message}",
                http_status=None,
            )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise
        except BaseException as exc:
            entry = self._controller.retain_ambiguous(
                reservation.reservation_id,
                reason=f"unexpected_exception: {type(exc).__name__}",
                http_status=None,
            )
            call_entries.append(entry)
            self._last_call_entries = call_entries
            raise

        try:
            entry = self._controller.reconcile(
                reservation.reservation_id,
                resp.usage,
                status="completed",
                http_status=200,
            )
        except UsageUnknownError:
            call_entries.append(self._controller.get_entry(reservation.reservation_id))
            self._last_call_entries = call_entries
            raise

        call_entries.append(entry)
        self._last_call_entries = call_entries
        return self._finalize_response_usage(resp, call_entries)
