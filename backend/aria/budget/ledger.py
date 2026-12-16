"""Persistent cross-process file-locked atomic budget ledger.

Design invariants:
- Single shared JSON ledger file (default `reports/live_benchmark/budget_ledger.json`).
- Mutual exclusion across BOTH threads (per-path `threading.Lock`) and OS processes
  (`fcntl.flock` exclusive lock on a sidecar `.lock` file, with Windows `msvcrt` fallback).
- Atomic durable writes via same-directory temporary file + `fsync` + `os.replace`.
- Immutable absolute hard limit `HARD_LIMIT_USD = 10.00` and default internal operational
  ceiling `OPERATIONAL_CEILING_USD = 9.00`. Never auto-increases persisted limits.
- Fail-closed on corrupted/tampered ledger files (never silently resets to $0.00).
- All free-text metadata is secret-redacted before persistence; raw API keys can never be
  serialized to disk.
"""

from __future__ import annotations

import contextlib
import json
import math
import os
import re
import tempfile
import threading
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from pathlib import Path
from typing import Any, Final, Iterator

from aria.budget.pricing import (
    ActualCostBreakdown,
    BudgetExceededError,
    BudgetLimitViolationError,
    LedgerCorruptedError,
    ReservationStateError,
    USD_QUANTIZE,
)
from aria.shared.config import redact_secrets

try:
    import fcntl
except ImportError:  # pragma: no cover - Windows fallback
    fcntl = None  # type: ignore[assignment]

LEDGER_SCHEMA_VERSION: Final[str] = "1.0.0"
HARD_LIMIT_USD: Final[float] = 10.00
HARD_LIMIT_DECIMAL: Final[Decimal] = Decimal("10.00")
OPERATIONAL_CEILING_USD: Final[float] = 9.00
OPERATIONAL_CEILING_DECIMAL: Final[Decimal] = Decimal("9.00")
DEFAULT_LEDGER_PATH: Final[Path] = Path("reports/live_benchmark/budget_ledger.json")

PROVABLY_UNBILLED_HTTP_STATUSES: Final[frozenset[int]] = frozenset(
    {400, 401, 403, 404, 405, 413, 422, 429}
)
VALID_ENTRY_STATUSES: Final[frozenset[str]] = frozenset(
    {
        "reserved",
        "completed",
        "ambiguous_retained",
        "usage_unknown_retained",
        "released_unbilled",
    }
)
VALID_LIVE_EXECUTION_STATUSES: Final[frozenset[str]] = frozenset(
    {
        "initialized",
        "blocked_missing_api_key",
        "running",
        "completed",
        "halted_budget_ceiling",
        "halted_usage_unknown",
        "halted_error",
    }
)

_THREAD_LOCKS_GUARD = threading.Lock()
_THREAD_LOCKS: dict[Path, threading.Lock] = {}


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def _active_env_secrets() -> list[str]:
    """Collect active secret values from env solely to pass to `redact_secrets` (never logged)."""
    secrets_list: list[str] = []
    for env_name in (
        "ARIA_LLM_API_KEY",
        "OPENAI_API_KEY",
        "ARIA_JUDGE_API_KEY",
        "ARIA_AUTH_TOKEN",
        "MCINSIGHT_TOKEN",
    ):
        val = os.environ.get(env_name, "").strip()
        if len(val) >= 6:
            secrets_list.append(val)
    return secrets_list


_URL_USERINFO_RE = re.compile(r"(https?://)[^/\s@]+@", re.IGNORECASE)
_URL_SECRET_PARAM_RE = re.compile(
    r"([?&](?:api_key|apikey|key|token|access_token|secret|password|auth)=)[^&\s\"'<>]+",
    re.IGNORECASE,
)


def sanitize_ledger_text(text: str | None, *, max_len: int = 300) -> str | None:
    """Redact any credentials, bearer tokens, URL userinfo, or query secrets from ledger fields."""
    if text is None:
        return None
    cleaned = redact_secrets(str(text), _active_env_secrets())
    cleaned = _URL_USERINFO_RE.sub(r"\1[REDACTED]@", cleaned)
    cleaned = _URL_SECRET_PARAM_RE.sub(r"\1[REDACTED]", cleaned)
    cleaned = cleaned.replace("\r", " ").replace("\n", " ").strip()
    if len(cleaned) > max_len:
        cleaned = cleaned[: max(1, max_len - 15)].rstrip() + "...[truncated]"
    return cleaned


def _to_decimal(value: Any, *, field_name: str) -> Decimal:
    if isinstance(value, bool) or not isinstance(value, (int, float, str, Decimal)):
        raise LedgerCorruptedError(f"Invalid numeric value for {field_name}: {value!r}")
    if isinstance(value, float) and not math.isfinite(value):
        raise LedgerCorruptedError(f"Non-finite numeric value for {field_name}: {value!r}")
    try:
        dec = value if isinstance(value, Decimal) else Decimal(str(value))
    except InvalidOperation as exc:
        raise LedgerCorruptedError(f"Malformed decimal value for {field_name}: {value!r}") from exc
    if not dec.is_finite():
        raise LedgerCorruptedError(f"Non-finite decimal value for {field_name}: {value!r}")
    return dec


def _q_usd(value: Decimal) -> Decimal:
    return value.quantize(USD_QUANTIZE, rounding=ROUND_HALF_UP)


def validate_budget_limits(
    *,
    hard_limit_usd: float,
    operational_ceiling_usd: float,
) -> tuple[Decimal, Decimal]:
    """Validate budget ceilings against the immutable $10.00 absolute hard limit."""
    if isinstance(hard_limit_usd, bool) or not isinstance(hard_limit_usd, (int, float)):
        raise BudgetLimitViolationError(f"hard_limit_usd must be numeric, got {hard_limit_usd!r}.")
    if isinstance(operational_ceiling_usd, bool) or not isinstance(
        operational_ceiling_usd, (int, float)
    ):
        raise BudgetLimitViolationError(
            f"operational_ceiling_usd must be numeric, got {operational_ceiling_usd!r}."
        )
    if not math.isfinite(hard_limit_usd) or not math.isfinite(operational_ceiling_usd):
        raise BudgetLimitViolationError("Budget limits must be finite numbers.")

    hard_dec = _q_usd(Decimal(str(hard_limit_usd)))
    op_dec = _q_usd(Decimal(str(operational_ceiling_usd)))

    if hard_dec <= Decimal("0") or op_dec <= Decimal("0"):
        raise BudgetLimitViolationError("hard_limit_usd and operational_ceiling_usd must be positive.")
    if hard_dec > HARD_LIMIT_DECIMAL:
        raise BudgetLimitViolationError(
            f"Refusing hard_limit_usd={float(hard_dec):.2f}: exceeds immutable HARD_LIMIT_USD="
            f"{HARD_LIMIT_USD:.2f}."
        )
    if op_dec > hard_dec:
        raise BudgetLimitViolationError(
            f"operational_ceiling_usd={float(op_dec):.2f} cannot exceed "
            f"hard_limit_usd={float(hard_dec):.2f}."
        )
    return (hard_dec, op_dec)


@dataclass(frozen=True, slots=True)
class BudgetReservation:
    """Handle returned by atomic pre-request `reserve(...)`."""

    reservation_id: str
    model: str
    pricing_model_id: str
    estimated_cost_usd: float
    purpose: str
    caller: str
    scenario_id: str | None
    turn_id: str | None
    attempt: int
    tool_round: int
    created_at_utc: str
    total_accounted_after_reserve_usd: float
    remaining_operational_after_reserve_usd: float


@dataclass(frozen=True, slots=True)
class LedgerEntry:
    """Immutable audit record for one inference HTTP attempt in the shared budget ledger."""

    reservation_id: str
    created_at_utc: str
    updated_at_utc: str
    model: str
    pricing_model_id: str
    purpose: str
    caller: str
    scenario_id: str | None
    turn_id: str | None
    attempt: int
    tool_round: int
    status: str
    estimated_cost_usd: float
    actual_cost_usd: float | None
    accounted_cost_usd: float
    http_status: int | None
    reason: str | None
    prompt_tokens: int | None
    uncached_input_tokens: int | None
    cached_input_tokens: int | None
    completion_tokens: int | None
    reasoning_tokens: int | None
    long_context_tier: bool
    provider_reported: bool

    def to_dict(self) -> dict[str, Any]:
        return {
            "reservation_id": self.reservation_id,
            "created_at_utc": self.created_at_utc,
            "updated_at_utc": self.updated_at_utc,
            "model": self.model,
            "pricing_model_id": self.pricing_model_id,
            "purpose": self.purpose,
            "caller": self.caller,
            "scenario_id": self.scenario_id,
            "turn_id": self.turn_id,
            "attempt": self.attempt,
            "tool_round": self.tool_round,
            "status": self.status,
            "estimated_cost_usd": self.estimated_cost_usd,
            "actual_cost_usd": self.actual_cost_usd,
            "accounted_cost_usd": self.accounted_cost_usd,
            "http_status": self.http_status,
            "reason": self.reason,
            "prompt_tokens": self.prompt_tokens,
            "uncached_input_tokens": self.uncached_input_tokens,
            "cached_input_tokens": self.cached_input_tokens,
            "completion_tokens": self.completion_tokens,
            "reasoning_tokens": self.reasoning_tokens,
            "long_context_tier": self.long_context_tier,
            "provider_reported": self.provider_reported,
        }

    @classmethod
    def from_dict(cls, raw: Any) -> "LedgerEntry":
        if not isinstance(raw, dict):
            raise LedgerCorruptedError("Ledger entry must be a JSON object.")
        status = raw.get("status")
        if status not in VALID_ENTRY_STATUSES:
            raise LedgerCorruptedError(f"Invalid ledger entry status: {status!r}")
        res_id = raw.get("reservation_id")
        if not isinstance(res_id, str) or not res_id.strip():
            raise LedgerCorruptedError("Ledger entry missing valid reservation_id.")
        est = _q_usd(_to_decimal(raw.get("estimated_cost_usd"), field_name="estimated_cost_usd"))
        acct = _q_usd(_to_decimal(raw.get("accounted_cost_usd"), field_name="accounted_cost_usd"))
        if est < Decimal("0") or acct < Decimal("0"):
            raise LedgerCorruptedError("Ledger entry contains negative USD values.")
        raw_actual = raw.get("actual_cost_usd")
        actual: float | None = None
        if raw_actual is not None:
            actual_dec = _q_usd(_to_decimal(raw_actual, field_name="actual_cost_usd"))
            if actual_dec < Decimal("0"):
                raise LedgerCorruptedError("Ledger entry contains negative actual_cost_usd.")
            actual = float(actual_dec)

        attempt = raw.get("attempt", 1)
        tool_round = raw.get("tool_round", 0)
        if isinstance(attempt, bool) or not isinstance(attempt, int) or attempt < 1:
            raise LedgerCorruptedError(f"Invalid attempt number: {attempt!r}")
        if isinstance(tool_round, bool) or not isinstance(tool_round, int) or tool_round < 0:
            raise LedgerCorruptedError(f"Invalid tool_round number: {tool_round!r}")

        def _opt_int(key: str) -> int | None:
            val = raw.get(key)
            if val is None:
                return None
            if isinstance(val, bool) or not isinstance(val, int) or val < 0:
                raise LedgerCorruptedError(f"Invalid integer field {key}: {val!r}")
            return val

        return cls(
            reservation_id=res_id,
            created_at_utc=str(raw.get("created_at_utc") or ""),
            updated_at_utc=str(raw.get("updated_at_utc") or ""),
            model=str(raw.get("model") or ""),
            pricing_model_id=str(raw.get("pricing_model_id") or raw.get("model") or ""),
            purpose=str(raw.get("purpose") or ""),
            caller=str(raw.get("caller") or ""),
            scenario_id=str(raw["scenario_id"]) if raw.get("scenario_id") is not None else None,
            turn_id=str(raw["turn_id"]) if raw.get("turn_id") is not None else None,
            attempt=attempt,
            tool_round=tool_round,
            status=status,
            estimated_cost_usd=float(est),
            actual_cost_usd=actual,
            accounted_cost_usd=float(acct),
            http_status=_opt_int("http_status"),
            reason=str(raw["reason"]) if raw.get("reason") is not None else None,
            prompt_tokens=_opt_int("prompt_tokens"),
            uncached_input_tokens=_opt_int("uncached_input_tokens"),
            cached_input_tokens=_opt_int("cached_input_tokens"),
            completion_tokens=_opt_int("completion_tokens"),
            reasoning_tokens=_opt_int("reasoning_tokens"),
            long_context_tier=bool(raw.get("long_context_tier", False)),
            provider_reported=bool(raw.get("provider_reported", False)),
        )


def _get_thread_lock(resolved_path: Path) -> threading.Lock:
    with _THREAD_LOCKS_GUARD:
        lock = _THREAD_LOCKS.get(resolved_path)
        if lock is None:
            lock = threading.Lock()
            _THREAD_LOCKS[resolved_path] = lock
        return lock


def _recompute_aggregates(doc: dict[str, Any]) -> tuple[Decimal, Decimal, Decimal, Decimal]:
    """Recompute all ledger cost, request, retry, and token summaries deterministically from entries."""
    hard_dec, op_dec = validate_budget_limits(
        hard_limit_usd=float(doc["hard_limit_usd"]),
        operational_ceiling_usd=float(doc["operational_ceiling_usd"]),
    )

    committed = Decimal("0")
    ambiguous = Decimal("0")
    active = Decimal("0")

    completed_count = 0
    ambiguous_count = 0
    released_count = 0
    active_count = 0
    retry_count = 0

    tot_prompt = 0
    tot_uncached = 0
    tot_cached = 0
    tot_completion = 0
    tot_reasoning = 0

    by_model_acc: dict[str, dict[str, Any]] = {}

    entries_raw = doc.get("entries")
    if not isinstance(entries_raw, list):
        raise LedgerCorruptedError("Ledger 'entries' field must be a list.")

    for item in entries_raw:
        entry = LedgerEntry.from_dict(item)
        acct_dec = _q_usd(_to_decimal(entry.accounted_cost_usd, field_name="accounted_cost_usd"))
        est_dec = _q_usd(_to_decimal(entry.estimated_cost_usd, field_name="estimated_cost_usd"))

        mkey = entry.pricing_model_id or entry.model or "unknown"
        mstat = by_model_acc.setdefault(
            mkey,
            {
                "request_count": 0,
                "completed_count": 0,
                "ambiguous_count": 0,
                "released_unbilled_count": 0,
                "active_count": 0,
                "retry_count": 0,
                "committed_usd": Decimal("0"),
                "ambiguous_retained_usd": Decimal("0"),
                "active_reserved_usd": Decimal("0"),
                "prompt_tokens": 0,
                "uncached_input_tokens": 0,
                "cached_input_tokens": 0,
                "completion_tokens": 0,
                "reasoning_tokens": 0,
            },
        )
        mstat["request_count"] += 1
        if entry.attempt > 1:
            retry_count += 1
            mstat["retry_count"] += 1

        if entry.status == "completed":
            completed_count += 1
            mstat["completed_count"] += 1
            committed += acct_dec
            mstat["committed_usd"] += acct_dec
        elif entry.status in ("ambiguous_retained", "usage_unknown_retained"):
            ambiguous_count += 1
            mstat["ambiguous_count"] += 1
            # Defense-in-depth: ambiguous/unknown entries retain conservative estimate.
            retained = max(acct_dec, est_dec)
            ambiguous += retained
            mstat["ambiguous_retained_usd"] += retained
        elif entry.status == "reserved":
            active_count += 1
            mstat["active_count"] += 1
            retained = max(acct_dec, est_dec)
            active += retained
            mstat["active_reserved_usd"] += retained
        elif entry.status == "released_unbilled":
            released_count += 1
            mstat["released_unbilled_count"] += 1

        if entry.prompt_tokens is not None:
            tot_prompt += entry.prompt_tokens
            mstat["prompt_tokens"] += entry.prompt_tokens
        if entry.uncached_input_tokens is not None:
            tot_uncached += entry.uncached_input_tokens
            mstat["uncached_input_tokens"] += entry.uncached_input_tokens
        if entry.cached_input_tokens is not None:
            tot_cached += entry.cached_input_tokens
            mstat["cached_input_tokens"] += entry.cached_input_tokens
        if entry.completion_tokens is not None:
            tot_completion += entry.completion_tokens
            mstat["completion_tokens"] += entry.completion_tokens
        if entry.reasoning_tokens is not None:
            tot_reasoning += entry.reasoning_tokens
            mstat["reasoning_tokens"] += entry.reasoning_tokens

    committed = _q_usd(committed)
    ambiguous = _q_usd(ambiguous)
    active = _q_usd(active)
    total_accounted = _q_usd(committed + ambiguous + active)
    rem_op = _q_usd(max(Decimal("0"), op_dec - total_accounted))
    rem_hard = _q_usd(max(Decimal("0"), hard_dec - total_accounted))

    by_model_serialized: dict[str, dict[str, Any]] = {}
    for mkey in sorted(by_model_acc.keys()):
        ms = by_model_acc[mkey]
        m_comm = _q_usd(ms["committed_usd"])
        m_amb = _q_usd(ms["ambiguous_retained_usd"])
        m_act = _q_usd(ms["active_reserved_usd"])
        m_tot = _q_usd(m_comm + m_amb + m_act)
        by_model_serialized[mkey] = {
            "request_count": ms["request_count"],
            "completed_count": ms["completed_count"],
            "ambiguous_count": ms["ambiguous_count"],
            "released_unbilled_count": ms["released_unbilled_count"],
            "active_count": ms["active_count"],
            "retry_count": ms["retry_count"],
            "committed_usd": float(m_comm),
            "ambiguous_retained_usd": float(m_amb),
            "active_reserved_usd": float(m_act),
            "total_accounted_usd": float(m_tot),
            "prompt_tokens": ms["prompt_tokens"],
            "uncached_input_tokens": ms["uncached_input_tokens"],
            "cached_input_tokens": ms["cached_input_tokens"],
            "completion_tokens": ms["completion_tokens"],
            "reasoning_tokens": ms["reasoning_tokens"],
            "total_tokens": ms["prompt_tokens"] + ms["completion_tokens"],
        }

    doc["hard_limit_usd"] = float(hard_dec)
    doc["operational_ceiling_usd"] = float(op_dec)
    doc["committed_usd"] = float(committed)
    doc["ambiguous_retained_usd"] = float(ambiguous)
    doc["active_reserved_usd"] = float(active)
    doc["total_accounted_usd"] = float(total_accounted)
    doc["remaining_operational_usd"] = float(rem_op)
    doc["remaining_hard_limit_usd"] = float(rem_hard)
    doc["request_count"] = len(entries_raw)
    doc["completed_request_count"] = completed_count
    doc["ambiguous_request_count"] = ambiguous_count
    doc["released_unbilled_count"] = released_count
    doc["active_reservation_count"] = active_count
    doc["retry_count"] = retry_count
    doc["totals_tokens"] = {
        "prompt_tokens": tot_prompt,
        "uncached_input_tokens": tot_uncached,
        "cached_input_tokens": tot_cached,
        "completion_tokens": tot_completion,
        "reasoning_tokens": tot_reasoning,
        "total_tokens": tot_prompt + tot_completion,
    }
    doc["by_model"] = by_model_serialized
    return (committed, ambiguous, active, total_accounted)


def _build_clean_ledger_doc(
    *,
    hard_limit_usd: float = HARD_LIMIT_USD,
    operational_ceiling_usd: float = OPERATIONAL_CEILING_USD,
    live_execution_status: str = "initialized",
    missing_env_var: str | None = None,
) -> dict[str, Any]:
    hard_dec, op_dec = validate_budget_limits(
        hard_limit_usd=hard_limit_usd,
        operational_ceiling_usd=operational_ceiling_usd,
    )
    if live_execution_status not in VALID_LIVE_EXECUTION_STATUSES:
        raise ValueError(f"Unsupported live_execution_status: {live_execution_status!r}")
    now = _utc_now_iso()
    doc: dict[str, Any] = {
        "schema_version": LEDGER_SCHEMA_VERSION,
        "ledger_id": str(uuid.uuid4()),
        "created_at_utc": now,
        "updated_at_utc": now,
        "currency": "USD",
        "hard_limit_usd": float(hard_dec),
        "operational_ceiling_usd": float(op_dec),
        "live_execution_status": live_execution_status,
        "missing_env_var": sanitize_ledger_text(missing_env_var, max_len=64),
        "committed_usd": 0.0,
        "ambiguous_retained_usd": 0.0,
        "active_reserved_usd": 0.0,
        "total_accounted_usd": 0.0,
        "remaining_operational_usd": float(op_dec),
        "remaining_hard_limit_usd": float(hard_dec),
        "request_count": 0,
        "completed_request_count": 0,
        "ambiguous_request_count": 0,
        "released_unbilled_count": 0,
        "active_reservation_count": 0,
        "retry_count": 0,
        "totals_tokens": {
            "prompt_tokens": 0,
            "uncached_input_tokens": 0,
            "cached_input_tokens": 0,
            "completion_tokens": 0,
            "reasoning_tokens": 0,
            "total_tokens": 0,
        },
        "by_model": {},
        "entries": [],
    }
    _recompute_aggregates(doc)
    return doc


class BudgetLedger:
    """Thread-safe, cross-process file-locked, atomically persisted JSON budget ledger."""

    def __init__(
        self,
        path: Path | str = DEFAULT_LEDGER_PATH,
        *,
        operational_ceiling_usd: float = OPERATIONAL_CEILING_USD,
        hard_limit_usd: float = HARD_LIMIT_USD,
        initialize_if_missing: bool = True,
    ) -> None:
        self._hard_limit_dec, self._op_ceiling_dec = validate_budget_limits(
            hard_limit_usd=hard_limit_usd,
            operational_ceiling_usd=operational_ceiling_usd,
        )
        self._path = Path(path).resolve()
        self._lock_path = self._path.with_name(f"{self._path.name}.lock")
        self._thread_lock = _get_thread_lock(self._path)

        if initialize_if_missing:
            self.ensure_initialized()
        elif self._path.exists():
            # Validate persisted integrity & ceiling constraints immediately on attach.
            with self._locked():
                self._load_locked()

    @property
    def path(self) -> Path:
        return self._path

    @property
    def lock_path(self) -> Path:
        return self._lock_path

    @property
    def hard_limit_usd(self) -> float:
        return float(self._hard_limit_dec)

    @property
    def operational_ceiling_usd(self) -> float:
        return float(self._op_ceiling_dec)

    @contextlib.contextmanager
    def _locked(self) -> Iterator[None]:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        with self._thread_lock:
            lock_fd = os.open(
                str(self._lock_path),
                os.O_CREAT | os.O_RDWR,
                0o600,
            )
            try:
                if fcntl is not None:
                    fcntl.flock(lock_fd, fcntl.LOCK_EX)
                yield
            finally:
                try:
                    if fcntl is not None:
                        fcntl.flock(lock_fd, fcntl.LOCK_UN)
                finally:
                    os.close(lock_fd)

    def _load_locked(self) -> dict[str, Any]:
        if not self._path.exists():
            raise LedgerCorruptedError(f"Budget ledger file does not exist: {self._path}")
        try:
            raw_text = self._path.read_text(encoding="utf-8")
        except OSError as exc:
            raise LedgerCorruptedError(f"Unable to read budget ledger {self._path}: {exc}") from exc

        try:
            doc = json.loads(raw_text)
        except json.JSONDecodeError as exc:
            raise LedgerCorruptedError(f"Budget ledger JSON is corrupted: {exc}") from exc

        if not isinstance(doc, dict):
            raise LedgerCorruptedError("Budget ledger root must be a JSON object.")
        if doc.get("schema_version") != LEDGER_SCHEMA_VERSION:
            raise LedgerCorruptedError(
                f"Unsupported budget ledger schema_version: {doc.get('schema_version')!r}"
            )
        if "hard_limit_usd" not in doc or "operational_ceiling_usd" not in doc:
            raise LedgerCorruptedError("Budget ledger missing hard_limit_usd or operational_ceiling_usd.")

        persisted_hard, persisted_op = validate_budget_limits(
            hard_limit_usd=float(_to_decimal(doc["hard_limit_usd"], field_name="hard_limit_usd")),
            operational_ceiling_usd=float(
                _to_decimal(doc["operational_ceiling_usd"], field_name="operational_ceiling_usd")
            ),
        )
        # Never allow opening a ledger with a higher limit than the persisted limit.
        if self._hard_limit_dec > persisted_hard:
            raise BudgetLimitViolationError(
                f"Refusing to raise persisted hard_limit_usd from {float(persisted_hard):.2f} "
                f"to {float(self._hard_limit_dec):.2f}."
            )
        if self._op_ceiling_dec > persisted_op:
            raise BudgetLimitViolationError(
                f"Refusing to raise persisted operational_ceiling_usd from {float(persisted_op):.2f} "
                f"to {float(self._op_ceiling_dec):.2f}."
            )

        stored_total = _q_usd(
            _to_decimal(doc.get("total_accounted_usd", 0.0), field_name="total_accounted_usd")
        )
        _comm, _amb, _act, recomputed_total = _recompute_aggregates(doc)
        if abs(stored_total - recomputed_total) > Decimal("0.0001"):
            raise LedgerCorruptedError(
                f"Ledger integrity check failed: stored total_accounted_usd={float(stored_total):.6f} "
                f"!= recomputed={float(recomputed_total):.6f}."
            )
        return doc

    def _write_locked(self, doc: dict[str, Any]) -> None:
        doc["updated_at_utc"] = _utc_now_iso()
        _recompute_aggregates(doc)
        serialized = json.dumps(doc, ensure_ascii=False, indent=2) + "\n"

        # Defense-in-depth: refuse to persist any active secret literal.
        for secret in _active_env_secrets():
            if secret in serialized:
                raise LedgerCorruptedError(
                    "Refusing to write budget ledger: detected unredacted secret material."
                )

        tmp_path: Path | None = None
        try:
            with tempfile.NamedTemporaryFile(
                mode="w",
                encoding="utf-8",
                dir=str(self._path.parent),
                prefix=f".{self._path.name}.",
                suffix=".tmp",
                delete=False,
            ) as tmp_file:
                tmp_path = Path(tmp_file.name)
                tmp_file.write(serialized)
                tmp_file.flush()
                os.fsync(tmp_file.fileno())
            os.replace(tmp_path, self._path)
            tmp_path = None
        finally:
            if tmp_path is not None and tmp_path.exists():
                try:
                    tmp_path.unlink()
                except OSError:
                    pass

    def ensure_initialized(
        self,
        *,
        live_execution_status: str = "initialized",
        missing_env_var: str | None = None,
    ) -> dict[str, Any]:
        """Atomically initialize the ledger if absent; otherwise verify integrity and return summary."""
        with self._locked():
            if not self._path.exists():
                doc = _build_clean_ledger_doc(
                    hard_limit_usd=float(self._hard_limit_dec),
                    operational_ceiling_usd=float(self._op_ceiling_dec),
                    live_execution_status=live_execution_status,
                    missing_env_var=missing_env_var,
                )
                self._write_locked(doc)
            else:
                doc = self._load_locked()
            return self._snapshot_from_doc(doc)

    def _effective_limits(self, doc: dict[str, Any]) -> tuple[Decimal, Decimal]:
        persisted_hard = _q_usd(_to_decimal(doc["hard_limit_usd"], field_name="hard_limit_usd"))
        persisted_op = _q_usd(
            _to_decimal(doc["operational_ceiling_usd"], field_name="operational_ceiling_usd")
        )
        eff_hard = min(HARD_LIMIT_DECIMAL, persisted_hard, self._hard_limit_dec)
        eff_op = min(eff_hard, persisted_op, self._op_ceiling_dec)
        return (eff_hard, eff_op)

    def _snapshot_from_doc(self, doc: dict[str, Any]) -> dict[str, Any]:
        eff_hard, eff_op = self._effective_limits(doc)
        total_acc = _q_usd(_to_decimal(doc["total_accounted_usd"], field_name="total_accounted_usd"))
        rem_op = _q_usd(max(Decimal("0"), eff_op - total_acc))
        rem_hard = _q_usd(max(Decimal("0"), eff_hard - total_acc))
        return {
            "schema_version": doc["schema_version"],
            "ledger_id": doc["ledger_id"],
            "ledger_path": str(self._path),
            "currency": doc["currency"],
            "created_at_utc": doc["created_at_utc"],
            "updated_at_utc": doc["updated_at_utc"],
            "live_execution_status": doc.get("live_execution_status", "initialized"),
            "missing_env_var": doc.get("missing_env_var"),
            "hard_limit_usd": float(eff_hard),
            "operational_ceiling_usd": float(eff_op),
            "committed_usd": float(doc["committed_usd"]),
            "ambiguous_retained_usd": float(doc["ambiguous_retained_usd"]),
            "active_reserved_usd": float(doc["active_reserved_usd"]),
            "total_accounted_usd": float(total_acc),
            "remaining_operational_usd": float(rem_op),
            "remaining_hard_limit_usd": float(rem_hard),
            "request_count": int(doc["request_count"]),
            "completed_request_count": int(doc["completed_request_count"]),
            "ambiguous_request_count": int(doc["ambiguous_request_count"]),
            "released_unbilled_count": int(doc["released_unbilled_count"]),
            "active_reservation_count": int(doc["active_reservation_count"]),
            "retry_count": int(doc["retry_count"]),
            "totals_tokens": dict(doc["totals_tokens"]),
            "by_model": {k: dict(v) for k, v in doc["by_model"].items()},
        }

    def snapshot(self) -> dict[str, Any]:
        """Return an atomic, up-to-date summary snapshot of the ledger."""
        with self._locked():
            doc = self._load_locked()
            return self._snapshot_from_doc(doc)

    def list_entries(
        self,
        *,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        model: str | None = None,
    ) -> list[LedgerEntry]:
        """Return chronologically ordered ledger entries matching optional filters."""
        with self._locked():
            doc = self._load_locked()
            entries = [LedgerEntry.from_dict(item) for item in doc["entries"]]
        if scenario_id is not None:
            entries = [e for e in entries if e.scenario_id == scenario_id]
        if turn_id is not None:
            entries = [e for e in entries if e.turn_id == turn_id]
        if model is not None:
            norm = model.strip().lower()
            entries = [
                e for e in entries if e.model.lower() == norm or e.pricing_model_id.lower() == norm
            ]
        return entries

    def set_live_execution_status(
        self,
        status: str,
        *,
        missing_env_var: str | None = None,
    ) -> dict[str, Any]:
        """Atomically update the ledger's `live_execution_status` metadata."""
        if status not in VALID_LIVE_EXECUTION_STATUSES:
            raise ValueError(
                f"Invalid live_execution_status {status!r}; expected one of "
                f"{sorted(VALID_LIVE_EXECUTION_STATUSES)}."
            )
        with self._locked():
            doc = self._load_locked()
            doc["live_execution_status"] = status
            doc["missing_env_var"] = sanitize_ledger_text(missing_env_var, max_len=64)
            self._write_locked(doc)
            return self._snapshot_from_doc(doc)

    def reserve(
        self,
        *,
        model: str,
        pricing_model_id: str,
        estimated_cost_usd: float,
        purpose: str,
        caller: str,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        attempt: int = 1,
        tool_round: int = 0,
        long_context_tier: bool = False,
    ) -> BudgetReservation:
        """Atomically check cumulative ceiling and persist a pre-request reservation."""
        if isinstance(estimated_cost_usd, bool) or not isinstance(estimated_cost_usd, (int, float)):
            raise ValueError(f"estimated_cost_usd must be numeric, got {estimated_cost_usd!r}.")
        if not math.isfinite(estimated_cost_usd) or estimated_cost_usd <= 0.0:
            raise ValueError(
                f"estimated_cost_usd must be strictly positive and finite, got {estimated_cost_usd!r}."
            )
        if isinstance(attempt, bool) or not isinstance(attempt, int) or attempt < 1:
            raise ValueError(f"attempt must be an integer >= 1, got {attempt!r}.")
        if isinstance(tool_round, bool) or not isinstance(tool_round, int) or tool_round < 0:
            raise ValueError(f"tool_round must be an integer >= 0, got {tool_round!r}.")

        est_dec = _q_usd(Decimal(str(estimated_cost_usd)))
        if est_dec <= Decimal("0"):
            est_dec = USD_QUANTIZE

        safe_model = sanitize_ledger_text(model, max_len=128) or ""
        safe_pricing_model = sanitize_ledger_text(pricing_model_id, max_len=128) or safe_model
        safe_purpose = sanitize_ledger_text(purpose, max_len=200) or "inference"
        safe_caller = sanitize_ledger_text(caller, max_len=64) or "unknown"
        safe_scenario = sanitize_ledger_text(scenario_id, max_len=128)
        safe_turn = sanitize_ledger_text(turn_id, max_len=128)

        with self._locked():
            doc = self._load_locked()
            eff_hard, eff_op = self._effective_limits(doc)
            current_total = _q_usd(
                _to_decimal(doc["total_accounted_usd"], field_name="total_accounted_usd")
            )
            projected = _q_usd(current_total + est_dec)
            remaining_op = _q_usd(max(Decimal("0"), eff_op - current_total))

            if projected > eff_op or projected > eff_hard or projected > HARD_LIMIT_DECIMAL:
                raise BudgetExceededError(
                    f"Budget reservation rejected: current_accounted=${float(current_total):.6f} + "
                    f"estimated=${float(est_dec):.6f} = ${float(projected):.6f} exceeds "
                    f"operational_ceiling=${float(eff_op):.2f} (hard_limit=${float(eff_hard):.2f}).",
                    requested_usd=float(est_dec),
                    total_accounted_usd=float(current_total),
                    operational_ceiling_usd=float(eff_op),
                    hard_limit_usd=float(eff_hard),
                    remaining_operational_usd=float(remaining_op),
                )

            now = _utc_now_iso()
            reservation_id = f"res-{uuid.uuid4()}"
            entry = LedgerEntry(
                reservation_id=reservation_id,
                created_at_utc=now,
                updated_at_utc=now,
                model=safe_model,
                pricing_model_id=safe_pricing_model,
                purpose=safe_purpose,
                caller=safe_caller,
                scenario_id=safe_scenario,
                turn_id=safe_turn,
                attempt=attempt,
                tool_round=tool_round,
                status="reserved",
                estimated_cost_usd=float(est_dec),
                actual_cost_usd=None,
                accounted_cost_usd=float(est_dec),
                http_status=None,
                reason=None,
                prompt_tokens=None,
                uncached_input_tokens=None,
                cached_input_tokens=None,
                completion_tokens=None,
                reasoning_tokens=None,
                long_context_tier=bool(long_context_tier),
                provider_reported=False,
            )
            doc["entries"].append(entry.to_dict())
            self._write_locked(doc)

            after_total = _q_usd(
                _to_decimal(doc["total_accounted_usd"], field_name="total_accounted_usd")
            )
            after_rem_op = _q_usd(max(Decimal("0"), eff_op - after_total))

            return BudgetReservation(
                reservation_id=reservation_id,
                model=safe_model,
                pricing_model_id=safe_pricing_model,
                estimated_cost_usd=float(est_dec),
                purpose=safe_purpose,
                caller=safe_caller,
                scenario_id=safe_scenario,
                turn_id=safe_turn,
                attempt=attempt,
                tool_round=tool_round,
                created_at_utc=now,
                total_accounted_after_reserve_usd=float(after_total),
                remaining_operational_after_reserve_usd=float(after_rem_op),
            )

    def _find_reserved_index(self, doc: dict[str, Any], reservation_id: str) -> tuple[int, LedgerEntry]:
        for idx, raw in enumerate(doc["entries"]):
            if isinstance(raw, dict) and raw.get("reservation_id") == reservation_id:
                entry = LedgerEntry.from_dict(raw)
                if entry.status != "reserved":
                    raise ReservationStateError(
                        f"Reservation {reservation_id!r} is already finalized with status={entry.status!r}."
                    )
                return (idx, entry)
        raise ReservationStateError(f"Unknown reservation_id: {reservation_id!r}")

    def reconcile_completed(
        self,
        reservation_id: str,
        breakdown: ActualCostBreakdown,
        *,
        status: str = "completed",
        http_status: int | None = 200,
        reason: str | None = None,
    ) -> LedgerEntry:
        """Atomically reconcile an active reservation against verified provider usage."""
        if status != "completed":
            raise ReservationStateError(
                f"reconcile_completed only accepts status='completed', got {status!r}."
            )
        safe_reason = sanitize_ledger_text(reason, max_len=240)
        with self._locked():
            doc = self._load_locked()
            idx, existing = self._find_reserved_index(doc, reservation_id)
            actual_dec = _q_usd(_to_decimal(breakdown.total_cost_usd, field_name="total_cost_usd"))
            updated = LedgerEntry(
                reservation_id=existing.reservation_id,
                created_at_utc=existing.created_at_utc,
                updated_at_utc=_utc_now_iso(),
                model=existing.model,
                pricing_model_id=breakdown.pricing_model_id,
                purpose=existing.purpose,
                caller=existing.caller,
                scenario_id=existing.scenario_id,
                turn_id=existing.turn_id,
                attempt=existing.attempt,
                tool_round=existing.tool_round,
                status="completed",
                estimated_cost_usd=existing.estimated_cost_usd,
                actual_cost_usd=float(actual_dec),
                accounted_cost_usd=float(actual_dec),
                http_status=http_status,
                reason=safe_reason,
                prompt_tokens=breakdown.prompt_tokens,
                uncached_input_tokens=breakdown.uncached_input_tokens,
                cached_input_tokens=breakdown.cached_input_tokens,
                completion_tokens=breakdown.completion_tokens,
                reasoning_tokens=breakdown.reasoning_tokens,
                long_context_tier=breakdown.long_context_tier,
                provider_reported=True,
            )
            doc["entries"][idx] = updated.to_dict()
            self._write_locked(doc)
            return updated

    def retain_reservation(
        self,
        reservation_id: str,
        reason: str,
        *,
        status: str = "ambiguous_retained",
        http_status: int | None = None,
    ) -> LedgerEntry:
        """Permanently retain a conservative reservation for ambiguous or usage-unknown outcomes."""
        if status not in ("ambiguous_retained", "usage_unknown_retained"):
            raise ReservationStateError(f"Unsupported retention status: {status!r}")
        safe_reason = sanitize_ledger_text(reason, max_len=240) or status
        with self._locked():
            doc = self._load_locked()
            idx, existing = self._find_reserved_index(doc, reservation_id)
            updated = LedgerEntry(
                reservation_id=existing.reservation_id,
                created_at_utc=existing.created_at_utc,
                updated_at_utc=_utc_now_iso(),
                model=existing.model,
                pricing_model_id=existing.pricing_model_id,
                purpose=existing.purpose,
                caller=existing.caller,
                scenario_id=existing.scenario_id,
                turn_id=existing.turn_id,
                attempt=existing.attempt,
                tool_round=existing.tool_round,
                status=status,
                estimated_cost_usd=existing.estimated_cost_usd,
                actual_cost_usd=None,
                accounted_cost_usd=existing.estimated_cost_usd,
                http_status=http_status,
                reason=safe_reason,
                prompt_tokens=None,
                uncached_input_tokens=None,
                cached_input_tokens=None,
                completion_tokens=None,
                reasoning_tokens=None,
                long_context_tier=existing.long_context_tier,
                provider_reported=False,
            )
            doc["entries"][idx] = updated.to_dict()
            self._write_locked(doc)
            return updated

    def release_unbilled(
        self,
        reservation_id: str,
        reason: str,
        *,
        http_status: int | None = None,
    ) -> LedgerEntry:
        """Release a reservation ONLY for provably unbilled outcomes (pre-send or 4xx/429)."""
        if http_status is not None and http_status not in PROVABLY_UNBILLED_HTTP_STATUSES:
            raise ReservationStateError(
                f"Refusing to release reservation as unbilled for HTTP {http_status}: "
                "only pre-send (None) or provably unbilled 4xx/429 statuses may be released."
            )
        safe_reason = sanitize_ledger_text(reason, max_len=240) or "provably_unbilled"
        with self._locked():
            doc = self._load_locked()
            idx, existing = self._find_reserved_index(doc, reservation_id)
            updated = LedgerEntry(
                reservation_id=existing.reservation_id,
                created_at_utc=existing.created_at_utc,
                updated_at_utc=_utc_now_iso(),
                model=existing.model,
                pricing_model_id=existing.pricing_model_id,
                purpose=existing.purpose,
                caller=existing.caller,
                scenario_id=existing.scenario_id,
                turn_id=existing.turn_id,
                attempt=existing.attempt,
                tool_round=existing.tool_round,
                status="released_unbilled",
                estimated_cost_usd=existing.estimated_cost_usd,
                actual_cost_usd=0.0,
                accounted_cost_usd=0.0,
                http_status=http_status,
                reason=safe_reason,
                prompt_tokens=None,
                uncached_input_tokens=None,
                cached_input_tokens=None,
                completion_tokens=None,
                reasoning_tokens=None,
                long_context_tier=existing.long_context_tier,
                provider_reported=False,
            )
            doc["entries"][idx] = updated.to_dict()
            self._write_locked(doc)
            return updated

    def get_entry(self, reservation_id: str) -> LedgerEntry:
        """Look up a single ledger entry by reservation_id."""
        with self._locked():
            doc = self._load_locked()
            for raw in doc["entries"]:
                if isinstance(raw, dict) and raw.get("reservation_id") == reservation_id:
                    return LedgerEntry.from_dict(raw)
        raise ReservationStateError(f"Unknown reservation_id: {reservation_id!r}")
