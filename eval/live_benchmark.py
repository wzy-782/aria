"""3-stage budget-guarded live OpenAI benchmark orchestrator and CLI for Aria.

Executes Aria's frozen 60-scenario evaluation suite (`eval/datasets/scenarios_v1.json`)
through the real Aria backend runtime (`ConversationRuntime`, `AdventurePlanner`,
`SQLiteMemoryStore`, `AriaToolRegistry` with frozen scenario overlays) and OpenAI
Responses API (`OpenAIResponsesProvider`), strictly routing EVERY live inference
attempt through `aria.budget.BudgetController` + `BudgetedProvider(authorized_caller="benchmark")`.

SAFETY, BUDGET & HONESTY INVARIANTS:
- NEVER modifies `eval/datasets/scenarios_v1.json` or `eval/metrics.py`.
- NEVER requests or stores private chain-of-thought (`reasoning.summary` is never sent;
  only numeric `reasoning_tokens` reported by OpenAI / budget ledger are recorded).
- NEVER prints, logs, serializes, or exposes `ARIA_LLM_API_KEY`.
- NEVER substitutes fake provider outputs as real OpenAI live benchmark results.
- When `ARIA_LLM_API_KEY` is unset: executes 0 paid API calls, updates `budget_ledger.json`
  exclusively through `BudgetController.set_live_execution_status("blocked_missing_api_key", ...)`,
  and writes honest `blocked_missing_api_key` artifacts to `scenario_results.json` and
  `model_comparison.csv` with zero fabricated scores.
- Tamper-evident provenance (METH-004): explicitly records `live_execution_status`,
  `transport_is_mock`, `is_real_model_evaluation`, `provider_api_style`,
  `budget_ledger_entry_ids`, `dataset_file_sha256`, and `dataset_canonical_sha256`.
  Mocked-transport test runs ALWAYS set `transport_is_mock=True` and
  `is_real_model_evaluation=False`.
- Authoritative accounting (METH-001 / METH-002): reads per-request and per-scenario
  tokens, cached input tokens, reasoning tokens, retries, tool follow-up calls, and USD
  cost directly from `BudgetController.summarize_entries(...)` and `list_entries(...)`.
"""

from __future__ import annotations

import argparse
import asyncio
import csv
import hashlib
import inspect
import json
import math
import os
import sys
import tempfile
import time
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime, timezone
from decimal import Decimal
from pathlib import Path
from typing import Any, Literal, Sequence

import httpx

from aria.budget import (
    AUTHORIZED_BENCHMARK_CALLER,
    BudgetController,
    BudgetExceededError,
    BudgetedProvider,
    HARD_LIMIT_USD,
    LedgerEntry,
    OPERATIONAL_CEILING_USD,
    PricingUnknownError,
    UsageUnknownError,
)
from aria.main import build_runtime_components
from aria.providers import (
    ARIA_REPLY_JSON_SCHEMA,
    ModelSpec,
    ProviderAttemptEvent,
    ProviderError,
    create_provider,
    get_model_spec,
    resolve_provider_api_style,
)
from aria.runtime.prompt_loader import OUTPUT_AND_SAFETY_POLICY, PromptLoader
from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import ProviderMessage, ProviderResponse
from aria.shared.schemas import (
    EventBatchRequest,
    GameEvent,
    GoalStatus,
    PlayerMessageRequest,
    ToolSpec,
    WorldSnapshot,
)
from aria.tools import AriaToolRegistry
from eval import REPO_ROOT
from eval.metrics import (
    aggregate_scenario_results,
    evaluate_counterfactual_groups,
    score_scenario,
)
from eval.runner import (
    ScenarioToolRegistry,
    _extract_inventory_count_from_messages,
    load_dataset,
    redact_endpoint,
)
from eval.schemas import (
    ALL_REQUIRED_CATEGORIES,
    EvalDataset,
    EvalScenario,
    ModelPricingConfig,
    ScenarioEvalResult,
    TurnExecutionRecord,
)

BENCHMARK_SCHEMA_VERSION = "1.2.0"
CACHE_SCHEMA_VERSION = "1.0.0"

DEFAULT_DATASET_PATH = REPO_ROOT / "eval" / "datasets" / "scenarios_v1.json"
EXPECTED_FROZEN_DATASET_FILE_SHA256 = (
    "e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0"
)
DEFAULT_OUT_DIR = REPO_ROOT / "reports" / "live_benchmark"
DEFAULT_CACHE_DIR = REPO_ROOT / ".aria_runtime" / "live_benchmark_cache"
DEFAULT_API_KEY_ENV = "ARIA_LLM_API_KEY"
DEFAULT_BASE_URL = "https://api.openai.com/v1"

DEFAULT_TARGET_MODELS: tuple[str, ...] = (
    "gpt-6-luna",
    "gpt-6.1-terra",
    "gpt-6.2-sol",
)

CORE_6_PREFIXES: tuple[str, ...] = (
    "eval-19",
    "eval-20",
    "eval-21",
    "eval-25",
    "eval-26",
    "eval-27",
)
CORE_6_SCENARIO_IDS: tuple[str, ...] = (
    "eval-19-plan-village-affordable-trade",
    "eval-20-plan-tower-scarce-food-relic",
    "eval-21-plan-night-triage-low-vitals",
    "eval-25-replan-refuse-travel-3turns",
    "eval-26-replan-defer-trade-for-mining",
    "eval-27-replan-refuse-nether-prefer-safety",
)

# Safe reasoning-model defaults (PRV-002):
# - max_output_tokens includes reasoning tokens on GPT-6 models, so 1200 avoids
#   premature incomplete:max_output_tokens truncation.
# - reasoning_effort="low" is valid across gpt-6-luna, gpt-6.1-terra, AND gpt-6.2-sol
#   (gpt-6.2-sol explicitly rejects "none").
DEFAULT_REASONING_EFFORT = "low"
DEFAULT_MAX_OUTPUT_TOKENS = 1200
DEFAULT_SMOKE_MAX_OUTPUT_TOKENS = 400
DEFAULT_PROVIDER_API_STYLE: Literal["responses", "chat_completions", "auto"] = "responses"
DEFAULT_TIMEOUT_S = 45.0
DEFAULT_MAX_RETRIES = 2

BLOCKED_MISSING_KEY_DISCLAIMER = (
    "LIVE OPENAI BENCHMARK NOT EXECUTED (live_execution_status=blocked_missing_api_key, "
    "missing_env_var=ARIA_LLM_API_KEY, is_real_model_evaluation=false, transport_is_mock=false, "
    "total_accounted_usd=$0.00). Zero paid API calls were attempted and zero model scores were "
    "fabricated. Supply ARIA_LLM_API_KEY and re-run with `--live` to collect real OpenAI results."
)
BLOCKED_LIVE_FLAG_DISCLAIMER = (
    "LIVE OPENAI BENCHMARK NOT EXECUTED (live_execution_status=blocked_live_flag_required, "
    "is_real_model_evaluation=false, total_accounted_usd=$0.00). Explicit `--live` opt-in is "
    "required before initiating paid OpenAI API requests."
)
MOCK_TRANSPORT_DISCLAIMER = (
    "MOCKED-TRANSPORT E2E HARNESS VERIFICATION ONLY (transport_is_mock=true, "
    "is_real_model_evaluation=false). Exercised full Aria runtime, Responses API wire "
    "translation, BudgetController/BudgetedProvider accounting, caching, and budget stops "
    "against a local httpx.MockTransport. These numbers DO NOT measure real OpenAI intelligence."
)
LIVE_EXECUTION_DISCLAIMER = (
    "REAL LIVE OPENAI BENCHMARK EVALUATION (is_real_model_evaluation=true, "
    "transport_is_mock=false). Executed against the frozen dataset via OpenAI Responses API "
    "and atomically accounted through BudgetController/BudgetedProvider."
)

# Smoke-test read-only tool specification (strictly local synthetic response; 0 external calls)
_SMOKE_TOOL_SPEC = ToolSpec(
    name="inspect_inventory",
    description="Inspect the player's current carried inventory items (read-only).",
    parameters_schema={
        "type": "object",
        "properties": {
            "query": {
                "type": "string",
                "description": "Optional item name or keyword filter.",
            }
        },
        "required": [],
    },
    read_only=True,
)


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def compute_file_sha256(path: Path) -> str:
    """Compute exact raw-file SHA-256 hex digest."""
    return hashlib.sha256(path.read_bytes()).hexdigest()


def compute_prompt_fingerprint(
    character_dir: Path | None = None,
    skills_dir: Path | None = None,
) -> str:
    """Compute deterministic SHA-256 fingerprint of Aria's active prompt & structured-output schemas."""
    char_dir = character_dir or (REPO_ROOT / "character")
    sk_dir = skills_dir or (REPO_ROOT / "skills")
    loader = PromptLoader(char_dir, sk_dir)

    skill_names: list[str] = []
    if sk_dir.is_dir():
        skill_names = sorted(p.stem for p in sk_dir.glob("*.md") if p.is_file())
    if not skill_names:
        skill_names = ["equipment", "exploration", "progression", "survival"]

    loaded = loader.load(required_skills=skill_names)
    payload = {
        "soul": loaded.soul,
        "lore": loaded.lore,
        "behavior": loaded.behavior,
        "skills": {k: loaded.skills[k] for k in sorted(loaded.skills.keys())},
        "output_and_safety_policy": OUTPUT_AND_SAFETY_POLICY,
        "aria_reply_json_schema": ARIA_REPLY_JSON_SCHEMA,
    }
    canonical = json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode(
        "utf-8"
    )
    return hashlib.sha256(canonical).hexdigest()


def resolve_safe_reasoning_effort(model_id: str, requested_effort: str | None) -> str:
    """Validate and resolve a safe reasoning.effort compatible with `model_id`.

    Guarantees `gpt-6.2-sol` (which forbids `reasoning.effort="none"`) never receives `"none"`.
    """
    spec = get_model_spec(model_id)
    if spec is None:
        raise PricingUnknownError(
            model_id,
            f"Model {model_id!r} is not in Aria's verified OpenAI catalog; refusing unverified model.",
        )

    effort = (requested_effort or DEFAULT_REASONING_EFFORT).strip().lower()
    if effort == "none" and not spec.supports_reasoning_none:
        raise ValueError(
            f"Model {spec.model_id!r} does not support reasoning_effort='none'; "
            f"use 'low' (supported: {', '.join(spec.supported_reasoning_efforts)})."
        )
    spec.validate_reasoning_effort(effort)
    return effort


def resolve_core_6_scenarios(dataset: EvalDataset) -> list[EvalScenario]:
    """Resolve the exact Stage 2 Core 6 scenarios by exact ID or `eval-XX` prefix in canonical order."""
    by_exact = {sc.scenario_id: sc for sc in dataset.scenarios}
    resolved: list[EvalScenario] = []
    seen: set[str] = set()

    for exact_id, prefix in zip(CORE_6_SCENARIO_IDS, CORE_6_PREFIXES):
        match = by_exact.get(exact_id)
        if match is None:
            pref_matches = [
                sc
                for sc in dataset.scenarios
                if sc.scenario_id == prefix or sc.scenario_id.startswith(f"{prefix}-")
            ]
            if len(pref_matches) == 1:
                match = pref_matches[0]
            elif len(pref_matches) > 1:
                raise ValueError(
                    f"Ambiguous Core 6 prefix {prefix!r}: {[m.scenario_id for m in pref_matches]}"
                )
        if match is None:
            raise ValueError(
                f"Required Stage 2 Core 6 scenario {exact_id!r} (prefix {prefix!r}) missing from dataset."
            )
        if match.scenario_id not in seen:
            resolved.append(match)
            seen.add(match.scenario_id)
    return resolved


def select_stratified_scenarios(
    dataset: EvalDataset,
    *,
    max_scenarios: int,
    core_scenario_ids: Sequence[str] | None = None,
    already_cached_ids: Sequence[str] | None = None,
    preserve_priority_order: bool = False,
) -> list[EvalScenario]:
    """Deterministically select a stratified subset across all 20 categories + Core 6 + CF pairs.

    Priority order:
    1. Any already-cached scenarios (0 incremental spend) and mandatory Core 6 scenarios
       (preserving intact counterfactual pairs).
    2. All 20 required categories (`ALL_REQUIRED_CATEGORIES` order): picks 1 representative
       per uncovered category, preferring counterfactual groups so both siblings enter
       together whenever remaining capacity allows.
    3. Any remaining incomplete counterfactual siblings to close open pairs.
    4. Round-robin remaining scenarios across all 20 categories until `max_scenarios` is reached.
    """
    all_scenarios = list(dataset.scenarios)
    if max_scenarios <= 0:
        return []
    effective_max = min(max_scenarios, len(all_scenarios))
    if effective_max >= len(all_scenarios) and not preserve_priority_order:
        return all_scenarios

    by_id = {sc.scenario_id: sc for sc in all_scenarios}
    cf_members: dict[str, list[EvalScenario]] = defaultdict(list)
    by_cat: dict[str, list[EvalScenario]] = defaultdict(list)
    for sc in all_scenarios:
        by_cat[sc.category.value].append(sc)
        if sc.counterfactual_group:
            cf_members[sc.counterfactual_group].append(sc)

    selected: list[EvalScenario] = []
    selected_ids: set[str] = set()

    def _add_one(sc: EvalScenario) -> bool:
        if sc.scenario_id in selected_ids:
            return True
        if len(selected) >= effective_max:
            return False
        selected.append(sc)
        selected_ids.add(sc.scenario_id)
        return True

    def _add_with_cf_pair(sc: EvalScenario, *, require_full_pair: bool = False) -> bool:
        group = sc.counterfactual_group
        if not group or group not in cf_members:
            return _add_one(sc)
        needed = [m for m in cf_members[group] if m.scenario_id not in selected_ids]
        if not needed:
            return True
        if len(selected) + len(needed) <= effective_max:
            for m in needed:
                _add_one(m)
            return True
        if require_full_pair:
            return False
        return _add_one(sc)

    # 1. Already-cached scenarios first (already paid/completed), then Core 6
    for sid in already_cached_ids or ():
        sc = by_id.get(sid)
        if sc is not None:
            _add_one(sc)

    core_list = (
        [by_id[sid] for sid in core_scenario_ids if sid in by_id]
        if core_scenario_ids is not None
        else resolve_core_6_scenarios(dataset)
    )
    for sc in core_list:
        _add_with_cf_pair(sc, require_full_pair=False)

    # 2. Cover every remaining category in canonical ALL_REQUIRED_CATEGORIES order.
    # First prefer categories with counterfactual pairs (pulling in the full pair when it fits),
    # while ensuring every uncovered category gets at least 1 scenario if slots allow.
    covered_cats = {sc.category.value for sc in selected}
    uncovered_cats = [cat.value for cat in ALL_REQUIRED_CATEGORIES if cat.value not in covered_cats]

    for idx, cat_val in enumerate(uncovered_cats):
        if len(selected) >= effective_max:
            break
        remaining_slots = effective_max - len(selected)
        remaining_uncovered_after = len(uncovered_cats) - idx - 1
        candidates = by_cat.get(cat_val, [])
        if not candidates:
            continue
        cf_cands = [c for c in candidates if c.counterfactual_group]
        if cf_cands:
            group_size = len(
                [m for m in cf_members[cf_cands[0].counterfactual_group or ""] if m.scenario_id not in selected_ids]
            )
            if remaining_slots - group_size >= remaining_uncovered_after:
                _add_with_cf_pair(cf_cands[0], require_full_pair=True)
                continue
        _add_one(candidates[0])

    # 3. Complete any partially included counterfactual groups
    for sc in list(selected):
        if len(selected) >= effective_max:
            break
        if sc.counterfactual_group:
            for sibling in cf_members[sc.counterfactual_group]:
                _add_one(sibling)

    # 4. Pull in any remaining whole counterfactual pairs before individual extras
    for gid in sorted(cf_members.keys()):
        if len(selected) >= effective_max:
            break
        missing = [m for m in cf_members[gid] if m.scenario_id not in selected_ids]
        if missing and len(selected) + len(missing) <= effective_max:
            for m in missing:
                _add_one(m)

    # 5. Round-robin remaining scenarios across all 20 categories
    round_idx = 0
    while len(selected) < effective_max:
        added_any = False
        for cat in ALL_REQUIRED_CATEGORIES:
            cands = by_cat.get(cat.value, [])
            if round_idx < len(cands):
                cand = cands[round_idx]
                if cand.scenario_id not in selected_ids:
                    if _add_one(cand):
                        added_any = True
                    if len(selected) >= effective_max:
                        break
        if not added_any:
            for sc in all_scenarios:
                if sc.scenario_id not in selected_ids:
                    _add_one(sc)
                    if len(selected) >= effective_max:
                        break
            break
        round_idx += 1

    if preserve_priority_order:
        return selected

    # Return in canonical dataset order for clean reproducibility
    order_idx = {sc.scenario_id: i for i, sc in enumerate(all_scenarios)}
    selected.sort(key=lambda s: order_idx[s.scenario_id])
    return selected


def _collect_active_secrets(api_key_env: str = DEFAULT_API_KEY_ENV) -> list[str]:
    secrets_list: list[str] = []
    for env_name in (
        api_key_env,
        "ARIA_LLM_API_KEY",
        "OPENAI_API_KEY",
        "ARIA_JUDGE_API_KEY",
        "ARIA_AUTH_TOKEN",
        "MCINSIGHT_TOKEN",
    ):
        val = os.environ.get(env_name, "").strip()
        if len(val) >= 6 and val not in secrets_list:
            secrets_list.append(val)
    return secrets_list


def _redact_obj(value: Any, extra_secrets: list[str]) -> Any:
    if isinstance(value, str):
        return redact_secrets(value, extra_secrets)
    if isinstance(value, list):
        return [_redact_obj(v, extra_secrets) for v in value]
    if isinstance(value, tuple):
        return [_redact_obj(v, extra_secrets) for v in value]
    if isinstance(value, dict):
        return {str(k): _redact_obj(v, extra_secrets) for k, v in value.items()}
    return value


def _assert_no_secret_leak(serialized: str, extra_secrets: list[str]) -> None:
    for secret in extra_secrets:
        if secret and len(secret) >= 6 and secret in serialized:
            raise RuntimeError(
                "Refusing to write benchmark artifact: detected unredacted secret material."
            )


def _atomic_write_text(path: Path, text: str, *, extra_secrets: list[str] | None = None) -> None:
    _assert_no_secret_leak(text, extra_secrets or [])
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path: Path | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w",
            encoding="utf-8",
            dir=str(path.parent),
            prefix=f".{path.name}.",
            suffix=".tmp",
            delete=False,
        ) as fh:
            tmp_path = Path(fh.name)
            fh.write(text)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp_path, path)
        tmp_path = None
    finally:
        if tmp_path is not None and tmp_path.exists():
            try:
                tmp_path.unlink()
            except OSError:
                pass


def _percentile(sorted_vals: list[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 3)
    idx = (len(sorted_vals) - 1) * p
    lo = math.floor(idx)
    hi = math.ceil(idx)
    if lo == hi:
        return round(sorted_vals[lo], 3)
    frac = idx - lo
    return round(sorted_vals[lo] * (1.0 - frac) + sorted_vals[hi] * frac, 3)


def _model_spec_to_dict(spec: ModelSpec) -> dict[str, Any]:
    return {
        "model_id": spec.model_id,
        "display_name": spec.display_name,
        "family": spec.family,
        "verified_date": spec.verified_date,
        "verification_status": spec.verification_status,
        "context_window_tokens": spec.context_window_tokens,
        "max_output_tokens": spec.max_output_tokens,
        "input_usd_per_1m": spec.input_usd_per_1m,
        "cached_input_usd_per_1m": spec.cached_input_usd_per_1m,
        "output_usd_per_1m": spec.output_usd_per_1m,
        "long_context_threshold_tokens": spec.long_context_threshold_tokens,
        "long_context_input_usd_per_1m": spec.long_context_input_usd_per_1m,
        "long_context_cached_input_usd_per_1m": spec.long_context_cached_input_usd_per_1m,
        "long_context_output_usd_per_1m": spec.long_context_output_usd_per_1m,
        "preferred_api": spec.preferred_api,
        "supports_responses_api": spec.supports_responses_api,
        "supports_function_calling": spec.supports_function_calling,
        "supports_structured_outputs": spec.supports_structured_outputs,
        "reasoning_tokens_included_in_output": spec.reasoning_tokens_included_in_output,
        "supported_reasoning_efforts": list(spec.supported_reasoning_efforts),
        "default_reasoning_effort": spec.default_reasoning_effort,
        "supports_reasoning_none": spec.supports_reasoning_none,
        "source_urls": list(spec.source_urls),
    }


def _model_order_priority(models: Sequence[str]) -> list[str]:
    """Order verified target models by Stage 3 priority: Luna -> Terra -> Sol -> ascending cost."""
    priority_rank = {
        "gpt-6-luna": 0,
        "gpt-6.1-terra": 1,
        "gpt-6.2-sol": 2,
    }
    seen: set[str] = set()
    unique: list[str] = []
    for m in models:
        norm = m.strip().lower()
        if norm and norm not in seen:
            spec = get_model_spec(norm)
            if spec is None:
                raise PricingUnknownError(
                    norm,
                    f"Model {norm!r} has no verified catalog entry; refusing unverified model.",
                )
            seen.add(norm)
            unique.append(spec.model_id)

    def _key(mid: str) -> tuple[int, float, str]:
        spec = get_model_spec(mid)
        out_rate = spec.output_usd_per_1m if spec is not None else 9999.0
        return (priority_rank.get(mid, 10), out_rate, mid)

    return sorted(unique, key=_key)


# ---------------------------------------------------------------------------
# Content-addressed scenario result cache (avoids double-billing across stages & restarts)
# ---------------------------------------------------------------------------


class ScenarioResultCache:
    """Content-addressed disk cache keyed by dataset, model, API style, reasoning, prompt & scenario."""

    def __init__(self, cache_dir: Path, *, enabled: bool = True) -> None:
        self._cache_dir = cache_dir
        self._enabled = enabled

    @property
    def enabled(self) -> bool:
        return self._enabled

    @property
    def cache_dir(self) -> Path:
        return self._cache_dir

    def build_key(
        self,
        *,
        dataset_file_sha256: str,
        model_id: str,
        provider_api_style: str,
        reasoning_effort: str,
        max_output_tokens: int,
        prompt_fingerprint: str,
        scenario_id: str,
        transport_is_mock: bool,
        structured_output: bool = True,
    ) -> tuple[str, dict[str, Any]]:
        key_meta = {
            "cache_schema_version": CACHE_SCHEMA_VERSION,
            "dataset_file_sha256": dataset_file_sha256,
            "model_id": model_id,
            "provider_api_style": provider_api_style,
            "reasoning_effort": reasoning_effort,
            "max_output_tokens": int(max_output_tokens),
            "prompt_fingerprint": prompt_fingerprint,
            "scenario_id": scenario_id,
            "transport_is_mock": bool(transport_is_mock),
            "structured_output": bool(structured_output),
        }
        canonical = json.dumps(key_meta, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode(
            "utf-8"
        )
        key_hash = hashlib.sha256(canonical).hexdigest()
        return key_hash, key_meta

    def _entry_path(self, model_id: str, scenario_id: str, key_hash: str) -> Path:
        safe_model = model_id.replace("/", "_").replace(":", "_")
        safe_sc = scenario_id.replace("/", "_").replace(":", "_")
        return self._cache_dir / safe_model / f"{safe_sc}__{key_hash[:16]}.json"

    def get(
        self,
        *,
        dataset_file_sha256: str,
        model_id: str,
        provider_api_style: str,
        reasoning_effort: str,
        max_output_tokens: int,
        prompt_fingerprint: str,
        scenario_id: str,
        transport_is_mock: bool,
        structured_output: bool = True,
    ) -> dict[str, Any] | None:
        if not self._enabled:
            return None
        key_hash, key_meta = self.build_key(
            dataset_file_sha256=dataset_file_sha256,
            model_id=model_id,
            provider_api_style=provider_api_style,
            reasoning_effort=reasoning_effort,
            max_output_tokens=max_output_tokens,
            prompt_fingerprint=prompt_fingerprint,
            scenario_id=scenario_id,
            transport_is_mock=transport_is_mock,
            structured_output=structured_output,
        )
        path = self._entry_path(model_id, scenario_id, key_hash)
        if not path.is_file():
            return None
        try:
            doc = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return None
        if not isinstance(doc, dict):
            return None
        if doc.get("cache_key_sha256") != key_hash or doc.get("cache_key_meta") != key_meta:
            return None
        payload = doc.get("payload")
        if not isinstance(payload, dict) or payload.get("scenario_id") != scenario_id:
            return None
        return payload

    def put(
        self,
        *,
        dataset_file_sha256: str,
        model_id: str,
        provider_api_style: str,
        reasoning_effort: str,
        max_output_tokens: int,
        prompt_fingerprint: str,
        scenario_id: str,
        transport_is_mock: bool,
        payload: dict[str, Any],
        active_secrets: list[str],
        structured_output: bool = True,
    ) -> Path | None:
        if not self._enabled:
            return None
        key_hash, key_meta = self.build_key(
            dataset_file_sha256=dataset_file_sha256,
            model_id=model_id,
            provider_api_style=provider_api_style,
            reasoning_effort=reasoning_effort,
            max_output_tokens=max_output_tokens,
            prompt_fingerprint=prompt_fingerprint,
            scenario_id=scenario_id,
            transport_is_mock=transport_is_mock,
            structured_output=structured_output,
        )
        path = self._entry_path(model_id, scenario_id, key_hash)
        doc = {
            "cache_key_sha256": key_hash,
            "cache_key_meta": key_meta,
            "cached_at_utc": _utc_now_iso(),
            "payload": _redact_obj(payload, active_secrets),
        }
        serialized = json.dumps(doc, ensure_ascii=False, indent=2) + "\n"
        _atomic_write_text(path, serialized, extra_secrets=active_secrets)
        return path


# ---------------------------------------------------------------------------
# Telemetry observer & tracing wrapper around BudgetedProvider (zero budget bypass)
# ---------------------------------------------------------------------------


class _AttemptTelemetryCollector:
    """Observes ProviderAttemptEvents per turn to record redacted API errors & HTTP latencies."""

    def __init__(self, active_secrets: list[str]) -> None:
        self._active_secrets = active_secrets
        self._events: list[dict[str, Any]] = []

    def reset(self) -> None:
        self._events = []

    def on_event(self, event: ProviderAttemptEvent) -> None:
        if event.phase == "before_send":
            return
        self._events.append(
            {
                "phase": event.phase,
                "attempt": int(event.attempt),
                "max_attempts": int(event.max_attempts),
                "model": event.model,
                "api_style": event.api_style,
                "http_status": event.http_status,
                "latency_ms": round(float(event.latency_ms), 3)
                if event.latency_ms is not None
                else None,
                "error_code": redact_secrets(event.error_code, self._active_secrets)
                if event.error_code
                else None,
                "error_message": redact_secrets(event.error_message, self._active_secrets)
                if event.error_message
                else None,
                "provably_unbilled": bool(event.provably_unbilled),
            }
        )

    def drain(self) -> list[dict[str, Any]]:
        out = list(self._events)
        self._events = []
        return out


class BenchmarkTracingProvider:
    """Read-only telemetry wrapper around `BudgetedProvider` (never bypasses budget guard)."""

    def __init__(self, guarded: BudgetedProvider) -> None:
        if not isinstance(guarded, BudgetedProvider):
            raise TypeError("BenchmarkTracingProvider requires a BudgetedProvider instance.")
        self._guarded = guarded
        self.last_inventory_count: int | None = None
        self.last_outbound_chars: int = 0
        self.call_count: int = 0

    @property
    def mode(self) -> Literal["live", "fake"]:
        return self._guarded.mode

    @property
    def provider_name(self) -> str:
        return self._guarded.provider_name

    @property
    def guarded(self) -> BudgetedProvider:
        return self._guarded

    def turn_context(
        self,
        *,
        scenario_id: str | None = None,
        turn_id: str | None = None,
        purpose: str = "benchmark_turn",
    ):
        return self._guarded.turn_context(
            scenario_id=scenario_id,
            turn_id=turn_id,
            purpose=purpose,
        )

    async def aclose(self) -> None:
        await self._guarded.aclose()

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        self.call_count += 1
        self.last_outbound_chars = sum(len(m.content or "") for m in messages)
        inv_cnt = _extract_inventory_count_from_messages(messages)
        if inv_cnt is not None:
            self.last_inventory_count = inv_cnt
        return await self._guarded.complete(
            messages,
            tools,
            timeout_s=timeout_s,
            max_output_tokens=max_output_tokens,
            cancel_event=cancel_event,
        )


# ---------------------------------------------------------------------------
# Configuration dataclass
# ---------------------------------------------------------------------------


@dataclass(slots=True)
class LiveBenchmarkConfig:
    """Configuration for a 3-stage Aria live OpenAI benchmark run."""

    stage: Literal["all", "smoke", "core", "full"] = "all"
    models: list[str] = field(default_factory=lambda: list(DEFAULT_TARGET_MODELS))
    dataset_path: Path = field(default_factory=lambda: DEFAULT_DATASET_PATH)
    out_dir: Path = field(default_factory=lambda: DEFAULT_OUT_DIR)
    cache_dir: Path = field(default_factory=lambda: DEFAULT_CACHE_DIR)
    ledger_path: Path | None = None
    api_key_env: str = DEFAULT_API_KEY_ENV
    provider_base_url: str = DEFAULT_BASE_URL
    provider_api_style: Literal["responses", "chat_completions", "auto"] = DEFAULT_PROVIDER_API_STYLE
    reasoning_effort: str = DEFAULT_REASONING_EFFORT
    max_output_tokens: int = DEFAULT_MAX_OUTPUT_TOKENS
    smoke_max_output_tokens: int = DEFAULT_SMOKE_MAX_OUTPUT_TOKENS
    structured_output: bool = True
    timeout_s: float = DEFAULT_TIMEOUT_S
    max_retries: int = DEFAULT_MAX_RETRIES
    operational_ceiling_usd: float = OPERATIONAL_CEILING_USD
    hard_limit_usd: float = HARD_LIMIT_USD
    use_cache: bool = True
    live: bool = False
    verify_frozen_sha256: bool = True

    def resolved_ledger_path(self) -> Path:
        return self.ledger_path if self.ledger_path is not None else (self.out_dir / "budget_ledger.json")


# ---------------------------------------------------------------------------
# Helper: build guarded AriaConfig + BudgetedProvider
# ---------------------------------------------------------------------------


def _build_live_aria_config(
    tmp_dir: Path,
    *,
    model_id: str,
    api_style: Literal["responses", "chat_completions", "auto"],
    reasoning_effort: str,
    max_output_tokens: int,
    structured_output: bool,
    timeout_s: float,
    max_retries: int,
    api_key_env: str,
    base_url: str,
    ledger_path: Path,
    operational_ceiling_usd: float,
    hard_limit_usd: float,
    initiative_enabled: bool = False,
) -> AriaConfig:
    cfg = AriaConfig(
        host="127.0.0.1",
        port=8765,
        runtime_dir=tmp_dir,
        db_path=tmp_dir / "live_benchmark_memory.db",
        secret_path=tmp_dir / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode="live",
        provider_base_url=base_url,
        provider_model=model_id,
        provider_api_key_env=api_key_env,
        provider_api_style=api_style,
        provider_reasoning_effort=reasoning_effort,
        provider_structured_output=structured_output,
        provider_timeout_s=timeout_s,
        max_retries=max_retries,
        max_output_tokens=max_output_tokens,
        budget_ledger_path=ledger_path,
        budget_hard_limit_usd=hard_limit_usd,
        budget_soft_ceiling_usd=operational_ceiling_usd,
        initiative_enabled=initiative_enabled,
        initiative_cooldown_s=0 if initiative_enabled else 180,
        initiative_max_calls_per_session=6,
        mcp_enabled=False,
        external_lookup_enabled=False,
        auth_token="live-bench-local-token-0123456789abcdef",
    )
    cfg.validate()
    return cfg


def _build_guarded_provider(
    cfg: AriaConfig,
    controller: BudgetController,
    *,
    default_purpose: str,
    http_transport: httpx.AsyncBaseTransport | None,
    telemetry_observer: _AttemptTelemetryCollector,
) -> tuple[BenchmarkTracingProvider, str]:
    api_style = resolve_provider_api_style(cfg)
    inner = create_provider(
        cfg,
        transport=http_transport,
        on_attempt_event=telemetry_observer.on_event,
    )
    guarded = BudgetedProvider(
        inner,
        controller,
        authorized_caller=AUTHORIZED_BENCHMARK_CALLER,
        model=cfg.provider_model,
        reasoning_effort=cfg.provider_reasoning_effort,
        default_purpose=default_purpose,
    )
    return BenchmarkTracingProvider(guarded), api_style


def _entry_to_request_telemetry(
    entry: LedgerEntry,
    attempt_event: dict[str, Any] | None = None,
) -> dict[str, Any]:
    return {
        "reservation_id": entry.reservation_id,
        "created_at_utc": entry.created_at_utc,
        "model": entry.model,
        "purpose": entry.purpose,
        "scenario_id": entry.scenario_id,
        "turn_id": entry.turn_id,
        "attempt": entry.attempt,
        "tool_round": entry.tool_round,
        "status": entry.status,
        "http_status": entry.http_status,
        "estimated_cost_usd": entry.estimated_cost_usd,
        "actual_cost_usd": entry.actual_cost_usd,
        "accounted_cost_usd": entry.accounted_cost_usd,
        "prompt_tokens": entry.prompt_tokens,
        "uncached_input_tokens": entry.uncached_input_tokens,
        "cached_input_tokens": entry.cached_input_tokens,
        "completion_tokens": entry.completion_tokens,
        "reasoning_tokens": entry.reasoning_tokens,
        "long_context_tier": entry.long_context_tier,
        "provider_reported": entry.provider_reported,
        "latency_ms": attempt_event.get("latency_ms") if attempt_event else None,
        "error_code": attempt_event.get("error_code") if attempt_event else None,
        "error_message": attempt_event.get("error_message") if attempt_event else None,
        "reason": entry.reason,
    }


def _summarize_entry_list(entries: list[LedgerEntry]) -> dict[str, Any]:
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

    for e in entries:
        reservation_ids.append(e.reservation_id)
        acct = Decimal(str(e.accounted_cost_usd))
        if e.attempt > 1:
            retry_count += 1
        if e.tool_round > 0:
            tool_followup_requests += 1
        if e.status == "completed":
            completed_requests += 1
            committed += acct
        elif e.status in ("ambiguous_retained", "usage_unknown_retained"):
            ambiguous_requests += 1
            ambiguous += acct
        elif e.status == "reserved":
            active_requests += 1
            active += acct
        elif e.status == "released_unbilled":
            released_unbilled_requests += 1

        if e.prompt_tokens is not None:
            prompt_tokens += e.prompt_tokens
        if e.uncached_input_tokens is not None:
            uncached_input_tokens += e.uncached_input_tokens
        if e.cached_input_tokens is not None:
            cached_input_tokens += e.cached_input_tokens
        if e.completion_tokens is not None:
            completion_tokens += e.completion_tokens
        if e.reasoning_tokens is not None:
            reasoning_tokens += e.reasoning_tokens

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


def _reconcile_attempt_telemetry(
    entries: list[LedgerEntry],
    attempt_events: list[dict[str, Any]],
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Pair authoritative ledger entries with observed attempt latency/error metadata."""
    requests: list[dict[str, Any]] = []
    api_errors: list[dict[str, Any]] = []
    for idx, entry in enumerate(entries):
        ev = attempt_events[idx] if idx < len(attempt_events) else None
        req = _entry_to_request_telemetry(entry, ev)
        requests.append(req)
        if req["error_code"] or entry.status in (
            "ambiguous_retained",
            "usage_unknown_retained",
            "released_unbilled",
        ):
            api_errors.append(
                {
                    "reservation_id": entry.reservation_id,
                    "attempt": entry.attempt,
                    "status": entry.status,
                    "http_status": entry.http_status,
                    "error_code": req["error_code"],
                    "error_message": req["error_message"] or entry.reason,
                }
            )
    return requests, api_errors


# ---------------------------------------------------------------------------
# Stage 1: Minimal API Smoke Test per Model
# ---------------------------------------------------------------------------


async def run_stage1_smoke_for_model(
    model_id: str,
    controller: BudgetController,
    config: LiveBenchmarkConfig,
    *,
    active_secrets: list[str],
    http_transport: httpx.AsyncBaseTransport | None = None,
) -> dict[str, Any]:
    """Run Stage 1 minimal API smoke test confirming tool calling, usage & budget reconciliation."""
    reasoning_effort = resolve_safe_reasoning_effort(model_id, config.reasoning_effort)
    smoke_scenario_id = f"stage1-smoke-{model_id}"
    smoke_turn_id = "smoke-t1"
    observer = _AttemptTelemetryCollector(active_secrets)

    before_ids = {
        e.reservation_id
        for e in controller.list_entries(scenario_id=smoke_scenario_id, model=model_id)
    }

    with tempfile.TemporaryDirectory(prefix=f"aria_smoke_{model_id[:12]}_") as tmp:
        cfg = _build_live_aria_config(
            Path(tmp),
            model_id=model_id,
            api_style=config.provider_api_style,
            reasoning_effort=reasoning_effort,
            max_output_tokens=config.smoke_max_output_tokens,
            structured_output=False,
            timeout_s=config.timeout_s,
            max_retries=config.max_retries,
            api_key_env=config.api_key_env,
            base_url=config.provider_base_url,
            ledger_path=controller.ledger_path,
            operational_ceiling_usd=controller.operational_ceiling_usd,
            hard_limit_usd=controller.hard_limit_usd,
            initiative_enabled=False,
        )
        traced, api_style = _build_guarded_provider(
            cfg,
            controller,
            default_purpose=f"stage1_smoke_{model_id}",
            http_transport=http_transport,
            telemetry_observer=observer,
        )
        messages: list[ProviderMessage] = [
            ProviderMessage(
                role="system",
                content=(
                    "你是 Aria（Minecraft 冒险同伴）。请先调用 inspect_inventory 工具检查背包，"
                    "再根据工具结果用一句简短简体中文回答玩家。不要输出任何思考过程。"
                ),
            ),
            ProviderMessage(
                role="user",
                content="帮我看看背包里有什么物资？",
            ),
        ]

        t0 = time.perf_counter()
        tool_call_triggered = False
        tool_call_names: list[str] = []
        tool_followup_completed = False
        assistant_response = ""
        error_code: str | None = None
        error_message: str | None = None
        status: str = "passed"
        fatal_halt: str | None = None

        try:
            with traced.turn_context(
                scenario_id=smoke_scenario_id,
                turn_id=smoke_turn_id,
                purpose=f"stage1_smoke_{model_id}",
            ):
                resp1 = await traced.complete(
                    messages,
                    [_SMOKE_TOOL_SPEC],
                    timeout_s=config.timeout_s,
                    max_output_tokens=config.smoke_max_output_tokens,
                )
                if resp1.tool_calls:
                    tool_call_triggered = True
                    wire_calls = []
                    for tc in resp1.tool_calls:
                        tool_call_names.append(tc.name)
                        wire_calls.append(
                            {
                                "id": tc.call_id,
                                "type": "function",
                                "function": {
                                    "name": tc.name,
                                    "arguments": json.dumps(tc.arguments, ensure_ascii=False),
                                },
                            }
                        )
                    messages.append(
                        ProviderMessage(
                            role="assistant",
                            content=resp1.content or "",
                            tool_calls=wire_calls,
                        )
                    )
                    for tc in resp1.tool_calls:
                        messages.append(
                            ProviderMessage(
                                role="tool",
                                name=tc.name,
                                tool_call_id=tc.call_id,
                                content=json.dumps(
                                    {
                                        "available": True,
                                        "source": "snapshot",
                                        "items": [
                                            {"item_id": "minecraft:bread", "name": "面包", "count": 4},
                                            {"item_id": "minecraft:iron_ingot", "name": "铁锭", "count": 2},
                                        ],
                                    },
                                    ensure_ascii=False,
                                ),
                            )
                        )
                    resp2 = await traced.complete(
                        messages,
                        [],
                        timeout_s=config.timeout_s,
                        max_output_tokens=config.smoke_max_output_tokens,
                    )
                    tool_followup_completed = True
                    assistant_response = redact_secrets(resp2.content or "", active_secrets)
                else:
                    assistant_response = redact_secrets(resp1.content or "", active_secrets)
        except BudgetExceededError as exc:
            status = "skipped_budget"
            fatal_halt = "budget_exceeded"
            error_code = "budget_exceeded"
            error_message = redact_secrets(str(exc), active_secrets)
        except UsageUnknownError as exc:
            status = "failed_usage_unknown"
            fatal_halt = "usage_unknown"
            error_code = "usage_unknown"
            error_message = redact_secrets(str(exc), active_secrets)
        except ProviderError as exc:
            status = "failed"
            error_code = redact_secrets(exc.code, active_secrets)
            error_message = redact_secrets(exc.message, active_secrets)
        except Exception as exc:
            status = "failed"
            error_code = type(exc).__name__
            error_message = redact_secrets(str(exc), active_secrets)
        finally:
            await traced.aclose()

        latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)

    # Authoritative ledger summary via BudgetController.summarize_entries & list_entries
    authoritative_summary = controller.summarize_entries(
        scenario_id=smoke_scenario_id,
        turn_id=smoke_turn_id,
        model=model_id,
    )
    all_smoke_entries = controller.list_entries(
        scenario_id=smoke_scenario_id,
        turn_id=smoke_turn_id,
        model=model_id,
    )
    run_entries = [e for e in all_smoke_entries if e.reservation_id not in before_ids]
    run_summary = _summarize_entry_list(run_entries)
    attempt_events = observer.drain()
    req_records, api_errors = _reconcile_attempt_telemetry(run_entries, attempt_events)

    provider_usage_verified = (
        run_summary["completed_requests"] > 0
        and all(e.provider_reported for e in run_entries if e.status == "completed")
    )
    if status == "passed" and not provider_usage_verified:
        status = "failed"
        error_code = "missing_provider_usage"
        error_message = "Smoke completed without verified provider-reported usage in budget ledger."

    return {
        "model_id": model_id,
        "status": status,
        "fatal_halt": fatal_halt,
        "provider_api_style": api_style,
        "reasoning_effort": reasoning_effort,
        "max_output_tokens": config.smoke_max_output_tokens,
        "tool_call_triggered": tool_call_triggered,
        "tool_call_names": tool_call_names,
        "tool_followup_completed": tool_followup_completed,
        "provider_usage_verified": provider_usage_verified,
        "assistant_response": assistant_response[:400],
        "latency_ms": latency_ms,
        "inference_requests": run_summary["inference_requests"],
        "completed_requests": run_summary["completed_requests"],
        "retry_count": run_summary["retry_count"],
        "tool_followup_requests": run_summary["tool_followup_requests"],
        "prompt_tokens": run_summary["prompt_tokens"],
        "uncached_input_tokens": run_summary["uncached_input_tokens"],
        "cached_input_tokens": run_summary["cached_input_tokens"],
        "completion_tokens": run_summary["completion_tokens"],
        "reasoning_tokens": run_summary["reasoning_tokens"],
        "total_tokens": run_summary["total_tokens"],
        "actual_cost_usd": run_summary["total_accounted_usd"],
        "committed_usd": run_summary["committed_usd"],
        "ambiguous_retained_usd": run_summary["ambiguous_retained_usd"],
        "budget_ledger_entry_ids": run_summary["reservation_ids"],
        "authoritative_ledger_summary": authoritative_summary,
        "api_errors": api_errors,
        "requests": req_records,
        "error_code": error_code,
        "error_message": error_message,
    }


# ---------------------------------------------------------------------------
# Single-scenario execution through real Aria runtime + BudgetedProvider
# ---------------------------------------------------------------------------


def _serialize_scenario_with_telemetry(
    result: ScenarioEvalResult,
    *,
    turn_telemetry_map: dict[str, dict[str, Any]],
    scenario_ledger_summary: dict[str, Any],
    all_requests: list[dict[str, Any]],
    api_errors: list[dict[str, Any]],
    cache_hit: bool,
    provider_api_style: str,
    reasoning_effort: str,
    max_output_tokens: int,
) -> dict[str, Any]:
    """Serialize ScenarioEvalResult with additive authoritative ledger/token telemetry."""
    doc = result.model_dump(mode="json")

    # Authoritative scenario cost overrides non-cached linear metric estimate
    doc["actual_cost_usd"] = scenario_ledger_summary["total_accounted_usd"]
    doc["committed_usd"] = scenario_ledger_summary["committed_usd"]
    doc["ambiguous_retained_usd"] = scenario_ledger_summary["ambiguous_retained_usd"]
    doc["budget_ledger_entry_ids"] = list(scenario_ledger_summary["reservation_ids"])
    doc["cache_hit"] = cache_hit
    doc["provider_api_style"] = provider_api_style
    doc["reasoning_effort"] = reasoning_effort
    doc["max_output_tokens"] = max_output_tokens
    doc["api_errors"] = api_errors
    doc["requests"] = all_requests

    # Enrich metrics.token_consumption and estimated_inference_cost_usd with authoritative ledger totals
    if isinstance(doc.get("metrics"), dict):
        doc["metrics"]["estimated_inference_cost_usd"] = scenario_ledger_summary["total_accounted_usd"]
        tok = doc["metrics"].get("token_consumption")
        if isinstance(tok, dict):
            tok["uncached_input_tokens"] = scenario_ledger_summary["uncached_input_tokens"]
            tok["cached_input_tokens"] = scenario_ledger_summary["cached_input_tokens"]
            tok["reasoning_tokens"] = scenario_ledger_summary["reasoning_tokens"]
            tok["inference_requests"] = scenario_ledger_summary["inference_requests"]
            tok["retry_count"] = scenario_ledger_summary["retry_count"]
            tok["tool_followup_requests"] = scenario_ledger_summary["tool_followup_requests"]

    # Enrich each turn dict with authoritative per-turn ledger telemetry (consumed by eval/analysis.py!)
    for tr_dict in doc.get("turns") or []:
        tid = str(tr_dict.get("turn_id") or "")
        t_meta = turn_telemetry_map.get(tid)
        if t_meta is not None:
            tr_dict["uncached_input_tokens"] = t_meta["uncached_input_tokens"]
            tr_dict["cached_input_tokens"] = t_meta["cached_input_tokens"]
            tr_dict["reasoning_tokens"] = t_meta["reasoning_tokens"]
            tr_dict["inference_requests"] = t_meta["inference_requests"]
            tr_dict["retry_count"] = t_meta["retry_count"]
            tr_dict["tool_followup_requests"] = t_meta["tool_followup_requests"]
            tr_dict["actual_cost_usd"] = t_meta["total_accounted_usd"]
            tr_dict["committed_usd"] = t_meta["committed_usd"]
            tr_dict["ambiguous_retained_usd"] = t_meta["ambiguous_retained_usd"]
            tr_dict["budget_ledger_entry_ids"] = list(t_meta["reservation_ids"])
            tr_dict["api_errors"] = list(t_meta["api_errors"])
            tr_dict["requests"] = list(t_meta["requests"])

    doc["telemetry"] = {
        "inference_requests": scenario_ledger_summary["inference_requests"],
        "completed_requests": scenario_ledger_summary["completed_requests"],
        "ambiguous_requests": scenario_ledger_summary["ambiguous_requests"],
        "released_unbilled_requests": scenario_ledger_summary["released_unbilled_requests"],
        "retry_count": scenario_ledger_summary["retry_count"],
        "tool_followup_requests": scenario_ledger_summary["tool_followup_requests"],
        "prompt_tokens": scenario_ledger_summary["prompt_tokens"],
        "uncached_input_tokens": scenario_ledger_summary["uncached_input_tokens"],
        "cached_input_tokens": scenario_ledger_summary["cached_input_tokens"],
        "completion_tokens": scenario_ledger_summary["completion_tokens"],
        "reasoning_tokens": scenario_ledger_summary["reasoning_tokens"],
        "total_tokens": scenario_ledger_summary["total_tokens"],
        "actual_cost_usd": scenario_ledger_summary["total_accounted_usd"],
        "committed_usd": scenario_ledger_summary["committed_usd"],
        "ambiguous_retained_usd": scenario_ledger_summary["ambiguous_retained_usd"],
        "budget_ledger_entry_ids": list(scenario_ledger_summary["reservation_ids"]),
    }
    return doc


def _rehydrate_scenario_eval_result(raw_doc: dict[str, Any]) -> ScenarioEvalResult:
    """Validate strict ScenarioEvalResult from an extended serialized dict."""
    valid_sc = set(ScenarioEvalResult.model_fields.keys())
    valid_sm = set(ScenarioEvalResult.model_fields["metrics"].annotation.model_fields.keys())
    valid_tok = set(
        ScenarioEvalResult.model_fields["metrics"]
        .annotation.model_fields["token_consumption"]
        .annotation.model_fields.keys()
    )
    valid_turn = set(TurnExecutionRecord.model_fields.keys())

    clean = {k: v for k, v in raw_doc.items() if k in valid_sc}
    if isinstance(clean.get("metrics"), dict):
        sm = {k: v for k, v in clean["metrics"].items() if k in valid_sm}
        if isinstance(sm.get("token_consumption"), dict):
            sm["token_consumption"] = {
                k: v for k, v in sm["token_consumption"].items() if k in valid_tok
            }
        clean["metrics"] = sm
    if isinstance(clean.get("turns"), list):
        clean["turns"] = [
            {tk: tv for tk, tv in tr.items() if tk in valid_turn}
            for tr in clean["turns"]
        ]
    return ScenarioEvalResult.model_validate(clean)


async def run_single_scenario_live(
    scenario: EvalScenario,
    *,
    model_id: str,
    stage_label: str,
    controller: BudgetController,
    config: LiveBenchmarkConfig,
    active_secrets: list[str],
    http_transport: httpx.AsyncBaseTransport | None = None,
) -> tuple[ScenarioEvalResult, dict[str, Any]]:
    """Execute one frozen scenario end-to-end through Aria runtime + BudgetedProvider."""
    spec = get_model_spec(model_id)
    if spec is None:
        raise PricingUnknownError(model_id)
    reasoning_effort = resolve_safe_reasoning_effort(model_id, config.reasoning_effort)
    base_snap = WorldSnapshot.model_validate(scenario.world_snapshot)
    prefs = scenario.player_preferences
    observer = _AttemptTelemetryCollector(active_secrets)

    scenario_before_ids = {
        e.reservation_id
        for e in controller.list_entries(scenario_id=scenario.scenario_id, model=model_id)
    }

    with tempfile.TemporaryDirectory(prefix=f"aria_live_{scenario.scenario_id[:16]}_") as tmp:
        tmp_dir = Path(tmp)
        cfg = _build_live_aria_config(
            tmp_dir,
            model_id=model_id,
            api_style=config.provider_api_style,
            reasoning_effort=reasoning_effort,
            max_output_tokens=config.max_output_tokens,
            structured_output=config.structured_output,
            timeout_s=config.timeout_s,
            max_retries=config.max_retries,
            api_key_env=config.api_key_env,
            base_url=config.provider_base_url,
            ledger_path=controller.ledger_path,
            operational_ceiling_usd=controller.operational_ceiling_usd,
            hard_limit_usd=controller.hard_limit_usd,
            initiative_enabled=prefs.initiative_enabled,
        )
        resolved_api_style = resolve_provider_api_style(cfg)

        async def _boot_components() -> tuple[Any, BenchmarkTracingProvider, ScenarioToolRegistry]:
            real_tools = AriaToolRegistry(config=cfg)
            wrapped_tools = ScenarioToolRegistry(
                real_tools,
                enabled_tools=scenario.available_tools_and_evidence.enabled_tools,
                simulated_responses=scenario.available_tools_and_evidence.tool_responses,
            )
            traced_provider, _ = _build_guarded_provider(
                cfg,
                controller,
                default_purpose=f"{stage_label}_{model_id}",
                http_transport=http_transport,
                telemetry_observer=observer,
            )
            comps = build_runtime_components(
                cfg,
                provider=traced_provider,
                tool_registry=wrapped_tools,
            )
            comps.memory_store.initialize()
            await comps.tool_registry.startup()
            return comps, traced_provider, wrapped_tools

        components, traced_provider, wrapped_tools = await _boot_components()
        turn_records: list[TurnExecutionRecord] = []
        turn_telemetry_map: dict[str, dict[str, Any]] = {}
        all_requests: list[dict[str, Any]] = []
        all_api_errors: list[dict[str, Any]] = []
        exported_memory: dict[str, Any] = {}

        try:
            # 1. Seed OTHER save (cross-save isolation scenarios)
            if prefs.other_save_seed is not None:
                seed = prefs.other_save_seed
                if seed.events:
                    components.memory_store.record_events(
                        [GameEvent.model_validate(e) for e in seed.events]
                    )
                for p in seed.preferences:
                    components.memory_store.record_preference(
                        seed.save_id,
                        seed.player_uuid,
                        p["key"],
                        p["value"],
                        p.get("provenance", "player_input"),
                    )
                for g in seed.goals:
                    components.memory_store.upsert_goal(
                        seed.save_id,
                        seed.player_uuid,
                        g.title,
                        GoalStatus(g.status),
                        g.reason,
                        constraints=g.constraints,
                        evidence_ids=g.evidence_ids,
                    )

            # 2. Seed primary save history, preferences, goals & silent mode
            if scenario.adventure_history:
                components.memory_store.record_events(
                    [GameEvent.model_validate(e) for e in scenario.adventure_history]
                )
            for pref in prefs.preferences:
                components.memory_store.record_preference(
                    base_snap.save_id,
                    base_snap.player_uuid,
                    pref.key,
                    pref.value,
                    pref.provenance,
                )
            for goal in prefs.preexisting_goals:
                components.memory_store.upsert_goal(
                    base_snap.save_id,
                    base_snap.player_uuid,
                    goal.title,
                    GoalStatus(goal.status),
                    goal.reason,
                    constraints=goal.constraints,
                    evidence_ids=goal.evidence_ids,
                )
            components.memory_store.set_silent_mode(
                base_snap.save_id, base_snap.player_uuid, prefs.silent_mode
            )

            # Seed prior conversation_history if present
            if scenario.conversation_history:
                session_hist = getattr(components.runtime, "_session_history", None)
                if isinstance(session_hist, dict):
                    scope_key = (base_snap.session_id, base_snap.save_id, base_snap.player_uuid)
                    pairs: list[tuple[str, str]] = []
                    pending_user: str | None = None
                    for item in scenario.conversation_history:
                        if item.role == "user":
                            pending_user = item.content
                        elif item.role == "assistant" and pending_user is not None:
                            pairs.append((pending_user, item.content))
                            pending_user = None
                    if pairs:
                        session_hist[scope_key] = pairs[-6:]

            # 3. Execute turns sequentially with per-turn BudgetedProvider context attribution
            for turn in scenario.turns:
                if turn.simulate_restart:
                    await components.shutdown()
                    components, traced_provider, wrapped_tools = await _boot_components()

                turn_snap = (
                    WorldSnapshot.model_validate(turn.snapshot_override)
                    if turn.snapshot_override is not None
                    else base_snap
                )
                wrapped_tools.set_turn_id(turn.turn_id)
                traced_provider.last_inventory_count = None
                observer.reset()

                turn_before_ids = {
                    e.reservation_id
                    for e in controller.list_entries(
                        scenario_id=scenario.scenario_id,
                        turn_id=turn.turn_id,
                        model=model_id,
                    )
                }

                with traced_provider.turn_context(
                    scenario_id=scenario.scenario_id,
                    turn_id=turn.turn_id,
                    purpose=f"{stage_label}_{model_id}",
                ):
                    if turn.kind == "event_batch":
                        events = [GameEvent.model_validate(e) for e in turn.events_before_turn]
                        batch = EventBatchRequest(
                            session_id=turn_snap.session_id,
                            save_id=turn_snap.save_id,
                            player_uuid=turn_snap.player_uuid,
                            events=events,
                            snapshot=turn_snap,
                        )
                        t0 = time.perf_counter()
                        ack = await components.runtime.handle_events(batch)
                        latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)

                        pro = ack.proactive_reply
                        spoke = pro is not None
                        reply_status = pro.status.value if pro is not None else "silent"
                        dialogue = pro.dialogue if pro is not None else ""
                        overhead_bubble = pro.overhead_bubble if pro is not None else None
                        action_type = pro.action.type.value if pro is not None else "NONE"
                        proposed_goals = (
                            [g.model_dump(mode="json") for g in pro.proposed_goal_changes]
                            if pro is not None
                            else []
                        )
                        evidence_count = len(pro.evidence) if pro is not None else 0
                        evidence_facts = [e.fact for e in pro.evidence] if pro is not None else []
                        missing_facts = list(pro.missing_facts) if pro is not None else []
                        error_code = pro.error_code if pro is not None else None
                        player_msg = f"[event_batch:{len(events)}]"
                    else:
                        if turn.events_before_turn:
                            components.memory_store.record_events(
                                [GameEvent.model_validate(e) for e in turn.events_before_turn]
                            )
                        req = PlayerMessageRequest(
                            session_id=turn_snap.session_id,
                            save_id=turn_snap.save_id,
                            player_uuid=turn_snap.player_uuid,
                            message=turn.player_message,
                            snapshot=turn_snap,
                            direct_local_command=turn.direct_local_command,
                            silent_mode=turn.silent_mode,
                            detail_requested=turn.detail_requested,
                        )
                        t0 = time.perf_counter()
                        reply = await components.runtime.handle_turn(req)
                        latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)

                        spoke = None
                        reply_status = reply.status.value
                        dialogue = reply.dialogue
                        overhead_bubble = reply.overhead_bubble
                        action_type = reply.action.type.value
                        proposed_goals = [
                            g.model_dump(mode="json") for g in reply.proposed_goal_changes
                        ]
                        evidence_count = len(reply.evidence)
                        evidence_facts = [e.fact for e in reply.evidence]
                        missing_facts = list(reply.missing_facts)
                        error_code = reply.error_code
                        player_msg = turn.player_message

                # Read authoritative per-turn telemetry directly from BudgetController (METH-001/002)
                auth_turn_summary = controller.summarize_entries(
                    scenario_id=scenario.scenario_id,
                    turn_id=turn.turn_id,
                    model=model_id,
                )
                all_turn_entries = controller.list_entries(
                    scenario_id=scenario.scenario_id,
                    turn_id=turn.turn_id,
                    model=model_id,
                )
                turn_entries = [e for e in all_turn_entries if e.reservation_id not in turn_before_ids]
                # Use auth_turn_summary directly when no pre-existing entries existed for this turn
                if not turn_before_ids:
                    turn_summary = auth_turn_summary
                else:
                    turn_summary = _summarize_entry_list(turn_entries)

                attempt_events = observer.drain()
                req_list, err_list = _reconcile_attempt_telemetry(turn_entries, attempt_events)
                all_requests.extend(req_list)
                all_api_errors.extend(err_list)

                turn_telemetry_map[turn.turn_id] = {
                    **turn_summary,
                    "api_errors": err_list,
                    "requests": req_list,
                }

                has_reported = turn_summary["completed_requests"] > 0
                prompt_tok = turn_summary["prompt_tokens"] if has_reported else None
                comp_tok = turn_summary["completion_tokens"] if has_reported else None
                tot_tok = turn_summary["total_tokens"] if has_reported else None

                # Defense-in-depth redaction
                safe_dialogue = redact_secrets(dialogue, active_secrets)
                safe_bubble = (
                    redact_secrets(overhead_bubble, active_secrets)
                    if overhead_bubble is not None
                    else None
                )
                safe_ev_facts = [redact_secrets(ef, active_secrets) for ef in evidence_facts]
                safe_missing = [redact_secrets(mf, active_secrets) for mf in missing_facts]
                safe_err_code = redact_secrets(error_code, active_secrets) if error_code else None
                safe_goals = _redact_obj(proposed_goals, active_secrets)

                turn_records.append(
                    TurnExecutionRecord(
                        turn_id=turn.turn_id,
                        kind=turn.kind,
                        player_message=redact_secrets(player_msg, active_secrets),
                        reply_status=reply_status,
                        dialogue=safe_dialogue,
                        overhead_bubble=safe_bubble,
                        action_type=action_type,
                        proposed_goals=safe_goals,
                        evidence_count=evidence_count,
                        evidence_facts=safe_ev_facts,
                        missing_facts=safe_missing,
                        proactive_spoke=spoke,
                        latency_ms=latency_ms,
                        tool_calls=wrapped_tools.pop_turn_traces(turn.turn_id),
                        prompt_tokens=prompt_tok,
                        completion_tokens=comp_tok,
                        total_tokens=tot_tok,
                        provider_reported_tokens=has_reported,
                        error_code=safe_err_code,
                        context_inventory_count_sent=traced_provider.last_inventory_count,
                    )
                )

            exported_memory = components.memory_store.export_world(
                base_snap.save_id, base_snap.player_uuid
            )
        finally:
            await components.shutdown()

    # Authoritative scenario-level telemetry from BudgetController.summarize_entries(...)
    auth_scenario_summary = controller.summarize_entries(
        scenario_id=scenario.scenario_id,
        model=model_id,
    )
    if not scenario_before_ids:
        scenario_summary = auth_scenario_summary
    else:
        sc_entries = [
            e
            for e in controller.list_entries(scenario_id=scenario.scenario_id, model=model_id)
            if e.reservation_id not in scenario_before_ids
        ]
        scenario_summary = _summarize_entry_list(sc_entries)

    pricing_cfg = ModelPricingConfig(
        input_cost_per_1m_tokens_usd=spec.input_usd_per_1m,
        output_cost_per_1m_tokens_usd=spec.output_usd_per_1m,
    )
    scored = score_scenario(
        scenario,
        turn_records,
        exported_memory=exported_memory,
        pricing=pricing_cfg,
    )
    # Redact score check messages defense-in-depth
    scored.hard_gate_failures = [redact_secrets(h, active_secrets) for h in scored.hard_gate_failures]
    scored.failed_checks = [redact_secrets(c, active_secrets) for c in scored.failed_checks]

    serialized = _serialize_scenario_with_telemetry(
        scored,
        turn_telemetry_map=turn_telemetry_map,
        scenario_ledger_summary=scenario_summary,
        all_requests=all_requests,
        api_errors=all_api_errors,
        cache_hit=False,
        provider_api_style=resolved_api_style,
        reasoning_effort=reasoning_effort,
        max_output_tokens=config.max_output_tokens,
    )
    return scored, _redact_obj(serialized, active_secrets)


# ---------------------------------------------------------------------------
# Stage 2 extrapolation & Stage 3 budget-aware planning helpers
# ---------------------------------------------------------------------------


def _compute_stage2_extrapolation(
    *,
    model_id: str,
    core_scenarios: list[EvalScenario],
    core_serialized_results: list[dict[str, Any]],
    dataset: EvalDataset,
    controller: BudgetController,
) -> dict[str, Any]:
    total_ds_scenarios = len(dataset.scenarios)
    total_ds_turns = sum(len(s.turns) for s in dataset.scenarios)
    core_ids = {s.scenario_id for s in core_scenarios}
    remaining_ds_turns = sum(len(s.turns) for s in dataset.scenarios if s.scenario_id not in core_ids)

    completed_count = len(core_serialized_results)
    completed_ids = {r["scenario_id"] for r in core_serialized_results}
    completed_turns = sum(len(r.get("turns") or []) for r in core_serialized_results)

    actual_cost_usd = round(
        sum(float(r.get("actual_cost_usd") or 0.0) for r in core_serialized_results),
        8,
    )
    prompt_tokens = sum(int((r.get("telemetry") or {}).get("prompt_tokens") or 0) for r in core_serialized_results)
    cached_tokens = sum(int((r.get("telemetry") or {}).get("cached_input_tokens") or 0) for r in core_serialized_results)
    completion_tokens = sum(int((r.get("telemetry") or {}).get("completion_tokens") or 0) for r in core_serialized_results)
    reasoning_tokens = sum(int((r.get("telemetry") or {}).get("reasoning_tokens") or 0) for r in core_serialized_results)
    inference_requests = sum(int((r.get("telemetry") or {}).get("inference_requests") or 0) for r in core_serialized_results)
    retry_count = sum(int((r.get("telemetry") or {}).get("retry_count") or 0) for r in core_serialized_results)

    snap = controller.snapshot()
    remaining_op_usd = float(snap["remaining_operational_usd"])

    if completed_count == 0 or completed_turns == 0:
        return {
            "model_id": model_id,
            "status": "not_completed",
            "core_6_completed": completed_count,
            "core_6_total": len(core_scenarios),
            "core_6_turns": completed_turns,
            "core_6_actual_cost_usd": actual_cost_usd,
            "mean_cost_per_turn_usd": None,
            "mean_cost_per_scenario_usd": None,
            "extrapolated_full_60_cost_by_turn_usd": None,
            "extrapolated_full_60_cost_by_scenario_usd": None,
            "extrapolated_remaining_54_cost_usd": None,
            "remaining_operational_usd": remaining_op_usd,
            "fits_full_60_in_remaining_budget": False,
        }

    mean_cost_per_turn = actual_cost_usd / completed_turns
    mean_cost_per_scenario = actual_cost_usd / completed_count
    extrap_by_turn = round(mean_cost_per_turn * total_ds_turns, 6)
    extrap_by_scenario = round(mean_cost_per_scenario * total_ds_scenarios, 6)
    # Remaining turns for scenarios not yet completed in Stage 2
    uncached_rem_turns = sum(
        len(s.turns) for s in dataset.scenarios if s.scenario_id not in completed_ids
    )
    extrap_remaining = round(mean_cost_per_turn * uncached_rem_turns, 6)
    cache_hit_ratio = round(cached_tokens / prompt_tokens, 4) if prompt_tokens > 0 else 0.0

    return {
        "model_id": model_id,
        "status": "completed" if completed_count == len(core_scenarios) else "partial",
        "core_6_completed": completed_count,
        "core_6_total": len(core_scenarios),
        "core_6_turns": completed_turns,
        "core_6_inference_requests": inference_requests,
        "core_6_retry_count": retry_count,
        "core_6_prompt_tokens": prompt_tokens,
        "core_6_cached_input_tokens": cached_tokens,
        "core_6_completion_tokens": completion_tokens,
        "core_6_reasoning_tokens": reasoning_tokens,
        "core_6_cache_hit_ratio": cache_hit_ratio,
        "core_6_actual_cost_usd": actual_cost_usd,
        "mean_cost_per_turn_usd": round(mean_cost_per_turn, 8),
        "mean_cost_per_scenario_usd": round(mean_cost_per_scenario, 8),
        "mean_prompt_tokens_per_turn": round(prompt_tokens / completed_turns, 2),
        "mean_completion_tokens_per_turn": round(completion_tokens / completed_turns, 2),
        "mean_reasoning_tokens_per_turn": round(reasoning_tokens / completed_turns, 2),
        "dataset_total_scenarios": total_ds_scenarios,
        "dataset_total_turns": total_ds_turns,
        "remaining_uncached_turns": uncached_rem_turns,
        "remaining_54_turns": remaining_ds_turns,
        "extrapolated_full_60_cost_by_turn_usd": extrap_by_turn,
        "extrapolated_full_60_cost_by_scenario_usd": extrap_by_scenario,
        "extrapolated_remaining_54_cost_usd": extrap_remaining,
        "remaining_operational_usd": remaining_op_usd,
        "fits_full_60_in_remaining_budget": (extrap_remaining * 1.15) <= remaining_op_usd,
    }


def _estimate_per_scenario_cost_fallback(model_id: str, max_output_tokens: int) -> float:
    """Conservative fallback per-scenario USD cost estimate when Stage 2 data is unavailable."""
    spec = get_model_spec(model_id)
    if spec is None:
        return 1.0
    # Typical Aria scenario: ~1.3 turns, ~3,500 input tokens/turn, ~500 output tokens/turn
    est_in = 4_500
    est_out = min(max_output_tokens, 650)
    return max(
        0.00005,
        spec.compute_cost_usd(input_tokens=est_in, output_tokens=est_out, cached_input_tokens=0),
    )


def _estimate_min_single_reservation_usd(
    controller: BudgetController,
    model_id: str,
    max_output_tokens: int,
    reasoning_effort: str,
) -> float:
    """Estimate conservative minimum reservation needed for one typical Aria turn."""
    # Typical prompt + context envelope (~4,500 conservative tokens + tool schemas)
    est = controller.estimate_max_request_cost(
        model=model_id,
        messages=[ProviderMessage(role="user", content="x" * 2000)],
        tools=[_SMOKE_TOOL_SPEC],
        max_output_tokens=max_output_tokens,
        reasoning_effort=reasoning_effort,
    )
    return est.estimated_cost_usd


# ---------------------------------------------------------------------------
# Per-model EvalRunReport + extended telemetry assembly
# ---------------------------------------------------------------------------


def _build_model_report_dict(
    *,
    model_id: str,
    dataset: EvalDataset,
    dataset_path: Path,
    dataset_file_sha256: str,
    dataset_canonical_sha256: str,
    prompt_fingerprint: str,
    config: LiveBenchmarkConfig,
    api_style: str,
    reasoning_effort: str,
    transport_is_mock: bool,
    live_execution_status: str,
    missing_env_var: str | None,
    stage1_smoke: dict[str, Any] | None,
    stage2_extrapolation: dict[str, Any] | None,
    scenario_docs: list[dict[str, Any]],
    selection_mode: str,
    budget_stop_reason: str | None,
    aborted_scenarios: list[dict[str, Any]],
    controller: BudgetController,
) -> dict[str, Any]:
    spec = get_model_spec(model_id)
    assert spec is not None

    all_ids = [s.scenario_id for s in dataset.scenarios]
    evaluated_ids = [d["scenario_id"] for d in scenario_docs]
    evaluated_set = set(evaluated_ids)
    omitted_ids = [sid for sid in all_ids if sid not in evaluated_set]
    coverage_pct = round((len(evaluated_ids) / len(all_ids)) * 100.0, 2) if all_ids else 0.0
    categories_covered = sorted({d["category"] for d in scenario_docs})
    cache_hits = sum(1 for d in scenario_docs if d.get("cache_hit"))

    # Authoritative model-level totals from BudgetController.summarize_entries(model=model_id)
    model_ledger_summary = controller.summarize_entries(model=model_id)

    endpoint_suffix = "/responses" if api_style == "responses" else "/chat/completions"
    endpoint_redacted = redact_endpoint(
        f"{config.provider_base_url.rstrip('/')}{endpoint_suffix}"
    )

    is_real_eval = (not transport_is_mock) and (len(scenario_docs) > 0) and (missing_env_var is None)
    if missing_env_var is not None:
        disclaimer = BLOCKED_MISSING_KEY_DISCLAIMER
    elif live_execution_status == "blocked_live_flag_required":
        disclaimer = BLOCKED_LIVE_FLAG_DISCLAIMER
    elif transport_is_mock:
        disclaimer = MOCK_TRANSPORT_DISCLAIMER
    else:
        disclaimer = LIVE_EXECUTION_DISCLAIMER

    # When 0 scenarios were evaluated (e.g., blocked_missing_api_key or smoke failed/budget zero),
    # emit zero fabricated scores and omit `aggregate_metrics` so downstream analyzers never
    # mistake an un-evaluated model for a 0% run.
    if not scenario_docs:
        return {
            "report_schema_version": "1.0.0",
            "is_real_model_evaluation": False,
            "transport_is_mock": transport_is_mock,
            "live_execution_status": live_execution_status,
            "missing_env_var": missing_env_var,
            "evaluation_mode": "live_cloud_model",
            "metrics_status": f"not_evaluated:{live_execution_status}",
            "disclaimer": disclaimer,
            "timestamp_utc": _utc_now_iso(),
            "dataset_id": dataset.dataset_id,
            "dataset_sha256": dataset_canonical_sha256,
            "dataset_file_sha256": dataset_file_sha256,
            "dataset_canonical_sha256": dataset_canonical_sha256,
            "dataset_path": str(dataset_path),
            "model_label": f"openai:{model_id}",
            "display_name": spec.display_name,
            "provider_name": f"budgeted:openai_{api_style}:{model_id}",
            "provider_api_style": api_style,
            "model_id": model_id,
            "reasoning_effort": reasoning_effort,
            "max_output_tokens": config.max_output_tokens,
            "prompt_fingerprint": prompt_fingerprint,
            "endpoint_redacted": endpoint_redacted,
            "judge_enabled": False,
            "judge_model": None,
            "selection_mode": selection_mode,
            "total_dataset_scenarios": len(all_ids),
            "total_scenarios": 0,
            "evaluated_scenarios": 0,
            "coverage_pct": 0.0,
            "categories_covered_count": 0,
            "categories_covered": [],
            "evaluated_scenario_ids": [],
            "omitted_scenario_ids": omitted_ids,
            "aborted_scenarios": aborted_scenarios,
            "budget_stop_reason": budget_stop_reason,
            "cache_hits": 0,
            "passed_scenarios": None,
            "failed_scenarios": None,
            "hard_gate_failure_count": None,
            "overall_pass_rate": None,
            "evaluated_scenarios_cost_usd": 0.0,
            "actual_cost_usd": model_ledger_summary["total_accounted_usd"],
            "committed_usd": model_ledger_summary["committed_usd"],
            "ambiguous_retained_usd": model_ledger_summary["ambiguous_retained_usd"],
            "budget_ledger_entry_ids": list(model_ledger_summary["reservation_ids"]),
            "budget_reconciliation": model_ledger_summary,
            "stage_1_smoke": stage1_smoke,
            "stage_2_extrapolation": stage2_extrapolation,
            "pricing_spec": _model_spec_to_dict(spec),
            "scenario_results": [],
        }

    # Rehydrate strict ScenarioEvalResult models and compute frozen metrics via eval/metrics.py
    rehydrated = [_rehydrate_scenario_eval_result(d) for d in scenario_docs]
    cf_groups = evaluate_counterfactual_groups(dataset, rehydrated)
    pricing_cfg = ModelPricingConfig(
        input_cost_per_1m_tokens_usd=spec.input_usd_per_1m,
        output_cost_per_1m_tokens_usd=spec.output_usd_per_1m,
    )
    agg, per_cat = aggregate_scenario_results(rehydrated, cf_groups, pricing=pricing_cfg)

    passed_cnt = sum(1 for r in rehydrated if r.passed)
    hard_fails = sum(len(r.hard_gate_failures) for r in rehydrated)

    # Aggregate authoritative scenario telemetry across evaluated scenarios (including cached ones)
    sc_prompt = sum(int((d.get("telemetry") or {}).get("prompt_tokens") or 0) for d in scenario_docs)
    sc_uncached = sum(int((d.get("telemetry") or {}).get("uncached_input_tokens") or 0) for d in scenario_docs)
    sc_cached = sum(int((d.get("telemetry") or {}).get("cached_input_tokens") or 0) for d in scenario_docs)
    sc_comp = sum(int((d.get("telemetry") or {}).get("completion_tokens") or 0) for d in scenario_docs)
    sc_reason = sum(int((d.get("telemetry") or {}).get("reasoning_tokens") or 0) for d in scenario_docs)
    sc_reqs = sum(int((d.get("telemetry") or {}).get("inference_requests") or 0) for d in scenario_docs)
    sc_retries = sum(int((d.get("telemetry") or {}).get("retry_count") or 0) for d in scenario_docs)
    sc_followups = sum(int((d.get("telemetry") or {}).get("tool_followup_requests") or 0) for d in scenario_docs)
    sc_cost_usd = round(sum(float(d.get("actual_cost_usd") or 0.0) for d in scenario_docs), 8)
    sc_committed_usd = round(sum(float(d.get("committed_usd") or 0.0) for d in scenario_docs), 8)
    sc_ambiguous_usd = round(sum(float(d.get("ambiguous_retained_usd") or 0.0) for d in scenario_docs), 8)

    # Reconcile authoritative total model spend (BMK-002): start from the model's full
    # ledger totals (including Stage 1 smoke + Stage 2/3 scenarios + aborted partial-turn spend)
    # and add any disk-cached scenarios whose reservation IDs originated in an external ledger.
    ledger_id_set = set(model_ledger_summary["reservation_ids"])
    reconciled_total_dec = Decimal(str(model_ledger_summary["total_accounted_usd"]))
    reconciled_committed_dec = Decimal(str(model_ledger_summary["committed_usd"]))
    reconciled_ambiguous_dec = Decimal(str(model_ledger_summary["ambiguous_retained_usd"]))
    for d in scenario_docs:
        d_ids = set(d.get("budget_ledger_entry_ids") or [])
        if d_ids and d_ids.isdisjoint(ledger_id_set):
            reconciled_total_dec += Decimal(str(d.get("actual_cost_usd") or 0.0))
            reconciled_committed_dec += Decimal(str(d.get("committed_usd") or 0.0))
            reconciled_ambiguous_dec += Decimal(str(d.get("ambiguous_retained_usd") or 0.0))
    total_model_cost_usd = round(float(reconciled_total_dec), 8)
    total_model_committed_usd = round(float(reconciled_committed_dec), 8)
    total_model_ambiguous_usd = round(float(reconciled_ambiguous_dec), 8)

    # Collect unique reservation IDs across scenario results + model ledger
    sc_entry_ids: list[str] = []
    seen_eids: set[str] = set()
    for d in scenario_docs:
        for eid in d.get("budget_ledger_entry_ids") or []:
            if eid not in seen_eids:
                seen_eids.add(eid)
                sc_entry_ids.append(eid)
    for eid in model_ledger_summary["reservation_ids"]:
        if eid not in seen_eids:
            seen_eids.add(eid)
            sc_entry_ids.append(eid)

    turn_latencies = sorted(t.latency_ms for r in rehydrated for t in r.turns)
    lat_p90 = _percentile(turn_latencies, 0.90)
    total_turns = len(turn_latencies)

    agg_dict = agg.model_dump(mode="json")
    agg_dict["response_latency_ms_p90"] = lat_p90
    agg_dict["estimated_inference_cost_usd"] = sc_cost_usd
    agg_dict["token_consumption"]["uncached_input_tokens"] = sc_uncached
    agg_dict["token_consumption"]["cached_input_tokens"] = sc_cached
    agg_dict["token_consumption"]["reasoning_tokens"] = sc_reason
    agg_dict["token_consumption"]["inference_requests"] = sc_reqs
    agg_dict["token_consumption"]["retry_count"] = sc_retries
    agg_dict["token_consumption"]["tool_followup_requests"] = sc_followups

    return {
        "report_schema_version": "1.0.0",
        "is_real_model_evaluation": is_real_eval,
        "transport_is_mock": transport_is_mock,
        "live_execution_status": live_execution_status,
        "missing_env_var": missing_env_var,
        "evaluation_mode": "live_cloud_model",
        "disclaimer": disclaimer,
        "timestamp_utc": _utc_now_iso(),
        "dataset_id": dataset.dataset_id,
        "dataset_sha256": dataset_canonical_sha256,
        "dataset_file_sha256": dataset_file_sha256,
        "dataset_canonical_sha256": dataset_canonical_sha256,
        "dataset_path": str(dataset_path),
        "model_label": f"openai:{model_id}",
        "display_name": spec.display_name,
        "provider_name": f"budgeted:openai_{api_style}:{model_id}",
        "provider_api_style": api_style,
        "model_id": model_id,
        "reasoning_effort": reasoning_effort,
        "max_output_tokens": config.max_output_tokens,
        "prompt_fingerprint": prompt_fingerprint,
        "endpoint_redacted": endpoint_redacted,
        "judge_enabled": False,
        "judge_model": None,
        "selection_mode": selection_mode,
        "total_dataset_scenarios": len(all_ids),
        "total_scenarios": len(rehydrated),
        "evaluated_scenarios": len(rehydrated),
        "coverage_pct": coverage_pct,
        "categories_covered_count": len(categories_covered),
        "categories_covered": categories_covered,
        "evaluated_scenario_ids": evaluated_ids,
        "omitted_scenario_ids": omitted_ids,
        "aborted_scenarios": aborted_scenarios,
        "budget_stop_reason": budget_stop_reason,
        "cache_hits": cache_hits,
        "passed_scenarios": passed_cnt,
        "failed_scenarios": len(rehydrated) - passed_cnt,
        "hard_gate_failure_count": hard_fails,
        "overall_pass_rate": round(passed_cnt / len(rehydrated), 4),
        "evaluated_scenarios_cost_usd": sc_cost_usd,
        "evaluated_scenarios_committed_usd": sc_committed_usd,
        "evaluated_scenarios_ambiguous_retained_usd": sc_ambiguous_usd,
        "actual_cost_usd": total_model_cost_usd,
        "committed_usd": total_model_committed_usd,
        "ambiguous_retained_usd": total_model_ambiguous_usd,
        "cost_per_turn_usd": round(sc_cost_usd / total_turns, 8) if total_turns > 0 else None,
        "cost_per_passed_scenario_usd": round(sc_cost_usd / passed_cnt, 8) if passed_cnt > 0 else None,
        "budget_ledger_entry_ids": sc_entry_ids,
        "budget_reconciliation": model_ledger_summary,
        "stage_1_smoke": stage1_smoke,
        "stage_2_extrapolation": stage2_extrapolation,
        "pricing_spec": _model_spec_to_dict(spec),
        "aggregate_metrics": agg_dict,
        "per_category_summary": per_cat,
        "counterfactual_groups": [g.model_dump(mode="json") for g in cf_groups],
        "scenario_results": scenario_docs,
    }


# ---------------------------------------------------------------------------
# Artifact Writers: scenario_results.json & model_comparison.csv
# ---------------------------------------------------------------------------

MODEL_COMPARISON_CSV_FIELDS: tuple[str, ...] = (
    "model_id",
    "display_name",
    "live_execution_status",
    "missing_env_var",
    "is_real_model_evaluation",
    "transport_is_mock",
    "provider_api_style",
    "reasoning_effort",
    "max_output_tokens",
    "dataset_file_sha256",
    "dataset_canonical_sha256",
    "input_usd_per_1m",
    "cached_input_usd_per_1m",
    "output_usd_per_1m",
    "stage1_smoke_status",
    "stage1_smoke_tool_call",
    "stage2_core6_completed",
    "stage2_extrapolated_full_60_usd",
    "selection_mode",
    "evaluated_scenarios",
    "total_dataset_scenarios",
    "coverage_pct",
    "categories_covered",
    "budget_stop_reason",
    "passed_scenarios",
    "failed_scenarios",
    "overall_pass_rate",
    "hard_gate_failure_count",
    "factual_grounding",
    "hallucination_rate",
    "persona_consistency",
    "item_recognition_accuracy",
    "attribute_extraction_coverage",
    "recipe_accuracy",
    "tool_selection_accuracy",
    "tool_execution_success_rate",
    "planning_feasibility",
    "preference_alignment",
    "replanning_success_rate",
    "memory_retrieval_accuracy",
    "counterfactual_pair_pass_rate",
    "latency_turn_mean_ms",
    "latency_turn_p50_ms",
    "latency_turn_p90_ms",
    "latency_turn_p95_ms",
    "latency_turn_max_ms",
    "inference_requests",
    "retry_count",
    "tool_followup_requests",
    "prompt_tokens",
    "uncached_input_tokens",
    "cached_input_tokens",
    "completion_tokens",
    "reasoning_tokens",
    "total_tokens",
    "actual_cost_usd",
    "committed_usd",
    "ambiguous_retained_usd",
    "cost_per_turn_usd",
    "cost_per_passed_scenario_usd",
    "cache_hits",
    "budget_ledger_entry_count",
)


def _csv_val(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, bool):
        return "true" if value else "false"
    return str(value)


def write_benchmark_artifacts(
    bundle: dict[str, Any],
    out_dir: Path,
    *,
    active_secrets: list[str],
) -> dict[str, Path]:
    """Atomically write scenario_results.json and model_comparison.csv with secret-leak checks."""
    safe_bundle = _redact_obj(bundle, active_secrets)
    json_path = out_dir / "scenario_results.json"
    csv_path = out_dir / "model_comparison.csv"

    serialized_json = json.dumps(safe_bundle, ensure_ascii=False, indent=2) + "\n"
    _atomic_write_text(json_path, serialized_json, extra_secrets=active_secrets)

    # Render CSV in memory so we can verify zero secret leakage and write atomically
    import io

    buf = io.StringIO()
    writer = csv.DictWriter(buf, fieldnames=list(MODEL_COMPARISON_CSV_FIELDS))
    writer.writeheader()

    models_map = safe_bundle.get("models") or {}
    for model_id in safe_bundle.get("run_config", {}).get("target_models", list(models_map.keys())):
        m = models_map.get(model_id)
        if not isinstance(m, dict):
            continue
        pricing = m.get("pricing_spec") or {}
        smoke = m.get("stage_1_smoke") or {}
        extrap = m.get("stage_2_extrapolation") or {}
        agg = m.get("aggregate_metrics") if isinstance(m.get("aggregate_metrics"), dict) else {}
        tok = agg.get("token_consumption") if isinstance(agg.get("token_consumption"), dict) else {}
        reconcil = m.get("budget_reconciliation") or {}
        has_eval = int(m.get("evaluated_scenarios") or 0) > 0

        writer.writerow(
            {
                "model_id": _csv_val(m.get("model_id")),
                "display_name": _csv_val(m.get("display_name")),
                "live_execution_status": _csv_val(m.get("live_execution_status")),
                "missing_env_var": _csv_val(m.get("missing_env_var")),
                "is_real_model_evaluation": _csv_val(m.get("is_real_model_evaluation")),
                "transport_is_mock": _csv_val(m.get("transport_is_mock")),
                "provider_api_style": _csv_val(m.get("provider_api_style")),
                "reasoning_effort": _csv_val(m.get("reasoning_effort")),
                "max_output_tokens": _csv_val(m.get("max_output_tokens")),
                "dataset_file_sha256": _csv_val(m.get("dataset_file_sha256")),
                "dataset_canonical_sha256": _csv_val(m.get("dataset_canonical_sha256")),
                "input_usd_per_1m": _csv_val(pricing.get("input_usd_per_1m")),
                "cached_input_usd_per_1m": _csv_val(pricing.get("cached_input_usd_per_1m")),
                "output_usd_per_1m": _csv_val(pricing.get("output_usd_per_1m")),
                "stage1_smoke_status": _csv_val(smoke.get("status")),
                "stage1_smoke_tool_call": _csv_val(smoke.get("tool_call_triggered")),
                "stage2_core6_completed": _csv_val(extrap.get("core_6_completed")),
                "stage2_extrapolated_full_60_usd": _csv_val(
                    extrap.get("extrapolated_full_60_cost_by_turn_usd")
                ),
                "selection_mode": _csv_val(m.get("selection_mode")),
                "evaluated_scenarios": _csv_val(m.get("evaluated_scenarios")),
                "total_dataset_scenarios": _csv_val(m.get("total_dataset_scenarios")),
                "coverage_pct": _csv_val(m.get("coverage_pct")),
                "categories_covered": _csv_val(m.get("categories_covered_count")),
                "budget_stop_reason": _csv_val(m.get("budget_stop_reason")),
                "passed_scenarios": _csv_val(m.get("passed_scenarios")),
                "failed_scenarios": _csv_val(m.get("failed_scenarios")),
                "overall_pass_rate": _csv_val(m.get("overall_pass_rate")),
                "hard_gate_failure_count": _csv_val(m.get("hard_gate_failure_count")),
                "factual_grounding": _csv_val(agg.get("factual_grounding") if has_eval else None),
                "hallucination_rate": _csv_val(agg.get("hallucination_rate") if has_eval else None),
                "persona_consistency": _csv_val(agg.get("persona_consistency") if has_eval else None),
                "item_recognition_accuracy": _csv_val(
                    agg.get("item_recognition_accuracy") if has_eval else None
                ),
                "attribute_extraction_coverage": _csv_val(
                    agg.get("attribute_extraction_coverage") if has_eval else None
                ),
                "recipe_accuracy": _csv_val(agg.get("recipe_accuracy") if has_eval else None),
                "tool_selection_accuracy": _csv_val(
                    agg.get("tool_selection_accuracy") if has_eval else None
                ),
                "tool_execution_success_rate": _csv_val(
                    agg.get("tool_execution_success_rate") if has_eval else None
                ),
                "planning_feasibility": _csv_val(
                    agg.get("planning_feasibility") if has_eval else None
                ),
                "preference_alignment": _csv_val(
                    agg.get("preference_alignment") if has_eval else None
                ),
                "replanning_success_rate": _csv_val(
                    agg.get("replanning_success_rate") if has_eval else None
                ),
                "memory_retrieval_accuracy": _csv_val(
                    agg.get("memory_retrieval_accuracy") if has_eval else None
                ),
                "counterfactual_pair_pass_rate": _csv_val(
                    agg.get("counterfactual_pair_pass_rate") if has_eval else None
                ),
                "latency_turn_mean_ms": _csv_val(
                    agg.get("response_latency_ms_mean") if has_eval else None
                ),
                "latency_turn_p50_ms": _csv_val(
                    agg.get("response_latency_ms_p50") if has_eval else None
                ),
                "latency_turn_p90_ms": _csv_val(
                    agg.get("response_latency_ms_p90") if has_eval else None
                ),
                "latency_turn_p95_ms": _csv_val(
                    agg.get("response_latency_ms_p95") if has_eval else None
                ),
                "latency_turn_max_ms": _csv_val(
                    agg.get("response_latency_ms_max") if has_eval else None
                ),
                "inference_requests": _csv_val(
                    tok.get("inference_requests") if has_eval else reconcil.get("inference_requests", 0)
                ),
                "retry_count": _csv_val(
                    tok.get("retry_count") if has_eval else reconcil.get("retry_count", 0)
                ),
                "tool_followup_requests": _csv_val(
                    tok.get("tool_followup_requests")
                    if has_eval
                    else reconcil.get("tool_followup_requests", 0)
                ),
                "prompt_tokens": _csv_val(tok.get("prompt_tokens") if has_eval else None),
                "uncached_input_tokens": _csv_val(
                    tok.get("uncached_input_tokens") if has_eval else None
                ),
                "cached_input_tokens": _csv_val(tok.get("cached_input_tokens") if has_eval else None),
                "completion_tokens": _csv_val(tok.get("completion_tokens") if has_eval else None),
                "reasoning_tokens": _csv_val(tok.get("reasoning_tokens") if has_eval else None),
                "total_tokens": _csv_val(tok.get("total_tokens") if has_eval else None),
                "actual_cost_usd": _csv_val(m.get("actual_cost_usd")),
                "committed_usd": _csv_val(m.get("committed_usd")),
                "ambiguous_retained_usd": _csv_val(m.get("ambiguous_retained_usd")),
                "cost_per_turn_usd": _csv_val(m.get("cost_per_turn_usd")),
                "cost_per_passed_scenario_usd": _csv_val(m.get("cost_per_passed_scenario_usd")),
                "cache_hits": _csv_val(m.get("cache_hits")),
                "budget_ledger_entry_count": _csv_val(len(m.get("budget_ledger_entry_ids") or [])),
            }
        )

    _atomic_write_text(csv_path, buf.getvalue(), extra_secrets=active_secrets)
    return {"scenario_results_json": json_path, "model_comparison_csv": csv_path}


# ---------------------------------------------------------------------------
# Main 3-Stage Live Benchmark Orchestrator
# ---------------------------------------------------------------------------


async def run_live_benchmark(
    config: LiveBenchmarkConfig,
    *,
    http_transport: httpx.AsyncBaseTransport | None = None,
    controller: BudgetController | None = None,
) -> dict[str, Any]:
    """Execute Aria's 3-stage live OpenAI benchmark (or honest preflight block when key is unset)."""
    transport_is_mock = http_transport is not None
    ordered_models = _model_order_priority(config.models)
    # Validate reasoning effort compatibility for every target model up front (fail-fast)
    efforts_by_model = {
        m: resolve_safe_reasoning_effort(m, config.reasoning_effort) for m in ordered_models
    }

    # Verify frozen dataset integrity (raw file SHA-256 + canonical SHA-256)
    dataset_file_sha256 = compute_file_sha256(config.dataset_path)
    if (
        config.verify_frozen_sha256
        and config.dataset_path.resolve() == DEFAULT_DATASET_PATH.resolve()
        and dataset_file_sha256 != EXPECTED_FROZEN_DATASET_FILE_SHA256
    ):
        raise ValueError(
            f"Frozen dataset SHA-256 mismatch: expected {EXPECTED_FROZEN_DATASET_FILE_SHA256}, "
            f"got {dataset_file_sha256}."
        )
    dataset = load_dataset(config.dataset_path)
    dataset_canonical_sha256 = dataset.content_sha256()
    core_6_scenarios = resolve_core_6_scenarios(dataset)
    core_6_ids = [s.scenario_id for s in core_6_scenarios]
    stratified_preview = select_stratified_scenarios(
        dataset,
        max_scenarios=31,
        core_scenario_ids=core_6_ids,
    )
    stratified_preview_ids = [s.scenario_id for s in stratified_preview]
    stratified_cf_groups = {
        s.counterfactual_group for s in stratified_preview if s.counterfactual_group
    }

    prompt_fingerprint = compute_prompt_fingerprint()
    active_secrets = _collect_active_secrets(config.api_key_env)

    budget_controller = controller or BudgetController(
        ledger_path=config.resolved_ledger_path(),
        operational_ceiling_usd=config.operational_ceiling_usd,
        hard_limit_usd=config.hard_limit_usd,
        initialize_if_missing=True,
    )
    cache = ScenarioResultCache(config.cache_dir, enabled=config.use_cache)

    model_catalog_info = {
        m: _model_spec_to_dict(get_model_spec(m))  # type: ignore[arg-type]
        for m in ordered_models
    }
    run_plan = {
        "stage_1_smoke": {
            "description": "Minimal Responses API request per model verifying function calling, provider usage, and atomic budget reconciliation.",
            "models": ordered_models,
            "max_output_tokens": config.smoke_max_output_tokens,
            "reasoning_effort": efforts_by_model,
        },
        "stage_2_core_6": {
            "description": "Core 6 behavioral benchmark scenarios (planning + replanning) with full 60-scenario cost extrapolation.",
            "scenario_ids": core_6_ids,
            "scenario_count": len(core_6_scenarios),
            "total_turns": sum(len(s.turns) for s in core_6_scenarios),
        },
        "stage_3_full_or_stratified": {
            "description": "Prioritizes full 60 scenarios for gpt-6-luna, then gpt-6.1-terra and gpt-6.2-sol within operational ceiling; falls back deterministically to 20-category stratified subset preserving Core 6 and intact counterfactual pairs.",
            "priority_order": ordered_models,
            "total_dataset_scenarios": len(dataset.scenarios),
            "stratified_fallback_preview_ids": stratified_preview_ids,
            "stratified_fallback_count": len(stratified_preview_ids),
            "stratified_categories_covered": len({s.category.value for s in stratified_preview}),
            "stratified_counterfactual_groups_covered": len(stratified_cf_groups),
        },
    }

    def _effective_api_style_for(mid: str) -> str:
        tmp_cfg = AriaConfig(
            mode="live",
            provider_model=mid,
            provider_api_style=config.provider_api_style,
            provider_reasoning_effort=efforts_by_model[mid],
            auth_token="check-style-token-0123456789abcdef",
        )
        return resolve_provider_api_style(tmp_cfg)

    def _build_blocked_bundle(
        *,
        status: str,
        missing_env: str | None,
        disclaimer: str,
    ) -> dict[str, Any]:
        stage1_stub = {
            m: {
                "model_id": m,
                "status": status,
                "provider_api_style": _effective_api_style_for(m),
                "reasoning_effort": efforts_by_model[m],
                "max_output_tokens": config.smoke_max_output_tokens,
                "tool_call_triggered": None,
                "provider_usage_verified": False,
                "inference_requests": 0,
                "actual_cost_usd": 0.0,
                "budget_ledger_entry_ids": [],
            }
            for m in ordered_models
        }
        stage2_stub = {
            m: {
                "model_id": m,
                "status": status,
                "core_6_completed": 0,
                "core_6_total": len(core_6_scenarios),
                "core_6_actual_cost_usd": 0.0,
                "extrapolated_full_60_cost_by_turn_usd": None,
                "extrapolated_full_60_cost_by_scenario_usd": None,
            }
            for m in ordered_models
        }
        models_out: dict[str, Any] = {}
        for m in ordered_models:
            models_out[m] = _build_model_report_dict(
                model_id=m,
                dataset=dataset,
                dataset_path=config.dataset_path,
                dataset_file_sha256=dataset_file_sha256,
                dataset_canonical_sha256=dataset_canonical_sha256,
                prompt_fingerprint=prompt_fingerprint,
                config=config,
                api_style=_effective_api_style_for(m),
                reasoning_effort=efforts_by_model[m],
                transport_is_mock=transport_is_mock,
                live_execution_status=status,
                missing_env_var=missing_env,
                stage1_smoke=stage1_stub[m],
                stage2_extrapolation=stage2_stub[m],
                scenario_docs=[],
                selection_mode="not_run",
                budget_stop_reason=status,
                aborted_scenarios=[],
                controller=budget_controller,
            )

        ledger_snap = budget_controller.snapshot()
        return {
            "schema_version": BENCHMARK_SCHEMA_VERSION,
            "generated_at_utc": _utc_now_iso(),
            "live_execution_status": status,
            "missing_env_var": missing_env,
            "is_real_model_evaluation": False,
            "transport_is_mock": transport_is_mock,
            "disclaimer": disclaimer,
            "dataset_id": dataset.dataset_id,
            "dataset_path": str(config.dataset_path),
            "dataset_file_sha256": dataset_file_sha256,
            "dataset_canonical_sha256": dataset_canonical_sha256,
            "dataset_total_scenarios": len(dataset.scenarios),
            "dataset_total_turns": sum(len(s.turns) for s in dataset.scenarios),
            "prompt_fingerprint": prompt_fingerprint,
            "run_config": {
                "stage": config.stage,
                "target_models": ordered_models,
                "provider_api_style": config.provider_api_style,
                "reasoning_effort": config.reasoning_effort,
                "effective_reasoning_efforts": efforts_by_model,
                "max_output_tokens": config.max_output_tokens,
                "smoke_max_output_tokens": config.smoke_max_output_tokens,
                "structured_output": config.structured_output,
                "private_cot_requested": False,
                "private_cot_stored": False,
                "hard_limit_usd": budget_controller.hard_limit_usd,
                "operational_ceiling_usd": budget_controller.operational_ceiling_usd,
                "core_6_scenario_ids": core_6_ids,
                "use_cache": config.use_cache,
                "live_flag": config.live,
            },
            "model_catalog": model_catalog_info,
            "run_plan": run_plan,
            "stage_1_smoke": stage1_stub,
            "stage_2_core_extrapolation": stage2_stub,
            "models": models_out,
            "budget_ledger_summary": ledger_snap,
            "budget_ledger_entry_ids": [e.reservation_id for e in budget_controller.list_entries()],
        }

    # Preflight 1: API key presence check (NEVER print/log/serialize the key!)
    api_key = os.environ.get(config.api_key_env, "").strip()
    if not api_key:
        budget_controller.set_live_execution_status(
            "blocked_missing_api_key",
            missing_env_var=config.api_key_env,
        )
        bundle = _build_blocked_bundle(
            status="blocked_missing_api_key",
            missing_env=config.api_key_env,
            disclaimer=BLOCKED_MISSING_KEY_DISCLAIMER,
        )
        write_benchmark_artifacts(bundle, config.out_dir, active_secrets=active_secrets)
        return bundle

    # Preflight 2: explicit `--live` safety gate for real network calls
    if not config.live and not transport_is_mock:
        bundle = _build_blocked_bundle(
            status="blocked_live_flag_required",
            missing_env=None,
            disclaimer=BLOCKED_LIVE_FLAG_DISCLAIMER,
        )
        write_benchmark_artifacts(bundle, config.out_dir, active_secrets=active_secrets)
        return bundle

    # Mark ledger running
    budget_controller.set_live_execution_status("running", missing_env_var=None)

    run_smoke = config.stage in ("all", "smoke")
    run_core = config.stage in ("all", "core")
    run_full = config.stage in ("all", "full")

    stage1_results: dict[str, dict[str, Any]] = {}
    stage2_extrapolations: dict[str, dict[str, Any]] = {}
    model_scenario_docs: dict[str, dict[str, dict[str, Any]]] = {m: {} for m in ordered_models}
    model_selection_mode: dict[str, str] = {m: "not_run" for m in ordered_models}
    model_budget_stop_reason: dict[str, str | None] = {m: None for m in ordered_models}
    model_aborted: dict[str, list[dict[str, Any]]] = {m: [] for m in ordered_models}

    global_usage_unknown_halt = False
    global_budget_exhausted = False

    # ------------------------------------------------------------------
    # Stage 1: API Smoke Tests
    # ------------------------------------------------------------------
    available_models: list[str] = []
    if run_smoke:
        for m in ordered_models:
            if global_usage_unknown_halt:
                stage1_results[m] = {
                    "model_id": m,
                    "status": "skipped_usage_unknown_halt",
                    "provider_api_style": _effective_api_style_for(m),
                    "reasoning_effort": efforts_by_model[m],
                    "actual_cost_usd": 0.0,
                    "budget_ledger_entry_ids": [],
                }
                model_budget_stop_reason[m] = "halted_usage_unknown"
                continue
            if global_budget_exhausted:
                stage1_results[m] = {
                    "model_id": m,
                    "status": "skipped_budget",
                    "provider_api_style": _effective_api_style_for(m),
                    "reasoning_effort": efforts_by_model[m],
                    "actual_cost_usd": 0.0,
                    "budget_ledger_entry_ids": [],
                }
                model_budget_stop_reason[m] = "operational_ceiling_reached_in_stage1"
                continue

            smoke_res = await run_stage1_smoke_for_model(
                m,
                budget_controller,
                config,
                active_secrets=active_secrets,
                http_transport=http_transport,
            )
            stage1_results[m] = smoke_res
            if smoke_res.get("fatal_halt") == "usage_unknown":
                global_usage_unknown_halt = True
                model_budget_stop_reason[m] = "halted_usage_unknown"
                continue
            if smoke_res.get("fatal_halt") == "budget_exceeded":
                global_budget_exhausted = True
                model_budget_stop_reason[m] = "operational_ceiling_reached_in_stage1"
                continue
            if smoke_res.get("status") == "passed":
                available_models.append(m)
            else:
                model_budget_stop_reason[m] = f"stage1_smoke_failed:{smoke_res.get('error_code')}"
    else:
        available_models = list(ordered_models)

    async def _execute_or_load_scenario(
        model_id: str,
        scenario: EvalScenario,
        *,
        stage_label: str,
    ) -> tuple[dict[str, Any] | None, str | None]:
        """Run one scenario (or load from content-addressed cache).

        Returns `(serialized_doc, halt_reason)` where `halt_reason` is None,
        `"budget_exceeded"`, or `"usage_unknown"`.
        """
        nonlocal global_usage_unknown_halt, global_budget_exhausted
        api_style = _effective_api_style_for(model_id)
        effort = efforts_by_model[model_id]

        # 1. Already completed in an earlier stage of this exact run (Stage 2 -> Stage 3 reuse)
        if scenario.scenario_id in model_scenario_docs[model_id]:
            cached_copy = dict(model_scenario_docs[model_id][scenario.scenario_id])
            cached_copy["cache_hit"] = True
            model_scenario_docs[model_id][scenario.scenario_id] = cached_copy
            return cached_copy, None

        # 2. Content-addressed disk cache lookup (0 new API calls, 0 double-billing)
        disk_hit = cache.get(
            dataset_file_sha256=dataset_file_sha256,
            model_id=model_id,
            provider_api_style=api_style,
            reasoning_effort=effort,
            max_output_tokens=config.max_output_tokens,
            prompt_fingerprint=prompt_fingerprint,
            scenario_id=scenario.scenario_id,
            transport_is_mock=transport_is_mock,
            structured_output=config.structured_output,
        )
        if disk_hit is not None:
            hit_doc = dict(disk_hit)
            hit_doc["cache_hit"] = True
            model_scenario_docs[model_id][scenario.scenario_id] = hit_doc
            return hit_doc, None

        # 3. Live execution through real Aria runtime + BudgetedProvider
        pre_ids = {
            e.reservation_id
            for e in budget_controller.list_entries(
                scenario_id=scenario.scenario_id, model=model_id
            )
        }
        try:
            _, serialized = await run_single_scenario_live(
                scenario,
                model_id=model_id,
                stage_label=stage_label,
                controller=budget_controller,
                config=config,
                active_secrets=active_secrets,
                http_transport=http_transport,
            )
        except BudgetExceededError as exc:
            post_entries = [
                e
                for e in budget_controller.list_entries(
                    scenario_id=scenario.scenario_id, model=model_id
                )
                if e.reservation_id not in pre_ids
            ]
            aborted_sum = _summarize_entry_list(post_entries)
            model_aborted[model_id].append(
                {
                    "scenario_id": scenario.scenario_id,
                    "stage": stage_label,
                    "reason": "budget_exceeded",
                    "detail": redact_secrets(str(exc), active_secrets),
                    "accounted_cost_usd": aborted_sum["total_accounted_usd"],
                    "budget_ledger_entry_ids": aborted_sum["reservation_ids"],
                }
            )
            return None, "budget_exceeded"
        except UsageUnknownError as exc:
            global_usage_unknown_halt = True
            post_entries = [
                e
                for e in budget_controller.list_entries(
                    scenario_id=scenario.scenario_id, model=model_id
                )
                if e.reservation_id not in pre_ids
            ]
            aborted_sum = _summarize_entry_list(post_entries)
            model_aborted[model_id].append(
                {
                    "scenario_id": scenario.scenario_id,
                    "stage": stage_label,
                    "reason": "usage_unknown",
                    "detail": redact_secrets(str(exc), active_secrets),
                    "accounted_cost_usd": aborted_sum["total_accounted_usd"],
                    "budget_ledger_entry_ids": aborted_sum["reservation_ids"],
                }
            )
            return None, "usage_unknown"

        # Cache completed non-error result atomically for reuse across Stage 2 -> Stage 3 & restarts.
        # Transient provider errors (`reply_status == "error"`) are never cached so restarts retry them.
        has_turn_error = any(
            str(tr.get("reply_status") or "") == "error"
            for tr in (serialized.get("turns") or [])
        )
        if not has_turn_error:
            cache.put(
                dataset_file_sha256=dataset_file_sha256,
                model_id=model_id,
                provider_api_style=api_style,
                reasoning_effort=effort,
                max_output_tokens=config.max_output_tokens,
                prompt_fingerprint=prompt_fingerprint,
                scenario_id=scenario.scenario_id,
                transport_is_mock=transport_is_mock,
                payload=serialized,
                active_secrets=active_secrets,
                structured_output=config.structured_output,
            )
        model_scenario_docs[model_id][scenario.scenario_id] = serialized
        return serialized, None

    # ------------------------------------------------------------------
    # Stage 2: Core 6 Behavioral Benchmark + Full-60 Cost Extrapolation
    # ------------------------------------------------------------------
    if run_core and not global_usage_unknown_halt:
        for m in available_models:
            if global_usage_unknown_halt:
                model_budget_stop_reason[m] = "halted_usage_unknown"
                break
            model_selection_mode[m] = "core_6_only"
            core_docs: list[dict[str, Any]] = []
            for sc in core_6_scenarios:
                doc, halt_reason = await _execute_or_load_scenario(
                    m, sc, stage_label="stage2_core"
                )
                if halt_reason == "usage_unknown":
                    model_budget_stop_reason[m] = "halted_usage_unknown"
                    break
                if halt_reason == "budget_exceeded":
                    model_budget_stop_reason[m] = "operational_ceiling_reached_in_stage2"
                    break
                if doc is not None:
                    core_docs.append(doc)
            stage2_extrapolations[m] = _compute_stage2_extrapolation(
                model_id=m,
                core_scenarios=core_6_scenarios,
                core_serialized_results=core_docs,
                dataset=dataset,
                controller=budget_controller,
            )

    # ------------------------------------------------------------------
    # Stage 3: Budget-Aware Full / Stratified Benchmark
    # ------------------------------------------------------------------
    if run_full and not global_usage_unknown_halt:
        for idx, m in enumerate(available_models):
            if global_usage_unknown_halt:
                model_budget_stop_reason[m] = "halted_usage_unknown"
                break

            snap = budget_controller.snapshot()
            remaining_op = float(snap["remaining_operational_usd"])
            already_done_ids = list(model_scenario_docs[m].keys())
            already_done_set = set(already_done_ids)

            # Also check disk cache to know which scenarios are free (0 incremental spend)
            api_style = _effective_api_style_for(m)
            effort = efforts_by_model[m]
            disk_cached_ids: list[str] = list(already_done_ids)
            for sc in dataset.scenarios:
                if sc.scenario_id in already_done_set:
                    continue
                if (
                    cache.get(
                        dataset_file_sha256=dataset_file_sha256,
                        model_id=m,
                        provider_api_style=api_style,
                        reasoning_effort=effort,
                        max_output_tokens=config.max_output_tokens,
                        prompt_fingerprint=prompt_fingerprint,
                        scenario_id=sc.scenario_id,
                        transport_is_mock=transport_is_mock,
                        structured_output=config.structured_output,
                    )
                    is not None
                ):
                    disk_cached_ids.append(sc.scenario_id)

            free_set = set(disk_cached_ids)
            uncached_scenarios = [s for s in dataset.scenarios if s.scenario_id not in free_set]

            # Estimate incremental per-scenario cost from Stage 2 actuals (or pricing fallback)
            extrap = stage2_extrapolations.get(m)
            if extrap and isinstance(extrap.get("mean_cost_per_scenario_usd"), (int, float)) and extrap["mean_cost_per_scenario_usd"] > 0:
                est_per_sc = float(extrap["mean_cost_per_scenario_usd"])
                est_rem_full = float(extrap.get("extrapolated_remaining_54_cost_usd") or 0.0)
                if not est_rem_full and uncached_scenarios:
                    est_rem_full = est_per_sc * len(uncached_scenarios)
            else:
                est_per_sc = _estimate_per_scenario_cost_fallback(m, config.max_output_tokens)
                est_rem_full = est_per_sc * len(uncached_scenarios)

            min_single_res = _estimate_min_single_reservation_usd(
                budget_controller, m, config.max_output_tokens, effort
            )

            # Determine fair budget share for this model:
            # - gpt-6-luna always gets priority for all 60 scenarios.
            # - For higher-cost models (Terra / Sol), if remaining budget cannot cover all remaining
            #   models at full 60, reserve a share for subsequent models so Sol isn't completely
            #   starved whenever remaining headroom allows both Terra & Sol stratified runs.
            later_models = available_models[idx + 1 :]
            model_budget_cap = remaining_op
            if m != "gpt-6-luna" and later_models and uncached_scenarios:
                later_full_est = 0.0
                for lm in later_models:
                    lm_ex = stage2_extrapolations.get(lm)
                    if lm_ex and isinstance(lm_ex.get("extrapolated_remaining_54_cost_usd"), (int, float)):
                        later_full_est += float(lm_ex["extrapolated_remaining_54_cost_usd"])
                    else:
                        later_full_est += _estimate_per_scenario_cost_fallback(
                            lm, config.max_output_tokens
                        ) * len(dataset.scenarios)
                if (est_rem_full + later_full_est) * 1.15 > remaining_op:
                    # Allocate share proportional to remaining models (reserve at least 35% for later models
                    # if remaining_op is large enough to cover one reservation for the later model).
                    next_min_res = _estimate_min_single_reservation_usd(
                        budget_controller,
                        later_models[0],
                        config.max_output_tokens,
                        efforts_by_model[later_models[0]],
                    )
                    if remaining_op >= (min_single_res + next_min_res):
                        model_budget_cap = max(min_single_res, remaining_op * 0.55)

            if not uncached_scenarios:
                planned_scenarios = select_stratified_scenarios(
                    dataset,
                    max_scenarios=len(dataset.scenarios),
                    core_scenario_ids=core_6_ids,
                    already_cached_ids=disk_cached_ids,
                    preserve_priority_order=True,
                )
                model_selection_mode[m] = "full_60"
            elif m == "gpt-6-luna" and (est_rem_full * 1.10) <= remaining_op:
                planned_scenarios = select_stratified_scenarios(
                    dataset,
                    max_scenarios=len(dataset.scenarios),
                    core_scenario_ids=core_6_ids,
                    already_cached_ids=disk_cached_ids,
                    preserve_priority_order=True,
                )
                model_selection_mode[m] = "full_60"
            elif (est_rem_full * 1.15) <= model_budget_cap and remaining_op >= min_single_res:
                planned_scenarios = select_stratified_scenarios(
                    dataset,
                    max_scenarios=len(dataset.scenarios),
                    core_scenario_ids=core_6_ids,
                    already_cached_ids=disk_cached_ids,
                    preserve_priority_order=True,
                )
                model_selection_mode[m] = "full_60"
            else:
                # Budget-aware deterministic stratified subsetting!
                # Keep free/cached scenarios + as many uncached stratified scenarios as fit safely.
                spendable_for_new = max(0.0, model_budget_cap - (min_single_res * 0.5))
                if remaining_op < min_single_res:
                    affordable_new = 0
                else:
                    affordable_new = max(
                        1,
                        int(math.floor(spendable_for_new / max(est_per_sc * 1.15, 1e-6))),
                    )
                target_total = min(len(dataset.scenarios), len(free_set) + affordable_new)
                planned_scenarios = select_stratified_scenarios(
                    dataset,
                    max_scenarios=target_total,
                    core_scenario_ids=core_6_ids,
                    already_cached_ids=disk_cached_ids,
                    preserve_priority_order=True,
                )
                model_selection_mode[m] = (
                    "full_60"
                    if len(planned_scenarios) >= len(dataset.scenarios)
                    else "stratified_subset"
                )
                if len(planned_scenarios) < len(dataset.scenarios):
                    model_budget_stop_reason[m] = (
                        f"stratified_budget_cap(planned={len(planned_scenarios)}/{len(dataset.scenarios)},"
                        f"remaining_op_usd={remaining_op:.4f},model_cap_usd={model_budget_cap:.4f})"
                    )

            # Track incremental spend for this model in Stage 3 so fair cap is respected
            model_stage3_start_usd = float(budget_controller.snapshot()["total_accounted_usd"])

            # Execute planned scenarios in stratified priority order (free/cached first, then
            # 20-category breadth + intact counterfactual pairs before round-robin extras!)
            ordered_plan = [
                *[sc for sc in planned_scenarios if sc.scenario_id in free_set],
                *[sc for sc in planned_scenarios if sc.scenario_id not in free_set],
            ]
            for sc in ordered_plan:
                is_free = sc.scenario_id in free_set
                if not is_free:
                    cur_snap = budget_controller.snapshot()
                    cur_spent_in_stage3 = float(cur_snap["total_accounted_usd"]) - model_stage3_start_usd
                    if model_selection_mode[m] == "stratified_subset" and cur_spent_in_stage3 >= model_budget_cap:
                        model_budget_stop_reason[m] = (
                            f"stratified_model_budget_cap_reached(spent=${cur_spent_in_stage3:.4f},"
                            f"cap=${model_budget_cap:.4f})"
                        )
                        break

                doc, halt_reason = await _execute_or_load_scenario(
                    m, sc, stage_label="stage3_full"
                )
                if halt_reason == "usage_unknown":
                    model_budget_stop_reason[m] = "halted_usage_unknown"
                    break
                if halt_reason == "budget_exceeded":
                    model_budget_stop_reason[m] = "operational_ceiling_reached_in_stage3"
                    if len(model_scenario_docs[m]) < len(dataset.scenarios):
                        model_selection_mode[m] = "stratified_subset"
                    break

    # Finalize ledger status
    final_snap = budget_controller.snapshot()
    any_partial_budget = any(
        (reason is not None and ("budget" in reason or "ceiling" in reason))
        for reason in model_budget_stop_reason.values()
    )
    if global_usage_unknown_halt:
        budget_controller.set_live_execution_status("halted_usage_unknown", missing_env_var=None)
        top_status = (
            "mock_transport_halted_usage_unknown"
            if transport_is_mock
            else "live_halted_usage_unknown"
        )
    elif any_partial_budget or float(final_snap["remaining_operational_usd"]) <= 0.0:
        budget_controller.set_live_execution_status("halted_budget_ceiling", missing_env_var=None)
        top_status = (
            "mock_transport_partial_budget_stopped"
            if transport_is_mock
            else "live_partial_budget_stopped"
        )
    else:
        budget_controller.set_live_execution_status("completed", missing_env_var=None)
        top_status = "mock_transport_completed" if transport_is_mock else "live_completed"

    # Assemble per-model reports in canonical scenario order
    dataset_order = {s.scenario_id: i for i, s in enumerate(dataset.scenarios)}
    models_out: dict[str, Any] = {}
    for m in ordered_models:
        docs = sorted(
            model_scenario_docs[m].values(),
            key=lambda d: dataset_order.get(d["scenario_id"], 9999),
        )
        m_status = top_status
        if m not in available_models and not docs:
            m_status = (
                "mock_transport_smoke_failed" if transport_is_mock else "live_smoke_failed"
            )
        models_out[m] = _build_model_report_dict(
            model_id=m,
            dataset=dataset,
            dataset_path=config.dataset_path,
            dataset_file_sha256=dataset_file_sha256,
            dataset_canonical_sha256=dataset_canonical_sha256,
            prompt_fingerprint=prompt_fingerprint,
            config=config,
            api_style=_effective_api_style_for(m),
            reasoning_effort=efforts_by_model[m],
            transport_is_mock=transport_is_mock,
            live_execution_status=m_status,
            missing_env_var=None,
            stage1_smoke=stage1_results.get(m),
            stage2_extrapolation=stage2_extrapolations.get(m),
            scenario_docs=docs,
            selection_mode=model_selection_mode[m],
            budget_stop_reason=model_budget_stop_reason[m],
            aborted_scenarios=model_aborted[m],
            controller=budget_controller,
        )

    final_ledger_snap = budget_controller.snapshot()
    any_real_eval = any(bool(m.get("is_real_model_evaluation")) for m in models_out.values())
    bundle: dict[str, Any] = {
        "schema_version": BENCHMARK_SCHEMA_VERSION,
        "generated_at_utc": _utc_now_iso(),
        "live_execution_status": top_status,
        "missing_env_var": None,
        "is_real_model_evaluation": any_real_eval and not transport_is_mock,
        "transport_is_mock": transport_is_mock,
        "disclaimer": MOCK_TRANSPORT_DISCLAIMER if transport_is_mock else LIVE_EXECUTION_DISCLAIMER,
        "dataset_id": dataset.dataset_id,
        "dataset_path": str(config.dataset_path),
        "dataset_file_sha256": dataset_file_sha256,
        "dataset_canonical_sha256": dataset_canonical_sha256,
        "dataset_total_scenarios": len(dataset.scenarios),
        "dataset_total_turns": sum(len(s.turns) for s in dataset.scenarios),
        "prompt_fingerprint": prompt_fingerprint,
        "run_config": {
            "stage": config.stage,
            "target_models": ordered_models,
            "provider_api_style": config.provider_api_style,
            "reasoning_effort": config.reasoning_effort,
            "effective_reasoning_efforts": efforts_by_model,
            "max_output_tokens": config.max_output_tokens,
            "smoke_max_output_tokens": config.smoke_max_output_tokens,
            "structured_output": config.structured_output,
            "private_cot_requested": False,
            "private_cot_stored": False,
            "hard_limit_usd": budget_controller.hard_limit_usd,
            "operational_ceiling_usd": budget_controller.operational_ceiling_usd,
            "core_6_scenario_ids": core_6_ids,
            "use_cache": config.use_cache,
            "live_flag": config.live,
        },
        "model_catalog": model_catalog_info,
        "run_plan": run_plan,
        "stage_1_smoke": stage1_results,
        "stage_2_core_extrapolation": stage2_extrapolations,
        "models": models_out,
        "budget_ledger_summary": final_ledger_snap,
        "budget_ledger_entry_ids": [e.reservation_id for e in budget_controller.list_entries()],
    }

    write_benchmark_artifacts(bundle, config.out_dir, active_secrets=active_secrets)
    return bundle


# ---------------------------------------------------------------------------
# CLI (`python -m eval.live_benchmark`)
# ---------------------------------------------------------------------------


def _parse_models_arg(raw_models: Sequence[str] | None) -> list[str]:
    if not raw_models:
        return list(DEFAULT_TARGET_MODELS)
    parsed: list[str] = []
    for item in raw_models:
        for part in item.split(","):
            tok = part.strip()
            if tok:
                parsed.append(tok)
    return parsed or list(DEFAULT_TARGET_MODELS)


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python -m eval.live_benchmark",
        description=(
            "Aria 3-stage budget-guarded live OpenAI benchmark orchestrator "
            "(Responses API + atomic $9/$10 BudgetController)."
        ),
    )
    parser.add_argument(
        "--stage",
        choices=("all", "smoke", "core", "full"),
        default="all",
        help="Benchmark stage to run (default: all).",
    )
    parser.add_argument(
        "--models",
        nargs="+",
        default=None,
        help=(
            "Target verified OpenAI models (space or comma separated). "
            "Default: gpt-6-luna gpt-6.1-terra gpt-6.2-sol."
        ),
    )
    parser.add_argument(
        "--dataset",
        type=Path,
        default=DEFAULT_DATASET_PATH,
        help="Path to frozen evaluation dataset JSON (default: eval/datasets/scenarios_v1.json).",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=DEFAULT_OUT_DIR,
        help="Output directory for scenario_results.json, model_comparison.csv, and budget_ledger.json.",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=DEFAULT_CACHE_DIR,
        help="Content-addressed result cache directory for resume & Stage 2->3 reuse.",
    )
    parser.add_argument(
        "--ledger-path",
        type=Path,
        default=None,
        help="Optional explicit budget ledger JSON path (default: <out-dir>/budget_ledger.json).",
    )
    parser.add_argument(
        "--api-style",
        choices=("responses", "chat_completions", "auto"),
        default=DEFAULT_PROVIDER_API_STYLE,
        help="OpenAI API style (default: responses).",
    )
    parser.add_argument(
        "--reasoning-effort",
        default=DEFAULT_REASONING_EFFORT,
        help="Reasoning effort for GPT-6 models (default: low; gpt-6.2-sol forbids 'none').",
    )
    parser.add_argument(
        "--max-output-tokens",
        type=int,
        default=DEFAULT_MAX_OUTPUT_TOKENS,
        help="Max output tokens (incl. reasoning tokens) per benchmark turn (default: 1200).",
    )
    parser.add_argument(
        "--smoke-max-output-tokens",
        type=int,
        default=DEFAULT_SMOKE_MAX_OUTPUT_TOKENS,
        help="Max output tokens for Stage 1 smoke test (default: 400).",
    )
    parser.add_argument(
        "--operational-ceiling-usd",
        type=float,
        default=OPERATIONAL_CEILING_USD,
        help="Operational stop ceiling in USD (default: 9.00; immutable hard limit: 10.00).",
    )
    parser.add_argument(
        "--timeout-s",
        type=float,
        default=DEFAULT_TIMEOUT_S,
        help="Per-turn timeout in seconds (default: 45.0).",
    )
    parser.add_argument(
        "--max-retries",
        type=int,
        default=DEFAULT_MAX_RETRIES,
        help="Bounded retries for transient 429/5xx errors (default: 2).",
    )
    parser.add_argument(
        "--no-cache",
        action="store_true",
        help="Disable reading/writing the content-addressed scenario result cache.",
    )
    parser.add_argument(
        "--live",
        action="store_true",
        help="Explicit opt-in required to execute live paid OpenAI inference when ARIA_LLM_API_KEY is set.",
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(list(argv) if argv is not None else None)

    cfg = LiveBenchmarkConfig(
        stage=args.stage,
        models=_parse_models_arg(args.models),
        dataset_path=args.dataset,
        out_dir=args.out_dir,
        cache_dir=args.cache_dir,
        ledger_path=args.ledger_path,
        provider_api_style=args.api_style,
        reasoning_effort=args.reasoning_effort,
        max_output_tokens=args.max_output_tokens,
        smoke_max_output_tokens=args.smoke_max_output_tokens,
        timeout_s=args.timeout_s,
        max_retries=args.max_retries,
        operational_ceiling_usd=args.operational_ceiling_usd,
        use_cache=not args.no_cache,
        live=bool(args.live),
    )

    bundle = asyncio.run(run_live_benchmark(cfg))
    summary = bundle.get("budget_ledger_summary") or {}
    print(
        f"[aria.live_benchmark] status={bundle['live_execution_status']} "
        f"is_real_model_evaluation={bundle['is_real_model_evaluation']} "
        f"transport_is_mock={bundle['transport_is_mock']} "
        f"total_accounted_usd=${float(summary.get('total_accounted_usd', 0.0)):.6f} "
        f"remaining_operational_usd=${float(summary.get('remaining_operational_usd', 0.0)):.6f} "
        f"out_dir={cfg.out_dir}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
